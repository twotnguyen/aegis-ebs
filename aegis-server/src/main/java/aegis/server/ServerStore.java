package aegis.server;

import aegis.core.DeviceLocation;
import aegis.persistence.Alert;
import aegis.persistence.AlertRepo;
import aegis.persistence.AlertRevision;
import aegis.persistence.AlertState;
import aegis.persistence.AlertTarget;
import aegis.persistence.Db;
import aegis.persistence.Delivery;
import aegis.persistence.DeliveryRepo;
import aegis.persistence.DeliveryState;
import aegis.persistence.RoleGrantRepo;
import aegis.persistence.UserRepo;
import aegis.persistence.DeviceRepo;
import aegis.protocol.Priority;
import aegis.protocol.Role;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Server-side SQL that complements the persistence repos without modifying
 * them: building/floor/zone topology, incidents, alert_operations idempotency
 * lookups (UPDATE/CANCEL), per-device sync views and metric samples.
 * Same conventions as aegis-persistence: short-lived connections, UUID text
 * ids, UTC ISO-8601 timestamps, manual BEGIN IMMEDIATE for composite writes.
 */
public final class ServerStore {
  private static final Logger LOG = LoggerFactory.getLogger(ServerStore.class);
  private static final SecureRandom RANDOM = new SecureRandom();

  public record DeviceInfo(String deviceId, String buildingId, String floorId,
                           int floorNumber, String zoneCode) {}

  public record IncidentRow(String id, String buildingId, String openedBy, String kind,
                            String summary, boolean simulation, String state,
                            Instant openedAt, Instant closedAt) {}

  public record OperationRow(String id, String alertId, int revision, String kind, String state,
                             String requestedBy, String payloadHash) {}

  /** Active alert as seen by one device: latest revision content + its delivery. */
  public record DeviceAlert(Alert alert, AlertRevision revision, Delivery delivery) {}

  public record Tombstone(String alertId, int revision, AlertState state) {}

  /** Published scope parsed from an alert's revision metadata_json. */
  public record AlertScope(Integer floorNumber, String zoneCode) {}

  /** One targeted device; {@code received}/{@code userAcked} come from the ACKs it actually sent. */
  public record DeviceStatus(String deviceCode, int floorNumber, String zoneCode, String zoneLabel,
                             String state, int attempts, boolean received, boolean userAcked) {}

  /** Unified portable filter criteria for Audit Log queries &amp; CSV export (SQLite + PostgreSQL). */
  public record AuditFilter(
      String action,
      String outcome,
      String query,
      boolean excludeDuplicates,
      Instant from,
      Instant to,
      String incidentType,
      String severity,
      Integer floorNumber) {
    public static final AuditFilter EMPTY =
        new AuditFilter(null, null, null, false, null, null, null, null, null);
    public static final Set<String> VALID_INCIDENT_TYPES = Set.of(
        "ALL", "FIRE", "GAS_LEAK", "EVAC_SOS", "SECURITY",
        "INFRASTRUCTURE", "ALL_CLEAR", "OFFSITE", "ADMIN_SECURITY");
    public static final Set<String> VALID_SEVERITIES = Set.of(
        "ALL", "CRITICAL", "EMERGENCY", "WARNING", "INFO");
  }

  /** Full row model for CSV audit exports (includes complete 64-char SHA-256 chain hashes). */
  public record AuditExportRow(
      Long seqNo,
      String occurredAt,
      String severity,
      String incidentType,
      String outcome,
      String action,
      String actor,
      String scope,
      String detail,
      String entryHash,
      String prevHash) {}

  /** Raised when an alert state transition lost a TOCTOU race (alert no longer ACTIVE / revision changed). */
  public static final class ConflictException extends SQLException {
    public ConflictException(String message) { super(message); }
  }

  private final Db db;
  private final Clock clock;
  private final AlertRepo alerts;
  private final DeliveryRepo deliveries;

  public ServerStore(Db db, Clock clock, AlertRepo alerts, DeliveryRepo deliveries) {
    this.db = Objects.requireNonNull(db);
    this.clock = Objects.requireNonNull(clock);
    this.alerts = Objects.requireNonNull(alerts);
    this.deliveries = Objects.requireNonNull(deliveries);
  }

  // ---- topology ----------------------------------------------------------

  public boolean buildingExists(String buildingId) throws SQLException {
    try (Connection c = db.open();
         PreparedStatement ps = c.prepareStatement("SELECT 1 FROM buildings WHERE id=?")) {
      ps.setString(1, buildingId);
      try (ResultSet rs = ps.executeQuery()) { return rs.next(); }
    }
  }

  public Optional<String> floorId(String buildingId, int floorNumber) throws SQLException {
    try (Connection c = db.open();
         PreparedStatement ps = c.prepareStatement(
             "SELECT id FROM floors WHERE building_id=? AND floor_number=?")) {
      ps.setString(1, buildingId);
      ps.setInt(2, floorNumber);
      try (ResultSet rs = ps.executeQuery()) {
        return rs.next() ? Optional.of(rs.getString(1)) : Optional.empty();
      }
    }
  }

  public boolean deviceEnabled(String deviceId) throws SQLException {
    try (Connection c = db.open();
         PreparedStatement ps = c.prepareStatement("SELECT 1 FROM devices WHERE id=? AND enabled=1")) {
      ps.setString(1, deviceId);
      try (ResultSet rs = ps.executeQuery()) { return rs.next(); }
    }
  }

  public Optional<DeviceInfo> deviceInfo(String deviceId) throws SQLException {
    try (Connection c = db.open();
         PreparedStatement ps = c.prepareStatement(
             "SELECT d.id, f.building_id, d.floor_id, f.floor_number, z.zone_code "
                 + "FROM devices d JOIN floors f ON f.id=d.floor_id "
                 + "LEFT JOIN zone_devices zd ON zd.device_id=d.id "
                 + "LEFT JOIN zones z ON z.id=zd.zone_id WHERE d.id=?")) {
      ps.setString(1, deviceId);
      try (ResultSet rs = ps.executeQuery()) {
        if (!rs.next()) return Optional.empty();
        return Optional.of(new DeviceInfo(rs.getString(1), rs.getString(2), rs.getString(3),
            rs.getInt(4), rs.getString(5)));
      }
    }
  }

  /** Snapshot for TargetResolver: zoneId is the zone_code (unique per floor). */
  public List<DeviceLocation> deviceLocations() throws SQLException {
    List<DeviceLocation> out = new ArrayList<>();
    try (Connection c = db.open();
         PreparedStatement ps = c.prepareStatement(
             "SELECT d.id, f.building_id, d.floor_id, z.zone_code "
                 + "FROM devices d JOIN floors f ON f.id=d.floor_id "
                 + "LEFT JOIN zone_devices zd ON zd.device_id=d.id "
                 + "LEFT JOIN zones z ON z.id=zd.zone_id "
                 + "WHERE d.enabled=1 ORDER BY d.id");
         ResultSet rs = ps.executeQuery()) {
      while (rs.next()) {
        out.add(new DeviceLocation(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)));
      }
    }
    return out;
  }

  /** deviceId -> placement info for every enabled device (one query). */
  /** deviceId (UUID) -> human device code, e.g. DEV-A-F05-A-02 (dashboard labels). */
  public Map<String, String> deviceCodeMap() throws SQLException {
    Map<String, String> out = new LinkedHashMap<>();
    try (Connection c = db.open();
         PreparedStatement ps = c.prepareStatement("SELECT id, device_code FROM devices");
         ResultSet rs = ps.executeQuery()) {
      while (rs.next()) out.put(rs.getString(1), rs.getString(2));
    }
    return out;
  }

  public Map<String, DeviceInfo> deviceInfoMap() throws SQLException {
    Map<String, DeviceInfo> out = new LinkedHashMap<>();
    try (Connection c = db.open();
         PreparedStatement ps = c.prepareStatement(
             "SELECT d.id, f.building_id, d.floor_id, f.floor_number, z.zone_code "
                 + "FROM devices d JOIN floors f ON f.id=d.floor_id "
                 + "LEFT JOIN zone_devices zd ON zd.device_id=d.id "
                 + "LEFT JOIN zones z ON z.id=zd.zone_id WHERE d.enabled=1 ORDER BY d.id");
         ResultSet rs = ps.executeQuery()) {
      while (rs.next()) {
        out.put(rs.getString(1), new DeviceInfo(rs.getString(1), rs.getString(2), rs.getString(3),
            rs.getInt(4), rs.getString(5)));
      }
    }
    return out;
  }

  /** Provisioned ENABLED device count per zoneCode for the building (devicesTotal). */
  public Map<String, Integer> deviceCountByZone(String buildingId) throws SQLException {
    Map<String, Integer> out = new LinkedHashMap<>();
    try (Connection c = db.open();
         PreparedStatement ps = c.prepareStatement(
             "SELECT z.zone_code, COUNT(d.id) FROM zones z "
                 + "JOIN floors f ON f.id=z.floor_id "
                 + "LEFT JOIN zone_devices zd ON zd.zone_id=z.id "
                 + "LEFT JOIN devices d ON d.id=zd.device_id AND d.enabled=1 "
                 + "WHERE f.building_id=? GROUP BY z.id, z.zone_code, f.floor_number ORDER BY f.floor_number, z.zone_code")) {
      ps.setString(1, buildingId);
      try (ResultSet rs = ps.executeQuery()) {
        while (rs.next()) out.put(rs.getString(1), rs.getInt(2));
      }
    }
    return out;
  }

  /** zoneCode -> human-readable room/area label (e.g. F05-A -> "Phòng Kỹ thuật & Hành lang A"). */
  public Map<String, String> zoneLabels(String buildingId) throws SQLException {
    Map<String, String> out = new LinkedHashMap<>();
    try (Connection c = db.open();
         PreparedStatement ps = c.prepareStatement(
             "SELECT z.zone_code, z.label FROM zones z JOIN floors f ON f.id=z.floor_id "
                 + "WHERE f.building_id=? ORDER BY f.floor_number, z.zone_code")) {
      ps.setString(1, buildingId);
      try (ResultSet rs = ps.executeQuery()) {
        while (rs.next()) out.put(rs.getString(1), rs.getString(2));
      }
    }
    return out;
  }

  public Optional<String> deviceIdByCode(String deviceCode) throws SQLException {
    try (Connection c = db.open();
         PreparedStatement ps = c.prepareStatement("SELECT id FROM devices WHERE device_code=?")) {
      ps.setString(1, deviceCode);
      try (ResultSet rs = ps.executeQuery()) {
        return rs.next() ? Optional.of(rs.getString(1)) : Optional.empty();
      }
    }
  }

  public Optional<String> usernameById(String userId) throws SQLException {
    if (userId == null || userId.isBlank()) return Optional.empty();
    try (Connection c = db.open();
         PreparedStatement ps = c.prepareStatement("SELECT username FROM users WHERE id=?")) {
      ps.setString(1, userId);
      try (ResultSet rs = ps.executeQuery()) {
        return rs.next() ? Optional.of(rs.getString(1)) : Optional.empty();
      }
    }
  }

  /** floorNumber -> ordered zoneCodes (the 10x4 dashboard grid). */
  public Map<Integer, List<String>> zonesByFloor(String buildingId) throws SQLException {
    Map<Integer, List<String>> out = new LinkedHashMap<>();
    try (Connection c = db.open();
         PreparedStatement ps = c.prepareStatement(
             "SELECT f.floor_number, z.zone_code FROM zones z JOIN floors f ON f.id=z.floor_id "
                 + "WHERE f.building_id=? ORDER BY f.floor_number, z.zone_code")) {
      ps.setString(1, buildingId);
      try (ResultSet rs = ps.executeQuery()) {
        while (rs.next()) {
          out.computeIfAbsent(rs.getInt(1), k -> new ArrayList<>()).add(rs.getString(2));
        }
      }
    }
    return out;
  }

  // ---- incidents ---------------------------------------------------------

  public IncidentRow insertIncident(String buildingId, String openedBy, String kind,
                                    String summary, boolean simulation, String state)
      throws SQLException {
    String id = UUID.randomUUID().toString();
    Instant now = clock.instant();
    try (Connection c = db.open();
         PreparedStatement ps = c.prepareStatement(
             "INSERT INTO incidents(id,building_id,opened_by,kind,summary,simulation,state,opened_at) "
                 + "VALUES(?,?,?,?,?,?,?,?)")) {
      ps.setString(1, id);
      ps.setString(2, buildingId);
      ps.setString(3, openedBy);
      ps.setString(4, kind);
      ps.setString(5, summary);
      ps.setInt(6, simulation ? 1 : 0);
      ps.setString(7, state);
      ps.setString(8, Json.ts(now));
      ps.executeUpdate();
    }
    return new IncidentRow(id, buildingId, openedBy, kind, summary, simulation, state, now, null);
  }

  public Optional<IncidentRow> findIncident(String id) throws SQLException {
    try (Connection c = db.open();
         PreparedStatement ps = c.prepareStatement("SELECT * FROM incidents WHERE id=?")) {
      ps.setString(1, id);
      try (ResultSet rs = ps.executeQuery()) {
        if (!rs.next()) return Optional.empty();
        String closed = rs.getString("closed_at");
        return Optional.of(new IncidentRow(rs.getString("id"), rs.getString("building_id"),
            rs.getString("opened_by"), rs.getString("kind"), rs.getString("summary"),
            rs.getInt("simulation") == 1, rs.getString("state"),
            Instant.parse(rs.getString("opened_at")), closed == null ? null : Instant.parse(closed)));
      }
    }
  }

  public boolean updateIncidentState(String id, String state, Instant closedAt) throws SQLException {
    try (Connection c = db.open();
         PreparedStatement ps = c.prepareStatement(
             "UPDATE incidents SET state=?, closed_at=? WHERE id=?")) {
      ps.setString(1, state);
      ps.setString(2, closedAt == null ? null : Json.ts(closedAt));
      ps.setString(3, id);
      return ps.executeUpdate() == 1;
    }
  }

  public void insertIncidentEvent(String incidentId, String eventKind, String actorId,
                                  String correlationId, String payloadJson) throws SQLException {
    try (Connection c = db.open()) {
      insertIncidentEventOn(c, incidentId, eventKind, actorId, correlationId, payloadJson,
          clock.instant());
    }
  }

  /** Insert within an existing transaction/connection (atomic incident writes, S-09). */
  private void insertIncidentEventOn(Connection c, String incidentId, String eventKind,
                                     String actorId, String correlationId, String payloadJson,
                                     Instant at) throws SQLException {
    try (PreparedStatement ps = c.prepareStatement(
        "INSERT INTO incident_events(id,incident_id,occurred_at,event_kind,actor_id,correlation_id,payload_json) "
            + "VALUES(?,?,?,?,?,?,?)")) {
      ps.setString(1, UUID.randomUUID().toString());
      ps.setString(2, incidentId);
      ps.setString(3, Json.ts(at));
      ps.setString(4, eventKind);
      ps.setString(5, actorId);
      ps.setString(6, correlationId);
      ps.setString(7, payloadJson);
      ps.executeUpdate();
    }
  }

  public void linkIncidentAlert(String incidentId, String alertId) throws SQLException {
    try (Connection c = db.open();
         PreparedStatement ps = c.prepareStatement(
             "INSERT INTO incident_alerts(incident_id,alert_id) VALUES(?,?) ON CONFLICT DO NOTHING")) {
      ps.setString(1, incidentId);
      ps.setString(2, alertId);
      ps.executeUpdate();
    }
  }

  // ---- alert_operations (idempotency for UPDATE/CANCEL; PUBLISH via publisher) ----

  public Optional<OperationRow> findOperationByRequestId(String requestId) throws SQLException {
    try (Connection c = db.open();
         PreparedStatement ps = c.prepareStatement(
             "SELECT id,alert_id,revision,operation_kind,state,requested_by,payload_hash "
                 + "FROM alert_operations WHERE request_id=?")) {
      ps.setString(1, requestId);
      try (ResultSet rs = ps.executeQuery()) {
        if (!rs.next()) return Optional.empty();
        return Optional.of(new OperationRow(rs.getString(1), rs.getString(2), rs.getInt(3),
            rs.getString(4), rs.getString(5), rs.getString(6), rs.getString(7)));
      }
    }
  }


  public OperationRow insertOperation(String alertId, int revision, String kind, String requestedBy,
                                      String requestId, String payloadHash) throws SQLException {
    try (Connection c = db.open()) {
      return insertOperationOn(c, alertId, revision, kind, requestedBy, requestId, payloadHash);
    }
  }

  /** Insert within an existing transaction/connection (composite alert writes, S-09). */
  public OperationRow insertOperationOn(Connection c, String alertId, int revision, String kind,
                                        String requestedBy, String requestId, String payloadHash)
      throws SQLException {
    String id = UUID.randomUUID().toString();
    try (PreparedStatement ps = c.prepareStatement(
        "INSERT INTO alert_operations(id,alert_id,revision,operation_kind,requested_by,requested_at,"
            + "request_id,payload_hash,state) VALUES(?,?,?,?,?,?,?,?,?)")) {
      ps.setString(1, id);
      ps.setString(2, alertId);
      ps.setInt(3, revision);
      ps.setString(4, kind);
      ps.setString(5, requestedBy);
      ps.setString(6, Json.ts(clock.instant()));
      ps.setString(7, requestId);
      ps.setString(8, payloadHash);
      ps.setString(9, "DONE");
      ps.executeUpdate();
    }
    return new OperationRow(id, alertId, revision, kind, "DONE", requestedBy, payloadHash);
  }

  // ---- atomic alert lifecycle writes (S-09) ----------------------------------

  /** Result of an atomic cancel: the operation row + every targeted device. */
  public record CancelResult(OperationRow operation, List<String> deviceIds) {}

  /**
   * ALERT_UPDATE core in ONE BEGIN IMMEDIATE transaction: new revision +
   * current_revision bump + fresh target snapshot/deliveries + supersede of
   * stale deliveries + idempotency operation. A crash/failure at any step
   * rolls the whole update back (no "invisible" alert with a bumped revision
   * but no deliveries). The caller enqueues the returned deliveries ONLY
   * after commit.
   */
  public List<Delivery> applyUpdate(String alertId, int newRevision, String title, String body,
                                    String metadataJson, String userId, String requestId,
                                    String payloadHash) throws SQLException {
    List<Delivery> fresh = new ArrayList<>();
    try (Connection c = db.open(); Statement s = c.createStatement()) {
      db.beginWrite(c);
      try {
        try (PreparedStatement ps = c.prepareStatement(
            "UPDATE alerts SET current_revision=? WHERE id=? AND state='ACTIVE' AND current_revision=?")) {
          ps.setInt(1, newRevision);
          ps.setString(2, alertId);
          ps.setInt(3, newRevision - 1);
          if (ps.executeUpdate() == 0) {
            throw new ConflictException("alert is no longer ACTIVE or revision changed");
          }
        }
        AlertRevision revision = new AlertRevision(alertId, newRevision, title, body,
            metadataJson, clock.instant(), userId);
        AlertRepo.insertRevisionOn(c, revision);
        List<String> prevDeviceIds = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(
            "SELECT device_id FROM alert_targets WHERE alert_id=? AND revision=? ORDER BY id")) {
          ps.setString(1, alertId);
          ps.setInt(2, newRevision - 1);
          try (ResultSet rs = ps.executeQuery()) {
            while (rs.next()) prevDeviceIds.add(rs.getString(1));
          }
        }
        for (String deviceId : prevDeviceIds) {
          AlertRepo.insertTargetOn(c, new AlertTarget(UUID.randomUUID().toString(),
              alertId, newRevision, deviceId));
          Delivery d = new Delivery(UUID.randomUUID().toString(), alertId, newRevision,
              deviceId, DeliveryState.PENDING, null, 0, clock.instant());
          DeliveryRepo.insertOn(c, d);
          fresh.add(d);
        }
        List<String> staleDeliveryIds = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(
            "SELECT id, revision, state FROM deliveries WHERE alert_id=?")) {
          ps.setString(1, alertId);
          try (ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
              int rev = rs.getInt(2);
              DeliveryState st = DeliveryState.valueOf(rs.getString(3));
              if (rev < newRevision && st.isActive()) {
                staleDeliveryIds.add(rs.getString(1));
              }
            }
          }
        }
        for (String staleId : staleDeliveryIds) {
          cancelDeliveryOn(c, staleId);
        }
        insertOperationOn(c, alertId, newRevision, "UPDATE", userId, requestId, payloadHash);
        s.execute("COMMIT");
      } catch (SQLException | RuntimeException e) {
        try { s.execute("ROLLBACK"); } catch (SQLException rollback) { e.addSuppressed(rollback); }
        throw e;
      }
    }
    return fresh;
  }

  /**
   * ALERT_CANCEL core in ONE transaction: alert tombstone + delivery
   * tombstones + idempotency operation. CANCEL_PUSH fanout happens in the
   * caller AFTER commit.
   */
  public CancelResult applyCancel(String alertId, int currentRevision, String userId,
                                  String requestId, String payloadHash) throws SQLException {
    Set<String> deviceIds = new LinkedHashSet<>(); // one CANCEL_PUSH per device, however many revisions
    OperationRow op;
    try (Connection c = db.open(); Statement s = c.createStatement()) {
      db.beginWrite(c);
      try {
        try (PreparedStatement ps = c.prepareStatement(
            "UPDATE alerts SET state='CANCELLED' WHERE id=? AND state='ACTIVE'")) {
          ps.setString(1, alertId);
          if (ps.executeUpdate() == 0) {
            throw new ConflictException("alert is no longer ACTIVE");
          }
        }
        List<String> toCancel = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(
            "SELECT id, device_id, state FROM deliveries WHERE alert_id=? ORDER BY created_at, id")) {
          ps.setString(1, alertId);
          try (ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
              String did = rs.getString(1);
              deviceIds.add(rs.getString(2));
              DeliveryState st = DeliveryState.valueOf(rs.getString(3));
              if (st.isActive() || st == DeliveryState.RECEIVED || st == DeliveryState.ACKNOWLEDGED) {
                toCancel.add(did);
              }
            }
          }
        }
        for (String did : toCancel) {
          cancelDeliveryOn(c, did);
        }
        op = insertOperationOn(c, alertId, currentRevision, "CANCEL", userId, requestId, payloadHash);
        s.execute("COMMIT");
      } catch (SQLException | RuntimeException e) {
        try { s.execute("ROLLBACK"); } catch (SQLException rollback) { e.addSuppressed(rollback); }
        throw e;
      }
    }
    return new CancelResult(op, List.copyOf(deviceIds));
  }

  private static void cancelDeliveryOn(Connection c, String deliveryId) throws SQLException {
    try (PreparedStatement ps = c.prepareStatement(
        "UPDATE deliveries SET state='CANCELLED', next_retry_at=NULL WHERE id=?")) {
      ps.setString(1, deliveryId);
      ps.executeUpdate();
    }
  }

  // ---- atomic incident writes (S-09) ------------------------------------------

  /** Incident + its opening event in ONE transaction (no orphan incidents). */
  public IncidentRow createIncidentAtomic(String buildingId, String openedBy, String kind,
                                          String summary, boolean simulation, String state,
                                          String eventKind, String correlationId,
                                          String eventPayloadJson) throws SQLException {
    String id = UUID.randomUUID().toString();
    Instant now = clock.instant();
    try (Connection c = db.open(); Statement s = c.createStatement()) {
      db.beginWrite(c);
      try {
        try (PreparedStatement ps = c.prepareStatement(
            "INSERT INTO incidents(id,building_id,opened_by,kind,summary,simulation,state,opened_at) "
                + "VALUES(?,?,?,?,?,?,?,?)")) {
          ps.setString(1, id);
          ps.setString(2, buildingId);
          ps.setString(3, openedBy);
          ps.setString(4, kind);
          ps.setString(5, summary);
          ps.setInt(6, simulation ? 1 : 0);
          ps.setString(7, state);
          ps.setString(8, Json.ts(now));
          ps.executeUpdate();
        }
        insertIncidentEventOn(c, id, eventKind, openedBy, correlationId, eventPayloadJson, now);
        s.execute("COMMIT");
      } catch (SQLException | RuntimeException e) {
        try { s.execute("ROLLBACK"); } catch (SQLException rollback) { e.addSuppressed(rollback); }
        throw e;
      }
    }
    return new IncidentRow(id, buildingId, openedBy, kind, summary, simulation, state, now, null);
  }

  /** Incident state change + its timeline event in ONE transaction. */
  public boolean transitionIncidentAtomic(String incidentId, String newState, Instant closedAt,
                                          String eventKind, String actorId, String correlationId,
                                          String eventPayloadJson) throws SQLException {
    try (Connection c = db.open(); Statement s = c.createStatement()) {
      db.beginWrite(c);
      try {
        try (PreparedStatement ps = c.prepareStatement(
            "UPDATE incidents SET state=?, closed_at=? WHERE id=?")) {
          ps.setString(1, newState);
          ps.setString(2, closedAt == null ? null : Json.ts(closedAt));
          ps.setString(3, incidentId);
          if (ps.executeUpdate() != 1) {
            throw new SQLException("unknown incident: " + incidentId);
          }
        }
        insertIncidentEventOn(c, incidentId, eventKind, actorId, correlationId, eventPayloadJson,
            clock.instant());
        s.execute("COMMIT");
        return true;
      } catch (SQLException | RuntimeException e) {
        try { s.execute("ROLLBACK"); } catch (SQLException rollback) { e.addSuppressed(rollback); }
        throw e;
      }
    }
  }

  // ---- alert views -------------------------------------------------------

  public List<Alert> activeAlerts(String buildingId) throws SQLException {
    List<Alert> out = new ArrayList<>();
    String now = Json.ts(clock.instant());
    try (Connection c = db.open();
         PreparedStatement ps = c.prepareStatement(
             "SELECT id FROM alerts WHERE building_id=? AND state='ACTIVE' "
                 + "AND (expires_at IS NULL OR expires_at > ?) ORDER BY created_at, id")) {
      ps.setString(1, buildingId);
      ps.setString(2, now);
      try (ResultSet rs = ps.executeQuery()) {
        while (rs.next()) {
          alerts.findById(rs.getString(1)).ifPresent(out::add);
        }
      }
    }
    return out;
  }

  /** Marks overdue ACTIVE alerts EXPIRED (tombstone) and expires active deliveries atomically. */
  public List<String> expireOverdue() throws SQLException {
    String now = Json.ts(clock.instant());
    List<String> candidates = new ArrayList<>();
    try (Connection c = db.open();
         PreparedStatement ps = c.prepareStatement(
             "SELECT id FROM alerts WHERE state='ACTIVE' AND expires_at IS NOT NULL AND expires_at <= ?")) {
      ps.setString(1, now);
      try (ResultSet rs = ps.executeQuery()) {
        while (rs.next()) candidates.add(rs.getString(1));
      }
    }
    if (candidates.isEmpty()) return List.of();
    List<String> expired = new ArrayList<>();
    try (Connection c = db.open(); Statement s = c.createStatement()) {
      db.beginWrite(c);
      try {
        try (PreparedStatement upAlert = c.prepareStatement(
                 "UPDATE alerts SET state='EXPIRED' WHERE id=? AND state='ACTIVE' "
                     + "AND expires_at IS NOT NULL AND expires_at <= ?");
             PreparedStatement upDeliveries = c.prepareStatement(
                 "UPDATE deliveries SET state='EXPIRED', next_retry_at=NULL "
                     + "WHERE alert_id=? AND state IN ('PENDING','SENT','RETRY_SCHEDULED','FAILED')")) {
          for (String id : candidates) {
            upAlert.setString(1, id);
            upAlert.setString(2, now);
            if (upAlert.executeUpdate() == 1) {
              upDeliveries.setString(1, id);
              upDeliveries.executeUpdate();
              expired.add(id);
            }
          }
        }
        s.execute("COMMIT");
      } catch (SQLException | RuntimeException e) {
        try { s.execute("ROLLBACK"); } catch (SQLException rollback) { e.addSuppressed(rollback); }
        throw e;
      }
    }
    return expired;
  }

  /** Reads the published scope (floorNumber, zoneCode) of an alert's current revision, if present. */
  public Optional<AlertScope> alertScope(String alertId) throws SQLException {
    Optional<Alert> alert = alerts.findById(alertId);
    if (alert.isEmpty()) return Optional.empty();
    Optional<AlertRevision> rev = alerts.findRevision(alertId, alert.get().currentRevision());
    if (rev.isEmpty()) return Optional.empty();
    try {
      com.fasterxml.jackson.databind.JsonNode meta = Json.MAPPER.readTree(
          rev.get().metadataJson() == null ? "{}" : rev.get().metadataJson());
      com.fasterxml.jackson.databind.JsonNode scope = meta.path("scope");
      Integer floorNumber = scope.hasNonNull("floorNumber") ? scope.get("floorNumber").asInt() : null;
      String zoneCode = scope.hasNonNull("zoneCode") ? scope.get("zoneCode").asText() : null;
      if (zoneCode != null && zoneCode.isBlank()) zoneCode = null;
      return Optional.of(new AlertScope(floorNumber, zoneCode));
    } catch (Exception e) {
      return Optional.of(new AlertScope(null, null));
    }
  }

  /** ACTIVE alerts targeting the device, with latest revision + delivery row. */
  public List<DeviceAlert> activeAlertsForDevice(String deviceId) throws SQLException {
    List<DeviceAlert> out = new ArrayList<>();
    String now = Json.ts(clock.instant());
    List<String> alertIds = new ArrayList<>();
    try (Connection c = db.open();
         PreparedStatement ps = c.prepareStatement(
             "SELECT DISTINCT a.id FROM alerts a JOIN alert_targets t ON t.alert_id=a.id "
                 + "WHERE t.device_id=? AND a.state='ACTIVE' "
                 + "AND (a.expires_at IS NULL OR a.expires_at > ?) ORDER BY a.id")) {
      ps.setString(1, deviceId);
      ps.setString(2, now);
      try (ResultSet rs = ps.executeQuery()) {
        while (rs.next()) alertIds.add(rs.getString(1));
      }
    }
    for (String alertId : alertIds) {
      Optional<Alert> alert = alerts.findById(alertId);
      if (alert.isEmpty()) continue;
      int rev = alert.get().currentRevision();
      Optional<AlertRevision> revision = alerts.findRevision(alertId, rev);
      Optional<Delivery> delivery = deliveryFor(alertId, rev, deviceId);
      if (revision.isPresent() && delivery.isPresent()) {
        out.add(new DeviceAlert(alert.get(), revision.get(), delivery.get()));
      }
    }
    return out;
  }

  /** Cancelled/expired alerts the device once targeted (never redisplayed). */
  public List<Tombstone> tombstonesForDevice(String deviceId) throws SQLException {
    List<Tombstone> out = new ArrayList<>();
    try (Connection c = db.open();
         PreparedStatement ps = c.prepareStatement(
             "SELECT DISTINCT a.id, a.current_revision, a.state FROM alerts a "
                 + "JOIN alert_targets t ON t.alert_id=a.id "
                 + "WHERE t.device_id=? AND a.state IN ('CANCELLED','EXPIRED') ORDER BY a.id")) {
      ps.setString(1, deviceId);
      try (ResultSet rs = ps.executeQuery()) {
        while (rs.next()) {
          out.add(new Tombstone(rs.getString(1), rs.getInt(2), AlertState.valueOf(rs.getString(3))));
        }
      }
    }
    return out;
  }

  public List<DeviceStatus> deviceStatuses(String alertId, int revision) throws SQLException {
    String acked = "EXISTS(SELECT 1 FROM device_acks k WHERE k.delivery_id=dl.id AND k.ack_kind";
    try (Connection c = db.open();
         PreparedStatement ps = c.prepareStatement(
             "SELECT d.device_code, f.floor_number, z.zone_code, COALESCE(z.label, z.zone_code, ''), "
                 + "dl.state, dl.attempt_count, "
                 + acked + " IN ('RECEIVED','USER')), " + acked + "='USER') "
                 + "FROM deliveries dl JOIN devices d ON d.id=dl.device_id JOIN floors f ON f.id=d.floor_id "
                 + "LEFT JOIN zone_devices zd ON zd.device_id=d.id LEFT JOIN zones z ON z.id=zd.zone_id "
                 + "WHERE dl.alert_id=? AND dl.revision=? ORDER BY f.floor_number, d.device_code")) {
      ps.setString(1, alertId);
      ps.setInt(2, revision);
      try (ResultSet rs = ps.executeQuery()) {
        List<DeviceStatus> out = new ArrayList<>();
        while (rs.next()) {
          out.add(new DeviceStatus(rs.getString(1), rs.getInt(2), rs.getString(3), rs.getString(4),
              rs.getString(5), rs.getInt(6), rs.getBoolean(7), rs.getBoolean(8)));
        }
        return out;
      }
    }
  }

  public Optional<Delivery> deliveryFor(String alertId, int revision, String deviceId)
      throws SQLException {
    try (Connection c = db.open();
         PreparedStatement ps = c.prepareStatement(
             "SELECT id FROM deliveries WHERE alert_id=? AND revision=? AND device_id=?")) {
      ps.setString(1, alertId);
      ps.setInt(2, revision);
      ps.setString(3, deviceId);
      try (ResultSet rs = ps.executeQuery()) {
        if (!rs.next()) return Optional.empty();
        return deliveries.findById(rs.getString(1));
      }
    }
  }

  public List<Delivery> activeDeliveriesForDevice(String deviceId) throws SQLException {
    List<Delivery> out = new ArrayList<>();
    try (Connection c = db.open();
         PreparedStatement ps = c.prepareStatement(
             "SELECT id FROM deliveries WHERE device_id=? "
                 + "AND state IN ('PENDING','SENT','RETRY_SCHEDULED','FAILED') ORDER BY created_at, id")) {
      ps.setString(1, deviceId);
      try (ResultSet rs = ps.executeQuery()) {
        while (rs.next()) {
          deliveries.findById(rs.getString(1)).ifPresent(out::add);
        }
      }
    }
    return out;
  }

  public Map<DeliveryState, Integer> alertStats(String alertId) throws SQLException {
    Map<DeliveryState, Integer> out = new LinkedHashMap<>();
    for (DeliveryState s : DeliveryState.values()) out.put(s, 0);
    for (Delivery d : deliveries.findByAlert(alertId)) {
      out.merge(d.state(), 1, Integer::sum);
    }
    return out;
  }

  /** Delivery state counts for ALL active alerts of a building (current revision only) in ONE query. */
  public Map<String, Map<DeliveryState, Integer>> activeAlertStats(String buildingId)
      throws SQLException {
    Map<String, Map<DeliveryState, Integer>> out = new LinkedHashMap<>();
    try (Connection c = db.open();
         PreparedStatement ps = c.prepareStatement(
             "SELECT d.alert_id, d.state, COUNT(*) FROM deliveries d "
                 + "JOIN alerts a ON a.id=d.alert_id "
                 + "WHERE a.building_id=? AND a.state='ACTIVE' AND d.revision=a.current_revision "
                 + "GROUP BY d.alert_id, d.state")) {
      ps.setString(1, buildingId);
      try (ResultSet rs = ps.executeQuery()) {
        while (rs.next()) {
          out.computeIfAbsent(rs.getString(1), k -> new LinkedHashMap<>())
              .put(DeliveryState.valueOf(rs.getString(2)), rs.getInt(3));
        }
      }
    }
    return out;
  }

  // ---- metrics samples ----------------------------------------------------

  public void insertMetricSample(String name, double value, String unit, String tagsJson)
      throws SQLException {
    try (Connection c = db.open();
         PreparedStatement ps = c.prepareStatement(
             "INSERT INTO metrics_samples(id,recorded_at,metric_name,metric_value,unit,tags_json) "
                 + "VALUES(?,?,?,?,?,?)")) {
      ps.setString(1, UUID.randomUUID().toString());
      ps.setString(2, Json.ts(clock.instant()));
      ps.setString(3, name);
      ps.setDouble(4, value);
      ps.setString(5, unit);
      ps.setString(6, tagsJson);
      ps.executeUpdate();
    }
  }

  // ---- demo world seeding --------------------------------------------------

  /**
   * Idempotent demo seed: building AEGIS-BLD-A, floors 1..10, zones A..D per
   * floor, {@code devicesPerZone} devices per zone, demo operators with grants.
   * All credentials are Argon2id hashes (shared lab credential by default, or
   * unique per-device secrets when {@code uniqueDeviceSecrets == true}).
   */
  public void seedWorld(String buildingId, int devicesPerZone, PasswordHasher hasher)
      throws SQLException {
    seedWorld(buildingId, devicesPerZone, hasher, false, null);
  }

  /**
   * Idempotent demo seed with optional per-device unique secrets. When
   * {@code uniqueDeviceSecrets} is true, each device receives an independent
   * 144-bit URL-safe random secret (Argon2id-hashed individually) and the map
   * is written to {@code secretsOutputPath} if non-null.
   */
  /** Dedicated wall-mounted ESP32-S3 fire/gas sensor & alarm beacon on Floor 5 Zone A. */
  public static final String HARDWARE_BEACON_CODE = "DEV-A-F05-A-02";

  /** Returns true if a device code represents a wall-mounted IoT sensor/alarm beacon rather than an office workstation. */
  public static boolean isHardwareBeaconCode(String deviceCode) {
    if (deviceCode == null || deviceCode.isBlank()) return false;
    String upper = deviceCode.trim().toUpperCase(java.util.Locale.ROOT);
    return HARDWARE_BEACON_CODE.equals(upper)
        || upper.startsWith("BEACON-")
        || upper.startsWith("ESP32-")
        || upper.startsWith("SENSOR-");
  }

  public Map<String, String> seedWorld(String buildingId, int devicesPerZone, PasswordHasher hasher,
                                       boolean uniqueDeviceSecrets, Path secretsOutputPath)
      throws SQLException {
    return seedWorld(buildingId, devicesPerZone, hasher, uniqueDeviceSecrets, secretsOutputPath, false);
  }

  public Map<String, String> seedWorld(String buildingId, int devicesPerZone, PasswordHasher hasher,
                                       boolean uniqueDeviceSecrets, Path secretsOutputPath,
                                       boolean includeHardwareBeacon)
      throws SQLException {
    if (buildingExists(buildingId)) return Map.of();
    String[] letters = {"A", "B", "C", "D"};
    String sharedDeviceHash = null;
    Map<String, String> generatedSecrets = new LinkedHashMap<>();
    Map<String, String> precomputedDeviceHashes = new LinkedHashMap<>();
    boolean extraBeacon = includeHardwareBeacon && devicesPerZone < 2;
    if (!uniqueDeviceSecrets) {
      sharedDeviceHash = hasher.hash("device-demo-secret");
      LOG.info("seeding demo devices with shared lab credential (pass --unique-device-secrets for per-device credentials)");
    } else {
      // Pre-generate and Argon2id-hash per-device secrets BEFORE acquiring the DB write lock (P3-2).
      for (int f = 1; f <= 10; f++) {
        for (String letter : letters) {
          for (int d = 1; d <= devicesPerZone; d++) {
            String code = String.format("DEV-A-F%02d-%s-%02d", f, letter, d);
            byte[] raw = new byte[18];
            RANDOM.nextBytes(raw);
            String secret = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
            generatedSecrets.put(code, secret);
            precomputedDeviceHashes.put(code, hasher.hash(secret));
          }
        }
      }
      if (extraBeacon) {
        byte[] raw = new byte[18];
        RANDOM.nextBytes(raw);
        String secret = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        generatedSecrets.put(HARDWARE_BEACON_CODE, secret);
        precomputedDeviceHashes.put(HARDWARE_BEACON_CODE, hasher.hash(secret));
      }
    }
    // Pre-hash demo operator passwords outside the DB write lock too.
    String adminHash = hasher.hash("admin-demo-secret");
    String secopsHash = hasher.hash("secops-demo-secret");
    String floor7Hash = hasher.hash("floor7-demo-secret");
    String employeeHash = hasher.hash("employee-demo-secret");

    Instant now = clock.instant();
    try (Connection c = db.open(); Statement s = c.createStatement()) {
      db.beginWrite(c);
      try {
        try (PreparedStatement ps = c.prepareStatement(
            "INSERT INTO buildings(id,code,name) VALUES(?,?,?)")) {
          ps.setString(1, buildingId);
          ps.setString(2, "A");
          ps.setString(3, "AEGIS Tower A");
          ps.executeUpdate();
        }
        String floor7Id = null;
        for (int f = 1; f <= 10; f++) {
          String floorId = UUID.randomUUID().toString();
          if (f == 7) floor7Id = floorId;
          try (PreparedStatement ps = c.prepareStatement(
              "INSERT INTO floors(id,building_id,floor_number,label) VALUES(?,?,?,?)")) {
            ps.setString(1, floorId);
            ps.setString(2, buildingId);
            ps.setInt(3, f);
            ps.setString(4, "Floor " + f);
            ps.executeUpdate();
          }
          for (String letter : letters) {
            String zoneCode = String.format("F%02d-%s", f, letter);
            String zoneId = UUID.randomUUID().toString();
            try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO zones(id,floor_id,zone_code,label) VALUES(?,?,?,?)")) {
              ps.setString(1, zoneId);
              ps.setString(2, floorId);
              ps.setString(3, zoneCode);
              ps.setString(4, officeZoneLabel(f, letter));
              ps.executeUpdate();
            }
            for (int d = 1; d <= devicesPerZone; d++) {
              String deviceId = UUID.randomUUID().toString();
              String code = String.format("DEV-A-F%02d-%s-%02d", f, letter, d);
              String credHash = uniqueDeviceSecrets ? precomputedDeviceHashes.get(code) : sharedDeviceHash;
              try (PreparedStatement ps = c.prepareStatement(
                  "INSERT INTO devices(id,floor_id,device_code,credential_hash,enabled,enrolled_at) "
                      + "VALUES(?,?,?,?,1,?)")) {
                ps.setString(1, deviceId);
                ps.setString(2, floorId);
                ps.setString(3, code);
                ps.setString(4, credHash);
                ps.setString(5, Json.ts(now));
                ps.executeUpdate();
              }
              try (PreparedStatement ps = c.prepareStatement(
                  "INSERT INTO zone_devices(zone_id,device_id,assigned_at) VALUES(?,?,?)")) {
                ps.setString(1, zoneId);
                ps.setString(2, deviceId);
                ps.setString(3, Json.ts(now));
                ps.executeUpdate();
              }
            }
            if (extraBeacon && f == 5 && "A".equals(letter)) {
              String beaconId = UUID.randomUUID().toString();
              String beaconHash = uniqueDeviceSecrets
                  ? precomputedDeviceHashes.get(HARDWARE_BEACON_CODE)
                  : sharedDeviceHash;
              try (PreparedStatement ps = c.prepareStatement(
                  "INSERT INTO devices(id,floor_id,device_code,credential_hash,enabled,enrolled_at) "
                      + "VALUES(?,?,?,?,1,?)")) {
                ps.setString(1, beaconId);
                ps.setString(2, floorId);
                ps.setString(3, HARDWARE_BEACON_CODE);
                ps.setString(4, beaconHash);
                ps.setString(5, Json.ts(now));
                ps.executeUpdate();
              }
              try (PreparedStatement ps = c.prepareStatement(
                  "INSERT INTO zone_devices(zone_id,device_id,assigned_at) VALUES(?,?,?)")) {
                ps.setString(1, zoneId);
                ps.setString(2, beaconId);
                ps.setString(3, Json.ts(now));
                ps.executeUpdate();
              }
            }
          }
        }
        // Demo operators (Argon2id hashes).
        String adminId = seedUser(c, "admin", adminHash, Role.SYSTEM_ADMIN, now);
        String secopsId = seedUser(c, "secops", secopsHash, Role.SECURITY_OPERATOR, now);
        String floor7UserId = seedUser(c, "floor7", floor7Hash, Role.FLOOR_MANAGER, now);
        seedUser(c, "employee", employeeHash, Role.EMPLOYEE, now);
        seedGrant(c, secopsId, buildingId, null, now);
        seedGrant(c, floor7UserId, buildingId, floor7Id, now);
        seedTemplatesOn(c);
        s.execute("COMMIT");
      } catch (SQLException | RuntimeException e) {
        try { s.execute("ROLLBACK"); } catch (SQLException rollback) { e.addSuppressed(rollback); }
        throw e;
      }
    }
    if (uniqueDeviceSecrets && secretsOutputPath != null && !generatedSecrets.isEmpty()) {
      writeDeviceSecretsFile(secretsOutputPath, buildingId, now, generatedSecrets);
    }
    return generatedSecrets;
  }

  private static void writeDeviceSecretsFile(Path path, String buildingId, Instant now,
                                             Map<String, String> secrets) {
    try {
      Path abs = path.toAbsolutePath();
      if (abs.getParent() != null) Files.createDirectories(abs.getParent());
      var root = Json.obj();
      root.put("buildingId", buildingId);
      root.put("generatedAt", Json.ts(now));
      var devNode = root.putObject("devices");
      secrets.forEach(devNode::put);
      byte[] bytes = (Json.MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(root) + "\n")
          .getBytes(StandardCharsets.UTF_8);
      Set<OpenOption> opts = Set.of(
          StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
      try {
        // Create atomically with 0600 POSIX permissions so secrets are never world-readable (P3-2).
        FileAttribute<Set<PosixFilePermission>> attrs =
            PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"));
        try (SeekableByteChannel ch = Files.newByteChannel(abs, opts, attrs)) {
          ByteBuffer buf = ByteBuffer.wrap(bytes);
          while (buf.hasRemaining()) ch.write(buf);
        }
        Files.setPosixFilePermissions(abs, PosixFilePermissions.fromString("rw-------"));
      } catch (UnsupportedOperationException nonPosix) {
        Files.write(abs, bytes);
      }
      LOG.info("wrote {} unique device secrets to {}", secrets.size(), abs);
    } catch (IOException e) {
      LOG.warn("failed writing unique device secrets file {}: {}", path, e.toString());
    }
  }

  /** Recent alerts (current revision) formatted for Bài 6 TLS AlertArchive snapshot. */
  public List<aegis.networklab.AlertContent> recentArchiveAlerts(String buildingId, int limit)
      throws SQLException {
    List<aegis.networklab.AlertContent> out = new ArrayList<>();
    try (Connection c = db.open();
         PreparedStatement ps = c.prepareStatement(
             "SELECT a.id, a.current_revision, r.title, r.body, a.priority, r.created_at "
                 + "FROM alerts a JOIN alert_revisions r "
                 + "ON r.alert_id=a.id AND r.revision=a.current_revision "
                 + "WHERE a.building_id=? ORDER BY a.created_at DESC, a.id DESC LIMIT ?")) {
      ps.setString(1, buildingId);
      ps.setInt(2, Math.max(1, Math.min(limit, 500)));
      try (ResultSet rs = ps.executeQuery()) {
        while (rs.next()) {
          out.add(new aegis.networklab.AlertContent(
              rs.getString(1), rs.getInt(2), rs.getString(3), rs.getString(4),
              rs.getString(5), rs.getString(6)));
        }
      }
    }
    return out;
  }

  /**
   * Idempotently upgrades existing databases with realistic Vietnamese office room labels
   * (replacing placeholder "Zone Fxx-Y") and seeds the standard SOP alert templates.
   */
  public void ensureRealWorldMetadata(String buildingId) throws SQLException {
    if (!buildingExists(buildingId)) return;
    try (Connection c = db.open(); Statement s = c.createStatement()) {
      db.beginWrite(c);
      try {
        try (PreparedStatement ps = c.prepareStatement(
            "SELECT z.id, f.floor_number, z.zone_code, z.label FROM zones z "
                + "JOIN floors f ON f.id=z.floor_id WHERE f.building_id=?")) {
          ps.setString(1, buildingId);
          List<String[]> toUpdate = new ArrayList<>();
          try (ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
              String code = rs.getString(3);
              String current = rs.getString(4);
              if (current == null || current.isBlank() || current.equals("Zone " + code)) {
                String letter = code.substring(code.length() - 1);
                toUpdate.add(new String[]{officeZoneLabel(rs.getInt(2), letter), rs.getString(1)});
              }
            }
          }
          for (String[] pair : toUpdate) {
            try (PreparedStatement up = c.prepareStatement("UPDATE zones SET label=? WHERE id=?")) {
              up.setString(1, pair[0]);
              up.setString(2, pair[1]);
              up.executeUpdate();
            }
          }
        }
        seedTemplatesOn(c);
        s.execute("COMMIT");
      } catch (SQLException | RuntimeException e) {
        try { s.execute("ROLLBACK"); } catch (SQLException rollback) { e.addSuppressed(rollback); }
        throw e;
      }
    }
  }

  private static String officeZoneLabel(int floor, String letter) {
    return switch (floor) {
      case 1 -> switch (letter) {
        case "A" -> "Sảnh lễ tân & Cửa chính";
        case "B" -> "Phòng trực An ninh";
        case "C" -> "Phòng Kỹ thuật điện & UPS";
        default -> "Khu thang máy & Hầm xe";
      };
      case 2 -> switch (letter) {
        case "A" -> "Khu Dịch vụ khách hàng";
        case "B" -> "Phòng Hành chính & Pháp lý";
        case "C" -> "Phòng họp lớn 2C";
        default -> "Khu tiếp khách & Thang bộ B";
      };
      case 3 -> switch (letter) {
        case "A" -> "Phòng Kế toán & Tài chính";
        case "B" -> "Phòng Nhân sự (HR)";
        case "C" -> "Phòng lưu trữ hồ sơ";
        default -> "Khu Pantry tầng 3";
      };
      case 4 -> switch (letter) {
        case "A" -> "Phòng Marketing & Truyền thông";
        case "B" -> "Phòng Thiết kế sáng tạo";
        case "C" -> "Studio & Phòng họp 4C";
        default -> "Khu nghỉ giải lao tầng 4";
      };
      case 5 -> switch (letter) {
        case "A" -> "Phòng Kỹ thuật & Hành lang A";
        case "B" -> "Văn phòng Kinh doanh";
        case "C" -> "Phòng họp 5C";
        default -> "Khu Pantry & Thang bộ B";
      };
      case 6 -> switch (letter) {
        case "A" -> "Phòng Phát triển Phần mềm A";
        case "B" -> "Phòng Kiểm thử (QA/QC)";
        case "C" -> "Phòng Lab Thiết bị IoT";
        default -> "Khu sinh hoạt chung tầng 6";
      };
      case 7 -> switch (letter) {
        case "A" -> "Phòng Vận hành Hệ thống (IT Ops)";
        case "B" -> "Phòng An ninh mạng (SOC)";
        case "C" -> "Phòng họp kỹ thuật 7C";
        default -> "Khu hành lang & Thang bộ B";
      };
      case 8 -> switch (letter) {
        case "A" -> "Khối Nghiên cứu & Phát triển (R&D)";
        case "B" -> "Phòng Phân tích Dữ liệu";
        case "C" -> "Phòng Đào tạo nội bộ";
        default -> "Khu Pantry tầng 8";
      };
      case 9 -> switch (letter) {
        case "A" -> "Hội trường lớn tầng 9";
        case "B" -> "Phòng Hội thảo & Tiếp đón";
        case "C" -> "Phòng Điều khiển Âm thanh";
        default -> "Sảnh chờ & Lối thoát hiểm B";
      };
      default -> switch (letter) {
        case "A" -> "Văn phòng Ban Giám đốc";
        case "B" -> "Phòng họp Hội đồng";
        case "C" -> "Trung tâm Dữ liệu (Server Room)";
        default -> "Lối lên sân thượng & Kỹ thuật";
      };
    };
  }

  /** Short enough for the ESP32-S3 TFT title line without reflashing firmware. */
  static final String ALL_CLEAR_TITLE_VI = "ĐÃ AN TOÀN — Hủy cảnh báo";
  private static final String LEGACY_ALL_CLEAR_TITLE_VI = "ĐÃ AN TOÀN (ALL-CLEAR) — SỰ CỐ ĐÃ ĐƯỢC KHẮC PHỤC";

  private record SopSeed(String code, String category, String priority,
                         String titleVi, String bodyVi, String titleEn, String bodyEn) {}

  private static final List<SopSeed> SOP_SEEDS = List.of(
      new SopSeed("FIRE_EVAC", "FIRE", "CRITICAL",
          "CẢNH BÁO CHÁY — SƠ TÁN KHẨN CẤP",
          "Phát hiện khói/cháy tại khu vực cảnh báo. Lập tức di chuyển theo cầu thang bộ gần nhất, KHÔNG sử dụng thang máy và bấm XÁC NHẬN AN TOÀN khi rời khỏi phòng. (MÔ PHỎNG)",
          "FIRE EMERGENCY — EVACUATE IMMEDIATELY",
          "Smoke/fire detected. Evacuate via the nearest stairwell immediately. Do NOT use elevators and press Acknowledge when safe. (SIMULATION)"),
      new SopSeed("HAZMAT_LEAK", "GAS_LEAK", "EMERGENCY",
          "KHẨN CẤP — RÒ RỈ KHÍ / HÓA CHẤT",
          "Đóng kín cửa phòng, tắt nguồn lửa/điện không cần thiết, che mũi miệng và di chuyển theo hướng dẫn an ninh. (MÔ PHỎNG)",
          "EMERGENCY — GAS / CHEMICAL LEAK",
          "Close doors, avoid sparks, cover airways, and follow security evacuation instructions. (SIMULATION)"),
      new SopSeed("SECURITY_LOCKDOWN", "SECURITY", "EMERGENCY",
          "CẢNH BÁO AN NINH — HẠN CHẾ DI CHUYỂN",
          "Phát hiện sự cố an ninh trong tòa nhà. Ở yên tại phòng làm việc, khóa cửa trong và chờ hướng dẫn tiếp theo từ bộ phận An ninh. (MÔ PHỎNG)",
          "SECURITY ALERT — SHELTER IN PLACE",
          "Security incident reported. Stay inside locked rooms and wait for official clearance. (SIMULATION)"),
      new SopSeed("MEDICAL_HELP", "MEDICAL", "EMERGENCY",
          "HỖ TRỢ Y TẾ KHẨN CẤP",
          "Có sự cố y tế cần hỗ trợ ngay tại khu vực được thông báo. Vui lòng giữ thông thoáng hành lang và thang máy phục vụ đội sơ cứu. (MÔ PHỎNG)",
          "MEDICAL EMERGENCY RESPONSE",
          "Urgent medical assistance requested in the alerted zone. Keep corridors and elevators clear for responders. (SIMULATION)"),
      new SopSeed("POWER_OUTAGE", "POWER_OUTAGE", "WARNING",
          "CẢNH BÁO CÚP ĐIỆN ĐỘT XUẤT",
          "Khu vực xảy ra sự cố nguồn điện, hệ thống đang chuyển sang nguồn dự phòng UPS. Vui lòng lưu công việc đang làm, không sử dụng thang máy và bấm xác nhận đã nhận tin. (MÔ PHỎNG)",
          "WARNING — UNEXPECTED POWER OUTAGE",
          "Power outage detected; backup UPS active. Save your work immediately, avoid elevators, and acknowledge receipt. (SIMULATION)"),
      new SopSeed("NET_OUTAGE", "NETWORK_OUTAGE", "WARNING",
          "CẢNH BÁO GIÁN ĐOẠN MẠNG / INTERNET",
          "Đường truyền mạng/Internet khu vực đang gặp sự cố. Bộ phận IT đang xử lý; vui lòng lưu tài liệu cục bộ và xác nhận đã nắm thông tin. (MÔ PHỎNG)",
          "WARNING — NETWORK / INTERNET DISRUPTION",
          "Local network/Internet disruption in progress. IT Ops is investigating; save local work and acknowledge receipt. (SIMULATION)"),
      new SopSeed("WATER_LEAK", "WATER_LEAK", "WARNING",
          "CẢNH BÁO RÒ RỈ NƯỚC KHU KỸ THUẬT",
          "Phát hiện rò rỉ nước khu vực hành lang/vệ sinh. Tránh tiếp xúc ổ điện thấp, di chuyển thiết bị khỏi sàn và xác nhận đã nhận thông báo. (MÔ PHỎNG)",
          "WARNING — WATER LEAK DETECTED",
          "Water leak reported near service area. Keep away from floor power outlets, protect equipment, and acknowledge. (SIMULATION)"),
      new SopSeed("PLANNED_MAINT", "MAINTENANCE", "INFO",
          "THÔNG BÁO BẢO TRÌ ĐIỆN / MẠNG ĐỊNH KỲ",
          "Tòa nhà tiến hành bảo trì hạ tầng điện/mạng trong khung giờ thông báo. Vui lòng chủ động lưu dữ liệu và bấm Xác nhận đã đọc. (MÔ PHỎNG)",
          "INFO — SCHEDULED POWER / NETWORK MAINTENANCE",
          "Scheduled infrastructure maintenance window. Please save your work and acknowledge this notice. (SIMULATION)"),
      new SopSeed("ALL_CLEAR", "ALL_CLEAR", "INFO",
          ALL_CLEAR_TITLE_VI,
          "Tình huống khẩn cấp trước đó đã được xử lý an toàn. Nhân viên có thể quay trở lại vị trí làm việc bình thường. (MÔ PHỎNG)",
          "ALL CLEAR — INCIDENT RESOLVED",
          "The previous emergency has been cleared. Personnel may safely resume normal operations. (SIMULATION)")
  );

  private static void seedTemplatesOn(Connection c) throws SQLException {
    for (SopSeed seed : SOP_SEEDS) {
      String id = UUID.nameUUIDFromBytes(("aegis-tpl:" + seed.code()).getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
      try (PreparedStatement ps = c.prepareStatement(
          "INSERT INTO alert_templates(id,code,category,priority,enabled) VALUES(?,?,?,?,1) ON CONFLICT DO NOTHING")) {
        ps.setString(1, id);
        ps.setString(2, seed.code());
        ps.setString(3, seed.category());
        ps.setString(4, seed.priority());
        ps.executeUpdate();
      }
      String actualId = id;
      try (PreparedStatement ps = c.prepareStatement("SELECT id FROM alert_templates WHERE code=?")) {
        ps.setString(1, seed.code());
        try (ResultSet rs = ps.executeQuery()) {
          if (rs.next()) actualId = rs.getString(1);
        }
      }
      insertLocale(c, actualId, "vi", seed.titleVi(), seed.bodyVi());
      insertLocale(c, actualId, "en", seed.titleEn(), seed.bodyEn());
      if ("ALL_CLEAR".equals(seed.code())) {
        // Upgrade only the untouched legacy long title on existing databases.
        try (PreparedStatement ps = c.prepareStatement(
            "UPDATE alert_template_locales SET title=? WHERE template_id=? AND locale='vi' AND title=?")) {
          ps.setString(1, ALL_CLEAR_TITLE_VI);
          ps.setString(2, actualId);
          ps.setString(3, LEGACY_ALL_CLEAR_TITLE_VI);
          ps.executeUpdate();
        }
      }
    }
  }

  private static void insertLocale(Connection c, String templateId, String locale, String title, String body)
      throws SQLException {
    try (PreparedStatement ps = c.prepareStatement(
        "INSERT INTO alert_template_locales(template_id,locale,title,body) VALUES(?,?,?,?) ON CONFLICT DO NOTHING")) {
      ps.setString(1, templateId);
      ps.setString(2, locale);
      ps.setString(3, title);
      ps.setString(4, body);
      ps.executeUpdate();
    }
  }

  // ---- TLS read queries (TEMPLATE_LIST + ADMIN_QUERY) -----------------------

  public com.fasterxml.jackson.databind.node.ArrayNode listTemplates() throws SQLException {
    com.fasterxml.jackson.databind.node.ArrayNode arr = Json.MAPPER.createArrayNode();
    try (Connection c = db.open();
         PreparedStatement ps = c.prepareStatement(
             "SELECT t.code, t.category, t.priority, "
                 + "MAX(CASE WHEN l.locale='vi' THEN l.title END), "
                 + "MAX(CASE WHEN l.locale='vi' THEN l.body END), "
                 + "MAX(CASE WHEN l.locale='en' THEN l.title END), "
                 + "MAX(CASE WHEN l.locale='en' THEN l.body END) "
                 + "FROM alert_templates t LEFT JOIN alert_template_locales l ON l.template_id=t.id "
                 + "WHERE t.enabled=1 GROUP BY t.id, t.code, t.category, t.priority ORDER BY "
                 + "CASE t.priority WHEN 'CRITICAL' THEN 1 WHEN 'EMERGENCY' THEN 2 WHEN 'WARNING' THEN 3 ELSE 4 END, t.code");
         ResultSet rs = ps.executeQuery()) {
      while (rs.next()) {
        com.fasterxml.jackson.databind.node.ObjectNode o = arr.addObject();
        o.put("code", rs.getString(1));
        o.put("category", rs.getString(2));
        o.put("priority", rs.getString(3));
        o.put("titleVi", rs.getString(4) == null ? "" : rs.getString(4));
        o.put("bodyVi", rs.getString(5) == null ? "" : rs.getString(5));
        o.put("titleEn", rs.getString(6) == null ? "" : rs.getString(6));
        o.put("bodyEn", rs.getString(7) == null ? "" : rs.getString(7));
      }
    }
    return arr;
  }

  public com.fasterxml.jackson.databind.node.ArrayNode listFloors(String buildingId) throws SQLException {
    com.fasterxml.jackson.databind.node.ArrayNode arr = Json.MAPPER.createArrayNode();
    try (Connection c = db.open();
         PreparedStatement ps = c.prepareStatement(
             "SELECT id, floor_number, label FROM floors WHERE building_id=? ORDER BY floor_number")) {
      ps.setString(1, buildingId);
      try (ResultSet rs = ps.executeQuery()) {
        while (rs.next()) {
          arr.addObject()
              .put("floorId", rs.getString(1))
              .put("floorNumber", rs.getInt(2))
              .put("label", rs.getString(3) == null ? ("Floor " + rs.getInt(2)) : rs.getString(3));
        }
      }
    }
    return arr;
  }

  public com.fasterxml.jackson.databind.node.ArrayNode listZones(String buildingId) throws SQLException {
    com.fasterxml.jackson.databind.node.ArrayNode arr = Json.MAPPER.createArrayNode();
    try (Connection c = db.open();
         PreparedStatement ps = c.prepareStatement(
             "SELECT f.floor_number, f.id, z.zone_code, z.label FROM zones z "
                 + "JOIN floors f ON f.id=z.floor_id WHERE f.building_id=? "
                 + "ORDER BY f.floor_number, z.zone_code")) {
      ps.setString(1, buildingId);
      try (ResultSet rs = ps.executeQuery()) {
        while (rs.next()) {
          arr.addObject()
              .put("floorNumber", rs.getInt(1))
              .put("floorId", rs.getString(2))
              .put("zoneCode", rs.getString(3))
              .put("label", rs.getString(4));
        }
      }
    }
    return arr;
  }

  public com.fasterxml.jackson.databind.node.ObjectNode overviewCounts(String buildingId, int onlineDevices)
      throws SQLException {
    com.fasterxml.jackson.databind.node.ObjectNode o = Json.obj();
    try (Connection c = db.open()) {
      o.put("buildingId", buildingId);
      o.put("users", count(c, "SELECT COUNT(*) FROM users"));
      o.put("grants", count(c, "SELECT COUNT(*) FROM role_grants"));
      o.put("audit", count(c, "SELECT COUNT(*) FROM audit_events"));
      o.put("alerts", count(c, "SELECT COUNT(*) FROM alerts"));
      o.put("activeAlerts", count(c, "SELECT COUNT(*) FROM alerts WHERE state='ACTIVE'"));
      o.put("devicesTotal", count(c, "SELECT COUNT(*) FROM devices"));
      o.put("devicesEnabled", count(c, "SELECT COUNT(*) FROM devices WHERE enabled=1"));
      o.put("devicesOnline", onlineDevices);
    }
    return o;
  }

  private static int count(Connection c, String sql) throws SQLException {
    try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
      return rs.next() ? rs.getInt(1) : 0;
    }
  }

  /** Safe user list (never includes password_hash). */
  public com.fasterxml.jackson.databind.node.ArrayNode listUsers() throws SQLException {
    com.fasterxml.jackson.databind.node.ArrayNode arr = Json.MAPPER.createArrayNode();
    try (Connection c = db.open();
         PreparedStatement ps = c.prepareStatement(
             "SELECT id, username, role, enabled, created_at FROM users ORDER BY username");
         ResultSet rs = ps.executeQuery()) {
      while (rs.next()) {
        arr.addObject()
            .put("userId", rs.getString(1))
            .put("username", rs.getString(2))
            .put("role", rs.getString(3))
            .put("enabled", rs.getInt(4) == 1)
            .put("createdAt", rs.getString(5));
      }
    }
    return arr;
  }

  public com.fasterxml.jackson.databind.node.ArrayNode listGrants() throws SQLException {
    com.fasterxml.jackson.databind.node.ArrayNode arr = Json.MAPPER.createArrayNode();
    try (Connection c = db.open();
         PreparedStatement ps = c.prepareStatement(
             "SELECT rg.id, rg.user_id, u.username, u.role, rg.building_id, rg.floor_id, "
                 + "f.floor_number, rg.scope, rg.granted_at "
                 + "FROM role_grants rg JOIN users u ON u.id=rg.user_id "
                 + "LEFT JOIN floors f ON f.id=rg.floor_id "
                 + "ORDER BY rg.granted_at DESC, u.username");
         ResultSet rs = ps.executeQuery()) {
      while (rs.next()) {
        com.fasterxml.jackson.databind.node.ObjectNode g = arr.addObject();
        g.put("grantId", rs.getString(1));
        g.put("userId", rs.getString(2));
        g.put("username", rs.getString(3));
        g.put("role", rs.getString(4));
        g.put("buildingId", rs.getString(5));
        if (rs.getString(6) == null) g.putNull("floorId"); else g.put("floorId", rs.getString(6));
        if (rs.getObject(7) == null) g.putNull("floorNumber"); else g.put("floorNumber", rs.getInt(7));
        g.put("scope", rs.getString(8));
        g.put("grantedAt", rs.getString(9));
      }
    }
    return arr;
  }

  /**
   * Safe device list (never includes credential_hash). Prioritizes currently online devices first,
   * then disabled devices (when {@code onlyEnabled == false}) so they can be re-enabled in 1 click,
   * then floor/zone/device_code order.
   */
  public com.fasterxml.jackson.databind.node.ArrayNode listDevices(String buildingId, Set<String> onlineIds,
                                                                   boolean onlyEnabled, int limit)
      throws SQLException {
    return listDevices(buildingId, onlineIds, onlyEnabled, limit, null, null);
  }

  /**
   * Safe device list with optional case-insensitive substring {@code query} (against
   * {@code device_code}, {@code zone_code}, {@code zone_label}) and optional {@code floorNumber}
   * filter. Prioritizes online devices first, then disabled devices when {@code onlyEnabled == false},
   * then {@code floor_number, zone_code, device_code}.
   */
  public com.fasterxml.jackson.databind.node.ArrayNode listDevices(String buildingId, Set<String> onlineIds,
                                                                   boolean onlyEnabled, int limit,
                                                                   String query, Integer floorNumber)
      throws SQLException {
    int capped = Math.max(1, Math.min(limit, 500));
    boolean hasOnline = onlineIds != null && !onlineIds.isEmpty();
    String norm = normalizeQuery(query);
    boolean javaQueryFilter = norm != null && !isAscii(norm);
    String qLower = javaQueryFilter ? norm.toLowerCase(java.util.Locale.ROOT) : null;
    StringBuilder sql = new StringBuilder(
        "SELECT d.id, d.device_code, f.floor_number, COALESCE(z.zone_code, ''), "
            + "COALESCE(z.label, z.zone_code, ''), d.enabled, d.enrolled_at "
            + "FROM devices d JOIN floors f ON f.id=d.floor_id "
            + "LEFT JOIN zone_devices zd ON zd.device_id=d.id LEFT JOIN zones z ON z.id=zd.zone_id "
            + "WHERE f.building_id=?");
    List<Object> params = new ArrayList<>();
    params.add(buildingId);
    appendDeviceWhere(sql, params, onlyEnabled, norm, !javaQueryFilter, floorNumber);
    sql.append(" ORDER BY d.enabled ASC, f.floor_number, COALESCE(z.zone_code, ''), d.device_code");
    boolean sqlLimit = !hasOnline && !javaQueryFilter;
    if (sqlLimit) {
      sql.append(" LIMIT ?");
      params.add(capped);
    }
    List<com.fasterxml.jackson.databind.node.ObjectNode> onlineRows = hasOnline ? new ArrayList<>() : List.of();
    List<com.fasterxml.jackson.databind.node.ObjectNode> offlineRows = new ArrayList<>();
    try (Connection c = db.open(); PreparedStatement ps = c.prepareStatement(sql.toString())) {
      for (int i = 0; i < params.size(); i++) ps.setObject(i + 1, params.get(i));
      try (ResultSet rs = ps.executeQuery()) {
        while (rs.next()) {
          if (javaQueryFilter
              && !matchesDeviceQuery(rs.getString(2), rs.getString(4), rs.getString(5), qLower)) {
            continue;
          }
          String id = rs.getString(1);
          boolean isOnline = hasOnline && onlineIds.contains(id);
          if (isOnline) {
            onlineRows.add(deviceRowNode(rs, id, true));
            if (onlineRows.size() >= capped) break;
          } else if (offlineRows.size() < capped) {
            offlineRows.add(deviceRowNode(rs, id, false));
          }
        }
      }
    }
    com.fasterxml.jackson.databind.node.ArrayNode arr = Json.MAPPER.createArrayNode();
    for (com.fasterxml.jackson.databind.node.ObjectNode n : onlineRows) {
      if (arr.size() >= capped) break;
      arr.add(n);
    }
    for (com.fasterxml.jackson.databind.node.ObjectNode n : offlineRows) {
      if (arr.size() >= capped) break;
      arr.add(n);
    }
    return arr;
  }

  /** Returns the TRUE matching DB device count BEFORE {@code LIMIT} for the given filter criteria. */
  public int countDevices(String buildingId, boolean onlyEnabled, String query, Integer floorNumber)
      throws SQLException {
    String norm = normalizeQuery(query);
    boolean javaQueryFilter = norm != null && !isAscii(norm);
    StringBuilder sql = new StringBuilder(javaQueryFilter
        ? "SELECT d.device_code, COALESCE(z.zone_code, ''), COALESCE(z.label, z.zone_code, '') "
        : "SELECT COUNT(*) ");
    sql.append("FROM devices d JOIN floors f ON f.id=d.floor_id "
        + "LEFT JOIN zone_devices zd ON zd.device_id=d.id LEFT JOIN zones z ON z.id=zd.zone_id "
        + "WHERE f.building_id=?");
    List<Object> params = new ArrayList<>();
    params.add(buildingId);
    appendDeviceWhere(sql, params, onlyEnabled, norm, !javaQueryFilter, floorNumber);
    try (Connection c = db.open(); PreparedStatement ps = c.prepareStatement(sql.toString())) {
      for (int i = 0; i < params.size(); i++) ps.setObject(i + 1, params.get(i));
      try (ResultSet rs = ps.executeQuery()) {
        if (!javaQueryFilter) {
          return rs.next() ? rs.getInt(1) : 0;
        }
        String qLower = norm.toLowerCase(java.util.Locale.ROOT);
        int total = 0;
        while (rs.next()) {
          if (matchesDeviceQuery(rs.getString(1), rs.getString(2), rs.getString(3), qLower)) {
            total++;
          }
        }
        return total;
      }
    }
  }

  private static String normalizeQuery(String query) {
    if (query == null) return null;
    String trimmed = query.trim();
    return trimmed.isEmpty() ? null : trimmed;
  }

  private static boolean isAscii(String s) {
    for (int i = 0; i < s.length(); i++) {
      if (s.charAt(i) > 0x7F) return false;
    }
    return true;
  }

  private static String likePattern(String lowerQuery) {
    StringBuilder sb = new StringBuilder(lowerQuery.length() + 4);
    sb.append('%');
    for (int i = 0; i < lowerQuery.length(); i++) {
      char ch = lowerQuery.charAt(i);
      if (ch == '!' || ch == '%' || ch == '_') sb.append('!');
      sb.append(ch);
    }
    sb.append('%');
    return sb.toString();
  }

  private static boolean matchesDeviceQuery(String deviceCode, String zoneCode, String zoneLabel,
                                            String queryLower) {
    return (deviceCode != null && deviceCode.toLowerCase(java.util.Locale.ROOT).contains(queryLower))
        || (zoneCode != null && zoneCode.toLowerCase(java.util.Locale.ROOT).contains(queryLower))
        || (zoneLabel != null && zoneLabel.toLowerCase(java.util.Locale.ROOT).contains(queryLower));
  }

  private static void appendDeviceWhere(StringBuilder sql, List<Object> params,
                                        boolean onlyEnabled, String normalizedQuery,
                                        boolean sqlLikeFilter, Integer floorNumber) {
    if (onlyEnabled) {
      sql.append(" AND d.enabled=1");
    }
    if (floorNumber != null && floorNumber > 0) {
      sql.append(" AND f.floor_number=?");
      params.add(floorNumber);
    }
    if (normalizedQuery != null && sqlLikeFilter) {
      String pattern = likePattern(normalizedQuery.toLowerCase(java.util.Locale.ROOT));
      sql.append(" AND (LOWER(d.device_code) LIKE ? ESCAPE '!' "
          + "OR LOWER(COALESCE(z.zone_code, '')) LIKE ? ESCAPE '!' "
          + "OR LOWER(COALESCE(z.label, '')) LIKE ? ESCAPE '!')");
      params.add(pattern);
      params.add(pattern);
      params.add(pattern);
    }
  }

  private static com.fasterxml.jackson.databind.node.ObjectNode deviceRowNode(
      ResultSet rs, String id, boolean online) throws SQLException {
    String code = rs.getString(2);
    return Json.obj()
        .put("deviceId", id)
        .put("deviceCode", code)
        .put("deviceKind", isHardwareBeaconCode(code) ? "SENSOR_BEACON" : "WORKSTATION")
        .put("floorNumber", rs.getInt(3))
        .put("zoneCode", rs.getString(4))
        .put("zoneLabel", rs.getString(5))
        .put("enabled", rs.getInt(6) == 1)
        .put("online", online)
        .put("enrolledAt", rs.getString(7));
  }

  /** Safe audit list (human actor names resolved, never leaks secrets). */
  public com.fasterxml.jackson.databind.node.ArrayNode listAudit(int limit, String action, String outcome)
      throws SQLException {
    return listAudit(limit, 0, new AuditFilter(action, outcome, null, false, null, null, null, null, null));
  }

  /** Backward-compatible 4-arg count overload. */
  public int countAudit(String action, String outcome, String query, boolean excludeDuplicates)
      throws SQLException {
    return countAudit(new AuditFilter(action, outcome, query, excludeDuplicates, null, null, null, null, null));
  }

  /** Counts matching audit events for paginated audit log views (SQLite & PostgreSQL portable). */
  public int countAudit(AuditFilter filter) throws SQLException {
    AuditFilter f = filter == null ? AuditFilter.EMPTY : filter;
    StringBuilder sql = new StringBuilder("SELECT COUNT(*) ").append(AUDIT_FROM_JOIN).append(" WHERE 1=1");
    List<Object> params = new ArrayList<>();
    appendAuditWhere(sql, params, f);
    try (Connection c = db.open(); PreparedStatement ps = c.prepareStatement(sql.toString())) {
      for (int i = 0; i < params.size(); i++) ps.setObject(i + 1, params.get(i));
      try (ResultSet rs = ps.executeQuery()) {
        return rs.next() ? rs.getInt(1) : 0;
      }
    }
  }

  /** Returns normalized severity counts ({@code CRITICAL, EMERGENCY, WARNING, INFO}) over the full DB filtered set. */
  public Map<String, Integer> auditSeverityStats(AuditFilter filter) throws SQLException {
    AuditFilter f = filter == null ? AuditFilter.EMPTY : filter;
    Map<String, Integer> counts = new LinkedHashMap<>();
    counts.put("CRITICAL", 0);
    counts.put("EMERGENCY", 0);
    counts.put("WARNING", 0);
    counts.put("INFO", 0);
    String sevExpr = auditSeveritySqlExpr();
    StringBuilder sql = new StringBuilder("SELECT ")
        .append(sevExpr).append(" AS sev, COUNT(*) ")
        .append(AUDIT_FROM_JOIN)
        .append(" WHERE 1=1");
    List<Object> params = new ArrayList<>();
    appendAuditWhere(sql, params, f);
    sql.append(" GROUP BY ").append(sevExpr);
    try (Connection c = db.open(); PreparedStatement ps = c.prepareStatement(sql.toString())) {
      for (int i = 0; i < params.size(); i++) ps.setObject(i + 1, params.get(i));
      try (ResultSet rs = ps.executeQuery()) {
        while (rs.next()) {
          String sev = rs.getString(1);
          if (sev != null && counts.containsKey(sev)) {
            counts.put(sev, rs.getInt(2));
          }
        }
      }
    }
    return counts;
  }

  /** Backward-compatible 6-arg listAudit overload. */
  public com.fasterxml.jackson.databind.node.ArrayNode listAudit(
      int limit, int offset, String action, String outcome, String query, boolean excludeDuplicates)
      throws SQLException {
    return listAudit(limit, offset,
        new AuditFilter(action, outcome, query, excludeDuplicates, null, null, null, null, null));
  }

  /**
   * Paginated, frame-safe audit list with SHA-256 chain sequence/hash prefixes, normalized
   * {@code severity} &amp; {@code incidentType}, and safe compact detail summaries (never leaks secrets).
   */
  public com.fasterxml.jackson.databind.node.ArrayNode listAudit(
      int limit, int offset, AuditFilter filter) throws SQLException {
    AuditFilter f = filter == null ? AuditFilter.EMPTY : filter;
    com.fasterxml.jackson.databind.node.ArrayNode arr = Json.MAPPER.createArrayNode();
    StringBuilder sql = new StringBuilder(
        "SELECT a.id, a.occurred_at, COALESCE(u.username, d.device_code, a.actor_id, '-'), "
            + "a.action, COALESCE(a.scope, '-'), a.outcome, "
            + "a.seq_no, a.entry_hash, a.prev_hash, a.payload_json, "
            + auditSeveritySqlExpr() + " AS severity, "
            + auditIncidentTypeSqlExpr() + " AS incident_type "
            + AUDIT_FROM_JOIN + " WHERE 1=1");
    List<Object> params = new ArrayList<>();
    appendAuditWhere(sql, params, f);
    sql.append(" ORDER BY COALESCE(a.seq_no, 0) DESC, a.occurred_at DESC, a.id DESC LIMIT ? OFFSET ?");
    params.add(Math.max(1, Math.min(limit, 300)));
    params.add(Math.max(0, offset));
    try (Connection c = db.open(); PreparedStatement ps = c.prepareStatement(sql.toString())) {
      for (int i = 0; i < params.size(); i++) ps.setObject(i + 1, params.get(i));
      try (ResultSet rs = ps.executeQuery()) {
        while (rs.next()) {
          com.fasterxml.jackson.databind.node.ObjectNode row = arr.addObject()
              .put("id", rs.getString(1))
              .put("occurredAt", rs.getString(2))
              .put("actor", rs.getString(3))
              .put("action", rs.getString(4))
              .put("scope", rs.getString(5))
              .put("outcome", rs.getString(6))
              .put("severity", rs.getString(11))
              .put("incidentType", rs.getString(12));
          Object seqObj = rs.getObject(7);
          if (seqObj instanceof Number n) {
            row.put("seqNo", n.longValue());
          }
          String entryHash = rs.getString(8);
          if (entryHash != null && !entryHash.isEmpty()) {
            row.put("hash", entryHash.length() > 16 ? entryHash.substring(0, 16) : entryHash);
          }
          String prevHash = rs.getString(9);
          if (prevHash != null && !prevHash.isEmpty()) {
            row.put("prevHash", prevHash.length() > 12 ? prevHash.substring(0, 12) : prevHash);
          }
          String detail = summarizeAuditPayload(rs.getString(10));
          if (!detail.isEmpty()) {
            row.put("detail", detail);
          }
        }
      }
    }
    return arr;
  }

  /** Streams up to {@code maxRows} filtered audit rows with full SHA-256 hashes for CSV export. */
  public List<AuditExportRow> exportAuditRows(AuditFilter filter, int maxRows) throws SQLException {
    AuditFilter f = filter == null ? AuditFilter.EMPTY : filter;
    int capped = Math.max(1, Math.min(maxRows, 5000));
    List<AuditExportRow> out = new ArrayList<>();
    StringBuilder sql = new StringBuilder(
        "SELECT a.seq_no, a.occurred_at, "
            + auditSeveritySqlExpr() + " AS severity, "
            + auditIncidentTypeSqlExpr() + " AS incident_type, "
            + "a.outcome, a.action, COALESCE(u.username, d.device_code, a.actor_id, '-'), "
            + "COALESCE(a.scope, '-'), a.payload_json, COALESCE(a.entry_hash, ''), COALESCE(a.prev_hash, '') "
            + AUDIT_FROM_JOIN + " WHERE 1=1");
    List<Object> params = new ArrayList<>();
    appendAuditWhere(sql, params, f);
    sql.append(" ORDER BY COALESCE(a.seq_no, 0) DESC, a.occurred_at DESC, a.id DESC LIMIT ?");
    params.add(capped);
    try (Connection c = db.open(); PreparedStatement ps = c.prepareStatement(sql.toString())) {
      for (int i = 0; i < params.size(); i++) ps.setObject(i + 1, params.get(i));
      try (ResultSet rs = ps.executeQuery()) {
        while (rs.next()) {
          Object seqObj = rs.getObject(1);
          Long seqNo = seqObj instanceof Number n ? n.longValue() : null;
          out.add(new AuditExportRow(
              seqNo,
              rs.getString(2),
              rs.getString(3),
              rs.getString(4),
              rs.getString(5),
              rs.getString(6),
              rs.getString(7),
              rs.getString(8),
              summarizeAuditPayload(rs.getString(9)),
              rs.getString(10),
              rs.getString(11)));
        }
      }
    }
    return out;
  }

  private static final String AUDIT_FROM_JOIN =
      "FROM audit_events a "
          + "LEFT JOIN users u ON u.id=a.actor_id "
          + "LEFT JOIN devices d ON d.id=a.actor_id "
          + "LEFT JOIN floors df ON df.id=d.floor_id "
          + "LEFT JOIN alerts al_s ON al_s.id=a.scope "
          + "LEFT JOIN alerts al_c ON al_c.id=a.correlation_id";

  /** Portable ANSI SQL expression normalizing every audit row into CRITICAL | EMERGENCY | WARNING | INFO. */
  static String auditSeveritySqlExpr() {
    return "CASE "
        + "WHEN UPPER(COALESCE(a.outcome, '')) IN ('FORBIDDEN', 'DENIED') THEN 'CRITICAL' "
        + "WHEN UPPER(COALESCE(a.action, '')) IN ('ACK_RECEIVED', 'ACK_USER', 'ACK_CANCEL', 'ALERT_FULLY_ACKED', 'SYNC', 'LOGOUT') THEN 'INFO' "
        + "WHEN UPPER(COALESCE(a.action, '')) = 'RETRY' THEN 'WARNING' "
        + "WHEN UPPER(COALESCE(a.action, '')) IN ('CANCEL', 'ALERT_EXPIRED', 'SUPERSEDED', 'DEDUP_SUPPRESS') "
        + "     OR (UPPER(COALESCE(a.action, '')) <> 'OFFSITE_DISPATCH' "
        + "         AND (UPPER(COALESCE(al_s.category, al_c.category, '')) = 'ALL_CLEAR' "
        + "              OR LOWER(COALESCE(a.payload_json, '')) LIKE '%\"category\":\"all_clear\"%')) THEN 'INFO' "
        + "WHEN UPPER(COALESCE(a.action, '')) IN ('MANUAL_EVAC_BROADCAST', 'DELIVERY_FAILED', 'DB_RESET') "
        + "     OR UPPER(COALESCE(al_s.priority, al_c.priority, '')) = 'CRITICAL' "
        + "     OR LOWER(COALESCE(a.payload_json, '')) LIKE '%\"priority\":\"critical\"%' "
        + "     OR LOWER(COALESCE(a.payload_json, '')) LIKE '%\"targetpriority\":\"critical\"%' "
        + "     OR LOWER(COALESCE(a.payload_json, '')) LIKE '%\"sensor_fire\"%' THEN 'CRITICAL' "
        + "WHEN UPPER(COALESCE(al_s.priority, al_c.priority, '')) = 'EMERGENCY' "
        + "     OR LOWER(COALESCE(a.payload_json, '')) LIKE '%\"priority\":\"emergency\"%' "
        + "     OR LOWER(COALESCE(a.payload_json, '')) LIKE '%\"targetpriority\":\"emergency\"%' "
        + "     OR LOWER(COALESCE(a.payload_json, '')) LIKE '%\"sensor_gas\"%' "
        + "     OR (UPPER(COALESCE(a.action, '')) = 'DEVICE_SOS' "
        + "         AND LOWER(COALESCE(a.payload_json, '')) NOT LIKE '%\"reporttype\":\"facility\"%') THEN 'EMERGENCY' "
        + "WHEN UPPER(COALESCE(al_s.priority, al_c.priority, '')) = 'WARNING' "
        + "     OR LOWER(COALESCE(a.payload_json, '')) LIKE '%\"priority\":\"warning\"%' "
        + "     OR LOWER(COALESCE(a.payload_json, '')) LIKE '%\"reporttype\":\"facility\"%' "
        + "     OR UPPER(COALESCE(a.outcome, '')) IN ('TIMEOUT', 'FAILED', 'PARTIAL', 'CONFLICT', 'ARMED', 'SUSPECT', 'BLOCKED', 'FAIL') "
        + "     OR UPPER(COALESCE(a.action, '')) IN ('SENSOR_AUTO_ARMED', 'HEARTBEAT_SUSPECT', 'SLOW_CLIENT_DISCONNECT', 'SESSION_TTL_EXPIRED', 'PRE_AUTH_EXPIRED') THEN 'WARNING' "
        + "ELSE 'INFO' END";
  }

  /** Portable ANSI SQL expression normalizing every audit row into one of the 8 canonical incidentType buckets. */
  static String auditIncidentTypeSqlExpr() {
    return "CASE "
        + "WHEN UPPER(COALESCE(a.action, '')) IN ('OFFSITE_DISPATCH', 'OFFSITE_CONFIG_UPDATED') THEN 'OFFSITE' "
        + "WHEN UPPER(COALESCE(a.action, '')) IN ('CANCEL', 'ACK_CANCEL') "
        + "     OR UPPER(COALESCE(al_s.category, al_c.category, '')) = 'ALL_CLEAR' "
        + "     OR LOWER(COALESCE(a.payload_json, '')) LIKE '%\"category\":\"all_clear\"%' THEN 'ALL_CLEAR' "
        + "WHEN UPPER(COALESCE(al_s.category, al_c.category, '')) IN ('FIRE', 'FIRE_DRILL', 'SENSOR_FIRE') "
        + "     OR LOWER(COALESCE(a.payload_json, '')) LIKE '%\"category\":\"fire\"%' "
        + "     OR LOWER(COALESCE(a.payload_json, '')) LIKE '%\"category\":\"fire_drill\"%' "
        + "     OR LOWER(COALESCE(a.payload_json, '')) LIKE '%\"sensor_fire\"%' THEN 'FIRE' "
        + "WHEN UPPER(COALESCE(al_s.category, al_c.category, '')) IN ('GAS_LEAK', 'HAZMAT', 'SENSOR_GAS') "
        + "     OR LOWER(COALESCE(a.payload_json, '')) LIKE '%\"category\":\"gas_leak\"%' "
        + "     OR LOWER(COALESCE(a.payload_json, '')) LIKE '%\"category\":\"hazmat\"%' "
        + "     OR LOWER(COALESCE(a.payload_json, '')) LIKE '%\"sensor_gas\"%' THEN 'GAS_LEAK' "
        + "WHEN UPPER(COALESCE(a.action, '')) IN ('MANUAL_EVAC_BROADCAST', 'MANUAL_EVAC_DENIED', 'MANUAL_EVAC_COOLDOWN') "
        + "     OR UPPER(COALESCE(al_s.category, al_c.category, '')) IN ('EMERGENCY_EVAC', 'EVACUATION', 'MEDICAL', 'SOS') "
        + "     OR LOWER(COALESCE(a.payload_json, '')) LIKE '%\"category\":\"emergency_evac\"%' "
        + "     OR LOWER(COALESCE(a.payload_json, '')) LIKE '%\"category\":\"medical\"%' "
        + "     OR LOWER(COALESCE(a.payload_json, '')) LIKE '%\"manual_evac\"%' "
        + "     OR (UPPER(COALESCE(a.action, '')) IN ('DEVICE_SOS', 'DEVICE_SOS_THROTTLED') "
        + "         AND LOWER(COALESCE(a.payload_json, '')) NOT LIKE '%\"reporttype\":\"facility\"%') THEN 'EVAC_SOS' "
        + "WHEN UPPER(COALESCE(al_s.category, al_c.category, '')) = 'SECURITY' "
        + "     OR LOWER(COALESCE(a.payload_json, '')) LIKE '%\"category\":\"security\"%' THEN 'SECURITY' "
        + "WHEN UPPER(COALESCE(a.action, '')) = 'REPORT_STATUS_UPDATE' "
        + "     OR LOWER(COALESCE(a.payload_json, '')) LIKE '%\"reporttype\":\"facility\"%' "
        + "     OR UPPER(COALESCE(al_s.category, al_c.category, '')) IN "
        + "        ('POWER_OUTAGE', 'WATER_LEAK', 'NET_OUTAGE', 'NETWORK_OUTAGE', 'HARDWARE', 'HVAC', 'MAINTENANCE', 'FACILITY', 'OTHER') "
        + "     OR LOWER(COALESCE(a.payload_json, '')) LIKE '%\"category\":\"power_outage\"%' "
        + "     OR LOWER(COALESCE(a.payload_json, '')) LIKE '%\"category\":\"water_leak\"%' "
        + "     OR LOWER(COALESCE(a.payload_json, '')) LIKE '%\"category\":\"net_outage\"%' "
        + "     OR LOWER(COALESCE(a.payload_json, '')) LIKE '%\"category\":\"network_outage\"%' "
        + "     OR LOWER(COALESCE(a.payload_json, '')) LIKE '%\"category\":\"hardware\"%' "
        + "     OR LOWER(COALESCE(a.payload_json, '')) LIKE '%\"category\":\"hvac\"%' "
        + "     OR LOWER(COALESCE(a.payload_json, '')) LIKE '%\"category\":\"maintenance\"%' "
        + "     OR LOWER(COALESCE(a.payload_json, '')) LIKE '%\"category\":\"facility\"%' THEN 'INFRASTRUCTURE' "
        + "ELSE 'ADMIN_SECURITY' END";
  }

  private static void appendAuditWhere(StringBuilder sql, List<Object> params, AuditFilter f) {
    if (f.from() != null) {
      sql.append(" AND a.occurred_at >= ?");
      params.add(Json.ts(f.from()));
    }
    if (f.to() != null) {
      sql.append(" AND a.occurred_at <= ?");
      params.add(Json.ts(f.to()));
    }
    if (f.action() != null && !f.action().isBlank() && !"ALL".equalsIgnoreCase(f.action())) {
      sql.append(" AND a.action=?");
      params.add(f.action().trim());
    }
    if (f.outcome() != null && !f.outcome().isBlank() && !"ALL".equalsIgnoreCase(f.outcome())) {
      sql.append(" AND a.outcome=?");
      params.add(f.outcome().trim());
    }
    if (f.excludeDuplicates()) {
      sql.append(" AND UPPER(COALESCE(a.outcome, '')) <> 'DUPLICATE'");
    }
    if (f.incidentType() != null && !f.incidentType().isBlank() && !"ALL".equalsIgnoreCase(f.incidentType())) {
      sql.append(" AND (").append(auditIncidentTypeSqlExpr()).append(") = ?");
      params.add(f.incidentType().trim().toUpperCase(java.util.Locale.ROOT));
    }
    if (f.severity() != null && !f.severity().isBlank() && !"ALL".equalsIgnoreCase(f.severity())) {
      sql.append(" AND (").append(auditSeveritySqlExpr()).append(") = ?");
      params.add(f.severity().trim().toUpperCase(java.util.Locale.ROOT));
    }
    if (f.floorNumber() != null && f.floorNumber() > 0) {
      int fl = f.floorNumber();
      String padZone = String.format("f%02d-", fl);
      String exactF = "f" + fl;
      String padF = String.format("f%02d", fl);
      String noSpacePayload = "REPLACE(LOWER(COALESCE(a.payload_json, '')), ' ', '')";
      sql.append(" AND (LOWER(COALESCE(a.scope, '')) LIKE ? ESCAPE '!'"
          + " OR LOWER(COALESCE(a.scope, '')) IN (?, ?)"
          + " OR ").append(noSpacePayload).append(" LIKE ? ESCAPE '!'"
          + " OR ").append(noSpacePayload).append(" LIKE ? ESCAPE '!'"
          + " OR ").append(noSpacePayload).append(" LIKE ? ESCAPE '!'"
          + " OR ").append(noSpacePayload).append(" LIKE ? ESCAPE '!'"
          + " OR LOWER(COALESCE(a.payload_json, '')) LIKE ? ESCAPE '!'"
          + " OR df.floor_number = ?)");
      params.add(padZone + "%");
      params.add(exactF);
      params.add(padF);
      params.add("%\"floornumber\":" + fl + ",%");
      params.add("%\"floornumber\":" + fl + "}%");
      params.add("%\"affectedfloor\":" + fl + ",%");
      params.add("%\"affectedfloor\":" + fl + "}%");
      params.add("%" + padZone + "%");
      params.add(fl);
    }
    String norm = normalizeQuery(f.query());
    if (norm != null) {
      String pat = likePattern(norm.toLowerCase(java.util.Locale.ROOT));
      sql.append(" AND (LOWER(COALESCE(a.action, '')) LIKE ? ESCAPE '!'"
          + " OR LOWER(COALESCE(a.outcome, '')) LIKE ? ESCAPE '!'"
          + " OR LOWER(COALESCE(a.scope, '')) LIKE ? ESCAPE '!'"
          + " OR LOWER(COALESCE(u.username, d.device_code, a.actor_id, '')) LIKE ? ESCAPE '!'"
          + " OR LOWER(COALESCE(a.entry_hash, '')) LIKE ? ESCAPE '!'"
          + " OR LOWER(COALESCE(a.payload_json, '')) LIKE ? ESCAPE '!')");
      for (int i = 0; i < 6; i++) params.add(pat);
    }
  }

  /** Safe whitelist summary of audit payload_json (never leaks secrets/passwords/tokens). */
  private static String summarizeAuditPayload(String payloadJson) {
    if (payloadJson == null || payloadJson.isBlank()) return "";
    com.fasterxml.jackson.databind.node.ObjectNode obj = parseObject(payloadJson);
    if (obj == null || obj.isEmpty()) return "";
    String[] safeKeys = {
        "eventKind", "priority", "title", "category", "mode", "systemMode",
        "username", "role", "deviceCode", "component",
        "floorNumber", "zoneCode", "affectedZone", "status", "outcome", "latencyMs",
        "enabled", "minPriority", "relayAudience", "relayEnabled", "telegramEnabled",
        "smtpEnabled", "webhookEnabled",
        "attempt", "deliveryCount", "usersCount", "devicesCount",
        "countdownSec", "fireScope", "gasScope", "reason", "note"
    };
    StringBuilder sb = new StringBuilder();
    for (String k : safeKeys) {
      com.fasterxml.jackson.databind.JsonNode v = obj.get(k);
      if (v == null || v.isNull()) continue;
      String val = v.isTextual() ? v.asText().trim() : v.asText();
      if (val.isEmpty()) continue;
      if (val.length() > 60) val = val.substring(0, 57) + "...";
      if (!sb.isEmpty()) sb.append(" · ");
      sb.append(k).append('=').append(val);
      if (sb.length() >= 140) break;
    }
    if (sb.length() > 140) return sb.substring(0, 137) + "...";
    return sb.toString();
  }

  /**
   * Recent non-duplicate DEVICE_SOS reports (reportType == SOS) reconstructed from
   * {@code audit_events} (no schema change — newest first, bounded by {@code limit}, filtered by {@code since}).
   */
  public List<com.fasterxml.jackson.databind.node.ObjectNode> recentSosReports(Instant since, int limit)
      throws SQLException {
    List<com.fasterxml.jackson.databind.node.ObjectNode> all = recentFieldReports(since, Math.max(limit * 4, 200));
    List<com.fasterxml.jackson.databind.node.ObjectNode> out = new ArrayList<>();
    for (com.fasterxml.jackson.databind.node.ObjectNode r : all) {
      if (!"FACILITY".equalsIgnoreCase(r.path("reportType").asText("SOS"))) {
        out.add(r);
        if (out.size() >= limit) break;
      }
    }
    return out;
  }

  /**
   * Reconstructs both SOS and Facility reports along with their latest status transitions
   * ({@code REPORT_STATUS_UPDATE}) from append-only {@code audit_events}. Keeps the schema
   * strictly at 26 tables on both SQLite WAL and PostgreSQL 18.3 (ADR-0005).
   */
  public List<com.fasterxml.jackson.databind.node.ObjectNode> recentFieldReports(Instant since, int limit)
      throws SQLException {
    int capped = Math.max(0, limit);
    if (capped == 0) return List.of();
    String sinceTs = Json.ts(since);
    Map<String, com.fasterxml.jackson.databind.node.ObjectNode> byId = new LinkedHashMap<>();
    try (Connection c = db.open()) {
      try (PreparedStatement ps = c.prepareStatement(
          "SELECT id, occurred_at, actor_id, scope, payload_json FROM audit_events "
              + "WHERE action = 'DEVICE_SOS' AND outcome = 'OK' AND occurred_at >= ? "
              + "ORDER BY occurred_at DESC, COALESCE(seq_no, 0) DESC, id DESC LIMIT ?")) {
        ps.setString(1, sinceTs);
        ps.setInt(2, capped);
        try (ResultSet rs = ps.executeQuery()) {
          while (rs.next()) {
            String auditId = rs.getString(1);
            String occurredAt = rs.getString(2);
            String actorId = rs.getString(3);
            String scope = rs.getString(4);
            String payloadJson = rs.getString(5);
            com.fasterxml.jackson.databind.node.ObjectNode parsed = parseObject(payloadJson);
            String reportId = parsed.path("reportId").asText("");
            if (reportId.isBlank()) reportId = parsed.path("sosId").asText("");
            if (reportId.isBlank()) reportId = auditId;
            if (byId.containsKey(reportId)) continue;
            String deviceId = parsed.path("deviceId").asText("");
            if (deviceId.isBlank() && actorId != null) deviceId = actorId;
            String at = parsed.path("at").asText("");
            if (at.isBlank()) at = occurredAt;
            try {
              if (Instant.parse(at).isBefore(since)) continue;
            } catch (RuntimeException ignored) {
              at = occurredAt;
            }
            String reportType = parsed.path("reportType").asText("SOS").trim().toUpperCase();
            if (!"FACILITY".equals(reportType)) reportType = "SOS";
            com.fasterxml.jackson.databind.node.ObjectNode report = Json.obj();
            report.put("reportId", reportId);
            report.put("sosId", reportId);
            report.put("reportType", reportType);
            report.put("status", parsed.path("status").asText("OPEN"));
            report.put("deviceId", deviceId);
            String deviceCode = parsed.path("deviceCode").asText("");
            if (!deviceCode.isBlank()) report.put("deviceCode", deviceCode);
            if (parsed.path("floorNumber").isIntegralNumber()) {
              report.put("floorNumber", parsed.get("floorNumber").asInt());
            }
            String zoneCode = parsed.path("zoneCode").asText("");
            if (zoneCode.isBlank() && scope != null && !scope.isBlank()) zoneCode = scope;
            if (!zoneCode.isBlank()) report.put("zoneCode", zoneCode);
            String zoneLabel = parsed.path("zoneLabel").asText("");
            if (!zoneLabel.isBlank()) report.put("zoneLabel", zoneLabel);
            if (parsed.path("affectedFloor").isIntegralNumber()) {
              report.put("affectedFloor", parsed.get("affectedFloor").asInt());
            } else if (report.has("floorNumber")) {
              report.put("affectedFloor", report.get("floorNumber").asInt());
            }
            String affectedZone = parsed.path("affectedZone").asText("");
            if (affectedZone.isBlank() && !zoneCode.isBlank()) affectedZone = zoneCode;
            if (!affectedZone.isBlank()) report.put("affectedZone", affectedZone);
            String affectedZoneLabel = parsed.path("affectedZoneLabel").asText("");
            if (!affectedZoneLabel.isBlank()) report.put("affectedZoneLabel", affectedZoneLabel);
            String affectedAsset = parsed.path("affectedAsset").asText("");
            if (!affectedAsset.isBlank()) report.put("affectedAsset", affectedAsset);
            String kind = parsed.path("kind").asText("");
            if (!kind.isBlank()) report.put("kind", kind);
            String category = parsed.path("category").asText("");
            if (!category.isBlank()) report.put("category", category);
            else if (!kind.isBlank()) report.put("category", kind);
            String note = parsed.path("note").asText("");
            if (!note.isBlank()) report.put("note", note);
            report.put("at", at);
            report.put("updatedAt", parsed.path("updatedAt").asText(at));
            byId.put(reportId, report);
          }
        }
      }
      if (!byId.isEmpty()) {
        try (PreparedStatement ps = c.prepareStatement(
            "SELECT occurred_at, payload_json FROM audit_events "
                + "WHERE action = 'REPORT_STATUS_UPDATE' AND outcome = 'OK' AND occurred_at >= ? "
                + "ORDER BY occurred_at ASC, COALESCE(seq_no, 0) ASC, id ASC")) {
          ps.setString(1, sinceTs);
          try (ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
              String occurredAt = rs.getString(1);
              com.fasterxml.jackson.databind.node.ObjectNode upd = parseObject(rs.getString(2));
              String reportId = upd.path("reportId").asText("");
              com.fasterxml.jackson.databind.node.ObjectNode target = byId.get(reportId);
              if (target == null) continue;
              String status = upd.path("status").asText("");
              if (!status.isBlank()) target.put("status", status);
              target.put("updatedAt", upd.path("updatedAt").asText(occurredAt));
              String updatedBy = upd.path("updatedBy").asText("");
              if (!updatedBy.isBlank()) target.put("updatedBy", updatedBy);
              if (upd.has("operatorNote") && !upd.get("operatorNote").isNull()) {
                String opNote = upd.get("operatorNote").asText("");
                if (!opNote.isBlank()) target.put("operatorNote", opNote);
              }
              String escalatedId = upd.path("escalatedAlertId").asText("");
              if (!escalatedId.isBlank()) target.put("escalatedAlertId", escalatedId);
            }
          }
        }
      }
    }
    return new ArrayList<>(byId.values());
  }

  private static com.fasterxml.jackson.databind.node.ObjectNode parseObject(String raw) {
    if (raw == null || raw.isBlank()) return Json.obj();
    try {
      com.fasterxml.jackson.databind.JsonNode n = Json.MAPPER.readTree(raw);
      return n instanceof com.fasterxml.jackson.databind.node.ObjectNode obj ? obj : Json.obj();
    } catch (Exception e) {
      return Json.obj();
    }
  }

  /**
   * Re-seeds default users (preserving {@code existingAdminId} if non-null), default PUBLISH
   * grants, default enabled devices/zone_devices, and SOP templates inside a caller-owned
   * write transaction (used by {@link AdminService#resetDatabase}).
   */
  static void reseedFactoryDefaultsOn(Connection c, String buildingId, int devicesPerZone,
                                      String existingAdminId, String adminHash, String secopsHash,
                                      String floor7Hash, String employeeHash,
                                      String sharedDeviceHash, Instant now) throws SQLException {
    reseedFactoryDefaultsOn(c, buildingId, devicesPerZone, false, existingAdminId,
        adminHash, secopsHash, floor7Hash, employeeHash, sharedDeviceHash, now);
  }

  static void reseedFactoryDefaultsOn(Connection c, String buildingId, int devicesPerZone,
                                      boolean includeHardwareBeacon,
                                      String existingAdminId, String adminHash, String secopsHash,
                                      String floor7Hash, String employeeHash,
                                      String sharedDeviceHash, Instant now) throws SQLException {
    String[] letters = {"A", "B", "C", "D"};
    boolean extraBeacon = includeHardwareBeacon && devicesPerZone < 2;
    boolean hasBuilding = false;
    try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM buildings WHERE id=?")) {
      ps.setString(1, buildingId);
      try (ResultSet rs = ps.executeQuery()) {
        hasBuilding = rs.next();
      }
    }
    if (!hasBuilding) {
      try (PreparedStatement ps = c.prepareStatement(
          "INSERT INTO buildings(id,code,name) VALUES(?,?,?)")) {
        ps.setString(1, buildingId);
        ps.setString(2, "A");
        ps.setString(3, "AEGIS Tower A");
        ps.executeUpdate();
      }
    }
    String ts = Json.ts(now);
    String floor7Id = null;
    for (int f = 1; f <= 10; f++) {
      String floorId = null;
      try (PreparedStatement ps = c.prepareStatement(
          "SELECT id FROM floors WHERE building_id=? AND floor_number=?")) {
        ps.setString(1, buildingId);
        ps.setInt(2, f);
        try (ResultSet rs = ps.executeQuery()) {
          if (rs.next()) floorId = rs.getString(1);
        }
      }
      if (floorId == null) {
        floorId = UUID.randomUUID().toString();
        try (PreparedStatement ps = c.prepareStatement(
            "INSERT INTO floors(id,building_id,floor_number,label) VALUES(?,?,?,?)")) {
          ps.setString(1, floorId);
          ps.setString(2, buildingId);
          ps.setInt(3, f);
          ps.setString(4, "Floor " + f);
          ps.executeUpdate();
        }
      }
      if (f == 7) floor7Id = floorId;
      for (String letter : letters) {
        String zoneCode = String.format("F%02d-%s", f, letter);
        String zoneId = null;
        try (PreparedStatement ps = c.prepareStatement(
            "SELECT id FROM zones WHERE floor_id=? AND zone_code=?")) {
          ps.setString(1, floorId);
          ps.setString(2, zoneCode);
          try (ResultSet rs = ps.executeQuery()) {
            if (rs.next()) zoneId = rs.getString(1);
          }
        }
        if (zoneId == null) {
          zoneId = UUID.randomUUID().toString();
          try (PreparedStatement ps = c.prepareStatement(
              "INSERT INTO zones(id,floor_id,zone_code,label) VALUES(?,?,?,?)")) {
            ps.setString(1, zoneId);
            ps.setString(2, floorId);
            ps.setString(3, zoneCode);
            ps.setString(4, officeZoneLabel(f, letter));
            ps.executeUpdate();
          }
        }
        for (int d = 1; d <= devicesPerZone; d++) {
          String deviceId = UUID.randomUUID().toString();
          String code = String.format("DEV-A-F%02d-%s-%02d", f, letter, d);
          try (PreparedStatement ps = c.prepareStatement(
              "INSERT INTO devices(id,floor_id,device_code,credential_hash,enabled,enrolled_at) "
                  + "VALUES(?,?,?,?,1,?)")) {
            ps.setString(1, deviceId);
            ps.setString(2, floorId);
            ps.setString(3, code);
            ps.setString(4, sharedDeviceHash);
            ps.setString(5, ts);
            ps.executeUpdate();
          }
          try (PreparedStatement ps = c.prepareStatement(
              "INSERT INTO zone_devices(zone_id,device_id,assigned_at) VALUES(?,?,?)")) {
            ps.setString(1, zoneId);
            ps.setString(2, deviceId);
            ps.setString(3, ts);
            ps.executeUpdate();
          }
        }
        if (extraBeacon && f == 5 && "A".equals(letter)) {
          String beaconId = UUID.randomUUID().toString();
          try (PreparedStatement ps = c.prepareStatement(
              "INSERT INTO devices(id,floor_id,device_code,credential_hash,enabled,enrolled_at) "
                  + "VALUES(?,?,?,?,1,?)")) {
            ps.setString(1, beaconId);
            ps.setString(2, floorId);
            ps.setString(3, HARDWARE_BEACON_CODE);
            ps.setString(4, sharedDeviceHash);
            ps.setString(5, ts);
            ps.executeUpdate();
          }
          try (PreparedStatement ps = c.prepareStatement(
              "INSERT INTO zone_devices(zone_id,device_id,assigned_at) VALUES(?,?,?)")) {
            ps.setString(1, zoneId);
            ps.setString(2, beaconId);
            ps.setString(3, ts);
            ps.executeUpdate();
          }
        }
      }
    }
    String adminId = (existingAdminId != null && !existingAdminId.isBlank())
        ? existingAdminId : UUID.randomUUID().toString();
    insertUserWithId(c, adminId, "admin", adminHash, Role.SYSTEM_ADMIN, now);
    String secopsId = seedUser(c, "secops", secopsHash, Role.SECURITY_OPERATOR, now);
    String floor7UserId = seedUser(c, "floor7", floor7Hash, Role.FLOOR_MANAGER, now);
    seedUser(c, "employee", employeeHash, Role.EMPLOYEE, now);
    seedGrant(c, secopsId, buildingId, null, now);
    if (floor7Id != null) {
      seedGrant(c, floor7UserId, buildingId, floor7Id, now);
    }
    seedTemplatesOn(c);
  }

  private static void insertUserWithId(Connection c, String id, String username, String hash,
                                       Role role, Instant now) throws SQLException {
    try (PreparedStatement ps = c.prepareStatement(
        "INSERT INTO users(id,username,password_hash,role,enabled,created_at) VALUES(?,?,?,?,1,?)")) {
      ps.setString(1, id);
      ps.setString(2, username);
      ps.setString(3, hash);
      ps.setString(4, role.name());
      ps.setString(5, Json.ts(now));
      ps.executeUpdate();
    }
  }

  private static String seedUser(Connection c, String username, String hash, Role role, Instant now)
      throws SQLException {
    String id = UUID.randomUUID().toString();
    try (PreparedStatement ps = c.prepareStatement(
        "INSERT INTO users(id,username,password_hash,role,enabled,created_at) VALUES(?,?,?,?,1,?)")) {
      ps.setString(1, id);
      ps.setString(2, username);
      ps.setString(3, hash);
      ps.setString(4, role.name());
      ps.setString(5, Json.ts(now));
      ps.executeUpdate();
    }
    return id;
  }

  private static void seedGrant(Connection c, String userId, String buildingId, String floorId,
                                Instant now) throws SQLException {
    try (PreparedStatement ps = c.prepareStatement(
        "INSERT INTO role_grants(id,user_id,building_id,floor_id,scope,granted_at) VALUES(?,?,?,?,?,?)")) {
      ps.setString(1, UUID.randomUUID().toString());
      ps.setString(2, userId);
      ps.setString(3, buildingId);
      ps.setString(4, floorId);
      ps.setString(5, "PUBLISH");
      ps.setString(6, Json.ts(now));
      ps.executeUpdate();
    }
  }
}
