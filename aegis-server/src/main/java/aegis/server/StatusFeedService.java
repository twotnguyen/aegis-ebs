package aegis.server;

import aegis.persistence.Alert;
import aegis.persistence.AlertRepo;
import aegis.persistence.AlertRevision;
import aegis.persistence.DeliveryState;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Bridges EBSP state into the dashboard status/1 contract
 * (aegis-dashboard/docs/status-contract.md): full STATUS_SNAPSHOT on connect,
 * batched STATUS_DELTA with only changed zones/metrics/alerts afterwards.
 * Zone counters are monotonic; tombstoned alerts never appear in activeAlerts.
 */
public final class StatusFeedService implements StatusNotifier {
  private static final Logger LOG = LoggerFactory.getLogger(StatusFeedService.class);

  private static final class Counters {
    final AtomicLong received = new AtomicLong();
    final AtomicLong acknowledged = new AtomicLong();
    final AtomicLong userAcknowledged = new AtomicLong();
    final AtomicLong failed = new AtomicLong();
  }

  private final String buildingId;
  private final ServerStore store;
  private final AlertRepo alerts;
  private final SessionRegistry sessions;
  private final MetricsRegistry metrics;
  private final Clock clock;

  /** Immutable topology snapshot swapped atomically so readers never observe cleared maps (P2-G). */
  private record Topology(
      Map<String, ServerStore.DeviceInfo> deviceInfo,
      Map<String, String> deviceCodes,
      Map<String, Integer> devicesTotalByZone,
      Map<String, String> zoneLabels) {
    static final Topology EMPTY = new Topology(Map.of(), Map.of(), Map.of(), Map.of());
  }

  private volatile Topology topology = Topology.EMPTY;
  private volatile Map<Integer, List<String>> zonesByFloor = Map.of();
  private final Map<String, Counters> counters = new ConcurrentHashMap<>();
  private final List<WsConnection> subscribers = new CopyOnWriteArrayList<>();
  private volatile ArrayNode alertCache;
  private final AtomicLong alertsGeneration = new AtomicLong();
  private final AtomicLong cacheGeneration = new AtomicLong(-1);
  private volatile ObjectNode lastBroadcast;

  /** Recent device SOS reports shown on the dashboard (newest first, bounded, time-limited). */
  static final int SOS_MAX = 10;
  static final java.time.Duration SOS_TTL = java.time.Duration.ofMinutes(30);
  /** Operational Facility Reports (longer retention, separate from life-safety SOS — ADR-0005). */
  static final int FACILITY_MAX = 50;
  static final java.time.Duration FACILITY_TTL = java.time.Duration.ofDays(7);
  /** Bounded NOC live event timeline & per-device hardware sensor telemetry cache (fits <64 KiB). */
  static final int LIVE_EVENTS_MAX = 40;
  static final int TELEMETRY_MAX = 64;
  private final Object reportLock = new Object();
  private final java.util.Deque<ObjectNode> sosReports = new java.util.concurrent.ConcurrentLinkedDeque<>();
  private final java.util.Deque<ObjectNode> facilityReports = new java.util.concurrent.ConcurrentLinkedDeque<>();
  private final java.util.Deque<ObjectNode> liveEvents = new java.util.concurrent.ConcurrentLinkedDeque<>();
  private final Map<String, ObjectNode> deviceTelemetry = new ConcurrentHashMap<>();
  private volatile SensorAutoEscalator sensorAutoEscalator;

  public void setSensorAutoEscalator(SensorAutoEscalator escalator) {
    this.sensorAutoEscalator = escalator;
  }

  public StatusFeedService(String buildingId, ServerStore store, AlertRepo alerts,
                           SessionRegistry sessions, MetricsRegistry metrics, Clock clock) {
    this.buildingId = Objects.requireNonNull(buildingId);
    this.store = Objects.requireNonNull(store);
    this.alerts = Objects.requireNonNull(alerts);
    this.sessions = Objects.requireNonNull(sessions);
    this.metrics = Objects.requireNonNull(metrics);
    this.clock = Objects.requireNonNull(clock);
  }

  /** Loads topology + device placement + recent SOS reports from durable audit_events at startup. */
  public void init() throws SQLException {
    Map<Integer, List<String>> rawFloors = store.zonesByFloor(buildingId);
    Map<Integer, List<String>> orderedFloors = new LinkedHashMap<>();
    for (Map.Entry<Integer, List<String>> entry : rawFloors.entrySet()) {
      orderedFloors.put(entry.getKey(), List.copyOf(entry.getValue()));
    }
    this.zonesByFloor = Collections.unmodifiableMap(orderedFloors);
    refreshTopology();
    restoreSosReports();
    rebuildAlertCache();
  }

  /** Refreshes enabled device counts, labels, and device placement atomically after enroll/toggle. */
  public void refreshTopology() throws SQLException {
    Map<String, ServerStore.DeviceInfo> info = Map.copyOf(store.deviceInfoMap());
    Map<String, String> codes = Map.copyOf(store.deviceCodeMap());
    Map<String, Integer> totals = Map.copyOf(store.deviceCountByZone(buildingId));
    Map<String, String> labels = Map.copyOf(store.zoneLabels(buildingId));
    this.topology = new Topology(info, codes, totals, labels);
  }

  /**
   * Clears in-memory zone counters &amp; SOS/Facility reports, reloads topology and empty
   * active alerts from the reset DB, and immediately pushes a fresh {@code STATUS_SNAPSHOT}
   * to all connected dashboard WebSocket subscribers (used by {@code ADMIN_DB_RESET}).
   */
  public void resetAndBroadcastSnapshot() throws SQLException {
    counters.clear();
    deviceTelemetry.clear();
    synchronized (reportLock) {
      sosReports.clear();
      facilityReports.clear();
      liveEvents.clear();
    }
    Map<Integer, List<String>> rawFloors = store.zonesByFloor(buildingId);
    Map<Integer, List<String>> orderedFloors = new LinkedHashMap<>();
    for (Map.Entry<Integer, List<String>> entry : rawFloors.entrySet()) {
      orderedFloors.put(entry.getKey(), List.copyOf(entry.getValue()));
    }
    this.zonesByFloor = Collections.unmodifiableMap(orderedFloors);
    refreshTopology();
    long gen = alertsGeneration.incrementAndGet();
    rebuildAlertCache();
    cacheGeneration.accumulateAndGet(gen, (cur, seen) -> cur < seen ? seen : cur);
    ObjectNode snap = snapshot();
    lastBroadcast = snap;
    String text = Json.write(snap);
    for (WsConnection conn : subscribers) {
      if (!conn.sendText(text)) {
        unsubscribe(conn);
      }
    }
  }

  /** Rebuilds in-memory sosReports and facilityReports from audit_events after restart. */
  private void restoreSosReports() throws SQLException {
    synchronized (reportLock) {
      sosReports.clear();
      facilityReports.clear();
      Instant now = clock.instant();
      Instant sosCutoff = now.minus(SOS_TTL);
      Instant facCutoff = now.minus(FACILITY_TTL);
      Instant earliest = facCutoff.isBefore(sosCutoff) ? facCutoff : sosCutoff;
      List<ObjectNode> recent = store.recentFieldReports(earliest, SOS_MAX + FACILITY_MAX + 50);
      Topology topo = this.topology;
      for (ObjectNode raw : recent) {
        ObjectNode r = raw.deepCopy();
        String deviceId = r.path("deviceId").asText("");
        ServerStore.DeviceInfo info = topo.deviceInfo().get(deviceId);
        if (info != null && !buildingId.equals(info.buildingId())) continue;
        if (!r.hasNonNull("deviceCode") || r.path("deviceCode").asText("").isBlank()) {
          r.put("deviceCode", topo.deviceCodes().getOrDefault(deviceId, deviceId));
        }
        if (!r.hasNonNull("floorNumber") && info != null) {
          r.put("floorNumber", info.floorNumber());
        }
        String zoneCode = r.path("zoneCode").asText("");
        if (zoneCode.isBlank() && info != null && info.zoneCode() != null) {
          zoneCode = info.zoneCode();
          r.put("zoneCode", zoneCode);
        }
        if (!zoneCode.isBlank()
            && (!r.hasNonNull("zoneLabel") || r.path("zoneLabel").asText("").isBlank())) {
          r.put("zoneLabel", topo.zoneLabels().getOrDefault(zoneCode, zoneCode));
        }
        String affectedZone = r.path("affectedZone").asText("");
        if (!affectedZone.isBlank()
            && (!r.hasNonNull("affectedZoneLabel") || r.path("affectedZoneLabel").asText("").isBlank())) {
          r.put("affectedZoneLabel", topo.zoneLabels().getOrDefault(affectedZone, affectedZone));
        }
        Instant at;
        try {
          at = Instant.parse(r.path("at").asText(""));
        } catch (RuntimeException ignored) {
          at = now;
        }
        boolean isFacility = "FACILITY".equalsIgnoreCase(r.path("reportType").asText("SOS"));
        if (isFacility) {
          if (!at.isBefore(facCutoff) && facilityReports.size() < FACILITY_MAX) {
            facilityReports.addLast(r);
          }
        } else {
          if (!at.isBefore(sosCutoff) && sosReports.size() < SOS_MAX) {
            sosReports.addLast(r);
          }
        }
      }
    }
  }

  private Counters counters(String zoneCode) {
    return counters.computeIfAbsent(zoneCode, k -> new Counters());
  }

  private String zoneOf(String deviceId) {
    ServerStore.DeviceInfo info = topology.deviceInfo().get(deviceId);
    return info == null ? null : info.zoneCode();
  }

  // ---- StatusNotifier hooks ------------------------------------------------

  @Override
  public void pushWritten(String deviceId) {
    String zone = zoneOf(deviceId);
    if (zone != null) counters(zone).received.incrementAndGet();
  }

  @Override
  public void ackReceived(String deviceId) {
    String zone = zoneOf(deviceId);
    if (zone != null) counters(zone).acknowledged.incrementAndGet();
    alertsChanged(); // activeAlerts[] quotes unacked counts
  }

  @Override
  public void ackUser(String deviceId) {
    String zone = zoneOf(deviceId);
    if (zone != null) counters(zone).userAcknowledged.incrementAndGet();
    Topology topo = this.topology;
    ServerStore.DeviceInfo info = topo.deviceInfo().get(deviceId);
    int floorNum = info != null ? info.floorNumber() : 0;
    String code = topo.deviceCodes().getOrDefault(deviceId, deviceId);
    recordLiveEvent("OK", "ACK_USER", code,
        "Đã xác nhận cảnh báo (ACK_USER)" + (zone != null ? " tại " + zone : ""), floorNum);
    alertsChanged(); // activeAlerts[] quotes userAcknowledged counts for 3D Twin
  }

  /** Appends one compact event to the NOC real-time timeline ring buffer (newest first). */
  public void recordLiveEvent(String level, String kind, String source, String message) {
    recordLiveEvent(level, kind, source, message, 0);
  }

  /** Appends one compact event tagged with optional floor scope ({@code 0} = building-wide). */
  public void recordLiveEvent(String level, String kind, String source, String message, int floorNumber) {
    ObjectNode ev = Json.obj()
        .put("ts", Json.ts(clock.instant()))
        .put("level", level == null || level.isBlank() ? "INFO" : level.trim().toUpperCase(Locale.ROOT))
        .put("kind", kind == null ? "EVENT" : kind)
        .put("source", source == null ? "" : source)
        .put("message", message == null ? "" : (message.length() > 180 ? message.substring(0, 180) : message))
        .put("floorNumber", Math.max(0, floorNumber));
    synchronized (reportLock) {
      liveEvents.addFirst(ev);
      while (liveEvents.size() > LIVE_EVENTS_MAX) liveEvents.removeLast();
    }
  }

  /**
   * Stores the latest hardware sensor &amp; health telemetry attached to a device's {@code HEARTBEAT}.
   * Purely in-memory (preserves exact 26-table schema) and emitted in {@code STATUS_SNAPSHOT/DELTA}.
   */
  public void recordDeviceTelemetry(String deviceId, com.fasterxml.jackson.databind.JsonNode raw) {
    if (deviceId == null || deviceId.isBlank() || raw == null || !raw.isObject()) return;
    Topology topo = this.topology;
    ServerStore.DeviceInfo info = topo.deviceInfo().get(deviceId);
    String code = topo.deviceCodes().getOrDefault(deviceId, deviceId);
    int floorNum = info != null ? info.floorNumber() : 0;
    String zCode = info != null && info.zoneCode() != null ? info.zoneCode() : "";
    String zLabel = !zCode.isEmpty() ? topo.zoneLabels().getOrDefault(zCode, zCode) : "";

    ObjectNode entry = Json.obj()
        .put("deviceId", deviceId)
        .put("deviceCode", code)
        .put("floorNumber", floorNum)
        .put("zoneCode", zCode)
        .put("zoneLabel", zLabel)
        .put("lastSeenAt", Json.ts(clock.instant()));

    if (raw.hasNonNull("ky026Do")) entry.put("ky026Do", clampText(raw.path("ky026Do").asText(""), 16));
    if (raw.hasNonNull("ky026AoMv")) entry.put("ky026AoMv", raw.path("ky026AoMv").asInt());
    if (raw.hasNonNull("mq2AoMv")) entry.put("mq2AoMv", raw.path("mq2AoMv").asInt());
    if (raw.hasNonNull("mq2BaselineMv")) entry.put("mq2BaselineMv", raw.path("mq2BaselineMv").asInt());
    if (raw.hasNonNull("mq2Available")) entry.put("mq2Available", raw.path("mq2Available").asBoolean());
    if (raw.hasNonNull("mq2Calibrated")) entry.put("mq2Calibrated", raw.path("mq2Calibrated").asBoolean());
    if (raw.hasNonNull("sensorStage")) {
      String stage = clampText(raw.path("sensorStage").asText("IDLE").trim().toUpperCase(Locale.ROOT), 32);
      entry.put("sensorStage", stage);
    } else {
      entry.put("sensorStage", "IDLE");
    }
    if (raw.hasNonNull("rssiDbm")) entry.put("rssiDbm", raw.path("rssiDbm").asInt());
    if (raw.hasNonNull("uptimeSec")) entry.put("uptimeSec", raw.path("uptimeSec").asLong());
    if (raw.hasNonNull("freeHeap")) entry.put("freeHeap", raw.path("freeHeap").asLong());
    if (raw.hasNonNull("inboxCount")) entry.put("inboxCount", raw.path("inboxCount").asInt());
    if (raw.hasNonNull("firmwareVersion")) {
      entry.put("firmwareVersion", clampText(raw.path("firmwareVersion").asText(""), 64));
    }

    if (deviceTelemetry.size() >= TELEMETRY_MAX && !deviceTelemetry.containsKey(deviceId)) {
      synchronized (deviceTelemetry) {
        while (deviceTelemetry.size() >= TELEMETRY_MAX && !deviceTelemetry.containsKey(deviceId)) {
          String evict = null;
          String oldestKey = null;
          String oldestTs = null;
          for (Map.Entry<String, ObjectNode> e : deviceTelemetry.entrySet()) {
            String k = e.getKey();
            if (sessions.deviceSession(k) == null) {
              evict = k;
              break;
            }
            String ts = e.getValue().path("lastSeenAt").asText("");
            if (oldestTs == null || ts.compareTo(oldestTs) < 0) {
              oldestTs = ts;
              oldestKey = k;
            }
          }
          String target = evict != null ? evict : oldestKey;
          if (target == null) break;
          deviceTelemetry.remove(target);
        }
      }
    }
    deviceTelemetry.put(deviceId, entry);
  }

  private static String clampText(String s, int maxLen) {
    if (s == null) return "";
    return s.length() > maxLen ? s.substring(0, maxLen) : s;
  }

  private ArrayNode deviceTelemetryNode() {
    List<ObjectNode> list = new ArrayList<>();
    for (Map.Entry<String, ObjectNode> e : deviceTelemetry.entrySet()) {
      ObjectNode copy = e.getValue().deepCopy();
      boolean online = sessions.deviceSession(e.getKey()) != null;
      copy.put("online", online);
      ArrayNode flags = copy.putArray("healthFlags");
      if (!online) flags.add("OFFLINE");
      if (online && copy.has("rssiDbm")) {
        int rssi = copy.path("rssiDbm").asInt(0);
        if (rssi < -82 && rssi != 0) flags.add("WEAK_WIFI");
      }
      if (copy.path("mq2Calibrated").asBoolean(false) && !copy.path("mq2Available").asBoolean(true)) {
        flags.add("MQ2_DISCONNECTED");
      }
      String stage = copy.path("sensorStage").asText("IDLE");
      if ("VERIFYING".equals(stage)) flags.add("SENSOR_VERIFYING");
      else if ("WAITING_ADMIN".equals(stage)) flags.add("SENSOR_WAITING_ADMIN");
      else if ("LOCAL_CRITICAL".equals(stage)) flags.add("SENSOR_LOCAL_CRITICAL");
      list.add(copy);
    }
    list.sort(Comparator.comparing(n -> n.path("deviceCode").asText("")));
    ArrayNode arr = Json.MAPPER.createArrayNode();
    for (ObjectNode n : list) arr.add(n);
    return arr;
  }

  private ArrayNode liveEventsNode() {
    ArrayNode arr = Json.MAPPER.createArrayNode();
    synchronized (reportLock) {
      for (ObjectNode ev : liveEvents) arr.add(ev.deepCopy());
    }
    return arr;
  }

  @Override
  public void deliveryFailed(String deviceId) {
    String zone = zoneOf(deviceId);
    if (zone != null) counters(zone).failed.incrementAndGet();
    alertsChanged(); // activeAlerts[] quotes FAILED counts
  }

  @Override
  public void failureRecovered(String deviceId) {
    String zone = zoneOf(deviceId);
    if (zone != null) counters(zone).failed.decrementAndGet();
    alertsChanged(); // the alert summary quotes FAILED counts
  }

  @Override
  public void alertsChanged() {
    // Coalesced via a monotonic generation: a publish during a rebuild bumps the
    // generation again so the next cycle/subscribe refreshes. No lost dirty bit.
    alertsGeneration.incrementAndGet();
  }

  @Override
  public void connectivityChanged() {
    // online counts are gauges computed at broadcast time; nothing to cache
  }

  // ---- SOS -----------------------------------------------------------------

  /** A device's SOS button was held; appears on the dashboard until it expires (30 min). */
  public void sosReported(String sosId, String deviceId, int floorNumber, String zoneCode,
                          java.time.Instant at) {
    sosReported(sosId, deviceId, floorNumber, zoneCode, "", at);
  }

  public void sosReported(String sosId, String deviceId, int floorNumber, String zoneCode,
                          String note, java.time.Instant at) {
    recordSos(sosId, deviceId, floorNumber, zoneCode, null, note, at);
  }

  /** Records an SOS report (with optional kind) and returns its canonical structured JSON. */
  public ObjectNode recordSos(String sosId, String deviceId, int floorNumber, String zoneCode,
                              String kind, String note, java.time.Instant at) {
    return recordFieldReport(sosId, deviceId, floorNumber, zoneCode, "SOS", kind, kind,
        floorNumber, zoneCode, null, note, at);
  }

  /** Formats the canonical SOS report JSON using current topology (never contains secrets). */
  public ObjectNode formatSos(String sosId, String deviceId, int floorNumber, String zoneCode,
                              String kind, String note, java.time.Instant at) {
    return formatFieldReport(sosId, deviceId, floorNumber, zoneCode, "SOS", kind, kind,
        floorNumber, zoneCode, null, note, at);
  }

  /** Records an SOS or Facility report and returns its canonical structured JSON. */
  public ObjectNode recordFieldReport(String reportId, String deviceId, int floorNumber, String zoneCode,
                                      String reportType, String category, String kind,
                                      Integer affectedFloor, String affectedZone, String affectedAsset,
                                      String note, java.time.Instant at) {
    ObjectNode r = formatFieldReport(reportId, deviceId, floorNumber, zoneCode, reportType,
        category, kind, affectedFloor, affectedZone, affectedAsset, note, at);
    synchronized (reportLock) {
      if ("FACILITY".equalsIgnoreCase(r.path("reportType").asText("SOS"))) {
        facilityReports.removeIf(e -> reportId.equals(e.path("reportId").asText("")));
        facilityReports.addFirst(r);
        while (facilityReports.size() > FACILITY_MAX) facilityReports.pollLast();
      } else {
        sosReports.removeIf(e -> reportId.equals(e.path("reportId").asText("")));
        sosReports.addFirst(r);
        while (sosReports.size() > SOS_MAX) sosReports.pollLast();
      }
    }
    return r.deepCopy();
  }

  /** Formats canonical SOS / Facility report JSON using current topology (never contains secrets). */
  public ObjectNode formatFieldReport(String reportId, String deviceId, int floorNumber, String zoneCode,
                                      String reportType, String category, String kind,
                                      Integer affectedFloor, String affectedZone, String affectedAsset,
                                      String note, java.time.Instant at) {
    Topology topo = this.topology;
    String normType = "FACILITY".equalsIgnoreCase(reportType) ? "FACILITY" : "SOS";
    String ts = Json.ts(at);
    ObjectNode r = Json.obj();
    r.put("reportId", reportId);
    r.put("sosId", reportId);
    r.put("reportType", normType);
    r.put("status", "OPEN");
    r.put("deviceId", deviceId);
    r.put("deviceCode", topo.deviceCodes().getOrDefault(deviceId, deviceId));
    r.put("floorNumber", floorNumber);
    if (zoneCode != null && !zoneCode.isBlank()) {
      r.put("zoneCode", zoneCode);
      r.put("zoneLabel", topo.zoneLabels().getOrDefault(zoneCode, zoneCode));
    }
    int effFloor = (affectedFloor != null && affectedFloor > 0) ? affectedFloor : floorNumber;
    r.put("affectedFloor", effFloor);
    String effZone = (affectedZone != null && !affectedZone.isBlank()) ? affectedZone : zoneCode;
    if (effZone != null && !effZone.isBlank()) {
      r.put("affectedZone", effZone);
      r.put("affectedZoneLabel", topo.zoneLabels().getOrDefault(effZone, effZone));
    }
    if (affectedAsset != null && !affectedAsset.isBlank()) {
      r.put("affectedAsset", affectedAsset);
    }
    if (kind != null && !kind.isBlank()) r.put("kind", kind);
    String effCat = (category != null && !category.isBlank()) ? category : kind;
    if (effCat != null && !effCat.isBlank()) r.put("category", effCat);
    if (note != null && !note.isBlank()) r.put("note", note);
    r.put("at", ts);
    r.put("updatedAt", ts);
    return r;
  }

  /** Finds an active SOS or Facility report by id. */
  public java.util.Optional<ObjectNode> findReport(String reportId) {
    if (reportId == null || reportId.isBlank()) return java.util.Optional.empty();
    synchronized (reportLock) {
      pruneReportsLocked();
      for (ObjectNode r : facilityReports) {
        if (reportId.equals(r.path("reportId").asText(""))) return java.util.Optional.of(r.deepCopy());
      }
      for (ObjectNode r : sosReports) {
        if (reportId.equals(r.path("reportId").asText(""))) return java.util.Optional.of(r.deepCopy());
      }
    }
    return java.util.Optional.empty();
  }

  /** Updates lifecycle status of an SOS or Facility report in memory and returns the updated copy. */
  public java.util.Optional<ObjectNode> updateReportStatus(String reportId, String status,
                                                           String updatedBy, String operatorNote,
                                                           String escalatedAlertId, Instant updatedAt) {
    if (reportId == null || reportId.isBlank()) return java.util.Optional.empty();
    synchronized (reportLock) {
      pruneReportsLocked();
      ObjectNode target = null;
      for (ObjectNode r : facilityReports) {
        if (reportId.equals(r.path("reportId").asText(""))) { target = r; break; }
      }
      if (target == null) {
        for (ObjectNode r : sosReports) {
          if (reportId.equals(r.path("reportId").asText(""))) { target = r; break; }
        }
      }
      if (target == null) return java.util.Optional.empty();
      target.put("status", status);
      target.put("updatedAt", Json.ts(updatedAt));
      if (updatedBy != null && !updatedBy.isBlank()) target.put("updatedBy", updatedBy);
      if (operatorNote != null && !operatorNote.isBlank()) target.put("operatorNote", operatorNote);
      if (escalatedAlertId != null && !escalatedAlertId.isBlank()) target.put("escalatedAlertId", escalatedAlertId);
      return java.util.Optional.of(target.deepCopy());
    }
  }

  /** Returns filtered SOS + Facility reports sorted newest first. */
  public ArrayNode listReports(String reportTypeFilter, String statusFilter, String deviceIdFilter,
                               Integer floorFilter, java.util.Set<Integer> allowedFloors, int limit) {
    List<ObjectNode> combined = new java.util.ArrayList<>();
    synchronized (reportLock) {
      pruneReportsLocked();
      boolean wantSos = reportTypeFilter == null || reportTypeFilter.isBlank()
          || "ALL".equalsIgnoreCase(reportTypeFilter) || "SOS".equalsIgnoreCase(reportTypeFilter);
      boolean wantFac = reportTypeFilter == null || reportTypeFilter.isBlank()
          || "ALL".equalsIgnoreCase(reportTypeFilter) || "FACILITY".equalsIgnoreCase(reportTypeFilter);
      if (wantSos) {
        for (ObjectNode r : sosReports) combined.add(r.deepCopy());
      }
      if (wantFac) {
        for (ObjectNode r : facilityReports) combined.add(r.deepCopy());
      }
    }
    combined.sort((a, b) -> b.path("at").asText("").compareTo(a.path("at").asText("")));
    ArrayNode out = Json.MAPPER.createArrayNode();
    int cap = Math.max(1, Math.min(limit <= 0 ? 100 : limit, 200));
    for (ObjectNode r : combined) {
      if (deviceIdFilter != null && !deviceIdFilter.isBlank()
          && !deviceIdFilter.equals(r.path("deviceId").asText(""))) continue;
      if (statusFilter != null && !statusFilter.isBlank() && !"ALL".equalsIgnoreCase(statusFilter)
          && !statusFilter.equalsIgnoreCase(r.path("status").asText("OPEN"))) continue;
      int senderFloor = r.path("floorNumber").asInt(0);
      int affectedFloor = r.path("affectedFloor").asInt(senderFloor);
      if (floorFilter != null && floorFilter > 0
          && senderFloor != floorFilter && affectedFloor != floorFilter) continue;
      if (allowedFloors != null
          && !allowedFloors.contains(senderFloor) && !allowedFloors.contains(affectedFloor)) continue;
      out.add(r);
      if (out.size() >= cap) break;
    }
    return out;
  }

  private void pruneReportsLocked() {
    Instant now = clock.instant();
    Instant sosCutoff = now.minus(SOS_TTL);
    Instant facCutoff = now.minus(FACILITY_TTL);
    sosReports.removeIf(r -> {
      try { return Instant.parse(r.get("at").asText()).isBefore(sosCutoff); }
      catch (RuntimeException e) { return false; }
    });
    facilityReports.removeIf(r -> {
      try { return Instant.parse(r.get("at").asText()).isBefore(facCutoff); }
      catch (RuntimeException e) { return false; }
    });
  }

  private ArrayNode sosNode() {
    ArrayNode out = Json.MAPPER.createArrayNode();
    synchronized (reportLock) {
      pruneReportsLocked();
      for (ObjectNode r : sosReports) out.add(r.deepCopy());
    }
    return out;
  }

  private ArrayNode facilityNode() {
    ArrayNode out = Json.MAPPER.createArrayNode();
    synchronized (reportLock) {
      pruneReportsLocked();
      for (ObjectNode r : facilityReports) out.add(r.deepCopy());
    }
    return out;
  }

  // ---- snapshot / delta -----------------------------------------------------

  public ObjectNode snapshot() {
    rebuildIfDirty();
    ObjectNode root = Json.obj();
    root.put("version", 1);
    root.put("type", "STATUS_SNAPSHOT");
    root.put("buildingId", buildingId);
    root.put("ts", Json.ts(clock.instant()));
    root.set("floors", floorsNode(true));
    root.set("activeAlerts", alertCache == null ? Json.MAPPER.createArrayNode() : alertCache.deepCopy());
    root.set("metrics", metricsNode());
    root.set("sosReports", sosNode());
    root.set("facilityReports", facilityNode());
    SensorAutoEscalator esc = this.sensorAutoEscalator;
    root.put("systemMode", esc != null ? esc.systemMode().name() : SensorAutoEscalator.SystemMode.DRILL.name());
    root.set("sensorPolicy", esc != null ? esc.policyJson() : SensorAutoEscalator.Policy.manualDefault().toJson());
    root.set("pendingSensorCountdowns", esc != null ? esc.pendingCountdownsJson() : Json.MAPPER.createArrayNode());
    root.set("deviceTelemetry", deviceTelemetryNode());
    root.set("liveEvents", liveEventsNode());
    return root;
  }

  private ArrayNode floorsNode(boolean full) {
    Topology topo = this.topology;
    Map<Integer, List<String>> floorMap = this.zonesByFloor;
    Map<String, Integer> onlineByZone = onlineByZone();
    ArrayNode floors = Json.MAPPER.createArrayNode();
    for (Map.Entry<Integer, List<String>> floor : floorMap.entrySet()) {
      ObjectNode f = floors.addObject();
      f.put("floorNumber", floor.getKey());
      ArrayNode zones = f.putArray("zones");
      for (String zoneCode : floor.getValue()) {
        zones.add(zoneNode(topo, zoneCode, onlineByZone.getOrDefault(zoneCode, 0)));
      }
    }
    return floors;
  }

  private ObjectNode zoneNode(Topology topo, String zoneCode, int online) {
    Counters c = counters.get(zoneCode);
    long received = c == null ? 0 : c.received.get();
    long acknowledged = c == null ? 0 : c.acknowledged.get();
    long userAcknowledged = c == null ? 0 : c.userAcknowledged.get();
    long failed = c == null ? 0 : c.failed.get();
    int total = topo.devicesTotalByZone().getOrDefault(zoneCode, 0);
    ObjectNode z = Json.obj();
    z.put("zoneCode", zoneCode);
    String label = topo.zoneLabels().get(zoneCode);
    if (label != null) z.put("zoneLabel", label);
    z.put("devicesTotal", total);
    z.put("online", online);
    z.put("received", received);
    z.put("acknowledged", acknowledged);
    z.put("userAcknowledged", userAcknowledged);
    z.put("failed", failed);
    z.put("severity", ZoneStatus.deriveSeverity(total, online, received, acknowledged, failed));
    return z;
  }

  private Map<String, Integer> onlineByZone() {
    Map<String, Integer> out = new HashMap<>();
    for (ClientSession s : sessions.deviceSessions()) {
      String zone = s.zoneCode();
      if (zone != null) out.merge(zone, 1, Integer::sum);
    }
    return out;
  }

  private ObjectNode metricsNode() {
    ObjectNode m = Json.obj();
    m.put("connected", sessions.onlineDeviceCount());
    m.put("p50", metrics.p50());
    m.put("p95", metrics.p95());
    m.put("p99", metrics.p99());
    m.put("retryCount", metrics.retryCount());
    return m;
  }

  /**
   * Batched delta: only zones whose fields changed, metrics when changed,
   * activeAlerts as a FULL replacement list when changed. Returns the number
   * of subscribers the delta was written to (0 = nothing changed).
   */
  public int broadcastDelta() {
    rebuildIfDirty();
    ObjectNode current = snapshot();
    ObjectNode previous = lastBroadcast;
    ObjectNode delta = Json.obj();
    delta.put("version", 1);
    delta.put("type", "STATUS_DELTA");
    delta.put("buildingId", buildingId);
    delta.put("ts", current.get("ts").asText());

    boolean changed = false;
    if (previous == null) {
      // first broadcast after startup without subscribers: remember state only
      lastBroadcast = current;
      return 0;
    }
    ArrayNode changedFloors = Json.MAPPER.createArrayNode();
    ArrayNode prevFloors = (ArrayNode) previous.get("floors");
    ArrayNode curFloors = (ArrayNode) current.get("floors");
    for (int i = 0; i < curFloors.size(); i++) {
      ObjectNode curFloor = (ObjectNode) curFloors.get(i);
      ObjectNode prevFloor = (ObjectNode) prevFloors.get(i);
      ArrayNode curZones = (ArrayNode) curFloor.get("zones");
      ArrayNode prevZones = (ArrayNode) prevFloor.get("zones");
      ArrayNode dz = Json.MAPPER.createArrayNode();
      for (int j = 0; j < curZones.size(); j++) {
        if (!curZones.get(j).equals(prevZones.get(j))) {
          dz.add(curZones.get(j));
        }
      }
      if (!dz.isEmpty()) {
        ObjectNode df = changedFloors.addObject();
        df.put("floorNumber", curFloor.get("floorNumber").asInt());
        df.set("zones", dz);
      }
    }
    if (!changedFloors.isEmpty()) {
      delta.set("floors", changedFloors);
      changed = true;
    }
    if (!current.get("metrics").equals(previous.get("metrics"))) {
      delta.set("metrics", current.get("metrics"));
      changed = true;
    }
    if (!current.get("activeAlerts").equals(previous.get("activeAlerts"))) {
      delta.set("activeAlerts", current.get("activeAlerts"));
      changed = true;
    }
    if (!current.get("sosReports").equals(previous.get("sosReports"))) {
      delta.set("sosReports", current.get("sosReports")); // FULL replacement list, like activeAlerts
      changed = true;
    }
    if (!current.get("facilityReports").equals(previous.get("facilityReports"))) {
      delta.set("facilityReports", current.get("facilityReports")); // FULL replacement list
      changed = true;
    }
    if (!current.get("sensorPolicy").equals(previous.get("sensorPolicy"))) {
      delta.set("sensorPolicy", current.get("sensorPolicy"));
      changed = true;
    }
    if (!current.get("systemMode").equals(previous.get("systemMode"))) {
      delta.set("systemMode", current.get("systemMode"));
      changed = true;
    }
    if (!current.get("pendingSensorCountdowns").equals(previous.get("pendingSensorCountdowns"))) {
      delta.set("pendingSensorCountdowns", current.get("pendingSensorCountdowns"));
      changed = true;
    }
    if (!current.get("deviceTelemetry").equals(previous.get("deviceTelemetry"))) {
      delta.set("deviceTelemetry", current.get("deviceTelemetry"));
      changed = true;
    }
    if (!current.get("liveEvents").equals(previous.get("liveEvents"))) {
      delta.set("liveEvents", current.get("liveEvents"));
      changed = true;
    }
    lastBroadcast = current;
    if (!changed) return 0;
    String text = Json.write(delta);
    int sent = 0;
    for (WsConnection conn : subscribers) {
      if (conn.sendText(text)) sent++;
      else unsubscribe(conn);
    }
    return sent;
  }

  // ---- subscribers -----------------------------------------------------------

  public void subscribe(WsConnection conn) {
    rebuildIfDirty();
    // Contract: snapshot is the FIRST frame a subscriber sees. Enqueue it before
    // adding to subscribers so a concurrent broadcastDelta cannot jump the queue
    // (review H1-H4 residual R1). Async writer preserves FIFO order.
    conn.sendText(Json.write(snapshot()));
    subscribers.add(conn);
  }

  private void rebuildIfDirty() {
    long target = alertsGeneration.get();
    if (cacheGeneration.get() == target) return;
    try {
      rebuildAlertCache();
      // Publish a newer generation during the rebuild? Keep the older cached
      // generation so the next cycle/subscribe rebuilds again (no lost signal).
      cacheGeneration.accumulateAndGet(target, (cur, seen) -> cur < seen ? seen : cur);
    } catch (SQLException e) {
      LOG.warn("alert cache rebuild failed: {}", e.toString()); // cacheGeneration stays old -> retry
    }
  }

  public void unsubscribe(WsConnection conn) {
    subscribers.remove(conn);
  }

  public int subscriberCount() { return subscribers.size(); }

  public void closeAll() {
    for (WsConnection conn : subscribers) {
      conn.close();
    }
    subscribers.clear();
  }

  // ---- active alerts -----------------------------------------------------------

  private void rebuildAlertCache() throws SQLException {
    ArrayNode arr = Json.MAPPER.createArrayNode();
    Map<String, Map<DeliveryState, Integer>> stats = store.activeAlertStats(buildingId);
    for (Alert alert : store.activeAlerts(buildingId)) {
      AlertRevision revision = alerts.findRevision(alert.id(), alert.currentRevision()).orElse(null);
      if (revision == null) continue;
      Map<DeliveryState, Integer> alertStat = stats.getOrDefault(alert.id(), Map.of());
      int targeted = 0;
      for (int count : alertStat.values()) targeted += count;
      int userAcknowledged = alertStat.getOrDefault(DeliveryState.ACKNOWLEDGED, 0);
      // Funnel (Cảnh 3): a delivery has really reached the device only once the device
      // confirmed it — ACK_RECEIVED -> RECEIVED, ACK_USER -> ACKNOWLEDGED. SENT/PENDING/
      // RETRY_SCHEDULED/FAILED devices are not counted, so offline devices keep received < targeted.
      int acknowledged = alertStat.getOrDefault(DeliveryState.RECEIVED, 0) + userAcknowledged;
      int received = acknowledged;
      int failed = alertStat.getOrDefault(DeliveryState.FAILED, 0);
      int unacked = alertStat.getOrDefault(DeliveryState.PENDING, 0)
          + alertStat.getOrDefault(DeliveryState.SENT, 0)
          + alertStat.getOrDefault(DeliveryState.RETRY_SCHEDULED, 0);
      ObjectNode a = arr.addObject();
      a.put("alertId", alert.id());
      a.put("severity", alert.priority() == aegis.protocol.Priority.CRITICAL
          || alert.priority() == aegis.protocol.Priority.EMERGENCY ? "critical" : "warning");
      a.put("priority", alert.priority().name());
      a.put("category", alert.category());
      int scopeFloorNumber = 0;
      String scopeZoneCode = "";
      JsonNode meta = parseMeta(revision.metadataJson());
      JsonNode scope = meta.path("scope");
      if (scope.hasNonNull("floorNumber")) scopeFloorNumber = scope.get("floorNumber").asInt(0);
      if (scope.hasNonNull("zoneCode")) scopeZoneCode = scope.get("zoneCode").asText("");
      int floorNumber = scopeFloorNumber;
      String zoneCode = scopeZoneCode;
      if (zoneCode.isEmpty()) {
        // building/floor-wide alert: anchor to the first target device's zone
        Map<String, ServerStore.DeviceInfo> infoMap = this.topology.deviceInfo();
        List<String> deviceIds = alerts.targets(alert.id(), alert.currentRevision()).stream()
            .map(aegis.persistence.AlertTarget::deviceId).toList();
        for (String deviceId : deviceIds) {
          ServerStore.DeviceInfo info = infoMap.get(deviceId);
          if (info != null && info.zoneCode() != null) {
            floorNumber = info.floorNumber();
            zoneCode = info.zoneCode();
            break;
          }
        }
      }
      a.put("scopeFloorNumber", scopeFloorNumber);
      a.put("scopeZoneCode", scopeZoneCode);
      a.put("floorNumber", floorNumber);
      a.put("zoneCode", zoneCode);
      a.put("targeted", targeted);
      a.put("received", received);
      a.put("acknowledged", acknowledged);
      a.put("userAcknowledged", userAcknowledged);
      a.put("failed", failed);
      a.put("unacked", unacked);
      a.put("message", revision.title() + " · " + failed + " FAILED · " + unacked + " unacked");
      a.put("ts", Json.ts(alert.createdAt()));
    }
    alertCache = arr;
  }

  private static JsonNode parseMeta(String metadataJson) {
    try {
      JsonNode n = Json.MAPPER.readTree(metadataJson == null ? "{}" : metadataJson);
      return n.isObject() ? n : Json.obj();
    } catch (Exception e) {
      return Json.obj();
    }
  }
}
