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
import java.util.HashSet;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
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
                              boolean generated, String oneTimeSecret, String auditId) {
    static EnrollOutcome ok(ObjectNode device, String oneTimeSecret, String auditId) {
      return new EnrollOutcome(true, null, null, device, true, oneTimeSecret, auditId);
    }
    static EnrollOutcome ok(ObjectNode device, boolean generated, String oneTimeSecret, String auditId) {
      return new EnrollOutcome(true, null, null, device, generated, oneTimeSecret, auditId);
    }
    static EnrollOutcome err(String code, String message) {
      return new EnrollOutcome(false, code, message, null, false, null, null);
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

  public record UserCreateOutcome(boolean ok, String code, String message, ObjectNode user,
                                  boolean generated, String oneTimePassword, ObjectNode grant,
                                  String auditId) {
    static UserCreateOutcome ok(ObjectNode user, boolean generated, String oneTimePassword,
                                ObjectNode grant, String auditId) {
      return new UserCreateOutcome(true, null, null, user, generated, oneTimePassword, grant, auditId);
    }
    static UserCreateOutcome err(String code, String message) {
      return new UserCreateOutcome(false, code, message, null, false, null, null, null);
    }
  }

  public record UserRoleOutcome(boolean ok, String code, String message, ObjectNode user,
                                String oldRole, int clearedGrants, ObjectNode grant, String auditId) {
    static UserRoleOutcome ok(ObjectNode user, String oldRole, int clearedGrants,
                              ObjectNode grant, String auditId) {
      return new UserRoleOutcome(true, null, null, user, oldRole, clearedGrants, grant, auditId);
    }
    static UserRoleOutcome err(String code, String message) {
      return new UserRoleOutcome(false, code, message, null, null, 0, null, null);
    }
  }

  public record PasswordResetOutcome(boolean ok, String code, String message, String userId,
                                     String username, boolean generated, String oneTimePassword,
                                     String auditId) {
    static PasswordResetOutcome ok(String userId, String username, boolean generated,
                                   String oneTimePassword, String auditId) {
      return new PasswordResetOutcome(true, null, null, userId, username, generated, oneTimePassword, auditId);
    }
    static PasswordResetOutcome err(String code, String message) {
      return new PasswordResetOutcome(false, code, message, null, null, false, null, null);
    }
  }

  public record DeviceRotateOutcome(boolean ok, String code, String message, String deviceId,
                                    String deviceCode, boolean generated, String oneTimeSecret,
                                    String auditId) {
    static DeviceRotateOutcome ok(String deviceId, String deviceCode, boolean generated,
                                  String oneTimeSecret, String auditId) {
      return new DeviceRotateOutcome(true, null, null, deviceId, deviceCode, generated, oneTimeSecret, auditId);
    }
    static DeviceRotateOutcome err(String code, String message) {
      return new DeviceRotateOutcome(false, code, message, null, null, false, null, null);
    }
  }

  public record DbResetOutcome(boolean ok, String code, String message, String mode,
                               String auditId, String auditHeadHash, int usersCount,
                               int devicesCount, Set<String> survivingUserIds,
                               Set<String> survivingDeviceIds) {
    static DbResetOutcome ok(String mode, String auditId, String auditHeadHash,
                             int usersCount, int devicesCount,
                             Set<String> survivingUserIds, Set<String> survivingDeviceIds) {
      return new DbResetOutcome(true, null, null, mode, auditId, auditHeadHash,
          usersCount, devicesCount, survivingUserIds, survivingDeviceIds);
    }
    static DbResetOutcome err(String code, String message) {
      return new DbResetOutcome(false, code, message, null, null, null, 0, 0, Set.of(), Set.of());
    }
  }

  private static final String[] OPERATIONAL_TABLES_FK_ORDER = {
      "device_acks",
      "delivery_attempts",
      "deliveries",
      "alert_targets",
      "alert_revisions",
      "alert_approvals",
      "operation_receipts",
      "alert_operations",
      "incident_alerts",
      "incident_events",
      "metrics_samples",
      "network_fault_events",
      "network_fault_runs",
      "incidents",
      "alerts",
      "audit_events"
  };

  private static final Pattern DEVICE_CODE_RE = Pattern.compile("^[A-Za-z0-9._-]{3,48}$");
  private static final Pattern USERNAME_RE = Pattern.compile("^[A-Za-z0-9._-]{3,48}$");
  private static final Set<String> USER_ROLES = Set.of(
      "SYSTEM_ADMIN", "SECURITY_OPERATOR", "FLOOR_MANAGER", "EMPLOYEE");
  private static final int MIN_SECRET_LEN = 8;
  private static final int MAX_SECRET_LEN = 128;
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
    return enrollDevice(actorId, deviceCode, buildingId, floorNumber, zoneCode, null);
  }

  /**
   * Enrolls a new device with either an admin-supplied custom secret (8..128 chars,
   * {@code generated=false}) or a generated 24-char secret ({@code generated=true}, returned
   * once in {@code oneTimeSecret}). Raw secrets are never written to logs or audit.
   */
  public EnrollOutcome enrollDevice(String actorId, String deviceCode, String buildingId,
                                    int floorNumber, String zoneCode, String customSecret)
      throws SQLException {
    if (hasher == null) return EnrollOutcome.err("INTERNAL", "password hasher unavailable");
    if (deviceCode == null || !DEVICE_CODE_RE.matcher(deviceCode).matches()) {
      return EnrollOutcome.err("BAD_REQUEST", "deviceCode must be 3..48 chars [A-Za-z0-9._-]");
    }
    String normalizedZone = zoneCode == null ? "" : zoneCode.trim().toUpperCase();
    if (normalizedZone.length() == 1) {
      normalizedZone = String.format("F%02d-%s", floorNumber, normalizedZone);
    }
    boolean generated;
    String secret;
    if (customSecret != null && !customSecret.isBlank()) {
      if (customSecret.length() < MIN_SECRET_LEN || customSecret.length() > MAX_SECRET_LEN) {
        return EnrollOutcome.err("BAD_REQUEST", "secret must be 8..128 characters");
      }
      secret = customSecret;
      generated = false;
    } else {
      secret = generateOneTimeSecret();
      generated = true;
    }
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
        return EnrollOutcome.ok(device, generated, generated ? secret : null, auditId);
      } catch (SQLException | RuntimeException e) {
        exec(c, "ROLLBACK");
        throw e;
      }
    }
  }

  /**
   * Creates a new user account in one audited transaction with Argon2id hashing and optional
   * automatic PUBLISH grant provisioning for SECURITY_OPERATOR / FLOOR_MANAGER.
   */
  public UserCreateOutcome createUser(String actorId, String username, String roleRaw,
                                      String customPassword, boolean autoGrant,
                                      String buildingId, Integer floorNumber, String floorId)
      throws SQLException {
    if (hasher == null) return UserCreateOutcome.err("INTERNAL", "password hasher unavailable");
    String cleanUsername = username == null ? "" : username.trim();
    if (!USERNAME_RE.matcher(cleanUsername).matches()) {
      return UserCreateOutcome.err("BAD_REQUEST", "username must be 3..48 chars [A-Za-z0-9._-]");
    }
    String role = roleRaw == null ? "" : roleRaw.trim().toUpperCase(Locale.ROOT);
    if (!USER_ROLES.contains(role)) {
      return UserCreateOutcome.err("BAD_REQUEST", "unsupported user role: " + roleRaw);
    }
    boolean generated;
    String secret;
    if (customPassword != null && !customPassword.isBlank()) {
      if (customPassword.length() < MIN_SECRET_LEN || customPassword.length() > MAX_SECRET_LEN) {
        return UserCreateOutcome.err("BAD_REQUEST", "password must be 8..128 characters");
      }
      secret = customPassword;
      generated = false;
    } else {
      secret = generateOneTimeSecret();
      generated = true;
    }
    if (autoGrant && "FLOOR_MANAGER".equals(role)) {
      boolean hasFloorId = floorId != null && !floorId.isBlank();
      if (!hasFloorId && floorNumber == null) {
        return UserCreateOutcome.err("BAD_REQUEST", "FLOOR_MANAGER autoGrant requires floorId or floorNumber");
      }
      if (!hasFloorId && (floorNumber < 1 || floorNumber > 10)) {
        return UserCreateOutcome.err("BAD_REQUEST", "floorNumber out of range 1..10");
      }
    }
    String passwordHash = hasher.hash(secret);

    try (Connection c = db.open()) {
      db.beginWrite(c);
      try {
        if (scalar(c, "SELECT 1 FROM users WHERE username=?", cleanUsername) != null) {
          exec(c, "ROLLBACK");
          return UserCreateOutcome.err("CONFLICT", "username already exists: " + cleanUsername);
        }

        String grantFloorId = null;
        boolean createGrant = false;
        if (autoGrant && ("SECURITY_OPERATOR".equals(role) || "FLOOR_MANAGER".equals(role))) {
          if (buildingId == null || !exists(c, "SELECT 1 FROM buildings WHERE id=?", buildingId)) {
            exec(c, "ROLLBACK");
            return UserCreateOutcome.err("BAD_REQUEST", "unknown buildingId");
          }
          if ("FLOOR_MANAGER".equals(role)) {
            grantFloorId = resolveFloorInTx(c, buildingId, floorId, floorNumber);
            if (grantFloorId == null) {
              exec(c, "ROLLBACK");
              return UserCreateOutcome.err("BAD_REQUEST", "invalid or unknown floor for buildingId");
            }
          }
          createGrant = true;
        }

        Instant now = clock.instant();
        String userId = UUID.randomUUID().toString();
        String ts = Json.ts(now);
        try (PreparedStatement ps = c.prepareStatement(
            "INSERT INTO users(id,username,password_hash,role,enabled,created_at) VALUES(?,?,?,?,1,?)")) {
          ps.setString(1, userId);
          ps.setString(2, cleanUsername);
          ps.setString(3, passwordHash);
          ps.setString(4, role);
          ps.setString(5, ts);
          ps.executeUpdate();
        }

        ObjectNode grantNode = null;
        String grantId = null;
        if (createGrant) {
          RoleGrant g = new RoleGrant(UUID.randomUUID().toString(), userId, buildingId,
              grantFloorId, SCOPE_PUBLISH, now);
          RoleGrantRepo.insertOn(c, g);
          grantId = g.id();
          grantNode = grantJson(g.id(), cleanUsername, role, buildingId, grantFloorId, SCOPE_PUBLISH, now);
        }

        ObjectNode userNode = Json.obj()
            .put("userId", userId)
            .put("username", cleanUsername)
            .put("role", role)
            .put("enabled", true)
            .put("createdAt", ts);

        ObjectNode auditDetail = Json.obj()
            .put("userId", userId)
            .put("username", cleanUsername)
            .put("role", role)
            .put("enabled", true)
            .put("generated", generated);
        if (grantId != null) auditDetail.put("grantId", grantId);

        String auditId = UUID.randomUUID().toString();
        AuditRepo.insertOn(c, new AuditEvent(auditId, now, actorId, "USER_CREATED",
            cleanUsername, "OK", userId, Json.write(auditDetail)));
        exec(c, "COMMIT");
        return UserCreateOutcome.ok(userNode, generated, generated ? secret : null, grantNode, auditId);
      } catch (SQLException | RuntimeException e) {
        exec(c, "ROLLBACK");
        throw e;
      }
    }
  }

  /**
   * Updates a user's role and clears incompatible role_grants in one audited transaction.
   * Refuses self role modification.
   */
  public UserRoleOutcome updateUserRole(String actorId, String userIdOrUsername, String roleRaw,
                                        boolean autoGrant, String buildingId,
                                        Integer floorNumber, String floorId) throws SQLException {
    if (userIdOrUsername == null || userIdOrUsername.isBlank()) {
      return UserRoleOutcome.err("BAD_REQUEST", "userId or username required");
    }
    String newRole = roleRaw == null ? "" : roleRaw.trim().toUpperCase(Locale.ROOT);
    if (!USER_ROLES.contains(newRole)) {
      return UserRoleOutcome.err("BAD_REQUEST", "unsupported user role: " + roleRaw);
    }
    boolean floorSupplied = (floorId != null && !floorId.isBlank()) || floorNumber != null;
    if ("FLOOR_MANAGER".equals(newRole)) {
      if (autoGrant && !floorSupplied) {
        return UserRoleOutcome.err("BAD_REQUEST", "FLOOR_MANAGER autoGrant requires floorId or floorNumber");
      }
      if ((floorId == null || floorId.isBlank()) && floorNumber != null
          && (floorNumber < 1 || floorNumber > 10)) {
        return UserRoleOutcome.err("BAD_REQUEST", "floorNumber out of range 1..10");
      }
    }

    try (Connection c = db.open()) {
      db.beginWrite(c);
      try {
        String id = null;
        String username = null;
        String oldRole = null;
        boolean enabled = false;
        try (PreparedStatement ps = c.prepareStatement(
            "SELECT id, username, role, enabled FROM users WHERE id=? OR username=? LIMIT 1")) {
          ps.setString(1, userIdOrUsername);
          ps.setString(2, userIdOrUsername);
          try (ResultSet rs = ps.executeQuery()) {
            if (rs.next()) {
              id = rs.getString(1);
              username = rs.getString(2);
              oldRole = rs.getString(3);
              enabled = rs.getInt(4) == 1;
            }
          }
        }
        if (id == null) {
          exec(c, "ROLLBACK");
          return UserRoleOutcome.err("NOT_FOUND", "unknown user: " + userIdOrUsername);
        }
        if (id.equals(actorId)) {
          exec(c, "ROLLBACK");
          return UserRoleOutcome.err("BAD_REQUEST", "cannot change own role");
        }

        String resolvedFloorId = null;
        boolean wantGrant = false;
        if ("SECURITY_OPERATOR".equals(newRole) && autoGrant) {
          if (buildingId == null || !exists(c, "SELECT 1 FROM buildings WHERE id=?", buildingId)) {
            exec(c, "ROLLBACK");
            return UserRoleOutcome.err("BAD_REQUEST", "unknown buildingId");
          }
          wantGrant = true;
        } else if ("FLOOR_MANAGER".equals(newRole) && (floorSupplied || autoGrant)) {
          if (buildingId == null || !exists(c, "SELECT 1 FROM buildings WHERE id=?", buildingId)) {
            exec(c, "ROLLBACK");
            return UserRoleOutcome.err("BAD_REQUEST", "unknown buildingId");
          }
          resolvedFloorId = resolveFloorInTx(c, buildingId, floorId, floorNumber);
          if (resolvedFloorId == null) {
            exec(c, "ROLLBACK");
            return UserRoleOutcome.err("BAD_REQUEST", "invalid or unknown floor for buildingId");
          }
          wantGrant = true;
        }

        try (PreparedStatement ps = c.prepareStatement("UPDATE users SET role=? WHERE id=?")) {
          ps.setString(1, newRole);
          ps.setString(2, id);
          ps.executeUpdate();
        }

        int clearedGrants;
        String deleteSql = switch (newRole) {
          case "EMPLOYEE", "SYSTEM_ADMIN" -> "DELETE FROM role_grants WHERE user_id=?";
          case "SECURITY_OPERATOR" -> "DELETE FROM role_grants WHERE user_id=? AND floor_id IS NOT NULL";
          case "FLOOR_MANAGER" -> "DELETE FROM role_grants WHERE user_id=? AND floor_id IS NULL";
          default -> throw new IllegalStateException("unexpected role: " + newRole);
        };
        try (PreparedStatement ps = c.prepareStatement(deleteSql)) {
          ps.setString(1, id);
          clearedGrants = ps.executeUpdate();
        }

        Instant now = clock.instant();
        ObjectNode grantNode = null;
        String grantId = null;
        if (wantGrant) {
          String existing = existingGrant(c, id, buildingId, resolvedFloorId, SCOPE_PUBLISH);
          if (existing == null) {
            RoleGrant g = new RoleGrant(UUID.randomUUID().toString(), id, buildingId,
                resolvedFloorId, SCOPE_PUBLISH, now);
            RoleGrantRepo.insertOn(c, g);
            grantId = g.id();
            grantNode = grantJson(g.id(), username, newRole, buildingId, resolvedFloorId, SCOPE_PUBLISH, now);
          } else {
            grantId = existing;
            grantNode = grantById(c, existing);
          }
        }

        ObjectNode userNode = Json.obj()
            .put("userId", id)
            .put("username", username)
            .put("role", newRole)
            .put("enabled", enabled);

        ObjectNode auditDetail = Json.obj()
            .put("userId", id)
            .put("username", username)
            .put("oldRole", oldRole)
            .put("newRole", newRole)
            .put("clearedGrants", clearedGrants);
        if (grantId != null) auditDetail.put("grantId", grantId);

        String auditId = UUID.randomUUID().toString();
        AuditRepo.insertOn(c, new AuditEvent(auditId, now, actorId, "USER_ROLE_UPDATED",
            username, "OK", id, Json.write(auditDetail)));
        exec(c, "COMMIT");
        return UserRoleOutcome.ok(userNode, oldRole, clearedGrants, grantNode, auditId);
      } catch (SQLException | RuntimeException e) {
        exec(c, "ROLLBACK");
        throw e;
      }
    }
  }

  /**
   * Resets a user's password in one audited transaction. Never writes plaintext password
   * or hash into logs or audit events.
   */
  public PasswordResetOutcome resetUserPassword(String actorId, String userIdOrUsername,
                                                String customPassword) throws SQLException {
    if (hasher == null) return PasswordResetOutcome.err("INTERNAL", "password hasher unavailable");
    if (userIdOrUsername == null || userIdOrUsername.isBlank()) {
      return PasswordResetOutcome.err("BAD_REQUEST", "userId or username required");
    }
    boolean generated;
    String secret;
    if (customPassword != null && !customPassword.isBlank()) {
      if (customPassword.length() < MIN_SECRET_LEN || customPassword.length() > MAX_SECRET_LEN) {
        return PasswordResetOutcome.err("BAD_REQUEST", "password must be 8..128 characters");
      }
      secret = customPassword;
      generated = false;
    } else {
      secret = generateOneTimeSecret();
      generated = true;
    }
    String passwordHash = hasher.hash(secret);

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
          return PasswordResetOutcome.err("NOT_FOUND", "unknown user: " + userIdOrUsername);
        }
        try (PreparedStatement ps = c.prepareStatement("UPDATE users SET password_hash=? WHERE id=?")) {
          ps.setString(1, passwordHash);
          ps.setString(2, id);
          ps.executeUpdate();
        }
        String auditId = UUID.randomUUID().toString();
        AuditRepo.insertOn(c, new AuditEvent(auditId, clock.instant(), actorId,
            "USER_PASSWORD_RESET", username, "OK", id,
            Json.write(Json.obj()
                .put("userId", id)
                .put("username", username)
                .put("generated", generated))));
        exec(c, "COMMIT");
        return PasswordResetOutcome.ok(id, username, generated, generated ? secret : null, auditId);
      } catch (SQLException | RuntimeException e) {
        exec(c, "ROLLBACK");
        throw e;
      }
    }
  }

  /**
   * Rotates a device's Argon2id credential in one audited transaction. Never writes plaintext
   * secret or hash into logs or audit events.
   */
  public DeviceRotateOutcome rotateDeviceSecret(String actorId, String deviceIdOrCode,
                                                String customSecret) throws SQLException {
    if (hasher == null) return DeviceRotateOutcome.err("INTERNAL", "password hasher unavailable");
    if (deviceIdOrCode == null || deviceIdOrCode.isBlank()) {
      return DeviceRotateOutcome.err("BAD_REQUEST", "deviceId or deviceCode required");
    }
    boolean generated;
    String secret;
    if (customSecret != null && !customSecret.isBlank()) {
      if (customSecret.length() < MIN_SECRET_LEN || customSecret.length() > MAX_SECRET_LEN) {
        return DeviceRotateOutcome.err("BAD_REQUEST", "secret must be 8..128 characters");
      }
      secret = customSecret;
      generated = false;
    } else {
      secret = generateOneTimeSecret();
      generated = true;
    }
    String credentialHash = hasher.hash(secret);

    try (Connection c = db.open()) {
      db.beginWrite(c);
      try {
        String id = null;
        String deviceCode = null;
        try (PreparedStatement ps = c.prepareStatement(
            "SELECT id, device_code FROM devices WHERE id=? OR device_code=? LIMIT 1")) {
          ps.setString(1, deviceIdOrCode);
          ps.setString(2, deviceIdOrCode);
          try (ResultSet rs = ps.executeQuery()) {
            if (rs.next()) { id = rs.getString(1); deviceCode = rs.getString(2); }
          }
        }
        if (id == null) {
          exec(c, "ROLLBACK");
          return DeviceRotateOutcome.err("NOT_FOUND", "unknown device: " + deviceIdOrCode);
        }
        try (PreparedStatement ps = c.prepareStatement("UPDATE devices SET credential_hash=? WHERE id=?")) {
          ps.setString(1, credentialHash);
          ps.setString(2, id);
          ps.executeUpdate();
        }
        String auditId = UUID.randomUUID().toString();
        AuditRepo.insertOn(c, new AuditEvent(auditId, clock.instant(), actorId,
            "DEVICE_SECRET_ROTATED", deviceCode, "OK", id,
            Json.write(Json.obj()
                .put("deviceId", id)
                .put("deviceCode", deviceCode)
                .put("generated", generated))));
        exec(c, "COMMIT");
        return DeviceRotateOutcome.ok(id, deviceCode, generated, generated ? secret : null, auditId);
      } catch (SQLException | RuntimeException e) {
        exec(c, "ROLLBACK");
        throw e;
      }
    }
  }

  /**
   * Resets the database in ONE atomic transaction while preserving the exact 26-table schema
   * and append-only audit triggers on both SQLite WAL and PostgreSQL 18.3.
   *
   * <p>Modes:
   * <ul>
   *   <li>{@code FACTORY}: wipes all operational tables AND resets {@code users},
   *       {@code role_grants}, {@code devices}, and {@code zone_devices} back to clean demo
   *       defaults (preserving {@code admin}'s existing {@code users.id} so the calling admin
   *       session stays valid).</li>
   *   <li>{@code HISTORY_ONLY}: wipes all operational tables while keeping current
   *       {@code users}, {@code role_grants}, {@code devices}, and {@code zone_devices}.</li>
   * </ul>
   *
   * <p>Always restores append-only audit triggers and inserts a genesis SHA-256 hash-chained
   * {@code DB_RESET} row ({@code seq_no = 1}, {@code prev_hash = 64*'0'}) BEFORE COMMIT.
   */
  public DbResetOutcome resetDatabase(String actorId, String modeRaw, String confirm,
                                      String buildingId, int devicesPerZone) throws SQLException {
    return resetDatabase(actorId, modeRaw, confirm, buildingId, devicesPerZone, false);
  }

  public DbResetOutcome resetDatabase(String actorId, String modeRaw, String confirm,
                                      String buildingId, int devicesPerZone,
                                      boolean includeHardwareBeacon) throws SQLException {
    if (!"RESET".equals(confirm)) {
      return DbResetOutcome.err("BAD_REQUEST", "confirm must equal exact string 'RESET'");
    }
    String mode = (modeRaw == null || modeRaw.isBlank())
        ? "FACTORY" : modeRaw.trim().toUpperCase(Locale.ROOT);
    if (!"FACTORY".equals(mode) && !"HISTORY_ONLY".equals(mode)) {
      return DbResetOutcome.err("BAD_REQUEST", "mode must be FACTORY or HISTORY_ONLY");
    }
    boolean factory = "FACTORY".equals(mode);
    if (factory && hasher == null) {
      return DbResetOutcome.err("INTERNAL", "password hasher unavailable");
    }

    // Pre-hash default factory credentials BEFORE taking the DB write lock
    String adminHash = null;
    String secopsHash = null;
    String floor7Hash = null;
    String employeeHash = null;
    String sharedDeviceHash = null;
    if (factory) {
      adminHash = hasher.hash("admin-demo-secret");
      secopsHash = hasher.hash("secops-demo-secret");
      floor7Hash = hasher.hash("floor7-demo-secret");
      employeeHash = hasher.hash("employee-demo-secret");
      sharedDeviceHash = hasher.hash("device-demo-secret");
    }

    boolean pg = db.isPostgres();
    try (Connection c = db.open()) {
      db.beginWrite(c);
      try {
        String actorUsername = actorId == null ? "system"
            : scalar(c, "SELECT username FROM users WHERE id=?", actorId);
        if (actorUsername == null || actorUsername.isBlank()) {
          actorUsername = actorId == null ? "system" : actorId;
        }
        String existingAdminId = factory
            ? scalar(c, "SELECT id FROM users WHERE username=?", "admin")
            : null;

        // 1. Temporarily drop append-only audit triggers inside this transaction
        if (pg) {
          exec(c, "LOCK TABLE audit_events IN ACCESS EXCLUSIVE MODE");
          exec(c, "DROP TRIGGER IF EXISTS audit_events_no_modify ON audit_events");
        } else {
          exec(c, "DROP TRIGGER IF EXISTS audit_events_no_update");
          exec(c, "DROP TRIGGER IF EXISTS audit_events_no_delete");
        }

        // 2. Wipe all operational tables in FK-safe order
        for (String table : OPERATIONAL_TABLES_FK_ORDER) {
          exec(c, "DELETE FROM " + table);
        }

        // 3. In FACTORY mode, wipe & rebuild users, role_grants, zone_devices, devices
        Instant now = clock.instant();
        if (factory) {
          exec(c, "DELETE FROM role_grants");
          exec(c, "DELETE FROM zone_devices");
          exec(c, "DELETE FROM devices");
          exec(c, "DELETE FROM users");
          ServerStore.reseedFactoryDefaultsOn(c, buildingId, devicesPerZone, includeHardwareBeacon,
              existingAdminId, adminHash, secopsHash, floor7Hash, employeeHash, sharedDeviceHash, now);
        }

        // 4. Recreate append-only audit triggers identically BEFORE COMMIT
        if (pg) {
          exec(c, "CREATE TRIGGER audit_events_no_modify "
              + "BEFORE UPDATE OR DELETE ON audit_events "
              + "FOR EACH ROW EXECUTE FUNCTION aegis_audit_events_append_only()");
        } else {
          exec(c, "CREATE TRIGGER IF NOT EXISTS audit_events_no_update BEFORE UPDATE ON audit_events "
              + "BEGIN SELECT RAISE(ABORT, 'audit_events is append-only'); END");
          exec(c, "CREATE TRIGGER IF NOT EXISTS audit_events_no_delete BEFORE DELETE ON audit_events "
              + "BEGIN SELECT RAISE(ABORT, 'audit_events is append-only'); END");
        }

        // 5. Count surviving users & devices and collect surviving IDs
        int usersCount = countInTx(c, "SELECT COUNT(*) FROM users");
        int devicesCount = countInTx(c, "SELECT COUNT(*) FROM devices");
        Set<String> survivingUsers = factory ? idsInTx(c, "SELECT id FROM users") : Set.of();
        Set<String> survivingDevices = factory ? idsInTx(c, "SELECT id FROM devices") : Set.of();

        // 6. Insert genesis SHA-256 hash-chained DB_RESET row (seq_no = 1, prev_hash = 64*'0')
        String auditId = UUID.randomUUID().toString();
        String auditActorId = factory
            ? (survivingUsers.contains(actorId) ? actorId : existingAdminId)
            : actorId;
        ObjectNode auditPayload = Json.obj()
            .put("mode", mode)
            .put("actor", actorUsername)
            .put("usersCount", usersCount)
            .put("devicesCount", devicesCount);
        AuditRepo.insertOn(c, new AuditEvent(auditId, now, auditActorId, "DB_RESET",
            buildingId, "OK", null, Json.write(auditPayload)));
        String auditHeadHash = scalar(c, "SELECT entry_hash FROM audit_events WHERE id=?", auditId);
        if (auditHeadHash == null) auditHeadHash = AuditRepo.GENESIS_HASH;

        exec(c, "COMMIT");
        return DbResetOutcome.ok(mode, auditId, auditHeadHash, usersCount, devicesCount,
            survivingUsers, survivingDevices);
      } catch (SQLException | RuntimeException e) {
        exec(c, "ROLLBACK");
        throw e;
      }
    }
  }

  private static int countInTx(Connection c, String sql) throws SQLException {
    try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
      return rs.next() ? rs.getInt(1) : 0;
    }
  }

  private static Set<String> idsInTx(Connection c, String sql) throws SQLException {
    Set<String> out = new HashSet<>();
    try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
      while (rs.next()) out.add(rs.getString(1));
    }
    return out;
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

  private static String generateOneTimeSecret() {
    byte[] raw = new byte[18];
    RANDOM.nextBytes(raw);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
  }

  private static String resolveFloorInTx(Connection c, String buildingId, String floorId,
                                         Integer floorNumber) throws SQLException {
    if (floorId != null && !floorId.isBlank()) {
      String bld = scalar(c, "SELECT building_id FROM floors WHERE id=?", floorId);
      return buildingId.equals(bld) ? floorId : null;
    }
    if (floorNumber == null || floorNumber < 1 || floorNumber > 10) return null;
    try (PreparedStatement ps = c.prepareStatement(
        "SELECT id FROM floors WHERE building_id=? AND floor_number=?")) {
      ps.setString(1, buildingId);
      ps.setInt(2, floorNumber);
      try (ResultSet rs = ps.executeQuery()) {
        return rs.next() ? rs.getString(1) : null;
      }
    }
  }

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
