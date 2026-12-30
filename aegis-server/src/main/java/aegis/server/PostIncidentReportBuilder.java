package aegis.server;

import aegis.persistence.Alert;
import aegis.persistence.AlertRepo;
import aegis.persistence.AlertRevision;
import aegis.persistence.AuditRepo;
import aegis.persistence.Db;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Builds self-contained Post-Incident &amp; Safety Roll-Call reports (printable Vietnamese HTML
 * and Excel-ready UTF-8 BOM CSV) strictly from the existing 26-table schema,
 * {@link StatusFeedService}, and {@link AuditRepo#verifyChain()} with zero schema changes.
 */
final class PostIncidentReportBuilder {

  private static final DateTimeFormatter ICT_FMT =
      DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss 'ICT (UTC+7)'", Locale.ROOT)
          .withZone(ZoneId.of("Asia/Ho_Chi_Minh"));

  record RollCallRow(String deviceCode, int floorNumber, String zoneCode, String zoneLabel,
                     String state, int attempts, boolean ackReceived, boolean ackUser,
                     String receivedAt, String userAckedAt, Long latencyMs) {}

  record RevisionEntry(int revision, String title, String body, String createdAt, String createdBy) {}

  record OperationEntry(int revision, String kind, String requestedBy, String requestedAt, String state) {}

  record FieldReportEntry(String reportId, String reportType, String kind, String category,
                          String status, String deviceCode, int floorNumber, String zoneCode,
                          String zoneLabel, int affectedFloor, String affectedZone,
                          String affectedZoneLabel, String affectedAsset, String note,
                          String operatorNote, String escalatedAlertId, String at,
                          boolean directMatch) {}

  record ReportData(String alertId, String buildingId, String buildingName, String title,
                    String instruction, String priority, String category, boolean simulation,
                    int revision, String state, String urgency, String severity, String certainty,
                    Integer scopeFloor, String scopeZone, String scopeZoneLabel,
                    String createdBy, String createdAt, String expiresAt,
                    String exportedAt, String exportedBy, String exportedRole,
                    int targeted, int receivedCount, int userAckedCount, int failedCount,
                    int unconfirmedCount, int totalAttempts,
                    long p50Ms, long p95Ms, long p99Ms, int latencySamples, String latencySource,
                    List<RollCallRow> rollCall, List<RevisionEntry> revisions,
                    List<OperationEntry> operations, List<FieldReportEntry> reports,
                    AuditRepo.ChainVerification auditChain) {}

  private final Db db;
  private final ServerStore store;
  private final AlertRepo alertRepo;
  private final AuditRepo auditRepo;
  private final StatusFeedService status;
  private final Clock clock;
  private final String buildingId;

  PostIncidentReportBuilder(Db db, ServerStore store, AuditRepo auditRepo,
                            StatusFeedService status, Clock clock, String buildingId) {
    this.db = Objects.requireNonNull(db);
    this.store = Objects.requireNonNull(store);
    this.alertRepo = new AlertRepo(db, clock);
    this.auditRepo = Objects.requireNonNull(auditRepo);
    this.status = Objects.requireNonNull(status);
    this.clock = Objects.requireNonNull(clock);
    this.buildingId = Objects.requireNonNull(buildingId);
  }

  Optional<ReportData> load(String alertId, String exportedBy, String exportedRole) throws SQLException {
    Optional<Alert> alertOpt = alertRepo.findById(alertId);
    if (alertOpt.isEmpty()) return Optional.empty();
    Alert alert = alertOpt.get();

    List<AlertRevision> rawRevs = alertRepo.revisions(alert.id());
    AlertRevision current = rawRevs.stream()
        .filter(r -> r.revision() == alert.currentRevision())
        .findFirst()
        .orElse(rawRevs.isEmpty() ? null : rawRevs.get(rawRevs.size() - 1));
    if (current == null) return Optional.empty();

    JsonNode meta = parseJson(current.metadataJson());
    boolean simulation = meta.path("simulation").asBoolean(true);
    String urgency = meta.path("urgency").asText(CapXml.defaultUrgency(alert.category(), alert.priority()));
    String severity = meta.path("severity").asText(CapXml.defaultSeverity(alert.category(), alert.priority()));
    String certainty = meta.path("certainty").asText("Observed");
    JsonNode scopeNode = meta.path("scope");
    Integer scopeFloor = scopeNode.hasNonNull("floorNumber") ? scopeNode.get("floorNumber").asInt() : null;
    String scopeZone = scopeNode.hasNonNull("zoneCode") ? scopeNode.get("zoneCode").asText() : null;
    if (scopeZone != null && scopeZone.isBlank()) scopeZone = null;

    Map<String, String> zoneLabels = store.zoneLabels(alert.buildingId());
    String scopeZoneLabel = scopeZone == null ? null : zoneLabels.getOrDefault(scopeZone, scopeZone);

    String buildingName;
    String createdBy;
    Map<String, String> userNames = new LinkedHashMap<>();
    List<OperationEntry> operations = new ArrayList<>();
    List<RollCallRow> rollCall = new ArrayList<>();
    List<Long> latencies = new ArrayList<>();

    try (Connection c = db.open()) {
      buildingName = queryBuildingName(c, alert.buildingId());
      loadUserNames(c, userNames);
      createdBy = userNames.getOrDefault(alert.createdBy(), alert.createdBy());
      operations = queryOperations(c, alert.id(), userNames);
      rollCall = queryRollCall(c, alert.id(), alert.currentRevision(), latencies);
    }

    List<RevisionEntry> revisions = new ArrayList<>(rawRevs.size());
    for (AlertRevision r : rawRevs) {
      String by = r.createdBy() == null ? createdBy : userNames.getOrDefault(r.createdBy(), r.createdBy());
      revisions.add(new RevisionEntry(r.revision(), r.title(), r.body(), Json.ts(r.createdAt()), by));
    }

    int targeted = rollCall.size();
    int receivedCount = 0;
    int userAckedCount = 0;
    int failedCount = 0;
    int totalAttempts = 0;
    for (RollCallRow row : rollCall) {
      if (row.ackReceived()) receivedCount++;
      if (row.ackUser()) userAckedCount++;
      if ("FAILED".equals(row.state())) failedCount++;
      totalAttempts += row.attempts();
    }
    int unconfirmedCount = Math.max(0, targeted - userAckedCount);

    long p50Ms;
    long p95Ms;
    long p99Ms;
    String latencySource;
    int latencySamples = latencies.size();
    if (!latencies.isEmpty()) {
      Collections.sort(latencies);
      p50Ms = percentile(latencies, 50);
      p95Ms = percentile(latencies, 95);
      p99Ms = percentile(latencies, 99);
      latencySource = "alert_acks";
    } else {
      JsonNode metrics = status.snapshot().path("metrics");
      p50Ms = metrics.path("p50").asLong(0L);
      p95Ms = metrics.path("p95").asLong(0L);
      p99Ms = metrics.path("p99").asLong(0L);
      latencySource = "server_window";
    }

    Set<Integer> allowedFloors = null;
    if ("FLOOR_MANAGER".equalsIgnoreCase(exportedRole)) {
      allowedFloors = grantedFloorsForUsername(exportedBy, alert.buildingId(), scopeFloor);
    }
    List<FieldReportEntry> reports = collectRelatedReports(alert, scopeFloor, scopeZone, allowedFloors, zoneLabels);
    AuditRepo.ChainVerification chain = auditRepo.verifyChain();

    return Optional.of(new ReportData(
        alert.id(),
        alert.buildingId(),
        buildingName,
        current.title(),
        current.body(),
        alert.priority().name(),
        alert.category(),
        simulation,
        alert.currentRevision(),
        alert.state().name(),
        urgency,
        severity,
        certainty,
        scopeFloor,
        scopeZone,
        scopeZoneLabel,
        createdBy,
        Json.ts(alert.createdAt()),
        alert.expiresAt() == null ? null : Json.ts(alert.expiresAt()),
        Json.ts(clock.instant()),
        exportedBy == null ? "operator" : exportedBy,
        exportedRole == null ? "OPERATOR" : exportedRole,
        targeted,
        receivedCount,
        userAckedCount,
        failedCount,
        unconfirmedCount,
        totalAttempts,
        p50Ms,
        p95Ms,
        p99Ms,
        latencySamples,
        latencySource,
        List.copyOf(rollCall),
        List.copyOf(revisions),
        List.copyOf(operations),
        List.copyOf(reports),
        chain));
  }

  private Set<Integer> grantedFloorsForUsername(String username, String bldId, Integer scopeFloor)
      throws SQLException {
    Set<Integer> floors = new HashSet<>();
    if (scopeFloor != null && scopeFloor > 0) floors.add(scopeFloor);
    if (username == null || username.isBlank()) return floors;
    try (Connection c = db.open();
         PreparedStatement ps = c.prepareStatement(
             "SELECT f.floor_number FROM role_grants rg "
                 + "JOIN users u ON u.id = rg.user_id "
                 + "LEFT JOIN floors f ON f.id = rg.floor_id "
                 + "WHERE u.username = ? AND (rg.building_id IS NULL OR rg.building_id = ?)")) {
      ps.setString(1, username);
      ps.setString(2, bldId);
      try (ResultSet rs = ps.executeQuery()) {
        while (rs.next()) {
          int fn = rs.getInt(1);
          if (!rs.wasNull() && fn > 0) floors.add(fn);
        }
      }
    }
    return floors;
  }

  private List<FieldReportEntry> collectRelatedReports(Alert alert, Integer scopeFloor, String scopeZone,
                                                       Set<Integer> allowedFloors,
                                                       Map<String, String> zoneLabels) throws SQLException {
    List<ObjectNode> raw = new ArrayList<>();
    ArrayNode live = status.listReports("ALL", "ALL", null, null, allowedFloors, 100);
    for (JsonNode n : live) {
      if (n instanceof ObjectNode o) raw.add(o);
    }
    if (raw.isEmpty()) {
      for (ObjectNode r : store.recentFieldReports(alert.createdAt().minusSeconds(86_400), 50)) {
        int sf = r.path("floorNumber").asInt(0);
        int af = r.path("affectedFloor").asInt(sf);
        if (allowedFloors != null && !allowedFloors.contains(sf) && !allowedFloors.contains(af)) continue;
        raw.add(r);
      }
    }

    List<FieldReportEntry> direct = new ArrayList<>();
    List<FieldReportEntry> shiftOther = new ArrayList<>();
    for (ObjectNode r : raw) {
      String reportId = r.path("reportId").asText(r.path("sosId").asText(""));
      String reportType = r.path("reportType").asText("SOS").toUpperCase(Locale.ROOT);
      String kind = r.path("kind").asText("");
      String category = r.path("category").asText(kind);
      String st = r.path("status").asText("OPEN");
      String devCode = r.path("deviceCode").asText(r.path("deviceId").asText(""));
      int floorNum = r.path("floorNumber").asInt(0);
      String zoneCode = r.path("zoneCode").asText("");
      String zoneLabel = r.path("zoneLabel").asText(zoneLabels.getOrDefault(zoneCode, zoneCode));
      int affFloor = r.path("affectedFloor").asInt(floorNum);
      String affZone = r.path("affectedZone").asText(zoneCode);
      String affZoneLabel = r.path("affectedZoneLabel").asText(zoneLabels.getOrDefault(affZone, affZone));
      String affAsset = r.path("affectedAsset").asText("");
      String note = r.path("note").asText("");
      String opNote = r.path("operatorNote").asText("");
      String escalatedId = r.path("escalatedAlertId").asText("");
      String at = r.path("at").asText("");

      boolean matchesAlert = alert.id().equals(escalatedId)
          || scopeFloor == null
          || floorNum == scopeFloor
          || affFloor == scopeFloor
          || (scopeZone != null && (scopeZone.equalsIgnoreCase(zoneCode) || scopeZone.equalsIgnoreCase(affZone)));

      FieldReportEntry entry = new FieldReportEntry(
          reportId, reportType, kind, category, st, devCode, floorNum, zoneCode, zoneLabel,
          affFloor, affZone, affZoneLabel, affAsset, note, opNote, escalatedId, at, matchesAlert);
      if (matchesAlert) direct.add(entry);
      else shiftOther.add(entry);
    }
    List<FieldReportEntry> combined = new ArrayList<>(direct.size() + shiftOther.size());
    combined.addAll(direct);
    combined.addAll(shiftOther);
    return combined.size() > 50 ? combined.subList(0, 50) : combined;
  }

  private static String queryBuildingName(Connection c, String bldId) throws SQLException {
    try (PreparedStatement ps = c.prepareStatement("SELECT name FROM buildings WHERE id=?")) {
      ps.setString(1, bldId);
      try (ResultSet rs = ps.executeQuery()) {
        return rs.next() ? rs.getString(1) : bldId;
      }
    }
  }

  private static void loadUserNames(Connection c, Map<String, String> out) throws SQLException {
    try (PreparedStatement ps = c.prepareStatement("SELECT id, username FROM users");
         ResultSet rs = ps.executeQuery()) {
      while (rs.next()) {
        out.put(rs.getString(1), rs.getString(2));
      }
    }
  }

  private static List<OperationEntry> queryOperations(Connection c, String alertId,
                                                      Map<String, String> userNames) throws SQLException {
    List<OperationEntry> out = new ArrayList<>();
    try (PreparedStatement ps = c.prepareStatement(
        "SELECT revision, operation_kind, requested_by, requested_at, state "
            + "FROM alert_operations WHERE alert_id=? ORDER BY requested_at ASC, revision ASC")) {
      ps.setString(1, alertId);
      try (ResultSet rs = ps.executeQuery()) {
        while (rs.next()) {
          String byId = rs.getString(3);
          out.add(new OperationEntry(rs.getInt(1), rs.getString(2),
              userNames.getOrDefault(byId, byId), rs.getString(4), rs.getString(5)));
        }
      }
    }
    return out;
  }

  private static List<RollCallRow> queryRollCall(Connection c, String alertId, int revision,
                                                 List<Long> latenciesOut) throws SQLException {
    List<RollCallRow> out = new ArrayList<>();
    String sql = "SELECT d.device_code, f.floor_number, COALESCE(z.zone_code, ''), "
        + "COALESCE(z.label, z.zone_code, ''), dl.state, dl.attempt_count, dl.created_at, "
        + "MAX(CASE WHEN k.ack_kind IN ('RECEIVED','USER') THEN 1 ELSE 0 END), "
        + "MAX(CASE WHEN k.ack_kind = 'USER' THEN 1 ELSE 0 END), "
        + "MIN(CASE WHEN k.ack_kind = 'RECEIVED' THEN k.acked_at END), "
        + "MIN(CASE WHEN k.ack_kind = 'USER' THEN k.acked_at END) "
        + "FROM deliveries dl "
        + "JOIN devices d ON d.id = dl.device_id "
        + "JOIN floors f ON f.id = d.floor_id "
        + "LEFT JOIN zone_devices zd ON zd.device_id = d.id "
        + "LEFT JOIN zones z ON z.id = zd.zone_id "
        + "LEFT JOIN device_acks k ON k.delivery_id = dl.id "
        + "WHERE dl.alert_id = ? AND dl.revision = ? "
        + "GROUP BY dl.id, d.device_code, f.floor_number, z.zone_code, z.label, "
        + "dl.state, dl.attempt_count, dl.created_at "
        + "ORDER BY f.floor_number, COALESCE(z.zone_code, ''), d.device_code";
    try (PreparedStatement ps = c.prepareStatement(sql)) {
      ps.setString(1, alertId);
      ps.setInt(2, revision);
      try (ResultSet rs = ps.executeQuery()) {
        while (rs.next()) {
          String createdAt = rs.getString(7);
          boolean ackRecv = rs.getInt(8) == 1;
          boolean ackUser = rs.getInt(9) == 1;
          String recvAt = rs.getString(10);
          String userAt = rs.getString(11);
          Long latencyMs = null;
          if (createdAt != null && recvAt != null) {
            try {
              long ms = Duration.between(Instant.parse(createdAt), Instant.parse(recvAt)).toMillis();
              latencyMs = Math.max(0L, ms);
              latenciesOut.add(latencyMs);
            } catch (RuntimeException ignored) {
              // ignore malformed timestamps
            }
          }
          out.add(new RollCallRow(
              rs.getString(1),
              rs.getInt(2),
              rs.getString(3),
              rs.getString(4),
              rs.getString(5),
              rs.getInt(6),
              ackRecv,
              ackUser,
              recvAt,
              userAt,
              latencyMs));
        }
      }
    }
    return out;
  }

  // ---- HTML Rendering (Self-contained, Printable Vietnamese, Strictly XSS-Escaped) ----

  String renderHtml(ReportData r) {
    StringBuilder h = new StringBuilder(16_384);
    String scopeText = formatScope(r);
    String pctRecv = percent(r.receivedCount(), r.targeted());
    String pctUser = percent(r.userAckedCount(), r.targeted());
    String prioClass = switch (r.priority()) {
      case "CRITICAL" -> "pill-critical";
      case "EMERGENCY" -> "pill-emergency";
      case "WARNING" -> "pill-warning";
      default -> "pill-info";
    };
    String stateClass = switch (r.state()) {
      case "ACTIVE" -> "pill-active";
      case "CANCELLED" -> "pill-cancelled";
      default -> "pill-muted";
    };

    h.append("<!DOCTYPE html>\n")
        .append("<html lang=\"vi\">\n<head>\n")
        .append("<meta charset=\"utf-8\">\n")
        .append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n")
        .append("<title>Biên bản Hậu kiểm Sự cố — ").append(esc(r.title())).append("</title>\n")
        .append("<style>\n")
        .append(":root{--bg:#f1f5f9;--paper:#ffffff;--ink:#0f172a;--muted:#475569;--line:#cbd5e1;")
        .append("--soft:#f8fafc;--red:#b91c1c;--red-bg:#fef2f2;--amber:#b45309;--amber-bg:#fffbeb;")
        .append("--green:#15803d;--green-bg:#f0fdf4;--blue:#1d4ed8;--blue-bg:#eff6ff;}\n")
        .append("*{box-sizing:border-box;}body{margin:0;padding:24px;background:var(--bg);color:var(--ink);")
        .append("font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,Helvetica,Arial,sans-serif;line-height:1.48;font-size:14px;}\n")
        .append(".sheet{max-width:1120px;margin:0 auto;background:var(--paper);border:1px solid var(--line);")
        .append("border-radius:14px;box-shadow:0 12px 32px rgba(15,23,42,.08);overflow:hidden;}\n")
        .append(".sim-banner{background:repeating-linear-gradient(-45deg,#fef3c7,#fef3c7 14px,#fde68a 14px,#fde68a 28px);")
        .append("color:#78350f;padding:10px 24px;font-weight:700;font-size:13px;border-bottom:2px solid #f59e0b;")
        .append("display:flex;align-items:center;justify-content:space-between;gap:12px;flex-wrap:wrap;}\n")
        .append(".live-banner{background:#fee2e2;color:#7f1d1d;padding:10px 24px;font-weight:700;font-size:13px;")
        .append("border-bottom:2px solid #dc2626;}\n")
        .append(".topbar{display:flex;justify-content:space-between;align-items:flex-start;gap:16px;padding:24px 28px 18px;")
        .append("border-bottom:1px solid var(--line);background:linear-gradient(180deg,#ffffff,#f8fafc);flex-wrap:wrap;}\n")
        .append(".brand{font-size:12px;font-weight:800;letter-spacing:.08em;text-transform:uppercase;color:#1d4ed8;margin-bottom:4px;}\n")
        .append("h1{margin:0 0 6px;font-size:22px;line-height:1.25;color:#0f172a;}\n")
        .append(".subtitle{color:var(--muted);font-size:13px;margin:0;}\n")
        .append(".actions{display:flex;gap:10px;align-items:center;flex-wrap:wrap;}\n")
        .append(".btn-print{background:#0f172a;color:#fff;border:none;border-radius:8px;padding:10px 16px;font-weight:700;")
        .append("font-size:13px;cursor:pointer;box-shadow:0 2px 6px rgba(15,23,42,.18);}\n")
        .append(".btn-print:hover{background:#1e293b;}\n")
        .append(".body{padding:22px 28px 28px;}\n")
        .append(".section{margin-top:22px;}.section:first-child{margin-top:0;}\n")
        .append("h2{margin:0 0 10px;font-size:15px;text-transform:uppercase;letter-spacing:.04em;color:#1e293b;")
        .append("padding-bottom:6px;border-bottom:2px solid #e2e8f0;}\n")
        .append(".pills{display:flex;gap:8px;flex-wrap:wrap;margin-top:8px;}\n")
        .append(".pill{display:inline-block;padding:3px 10px;border-radius:999px;font-size:12px;font-weight:700;letter-spacing:.02em;}\n")
        .append(".pill-critical{background:#fee2e2;color:#991b1b;border:1px solid #fca5a5;}\n")
        .append(".pill-emergency{background:#ffedd5;color:#9a3412;border:1px solid #fdba74;}\n")
        .append(".pill-warning{background:#fef3c7;color:#92400e;border:1px solid #fcd34d;}\n")
        .append(".pill-info{background:#dbeafe;color:#1e40af;border:1px solid #93c5fd;}\n")
        .append(".pill-active{background:#dcfce7;color:#166534;border:1px solid #86efac;}\n")
        .append(".pill-cancelled{background:#e2e8f0;color:#334155;border:1px solid #cbd5e1;}\n")
        .append(".pill-muted{background:#f1f5f9;color:#475569;border:1px solid #cbd5e1;}\n")
        .append(".kpi-grid{display:grid;grid-template-columns:repeat(6,minmax(0,1fr));gap:10px;margin-top:14px;}\n")
        .append(".kpi{background:var(--soft);border:1px solid #e2e8f0;border-radius:10px;padding:12px;}\n")
        .append(".kpi-label{font-size:11px;font-weight:700;text-transform:uppercase;color:var(--muted);letter-spacing:.03em;}\n")
        .append(".kpi-val{font-size:20px;font-weight:800;margin-top:4px;color:#0f172a;}\n")
        .append(".kpi-sub{font-size:11px;color:var(--muted);margin-top:2px;}\n")
        .append(".kpi-ok{border-color:#86efac;background:var(--green-bg);}.kpi-ok .kpi-val{color:var(--green);}\n")
        .append(".kpi-bad{border-color:#fca5a5;background:var(--red-bg);}.kpi-bad .kpi-val{color:var(--red);}\n")
        .append(".meta-grid{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:8px 18px;background:var(--soft);")
        .append("border:1px solid #e2e8f0;border-radius:10px;padding:14px 16px;}\n")
        .append(".meta-item{display:flex;flex-direction:column;gap:2px;}\n")
        .append(".meta-full{grid-column:1 / -1;}\n")
        .append(".meta-k{font-size:11px;font-weight:700;text-transform:uppercase;color:var(--muted);}\n")
        .append(".meta-v{font-size:13.5px;color:#0f172a;word-break:break-word;}\n")
        .append(".mono{font-family:ui-monospace,SFMono-Regular,Menlo,Monaco,Consolas,monospace;font-size:12.5px;}\n")
        .append("table{width:100%;border-collapse:collapse;font-size:13px;}\n")
        .append("th,td{padding:8px 10px;border-bottom:1px solid #e2e8f0;text-align:left;vertical-align:top;}\n")
        .append("th{background:#f8fafc;color:#334155;font-size:11.5px;font-weight:700;text-transform:uppercase;letter-spacing:.03em;}\n")
        .append("tr:nth-child(even) td{background:#fcfdff;}\n")
        .append(".st{display:inline-block;padding:2px 8px;border-radius:6px;font-size:11.5px;font-weight:700;}\n")
        .append(".st-ack{background:#dcfce7;color:#166534;}.st-recv{background:#dbeafe;color:#1e40af;}")
        .append(".st-fail{background:#fee2e2;color:#991b1b;}.st-wait{background:#fef3c7;color:#92400e;}")
        .append(".st-end{background:#e2e8f0;color:#334155;}\n")
        .append(".badge-fire{display:inline-block;padding:2px 8px;border-radius:6px;background:#fee2e2;color:#991b1b;font-weight:700;font-size:11.5px;}\n")
        .append(".badge-gas{display:inline-block;padding:2px 8px;border-radius:6px;background:#ffedd5;color:#9a3412;font-weight:700;font-size:11.5px;}\n")
        .append(".badge-fac{display:inline-block;padding:2px 8px;border-radius:6px;background:#fef3c7;color:#92400e;font-weight:700;font-size:11.5px;}\n")
        .append(".badge-sos{display:inline-block;padding:2px 8px;border-radius:6px;background:#fce7f3;color:#9d174d;font-weight:700;font-size:11.5px;}\n")
        .append(".seal{border-radius:12px;padding:16px 18px;border:2px solid;}\n")
        .append(".seal-valid{background:#f0fdf4;border-color:#22c55e;color:#14532d;}\n")
        .append(".seal-broken{background:#fef2f2;border-color:#ef4444;color:#7f1d1d;}\n")
        .append(".seal-title{font-size:15px;font-weight:800;margin:0 0 8px;display:flex;align-items:center;gap:8px;}\n")
        .append(".seal-hash{background:#ffffff;border:1px solid #cbd5e1;border-radius:8px;padding:8px 10px;margin-top:8px;")
        .append("word-break:break-all;font-size:12px;color:#0f172a;}\n")
        .append(".empty{padding:12px 14px;background:var(--soft);border:1px dashed #cbd5e1;border-radius:8px;color:var(--muted);font-style:italic;}\n")
        .append(".footer{margin-top:22px;padding-top:12px;border-top:1px solid #e2e8f0;font-size:12px;color:var(--muted);")
        .append("display:flex;justify-content:space-between;flex-wrap:wrap;gap:8px;}\n")
        .append("@media (max-width:900px){.kpi-grid{grid-template-columns:repeat(3,minmax(0,1fr));}.meta-grid{grid-template-columns:1fr;}}\n")
        .append("@media print{body{background:#fff;padding:0;}.sheet{box-shadow:none;border:none;border-radius:0;}")
        .append(".no-print{display:none!important;}.kpi,.seal,table,tr{break-inside:avoid;}}\n")
        .append("</style>\n</head>\n<body>\n<div class=\"sheet\">\n");

    if (r.simulation()) {
      h.append("<div class=\"sim-banner\">")
          .append("<span>⚠️ MÔ PHỎNG / DIỄN TẬP (SIMULATION / TRAINING ONLY) — Biên bản phục vụ diễn tập &amp; hậu kiểm AEGIS-EBS</span>")
          .append("<span>100% LAN Offline · EBSP/2.0</span></div>\n");
    } else {
      h.append("<div class=\"live-banner\">🔴 SỰ CỐ THỰC TẾ (LIVE INCIDENT) — Biên bản hậu kiểm chính thức AEGIS-EBS</div>\n");
    }

    h.append("<div class=\"topbar\"><div>")
        .append("<div class=\"brand\">AEGIS-EBS · Emergency Broadcast System</div>")
        .append("<h1>BIÊN BẢN HẬU KIỂM SỰ CỐ &amp; ĐIỂM DANH AN TOÀN</h1>")
        .append("<p class=\"subtitle\">Post-Incident &amp; Safety Roll-Call Report · Tòa nhà: <strong>")
        .append(esc(r.buildingName())).append("</strong> (").append(esc(r.buildingId())).append(")</p>")
        .append("<div class=\"pills\">")
        .append("<span class=\"pill ").append(prioClass).append("\">").append(esc(r.priority())).append("</span>")
        .append("<span class=\"pill ").append(stateClass).append("\">Trạng thái: ").append(esc(r.state())).append("</span>")
        .append("<span class=\"pill pill-muted\">Phân loại: ").append(esc(r.category())).append("</span>")
        .append("<span class=\"pill pill-muted\">Revision #").append(r.revision()).append("</span>")
        .append("</div></div>")
        .append("<div class=\"actions no-print\">")
        .append("<button type=\"button\" class=\"btn-print\" onclick=\"window.print()\">🖨️ In / Lưu PDF (Print / Save as PDF)</button>")
        .append("</div></div>\n");

    h.append("<div class=\"body\">\n");

    // 1. Metadata
    h.append("<div class=\"section\"><h2>1. Thông tin Cảnh báo (Alert Metadata)</h2>")
        .append("<div class=\"meta-grid\">")
        .append(metaItem("Tiêu đề cảnh báo", r.title(), true, false))
        .append(metaItem("Hướng dẫn hành động", r.instruction(), true, false))
        .append(metaItem("Mã cảnh báo (Alert ID)", r.alertId(), false, true))
        .append(metaItem("Phạm vi phát tin (Scope)", scopeText, false, false))
        .append(metaItem("Người phát / Chế độ", r.createdBy() + " · " + (r.simulation() ? "SIMULATION" : "LIVE"), false, false))
        .append(metaItem("CAP 1.2 Urgency / Severity / Certainty",
            r.urgency() + " / " + r.severity() + " / " + r.certainty(), false, false))
        .append(metaItem("Thời điểm phát (Created)", formatTime(r.createdAt()), false, false))
        .append(metaItem("Thời điểm hết hạn (Expires)",
            r.expiresAt() == null ? "Không giới hạn (đóng thủ công / All-Clear)" : formatTime(r.expiresAt()), false, false))
        .append(metaItem("Người xuất biên bản", r.exportedBy() + " (" + r.exportedRole() + ")", false, false))
        .append(metaItem("Thời điểm xuất biên bản", formatTime(r.exportedAt()), false, false))
        .append("</div>");

    // KPI Summary Strip
    h.append("<div class=\"kpi-grid\">")
        .append(kpi("Thiết bị mục tiêu", String.valueOf(r.targeted()), "Tổng lần gửi: " + r.totalAttempts(), ""))
        .append(kpi("ACK Thiết bị", r.receivedCount() + " / " + r.targeted(), pctRecv + " đã nhận gói", "kpi-ok"))
        .append(kpi("Xác nhận An toàn", r.userAckedCount() + " / " + r.targeted(), pctUser + " ACK_USER",
            r.userAckedCount() == r.targeted() && r.targeted() > 0 ? "kpi-ok" : ""))
        .append(kpi("Chưa xác nhận / Lỗi", r.unconfirmedCount() + " / " + r.failedCount(),
            "Unconfirmed / FAILED", r.failedCount() > 0 ? "kpi-bad" : ""))
        .append(kpi("Độ trễ phân phối", r.p50Ms() + " ms",
            "p50=" + r.p50Ms() + " · p95=" + r.p95Ms() + " · p99=" + r.p99Ms() + " ms", ""))
        .append(kpi("Audit SHA-256", r.auditChain().valid() ? "VALID" : "BROKEN",
            r.auditChain().chainedRows() + "/" + r.auditChain().totalRows() + " dòng",
            r.auditChain().valid() ? "kpi-ok" : "kpi-bad"))
        .append("</div></div>\n");

    // 2. Revision & Lifecycle Operations Timeline
    if (!r.revisions().isEmpty() || !r.operations().isEmpty()) {
      h.append("<div class=\"section\"><h2>2. Lịch sử Phiên bản &amp; Tác vụ Vận hành</h2><table><thead><tr>")
          .append("<th>Phiên bản</th><th>Loại tác vụ / Tiêu đề</th><th>Người thực hiện</th><th>Thời điểm</th><th>Trạng thái</th>")
          .append("</tr></thead><tbody>");
      for (RevisionEntry rev : r.revisions()) {
        h.append("<tr><td class=\"mono\">Rev #").append(rev.revision()).append("</td>")
            .append("<td><strong>").append(esc(rev.title())).append("</strong><br><span style=\"color:#475569\">")
            .append(esc(rev.body())).append("</span></td>")
            .append("<td>").append(esc(rev.createdBy())).append("</td>")
            .append("<td class=\"mono\">").append(esc(formatTime(rev.createdAt()))).append("</td>")
            .append("<td><span class=\"st st-recv\">REVISION</span></td></tr>");
      }
      for (OperationEntry op : r.operations()) {
        h.append("<tr><td class=\"mono\">Rev #").append(op.revision()).append("</td>")
            .append("<td><strong>").append(esc(op.kind())).append("</strong></td>")
            .append("<td>").append(esc(op.requestedBy())).append("</td>")
            .append("<td class=\"mono\">").append(esc(formatTime(op.requestedAt()))).append("</td>")
            .append("<td><span class=\"st st-end\">").append(esc(op.state())).append("</span></td></tr>");
      }
      h.append("</tbody></table></div>\n");
    }

    // 3. Per-Device Safety Roll-Call Table
    h.append("<div class=\"section\"><h2>3. Bảng Điểm danh An toàn theo Thiết bị (Safety Roll-Call)</h2>");
    if (r.rollCall().isEmpty()) {
      h.append("<div class=\"empty\">Không có thiết bị nào trong bảng phân phối của phiên bản này.</div>");
    } else {
      h.append("<table><thead><tr>")
          .append("<th>#</th><th>Mã thiết bị</th><th>Tầng</th><th>Khu vực</th><th>Tên phòng / Khu vực</th>")
          .append("<th>Trạng thái</th><th>ACK Thiết bị</th><th>ACK An toàn</th><th>Lần gửi</th><th>Độ trễ</th>")
          .append("</tr></thead><tbody>");
      int idx = 1;
      for (RollCallRow row : r.rollCall()) {
        String stClass = switch (row.state()) {
          case "ACKNOWLEDGED" -> "st-ack";
          case "RECEIVED" -> "st-recv";
          case "FAILED" -> "st-fail";
          case "CANCELLED", "EXPIRED" -> "st-end";
          default -> "st-wait";
        };
        h.append("<tr>")
            .append("<td>").append(idx++).append("</td>")
            .append("<td class=\"mono\"><strong>").append(esc(row.deviceCode())).append("</strong></td>")
            .append("<td>Tầng ").append(row.floorNumber()).append("</td>")
            .append("<td class=\"mono\">").append(esc(row.zoneCode())).append("</td>")
            .append("<td>").append(esc(row.zoneLabel())).append("</td>")
            .append("<td><span class=\"st ").append(stClass).append("\">").append(esc(row.state())).append("</span></td>")
            .append("<td>").append(row.ackReceived() ? "✅ Đã nhận" : "— Chưa").append("</td>")
            .append("<td>").append(row.ackUser() ? "✅ An toàn" : "⏳ Chưa xác nhận").append("</td>")
            .append("<td>").append(row.attempts()).append("</td>")
            .append("<td class=\"mono\">").append(row.latencyMs() == null ? "—" : (row.latencyMs() + " ms")).append("</td>")
            .append("</tr>");
      }
      h.append("</tbody></table>");
    }
    h.append("</div>\n");

    // 4. Related SOS & Facility Reports
    h.append("<div class=\"section\"><h2>4. Báo cáo SOS &amp; Sự cố Cơ sở vật chất liên quan</h2>");
    if (r.reports().isEmpty()) {
      h.append("<div class=\"empty\">Không ghi nhận báo cáo SOS hoặc sự cố Cơ sở vật chất nào liên quan trong ca trực này.</div>");
    } else {
      h.append("<table><thead><tr>")
          .append("<th>Loại &amp; Nguồn</th><th>Thiết bị gửi</th><th>Vị trí ảnh hưởng / Tài sản</th>")
          .append("<th>Nội dung &amp; Ghi chú trực ban</th><th>Trạng thái</th><th>Thời điểm</th>")
          .append("</tr></thead><tbody>");
      for (FieldReportEntry rep : r.reports()) {
        String badgeHtml = reportBadgeHtml(rep);
        String loc = "Tầng " + rep.affectedFloor()
            + (rep.affectedZone().isBlank() ? "" : " · " + rep.affectedZone())
            + (rep.affectedZoneLabel().isBlank() || rep.affectedZoneLabel().equals(rep.affectedZone())
                ? "" : " (" + rep.affectedZoneLabel() + ")");
        if (!rep.affectedAsset().isBlank()) {
          loc += " · Thiết bị: " + rep.affectedAsset();
        }
        StringBuilder details = new StringBuilder();
        if (!rep.note().isBlank()) details.append(esc(rep.note()));
        if (!rep.operatorNote().isBlank()) {
          if (details.length() > 0) details.append("<br>");
          details.append("<strong>Trực ban:</strong> ").append(esc(rep.operatorNote()));
        }
        if (r.alertId().equals(rep.escalatedAlertId())) {
          if (details.length() > 0) details.append("<br>");
          details.append("<span class=\"st st-fail\">Đã leo thang thành cảnh báo này</span>");
        }
        h.append("<tr>")
            .append("<td>").append(badgeHtml).append("<div class=\"mono\" style=\"color:#64748b;margin-top:3px\">")
            .append(esc(rep.category().isBlank() ? rep.reportType() : rep.category())).append("</div></td>")
            .append("<td class=\"mono\">").append(esc(rep.deviceCode())).append("<br><span style=\"color:#64748b\">Tầng ")
            .append(rep.floorNumber()).append(rep.zoneCode().isBlank() ? "" : (" · " + esc(rep.zoneCode())))
            .append("</span></td>")
            .append("<td>").append(esc(loc)).append("</td>")
            .append("<td>").append(details.length() == 0 ? "—" : details.toString()).append("</td>")
            .append("<td><span class=\"st st-wait\">").append(esc(rep.status())).append("</span></td>")
            .append("<td class=\"mono\">").append(esc(formatTime(rep.at()))).append("</td>")
            .append("</tr>");
      }
      h.append("</tbody></table>");
    }
    h.append("</div>\n");

    // 5. SHA-256 Audit Hash-Chain Integrity Seal
    AuditRepo.ChainVerification chain = r.auditChain();
    h.append("<div class=\"section\"><h2>5. Con dấu Toàn vẹn Chuỗi Băm SHA-256 (Audit Hash-Chain Seal)</h2>")
        .append("<div class=\"seal ").append(chain.valid() ? "seal-valid" : "seal-broken").append("\">")
        .append("<div class=\"seal-title\">")
        .append(chain.valid()
            ? "🛡️ TRẠNG THÁI: VALID — Chuỗi nhật ký kiểm toán SHA-256 toàn vẹn, không phát hiện chỉnh sửa"
            : "🚨 TRẠNG THÁI: BROKEN — Phát hiện dấu hiệu can thiệp trái phép vào nhật ký kiểm toán!")
        .append("</div>")
        .append("<div>Tổng số dòng kiểm toán (<code>totalRows</code>): <strong>").append(chain.totalRows())
        .append("</strong> · Số dòng nối chuỗi SHA-256 (<code>chainedRows</code>): <strong>").append(chain.chainedRows())
        .append("</strong> · Dòng legacy: <strong>").append(chain.legacyUnchainedRows()).append("</strong></div>")
        .append("<div class=\"seal-hash mono\"><strong>SHA-256 Head Hash:</strong> ")
        .append(esc(chain.headHash())).append("</div>");
    if (!chain.valid()) {
      h.append("<div style=\"margin-top:8px\"><strong>Điểm đứt gãy đầu tiên:</strong> seq=")
          .append(chain.firstBrokenSeq()).append(" · id=").append(esc(String.valueOf(chain.firstBrokenId())))
          .append(" · lý do: ").append(esc(String.valueOf(chain.reason()))).append("</div>");
    }
    h.append("</div></div>\n");

    h.append("<div class=\"footer\">")
        .append("<span>AEGIS-EBS (CMP180) · Báo cáo tạo tự động từ CSDL 26 bảng (không thay đổi schema)</span>")
        .append("<span class=\"mono\">Alert: ").append(esc(r.alertId())).append(" · Rev #").append(r.revision()).append("</span>")
        .append("</div></div></div>\n</body>\n</html>\n");
    return h.toString();
  }

  // ---- CSV Rendering (UTF-8 BOM, Excel-Ready, RFC 4180) ----

  byte[] renderCsvBytes(ReportData r) {
    String csv = "\uFEFF" + renderCsvBody(r);
    return csv.getBytes(StandardCharsets.UTF_8);
  }

  String renderCsvBody(ReportData r) {
    StringBuilder c = new StringBuilder(4096);
    c.append("section,field,value\r\n");
    csvKv(c, "METADATA", "alertId", r.alertId());
    csvKv(c, "METADATA", "buildingId", r.buildingId());
    csvKv(c, "METADATA", "buildingName", r.buildingName());
    csvKv(c, "METADATA", "title", r.title());
    csvKv(c, "METADATA", "instruction", r.instruction());
    csvKv(c, "METADATA", "priority", r.priority());
    csvKv(c, "METADATA", "category", r.category());
    csvKv(c, "METADATA", "simulation", r.simulation() ? "SIMULATION" : "LIVE");
    csvKv(c, "METADATA", "revision", String.valueOf(r.revision()));
    csvKv(c, "METADATA", "state", r.state());
    csvKv(c, "METADATA", "scope", formatScope(r));
    csvKv(c, "METADATA", "createdBy", r.createdBy());
    csvKv(c, "METADATA", "createdAt", r.createdAt());
    csvKv(c, "METADATA", "expiresAt", r.expiresAt() == null ? "" : r.expiresAt());
    csvKv(c, "METADATA", "exportedBy", r.exportedBy());
    csvKv(c, "METADATA", "exportedAt", r.exportedAt());

    csvKv(c, "SUMMARY", "targeted", String.valueOf(r.targeted()));
    csvKv(c, "SUMMARY", "receivedCount", String.valueOf(r.receivedCount()));
    csvKv(c, "SUMMARY", "userAckedCount", String.valueOf(r.userAckedCount()));
    csvKv(c, "SUMMARY", "failedCount", String.valueOf(r.failedCount()));
    csvKv(c, "SUMMARY", "unconfirmedCount", String.valueOf(r.unconfirmedCount()));
    csvKv(c, "SUMMARY", "latencyP50Ms", String.valueOf(r.p50Ms()));
    csvKv(c, "SUMMARY", "latencyP95Ms", String.valueOf(r.p95Ms()));
    csvKv(c, "SUMMARY", "latencyP99Ms", String.valueOf(r.p99Ms()));
    csvKv(c, "SUMMARY", "latencySamples", String.valueOf(r.latencySamples()));

    AuditRepo.ChainVerification chain = r.auditChain();
    csvKv(c, "AUDIT_SEAL", "status", chain.valid() ? "VALID" : "BROKEN");
    csvKv(c, "AUDIT_SEAL", "totalRows", String.valueOf(chain.totalRows()));
    csvKv(c, "AUDIT_SEAL", "chainedRows", String.valueOf(chain.chainedRows()));
    csvKv(c, "AUDIT_SEAL", "legacyUnchainedRows", String.valueOf(chain.legacyUnchainedRows()));
    csvKv(c, "AUDIT_SEAL", "headHash", chain.headHash());
    if (!chain.valid()) {
      csvKv(c, "AUDIT_SEAL", "firstBrokenSeq", String.valueOf(chain.firstBrokenSeq()));
      csvKv(c, "AUDIT_SEAL", "reason", chain.reason() == null ? "" : chain.reason());
    }

    c.append("\r\n");
    c.append("deviceCode,floor,zone,zoneLabel,state,ackReceived,ackUser,attempts,receivedAt,userAckedAt,latencyMs\r\n");
    for (RollCallRow row : r.rollCall()) {
      c.append(csvCell(row.deviceCode())).append(',')
          .append(row.floorNumber()).append(',')
          .append(csvCell(row.zoneCode())).append(',')
          .append(csvCell(row.zoneLabel())).append(',')
          .append(csvCell(row.state())).append(',')
          .append(row.ackReceived()).append(',')
          .append(row.ackUser()).append(',')
          .append(row.attempts()).append(',')
          .append(csvCell(row.receivedAt() == null ? "" : row.receivedAt())).append(',')
          .append(csvCell(row.userAckedAt() == null ? "" : row.userAckedAt())).append(',')
          .append(row.latencyMs() == null ? "" : row.latencyMs())
          .append("\r\n");
    }

    c.append("\r\n");
    c.append("reportType,reportId,kind,category,status,deviceCode,floor,zone,affectedFloor,affectedZone,affectedAsset,note,operatorNote,escalatedAlertId,at\r\n");
    for (FieldReportEntry rep : r.reports()) {
      c.append(csvCell(rep.reportType())).append(',')
          .append(csvCell(rep.reportId())).append(',')
          .append(csvCell(rep.kind())).append(',')
          .append(csvCell(rep.category())).append(',')
          .append(csvCell(rep.status())).append(',')
          .append(csvCell(rep.deviceCode())).append(',')
          .append(rep.floorNumber()).append(',')
          .append(csvCell(rep.zoneCode())).append(',')
          .append(rep.affectedFloor()).append(',')
          .append(csvCell(rep.affectedZone())).append(',')
          .append(csvCell(rep.affectedAsset())).append(',')
          .append(csvCell(rep.note())).append(',')
          .append(csvCell(rep.operatorNote())).append(',')
          .append(csvCell(rep.escalatedAlertId())).append(',')
          .append(csvCell(rep.at()))
          .append("\r\n");
    }
    return c.toString();
  }

  // ---- Helpers ---------------------------------------------------------------

  private static String reportBadgeHtml(FieldReportEntry rep) {
    if ("SENSOR_FIRE".equalsIgnoreCase(rep.kind()) || "SENSOR_FIRE".equalsIgnoreCase(rep.category())) {
      return "<span class=\"badge-fire\">🔥 Cảm biến lửa KY-026 (SENSOR_FIRE)</span>";
    }
    if ("SENSOR_GAS".equalsIgnoreCase(rep.kind()) || "SENSOR_GAS".equalsIgnoreCase(rep.category())) {
      return "<span class=\"badge-gas\">💨 Cảm biến khí/khói MQ-2 (SENSOR_GAS)</span>";
    }
    if ("FACILITY".equalsIgnoreCase(rep.reportType())) {
      return "<span class=\"badge-fac\">🛠️ Sự cố Cơ sở vật chất (FACILITY)</span>";
    }
    return "<span class=\"badge-sos\">🆘 Báo cáo SOS</span>";
  }

  private static String metaItem(String label, String value, boolean full, boolean mono) {
    return "<div class=\"meta-item" + (full ? " meta-full" : "") + "\">"
        + "<span class=\"meta-k\">" + esc(label) + "</span>"
        + "<span class=\"meta-v" + (mono ? " mono" : "") + "\">" + esc(value) + "</span></div>";
  }

  private static String kpi(String label, String val, String sub, String extraClass) {
    return "<div class=\"kpi" + (extraClass.isEmpty() ? "" : " " + extraClass) + "\">"
        + "<div class=\"kpi-label\">" + esc(label) + "</div>"
        + "<div class=\"kpi-val\">" + esc(val) + "</div>"
        + "<div class=\"kpi-sub\">" + esc(sub) + "</div></div>";
  }

  private static String formatScope(ReportData r) {
    if (r.scopeFloor() == null && r.scopeZone() == null) {
      return "Toàn tòa nhà (" + r.buildingId() + ")";
    }
    StringBuilder sb = new StringBuilder();
    if (r.scopeFloor() != null) sb.append("Tầng ").append(r.scopeFloor());
    if (r.scopeZone() != null) {
      if (sb.length() > 0) sb.append(" · ");
      sb.append(r.scopeZone());
      if (r.scopeZoneLabel() != null && !r.scopeZoneLabel().equals(r.scopeZone())) {
        sb.append(" (").append(r.scopeZoneLabel()).append(")");
      }
    }
    return sb.toString();
  }

  private static String formatTime(String iso) {
    if (iso == null || iso.isBlank()) return "—";
    try {
      return ICT_FMT.format(Instant.parse(iso));
    } catch (RuntimeException e) {
      return iso;
    }
  }

  private static String percent(int num, int den) {
    if (den <= 0) return "0%";
    return String.format(Locale.ROOT, "%.1f%%", (num * 100.0) / den);
  }

  private static long percentile(List<Long> sorted, int p) {
    if (sorted.isEmpty()) return 0L;
    int idx = (int) Math.ceil(p / 100.0 * sorted.size()) - 1;
    return sorted.get(Math.max(0, Math.min(idx, sorted.size() - 1)));
  }

  private static JsonNode parseJson(String raw) {
    if (raw == null || raw.isBlank()) return Json.obj();
    try {
      JsonNode n = Json.MAPPER.readTree(raw);
      return n.isObject() ? n : Json.obj();
    } catch (Exception e) {
      return Json.obj();
    }
  }

  static String esc(String raw) {
    if (raw == null) return "";
    StringBuilder sb = new StringBuilder(raw.length() + 16);
    for (int i = 0; i < raw.length(); i++) {
      char ch = raw.charAt(i);
      switch (ch) {
        case '&' -> sb.append("&amp;");
        case '<' -> sb.append("&lt;");
        case '>' -> sb.append("&gt;");
        case '"' -> sb.append("&quot;");
        case '\'' -> sb.append("&#39;");
        default -> sb.append(ch);
      }
    }
    return sb.toString();
  }

  private static void csvKv(StringBuilder sb, String section, String field, String value) {
    sb.append(csvCell(section)).append(',')
        .append(csvCell(field)).append(',')
        .append(csvCell(value)).append("\r\n");
  }

  static String csvCell(String raw) {
    if (raw == null) return "";
    String s = raw;
    if (!s.isEmpty()) {
      char first = s.charAt(0);
      String stripped = s.stripLeading();
      char firstNonWs = stripped.isEmpty() ? '\0' : stripped.charAt(0);
      if (first == '=' || first == '+' || first == '-' || first == '@' || first == '\t' || first == '\r'
          || firstNonWs == '=' || firstNonWs == '+' || firstNonWs == '-' || firstNonWs == '@') {
        s = "'" + s;
      }
    }
    boolean needQuote = false;
    for (int i = 0; i < s.length(); i++) {
      char ch = s.charAt(i);
      if (ch == ',' || ch == '"' || ch == '\n' || ch == '\r') {
        needQuote = true;
        break;
      }
    }
    if (!needQuote) return s;
    return "\"" + s.replace("\"", "\"\"") + "\"";
  }
}
