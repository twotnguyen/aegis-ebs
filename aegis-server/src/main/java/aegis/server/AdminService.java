package aegis.server;

import aegis.persistence.AuditEvent;
import aegis.persistence.AuditRepo;
import aegis.persistence.Db;
import aegis.persistence.RoleGrant;
import aegis.persistence.RoleGrantRepo;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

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

  private final Db db;
  private final Clock clock;

  public AdminService(Db db, Clock clock) {
    this.db = Objects.requireNonNull(db);
    this.clock = Objects.requireNonNull(clock);
  }

  public Outcome approve(String actorId, String username, String buildingId, String floorId, String scope)
      throws SQLException {
    if (scope == null) scope = SCOPE_PUBLISH;
    if (!SCOPE_PUBLISH.equals(scope)) return Outcome.bad("unsupported grant scope");
    try (Connection c = db.open()) {
      exec(c, "BEGIN IMMEDIATE"); // same pattern as ServerStore: take the write lock up front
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
      exec(c, "BEGIN IMMEDIATE"); // same pattern as ServerStore: take the write lock up front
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
    try (PreparedStatement ps = c.prepareStatement(
        "SELECT id FROM role_grants WHERE user_id=? AND building_id=? AND floor_id IS ? AND scope=?")) {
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
