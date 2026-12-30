package aegis.server;

import aegis.persistence.User;
import aegis.persistence.UserRepo;
import aegis.protocol.Envelope;
import aegis.protocol.Priority;
import aegis.protocol.Protocol;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Positive Alarm Sequence (NFPA 72 / TCVN 5738) controller for hardware fire/gas
 * sensors ({@code SENSOR_FIRE} KY-026 &amp; {@code SENSOR_GAS} MQ-2 on ESP32-S3).
 *
 * <p>Supports 3 live-switchable modes without adding any DB tables (preserves strict 26-table schema):
 * <ul>
 *   <li>{@link Mode#MANUAL}: Classic Human-in-the-Loop (ADR-0006) — local pre-alarm + SOS only.</li>
 *   <li>{@link Mode#COUNTDOWN}: Arms a dead-man countdown (default 10s). Operators can dismiss false
 *       alarms or escalate immediately; if nobody responds before expiration, the server
 *       auto-publishes an official {@code CRITICAL}/{@code EMERGENCY} alert building/floor-wide.</li>
 *   <li>{@link Mode#INSTANT}: Publishes immediately on receiving an authenticated sensor SOS.</li>
 * </ul>
 *
 * <p>Operational {@code FACILITY} reports and plain manual {@code SOS} button presses are never
 * auto-broadcast. Per-sensor cooldown protects against repeated flame/gas chatter.
 */
public final class SensorAutoEscalator {
  private static final Logger LOG = LoggerFactory.getLogger(SensorAutoEscalator.class);

  public enum Mode {
    MANUAL, COUNTDOWN, INSTANT;

    public static Mode parse(String raw) {
      if (raw == null || raw.isBlank()) {
        throw new IllegalArgumentException("sensor auto mode must not be blank");
      }
      return switch (raw.trim().toUpperCase(Locale.ROOT)) {
        case "MANUAL", "HITL", "OFF" -> MANUAL;
        case "COUNTDOWN", "DELAY", "PAS" -> COUNTDOWN;
        case "INSTANT", "AUTO", "IMMEDIATE" -> INSTANT;
        default -> throw new IllegalArgumentException("unknown sensor auto mode: " + raw);
      };
    }
  }

  public enum ScopeMode {
    BUILDING, FLOOR;

    public static ScopeMode parse(String raw) {
      if (raw == null || raw.isBlank()) {
        throw new IllegalArgumentException("sensor scope mode must not be blank");
      }
      return switch (raw.trim().toUpperCase(Locale.ROOT)) {
        case "BUILDING", "ALL" -> BUILDING;
        case "FLOOR" -> FLOOR;
        default -> throw new IllegalArgumentException("unknown sensor scope mode: " + raw);
      };
    }
  }

  public enum SystemMode {
    LIVE, DRILL;

    public static SystemMode parse(String raw) {
      if (raw == null || raw.isBlank()) {
        throw new IllegalArgumentException("system mode must not be blank");
      }
      return switch (raw.trim().toUpperCase(Locale.ROOT)) {
        case "LIVE", "PROD", "PRODUCTION", "REAL" -> LIVE;
        case "DRILL", "SIM", "SIMULATION", "TRAINING" -> DRILL;
        default -> throw new IllegalArgumentException("unknown system mode: " + raw);
      };
    }
  }

  public record Policy(
      Mode mode,
      int countdownSec,
      int cooldownSec,
      ScopeMode fireScope,
      ScopeMode gasScope) {

    public Policy {
      mode = mode == null ? Mode.MANUAL : mode;
      fireScope = fireScope == null ? ScopeMode.BUILDING : fireScope;
      gasScope = gasScope == null ? ScopeMode.FLOOR : gasScope;
      if (countdownSec < 1 || countdownSec > 60) {
        throw new IllegalArgumentException("countdownSec must be 1..60");
      }
      if (cooldownSec < 0 || cooldownSec > 600) {
        throw new IllegalArgumentException("cooldownSec must be 0..600");
      }
    }

    public static Policy manualDefault() {
      return new Policy(Mode.MANUAL, 10, 60, ScopeMode.BUILDING, ScopeMode.FLOOR);
    }

    public static Policy countdownDefault() {
      return new Policy(Mode.COUNTDOWN, 10, 60, ScopeMode.BUILDING, ScopeMode.FLOOR);
    }

    public ObjectNode toJson() {
      return Json.obj()
          .put("mode", mode.name())
          .put("countdownSec", countdownSec)
          .put("cooldownSec", cooldownSec)
          .put("fireScope", fireScope.name())
          .put("gasScope", gasScope.name());
    }
  }

  public record PendingCountdown(
      String reportId,
      String deviceId,
      String deviceCode,
      String category,
      int floorNumber,
      String zoneCode,
      String zoneLabel,
      String note,
      Instant startedAt,
      Instant triggerAt,
      int totalSeconds,
      Priority targetPriority,
      ScopeMode targetScope) {

    public ObjectNode toJson(Instant now) {
      long remMs = Math.max(0L, Duration.between(now, triggerAt).toMillis());
      int remSec = (int) Math.ceil(remMs / 1000.0);
      return Json.obj()
          .put("reportId", reportId)
          .put("deviceId", deviceId)
          .put("deviceCode", deviceCode)
          .put("category", category)
          .put("floorNumber", floorNumber)
          .put("zoneCode", zoneCode == null ? "" : zoneCode)
          .put("zoneLabel", zoneLabel == null ? "" : zoneLabel)
          .put("note", note == null ? "" : note)
          .put("startedAt", Json.ts(startedAt))
          .put("triggerAt", Json.ts(triggerAt))
          .put("remainingSeconds", remSec)
          .put("totalSeconds", totalSeconds)
          .put("targetPriority", targetPriority.name())
          .put("targetScope", targetScope.name());
    }
  }

  private static final class ScheduledEntry {
    final PendingCountdown info;
    volatile ScheduledFuture<?> future;

    ScheduledEntry(PendingCountdown info) {
      this.info = info;
    }
  }

  private final String buildingId;
  private final AlertService alertService;
  private final UserRepo users;
  private final StatusFeedService status;
  private final AuditService audit;
  private final SessionRegistry sessions;
  private final ScheduledExecutorService scheduler;
  private final Clock clock;
  private volatile Runnable stateChangeHook = () -> { };

  private volatile Policy policy;
  private volatile SystemMode systemMode = SystemMode.DRILL;
  private final ConcurrentHashMap<String, ScheduledEntry> pendingByReportId = new ConcurrentHashMap<>();
  private final ConcurrentHashMap<String, Instant> lastEscalatedBySensorKey = new ConcurrentHashMap<>();

  public SensorAutoEscalator(
      String buildingId,
      Policy initialPolicy,
      AlertService alertService,
      UserRepo users,
      StatusFeedService status,
      AuditService audit,
      SessionRegistry sessions,
      ScheduledExecutorService scheduler,
      Clock clock) {
    this.buildingId = Objects.requireNonNull(buildingId);
    this.policy = initialPolicy == null ? Policy.manualDefault() : initialPolicy;
    this.alertService = Objects.requireNonNull(alertService);
    this.users = Objects.requireNonNull(users);
    this.status = Objects.requireNonNull(status);
    this.audit = Objects.requireNonNull(audit);
    this.sessions = Objects.requireNonNull(sessions);
    this.scheduler = Objects.requireNonNull(scheduler);
    this.clock = Objects.requireNonNull(clock);
  }

  public void setStateChangeHook(Runnable hook) {
    this.stateChangeHook = hook == null ? () -> { } : hook;
  }

  public Policy policy() {
    return policy;
  }

  public SystemMode systemMode() {
    return systemMode;
  }

  public ObjectNode policyJson() {
    return policy.toJson().put("systemMode", systemMode.name());
  }

  public SystemMode updateSystemMode(SystemMode next, String actorUserId, String actorUsername) {
    Objects.requireNonNull(next, "systemMode");
    SystemMode prev = this.systemMode;
    this.systemMode = next;
    audit.append(actorUserId, "SYSTEM_MODE_UPDATE", buildingId, "OK", null,
        Json.obj()
            .put("updatedBy", actorUsername == null ? "" : actorUsername)
            .put("previousMode", prev.name())
            .put("systemMode", next.name()));
    status.recordLiveEvent("INFO", "SYSTEM_MODE",
        actorUsername == null || actorUsername.isBlank() ? "admin" : actorUsername,
        "Chuyển chế độ hệ thống: " + prev.name() + " → " + next.name());
    notifyChanged();
    LOG.info("System mode updated by {}: {} -> {}", actorUsername, prev, next);
    return next;
  }

  /** Returns true strictly for authenticated hardware fire/gas sensor SOS reports. */
  public static boolean isSensorAlertCategory(String reportType, String category, String kind) {
    if (!"SOS".equalsIgnoreCase(reportType == null ? "" : reportType.trim())) {
      return false;
    }
    return isSensorCode(category) || isSensorCode(kind);
  }

  /**
   * Returns true when a physical SOS button hold-3s emergency evacuation trigger is received
   * (either explicit {@code MANUAL_EVAC} from firmware v2.3.1+ or legacy ESP32 v2.3.0
   * {@code reportType=SOS} with {@code note="button held 3s"}).
   */
  public static boolean isManualEvacTrigger(String reportType, String category, String kind, String note) {
    if (!"SOS".equalsIgnoreCase(reportType == null ? "" : reportType.trim())) {
      return false;
    }
    if ("MANUAL_EVAC".equalsIgnoreCase(category == null ? "" : category.trim())
        || "MANUAL_EVAC".equalsIgnoreCase(kind == null ? "" : kind.trim())) {
      return true;
    }
    String n = note == null ? "" : note.trim().toLowerCase(Locale.ROOT);
    return n.equals("button held 3s") || n.startsWith("button held 3s");
  }

  private static boolean isSensorCode(String raw) {
    if (raw == null) return false;
    String u = raw.trim().toUpperCase(Locale.ROOT);
    return "SENSOR_FIRE".equals(u) || "SENSOR_GAS".equals(u);
  }

  private static String normalizeSensorCategory(String category, String kind) {
    if (isSensorCode(category)) return category.trim().toUpperCase(Locale.ROOT);
    if (isSensorCode(kind)) return kind.trim().toUpperCase(Locale.ROOT);
    return "";
  }

  public Optional<PendingCountdown> findPending(String reportId) {
    ScheduledEntry entry = pendingByReportId.get(reportId);
    return entry == null ? Optional.empty() : Optional.of(entry.info);
  }

  public ArrayNode pendingCountdownsJson() {
    Instant now = clock.instant();
    List<PendingCountdown> sorted = pendingByReportId.values().stream()
        .map(e -> e.info)
        .sorted(Comparator.comparing(PendingCountdown::triggerAt))
        .toList();
    ArrayNode arr = Json.MAPPER.createArrayNode();
    for (PendingCountdown p : sorted) {
      arr.add(p.toJson(now));
    }
    return arr;
  }

  /** Updates the live sensor policy; switching to MANUAL cancels all pending countdowns. */
  public Policy updatePolicy(Policy next, String actorUserId, String actorUsername) {
    Objects.requireNonNull(next, "policy");
    Policy prev = this.policy;
    this.policy = next;
    if (next.mode() == Mode.MANUAL) {
      cancelAllPending("Chế độ cảm biến đã chuyển sang Thủ công (HITL).", actorUserId, actorUsername);
    }
    audit.append(actorUserId, "SENSOR_POLICY_UPDATE", buildingId, "OK", null,
        Json.obj()
            .put("updatedBy", actorUsername == null ? "" : actorUsername)
            .put("previousMode", prev.mode().name())
            .set("policy", next.toJson()));
    notifyChanged();
    LOG.info("Sensor auto-escalation policy updated by {}: mode={} countdown={}s cooldown={}s fire={} gas={}",
        actorUsername, next.mode(), next.countdownSec(), next.cooldownSec(), next.fireScope(), next.gasScope());
    return next;
  }

  /**
   * Evaluates a newly recorded hardware sensor SOS report against the active policy.
   * Returns structured metadata merged into the {@code DEVICE_SOS} {@code COMMAND_RESULT}.
   */
  public ObjectNode onSensorSos(
      String reportId,
      String deviceId,
      String deviceCode,
      int floorNumber,
      String zoneCode,
      String zoneLabel,
      String reportType,
      String category,
      String kind,
      String note) {
    ObjectNode outcome = Json.obj();
    boolean isHardwareBeacon = ServerStore.isHardwareBeaconCode(deviceCode);
    // Physical SOS hold-3s trigger broadcasts an immediate building-wide CRITICAL evacuation alert
    // STRICTLY for authenticated hardware sensor beacons (never office workstations or web clients).
    if (isManualEvacTrigger(reportType, category, kind, note)) {
      if (!isHardwareBeacon) {
        audit.append(deviceId, "MANUAL_EVAC_DENIED", zoneCode, "FORBIDDEN", reportId,
            Json.obj().put("deviceCode", deviceCode == null ? "" : deviceCode)
                .put("reason", "non-beacon device cannot trigger MANUAL_EVAC"));
        LOG.warn("Blocked MANUAL_EVAC from non-beacon device {} ({})", deviceCode, deviceId);
        outcome.put("sensorAutoAction", "DENIED");
        return outcome;
      }
      Policy cur = this.policy;
      Instant now = clock.instant();
      String evacKey = deviceId + "|MANUAL_EVAC";
      if (cur.cooldownSec() > 0) {
        Instant last = lastEscalatedBySensorKey.get(evacKey);
        if (last != null && last.plusSeconds(cur.cooldownSec()).isAfter(now)) {
          long rem = Math.max(1L, Duration.between(now, last.plusSeconds(cur.cooldownSec())).toSeconds());
          audit.append(deviceId, "MANUAL_EVAC_COOLDOWN", zoneCode, "COOLDOWN", reportId,
              Json.obj().put("cooldownRemainingSec", rem));
          outcome.put("sensorAutoAction", "COOLDOWN");
          outcome.put("cooldownRemainingSec", rem);
          return outcome;
        }
      }
      PendingCountdown evacInfo = new PendingCountdown(
          reportId,
          deviceId,
          deviceCode == null || deviceCode.isBlank() ? deviceId : deviceCode,
          "MANUAL_EVAC",
          floorNumber,
          zoneCode == null ? "" : zoneCode,
          zoneLabel == null ? "" : zoneLabel,
          note == null ? "" : note,
          now,
          now,
          0,
          Priority.CRITICAL,
          ScopeMode.BUILDING);
      ObjectNode esc = executeManualEvacBroadcast(evacInfo);
      outcome.put("sensorAutoAction", esc.path("ok").asBoolean(false) ? "ESCALATED" : "FAILED");
      outcome.put("manualEvac", true);
      outcome.put("targetScope", ScopeMode.BUILDING.name());
      if (esc.hasNonNull("alertId")) {
        outcome.put("escalatedAlertId", esc.path("alertId").asText());
      }
      return outcome;
    }
    if (!isSensorAlertCategory(reportType, category, kind)) {
      outcome.put("sensorAutoAction", "NONE");
      return outcome;
    }
    String sensorCat = normalizeSensorCategory(category, kind);
    if (!isHardwareBeacon) {
      audit.append(deviceId, "SENSOR_AUTO_DENIED", zoneCode, "FORBIDDEN", reportId,
          Json.obj().put("deviceCode", deviceCode == null ? "" : deviceCode)
              .put("category", sensorCat)
              .put("reason", "non-beacon device cannot trigger sensor auto-escalation"));
      LOG.warn("Blocked {} auto-escalation from non-beacon device {} ({})", sensorCat, deviceCode, deviceId);
      outcome.put("sensorAutoAction", "DENIED");
      return outcome;
    }
    Policy cur = this.policy;
    if (cur.mode() == Mode.MANUAL) {
      outcome.put("sensorAutoAction", "MANUAL");
      return outcome;
    }

    Instant now = clock.instant();
    String sensorKey = deviceId + "|" + sensorCat;

    // Anti-spam: do not stack duplicate countdowns for the same sensor + hazard
    for (ScheduledEntry existing : pendingByReportId.values()) {
      if (existing.info.deviceId().equals(deviceId) && existing.info.category().equals(sensorCat)) {
        outcome.put("sensorAutoAction", "ALREADY_PENDING");
        outcome.put("pendingReportId", existing.info.reportId());
        return outcome;
      }
    }

    // Anti-spam: per-sensor cooldown after a recent auto-escalation
    if (cur.cooldownSec() > 0) {
      Instant last = lastEscalatedBySensorKey.get(sensorKey);
      if (last != null && last.plusSeconds(cur.cooldownSec()).isAfter(now)) {
        long rem = Math.max(1L, Duration.between(now, last.plusSeconds(cur.cooldownSec())).toSeconds());
        audit.append(deviceId, "SENSOR_AUTO_COOLDOWN", zoneCode, "COOLDOWN", reportId,
            Json.obj().put("category", sensorCat).put("cooldownRemainingSec", rem));
        outcome.put("sensorAutoAction", "COOLDOWN");
        outcome.put("cooldownRemainingSec", rem);
        return outcome;
      }
    }

    boolean isFire = "SENSOR_FIRE".equals(sensorCat);
    // Both KY-026 flame (SENSOR_FIRE) and MQ-2 gas/smoke (SENSOR_GAS) auto-escalate to CRITICAL
    // so continuous siren + flashing red LED always engage after the 10s admin confirmation window.
    Priority priority = Priority.CRITICAL;
    ScopeMode targetScope = isFire ? cur.fireScope() : cur.gasScope();

    PendingCountdown info = new PendingCountdown(
        reportId,
        deviceId,
        deviceCode == null || deviceCode.isBlank() ? deviceId : deviceCode,
        sensorCat,
        floorNumber,
        zoneCode == null ? "" : zoneCode,
        zoneLabel == null ? "" : zoneLabel,
        note == null ? "" : note,
        now,
        cur.mode() == Mode.INSTANT ? now : now.plusSeconds(cur.countdownSec()),
        cur.mode() == Mode.INSTANT ? 0 : cur.countdownSec(),
        priority,
        targetScope);

    if (cur.mode() == Mode.INSTANT) {
      ObjectNode esc = executeEscalation(info, null, "SYSTEM_SENSOR_AUTO");
      outcome.put("sensorAutoAction", esc.path("ok").asBoolean(false) ? "ESCALATED" : "FAILED");
      if (esc.hasNonNull("alertId")) {
        outcome.put("escalatedAlertId", esc.path("alertId").asText());
      }
      return outcome;
    }

    // COUNTDOWN (Positive Alarm Sequence)
    ScheduledEntry entry = new ScheduledEntry(info);
    pendingByReportId.put(reportId, entry);
    entry.future = scheduler.schedule(() -> fireIfStillPending(reportId),
        cur.countdownSec(), TimeUnit.SECONDS);

    audit.append(deviceId, "SENSOR_AUTO_ARMED", zoneCode, "ARMED", reportId, info.toJson(now));
    status.recordLiveEvent("WARN", "SENSOR_COUNTDOWN_ARMED", info.deviceCode(),
        (isFire ? "Cảm biến Lửa KY-026" : "Cảm biến Khí gas MQ-2") + " xác minh >=5s — chờ Admin "
            + cur.countdownSec() + "s (" + buildLocationLabel(info) + ")", info.floorNumber());
    notifyChanged();
    LOG.warn("Sensor Positive Alarm Sequence ARMED: report={} device={} cat={} floor={} countdown={}s",
        reportId, info.deviceCode(), sensorCat, floorNumber, cur.countdownSec());

    outcome.put("sensorAutoAction", "COUNTDOWN_ARMED");
    outcome.put("countdownRemainingSec", cur.countdownSec());
    outcome.put("countdownTriggerAt", Json.ts(info.triggerAt()));
    return outcome;
  }

  /** Cancels a pending sensor countdown as a false alarm and marks the report RESOLVED. */
  public Optional<ObjectNode> dismissCountdown(String reportId, String actorUserId,
                                               String actorUsername, String operatorNote) {
    ScheduledEntry entry = pendingByReportId.remove(reportId);
    if (entry == null) return Optional.empty();
    if (entry.future != null) entry.future.cancel(false);

    Instant now = clock.instant();
    String noteText = (operatorNote == null || operatorNote.isBlank())
        ? "Đã hủy đếm ngược cảm biến (báo giả / kiểm tra)."
        : operatorNote.trim();
    String who = (actorUsername == null || actorUsername.isBlank()) ? "operator" : actorUsername;
    Optional<ObjectNode> updatedOpt = status.updateReportStatus(
        reportId, "RESOLVED", who, noteText, null, now);

    audit.append(actorUserId, "SENSOR_AUTO_DISMISSED", entry.info.zoneCode(), "OK", reportId,
        Json.obj()
            .put("reportId", reportId)
            .put("deviceCode", entry.info.deviceCode())
            .put("category", entry.info.category())
            .put("dismissedBy", who)
            .put("operatorNote", noteText));
    updatedOpt.ifPresent(rep -> pushReportUpdateToDevice(entry.info.deviceId(), rep, now));
    status.recordLiveEvent("OK", "SENSOR_COUNTDOWN_DISMISSED", who,
        "Đã hủy báo giả cảm biến " + entry.info.deviceCode() + " (" + entry.info.category() + ")",
        entry.info.floorNumber());
    notifyChanged();
    LOG.info("Sensor countdown DISMISSED (false alarm): report={} by={}", reportId, who);

    ObjectNode res = Json.obj()
        .put("ok", true)
        .put("action", "DISMISSED")
        .put("reportId", reportId);
    updatedOpt.ifPresent(rep -> res.set("report", rep));
    return Optional.of(res);
  }

  /** Immediately escalates a pending sensor countdown without waiting for the timer. */
  public Optional<ObjectNode> fireCountdownNow(String reportId, String actorUserId, String actorUsername) {
    ScheduledEntry entry = pendingByReportId.remove(reportId);
    if (entry == null) return Optional.empty();
    if (entry.future != null) entry.future.cancel(false);
    return Optional.of(executeEscalation(entry.info, actorUserId,
        actorUsername == null || actorUsername.isBlank() ? "operator" : actorUsername));
  }

  /** Cancels any pending countdown if an operator manually resolved or escalated the report. */
  public void onReportStatusChangedExternally(String reportId, String newStatus) {
    if (reportId == null || reportId.isBlank()) return;
    if ("RESOLVED".equalsIgnoreCase(newStatus) || "ESCALATED".equalsIgnoreCase(newStatus)) {
      ScheduledEntry removed = pendingByReportId.remove(reportId);
      if (removed != null) {
        if (removed.future != null) removed.future.cancel(false);
        notifyChanged();
      }
    }
  }

  public void shutdown() {
    for (ScheduledEntry entry : pendingByReportId.values()) {
      if (entry.future != null) entry.future.cancel(false);
    }
    pendingByReportId.clear();
  }

  /** Clears per-beacon MANUAL_EVAC cooldown after Admin All-Clear / ALERT_CANCEL. */
  public void clearManualEvacCooldown() {
    lastEscalatedBySensorKey.keySet().removeIf(k -> k.endsWith("|MANUAL_EVAC"));
  }

  /** Cancels active sensor countdowns and clears cooldown timers (used by ADMIN_DB_RESET). */
  public void resetState() {
    for (ScheduledEntry entry : pendingByReportId.values()) {
      if (entry.future != null) entry.future.cancel(false);
    }
    pendingByReportId.clear();
    lastEscalatedBySensorKey.clear();
  }

  private void cancelAllPending(String reason, String actorUserId, String actorUsername) {
    for (String reportId : List.copyOf(pendingByReportId.keySet())) {
      ScheduledEntry entry = pendingByReportId.remove(reportId);
      if (entry != null) {
        if (entry.future != null) entry.future.cancel(false);
        audit.append(actorUserId, "SENSOR_AUTO_DISMISSED", entry.info.zoneCode(), "CANCELLED", reportId,
            Json.obj().put("reason", reason).put("by", actorUsername == null ? "" : actorUsername));
      }
    }
  }

  private void fireIfStillPending(String reportId) {
    ScheduledEntry entry = pendingByReportId.remove(reportId);
    if (entry == null) return;
    try {
      executeEscalation(entry.info, null, "SYSTEM_SENSOR_AUTO");
    } catch (RuntimeException e) {
      LOG.error("Sensor auto-escalation failed for report={}", reportId, e);
    }
  }

  private ObjectNode executeManualEvacBroadcast(PendingCountdown info) {
    Instant now = clock.instant();
    String locDesc = buildLocationLabel(info);
    boolean isSimulation = this.systemMode != SystemMode.LIVE;
    String prefix = isSimulation ? "[SIMULATION] " : "";
    String title = prefix + "Cảnh báo khẩn cấp — Sơ tán khỏi tòa nhà ngay lập tức";
    if (title.length() > AlertService.MAX_TITLE) {
      title = title.substring(0, AlertService.MAX_TITLE);
    }
    String instruction =
        "Yêu cầu toàn bộ người trong tòa nhà sơ tán khẩn cấp ngay lập tức theo cầu thang bộ gần nhất, "
            + "tuyệt đối không dùng thang máy. Di chuyển ra điểm tập kết an toàn và chỉ quay lại khi "
            + "phòng Quản trị (Admin) phát tín hiệu Báo an toàn (All-Clear).";
    if (instruction.length() > AlertService.MAX_INSTRUCTION) {
      instruction = instruction.substring(0, AlertService.MAX_INSTRUCTION);
    }

    try {
      String creatorUserId = resolveCreatorUserId(null);
      if (creatorUserId == null) {
        LOG.warn("Manual SOS 3s evacuation aborted: no valid user in DB to own alert");
        return Json.obj().put("ok", false).put("code", "NO_SYSTEM_USER");
      }

      // Always BUILDING-wide (floor=null, zone=null) and NO auto-expiry (expiresAt=null):
      // stays RED / active across every client until Admin issues All-Clear.
      AlertService.Scope scope = alertService.resolveScope(buildingId, null, null);
      String requestId = "manual-evac-" + info.reportId();
      AlertService.CommandOutcome pub = alertService.publish(
          requestId,
          creatorUserId,
          null,
          scope,
          "EMERGENCY_EVAC",
          Priority.CRITICAL,
          title,
          instruction,
          isSimulation,
          "Immediate",
          "Extreme",
          "Observed",
          null,
          info.reportId());

      if (!pub.ok()) {
        LOG.warn("Manual SOS 3s evacuation publish failed report={} code={} msg={}",
            info.reportId(), pub.code(), pub.message());
        return Json.obj().put("ok", false).put("code", pub.code()).put("message", pub.message());
      }

      lastEscalatedBySensorKey.put(info.deviceId() + "|MANUAL_EVAC", now);
      String noteSummary = "Nút SOS vật lý giữ 3 giây — Đã phát cảnh báo khẩn cấp sơ tán toàn tòa nhà "
          + "(chỉ tắt/xanh lại khi phòng Admin báo an toàn All-Clear).";
      Optional<ObjectNode> updatedReport = status.updateReportStatus(
          info.reportId(), "ESCALATED", "SOS_BUTTON_3S", noteSummary, pub.alertId(), now);

      audit.append(info.deviceId(),
          "MANUAL_EVAC_BROADCAST",
          buildingId,
          "OK",
          info.reportId(),
          Json.obj()
              .put("reportId", info.reportId())
              .put("alertId", pub.alertId())
              .put("deviceId", info.deviceId())
              .put("deviceCode", info.deviceCode())
              .put("priority", Priority.CRITICAL.name())
              .put("category", "EMERGENCY_EVAC")
              .put("targetScope", ScopeMode.BUILDING.name())
              .put("deliveryCount", pub.deliveryCount())
              .put("reason", "SOS hold 3s building evacuation"));

      updatedReport.ifPresent(rep -> pushReportUpdateToDevice(info.deviceId(), rep, now));
      status.recordLiveEvent("CRITICAL", "MANUAL_EVAC_BROADCAST", info.deviceCode(),
          "Nút SOS giữ 3s tại " + locDesc + " — Đã phát SƠ TÁN KHẨN CẤP TOÀN TÒA NHÀ ("
              + pub.deliveryCount() + " thiết bị)");
      notifyChanged();
      LOG.warn("Manual SOS 3s BUILDING EVACUATION published: report={} -> alert={} ({} deliveries, from={})",
          info.reportId(), pub.alertId(), pub.deliveryCount(), info.deviceCode());

      ObjectNode out = Json.obj()
          .put("ok", true)
          .put("action", "ESCALATED")
          .put("reportId", info.reportId())
          .put("alertId", pub.alertId())
          .put("priority", Priority.CRITICAL.name())
          .put("deliveryCount", pub.deliveryCount());
      updatedReport.ifPresent(rep -> out.set("report", rep));
      return out;
    } catch (SQLException e) {
      LOG.error("Manual SOS 3s evacuation SQL error report={}", info.reportId(), e);
      return Json.obj().put("ok", false).put("code", "INTERNAL");
    }
  }

  private ObjectNode executeEscalation(PendingCountdown info, String actorUserId, String actorLabel) {
    Instant now = clock.instant();
    boolean isFire = "SENSOR_FIRE".equals(info.category());
    String alertCategory = isFire ? "FIRE" : "GAS_LEAK";
    Priority priority = info.targetPriority();
    Integer scopeFloor = info.targetScope() == ScopeMode.FLOOR && info.floorNumber() > 0
        ? info.floorNumber()
        : null;

    String locDesc = buildLocationLabel(info);
    boolean isSimulation = this.systemMode != SystemMode.LIVE;
    String prefix = isSimulation ? "[SIMULATION] " : "";
    String title = isFire
        ? prefix + "CẢNH BÁO CHÁY TỰ ĐỘNG (KY-026) — " + locDesc
        : prefix + "RÒ RỈ KHÍ GAS TỰ ĐỘNG (MQ-2) — " + locDesc;
    if (title.length() > AlertService.MAX_TITLE) {
      title = title.substring(0, AlertService.MAX_TITLE);
    }
    String instruction = isFire
        ? "Cảm biến lửa KY-026 tại " + locDesc + " (" + info.deviceCode()
            + ") đã xác minh cháy duy trì >= 5 giây! Sơ tán khẩn cấp theo lối thoát hiểm gần nhất, không dùng thang máy."
            + (info.note().isBlank() ? "" : " Chi tiết cảm biến: " + info.note())
        : "Cảm biến khí/khói MQ-2 tại " + locDesc + " (" + info.deviceCode()
            + ") đã xác minh khí dễ cháy vượt ngưỡng duy trì >= 5 giây! Không bật/tắt công tắc điện, mở cửa thông gió và sơ tán khẩn cấp."
            + (info.note().isBlank() ? "" : " Chi tiết cảm biến: " + info.note());
    if (instruction.length() > AlertService.MAX_INSTRUCTION) {
      instruction = instruction.substring(0, AlertService.MAX_INSTRUCTION);
    }

    try {
      String creatorUserId = resolveCreatorUserId(actorUserId);
      if (creatorUserId == null) {
        LOG.warn("Sensor auto-escalation aborted: no valid user in DB to own alert");
        return Json.obj().put("ok", false).put("code", "NO_SYSTEM_USER");
      }

      AlertService.Scope scope = alertService.resolveScope(buildingId, scopeFloor, null);
      String requestId = "sensor-auto-" + info.reportId();
      AlertService.CommandOutcome pub = alertService.publish(
          requestId,
          creatorUserId,
          null,
          scope,
          alertCategory,
          priority,
          title,
          instruction,
          isSimulation,
          CapXml.defaultUrgency(alertCategory, priority),
          CapXml.defaultSeverity(alertCategory, priority),
          "Observed",
          null,
          info.reportId());

      if (!pub.ok()) {
        LOG.warn("Sensor auto-publish failed report={} code={} msg={}",
            info.reportId(), pub.code(), pub.message());
        return Json.obj().put("ok", false).put("code", pub.code()).put("message", pub.message());
      }

      lastEscalatedBySensorKey.put(info.deviceId() + "|" + info.category(), now);
      String noteSummary = "SYSTEM_SENSOR_AUTO".equals(actorLabel)
          ? "Tự động phát cảnh báo " + priority.name() + " từ cảm biến " + info.category()
              + " (" + info.targetScope().name() + ")."
          : "Trực ban " + actorLabel + " kích hoạt phát ngay từ đếm ngược cảm biến.";

      Optional<ObjectNode> updatedReport = status.updateReportStatus(
          info.reportId(), "ESCALATED", actorLabel, noteSummary, pub.alertId(), now);

      audit.append(actorUserId != null ? actorUserId : "SYSTEM_SENSOR_AUTO",
          "SENSOR_AUTO_ESCALATED",
          info.zoneCode().isBlank() ? buildingId : info.zoneCode(),
          "OK",
          info.reportId(),
          Json.obj()
              .put("reportId", info.reportId())
              .put("alertId", pub.alertId())
              .put("deviceId", info.deviceId())
              .put("deviceCode", info.deviceCode())
              .put("sensorCategory", info.category())
              .put("priority", priority.name())
              .put("targetScope", info.targetScope().name())
              .put("deliveryCount", pub.deliveryCount())
              .put("triggeredBy", actorLabel));

      updatedReport.ifPresent(rep -> pushReportUpdateToDevice(info.deviceId(), rep, now));
      status.recordLiveEvent("CRITICAL", "SENSOR_AUTO_ESCALATED", info.deviceCode(),
          "Phát cảnh báo " + priority.name() + " (" + alertCategory + " · " + info.targetScope().name()
              + ") — " + locDesc + " [" + actorLabel + "]",
          info.targetScope() == ScopeMode.FLOOR ? info.floorNumber() : 0);
      notifyChanged();
      LOG.warn("Sensor AUTO-ESCALATED: report={} -> alert={} ({} {}, {} deliveries, by={})",
          info.reportId(), pub.alertId(), priority, info.targetScope(), pub.deliveryCount(), actorLabel);

      ObjectNode out = Json.obj()
          .put("ok", true)
          .put("action", "ESCALATED")
          .put("reportId", info.reportId())
          .put("alertId", pub.alertId())
          .put("priority", priority.name())
          .put("deliveryCount", pub.deliveryCount());
      updatedReport.ifPresent(rep -> out.set("report", rep));
      return out;
    } catch (SQLException e) {
      LOG.error("Sensor auto-escalation SQL error report={}", info.reportId(), e);
      return Json.obj().put("ok", false).put("code", "INTERNAL");
    }
  }

  private String resolveCreatorUserId(String preferredUserId) throws SQLException {
    if (preferredUserId != null && !preferredUserId.isBlank()) {
      return preferredUserId;
    }
    Optional<User> admin = users.findByUsername("admin");
    if (admin.isPresent()) return admin.get().id();
    Optional<User> secops = users.findByUsername("secops");
    if (secops.isPresent()) return secops.get().id();
    return null;
  }

  private static String buildLocationLabel(PendingCountdown info) {
    StringBuilder sb = new StringBuilder();
    if (info.floorNumber() > 0) {
      sb.append("Tầng ").append(info.floorNumber());
    }
    String z = (info.zoneLabel() != null && !info.zoneLabel().isBlank())
        ? info.zoneLabel()
        : info.zoneCode();
    if (z != null && !z.isBlank()) {
      if (!sb.isEmpty()) sb.append(" · ");
      sb.append(z);
    }
    return sb.isEmpty() ? info.deviceCode() : sb.toString();
  }

  private void pushReportUpdateToDevice(String deviceId, ObjectNode report, Instant now) {
    if (deviceId == null || deviceId.isBlank()) return;
    ClientSession devSession = sessions.deviceSession(deviceId);
    if (devSession != null) {
      ObjectNode pushPayload = Json.obj();
      pushPayload.set("report", report);
      devSession.send(Priority.WARNING, new Envelope(Protocol.VERSION, "REPORT_UPDATE",
          Json.uuid(), null, Json.ts(now), pushPayload));
    }
  }

  private void notifyChanged() {
    try {
      stateChangeHook.run();
    } catch (RuntimeException e) {
      LOG.debug("sensor state change hook error: {}", e.toString());
    }
  }
}
