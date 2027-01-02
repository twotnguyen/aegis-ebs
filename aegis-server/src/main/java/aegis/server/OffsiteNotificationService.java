package aegis.server;

import aegis.protocol.Priority;
import aegis.protocol.Role;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.net.ssl.SSLContext;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * Asynchronous 2-layer Off-LAN notification dispatcher (Encrypted Remote Relay {@code aegis-relay/1},
 * Telegram Bot API, pure-Java SMTP/TLS, HMAC-SHA256 Generic Webhook).
 *
 * <p>Uses a bounded queue (256) and 2 daemon worker threads so LAN EBSP/2.0 TLS fanout is NEVER
 * delayed or blocked by Internet latency or outages. Every dispatch ({@code OFFSITE_DISPATCH})
 * and configuration change ({@code OFFSITE_CONFIG_UPDATED}) is sealed into the SHA-256 Audit
 * Hash-Chain with zero secret values.
 */
public final class OffsiteNotificationService implements AutoCloseable {
  private static final Logger LOG = LoggerFactory.getLogger(OffsiteNotificationService.class);

  public static final int QUEUE_CAPACITY = 256;
  public static final int WORKER_COUNT = 2;
  public static final int RECENT_DISPATCHES_MAX = 30;
  private static final Duration HTTP_TIMEOUT = Duration.ofSeconds(5);
  private static final Set<String> VALID_TEST_CHANNELS = Set.of("ALL", "RELAY", "TELEGRAM", "EMAIL", "WEBHOOK");

  public record OffsiteEvent(
      String eventId,
      String kind,
      String buildingId,
      String alertId,
      Integer revision,
      String priority,
      String category,
      String title,
      String body,
      Integer floorNumber,
      String zoneCode,
      String zoneLabel,
      String actor,
      String actorId,
      boolean simulation,
      Instant sentAt,
      Instant expiresAt) {

    /** Canonical plaintext JSON for {@code aegis-relay/1} E2EE and Webhook delivery. */
    public ObjectNode toPlaintextJson() {
      ObjectNode o = Json.obj()
          .put("v", OffsiteCrypto.PROTOCOL_VERSION)
          .put("eventId", eventId)
          .put("kind", kind)
          .put("buildingId", buildingId);
      if (alertId != null && !alertId.isBlank()) o.put("alertId", alertId);
      if (revision != null && revision > 0) o.put("revision", revision);
      o.put("priority", priority)
          .put("category", category == null ? "" : category)
          .put("title", title == null ? "" : title)
          .put("body", body == null ? "" : body);
      if (floorNumber != null && floorNumber > 0) o.put("floorNumber", floorNumber);
      if (zoneCode != null && !zoneCode.isBlank()) o.put("zoneCode", zoneCode);
      if (zoneLabel != null && !zoneLabel.isBlank()) o.put("zoneLabel", zoneLabel);
      if (actor != null && !actor.isBlank()) o.put("actor", actor);
      o.put("simulation", simulation)
          .put("sentAt", Json.ts(sentAt));
      if (expiresAt != null) o.put("expiresAt", Json.ts(expiresAt));
      return o;
    }
  }

  public record ChannelResult(String channel, String status, long latencyMs, String detail) {
    ObjectNode toJson() {
      return Json.obj()
          .put("channel", channel)
          .put("status", status)
          .put("latencyMs", latencyMs)
          .put("detail", detail == null ? "" : detail);
    }
  }

  public record TestOutcome(String overall, List<ChannelResult> results) {
    ObjectNode toJson() {
      ObjectNode out = Json.obj().put("overall", overall);
      ArrayNode arr = out.putArray("results");
      for (ChannelResult r : results) arr.add(r.toJson());
      return out;
    }
  }

  public record ConfigUpdateOutcome(OffsiteConfig config, String auditId) {}

  private final String buildingId;
  private final Path configPath;
  private final AuditService audit;
  private final Clock clock;
  private final HttpClient httpClient;
  private final LinkedBlockingQueue<OffsiteEvent> queue = new LinkedBlockingQueue<>(QUEUE_CAPACITY);
  private final List<Thread> workers = new ArrayList<>(WORKER_COUNT);
  private final AtomicBoolean closed = new AtomicBoolean(false);
  private final Object configLock = new Object();
  private final Object recentLock = new Object();
  private final Deque<ObjectNode> recentDispatches = new ArrayDeque<>(RECENT_DISPATCHES_MAX);
  private final AtomicLong droppedQueueFull = new AtomicLong();

  private volatile OffsiteConfig config;
  private volatile boolean allowLoopbackHttpForTests = false;
  private volatile SSLContext smtpSslContextForTests = null;
  private volatile Supplier<SensorAutoEscalator.SystemMode> systemModeSupplier =
      () -> SensorAutoEscalator.SystemMode.DRILL;

  public OffsiteNotificationService(String buildingId, Path configPath, AuditService audit, Clock clock) {
    this.buildingId = Objects.requireNonNull(buildingId);
    this.configPath = configPath;
    this.audit = Objects.requireNonNull(audit);
    this.clock = Objects.requireNonNull(clock);
    this.config = OffsiteConfig.load(configPath, buildingId);
    this.httpClient = HttpClient.newBuilder()
        .followRedirects(HttpClient.Redirect.NEVER)
        .connectTimeout(HTTP_TIMEOUT)
        .build();
    for (int i = 1; i <= WORKER_COUNT; i++) {
      Thread t = new Thread(this::workerLoop, "aegis-offsite-" + i);
      t.setDaemon(true);
      t.start();
      workers.add(t);
    }
  }

  public void setSystemModeSupplier(Supplier<SensorAutoEscalator.SystemMode> supplier) {
    this.systemModeSupplier = supplier == null ? () -> SensorAutoEscalator.SystemMode.DRILL : supplier;
  }

  /** Test-only hook allowing loopback HTTP URLs (still blocks link-local/metadata/file). */
  void setAllowLoopbackHttpForTests(boolean allow) {
    this.allowLoopbackHttpForTests = allow;
  }

  /** Test-only hook injecting a pinned SSLContext for local self-signed mock SMTP servers. */
  void setSmtpSslContextForTests(SSLContext ssl) {
    this.smtpSslContextForTests = ssl;
  }

  public OffsiteConfig config() { return config; }
  public long droppedQueueFullCount() { return droppedQueueFull.get(); }

  public ObjectNode sanitizedConfigJson() {
    return config.toSanitizedJson();
  }

  public ObjectNode healthSummaryJson() {
    int recentSize;
    synchronized (recentLock) {
      recentSize = recentDispatches.size();
    }
    return config.healthSummaryJson(recentSize);
  }

  public ArrayNode recentDispatchesJson() {
    ArrayNode arr = Json.MAPPER.createArrayNode();
    synchronized (recentLock) {
      for (ObjectNode n : recentDispatches) {
        arr.add(n.deepCopy());
      }
    }
    return arr;
  }

  /** Returns {@code AUTH_RESULT.offsiteRelay} payload if eligible for this operator role, else null. */
  public ObjectNode relayBootstrapForOperator(Role role) {
    OffsiteConfig cfg = this.config;
    if (!cfg.isRelayReady()) return null;
    if (OffsiteConfig.AUDIENCE_ADMIN_OPERATOR_ONLY.equals(cfg.relayAudience())
        && (role == Role.EMPLOYEE || role == Role.DEVICE)) {
      return null;
    }
    return cfg.relayBootstrapJson(buildingId);
  }

  /** Returns {@code AUTH_RESULT.offsiteRelay} payload if eligible for device sessions, else null. */
  public ObjectNode relayBootstrapForDevice() {
    OffsiteConfig cfg = this.config;
    if (!cfg.isRelayReady()) return null;
    if (!OffsiteConfig.AUDIENCE_ALL.equals(cfg.relayAudience())) {
      return null;
    }
    return cfg.relayBootstrapJson(buildingId);
  }

  /** Returns {@code OFFSITE_RELAY_BOOTSTRAP} object (never null; {@code enabled:false} if inactive/ineligible). */
  public ObjectNode relayBootstrapForQuery(Role role) {
    ObjectNode active = relayBootstrapForOperator(role);
    if (active != null) return active;
    return Json.obj()
        .put("enabled", false)
        .put("buildingId", buildingId)
        .put("audience", config.relayAudience());
  }

  /** Validates, saves atomically (0600), and audits an Admin Off-LAN config update. */
  public ConfigUpdateOutcome updateConfig(JsonNode patch, String actorUserId, String actorUsername)
      throws IOException {
    synchronized (configLock) {
      OffsiteConfig prev = this.config;
      OffsiteConfig next = prev.applyPatch(patch, buildingId, allowLoopbackHttpForTests);
      if (configPath != null) {
        next.saveAtomic(configPath);
      }
      this.config = next;
      boolean keyRotated = !Objects.equals(prev.relayKeyB64(), next.relayKeyB64());
      ObjectNode auditPayload = Json.obj()
          .put("updatedBy", actorUsername == null ? "" : actorUsername)
          .put("enabled", next.enabled())
          .put("minPriority", next.minPriority())
          .put("relayEnabled", next.relayEnabled())
          .put("relayAudience", next.relayAudience())
          .put("relayKeyRotated", keyRotated)
          .put("telegramEnabled", next.telegramEnabled())
          .put("smtpEnabled", next.smtpEnabled())
          .put("webhookEnabled", next.webhookEnabled());
      String auditId = audit.appendReturningId(actorUserId, "OFFSITE_CONFIG_UPDATED",
          buildingId, "OK", null, auditPayload);
      return new ConfigUpdateOutcome(next, auditId);
    }
  }

  // ---- Non-blocking event hooks (called AFTER DB COMMIT) --------------------

  public void onAlertPublished(String alertId, int revision, Priority priority, String category,
                               String title, String instruction, Integer floorNumber,
                               String zoneCode, String zoneLabel, String actorId, String actorName,
                               boolean simulation, Instant expiresAt) {
    enqueueIfEligible(new OffsiteEvent(
        Json.uuid(), "ALERT_PUBLISH", buildingId, alertId, revision,
        priority == null ? "INFO" : priority.name(),
        category, title, instruction, floorNumber, zoneCode, zoneLabel,
        actorName, actorId, simulation, clock.instant(), expiresAt));
  }

  public void onAlertUpdated(String alertId, int revision, Priority priority, String category,
                             String title, String instruction, Integer floorNumber,
                             String zoneCode, String zoneLabel, String actorId, String actorName,
                             boolean simulation, Instant expiresAt) {
    enqueueIfEligible(new OffsiteEvent(
        Json.uuid(), "ALERT_UPDATE", buildingId, alertId, revision,
        priority == null ? "INFO" : priority.name(),
        category, title, instruction, floorNumber, zoneCode, zoneLabel,
        actorName, actorId, simulation, clock.instant(), expiresAt));
  }

  public void onAlertCancelled(String alertId, int revision, String category, String title,
                               String reason, Integer floorNumber, String zoneCode,
                               String zoneLabel, String actorId, String actorName, boolean simulation) {
    String body = (reason == null || reason.isBlank())
        ? "Cảnh báo đã được hủy / kết thúc."
        : reason;
    enqueueIfEligible(new OffsiteEvent(
        Json.uuid(), "ALERT_CANCEL", buildingId, alertId, revision,
        "INFO", category == null || category.isBlank() ? "ALL_CLEAR" : category,
        title == null || title.isBlank() ? "Hủy cảnh báo" : ("Đã hủy: " + title),
        body, floorNumber, zoneCode, zoneLabel,
        actorName, actorId, simulation, clock.instant(), null));
  }

  public void onFieldReport(String reportId, String reportType, String category, String priority,
                            String deviceId, String deviceCode, Integer floorNumber,
                            String zoneCode, String zoneLabel, String note, boolean simulation) {
    boolean isFacility = "FACILITY".equalsIgnoreCase(reportType);
    String kind = isFacility ? "FACILITY_REPORT" : "DEVICE_SOS";
    String effPriority = priority;
    if (effPriority == null || effPriority.isBlank()) {
      String catUpper = category == null ? "" : category.trim().toUpperCase(Locale.ROOT);
      if ("SENSOR_FIRE".equals(catUpper) || "MANUAL_EVAC".equals(catUpper)) {
        effPriority = "CRITICAL";
      } else if (!isFacility) {
        effPriority = "EMERGENCY";
      } else {
        effPriority = "WARNING";
      }
    }
    String title = isFacility
        ? ("Báo cáo sự cố cơ sở vật chất (" + (category == null ? "FACILITY" : category) + ")")
        : ("Tín hiệu SOS khẩn cấp (" + (category == null ? "SOS" : category) + ")");
    String body = (note == null || note.isBlank())
        ? ("Gửi từ thiết bị " + (deviceCode == null ? deviceId : deviceCode))
        : note;
    enqueueIfEligible(new OffsiteEvent(
        reportId == null || reportId.isBlank() ? Json.uuid() : reportId,
        kind, buildingId, null, null, effPriority,
        category == null ? reportType : category,
        title, body, floorNumber, zoneCode, zoneLabel,
        deviceCode == null || deviceCode.isBlank() ? deviceId : deviceCode,
        deviceId, simulation, clock.instant(), null));
  }

  /** Synchronous live test for Admin UI "Gửi thử nghiệm (Test)" button. */
  public TestOutcome sendTestNotification(String actorUserId, String actorUsername, String channelFilter) {
    String normChannel = (channelFilter == null || channelFilter.isBlank())
        ? "ALL" : channelFilter.trim().toUpperCase(Locale.ROOT);
    if (!VALID_TEST_CHANNELS.contains(normChannel)) {
      throw new IllegalArgumentException("unknown test channel: " + normChannel);
    }
    OffsiteConfig cfg = this.config;
    boolean sim = systemModeSupplier.get() != SensorAutoEscalator.SystemMode.LIVE;
    OffsiteEvent ev = new OffsiteEvent(
        Json.uuid(), "OFFSITE_TEST", buildingId, null, null,
        "INFO", "OFFSITE_TEST",
        "Kiểm thử thông báo ngoài LAN — AEGIS-EBS",
        "Đây là tin nhắn kiểm thử kênh thông báo ngoài LAN do quản trị viên "
            + (actorUsername == null || actorUsername.isBlank() ? "admin" : actorUsername)
            + " kích hoạt.",
        null, null, null,
        actorUsername == null ? "admin" : actorUsername,
        actorUserId, sim, clock.instant(), null);
    return dispatchNow(cfg, ev, normChannel);
  }

  private void enqueueIfEligible(OffsiteEvent ev) {
    if (closed.get()) return;
    OffsiteConfig cfg = this.config;
    if (!shouldDispatch(cfg, ev)) return;
    if (!queue.offer(ev)) {
      long dropped = droppedQueueFull.incrementAndGet();
      LOG.warn("offsite notification queue full ({}); dropped event={} kind={} (totalDropped={})",
          QUEUE_CAPACITY, ev.eventId(), ev.kind(), dropped);
    }
  }

  static boolean shouldDispatch(OffsiteConfig cfg, OffsiteEvent ev) {
    if (cfg == null || !cfg.enabled() || !cfg.hasAnyEnabledChannel()) return false;
    if (ev.simulation() && !cfg.allowInDrill()) return false;
    if ("DEVICE_SOS".equals(ev.kind()) && !cfg.includeSos()) return false;
    if ("FACILITY_REPORT".equals(ev.kind()) && !cfg.includeFacility()) return false;
    boolean isCancelOrAllClear = "ALERT_CANCEL".equals(ev.kind())
        || "ALL_CLEAR".equalsIgnoreCase(ev.category());
    if (isCancelOrAllClear) {
      return cfg.includeCancelAndAllClear();
    }
    return priorityRank(ev.priority()) >= priorityRank(cfg.minPriority());
  }

  private static int priorityRank(String p) {
    if (p == null) return 1;
    return switch (p.trim().toUpperCase(Locale.ROOT)) {
      case "CRITICAL" -> 4;
      case "EMERGENCY" -> 3;
      case "WARNING" -> 2;
      default -> 1;
    };
  }

  private void workerLoop() {
    while (!closed.get()) {
      try {
        OffsiteEvent ev = queue.take();
        OffsiteConfig cfg = this.config;
        if (shouldDispatch(cfg, ev)) {
          dispatchNow(cfg, ev, "ALL");
        }
      } catch (InterruptedException e) {
        if (closed.get()) break;
        Thread.currentThread().interrupt();
        break;
      } catch (RuntimeException e) {
        LOG.warn("offsite worker error: {}", scrubSecrets(e.toString(), config));
      }
    }
  }

  private TestOutcome dispatchNow(OffsiteConfig cfg, OffsiteEvent ev, String channelFilter) {
    long totalStart = System.nanoTime();
    List<ChannelResult> results = new ArrayList<>(4);

    if ("ALL".equals(channelFilter) || "RELAY".equals(channelFilter)) {
      results.add(cfg.relayEnabled() ? dispatchRelay(cfg, ev)
          : new ChannelResult("RELAY", "SKIPPED", 0L, "channel disabled"));
    }
    if ("ALL".equals(channelFilter) || "TELEGRAM".equals(channelFilter)) {
      results.add(cfg.telegramEnabled() ? dispatchTelegram(cfg, ev)
          : new ChannelResult("TELEGRAM", "SKIPPED", 0L, "channel disabled"));
    }
    if ("ALL".equals(channelFilter) || "EMAIL".equals(channelFilter)) {
      results.add(cfg.smtpEnabled() ? dispatchEmail(cfg, ev)
          : new ChannelResult("EMAIL", "SKIPPED", 0L, "channel disabled"));
    }
    if ("ALL".equals(channelFilter) || "WEBHOOK".equals(channelFilter)) {
      results.add(cfg.webhookEnabled() ? dispatchWebhook(cfg, ev)
          : new ChannelResult("WEBHOOK", "SKIPPED", 0L, "channel disabled"));
    }

    int attempted = 0;
    int succeeded = 0;
    ObjectNode channelsMap = Json.obj()
        .put("relay", "SKIPPED")
        .put("telegram", "SKIPPED")
        .put("email", "SKIPPED")
        .put("webhook", "SKIPPED");
    for (ChannelResult r : results) {
      channelsMap.put(r.channel().toLowerCase(Locale.ROOT), r.status());
      if (!"SKIPPED".equals(r.status())) {
        attempted++;
        if ("OK".equals(r.status())) succeeded++;
      }
    }
    String overall;
    if (attempted == 0) overall = "NO_CHANNELS";
    else if (succeeded == attempted) overall = "OK";
    else if (succeeded == 0) overall = "FAILED";
    else overall = "PARTIAL";

    long totalLatencyMs = Math.max(0L, (System.nanoTime() - totalStart) / 1_000_000L);
    Instant now = clock.instant();
    ObjectNode summary = Json.obj()
        .put("eventId", ev.eventId())
        .put("occurredAt", Json.ts(now))
        .put("eventKind", ev.kind())
        .put("priority", ev.priority())
        .put("category", ev.category() == null ? "" : ev.category())
        .put("outcome", overall)
        .put("latencyMs", totalLatencyMs);
    summary.set("channels", channelsMap);

    synchronized (recentLock) {
      recentDispatches.addFirst(summary);
      while (recentDispatches.size() > RECENT_DISPATCHES_MAX) {
        recentDispatches.removeLast();
      }
    }

    ObjectNode auditPayload = Json.obj()
        .put("eventId", ev.eventId())
        .put("eventKind", ev.kind())
        .put("priority", ev.priority())
        .put("category", ev.category() == null ? "" : ev.category())
        .put("outcome", overall)
        .put("latencyMs", totalLatencyMs);
    if (ev.alertId() != null && !ev.alertId().isBlank()) auditPayload.put("alertId", ev.alertId());
    if (ev.floorNumber() != null && ev.floorNumber() > 0) auditPayload.put("floorNumber", ev.floorNumber());
    if (ev.zoneCode() != null && !ev.zoneCode().isBlank()) auditPayload.put("zoneCode", ev.zoneCode());
    auditPayload.set("channels", channelsMap.deepCopy());

    String scope = (ev.zoneCode() != null && !ev.zoneCode().isBlank()) ? ev.zoneCode() : buildingId;
    audit.append(ev.actorId(), "OFFSITE_DISPATCH", scope, overall, ev.eventId(), auditPayload);
    return new TestOutcome(overall, List.copyOf(results));
  }

  private ChannelResult dispatchRelay(OffsiteConfig cfg, OffsiteEvent ev) {
    long t0 = System.nanoTime();
    try {
      String baseUrl = OffsiteConfig.validateExternalUrl(cfg.relayBaseUrl(), allowLoopbackHttpForTests);
      if (cfg.relayTopic().isBlank() || !OffsiteCrypto.isValidKeyBase64(cfg.relayKeyB64())) {
        return new ChannelResult("RELAY", "FAILED", elapsedMs(t0), "relay topic or key not configured");
      }
      String aad = OffsiteCrypto.buildAad(ev.buildingId(), cfg.relayTopic());
      String envelopeJson = OffsiteCrypto.encrypt(Json.write(ev.toPlaintextJson()), cfg.relayKeyB64(), aad);
      String xPriority = ("CRITICAL".equals(ev.priority()) || "EMERGENCY".equals(ev.priority())) ? "5" : "4";
      URI endpoint = URI.create(baseUrl + "/" + cfg.relayTopic());
      HttpRequest req = HttpRequest.newBuilder(endpoint)
          .timeout(HTTP_TIMEOUT)
          .header("Content-Type", "text/plain; charset=utf-8")
          .header("X-Title", "AEGIS-EBS Encrypted Event")
          .header("X-Priority", xPriority)
          .POST(HttpRequest.BodyPublishers.ofString(envelopeJson, StandardCharsets.UTF_8))
          .build();
      HttpResponse<String> res = httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
      int code = res.statusCode();
      if (code >= 200 && code < 300) {
        return new ChannelResult("RELAY", "OK", elapsedMs(t0), "HTTP " + code);
      }
      return new ChannelResult("RELAY", "FAILED", elapsedMs(t0), "HTTP " + code);
    } catch (Exception e) {
      return new ChannelResult("RELAY", "FAILED", elapsedMs(t0), scrubSecrets(e.getMessage(), cfg));
    }
  }

  private ChannelResult dispatchTelegram(OffsiteConfig cfg, OffsiteEvent ev) {
    long t0 = System.nanoTime();
    try {
      if (cfg.telegramBotToken().isBlank() || cfg.telegramChatIds().isEmpty()) {
        return new ChannelResult("TELEGRAM", "FAILED", elapsedMs(t0), "botToken or chatIds not configured");
      }
      String apiBase = OffsiteConfig.validateExternalUrl(cfg.telegramApiBaseUrl(), allowLoopbackHttpForTests);
      URI endpoint = URI.create(apiBase + "/bot" + cfg.telegramBotToken() + "/sendMessage");
      String text = formatReadableMessage(ev, cfg);
      int okCount = 0;
      int failCount = 0;
      int lastErrorCode = 0;
      for (String chatId : cfg.telegramChatIds()) {
        ObjectNode payload = Json.obj()
            .put("chat_id", chatId)
            .put("text", text)
            .put("disable_web_page_preview", true);
        HttpRequest req = HttpRequest.newBuilder(endpoint)
            .timeout(HTTP_TIMEOUT)
            .header("Content-Type", "application/json; charset=utf-8")
            .POST(HttpRequest.BodyPublishers.ofString(Json.write(payload), StandardCharsets.UTF_8))
            .build();
        HttpResponse<String> res = httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (res.statusCode() >= 200 && res.statusCode() < 300) {
          okCount++;
        } else {
          failCount++;
          lastErrorCode = res.statusCode();
        }
      }
      if (failCount == 0) {
        return new ChannelResult("TELEGRAM", "OK", elapsedMs(t0), "sent to " + okCount + " chat(s)");
      }
      return new ChannelResult("TELEGRAM", "FAILED", elapsedMs(t0),
          okCount + "/" + (okCount + failCount) + " delivered (last HTTP " + lastErrorCode + ")");
    } catch (Exception e) {
      return new ChannelResult("TELEGRAM", "FAILED", elapsedMs(t0), scrubSecrets(e.getMessage(), cfg));
    }
  }

  private ChannelResult dispatchEmail(OffsiteConfig cfg, OffsiteEvent ev) {
    long t0 = System.nanoTime();
    try {
      if (cfg.smtpHost().isBlank() || cfg.smtpFrom().isBlank() || cfg.smtpRecipients().isEmpty()) {
        return new ChannelResult("EMAIL", "FAILED", elapsedMs(t0), "SMTP host, from, or recipients missing");
      }
      String simTag = ev.simulation() ? "[DIỄN TẬP] " : "";
      String subject = simTag + "[AEGIS-EBS][" + ev.priority() + "] "
          + (ev.title() == null || ev.title().isBlank() ? ev.kind() : ev.title());
      String body = formatReadableMessage(ev, cfg);
      SmtpTlsClient smtp = new SmtpTlsClient(smtpSslContextForTests, SmtpTlsClient.DEFAULT_TIMEOUT_MS);
      smtp.send(cfg.smtpHost(), cfg.smtpPort(), cfg.smtpStartTls(),
          cfg.smtpUsername(), cfg.smtpPassword(),
          cfg.smtpFrom(), cfg.smtpRecipients(), subject, body);
      return new ChannelResult("EMAIL", "OK", elapsedMs(t0),
          "sent to " + cfg.smtpRecipients().size() + " recipient(s)");
    } catch (Exception e) {
      return new ChannelResult("EMAIL", "FAILED", elapsedMs(t0), scrubSecrets(e.getMessage(), cfg));
    }
  }

  private ChannelResult dispatchWebhook(OffsiteConfig cfg, OffsiteEvent ev) {
    long t0 = System.nanoTime();
    try {
      if (cfg.webhookUrl().isBlank()) {
        return new ChannelResult("WEBHOOK", "FAILED", elapsedMs(t0), "webhook URL not configured");
      }
      String url = OffsiteConfig.validateExternalUrl(cfg.webhookUrl(), allowLoopbackHttpForTests);
      ObjectNode payload = ev.toPlaintextJson();
      if (!cfg.wanPublicUrl().isBlank()) {
        payload.put("wanPublicUrl", cfg.wanPublicUrl());
      }
      String rawBody = Json.write(payload);
      HttpRequest.Builder reqBuilder = HttpRequest.newBuilder(URI.create(url))
          .timeout(HTTP_TIMEOUT)
          .header("Content-Type", "application/json; charset=utf-8")
          .POST(HttpRequest.BodyPublishers.ofString(rawBody, StandardCharsets.UTF_8));
      if (!cfg.webhookSecret().isBlank()) {
        reqBuilder.header("X-AEGIS-Signature", OffsiteCrypto.webhookSignatureHeader(cfg.webhookSecret(), rawBody));
      }
      HttpResponse<String> res = httpClient.send(reqBuilder.build(),
          HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
      int code = res.statusCode();
      if (code >= 200 && code < 300) {
        return new ChannelResult("WEBHOOK", "OK", elapsedMs(t0), "HTTP " + code);
      }
      return new ChannelResult("WEBHOOK", "FAILED", elapsedMs(t0), "HTTP " + code);
    } catch (Exception e) {
      return new ChannelResult("WEBHOOK", "FAILED", elapsedMs(t0), scrubSecrets(e.getMessage(), cfg));
    }
  }

  private static String formatReadableMessage(OffsiteEvent ev, OffsiteConfig cfg) {
    StringBuilder sb = new StringBuilder(384);
    if (ev.simulation()) sb.append("[DIỄN TẬP / SIMULATION]\n");
    sb.append("AEGIS-EBS · ").append(ev.priority()).append(" · ").append(ev.kind()).append("\n");
    if (ev.title() != null && !ev.title().isBlank()) {
      sb.append("Tiêu đề: ").append(ev.title()).append("\n");
    }
    if (ev.body() != null && !ev.body().isBlank()) {
      sb.append("Nội dung: ").append(ev.body()).append("\n");
    }
    sb.append("Tòa nhà: ").append(ev.buildingId());
    if (ev.floorNumber() != null && ev.floorNumber() > 0) {
      sb.append(" · Tầng ").append(ev.floorNumber());
    }
    if (ev.zoneCode() != null && !ev.zoneCode().isBlank()) {
      sb.append(" · ").append(ev.zoneCode());
    }
    if (ev.zoneLabel() != null && !ev.zoneLabel().isBlank() && !ev.zoneLabel().equals(ev.zoneCode())) {
      sb.append(" (").append(ev.zoneLabel()).append(")");
    }
    sb.append("\n");
    if (ev.category() != null && !ev.category().isBlank()) {
      sb.append("Phân loại: ").append(ev.category()).append("\n");
    }
    if (ev.actor() != null && !ev.actor().isBlank()) {
      sb.append("Nguồn/Người gửi: ").append(ev.actor()).append("\n");
    }
    sb.append("Thời gian (UTC): ").append(Json.ts(ev.sentAt()));
    if (cfg != null && !cfg.wanPublicUrl().isBlank()) {
      sb.append("\nTruy cập WAN: ").append(cfg.wanPublicUrl());
    }
    return sb.toString();
  }

  private static long elapsedMs(long startNano) {
    return Math.max(0L, (System.nanoTime() - startNano) / 1_000_000L);
  }

  static String scrubSecrets(String msg, OffsiteConfig cfg) {
    if (msg == null || msg.isBlank()) return "dispatch error";
    String s = WebBridgeServer.scrub(msg);
    if (cfg != null) {
      if (!cfg.telegramBotToken().isBlank()) s = s.replace(cfg.telegramBotToken(), "***");
      if (!cfg.smtpPassword().isBlank()) s = s.replace(cfg.smtpPassword(), "***");
      if (!cfg.webhookSecret().isBlank()) s = s.replace(cfg.webhookSecret(), "***");
      if (!cfg.relayKeyB64().isBlank()) s = s.replace(cfg.relayKeyB64(), "***");
    }
    return s.length() > 200 ? s.substring(0, 200) : s;
  }

  @Override
  public void close() {
    if (!closed.compareAndSet(false, true)) return;
    for (Thread t : workers) {
      t.interrupt();
    }
    queue.clear();
  }
}
