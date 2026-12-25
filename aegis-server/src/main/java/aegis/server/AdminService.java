package aegis.server;

import aegis.persistence.AuditEvent;
import aegis.persistence.AuditRepo;
import aegis.persistence.Db;
import aegis.persistence.RoleGrant;
import aegis.persistence.RoleGrantRepo;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * SYSTEM_ADMIN grant approval/revocation as server commands (ADMIN_GRANT_APPROVE /
 * ADMIN_GRANT_REVOKE). The caller's role is checked by {@link MessageRouter}; every rule about
 * WHO may receive a PUBLISH grant lives here, and the grant row + its audit event commit in ONE
 * transaction, so no other process needs write access to role_grants.
 */
public final class AdminService {

  public static final String SCOPE_PUBLISH = "PUBLISH";

  /** ok=false carries a stable code + message for COMMAND_RESULT. */
  public record Outcome(boolean ok, boolean duplicate, String code, String message, ObjectNode grant,
                        String auditId) {
    static Outcome ok(ObjectNode grant, boolean duplicate, String auditId) {
      return new Outcome(true, duplicate, null, null, grant, auditId);
    }
    static Outcome bad(String message) { return new Outcome(false, false, "BAD_REQUEST", message, null, null); }
  }

  public record EnrollOutcome(boolean ok, String code, String message, ObjectNode device,
                              String oneTimeSecret, String auditId) {
    static EnrollOutcome ok(ObjectNode device, String oneTimeSecret, String auditId) {
      return new EnrollOutcome(true, null, null, device, oneTimeSecret, auditId);
    }
    static EnrollOutcome err(String code, String message) {
      return new EnrollOutcome(false, code, message, null, null, null);
    }
  }

  public record ToggleOutcome(boolean ok, String code, String message, String targetId,
                              String targetLabel, boolean enabled, String auditId) {
    static ToggleOutcome ok(String targetId, String targetLabel, boolean enabled, String auditId) {
      return new ToggleOutcome(true, null, null, targetId, targetLabel, enabled, auditId);
    }
    static ToggleOutcome err(String code, String message) {
      return new ToggleOutcome(false, code, message, null, null, false, null);
    }
  }

  private static final Pattern DEVICE_CODE_RE = Pattern.compile("^[A-Za-z0-9._-]{3,48}$");
  private static final SecureRandom RANDOM = new SecureRandom();

  private final Db db;
  private final Clock clock;
  private final PasswordHasher hasher;

  public AdminService(Db db, Clock clock) {
    this(db, clock, null);
  }

  public AdminService(Db db, Clock clock, PasswordHasher hasher) {
    this.db = Objects.requireNonNull(db);
    this.clock = Objects.requireNonNull(clock);
    this.hasher = hasher;
  }

  public Outcome approve(String actorId, String username, String buildingId, String floorId, String scope)
      throws SQLException {
    if (scope == null) scope = SCOPE_PUBLISH;
    if (!SCOPE_PUBLISH.equals(scope)) return Outcome.bad("unsupported grant scope");
    try (Connection c = db.open()) {
      db.beginWrite(c); // same pattern as ServerStore: take the write lock up front
      try {
        String[] user = userByName(c, username);
        if (user == null) return rollback(c, Outcome.bad("unknown username"));
        String role = user[1];
        if ("SECURITY_OPERATOR".equals(role) && floorId != null)
          return rollback(c, Outcome.bad("floor-scoped SECOPS grant would broaden to the building"));
        if ("FLOOR_MANAGER".equals(role) && floorId == null)
          return rollback(c, Outcome.bad("FLOOR_MANAGER grant requires floorId"));
        if ("EMPLOYEE".equals(role) || "DEVICE".equals(role))
          return rollback(c, Outcome.bad("role cannot publish"));
        if (!exists(c, "SELECT 1 FROM buildings WHERE id=?", buildingId))
          return rollback(c, Outcome.bad("unknown buildingId"));
        if (floorId != null && !buildingId.equals(scalar(c, "SELECT building_id FROM floors WHERE id=?", floorId)))
          return rollback(c, Outcome.bad("floorId does not belong to buildingId"));

        String existing = existingGrant(c, user[0], buildingId, floorId, scope);
        if (existing != null) {
          exec(c, "ROLLBACK");
          return Outcome.ok(grantJson(existing, username, role, buildingId, floorId, scope, null), true, null);
        }
        Instant now = clock.instant();
        RoleGrant g = new RoleGrant(UUID.randomUUID().toString(), user[0], buildingId, floorId, scope, now);
        RoleGrantRepo.insertOn(c, g);
        ObjectNode grant = grantJson(g.id(), username, role, buildingId, floorId, scope, now);
        String auditId = UUID.randomUUID().toString();
        AuditRepo.insertOn(c, new AuditEvent(auditId, now, actorId,
            "OPERATOR_GRANT_APPROVED", buildingId, "OK", g.id(), Json.write(grant.deepCopy().put("operator", actorId))));
        exec(c, "COMMIT");
        return Outcome.ok(grant, false, auditId);
      } catch (SQLException | RuntimeException e) {
        exec(c, "ROLLBACK");
        throw e;
      }
    }
  }

  public Outcome revoke(String actorId, String grantId) throws SQLException {
    try (Connection c = db.open()) {
      db.beginWrite(c); // same pattern as ServerStore: take the write lock up front
      try {
        ObjectNode grant = grantById(c, grantId);
        if (grant == null) return rollback(c, Outcome.bad("unknown grantId"));
        try (PreparedStatement ps = c.prepareStatement("DELETE FROM role_grants WHERE id=?")) {
          ps.setString(1, grantId);
          ps.executeUpdate();
        }
        String auditId = UUID.randomUUID().toString();
        AuditRepo.insertOn(c, new AuditEvent(auditId, clock.instant(), actorId,
            "OPERATOR_GRANT_REVOKED", grant.path("buildingId").asText(null), "OK", grantId,
            Json.write(grant.deepCopy().put("operator", actorId))));
        exec(c, "COMMIT");
        return Outcome.ok(grant, false, auditId);
      } catch (SQLException | RuntimeException e) {
        exec(c, "ROLLBACK");
        throw e;
      }
    }
  }

  /**
   * Enrolls a new device with a cryptographically random per-device Argon2id secret.
   * The raw secret is returned ONCE to SYSTEM_ADMIN and is never written to logs or audit.
   */
  public EnrollOutcome enrollDevice(String actorId, String deviceCode, String buildingId,
                                    int floorNumber, String zoneCode) throws SQLException {
    if (hasher == null) return EnrollOutcome.err("INTERNAL", "password hasher unavailable");
    if (deviceCode == null || !DEVICE_CODE_RE.matcher(deviceCode).matches()) {
      return EnrollOutcome.err("BAD_REQUEST", "deviceCode must be 3..48 chars [A-Za-z0-9._-]");
    }
    String normalizedZone = zoneCode == null ? "" : zoneCode.trim().toUpperCase();
    if (normalizedZone.length() == 1) {
      normalizedZone = String.format("F%02d-%s", floorNumber, normalizedZone);
    }
    byte[] raw = new byte[18];
    RANDOM.nextBytes(raw);
    String secret = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
    String credentialHash = hasher.hash(secret);

    try (Connection c = db.open()) {
      db.beginWrite(c);
      try {
        if (scalar(c, "SELECT 1 FROM devices WHERE device_code=?", deviceCode) != null) {
          exec(c, "ROLLBACK");
          return EnrollOutcome.err("CONFLICT", "deviceCode already exists: " + deviceCode);
        }
        String floorId = null;
        try (PreparedStatement ps = c.prepareStatement(
            "SELECT id FROM floors WHERE building_id=? AND floor_number=?")) {
          ps.setString(1, buildingId);
          ps.setInt(2, floorNumber);
          try (ResultSet rs = ps.executeQuery()) {
            if (rs.next()) floorId = rs.getString(1);
          }
        }
        if (floorId == null) {
          exec(c, "ROLLBACK");
          return EnrollOutcome.err("BAD_REQUEST", "unknown floor " + floorNumber + " in " + buildingId);
        }
        String zoneId = null;
        String zoneLabel = normalizedZone;
        try (PreparedStatement ps = c.prepareStatement(
            "SELECT id, label FROM zones WHERE floor_id=? AND zone_code=?")) {
          ps.setString(1, floorId);
          ps.setString(2, normalizedZone);
          try (ResultSet rs = ps.executeQuery()) {
            if (rs.next()) { zoneId = rs.getString(1); zoneLabel = rs.getString(2); }
          }
        }
        if (zoneId == null) {
          exec(c, "ROLLBACK");
          return EnrollOutcome.err("BAD_REQUEST", "unknown zone " + normalizedZone);
        }

        Instant now = clock.instant();
        String deviceId = UUID.randomUUID().toString();
        String ts = Json.ts(now);
        try (PreparedStatement ps = c.prepareStatement(
            "INSERT INTO devices(id,floor_id,device_code,credential_hash,enabled,enrolled_at) "
                + "VALUES(?,?,?,?,1,?)")) {
          ps.setString(1, deviceId);
          ps.setString(2, floorId);
          ps.setString(3, deviceCode);
          ps.setString(4, credentialHash);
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
        ObjectNode device = Json.obj()
            .put("deviceId", deviceId)
            .put("deviceCode", deviceCode)
            .put("buildingId", buildingId)
            .put("floorNumber", floorNumber)
            .put("zoneCode", normalizedZone)
            .put("zoneLabel", zoneLabel)
            .put("enabled", true)
            .put("enrolledAt", ts);
        String auditId = UUID.randomUUID().toString();
        AuditRepo.insertOn(c, new AuditEvent(auditId, now, actorId, "DEVICE_ENROLLED",
            buildingId, "OK", deviceId, Json.write(device)));
        exec(c, "COMMIT");
        return EnrollOutcome.ok(device, secret, auditId);
      } catch (SQLException | RuntimeException e) {
        exec(c, "ROLLBACK");
        throw e;
      }
    }
  }

  /** Enables or disables a device by deviceId or deviceCode in one audited transaction. */
  public ToggleOutcome toggleDevice(String actorId, String deviceIdOrCode, boolean enabled)
      throws SQLException {
    if (deviceIdOrCode == null || deviceIdOrCode.isBlank()) {
      return ToggleOutcome.err("BAD_REQUEST", "deviceId or deviceCode required");
    }
    try (Connection c = db.open()) {
      db.beginWrite(c);
      try {
        String id = null;
        String code = null;
        try (PreparedStatement ps = c.prepareStatement(
            "SELECT id, device_code FROM devices WHERE id=? OR device_code=? LIMIT 1")) {
          ps.setString(1, deviceIdOrCode);
          ps.setString(2, deviceIdOrCode);
          try (ResultSet rs = ps.executeQuery()) {
            if (rs.next()) { id = rs.getString(1); code = rs.getString(2); }
          }
        }
        if (id == null) {
          exec(c, "ROLLBACK");
          return ToggleOutcome.err("NOT_FOUND", "unknown device: " + deviceIdOrCode);
        }
        try (PreparedStatement ps = c.prepareStatement("UPDATE devices SET enabled=? WHERE id=?")) {
          ps.setInt(1, enabled ? 1 : 0);
          ps.setString(2, id);
          ps.executeUpdate();
        }
        String auditId = UUID.randomUUID().toString();
        AuditRepo.insertOn(c, new AuditEvent(auditId, clock.instant(), actorId,
            enabled ? "DEVICE_ENABLED" : "DEVICE_DISABLED", code, "OK", id,
            Json.write(Json.obj().put("deviceId", id).put("deviceCode", code).put("enabled", enabled))));
        exec(c, "COMMIT");
        return ToggleOutcome.ok(id, code, enabled, auditId);
      } catch (SQLException | RuntimeException e) {
        exec(c, "ROLLBACK");
        throw e;
      }
    }
  }

  /** Enables or disables an operator user (refuses self-lockout). */
  public ToggleOutcome toggleUser(String actorId, String userIdOrUsername, boolean enabled)
      throws SQLException {
    if (userIdOrUsername == null || userIdOrUsername.isBlank()) {
      return ToggleOutcome.err("BAD_REQUEST", "userId or username required");
    }
    try (Connection c = db.open()) {
      db.beginWrite(c);
      try {
        String id = null;
        String username = null;
        try (PreparedStatement ps = c.prepareStatement(
            "SELECT id, username FROM users WHERE id=? OR username=? LIMIT 1")) {
          ps.setString(1, userIdOrUsername);
          ps.setString(2, userIdOrUsername);
          try (ResultSet rs = ps.executeQuery()) {
            if (rs.next()) { id = rs.getString(1); username = rs.getString(2); }
          }
        }
        if (id == null) {
          exec(c, "ROLLBACK");
          return ToggleOutcome.err("NOT_FOUND", "unknown user: " + userIdOrUsername);
        }
        if (!enabled && id.equals(actorId)) {
          exec(c, "ROLLBACK");
          return ToggleOutcome.err("BAD_REQUEST", "cannot disable own account");
        }
        try (PreparedStatement ps = c.prepareStatement("UPDATE users SET enabled=? WHERE id=?")) {
          ps.setInt(1, enabled ? 1 : 0);
          ps.setString(2, id);
          ps.executeUpdate();
        }
        String auditId = UUID.randomUUID().toString();
        AuditRepo.insertOn(c, new AuditEvent(auditId, clock.instant(), actorId,
            enabled ? "USER_ENABLED" : "USER_DISABLED", username, "OK", id,
            Json.write(Json.obj().put("userId", id).put("username", username).put("enabled", enabled))));
        exec(c, "COMMIT");
        return ToggleOutcome.ok(id, username, enabled, auditId);
      } catch (SQLException | RuntimeException e) {
        exec(c, "ROLLBACK");
        throw e;
      }
    }
  }

  // ---- helpers ---------------------------------------------------------------

  private static void exec(Connection c, String sql) throws SQLException {
    try (Statement s = c.createStatement()) {
      s.execute(sql);
    }
  }

  private static Outcome rollback(Connection c, Outcome o) throws SQLException {
    exec(c, "ROLLBACK");
    return o;
  }

  /** [id, role] of an ENABLED user, or null. */
  private static String[] userByName(Connection c, String username) throws SQLException {
    try (PreparedStatement ps = c.prepareStatement("SELECT id, role FROM users WHERE username=? AND enabled=1")) {
      ps.setString(1, username);
      try (ResultSet rs = ps.executeQuery()) {
        return rs.next() ? new String[]{rs.getString(1), rs.getString(2)} : null;
      }
    }
  }

  private static boolean exists(Connection c, String sql, String arg) throws SQLException {
    return scalar(c, sql, arg) != null;
  }

  private static String scalar(Connection c, String sql, String arg) throws SQLException {
    try (PreparedStatement ps = c.prepareStatement(sql)) {
      ps.setString(1, arg);
      try (ResultSet rs = ps.executeQuery()) {
        return rs.next() ? rs.getString(1) : null;
      }
    }
  }

  private static String existingGrant(Connection c, String userId, String buildingId, String floorId, String scope)
      throws SQLException {
    if (floorId == null) {
      try (PreparedStatement ps = c.prepareStatement(
          "SELECT id FROM role_grants WHERE user_id=? AND building_id=? AND floor_id IS NULL AND scope=?")) {
        ps.setString(1, userId);
        ps.setString(2, buildingId);
        ps.setString(3, scope);
        try (ResultSet rs = ps.executeQuery()) {
          return rs.next() ? rs.getString(1) : null;
        }
      }
    }
    try (PreparedStatement ps = c.prepareStatement(
        "SELECT id FROM role_grants WHERE user_id=? AND building_id=? AND floor_id=? AND scope=?")) {
      ps.setString(1, userId);
      ps.setString(2, buildingId);
      ps.setString(3, floorId);
      ps.setString(4, scope);
      try (ResultSet rs = ps.executeQuery()) {
        return rs.next() ? rs.getString(1) : null;
      }
    }
  }

  private static ObjectNode grantById(Connection c, String grantId) throws SQLException {
    try (PreparedStatement ps = c.prepareStatement(
        "SELECT rg.id, u.username, u.role, rg.building_id, rg.floor_id, rg.scope, rg.granted_at "
            + "FROM role_grants rg JOIN users u ON u.id = rg.user_id WHERE rg.id=?")) {
      ps.setString(1, grantId);
      try (ResultSet rs = ps.executeQuery()) {
        if (!rs.next()) return null;
        ObjectNode g = grantJson(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
            rs.getString(5), rs.getString(6), null);
        g.put("grantedAt", rs.getString(7));
        return g;
      }
    }
  }

  private static ObjectNode grantJson(String id, String username, String role, String buildingId,
                                      String floorId, String scope, Instant grantedAt) {
    ObjectNode g = Json.obj();
    g.put("grantId", id);
    g.put("username", username);
    g.put("role", role);
    g.put("buildingId", buildingId);
    if (floorId == null) g.putNull("floorId"); else g.put("floorId", floorId);
    g.put("scope", scope);
    if (grantedAt != null) g.put("grantedAt", grantedAt.toString());
    return g;
  }
}
