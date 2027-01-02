package aegis.server;

import aegis.core.DeviceLocation;
import aegis.core.Grants;
import aegis.persistence.Alert;
import aegis.persistence.AlertRepo;
import aegis.persistence.AckKind;
import aegis.persistence.Delivery;
import aegis.persistence.DeliveryRepo;
import aegis.persistence.Device;
import aegis.persistence.User;
import aegis.persistence.UserRepo;
import aegis.protocol.Envelope;
import aegis.protocol.MessageType;
import aegis.protocol.Priority;
import aegis.protocol.Protocol;
import aegis.protocol.Role;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.SQLException;
import java.time.Clock;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Inbound EBSP/2.0 command router. Enforces the auth gate (only HELLO/AUTH_*
 * before authentication), the device/operator message split, and ScopedRBAC
 * on EVERY publish-class command. Replies are CRITICAL so control frames are
 * never starved by alert floods in the bounded writer queue.
 */
public final class MessageRouter {
  private static final Logger LOG = LoggerFactory.getLogger(MessageRouter.class);
  /**
   * Conservative UTF-8 byte ceiling for array-bearing command replies, well below
   * {@link Protocol#MAX_FRAME_BYTES} (65,536 B) so the full encoded EBSP/2.0 frame
   * (including 4-byte length prefix, envelope headers, correlationId, and metadata)
   * never triggers {@code FrameException} and drops the client TLS socket.
   */
  static final int MAX_REPLY_ARRAY_BYTES = 50_000;
  static final int MAX_REPLY_PAYLOAD_BYTES = 56_000;
  private static final int ENVELOPE_BASE_OVERHEAD_BYTES = 256;
  private static final int REPLY_METADATA_RESERVE_BYTES = 160;

  private final ServerConfig config;
  private final AuthService auth;
  private final RbacService rbac;
  private final AlertService alertService;
  private final IncidentService incidents;
  private final SyncService sync;
  private final FanoutEngine engine;
  private final SessionRegistry sessions;
  private final ServerStore store;
  private final AlertRepo alertRepo;
  private final DeliveryRepo deliveries;
  private final UserRepo users;
  private final AuditService audit;
  private final StatusFeedService status;
  private final Clock clock;
  private final AdminService admin;
  private final AuthRateLimiter authLimiter;
  private final String hintPublicKey;
  private volatile Runnable stateChangeHook = () -> { };
  private volatile Consumer<String> postDbResetHook = mode -> { };
  private volatile SensorAutoEscalator sensorEscalator;
  private volatile OffsiteNotificationService offsiteNotifier;
  private volatile java.util.Map<Integer, java.net.InetAddress> bridgeClientIps;
  private volatile long hwTestTimeoutMs = 12_000L;

  static final Set<String> HW_TEST_COMPONENTS = Set.of(
      "ALL", "LED_RED", "LED_YELLOW", "LED_GREEN", "LED_ALL",
      "RGB", "BUZZER", "TFT", "TOUCH", "BUTTONS", "SENSORS", "FLASH", "EXIT",
      "CLEAR_INBOX", "REBOOT");

  private record PendingHwTest(
      String testId,
      String deviceId,
      String deviceCode,
      String component,
      String adminUserId,
      ClientSession adminSession,
      Envelope requestEnvelope,
      CompletableFuture<JsonNode> future) {}

  private final ConcurrentHashMap<String, PendingHwTest> pendingHwTests = new ConcurrentHashMap<>();

  public MessageRouter(ServerConfig config, AuthService auth, RbacService rbac,
                       AlertService alertService, IncidentService incidents, SyncService sync,
                       FanoutEngine engine, SessionRegistry sessions, ServerStore store,
                       AlertRepo alertRepo, DeliveryRepo deliveries, UserRepo users,
                       AuditService audit, StatusFeedService status, Clock clock, AdminService admin,
                       AuthRateLimiter authLimiter, String hintPublicKey) {
    this.config = Objects.requireNonNull(config);
    this.auth = Objects.requireNonNull(auth);
    this.rbac = Objects.requireNonNull(rbac);
    this.alertService = Objects.requireNonNull(alertService);
    this.incidents = Objects.requireNonNull(incidents);
    this.sync = Objects.requireNonNull(sync);
    this.engine = Objects.requireNonNull(engine);
    this.sessions = Objects.requireNonNull(sessions);
    this.store = Objects.requireNonNull(store);
    this.alertRepo = Objects.requireNonNull(alertRepo);
    this.deliveries = Objects.requireNonNull(deliveries);
    this.users = Objects.requireNonNull(users);
    this.audit = Objects.requireNonNull(audit);
    this.status = Objects.requireNonNull(status);
    this.clock = Objects.requireNonNull(clock);
    this.admin = Objects.requireNonNull(admin);
    this.authLimiter = Objects.requireNonNull(authLimiter);
    this.hintPublicKey = Objects.requireNonNull(hintPublicKey);
  }

  void setStateChangeHook(Runnable hook) {
    this.stateChangeHook = hook == null ? () -> { } : hook;
  }

  void setPostDbResetHook(Consumer<String> hook) {
    this.postDbResetHook = hook == null ? mode -> { } : hook;
  }

  void setHwTestTimeoutMs(long timeoutMs) {
    this.hwTestTimeoutMs = Math.max(100L, timeoutMs);
  }

  void setSensorAutoEscalator(SensorAutoEscalator escalator) {
    this.sensorEscalator = escalator;
  }

  void setOffsiteNotifier(OffsiteNotificationService notifier) {
    this.offsiteNotifier = notifier;
  }

  void setBridgeClientIps(java.util.Map<Integer, java.net.InetAddress> map) {
    this.bridgeClientIps = map;
  }

  private void notifyStateChanged() {
    try {
      stateChangeHook.run();
    } catch (RuntimeException e) {
      LOG.debug("state change hook error: {}", e.toString());
    }
  }

  public void route(ClientSession session, Envelope env) {
    MessageType type;
    try {
      type = MessageType.valueOf(env.type());
    } catch (IllegalArgumentException e) {
      replyError(session, env, "UNKNOWN_TYPE", "unknown message type: " + env.type());
      return;
    }
    try {
      switch (type) {
        case HELLO -> hello(session, env);
        case AUTH_OPERATOR -> authOperator(session, env);
        case AUTH_DEVICE -> authDevice(session, env);
        case HEARTBEAT -> heartbeat(session, env);
        case HEARTBEAT_ACK -> session.touchHeartbeat(); // client answering our heartbeat
        case LOGOUT -> {
          audit.append(actor(session), "LOGOUT", null, "OK", env.messageId());
          session.close();
        }
        default -> {
          if (!session.isAuthenticated()) {
            replyError(session, env, "NOT_AUTHENTICATED", "authenticate before " + type);
            return;
          }
          if (revoked(session, env, type)) return;
          switch (type) {
            case ACK_RECEIVED -> ack(session, env, AckKind.RECEIVED);
            case ACK_USER -> ack(session, env, AckKind.USER);
            case ACK_CANCEL -> ack(session, env, AckKind.CANCEL);
            case SYNC_REQUEST -> syncRequest(session, env);
            case INCIDENT_CREATE -> incidentCreate(session, env);
            case INCIDENT_TRANSITION -> incidentTransition(session, env);
            case ALERT_PUBLISH -> alertPublish(session, env);
            case ALERT_UPDATE -> alertUpdate(session, env);
            case ALERT_CANCEL -> alertCancel(session, env);
            case ALERT_STATUS -> alertStatus(session, env);
            case TEMPLATE_LIST -> templateList(session, env);
            case STATUS_SUBSCRIBE -> statusSubscribe(session, env);
            case ADMIN_GRANT_APPROVE -> adminGrant(session, env, true);
            case ADMIN_GRANT_REVOKE -> adminGrant(session, env, false);
            case ADMIN_QUERY -> adminQuery(session, env);
            case ADMIN_DEVICE_ENROLL -> adminDeviceEnroll(session, env);
            case ADMIN_DEVICE_TOGGLE -> adminDeviceToggle(session, env);
            case ADMIN_USER_TOGGLE -> adminUserToggle(session, env);
            case ADMIN_USER_CREATE -> adminUserCreate(session, env);
            case ADMIN_USER_UPDATE_ROLE -> adminUserUpdateRole(session, env);
            case ADMIN_USER_RESET_PASSWORD -> adminUserResetPassword(session, env);
            case ADMIN_DEVICE_ROTATE_SECRET -> adminDeviceRotateSecret(session, env);
            case ADMIN_DB_RESET -> adminDbReset(session, env);
            case DEVICE_HW_TEST -> deviceHwTest(session, env);
            case DEVICE_HW_TEST_RESULT -> deviceHwTestResult(session, env);
            case DEVICE_SOS -> deviceSos(session, env);
            case REPORT_LIST -> reportList(session, env);
            case REPORT_STATUS_UPDATE -> reportStatusUpdate(session, env);
            default -> replyError(session, env, "UNSUPPORTED", "server does not accept " + type);
          }
        }
      }
    } catch (Json.BadPayload e) {
      replyError(session, env, "BAD_PAYLOAD", e.getMessage());
    } catch (SecurityException e) {
      // device/operator split denial: command-level FORBIDDEN, not INTERNAL (S-18)
      replyError(session, env, "FORBIDDEN", String.valueOf(e.getMessage()));
    } catch (SQLException e) {
      LOG.warn("command {} failed", type, e);
      // NFR-017 (S-04): storage/SQL details stay in the server log; the wire
      // gets a generic message correlated via requestMessageId.
      replyError(session, env, "INTERNAL", "internal server error");
    } catch (RuntimeException e) {
      LOG.warn("command {} failed", type, e);
      replyError(session, env, "INTERNAL", "internal server error");
    }
  }

  /**
   * Re-reads the account on every command, so disabling or demoting it applies to sessions that are
   * already open, not only to the next login.
   */
  private boolean revoked(ClientSession session, Envelope env, MessageType type) throws SQLException {
    boolean enabled;
    if (session.kind() == ClientSession.Kind.DEVICE) {
      enabled = store.deviceEnabled(session.deviceId());
    } else {
      Optional<User> user = users.findById(session.userId());
      enabled = user.isPresent() && user.get().enabled();
      if (enabled) session.refreshRole(user.get().role());
    }
    if (enabled) return false;
    audit.append(actor(session), type.name(), null, "FORBIDDEN", env.messageId());
    reply(session, "COMMAND_RESULT", env.messageId(),
        Json.obj().put("ok", false).put("code", "FORBIDDEN").put("message", "account disabled"));
    return true;
  }

  // ---- pre-auth -------------------------------------------------------------

  private void hello(ClientSession session, Envelope env) {
    ObjectNode payload = Json.obj();
    payload.put("version", Protocol.VERSION);
    payload.put("serverId", config.buildingId());
    if (env.payload() != null && env.payload().hasNonNull("nonce") && env.payload().get("nonce").isTextual()) {
      String nonce = env.payload().get("nonce").asText();
      if (!nonce.isBlank() && nonce.length() <= 128) {
        payload.put("nonce", nonce);
      }
    }
    payload.put("sessionId", session.sessionId());
    payload.put("heartbeatIntervalMs", config.heartbeatIntervalMs());
    payload.put("maxMissedHeartbeats", config.heartbeatMaxMissed());
    payload.put("serverTime", Json.ts(clock.instant()));
    payload.put("statusFeed", (config.wsTls() ? "wss" : "ws") + "://localhost:" + config.wsPort());
    reply(session, "SERVER_HELLO", env.messageId(), payload);
  }

  private void authOperator(ClientSession session, Envelope env) throws SQLException {
    if (session.isAuthenticated()) {
      // H3: a session may authenticate exactly once. Re-authenticating an already
      // bound session could swap its identity while the registry's byDeviceId /
      // byOperator index still routes the old identity's traffic here. Force a
      // LOGOUT + fresh connection to change identity instead.
      audit.append(actor(session), "AUTH_OPERATOR_REJECTED", "already-authenticated", "DENIED", env.messageId());
      reply(session, "AUTH_RESULT", env.messageId(),
          Json.obj().put("ok", false).put("code", "ALREADY_AUTHENTICATED"));
      return;
    }
    String username = Json.text(env.payload(), "username");
    String password = Json.text(env.payload(), "password");
    if (rateLimited(session, env, "AUTH_OPERATOR_THROTTLED", username)) return;
    Optional<User> user = auth.authenticateOperator(username, password);
    if (user.isEmpty()) {
      authLimiter.recordFailure(remote(session));
      audit.append(null, "AUTH_OPERATOR_FAILURE", username, "DENIED", env.messageId());
      ObjectNode payload = Json.obj().put("ok", false).put("code", "AUTH_FAILED");
      reply(session, "AUTH_RESULT", env.messageId(), payload);
      return;
    }
    User u = user.get();
    Grants grants = rbac.grantsFor(u.id());
    audit.append(u.id(), "AUTH_OPERATOR_SUCCESS", u.role().name(), "OK", env.messageId());
    ObjectNode payload = Json.obj();
    payload.put("ok", true);
    payload.put("userId", u.id());
    payload.put("role", u.role().name());
    payload.put("sessionId", session.sessionId());
    payload.put("heartbeatIntervalMs", config.heartbeatIntervalMs());
    OffsiteNotificationService offsite = this.offsiteNotifier;
    if (offsite != null) {
      ObjectNode relayBoot = offsite.relayBootstrapForOperator(u.role());
      if (relayBoot != null) payload.set("offsiteRelay", relayBoot);
    }
    // Queue AUTH_RESULT BEFORE binding operator online so HEARTBEAT/INCIDENT_EVENT
    // can never overtake AUTH_RESULT on the wire (P2-F).
    reply(session, "AUTH_RESULT", env.messageId(), payload);
    if (!session.isClosed()) {
      session.bindOperator(u.id(), u.role(), grants);
      sessions.operatorOnline(session);
    }
  }

  private void authDevice(ClientSession session, Envelope env) throws SQLException {
    if (session.isAuthenticated()) {
      // H3: authenticate exactly once per session. Re-binding a different device
      // on a live session leaves the registry's stale byDeviceId entry routing the
      // previous device's ALERT_PUSH here (cross-device leak, trivial with the
      // shared demo credential). Require LOGOUT + reconnect to change device.
      audit.append(actor(session), "AUTH_DEVICE_REJECTED", "already-authenticated", "DENIED", env.messageId());
      reply(session, "AUTH_RESULT", env.messageId(),
          Json.obj().put("ok", false).put("code", "ALREADY_AUTHENTICATED"));
      return;
    }
    String deviceCode = Json.text(env.payload(), "deviceCode");
    String credential = Json.text(env.payload(), "credential");
    if (rateLimited(session, env, "AUTH_DEVICE_THROTTLED", deviceCode)) return;
    Optional<Device> device = auth.authenticateDevice(deviceCode, credential);
    if (device.isEmpty()) {
      authLimiter.recordFailure(remote(session));
      audit.append(null, "AUTH_DEVICE_FAILURE", deviceCode, "DENIED", env.messageId());
      ObjectNode payload = Json.obj().put("ok", false).put("code", "AUTH_FAILED");
      reply(session, "AUTH_RESULT", env.messageId(), payload);
      return;
    }
    Device d = device.get();
    ServerStore.DeviceInfo info = store.deviceInfo(d.id())
        .orElseThrow(() -> new IllegalStateException("device has no floor: " + d.id()));
    String zoneLabel = info.zoneCode() == null ? ""
        : store.zoneLabels(info.buildingId()).getOrDefault(info.zoneCode(), info.zoneCode());
    ObjectNode payload = Json.obj();
    payload.put("ok", true);
    payload.put("deviceId", d.id());
    payload.put("deviceCode", d.deviceCode());
    payload.put("buildingId", info.buildingId());
    payload.put("floorId", info.floorId());
    payload.put("floorNumber", info.floorNumber());
    payload.put("zoneCode", info.zoneCode() == null ? "" : info.zoneCode());
    payload.put("zoneLabel", zoneLabel);
    // Ed25519 key for multicast ALERT_HINT signatures — delivered only over this pinned TLS session
    payload.put("hintPublicKey", hintPublicKey);
    payload.put("sessionId", session.sessionId());
    payload.put("heartbeatIntervalMs", config.heartbeatIntervalMs());
    OffsiteNotificationService offsite = this.offsiteNotifier;
    if (offsite != null) {
      ObjectNode relayBoot = offsite.relayBootstrapForDevice();
      if (relayBoot != null) payload.set("offsiteRelay", relayBoot);
    }
    audit.append(d.id(), "AUTH_DEVICE_SUCCESS", info.zoneCode(), "OK", env.messageId());
    // Queue AUTH_RESULT BEFORE binding/registering online & resuming pending pushes
    // so AUTH_RESULT is guaranteed to be the first frame on the wire (V-P1-3, P2-F).
    reply(session, "AUTH_RESULT", env.messageId(), payload);
    if (!session.isClosed()) {
      session.bindDevice(d.id(),
          new DeviceLocation(d.id(), info.buildingId(), info.floorId(), info.zoneCode()),
          info.floorNumber(), info.zoneCode());
      sessions.deviceOnline(session);
      if (!session.isClosed()) {
        engine.resumeDevice(d.id());
      }
      status.recordLiveEvent("INFO", "DEVICE_ONLINE", d.deviceCode(),
          "Thiết bị kết nối trực tuyến (Tầng " + info.floorNumber() + " · " + info.zoneCode() + ")",
          info.floorNumber());
      status.connectivityChanged();
    }
  }

  /** Checked BEFORE the (deliberately slow) Argon2id verify, so guessing also cannot burn CPU. */
  private boolean rateLimited(ClientSession session, Envelope env, String action, String principal) {
    java.net.InetAddress ip = remote(session);
    if (authLimiter.allowed(ip)) return false;
    audit.append(null, action, principal, "DENIED", env.messageId());
    reply(session, "AUTH_RESULT", env.messageId(), Json.obj().put("ok", false).put("code", "RATE_LIMITED")
        .put("retryAfterSeconds", authLimiter.retryAfterSeconds(ip)));
    return true;
  }

  private java.net.InetAddress remote(ClientSession session) {
    if (session.socket() == null) return null;
    java.net.InetAddress addr = session.socket().getInetAddress();
    java.util.Map<Integer, java.net.InetAddress> forwarded = this.bridgeClientIps;
    if (addr != null && addr.isLoopbackAddress() && forwarded != null) {
      java.net.InetAddress real = forwarded.get(session.socket().getPort());
      if (real != null) return real;
    }
    return addr;
  }

  private void heartbeat(ClientSession session, Envelope env) {
    session.touchHeartbeat();
    if (session.kind() == ClientSession.Kind.DEVICE && session.deviceId() != null
        && env.payload() != null && env.payload().has("telemetry")) {
      status.recordDeviceTelemetry(session.deviceId(), env.payload().get("telemetry"));
    }
    reply(session, "HEARTBEAT_ACK", env.messageId(),
        Json.obj().put("serverTime", Json.ts(clock.instant()))
            .put("intervalMs", config.heartbeatIntervalMs()));
  }

  // ---- device commands ---------------------------------------------------------

  private void requireDevice(ClientSession session, Envelope env) {
    if (session.kind() != ClientSession.Kind.DEVICE) {
      throw new SecurityException("device session required");
    }
  }

  /** Same device pressing SOS again within this window is one report (button bounce / retries). */
  static final java.time.Duration SOS_DEDUP_WINDOW = java.time.Duration.ofSeconds(30);
  static final int MAX_SOS_DEDUP_ENTRIES = 2048;
  static final int MAX_PENDING_HW_TESTS = 64;
  static final int MAX_HW_TEST_SUMMARY_CHARS = 512;
  static final int MAX_HW_TEST_DETAILS_BYTES = 16_384;
  private static final int SOS_RATE_CAPACITY = 12;
  private static final long SOS_RATE_REFILL_MS = 5_000L;
  private static final int SOS_RATE_MAX_TRACKED = 4096;

  private static final class DeviceRateBucket {
    double tokens;
    long lastMs;
    DeviceRateBucket(double tokens, long nowMs) { this.tokens = tokens; this.lastMs = nowMs; }
  }

  private final java.util.Map<String, java.time.Instant> lastSosAt = new java.util.concurrent.ConcurrentHashMap<>();
  private final java.util.Map<String, String> lastSosId = new java.util.concurrent.ConcurrentHashMap<>();
  private final java.util.Map<String, DeviceRateBucket> sosRateBuckets = new java.util.concurrent.ConcurrentHashMap<>();

  private boolean allowDeviceSos(String deviceId, long nowMs) {
    if (sosRateBuckets.size() >= SOS_RATE_MAX_TRACKED && !sosRateBuckets.containsKey(deviceId)) {
      sosRateBuckets.entrySet().removeIf(e -> {
        DeviceRateBucket b = e.getValue();
        synchronized (b) {
          double added = (double) Math.max(0L, nowMs - b.lastMs) / SOS_RATE_REFILL_MS;
          if (added > 0) {
            b.tokens = Math.min(SOS_RATE_CAPACITY, b.tokens + added);
            b.lastMs = nowMs;
          }
          return b.tokens >= SOS_RATE_CAPACITY;
        }
      });
      if (sosRateBuckets.size() >= SOS_RATE_MAX_TRACKED) {
        String victim = null;
        long oldest = Long.MAX_VALUE;
        for (java.util.Map.Entry<String, DeviceRateBucket> e : sosRateBuckets.entrySet()) {
          if (e.getValue().lastMs < oldest) {
            oldest = e.getValue().lastMs;
            victim = e.getKey();
          }
        }
        if (victim != null) sosRateBuckets.remove(victim);
      }
    }
    DeviceRateBucket b = sosRateBuckets.computeIfAbsent(deviceId, k -> new DeviceRateBucket(SOS_RATE_CAPACITY, nowMs));
    synchronized (b) {
      double added = (double) Math.max(0L, nowMs - b.lastMs) / SOS_RATE_REFILL_MS;
      if (added > 0) {
        b.tokens = Math.min(SOS_RATE_CAPACITY, b.tokens + added);
        b.lastMs = nowMs;
      }
      if (b.tokens < 1.0) return false;
      b.tokens -= 1.0;
      return true;
    }
  }

  private void pruneSosDedup(java.time.Instant now) {
    if (lastSosAt.size() < 512) return;
    java.time.Instant cutoff = now.minus(SOS_DEDUP_WINDOW);
    for (java.util.Map.Entry<String, java.time.Instant> e : lastSosAt.entrySet()) {
      if (e.getValue().isBefore(cutoff)) {
        if (lastSosAt.remove(e.getKey(), e.getValue())) {
          lastSosId.remove(e.getKey());
        }
      }
    }
    while (lastSosAt.size() >= MAX_SOS_DEDUP_ENTRIES) {
      String oldestKey = null;
      java.time.Instant oldestAt = null;
      for (java.util.Map.Entry<String, java.time.Instant> e : lastSosAt.entrySet()) {
        if (oldestAt == null || e.getValue().isBefore(oldestAt)) {
          oldestAt = e.getValue();
          oldestKey = e.getKey();
        }
      }
      if (oldestKey == null) break;
      lastSosAt.remove(oldestKey);
      lastSosId.remove(oldestKey);
    }
  }

  /** Valid lifecycle statuses for SOS / Facility Reports (ADR-0005). */
  private static final java.util.Set<String> VALID_REPORT_STATUSES =
      java.util.Set.of("OPEN", "ACKNOWLEDGED", "IN_PROGRESS", "RESOLVED", "ESCALATED");

  /**
   * DEVICE_SOS {deviceId, reportType?, category?, kind?, affectedFloor?, affectedZone?,
   * affectedAsset?, note?}: submits either an urgent life-safety SOS Report (default,
   * backward compatible with ESP32-S3) or an operational Facility Report (ADR-0005).
   * Reporter location is ALWAYS taken from the authenticated TLS session, never from payload.
   */
  private void deviceSos(ClientSession session, Envelope env) {
    requireDevice(session, env);
    JsonNode p = env.payload();
    String deviceId = Json.text(p, "deviceId");
    if (!deviceId.equals(session.deviceId())) {
      replyError(session, env, "FORBIDDEN", "SOS for another device");
      return;
    }
    java.time.Instant now = clock.instant();
    if (!allowDeviceSos(deviceId, now.toEpochMilli())) {
      audit.append(deviceId, "DEVICE_SOS_THROTTLED", session.zoneCode(), "DENIED", env.messageId());
      replyOutcome(session, env, false, "RATE_LIMITED", "too many SOS/report submissions", null);
      return;
    }
    String rawType = Json.optText(p, "reportType", "SOS").trim().toUpperCase();
    String reportType = "FACILITY".equals(rawType) ? "FACILITY" : "SOS";
    String category = Json.optText(p, "category", "").trim();
    String kind = Json.optText(p, "kind", category.isEmpty() ? reportType : category).trim();
    if (kind.isEmpty()) kind = reportType;
    if (kind.length() > 64) kind = kind.substring(0, 64);
    if (category.isEmpty()) category = kind;
    if (category.length() > 64) category = category.substring(0, 64);
    String note = Json.optText(p, "note", "");
    int maxNote = "FACILITY".equals(reportType) ? 300 : 200;
    if (note.length() > maxNote) note = note.substring(0, maxNote);

    int affectedFloor = session.floorNumber();
    if (p.hasNonNull("affectedFloor") && p.get("affectedFloor").isIntegralNumber()) {
      int af = p.get("affectedFloor").asInt();
      if (af >= 1 && af <= 100) affectedFloor = af;
    }
    String affectedZone = Json.optText(p, "affectedZone", "").trim();
    if (affectedZone.length() > 32) affectedZone = affectedZone.substring(0, 32);
    if (affectedZone.isEmpty()) affectedZone = session.zoneCode();
    String affectedAsset = Json.optText(p, "affectedAsset", "").trim();
    if (affectedAsset.length() > 80) affectedAsset = affectedAsset.substring(0, 80);

    boolean manualEvac = SensorAutoEscalator.isManualEvacTrigger(reportType, category, kind, note);
    String dedupKey = manualEvac
        ? deviceId + "|SOS|MANUAL_EVAC"
        : ("FACILITY".equals(reportType)
            ? deviceId + "|FACILITY|" + category + "|" + affectedFloor + "|"
                + (affectedZone == null ? "" : affectedZone) + "|" + affectedAsset + "|" + note
            : deviceId + "|SOS|" + category.toUpperCase(java.util.Locale.ROOT));
    pruneSosDedup(now);
    java.time.Instant prev = lastSosAt.get(dedupKey);
    boolean duplicate = prev != null && prev.plus(SOS_DEDUP_WINDOW).isAfter(now);
    String reportId = duplicate ? lastSosId.get(dedupKey) : Json.uuid();
    final String fCategory = category;
    final String fKind = kind;
    final int fAffectedFloor = affectedFloor;
    final String fAffectedZone = affectedZone;
    final String fAffectedAsset = affectedAsset;
    final String fNote = note;
    ObjectNode detail;
    if (!duplicate) {
      lastSosAt.put(dedupKey, now);
      lastSosId.put(dedupKey, reportId);
      detail = status.recordFieldReport(reportId, deviceId, session.floorNumber(), session.zoneCode(),
          reportType, fCategory, fKind, fAffectedFloor, fAffectedZone, fAffectedAsset, fNote, now);
      LOG.warn("{} from device {} floor {} zone {} affected={}/{} category={} note={}",
          reportType, deviceId, session.floorNumber(), session.zoneCode(),
          fAffectedFloor, fAffectedZone, fCategory, fNote);
    } else {
      detail = status.findReport(reportId).orElseGet(() -> status.formatFieldReport(
          reportId, deviceId, session.floorNumber(), session.zoneCode(),
          reportType, fCategory, fKind, fAffectedFloor, fAffectedZone, fAffectedAsset, fNote, now));
    }
    // Always store full structured fields in audit_events (no secrets) so restarts recover intact
    if (!detail.has("zoneCode")) detail.put("zoneCode", session.zoneCode() == null ? "" : session.zoneCode());
    if (!detail.has("zoneLabel")) detail.put("zoneLabel", "");
    if (!detail.has("note")) detail.put("note", note);
    audit.append(deviceId, "DEVICE_SOS", session.zoneCode(), duplicate ? "DUPLICATE" : "OK",
        env.messageId(), detail);
    ObjectNode sensorOutcome = null;
    SensorAutoEscalator esc = this.sensorEscalator;
    if (!duplicate && esc != null) {
      sensorOutcome = esc.onSensorSos(
          reportId,
          deviceId,
          detail.path("deviceCode").asText(deviceId),
          session.floorNumber(),
          session.zoneCode(),
          detail.path("zoneLabel").asText(""),
          reportType,
          fCategory,
          fKind,
          fNote);
      // Refresh report detail in case INSTANT mode updated status to ESCALATED
      detail = status.findReport(reportId).orElse(detail);
    }
    if (!duplicate) {
      OffsiteNotificationService offsite = this.offsiteNotifier;
      if (offsite != null) {
        try {
          SensorAutoEscalator curEsc = this.sensorEscalator;
          boolean sim = curEsc == null || curEsc.systemMode() != SensorAutoEscalator.SystemMode.LIVE;
          int evFloor = detail.path("affectedFloor").asInt(session.floorNumber());
          String evZone = detail.path("affectedZone").asText(session.zoneCode() == null ? "" : session.zoneCode());
          String evZoneLabel = detail.path("affectedZoneLabel").asText(detail.path("zoneLabel").asText(""));
          offsite.onFieldReport(
              reportId, reportType, fCategory, null,
              deviceId, detail.path("deviceCode").asText(deviceId),
              evFloor > 0 ? evFloor : null, evZone, evZoneLabel, fNote, sim);
        } catch (RuntimeException e) {
          LOG.warn("offsite field report hook failed reportId={}: {}", reportId, e.toString());
        }
      }
      notifyStateChanged();
    }
    ObjectNode payload = Json.obj();
    payload.put("ok", true);
    payload.put("duplicate", duplicate);
    payload.put("sosId", reportId);
    payload.put("reportId", reportId);
    payload.put("reportType", reportType);
    payload.put("status", detail.path("status").asText("OPEN"));
    if (sensorOutcome != null) {
      sensorOutcome.fields().forEachRemaining(e -> payload.set(e.getKey(), e.getValue()));
    }
    payload.set("report", detail);
    reply(session, "COMMAND_RESULT", env.messageId(), payload);
  }

  /** Lists SOS and Facility Reports (scoped by RBAC for operators; own reports + optional topology for devices). */
  private void reportList(ClientSession session, Envelope env) throws SQLException {
    JsonNode p = env.payload();
    String reportType = Json.optText(p, "reportType", null);
    String statusFilter = Json.optText(p, "status", null);
    int limit = Json.optInt(p, "limit", 100);
    Integer floorFilter = null;
    if (p.hasNonNull("floorNumber") && p.get("floorNumber").isIntegralNumber()) {
      int fn = p.get("floorNumber").asInt();
      if (fn > 0) floorFilter = fn;
    }
    ObjectNode extra = Json.obj();
    if (session.kind() == ClientSession.Kind.DEVICE) {
      ArrayNode own = status.listReports(reportType, statusFilter, session.deviceId(), floorFilter, null, limit);
      boolean includeZones = Json.optBool(p, "includeZones", false);
      if (includeZones) {
        ArrayNode floors = store.listFloors(config.buildingId());
        ArrayNode zones = store.listZones(config.buildingId());
        extra.set("floors", floors);
        extra.set("zones", zones);
      }
      fitArrayToFrameBudget(extra, "reports", own, remainingArrayBudget(env, extra, MAX_REPLY_ARRAY_BYTES));
      replyOutcome(session, env, true, null, null, extra);
      return;
    }
    requireOperator(session);
    Role role = session.role();
    String buildingId = config.buildingId();
    Grants grants = freshGrants(session);
    if (role == Role.EMPLOYEE || role == Role.DEVICE
        || (role != Role.SYSTEM_ADMIN && !RbacService.hasAnyGrantInBuilding(grants, buildingId))) {
      forbidden(session, env, buildingId, "REPORT_LIST");
      return;
    }
    java.util.Set<Integer> allowedFloors = role == Role.FLOOR_MANAGER
        ? grantedFloorNumbers(session, buildingId, grants) : null;
    ArrayNode reports = status.listReports(reportType, statusFilter, null, floorFilter, allowedFloors, limit);
    fitArrayToFrameBudget(extra, "reports", reports, remainingArrayBudget(env, extra, MAX_REPLY_ARRAY_BYTES));
    replyOutcome(session, env, true, null, null, extra);
  }

  /** Operator/Admin updates lifecycle status of a field report, audits it, and pushes live update to device. */
  private void reportStatusUpdate(ClientSession session, Envelope env) throws SQLException {
    requireOperator(session);
    Role role = session.role();
    String buildingId = config.buildingId();
    Grants grants = freshGrants(session);
    if (role == Role.EMPLOYEE || role == Role.DEVICE
        || (role != Role.SYSTEM_ADMIN && !RbacService.hasAnyGrantInBuilding(grants, buildingId))) {
      forbidden(session, env, buildingId, "REPORT_STATUS_UPDATE");
      return;
    }
    JsonNode p = env.payload();
    String reportId = Json.text(p, "reportId").trim();
    String newStatus = Json.text(p, "status").trim().toUpperCase();
    if (!VALID_REPORT_STATUSES.contains(newStatus)) {
      replyOutcome(session, env, false, "BAD_REQUEST", "invalid report status: " + newStatus, null);
      return;
    }
    String operatorNote = Json.optText(p, "operatorNote", "").trim();
    if (operatorNote.length() > 300) operatorNote = operatorNote.substring(0, 300);
    String escalatedAlertId = Json.optText(p, "escalatedAlertId", "").trim();
    if (escalatedAlertId.length() > 64) escalatedAlertId = escalatedAlertId.substring(0, 64);

    Optional<ObjectNode> existingOpt = status.findReport(reportId);
    if (existingOpt.isEmpty()) {
      replyOutcome(session, env, false, "NOT_FOUND", "unknown report: " + reportId, null);
      return;
    }
    ObjectNode existing = existingOpt.get();
    if (role == Role.FLOOR_MANAGER) {
      java.util.Set<Integer> allowedFloors = grantedFloorNumbers(session, buildingId, grants);
      int senderFloor = existing.path("floorNumber").asInt(0);
      int affectedFloor = existing.path("affectedFloor").asInt(senderFloor);
      if (!allowedFloors.contains(senderFloor) && !allowedFloors.contains(affectedFloor)) {
        forbidden(session, env, buildingId, "REPORT_STATUS_UPDATE");
        return;
      }
    }
    String updatedBy = users.findById(session.userId()).map(User::username).orElse(session.userId());
    java.time.Instant now = clock.instant();
    ObjectNode updated = status.updateReportStatus(reportId, newStatus, updatedBy,
        operatorNote.isEmpty() ? null : operatorNote,
        escalatedAlertId.isEmpty() ? null : escalatedAlertId, now).orElse(existing);
    SensorAutoEscalator esc = this.sensorEscalator;
    if (esc != null) {
      esc.onReportStatusChangedExternally(reportId, newStatus);
    }

    ObjectNode auditDetail = Json.obj()
        .put("reportId", reportId)
        .put("reportType", updated.path("reportType").asText("SOS"))
        .put("status", newStatus)
        .put("updatedBy", updatedBy)
        .put("updatedAt", Json.ts(now));
    if (!operatorNote.isEmpty()) auditDetail.put("operatorNote", operatorNote);
    if (!escalatedAlertId.isEmpty()) auditDetail.put("escalatedAlertId", escalatedAlertId);
    audit.append(session.userId(), "REPORT_STATUS_UPDATE",
        updated.path("affectedZone").asText(updated.path("zoneCode").asText(buildingId)),
        "OK", env.messageId(), auditDetail);
    notifyStateChanged();

    // Push live status feedback to originating Device if currently online
    String deviceId = updated.path("deviceId").asText("");
    if (!deviceId.isBlank()) {
      ClientSession devSession = sessions.deviceSession(deviceId);
      if (devSession != null) {
        ObjectNode pushPayload = Json.obj();
        pushPayload.set("report", updated);
        devSession.send(Priority.WARNING, new Envelope(Protocol.VERSION, "REPORT_UPDATE",
            Json.uuid(), env.messageId(), Json.ts(now), pushPayload));
      }
    }
    ObjectNode extra = Json.obj();
    extra.set("report", updated);
    replyOutcome(session, env, true, null, null, extra);
  }

  private java.util.Set<Integer> grantedFloorNumbers(ClientSession session, String buildingId,
                                                     Grants grants) throws SQLException {
    java.util.Set<Integer> allowed = new java.util.HashSet<>();
    for (JsonNode f : store.listFloors(buildingId)) {
      int floorNumber = f.path("floorNumber").asInt(0);
      String floorId = f.path("floorId").asText(null);
      if (floorId != null && rbac.canPublish(session.role(), grants, buildingId, floorId)) {
        allowed.add(floorNumber);
      }
    }
    return allowed;
  }

  private void ack(ClientSession session, Envelope env, AckKind kind) throws SQLException {
    requireDevice(session, env);
    JsonNode p = env.payload();
    String alertId = Json.text(p, "alertId");
    String deliveryId = kind == AckKind.CANCEL
        ? Json.optText(p, "deliveryId", null)
        : Json.text(p, "deliveryId");
    int revision = Json.optInt(p, "revision", -1);
    String deviceId = Json.text(p, "deviceId");
    if (!deviceId.equals(session.deviceId())) {
      replyError(session, env, "FORBIDDEN", "ack for another device");
      return;
    }
    if (kind == AckKind.CANCEL) {
      Optional<Alert> alertOpt = alertRepo.findById(alertId);
      if (alertOpt.isEmpty()) {
        replyError(session, env, "NOT_FOUND", "unknown alert: " + alertId);
        return;
      }
      aegis.persistence.AlertState state = alertOpt.get().state();
      if (state != aegis.persistence.AlertState.CANCELLED
          && state != aegis.persistence.AlertState.EXPIRED) {
        replyError(session, env, "CONFLICT", "cannot ACK_CANCEL alert in state " + state);
        return;
      }
    }
    Optional<Delivery> deliveryOpt;
    if (deliveryId != null && !deliveryId.isBlank()) {
      deliveryOpt = deliveries.findById(deliveryId);
    } else if (kind == AckKind.CANCEL) {
      deliveryOpt = store.deliveryFor(alertId, revision, deviceId);
      if (deliveryOpt.isPresent()) {
        deliveryId = deliveryOpt.get().id();
      }
    } else {
      deliveryOpt = Optional.empty();
    }
    if (deliveryOpt.isEmpty()
        || !deliveryOpt.get().alertId().equals(alertId)
        || deliveryOpt.get().revision() != revision
        || !deliveryOpt.get().deviceId().equals(deviceId)) {
      replyError(session, env, "NOT_FOUND", "unknown delivery for alert/revision/device");
      return;
    }
    // S-01: recordAck returns the inserted flag (ON CONFLICT DO NOTHING means a
    // duplicate no longer throws UNIQUE) — duplicate = ack kind already recorded.
    // Any userId in the payload is ignored: a device cannot prove who pressed its button.
    boolean inserted = deliveries.recordAck(deviceId, alertId, revision, deliveryId, kind, null);
    boolean duplicate = !inserted;
    engine.onAck(alertId, deliveryId, revision, deviceId, kind, clock.instant());
    audit.append(deviceId, "ACK_" + kind.name(), alertId, duplicate ? "DUPLICATE" : "OK",
        env.correlationId() == null ? env.messageId() : env.correlationId(),
        Json.obj().put("deliveryId", deliveryId).put("revision", revision));
    if (inserted) notifyStateChanged();
    DeliveryStateView state = new DeliveryStateView(deliveries.findById(deliveryId).orElseThrow());
    ObjectNode payload = Json.obj();
    payload.put("ok", true);
    payload.put("duplicate", duplicate);
    payload.put("alertId", alertId);
    payload.put("deliveryId", deliveryId);
    payload.put("state", state.name());
    reply(session, "COMMAND_RESULT", env.messageId(), payload);
  }

  /** Small helper to read the post-ack state without leaking the record type. */
  private record DeliveryStateView(Delivery delivery) {
    String name() { return delivery.state().name(); }
  }

  private void syncRequest(ClientSession session, Envelope env) throws SQLException {
    requireDevice(session, env);
    java.util.Map<String, Integer> known = new java.util.HashMap<>();
    JsonNode kr = env.payload().path("knownRevisions");
    if (kr.isObject()) {
      kr.fields().forEachRemaining(e ->
          known.put(e.getKey(), e.getValue().isIntegralNumber() ? e.getValue().asInt() : 0));
    }
    java.util.List<ObjectNode> frames = sync.syncResult(session.deviceId(), known);
    audit.append(session.deviceId(), "SYNC", null, "OK", env.messageId());
    for (ObjectNode payload : frames) reply(session, "SYNC_RESULT", env.messageId(), payload);
  }

  /** Grants are re-read from the DB on every privileged command so revocation is immediate. */
  private Grants freshGrants(ClientSession session) throws SQLException {
    return rbac.grantsFor(session.userId());
  }

  private void requireOperator(ClientSession session) {
    if (session.kind() != ClientSession.Kind.OPERATOR) {
      throw new SecurityException("operator session required");
    }
  }

  private void incidentCreate(ClientSession session, Envelope env) throws SQLException {
    requireOperator(session);
    JsonNode p = env.payload();
    String buildingId = Json.optText(p, "buildingId", config.buildingId());
    String kind = Json.text(p, "kind");
    String summary = Json.text(p, "summary");
    boolean simulation = Json.optBool(p, "simulation", true);
    if (!rbac.canPublish(session.role(), freshGrants(session), buildingId, null)) {
      forbidden(session, env, buildingId, "INCIDENT_CREATE");
      return;
    }
    IncidentService.Outcome outcome = incidents.create(session.userId(), buildingId, kind, summary,
        simulation, env.messageId());
    if (outcome.ok()) notifyStateChanged();
    replyOutcome(session, env, outcome.ok(), outcome.code(), outcome.message(),
        Json.obj().put("incidentId", outcome.incidentId() == null ? "" : outcome.incidentId())
            .put("state", outcome.state() == null ? "" : outcome.state()));
  }

  private void incidentTransition(ClientSession session, Envelope env) throws SQLException {
    requireOperator(session);
    JsonNode p = env.payload();
    String incidentId = Json.text(p, "incidentId");
    String state = Json.text(p, "state");
    Optional<ServerStore.IncidentRow> row = store.findIncident(incidentId);
    if (row.isEmpty()) {
      replyError(session, env, "NOT_FOUND", "unknown incident: " + incidentId);
      return;
    }
    if (!rbac.canPublish(session.role(), freshGrants(session), row.get().buildingId(), null)) {
      forbidden(session, env, row.get().buildingId(), "INCIDENT_TRANSITION");
      return;
    }
    IncidentService.Outcome outcome = incidents.transition(session.userId(), incidentId, state,
        env.messageId());
    if (outcome.ok()) notifyStateChanged();
    replyOutcome(session, env, outcome.ok(), outcome.code(), outcome.message(),
        Json.obj().put("incidentId", incidentId).put("state", outcome.state() == null ? "" : outcome.state()));
  }

  private void alertPublish(ClientSession session, Envelope env) throws SQLException {
    requireOperator(session);
    JsonNode p = env.payload();
    String requestId = Json.text(p, "requestId");
    String buildingId = Json.optText(p, "buildingId", config.buildingId());
    Integer floorNumber = p.hasNonNull("floorNumber") ? Json.optInt(p, "floorNumber", 0) : null;
    String zoneCode = Json.optText(p, "zoneCode", null);
    String category = Json.text(p, "category");
    Priority priority = parsePriority(Json.text(p, "priority"));
    String title = Json.text(p, "title");
    String instruction = Json.text(p, "instruction");
    boolean simulation = Json.optBool(p, "simulation", true);
    String urgency = Json.optText(p, "urgency", CapXml.defaultUrgency(category, priority));
    String severity = Json.optText(p, "severity", CapXml.defaultSeverity(category, priority));
    String certainty = Json.optText(p, "certainty", "Observed");
    String incidentId = Json.optText(p, "incidentId", null);
    java.time.Instant expiresAt = Json.optInstant(p, "expiresAt");
    Boolean onlineOnly = p.hasNonNull("onlineOnly") ? p.get("onlineOnly").asBoolean() : null;

    AlertService.Scope scope = alertService.resolveScope(buildingId, floorNumber, zoneCode);
    if (!rbac.canPublish(session.role(), freshGrants(session), buildingId, scope.floorId())) {
      forbidden(session, env, buildingId, "ALERT_PUBLISH");
      return;
    }
    AlertService.CommandOutcome outcome = alertService.publish(requestId, session.userId(), incidentId,
        scope, category, priority, title, instruction, simulation, urgency, severity, certainty,
        expiresAt, env.messageId(), onlineOnly);
    ObjectNode extra = Json.obj();
    if (outcome.alertId() != null) {
      extra.put("alertId", outcome.alertId());
      extra.put("revision", outcome.revision());
      extra.put("deliveryCount", outcome.deliveryCount());
      extra.put("duplicate", outcome.duplicate());
      if (outcome.ok() && !outcome.duplicate()) {
        status.recordLiveEvent(
            priority == Priority.CRITICAL || priority == Priority.EMERGENCY ? "CRITICAL" : "INFO",
            "ALERT_PUBLISH", category,
            "Phát cảnh báo [" + priority.name() + "] " + title + " (" + outcome.deliveryCount() + " thiết bị)",
            scope.floorNumber() != null ? scope.floorNumber() : 0);
      }
    }
    replyOutcome(session, env, outcome.ok(), outcome.code(), outcome.message(), extra);
  }

  private void alertUpdate(ClientSession session, Envelope env) throws SQLException {
    requireOperator(session);
    JsonNode p = env.payload();
    String requestId = Json.text(p, "requestId");
    String alertId = Json.text(p, "alertId");
    Optional<Alert> alert = alertRepo.findById(alertId);
    if (alert.isEmpty()) {
      replyError(session, env, "NOT_FOUND", "unknown alert: " + alertId);
      return;
    }
    if (!rbacForAlert(session, env, alert.get(), "ALERT_UPDATE")) return;
    AlertService.CommandOutcome outcome = alertService.update(requestId, session.userId(), alertId,
        Json.optText(p, "title", null), Json.optText(p, "instruction", null), env.messageId());
    ObjectNode extra = Json.obj();
    if (outcome.alertId() != null) {
      extra.put("alertId", outcome.alertId());
      extra.put("revision", outcome.revision());
      extra.put("deliveryCount", outcome.deliveryCount());
      extra.put("duplicate", outcome.duplicate());
      if (outcome.ok() && !outcome.duplicate()) {
        int evFloor = store.alertScope(outcome.alertId()).map(ServerStore.AlertScope::floorNumber).orElse(0);
        status.recordLiveEvent("INFO", "ALERT_UPDATE", outcome.alertId(),
            "Cập nhật cảnh báo (bản " + outcome.revision() + ")", evFloor == 0 ? 0 : evFloor);
      }
    }
    replyOutcome(session, env, outcome.ok(), outcome.code(), outcome.message(), extra);
  }

  private void alertCancel(ClientSession session, Envelope env) throws SQLException {
    requireOperator(session);
    JsonNode p = env.payload();
    String requestId = Json.text(p, "requestId");
    String alertId = Json.text(p, "alertId");
    Optional<Alert> alert = alertRepo.findById(alertId);
    if (alert.isEmpty()) {
      replyError(session, env, "NOT_FOUND", "unknown alert: " + alertId);
      return;
    }
    if (!rbacForAlert(session, env, alert.get(), "ALERT_CANCEL")) return;
    AlertService.CommandOutcome outcome = alertService.cancel(requestId, session.userId(), alertId,
        Json.optText(p, "reason", ""), env.messageId());
    ObjectNode extra = Json.obj();
    if (outcome.alertId() != null) {
      extra.put("alertId", outcome.alertId());
      extra.put("revision", outcome.revision());
      extra.put("duplicate", outcome.duplicate());
      if (outcome.ok() && !outcome.duplicate()) {
        // Allow immediate re-trigger of physical SOS hold-3s after Admin cancels/clears an active evacuation.
        lastSosAt.keySet().removeIf(k -> {
          if (k.endsWith("|SOS|MANUAL_EVAC") || k.endsWith("|SOS|SOS")) {
            lastSosId.remove(k);
            return true;
          }
          return false;
        });
        SensorAutoEscalator esc = this.sensorEscalator;
        if (esc != null) esc.clearManualEvacCooldown();
        int evFloor = store.alertScope(outcome.alertId()).map(ServerStore.AlertScope::floorNumber).orElse(0);
        status.recordLiveEvent("OK", "ALERT_CANCEL", outcome.alertId(),
            "Đã tắt/hủy cảnh báo" + (Json.optText(p, "reason", "").isBlank()
                ? "" : ": " + Json.optText(p, "reason", "")), evFloor);
      }
    }
    replyOutcome(session, env, outcome.ok(), outcome.code(), outcome.message(), extra);
  }

  /** Who has and has not confirmed an alert; scoped like cancelling it. */
  private void alertStatus(ClientSession session, Envelope env) throws SQLException {
    requireOperator(session);
    String alertId = Json.text(env.payload(), "alertId");
    Optional<Alert> alert = alertRepo.findById(alertId);
    if (alert.isEmpty()) {
      replyError(session, env, "NOT_FOUND", "unknown alert: " + alertId);
      return;
    }
    if (!rbacForAlert(session, env, alert.get(), "ALERT_STATUS")) return;
    replyOutcome(session, env, true, null, null, alertStatus(alert.get(), env));
  }

  private ObjectNode alertStatus(Alert alert, Envelope req) throws SQLException {
    int received = 0;
    int userAcked = 0;
    int failed = 0;
    ArrayNode allUnconfirmed = Json.MAPPER.createArrayNode();
    java.util.List<ServerStore.DeviceStatus> rows = store.deviceStatuses(alert.id(), alert.currentRevision());
    for (ServerStore.DeviceStatus row : rows) {
      if (row.received()) received++;
      if (row.userAcked()) userAcked++;
      if ("FAILED".equals(row.state())) failed++;
      if (row.userAcked()) continue;
      allUnconfirmed.addObject().put("deviceCode", row.deviceCode()).put("floorNumber", row.floorNumber())
          .put("zoneCode", row.zoneCode()).put("zoneLabel", row.zoneLabel())
          .put("state", row.state()).put("received", row.received())
          .put("attempts", row.attempts());
    }
    ObjectNode out = Json.obj();
    out.put("alertId", alert.id()).put("revision", alert.currentRevision()).put("state", alert.state().name())
        .put("targeted", rows.size()).put("received", received).put("userAcked", userAcked)
        .put("failed", failed);
    store.alertScope(alert.id()).ifPresent(sc -> {
      if (sc.floorNumber() != null) out.put("floorNumber", sc.floorNumber());
      if (sc.zoneCode() != null) out.put("zoneCode", sc.zoneCode());
    });
    fitArrayToFrameBudget(out, "unconfirmed", allUnconfirmed,
        remainingArrayBudget(req, out, MAX_REPLY_ARRAY_BYTES));
    return out;
  }

  /** RBAC for update/cancel/status: the alert's building + its published floor scope. */
  private boolean rbacForAlert(ClientSession session, Envelope env, Alert alert, String action)
      throws SQLException {
    String floorId = null;
    Optional<aegis.persistence.AlertRevision> revision =
        alertRepo.findRevision(alert.id(), alert.currentRevision());
    if (revision.isPresent()) {
      JsonNode meta;
      try {
        meta = Json.MAPPER.readTree(revision.get().metadataJson());
      } catch (Exception e) {
        meta = Json.obj();
      }
      JsonNode scope = meta.path("scope");
      if (scope.hasNonNull("floorNumber")) {
        floorId = store.floorId(alert.buildingId(), scope.get("floorNumber").asInt()).orElse(null);
      }
    }
    if (!rbac.canPublish(session.role(), freshGrants(session), alert.buildingId(), floorId)) {
      forbidden(session, env, alert.buildingId(), action);
      return false;
    }
    return true;
  }

  private void statusSubscribe(ClientSession session, Envelope env) throws SQLException {
    requireOperator(session);
    // S-05 (SECURITY.md §4.2): the read plane is role/scope-gated — EMPLOYEE has
    // no access; SECOPS reads a granted building; FLOOR_MANAGER only granted floors.
    Role role = session.role();
    String buildingId = config.buildingId();
    Grants grants = freshGrants(session);
    if (role == Role.EMPLOYEE || role == Role.DEVICE
        || (role != Role.SYSTEM_ADMIN && !RbacService.hasAnyGrantInBuilding(grants, buildingId))) {
      forbidden(session, env, buildingId, "STATUS_SUBSCRIBE");
      return;
    }
    ObjectNode snapshot = status.snapshot();
    if (role == Role.FLOOR_MANAGER) {
      scopeSnapshotToGrants(snapshot, session, buildingId, grants);
    }
    trimSnapshotToFrameBudget(snapshot, env);
    reply(session, "STATUS_SNAPSHOT", env.messageId(), snapshot);
  }

  private void trimSnapshotToFrameBudget(ObjectNode snapshot, Envelope env) {
    if (utf8Bytes(snapshot) <= MAX_REPLY_PAYLOAD_BYTES) return;
    // Trim auxiliary arrays first so critical activeAlerts stay intact whenever possible.
    String[] trimOrder = {"liveEvents", "deviceTelemetry", "facilityReports", "sosReports", "activeAlerts"};
    for (String field : trimOrder) {
      if (utf8Bytes(snapshot) <= MAX_REPLY_PAYLOAD_BYTES) break;
      if (snapshot.get(field) instanceof ArrayNode arr) {
        snapshot.remove(field);
        int budget = remainingArrayBudget(env, snapshot, MAX_REPLY_ARRAY_BYTES);
        ArrayNode fitted = fitArrayBytes(arr, budget);
        snapshot.set(field, fitted);
        if (fitted.size() < arr.size()) {
          snapshot.put("truncated", true);
        }
      }
    }
  }

  /** Filters floors + activeAlerts + sosReports down to the operator's granted floors (S-05). */
  private void scopeSnapshotToGrants(ObjectNode snapshot, ClientSession session, String buildingId,
                                     Grants grants) throws SQLException {
    java.util.Set<Integer> allowedFloors = new java.util.HashSet<>();
    ArrayNode keptFloors = Json.MAPPER.createArrayNode();
    for (JsonNode f : snapshot.get("floors")) {
      int floorNumber = f.get("floorNumber").asInt();
      String floorId = store.floorId(buildingId, floorNumber).orElse(null);
      if (floorId != null
          && rbac.canPublish(session.role(), grants, buildingId, floorId)) {
        keptFloors.add(f);
        allowedFloors.add(floorNumber);
      }
    }
    snapshot.set("floors", keptFloors);
    ArrayNode keptAlerts = Json.MAPPER.createArrayNode();
    for (JsonNode a : snapshot.get("activeAlerts")) {
      int scopeFloor = a.has("scopeFloorNumber")
          ? a.path("scopeFloorNumber").asInt(0)
          : a.path("floorNumber").asInt(0);
      // scopeFloorNumber 0 = building-wide alert: visible to every granted floor
      if (scopeFloor == 0 || allowedFloors.contains(scopeFloor)) keptAlerts.add(a);
    }
    snapshot.set("activeAlerts", keptAlerts);
    JsonNode sos = snapshot.get("sosReports");
    if (sos != null) {
      ArrayNode keptSos = Json.MAPPER.createArrayNode();
      for (JsonNode r : sos) {
        int sf = r.path("floorNumber").asInt(0);
        int af = r.path("affectedFloor").asInt(sf);
        if (allowedFloors.contains(sf) || allowedFloors.contains(af)) keptSos.add(r);
      }
      snapshot.set("sosReports", keptSos);
    }
    JsonNode fac = snapshot.get("facilityReports");
    if (fac != null) {
      ArrayNode keptFac = Json.MAPPER.createArrayNode();
      for (JsonNode r : fac) {
        int sf = r.path("floorNumber").asInt(0);
        int af = r.path("affectedFloor").asInt(sf);
        if (allowedFloors.contains(sf) || allowedFloors.contains(af)) keptFac.add(r);
      }
      snapshot.set("facilityReports", keptFac);
    }
    JsonNode pending = snapshot.get("pendingSensorCountdowns");
    if (pending != null) {
      ArrayNode keptPending = Json.MAPPER.createArrayNode();
      for (JsonNode p : pending) {
        if (allowedFloors.contains(p.path("floorNumber").asInt(0))) keptPending.add(p);
      }
      snapshot.set("pendingSensorCountdowns", keptPending);
    }
    JsonNode telemetry = snapshot.get("deviceTelemetry");
    if (telemetry != null) {
      ArrayNode keptTel = Json.MAPPER.createArrayNode();
      for (JsonNode t : telemetry) {
        if (allowedFloors.contains(t.path("floorNumber").asInt(0))) keptTel.add(t);
      }
      snapshot.set("deviceTelemetry", keptTel);
    }
    JsonNode events = snapshot.get("liveEvents");
    if (events != null) {
      ArrayNode keptEvents = Json.MAPPER.createArrayNode();
      for (JsonNode ev : events) {
        int evFloor = ev.path("floorNumber").asInt(0);
        if (evFloor == 0 || allowedFloors.contains(evFloor)) keptEvents.add(ev);
      }
      snapshot.set("liveEvents", keptEvents);
    }
  }

  // ---- replies ---------------------------------------------------------------------

  private static Priority parsePriority(String raw) {
    try {
      return Priority.valueOf(raw);
    } catch (IllegalArgumentException e) {
      throw new Json.BadPayload("unknown priority: " + raw);
    }
  }

  /** SOP templates + realistic room/zone labels for operator UIs (any authenticated operator). */
  private void templateList(ClientSession session, Envelope env) throws SQLException {
    requireOperator(session);
    ObjectNode extra = Json.obj();
    extra.put("buildingId", config.buildingId());
    ArrayNode templates = store.listTemplates();
    ArrayNode floors = store.listFloors(config.buildingId());
    ArrayNode zones = store.listZones(config.buildingId());

    int rem = remainingArrayBudget(env, extra, MAX_REPLY_ARRAY_BYTES);
    int flrAndZoneBytes = utf8Bytes(floors) + utf8Bytes(zones) + 32;
    int tplBudget = Math.max(2, rem - Math.min(rem / 2, flrAndZoneBytes));
    ArrayNode fittedTemplates = fitArrayBytes(templates, tplBudget);
    extra.set("templates", fittedTemplates);

    rem = remainingArrayBudget(env, extra, MAX_REPLY_ARRAY_BYTES);
    int zoneBytes = utf8Bytes(zones) + 16;
    int flrBudget = Math.max(2, rem - Math.min(rem / 2, zoneBytes));
    ArrayNode fittedFloors = fitArrayBytes(floors, flrBudget);
    extra.set("floors", fittedFloors);

    rem = remainingArrayBudget(env, extra, MAX_REPLY_ARRAY_BYTES);
    ArrayNode fittedZones = fitArrayBytes(zones, rem);
    extra.set("zones", fittedZones);

    boolean truncated = fittedTemplates.size() < templates.size()
        || fittedFloors.size() < floors.size()
        || fittedZones.size() < zones.size();
    extra.put("truncated", truncated);
    replyOutcome(session, env, true, null, null, extra);
  }

  /** SYSTEM_ADMIN read surface + Scoped-RBAC sensor auto-escalation controls over TLS. */
  private void adminQuery(ClientSession session, Envelope env) throws SQLException {
    requireOperator(session);
    JsonNode p = env.payload();
    String kind = Json.text(p, "kind").trim().toUpperCase();
    if ("SENSOR_POLICY_GET".equals(kind)
        || "SENSOR_POLICY_SET".equals(kind)
        || "SENSOR_COUNTDOWN_DISMISS".equals(kind)
        || "SENSOR_COUNTDOWN_FIRE".equals(kind)) {
      handleSensorPolicyCommand(session, env, kind, p);
      return;
    }
    if ("OFFSITE_RELAY_BOOTSTRAP".equals(kind)) {
      OffsiteNotificationService offsite = this.offsiteNotifier;
      if (session.role() == Role.DEVICE
          || (session.role() == Role.EMPLOYEE
              && offsite != null
              && !OffsiteConfig.AUDIENCE_ALL.equals(offsite.config().relayAudience()))) {
        forbidden(session, env, config.buildingId(), kind);
        return;
      }
      ObjectNode extra = Json.obj().put("kind", kind);
      ObjectNode boot = offsite != null
          ? offsite.relayBootstrapForQuery(session.role())
          : Json.obj().put("enabled", false).put("buildingId", config.buildingId());
      extra.set("offsiteRelay", boot);
      replyOutcome(session, env, true, null, null, extra);
      return;
    }
    if (session.role() != Role.SYSTEM_ADMIN) {
      forbidden(session, env, config.buildingId(), "ADMIN_QUERY");
      return;
    }
    ObjectNode extra = Json.obj();
    extra.put("kind", kind);
    switch (kind) {
      case "OVERVIEW" -> {
        ObjectNode ov = store.overviewCounts(config.buildingId(), sessions.onlineDeviceCount());
        ov.fields().forEachRemaining(e -> extra.set(e.getKey(), e.getValue()));
      }
      case "USERS" -> fitArrayToFrameBudget(extra, "users", store.listUsers(),
          remainingArrayBudget(env, extra, MAX_REPLY_ARRAY_BYTES));
      case "GRANTS" -> fitArrayToFrameBudget(extra, "grants", store.listGrants(),
          remainingArrayBudget(env, extra, MAX_REPLY_ARRAY_BYTES));
      case "DEVICES" -> {
        java.util.Set<String> online = new java.util.HashSet<>();
        for (ClientSession s : sessions.deviceSessions()) {
          if (s.deviceId() != null) online.add(s.deviceId());
        }
        boolean onlyEnabled = Json.optBool(p, "onlyEnabled", false);
        boolean onlyOnline = Json.optBool(p, "onlyOnline", false);
        int limit = Json.optInt(p, "limit", 200);
        String query = Json.optText(p, "query", null);
        Integer floorNumber = null;
        if (p.hasNonNull("floorNumber")) {
          JsonNode fn = p.get("floorNumber");
          if (fn.isIntegralNumber()) {
            int v = fn.asInt();
            if (v < 0) throw new Json.BadPayload("invalid floorNumber: " + v);
            if (v > 0) floorNumber = v;
          } else if (fn.isTextual()) {
            String s = fn.asText().trim();
            if (!s.isEmpty() && !"ALL".equalsIgnoreCase(s)) {
              try {
                int v = Integer.parseInt(s);
                if (v < 0) throw new Json.BadPayload("invalid floorNumber: " + s);
                if (v > 0) floorNumber = v;
              } catch (NumberFormatException e) {
                throw new Json.BadPayload("invalid floorNumber: " + s);
              }
            }
          } else {
            throw new Json.BadPayload("invalid floorNumber");
          }
        }
        int dbTotal = store.countDevices(config.buildingId(), onlyEnabled, query, floorNumber);
        ArrayNode devices = store.listDevices(config.buildingId(), online, onlyEnabled,
            onlyOnline ? Math.max(limit, 500) : limit, query, floorNumber);
        int effectiveTotal = dbTotal;
        if (onlyOnline) {
          ArrayNode onlineOnlyArr = Json.MAPPER.createArrayNode();
          for (JsonNode d : devices) {
            if (d.path("online").asBoolean(false)) {
              onlineOnlyArr.add(d);
            }
          }
          devices = onlineOnlyArr;
          effectiveTotal = onlineOnlyArr.size();
        }
        extra.put("registeredCount", dbTotal);
        extra.put("onlineCount", online.size());
        ArrayNode fitted = fitArrayToFrameBudget(extra, "devices", devices,
            remainingArrayBudget(env, extra, MAX_REPLY_ARRAY_BYTES));
        int returnedCount = fitted.size();
        if (!onlyOnline) effectiveTotal = Math.max(dbTotal, returnedCount);
        extra.put("totalCount", effectiveTotal);
        extra.put("returnedCount", returnedCount);
        extra.put("truncated", returnedCount < effectiveTotal);
      }
      case "AUDIT" -> {
        int limit = Math.max(1, Math.min(Json.optInt(p, "limit", 150), 300));
        int offset = Math.max(0, Json.optInt(p, "offset", 0));
        ServerStore.AuditFilter filter;
        try {
          filter = parseAuditFilterFromJson(p);
        } catch (IllegalArgumentException bad) {
          replyOutcome(session, env, false, "BAD_REQUEST", bad.getMessage(), null);
          return;
        }
        int dbTotal = store.countAudit(filter);
        java.util.Map<String, Integer> sevMap = store.auditSeverityStats(filter);
        ArrayNode auditRows = store.listAudit(limit, offset, filter);
        extra.put("offset", offset);
        extra.put("dbTotalCount", dbTotal);
        ObjectNode sevNode = extra.putObject("severityCounts");
        sevNode.put("CRITICAL", sevMap.getOrDefault("CRITICAL", 0));
        sevNode.put("EMERGENCY", sevMap.getOrDefault("EMERGENCY", 0));
        sevNode.put("WARNING", sevMap.getOrDefault("WARNING", 0));
        sevNode.put("INFO", sevMap.getOrDefault("INFO", 0));
        try {
          extra.put("headHash", audit.headHash());
        } catch (SQLException ignore) {
          // best-effort headHash metadata
        }
        ArrayNode fitted = fitArrayToFrameBudget(extra, "audit", auditRows,
            remainingArrayBudget(env, extra, MAX_REPLY_ARRAY_BYTES));
        int returnedCount = fitted.size();
        extra.put("hasMore", offset + returnedCount < dbTotal);
      }
      case "OFFSITE_CONFIG_GET" -> {
        OffsiteNotificationService offsite = this.offsiteNotifier;
        if (offsite == null) {
          replyOutcome(session, env, false, "UNAVAILABLE", "offsite notification service unavailable", null);
          return;
        }
        extra.set("config", offsite.sanitizedConfigJson());
        extra.set("recentDispatches", offsite.recentDispatchesJson());
      }
      case "OFFSITE_CONFIG_SET" -> {
        OffsiteNotificationService offsite = this.offsiteNotifier;
        if (offsite == null) {
          replyOutcome(session, env, false, "UNAVAILABLE", "offsite notification service unavailable", null);
          return;
        }
        String actorName = users.findById(session.userId()).map(User::username).orElse(session.userId());
        try {
          OffsiteNotificationService.ConfigUpdateOutcome updated =
              offsite.updateConfig(p, session.userId(), actorName);
          notifyStateChanged();
          extra.set("config", updated.config().toSanitizedJson());
          if (updated.auditId() != null) extra.put("auditId", updated.auditId());
        } catch (IllegalArgumentException bad) {
          replyOutcome(session, env, false, "BAD_REQUEST",
              OffsiteNotificationService.scrubSecrets(bad.getMessage(), offsite.config()), null);
          return;
        } catch (java.io.IOException ioe) {
          LOG.warn("offsite config save failed: {}", ioe.toString());
          replyOutcome(session, env, false, "INTERNAL", "failed to save offsite configuration", null);
          return;
        }
      }
      case "OFFSITE_TEST" -> {
        OffsiteNotificationService offsite = this.offsiteNotifier;
        if (offsite == null) {
          replyOutcome(session, env, false, "UNAVAILABLE", "offsite notification service unavailable", null);
          return;
        }
        String actorName = users.findById(session.userId()).map(User::username).orElse(session.userId());
        String channel = Json.optText(p, "channel", "ALL");
        try {
          OffsiteNotificationService.TestOutcome out =
              offsite.sendTestNotification(session.userId(), actorName, channel);
          notifyStateChanged();
          ObjectNode resJson = out.toJson();
          extra.put("overall", resJson.path("overall").asText());
          extra.set("results", resJson.get("results"));
        } catch (IllegalArgumentException bad) {
          replyOutcome(session, env, false, "BAD_REQUEST", bad.getMessage(), null);
          return;
        }
      }
      case "AUDIT_VERIFY" -> {
        aegis.persistence.AuditRepo.ChainVerification v = audit.verifyChain();
        extra.put("valid", v.valid());
        extra.put("totalRows", v.totalRows());
        extra.put("chainedRows", v.chainedRows());
        extra.put("legacyUnchainedRows", v.legacyUnchainedRows());
        extra.put("headHash", v.headHash() == null ? "" : v.headHash());
        extra.put("firstBrokenSeq", v.firstBrokenSeq());
        if (v.firstBrokenId() == null) extra.putNull("firstBrokenId");
        else extra.put("firstBrokenId", v.firstBrokenId());
        if (v.reason() == null) extra.putNull("reason");
        else extra.put("reason", v.reason());
      }
      default -> {
        replyOutcome(session, env, false, "BAD_REQUEST", "unknown ADMIN_QUERY kind: " + kind, null);
        return;
      }
    }
    replyOutcome(session, env, true, null, null, extra);
  }

  /** Parses and validates unified AuditFilter fields from an ADMIN_QUERY(AUDIT) JSON payload. */
  static ServerStore.AuditFilter parseAuditFilterFromJson(JsonNode p) {
    String action = Json.optText(p, "action", null);
    String outcome = Json.optText(p, "outcome", null);
    String query = Json.optText(p, "query", null);
    boolean excludeDuplicates = Json.optBool(p, "excludeDuplicates", false);
    java.time.Instant from = parseOptionalIsoInstant(Json.optText(p, "from", null), "from");
    java.time.Instant to = parseOptionalIsoInstant(Json.optText(p, "to", null), "to");
    String incidentType = normalizeAuditEnum(Json.optText(p, "incidentType", null),
        ServerStore.AuditFilter.VALID_INCIDENT_TYPES, "incidentType");
    String severity = normalizeAuditEnum(Json.optText(p, "severity", null),
        ServerStore.AuditFilter.VALID_SEVERITIES, "severity");
    Integer floorNumber = parseOptionalAuditFloor(p.get("floorNumber"));
    return new ServerStore.AuditFilter(action, outcome, query, excludeDuplicates,
        from, to, incidentType, severity, floorNumber);
  }

  static java.time.Instant parseOptionalIsoInstant(String raw, String field) {
    if (raw == null || raw.isBlank()) return null;
    String s = raw.trim();
    try {
      return java.time.Instant.parse(s);
    } catch (RuntimeException e1) {
      try {
        return java.time.OffsetDateTime.parse(s).toInstant();
      } catch (RuntimeException e2) {
        throw new IllegalArgumentException("invalid ISO-8601 timestamp for " + field + ": " + s);
      }
    }
  }

  static String normalizeAuditEnum(String raw, Set<String> allowed, String field) {
    if (raw == null || raw.isBlank()) return null;
    String u = raw.trim().toUpperCase(Locale.ROOT);
    if (!allowed.contains(u)) {
      throw new IllegalArgumentException("invalid " + field + ": " + raw);
    }
    return "ALL".equals(u) ? null : u;
  }

  private static Integer parseOptionalAuditFloor(JsonNode fn) {
    if (fn == null || fn.isNull()) return null;
    int v;
    if (fn.isIntegralNumber()) {
      v = fn.asInt();
    } else if (fn.isTextual()) {
      String s = fn.asText().trim();
      if (s.isEmpty() || "ALL".equalsIgnoreCase(s)) return null;
      if ((s.startsWith("F") || s.startsWith("f")) && s.length() > 1) s = s.substring(1);
      try {
        v = Integer.parseInt(s);
      } catch (NumberFormatException e) {
        throw new IllegalArgumentException("invalid floorNumber: " + fn.asText());
      }
    } else {
      throw new IllegalArgumentException("invalid floorNumber");
    }
    if (v == 0) return null;
    if (v < 1 || v > 10) throw new IllegalArgumentException("floorNumber out of range 1..10: " + v);
    return v;
  }

  private void handleSensorPolicyCommand(ClientSession session, Envelope env, String kind, JsonNode p)
      throws SQLException {
    Role role = session.role();
    String buildingId = config.buildingId();
    Grants grants = freshGrants(session);
    SensorAutoEscalator esc = this.sensorEscalator;
    if (esc == null) {
      replyOutcome(session, env, false, "UNAVAILABLE", "sensor auto-escalator unavailable", null);
      return;
    }
    String actorName = users.findById(session.userId()).map(User::username).orElse(session.userId());

    switch (kind) {
      case "SENSOR_POLICY_GET" -> {
        if (role == Role.EMPLOYEE || role == Role.DEVICE
            || (role != Role.SYSTEM_ADMIN && !RbacService.hasAnyGrantInBuilding(grants, buildingId))) {
          forbidden(session, env, buildingId, kind);
          return;
        }
        ObjectNode extra = Json.obj().put("kind", kind);
        extra.put("systemMode", esc.systemMode().name());
        extra.set("sensorPolicy", esc.policyJson());
        ArrayNode pending = esc.pendingCountdownsJson();
        if (role == Role.FLOOR_MANAGER) {
          java.util.Set<Integer> allowed = grantedFloorNumbers(session, buildingId, grants);
          ArrayNode filtered = Json.MAPPER.createArrayNode();
          for (JsonNode n : pending) {
            if (allowed.contains(n.path("floorNumber").asInt(0))) filtered.add(n);
          }
          pending = filtered;
        }
        extra.set("pendingSensorCountdowns", pending);
        replyOutcome(session, env, true, null, null, extra);
      }
      case "SENSOR_POLICY_SET" -> {
        if (!rbac.canPublish(role, grants, buildingId, null)) {
          forbidden(session, env, buildingId, kind);
          return;
        }
        SensorAutoEscalator.Policy cur = esc.policy();
        try {
          SensorAutoEscalator.Mode mode = p.hasNonNull("mode")
              ? SensorAutoEscalator.Mode.parse(p.get("mode").asText())
              : cur.mode();
          int countdownSec = p.hasNonNull("countdownSec")
              ? p.get("countdownSec").asInt(cur.countdownSec())
              : cur.countdownSec();
          int cooldownSec = p.hasNonNull("cooldownSec")
              ? p.get("cooldownSec").asInt(cur.cooldownSec())
              : cur.cooldownSec();
          SensorAutoEscalator.ScopeMode fireScope = p.hasNonNull("fireScope")
              ? SensorAutoEscalator.ScopeMode.parse(p.get("fireScope").asText())
              : cur.fireScope();
          SensorAutoEscalator.ScopeMode gasScope = p.hasNonNull("gasScope")
              ? SensorAutoEscalator.ScopeMode.parse(p.get("gasScope").asText())
              : cur.gasScope();
          SensorAutoEscalator.Policy next = new SensorAutoEscalator.Policy(
              mode, countdownSec, cooldownSec, fireScope, gasScope);
          boolean hasPolicyFields = p.hasNonNull("mode") || p.hasNonNull("countdownSec")
              || p.hasNonNull("cooldownSec") || p.hasNonNull("fireScope") || p.hasNonNull("gasScope");
          if (hasPolicyFields || !p.hasNonNull("systemMode")) {
            esc.updatePolicy(next, session.userId(), actorName);
          }
          if (p.hasNonNull("systemMode")) {
            SensorAutoEscalator.SystemMode sysMode = SensorAutoEscalator.SystemMode.parse(
                p.get("systemMode").asText());
            esc.updateSystemMode(sysMode, session.userId(), actorName);
          }
          ObjectNode extra = Json.obj().put("kind", kind);
          extra.put("systemMode", esc.systemMode().name());
          extra.set("sensorPolicy", esc.policyJson());
          extra.set("pendingSensorCountdowns", esc.pendingCountdownsJson());
          replyOutcome(session, env, true, null, null, extra);
        } catch (IllegalArgumentException bad) {
          replyOutcome(session, env, false, "BAD_REQUEST", bad.getMessage(), null);
        }
      }
      case "SENSOR_COUNTDOWN_DISMISS", "SENSOR_COUNTDOWN_FIRE" -> {
        if (role == Role.EMPLOYEE || role == Role.DEVICE
            || (role != Role.SYSTEM_ADMIN && !RbacService.hasAnyGrantInBuilding(grants, buildingId))) {
          forbidden(session, env, buildingId, kind);
          return;
        }
        String reportId = Json.text(p, "reportId").trim();
        Optional<SensorAutoEscalator.PendingCountdown> pendingOpt = esc.findPending(reportId);
        if (pendingOpt.isEmpty()) {
          replyOutcome(session, env, false, "NOT_FOUND", "no active countdown for report: " + reportId, null);
          return;
        }
        if (role == Role.FLOOR_MANAGER) {
          java.util.Set<Integer> allowed = grantedFloorNumbers(session, buildingId, grants);
          if (!allowed.contains(pendingOpt.get().floorNumber())) {
            forbidden(session, env, buildingId, kind);
            return;
          }
        }
        if ("SENSOR_COUNTDOWN_FIRE".equals(kind)) {
          SensorAutoEscalator.PendingCountdown pending = pendingOpt.get();
          String targetFloorId = pending.targetScope() == SensorAutoEscalator.ScopeMode.FLOOR
              ? store.floorId(buildingId, pending.floorNumber()).orElse(null)
              : null;
          if (!rbac.canPublish(role, grants, buildingId, targetFloorId)) {
            forbidden(session, env, buildingId, kind);
            return;
          }
        }
        Optional<ObjectNode> resOpt = "SENSOR_COUNTDOWN_DISMISS".equals(kind)
            ? esc.dismissCountdown(reportId, session.userId(), actorName, Json.optText(p, "operatorNote", ""))
            : esc.fireCountdownNow(reportId, session.userId(), actorName);
        if (resOpt.isEmpty()) {
          replyOutcome(session, env, false, "NOT_FOUND", "countdown already completed", null);
          return;
        }
        ObjectNode res = resOpt.get();
        res.put("kind", kind);
        boolean ok = res.path("ok").asBoolean(true);
        replyOutcome(session, env, ok, ok ? null : res.path("code").asText("INTERNAL"),
            ok ? null : res.path("message").asText(""), res);
      }
      default -> replyOutcome(session, env, false, "BAD_REQUEST", "unknown sensor command: " + kind, null);
    }
  }

  /** Exact UTF-8 JSON byte length matching Jackson / {@code FrameCodecImpl.encode}. */
  static int utf8Bytes(JsonNode node) {
    try {
      return Json.MAPPER.writeValueAsBytes(node).length;
    } catch (Exception e) {
      throw new IllegalStateException("cannot measure JSON bytes", e);
    }
  }

  /**
   * Remaining UTF-8 byte budget for an array placed inside {@code extra} for a reply
   * correlated to {@code req}, guaranteed to keep the full wire frame within
   * {@link Protocol#MAX_FRAME_BYTES}.
   */
  static int remainingArrayBudget(Envelope req, ObjectNode extra, int maxArrayBytes) {
    int corrBytes = (req == null || req.messageId() == null)
        ? 64
        : utf8Bytes(Json.MAPPER.getNodeFactory().textNode(req.messageId()));
    int envelopeOverhead = ENVELOPE_BASE_OVERHEAD_BYTES + corrBytes;
    int existingExtra = utf8Bytes(extra);
    int frameRemaining = Protocol.MAX_FRAME_BYTES - Protocol.PREFIX_BYTES
        - envelopeOverhead - existingExtra - REPLY_METADATA_RESERVE_BYTES;
    int payloadRemaining = MAX_REPLY_PAYLOAD_BYTES - existingExtra - REPLY_METADATA_RESERVE_BYTES;
    return Math.max(2, Math.min(maxArrayBytes, Math.min(frameRemaining, payloadRemaining)));
  }

  /** Copies the longest prefix of {@code source} whose UTF-8 JSON array fits within {@code maxArrayBytes}. */
  static ArrayNode fitArrayBytes(ArrayNode source, int maxArrayBytes) {
    int budget = Math.max(2, maxArrayBytes);
    ArrayNode fitted = Json.MAPPER.createArrayNode();
    int used = 2; // "[]"
    if (source != null) {
      for (JsonNode item : source) {
        int itemBytes = utf8Bytes(item);
        int delta = (fitted.isEmpty() ? 0 : 1) + itemBytes;
        if (used + delta > budget) {
          break;
        }
        fitted.add(item);
        used += delta;
      }
    }
    return fitted;
  }

  /**
   * Fits {@code source} into {@code extra[arrayField]} within {@code maxArrayBytes} UTF-8 bytes
   * and populates {@code totalCount}, {@code returnedCount}, and {@code truncated}.
   */
  static ArrayNode fitArrayToFrameBudget(ObjectNode extra, String arrayField,
                                         ArrayNode source, int maxArrayBytes) {
    int totalCount = source == null ? 0 : source.size();
    ArrayNode fitted = fitArrayBytes(source, maxArrayBytes);
    extra.set(arrayField, fitted);
    extra.put("totalCount", totalCount);
    extra.put("returnedCount", fitted.size());
    extra.put("truncated", fitted.size() < totalCount);
    return fitted;
  }

  private void adminDeviceEnroll(ClientSession session, Envelope env) throws SQLException {
    requireOperator(session);
    if (session.role() != Role.SYSTEM_ADMIN) {
      forbidden(session, env, config.buildingId(), "ADMIN_DEVICE_ENROLL");
      return;
    }
    JsonNode p = env.payload();
    String deviceCode = Json.text(p, "deviceCode").trim();
    String buildingId = Json.optText(p, "buildingId", config.buildingId());
    int floorNumber = Json.optInt(p, "floorNumber", 0);
    String zoneCode = Json.text(p, "zoneCode");
    String customSecret = Json.optText(p, "secret", null);
    AdminService.EnrollOutcome o = admin.enrollDevice(session.userId(), deviceCode, buildingId,
        floorNumber, zoneCode, customSecret);
    if (o.ok()) {
      alertService.refreshTargets();
      status.refreshTopology();
      notifyStateChanged();
    }
    ObjectNode extra = Json.obj();
    if (o.ok()) extra.put("generated", o.generated());
    if (o.device() != null) extra.set("device", o.device());
    if (o.oneTimeSecret() != null) extra.put("oneTimeSecret", o.oneTimeSecret());
    if (o.auditId() != null) extra.put("auditId", o.auditId());
    replyOutcome(session, env, o.ok(), o.code(), o.message(), extra);
  }

  private void adminDeviceRotateSecret(ClientSession session, Envelope env) throws SQLException {
    requireOperator(session);
    if (session.role() != Role.SYSTEM_ADMIN) {
      forbidden(session, env, config.buildingId(), "ADMIN_DEVICE_ROTATE_SECRET");
      return;
    }
    JsonNode p = env.payload();
    String target = Json.optText(p, "deviceId", null);
    if (target == null || target.isBlank()) target = Json.optText(p, "deviceCode", null);
    String customSecret = Json.optText(p, "secret", null);
    AdminService.DeviceRotateOutcome o = admin.rotateDeviceSecret(session.userId(), target, customSecret);
    if (o.ok()) {
      sessions.closeDevice(o.deviceId());
      status.connectivityChanged();
      notifyStateChanged();
    }
    ObjectNode extra = Json.obj();
    if (o.ok()) {
      extra.put("deviceId", o.deviceId())
          .put("deviceCode", o.deviceCode())
          .put("generated", o.generated())
          .put("auditId", o.auditId());
      if (o.oneTimeSecret() != null) extra.put("oneTimeSecret", o.oneTimeSecret());
    }
    replyOutcome(session, env, o.ok(), o.code(), o.message(), extra);
  }

  private void adminUserCreate(ClientSession session, Envelope env) throws SQLException {
    requireOperator(session);
    if (session.role() != Role.SYSTEM_ADMIN) {
      forbidden(session, env, config.buildingId(), "ADMIN_USER_CREATE");
      return;
    }
    JsonNode p = env.payload();
    String username = Json.text(p, "username");
    String role = Json.text(p, "role");
    String password = Json.optText(p, "password", null);
    boolean autoGrant = Json.optBool(p, "autoGrant", false);
    String buildingId = Json.optText(p, "buildingId", config.buildingId());
    String floorId = Json.optText(p, "floorId", null);
    Integer floorNumber = p.hasNonNull("floorNumber") ? Json.optInt(p, "floorNumber", 0) : null;
    AdminService.UserCreateOutcome o = admin.createUser(session.userId(), username, role, password,
        autoGrant, buildingId, floorNumber, floorId);
    if (o.ok()) {
      notifyStateChanged();
    }
    ObjectNode extra = Json.obj();
    if (o.ok()) {
      extra.set("user", o.user());
      extra.put("generated", o.generated());
      if (o.oneTimePassword() != null) extra.put("oneTimePassword", o.oneTimePassword());
      if (o.grant() != null) extra.set("grant", o.grant());
      if (o.auditId() != null) extra.put("auditId", o.auditId());
    }
    replyOutcome(session, env, o.ok(), o.code(), o.message(), extra);
  }

  private void adminUserUpdateRole(ClientSession session, Envelope env) throws SQLException {
    requireOperator(session);
    if (session.role() != Role.SYSTEM_ADMIN) {
      forbidden(session, env, config.buildingId(), "ADMIN_USER_UPDATE_ROLE");
      return;
    }
    JsonNode p = env.payload();
    String target = Json.optText(p, "userId", null);
    if (target == null || target.isBlank()) target = Json.optText(p, "username", null);
    String role = Json.text(p, "role");
    boolean autoGrant = Json.optBool(p, "autoGrant", false);
    String buildingId = Json.optText(p, "buildingId", config.buildingId());
    String floorId = Json.optText(p, "floorId", null);
    Integer floorNumber = p.hasNonNull("floorNumber") ? Json.optInt(p, "floorNumber", 0) : null;
    AdminService.UserRoleOutcome o = admin.updateUserRole(session.userId(), target, role,
        autoGrant, buildingId, floorNumber, floorId);
    if (o.ok()) {
      String uid = o.user().path("userId").asText("");
      String newRole = o.user().path("role").asText("");
      if (!uid.isBlank() && ("EMPLOYEE".equals(newRole) || !newRole.equals(o.oldRole()))) {
        sessions.closeUser(uid);
      }
      notifyStateChanged();
    }
    ObjectNode extra = Json.obj();
    if (o.ok()) {
      extra.set("user", o.user());
      extra.put("oldRole", o.oldRole());
      extra.put("clearedGrants", o.clearedGrants());
      if (o.grant() != null) extra.set("grant", o.grant());
      if (o.auditId() != null) extra.put("auditId", o.auditId());
    }
    replyOutcome(session, env, o.ok(), o.code(), o.message(), extra);
  }

  private void adminUserResetPassword(ClientSession session, Envelope env) throws SQLException {
    requireOperator(session);
    if (session.role() != Role.SYSTEM_ADMIN) {
      forbidden(session, env, config.buildingId(), "ADMIN_USER_RESET_PASSWORD");
      return;
    }
    JsonNode p = env.payload();
    String target = Json.optText(p, "userId", null);
    if (target == null || target.isBlank()) target = Json.optText(p, "username", null);
    String password = Json.optText(p, "password", null);
    AdminService.PasswordResetOutcome o = admin.resetUserPassword(session.userId(), target, password);
    ObjectNode extra = Json.obj();
    if (o.ok()) {
      notifyStateChanged();
      extra.put("userId", o.userId())
          .put("username", o.username())
          .put("generated", o.generated())
          .put("auditId", o.auditId());
      if (o.oneTimePassword() != null) extra.put("oneTimePassword", o.oneTimePassword());
      boolean selfReset = o.userId().equals(session.userId());
      if (!selfReset) {
        sessions.closeUser(o.userId());
      }
      replyOutcome(session, env, true, null, null, extra);
      if (selfReset) {
        String targetUid = o.userId();
        CompletableFuture.delayedExecutor(150, TimeUnit.MILLISECONDS)
            .execute(() -> sessions.closeUser(targetUid));
      }
      return;
    }
    replyOutcome(session, env, false, o.code(), o.message(), extra);
  }

  private void adminDbReset(ClientSession session, Envelope env) throws SQLException {
    requireOperator(session);
    if (session.role() != Role.SYSTEM_ADMIN) {
      forbidden(session, env, config.buildingId(), "ADMIN_DB_RESET");
      return;
    }
    if (!config.allowDbReset()) {
      audit.append(session.userId(), "ADMIN_DB_RESET", config.buildingId(), "FORBIDDEN", env.messageId(),
          Json.obj().put("reason", "ADMIN_DB_RESET disabled by server configuration"));
      replyOutcome(session, env, false, "FORBIDDEN",
          "database reset is disabled on this server (pass --allow-db-reset to enable)", null);
      return;
    }
    JsonNode p = env.payload();
    String mode = Json.optText(p, "mode", "FACTORY");
    String confirm = Json.optText(p, "confirm", null);
    if (!"RESET".equals(confirm)) {
      replyOutcome(session, env, false, "BAD_REQUEST", "confirm must equal exact string 'RESET'", null);
      return;
    }
    String normMode = (mode == null || mode.isBlank()) ? "FACTORY" : mode.trim().toUpperCase(Locale.ROOT);
    if (!"FACTORY".equals(normMode) && !"HISTORY_ONLY".equals(normMode)) {
      replyOutcome(session, env, false, "BAD_REQUEST", "mode must be FACTORY or HISTORY_ONLY", null);
      return;
    }
    if ("FACTORY".equals(normMode) && (!config.seedDemo() || config.uniqueDeviceSecrets())) {
      audit.append(session.userId(), "ADMIN_DB_RESET", config.buildingId(), "FORBIDDEN", env.messageId(),
          Json.obj().put("mode", normMode)
              .put("reason", "FACTORY reset disallowed when seedDemo=false or uniqueDeviceSecrets=true"));
      replyOutcome(session, env, false, "FORBIDDEN",
          "FACTORY reset is disallowed in non-demo or --unique-device-secrets mode (use HISTORY_ONLY)", null);
      return;
    }

    // Quiesce in-flight fanout retries & sensor countdowns BEFORE wiping DB so no stale
    // pre-reset RETRY/DELIVERY_FAILED audit row races with the genesis DB_RESET row.
    engine.resetState();
    SensorAutoEscalator esc = this.sensorEscalator;
    if (esc != null) esc.resetState();

    AdminService.DbResetOutcome o = admin.resetDatabase(
        session.userId(), normMode, confirm, config.buildingId(), config.devicesPerZone(),
        config.includeHardwareBeacon());
    if (!o.ok()) {
      replyOutcome(session, env, false, o.code(), o.message(), null);
      return;
    }

    // Clear router transient SOS dedup state
    lastSosAt.clear();
    lastSosId.clear();

    boolean callerDeleted = false;
    if ("FACTORY".equals(o.mode())) {
      // Close sessions of deleted devices & deleted users (defer caller if caller itself was deleted)
      for (ClientSession s : sessions.all()) {
        if (s.isClosed() || !s.isAuthenticated()) continue;
        if (s.kind() == ClientSession.Kind.DEVICE) {
          if (!o.survivingDeviceIds().contains(s.deviceId())) {
            s.close();
          }
        } else if (s.kind() == ClientSession.Kind.OPERATOR) {
          if (!o.survivingUserIds().contains(s.userId())) {
            if (s.userId().equals(session.userId())) {
              callerDeleted = true;
            } else {
              s.close();
            }
          }
        }
      }
    }

    // Reset FanoutEngine, SensorAutoEscalator, MetricsRegistry, TargetResolver, StatusFeedService + push fresh STATUS_SNAPSHOT
    try {
      postDbResetHook.accept(o.mode());
    } catch (RuntimeException e) {
      LOG.warn("postDbResetHook failed: {}", e.toString());
    }

    // Push immediate authoritative fullReset SYNC_RESULT to all surviving connected device sessions
    // (e.g. HISTORY_ONLY reset) so Desktop/Mobile/Web clients wipe stale alerts & history in real time.
    for (ClientSession s : sessions.all()) {
      if (s.isClosed() || !s.isAuthenticated() || s.kind() != ClientSession.Kind.DEVICE) continue;
      ObjectNode resetSync = Json.obj()
          .put("serverTime", Json.ts(clock.instant()))
          .put("deviceId", s.deviceId() == null ? "" : s.deviceId())
          .put("more", false)
          .put("fullReset", true)
          .put("reason", "db_reset");
      resetSync.putArray("alerts");
      resetSync.putArray("tombstones");
      reply(s, "SYNC_RESULT", null, resetSync);
    }

    String msg = "Database reset (" + o.mode() + "): " + o.usersCount() + " users, "
        + o.devicesCount() + " devices, 0 active alerts";
    ObjectNode extra = Json.obj()
        .put("mode", o.mode())
        .put("auditId", o.auditId())
        .put("auditHeadHash", o.auditHeadHash())
        .put("usersCount", o.usersCount())
        .put("devicesCount", o.devicesCount())
        .put("activeAlerts", 0)
        .put("message", msg);
    replyOutcome(session, env, true, null, null, extra);

    if (callerDeleted) {
      String deletedCallerId = session.userId();
      CompletableFuture.delayedExecutor(150, TimeUnit.MILLISECONDS)
          .execute(() -> sessions.closeUser(deletedCallerId));
    }
  }

  private void deviceHwTest(ClientSession session, Envelope env) throws SQLException {
    requireOperator(session);
    if (session.role() != Role.SYSTEM_ADMIN) {
      forbidden(session, env, config.buildingId(), "DEVICE_HW_TEST");
      return;
    }
    JsonNode p = env.payload();
    String deviceCode = Json.text(p, "deviceCode").trim();
    String component = Json.text(p, "component").trim().toUpperCase(Locale.ROOT);
    if (!HW_TEST_COMPONENTS.contains(component)) {
      replyOutcome(session, env, false, "BAD_REQUEST", "unsupported hw-test component: " + component, null);
      return;
    }
    int durationMs = Json.optInt(p, "durationMs", 1500);
    if (durationMs < 100 || durationMs > 10_000) {
      replyOutcome(session, env, false, "BAD_REQUEST", "durationMs must be 100..10000", null);
      return;
    }

    Optional<String> deviceIdOpt = store.deviceIdByCode(deviceCode);
    ClientSession devSession = deviceIdOpt.map(sessions::deviceSession).orElse(null);
    if (devSession == null || devSession.isClosed()) {
      replyOutcome(session, env, false, "DEVICE_OFFLINE", "device is not online",
          Json.obj().put("deviceCode", deviceCode).put("component", component));
      return;
    }

    if (pendingHwTests.size() >= MAX_PENDING_HW_TESTS) {
      replyOutcome(session, env, false, "RATE_LIMITED", "too many concurrent hardware tests in progress", null);
      return;
    }

    String testId = Json.uuid();
    CompletableFuture<JsonNode> fut = new CompletableFuture<>();
    PendingHwTest pending = new PendingHwTest(testId, deviceIdOpt.get(), deviceCode, component,
        session.userId(), session, env, fut);
    pendingHwTests.put(testId, pending);

    ObjectNode devPayload = Json.obj()
        .put("testId", testId)
        .put("component", component)
        .put("durationMs", durationMs);
    devSession.send(Priority.WARNING, new Envelope(Protocol.VERSION, "DEVICE_HW_TEST",
        Json.uuid(), env.messageId(), Json.ts(clock.instant()), devPayload));

    long timeoutMs = this.hwTestTimeoutMs;
    fut.orTimeout(timeoutMs, TimeUnit.MILLISECONDS).whenCompleteAsync((resultNode, err) -> {
      pendingHwTests.remove(testId, pending);
      if (err != null) {
        String timeoutSec = timeoutMs >= 1000 ? (timeoutMs / 1000) + "s" : timeoutMs + "ms";
        audit.append(pending.adminUserId(), "DEVICE_HW_TEST", pending.deviceCode(), "TIMEOUT",
            pending.requestEnvelope().messageId(),
            Json.obj().put("testId", testId).put("deviceCode", pending.deviceCode())
                .put("component", pending.component()).put("passed", false)
                .put("summary", "device did not respond within " + timeoutSec));
        if (!pending.adminSession().isClosed()) {
          replyOutcome(pending.adminSession(), pending.requestEnvelope(), false, "TIMEOUT",
              "device did not respond to hardware test within " + timeoutSec,
              Json.obj().put("testId", testId).put("deviceCode", pending.deviceCode())
                  .put("component", pending.component()));
        }
        return;
      }

      boolean devOk = resultNode.path("ok").asBoolean(true);
      boolean passed = resultNode.path("passed").asBoolean(false);
      String summary = resultNode.path("summary").asText(passed ? "PASS" : "FAIL");
      if (summary.length() > MAX_HW_TEST_SUMMARY_CHARS) {
        summary = summary.substring(0, MAX_HW_TEST_SUMMARY_CHARS);
      }
      int respDurationMs = resultNode.path("durationMs").asInt(0);
      JsonNode details = resultNode.get("details");
      if (details != null && !details.isNull()) {
        int detailsBytes = utf8Bytes(details);
        if (detailsBytes > MAX_HW_TEST_DETAILS_BYTES) {
          if (details.isTextual()) {
            String rawText = details.asText();
            String cut = rawText.length() > 4096 ? rawText.substring(0, 4096) + "...[truncated]" : rawText;
            details = Json.MAPPER.getNodeFactory().textNode(cut);
          } else {
            details = Json.obj().put("truncated", true).put("originalBytes", detailsBytes);
          }
        }
      }

      ObjectNode auditPayload = Json.obj()
          .put("testId", testId)
          .put("deviceCode", pending.deviceCode())
          .put("component", pending.component())
          .put("passed", passed)
          .put("summary", summary);
      String auditId = audit.appendReturningId(pending.adminUserId(), "DEVICE_HW_TEST",
          pending.deviceCode(), devOk ? (passed ? "OK" : "FAIL") : "BLOCKED",
          pending.requestEnvelope().messageId(), auditPayload);
      notifyStateChanged();

      if (!pending.adminSession().isClosed()) {
        ObjectNode extra = Json.obj()
            .put("deviceCode", pending.deviceCode())
            .put("testId", testId)
            .put("component", pending.component())
            .put("passed", passed)
            .put("summary", summary)
            .put("durationMs", respDurationMs);
        if (details != null && !details.isNull()) extra.set("details", details);
        if (auditId != null) extra.put("auditId", auditId);
        if (devOk) {
          replyOutcome(pending.adminSession(), pending.requestEnvelope(), true, null, null, extra);
        } else {
          replyOutcome(pending.adminSession(), pending.requestEnvelope(), false,
              "HW_TEST_BLOCKED", summary, extra);
        }
      }
    }, r -> Thread.ofVirtual().name("hw-test-complete").start(r));
  }

  private void deviceHwTestResult(ClientSession session, Envelope env) {
    if (session.kind() != ClientSession.Kind.DEVICE) {
      audit.append(session.userId(), "DEVICE_HW_TEST_RESULT", config.buildingId(), "FORBIDDEN", env.messageId());
      replyOutcome(session, env, false, "FORBIDDEN", "device session required", null);
      return;
    }
    JsonNode p = env.payload();
    String testId = Json.text(p, "testId").trim();
    PendingHwTest pending = pendingHwTests.get(testId);
    if (pending == null) {
      replyOutcome(session, env, false, "NOT_FOUND", "unknown or expired hardware test: " + testId, null);
      return;
    }
    if (!pending.deviceId().equals(session.deviceId())) {
      audit.append(session.deviceId(), "DEVICE_HW_TEST_RESULT", testId, "FORBIDDEN", env.messageId(),
          Json.obj().put("reason", "spoofed deviceId").put("expectedDeviceId", pending.deviceId()));
      replyOutcome(session, env, false, "FORBIDDEN", "testId belongs to another device", null);
      return;
    }
    if (pendingHwTests.remove(testId, pending)) {
      pending.future().complete(p.deepCopy());
    }
    replyOutcome(session, env, true, null, null, Json.obj().put("testId", testId));
  }

  private void adminDeviceToggle(ClientSession session, Envelope env) throws SQLException {
    requireOperator(session);
    if (session.role() != Role.SYSTEM_ADMIN) {
      forbidden(session, env, config.buildingId(), "ADMIN_DEVICE_TOGGLE");
      return;
    }
    JsonNode p = env.payload();
    String target = Json.optText(p, "deviceId", null);
    if (target == null || target.isBlank()) target = Json.text(p, "deviceCode");
    if (!p.has("enabled") || !p.get("enabled").isBoolean()) {
      throw new Json.BadPayload("missing boolean field: enabled");
    }
    boolean enabled = p.get("enabled").asBoolean();
    AdminService.ToggleOutcome o = admin.toggleDevice(session.userId(), target, enabled);
    if (o.ok()) {
      if (!enabled) sessions.closeDevice(o.targetId());
      alertService.refreshTargets();
      status.refreshTopology();
      status.connectivityChanged();
      notifyStateChanged();
    }
    ObjectNode extra = Json.obj();
    if (o.targetId() != null) {
      extra.put("deviceId", o.targetId()).put("deviceCode", o.targetLabel())
          .put("enabled", o.enabled()).put("auditId", o.auditId());
    }
    replyOutcome(session, env, o.ok(), o.code(), o.message(), extra);
  }

  private void adminUserToggle(ClientSession session, Envelope env) throws SQLException {
    requireOperator(session);
    if (session.role() != Role.SYSTEM_ADMIN) {
      forbidden(session, env, config.buildingId(), "ADMIN_USER_TOGGLE");
      return;
    }
    JsonNode p = env.payload();
    String target = Json.optText(p, "userId", null);
    if (target == null || target.isBlank()) target = Json.text(p, "username");
    if (!p.has("enabled") || !p.get("enabled").isBoolean()) {
      throw new Json.BadPayload("missing boolean field: enabled");
    }
    boolean enabled = p.get("enabled").asBoolean();
    AdminService.ToggleOutcome o = admin.toggleUser(session.userId(), target, enabled);
    if (o.ok()) {
      if (!enabled) sessions.closeUser(o.targetId());
      notifyStateChanged();
    }
    ObjectNode extra = Json.obj();
    if (o.targetId() != null) {
      extra.put("userId", o.targetId()).put("username", o.targetLabel())
          .put("enabled", o.enabled()).put("auditId", o.auditId());
    }
    replyOutcome(session, env, o.ok(), o.code(), o.message(), extra);
  }

  /** Only an authenticated SYSTEM_ADMIN operator may change PUBLISH grants; the actor is the session. */
  private void adminGrant(ClientSession session, Envelope env, boolean approve) throws SQLException {
    requireOperator(session);
    if (session.role() != Role.SYSTEM_ADMIN) {
      forbidden(session, env, config.buildingId(), env.type());
      return;
    }
    JsonNode p = env.payload();
    AdminService.Outcome o;
    if (approve) {
      String buildingId = Json.optText(p, "buildingId", config.buildingId());
      String floorId = Json.optText(p, "floorId", null);
      if (floorId != null && floorId.isBlank()) floorId = null;
      if (floorId == null && p.hasNonNull("floorNumber")) {
        int floorNumber = Json.optInt(p, "floorNumber", 0);
        if (floorNumber > 0) {
          Optional<String> resolved = store.floorId(buildingId, floorNumber);
          if (resolved.isEmpty()) {
            replyOutcome(session, env, false, "BAD_REQUEST",
                "unknown floorNumber " + floorNumber + " in " + buildingId, null);
            return;
          }
          floorId = resolved.get();
        } else if (floorNumber < 0) {
          replyOutcome(session, env, false, "BAD_REQUEST",
              "invalid floorNumber: " + floorNumber, null);
          return;
        }
      }
      o = admin.approve(session.userId(), Json.text(p, "username"),
          buildingId, floorId, Json.optText(p, "scope", null));
    } else {
      o = admin.revoke(session.userId(), Json.text(p, "grantId"));
    }
    if (o.ok() && !o.duplicate()) notifyStateChanged();
    ObjectNode extra = Json.obj();
    if (o.grant() != null) extra.set("grant", o.grant());
    extra.put("duplicate", o.duplicate());
    if (o.auditId() != null) extra.put("auditId", o.auditId());
    replyOutcome(session, env, o.ok(), o.code(), o.message(), extra);
  }

  private void forbidden(ClientSession session, Envelope env, String buildingId, String action) {
    audit.append(session.userId(), action, buildingId, "FORBIDDEN", env.messageId());
    // command-level denial: COMMAND_RESULT{ok:false} (ERROR is for protocol/auth-gate faults)
    ObjectNode payload = Json.obj();
    payload.put("ok", false);
    payload.put("code", "FORBIDDEN");
    payload.put("message", "role " + session.role() + " lacks scope for " + action);
    reply(session, "COMMAND_RESULT", env.messageId(), payload);
  }

  private void replyOutcome(ClientSession session, Envelope env, boolean ok, String code,
                            String message, ObjectNode extra) {
    ObjectNode payload = extra == null ? Json.obj() : extra;
    payload.put("ok", ok);
    if (!ok) {
      payload.put("code", code == null ? "INTERNAL" : code);
      payload.put("message", message == null ? "" : message);
    }
    reply(session, "COMMAND_RESULT", env.messageId(), payload);
  }

  private void replyError(ClientSession session, Envelope env, String code, String message) {
    ObjectNode payload = Json.obj();
    payload.put("code", code);
    payload.put("message", message == null ? "" : message);
    if (env != null && env.messageId() != null) payload.put("requestMessageId", env.messageId());
    reply(session, "ERROR", env == null ? null : env.messageId(), payload);
  }

  private void reply(ClientSession session, String type, String correlationId, JsonNode payload) {
    Envelope env = new Envelope(Protocol.VERSION, type, Json.uuid(), correlationId,
        Json.ts(clock.instant()), payload);
    session.send(Priority.CRITICAL, env);
  }

  private static String actor(ClientSession session) {
    return session.kind() == ClientSession.Kind.DEVICE ? session.deviceId() : session.userId();
  }
}
