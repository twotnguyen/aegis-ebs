package aegis.server;

import aegis.persistence.AuditEvent;
import aegis.persistence.AuditRepo;
import aegis.persistence.Db;
import aegis.persistence.RoleGrantRepo;
import aegis.persistence.UserRepo;
import aegis.protocol.Envelope;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * TDD suite for additive EBSP/2.0 Admin Account Lifecycle commands:
 * ADMIN_USER_CREATE, ADMIN_USER_UPDATE_ROLE, ADMIN_USER_RESET_PASSWORD,
 * ADMIN_DEVICE_ENROLL (optional custom secret), ADMIN_DEVICE_ROTATE_SECRET,
 * plus WebBridgeServer REST forwarding and SHA-256 audit hash-chain integrity.
 */
class AdminAccountLifecycleTest {

  private Path tmp;
  private AegisServer server;
  private Db db;
  private HttpClient http;

  @BeforeEach
  void start() throws Exception {
    tmp = Files.createTempDirectory("aegis-admin-life");
    server = new AegisServer(ServerConfig.builder(tmp.resolve("aegis.db"),
            TestSupport.generateKeystore(tmp), "changeit")
        .tlsPort(0).wsPort(0).bridge(0).devicesPerZone(1).argon2(1, 4096, 1).build());
    server.start();
    db = new Db(server.config().dbFile());
    http = HttpClient.newHttpClient();
  }

  @AfterEach
  void stop() {
    if (server != null) server.close();
  }

  private TestTlsClient loginOp(String user, String pass) throws Exception {
    TestTlsClient c = new TestTlsClient(server.tlsPort(), true, true);
    c.request("HELLO", Json.obj().put("clientType", "OPERATOR"), 5000);
    Envelope auth = c.request("AUTH_OPERATOR", Json.obj().put("username", user).put("password", pass), 10000);
    assertTrue(auth.payload().path("ok").asBoolean(), auth.payload().toString());
    return c;
  }

  private Envelope tryLoginOp(String user, String pass) throws Exception {
    try (TestTlsClient c = new TestTlsClient(server.tlsPort(), true, true)) {
      c.request("HELLO", Json.obj().put("clientType", "OPERATOR"), 5000);
      return c.request("AUTH_OPERATOR", Json.obj().put("username", user).put("password", pass), 10000);
    }
  }

  private TestTlsClient loginDevice(String code, String secret) throws Exception {
    TestTlsClient c = new TestTlsClient(server.tlsPort(), true, true);
    c.request("HELLO", Json.obj().put("clientType", "DEVICE").put("deviceId", code), 5000);
    Envelope auth = c.request("AUTH_DEVICE", Json.obj().put("deviceCode", code).put("credential", secret), 10000);
    assertTrue(auth.payload().path("ok").asBoolean(), auth.payload().toString());
    return c;
  }

  private Envelope tryLoginDevice(String code, String secret) throws Exception {
    try (TestTlsClient c = new TestTlsClient(server.tlsPort(), true, true)) {
      c.request("HELLO", Json.obj().put("clientType", "DEVICE").put("deviceId", code), 5000);
      return c.request("AUTH_DEVICE", Json.obj().put("deviceCode", code).put("credential", secret), 10000);
    }
  }

  private HttpResponse<String> bridgePost(String path, String json, String bearer) throws Exception {
    HttpRequest.Builder b = HttpRequest.newBuilder(
            URI.create("http://127.0.0.1:" + server.bridgePort() + path))
        .header("Content-Type", "application/json")
        .header("Origin", "http://localhost:5173")
        .POST(HttpRequest.BodyPublishers.ofString(json));
    if (bearer != null) b.header("Authorization", "Bearer " + bearer);
    return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
  }

  @Test
  void userCreateEnforcesRbacValidationAutoGrantAndNeverLogsPassword() throws Exception {
    try (TestTlsClient admin = loginOp("admin", "admin-demo-secret");
         TestTlsClient secops = loginOp("secops", "secops-demo-secret")) {
      // Non-admin rejected
      Envelope forbidden = secops.request("ADMIN_USER_CREATE",
          Json.obj().put("username", "newop1").put("role", "EMPLOYEE"), 10000);
      assertFalse(forbidden.payload().path("ok").asBoolean());
      assertEquals("FORBIDDEN", forbidden.payload().path("code").asText());

      // Validation errors
      assertEquals("BAD_REQUEST", admin.request("ADMIN_USER_CREATE",
          Json.obj().put("username", "ab").put("role", "EMPLOYEE"), 10000).payload().path("code").asText());
      assertEquals("BAD_REQUEST", admin.request("ADMIN_USER_CREATE",
          Json.obj().put("username", "bad user!").put("role", "EMPLOYEE"), 10000).payload().path("code").asText());
      assertEquals("CONFLICT", admin.request("ADMIN_USER_CREATE",
          Json.obj().put("username", "secops").put("role", "EMPLOYEE"), 10000).payload().path("code").asText());
      assertEquals("BAD_REQUEST", admin.request("ADMIN_USER_CREATE",
          Json.obj().put("username", "devuser").put("role", "DEVICE"), 10000).payload().path("code").asText());
      assertEquals("BAD_REQUEST", admin.request("ADMIN_USER_CREATE",
          Json.obj().put("username", "shortpw").put("role", "EMPLOYEE").put("password", "1234567"), 10000)
          .payload().path("code").asText());
      assertEquals("BAD_REQUEST", admin.request("ADMIN_USER_CREATE",
          Json.obj().put("username", "fm_nofloor").put("role", "FLOOR_MANAGER").put("autoGrant", true), 10000)
          .payload().path("code").asText());

      // 1) Auto-generated password + autoGrant for FLOOR_MANAGER on floor 4
      Envelope fm = admin.request("ADMIN_USER_CREATE", Json.obj()
          .put("username", "fm.floor4")
          .put("role", "FLOOR_MANAGER")
          .put("autoGrant", true)
          .put("floorNumber", 4), 10000);
      assertTrue(fm.payload().path("ok").asBoolean(), fm.payload().toString());
      assertTrue(fm.payload().path("generated").asBoolean());
      String otp = fm.payload().path("oneTimePassword").asText();
      assertEquals(24, otp.length(), "generated password must be 18B Base64URL = 24 chars");
      assertEquals("fm.floor4", fm.payload().path("user").path("username").asText());
      assertEquals("FLOOR_MANAGER", fm.payload().path("user").path("role").asText());
      assertTrue(fm.payload().path("user").path("enabled").asBoolean());
      assertFalse(fm.payload().path("user").path("createdAt").asText().isBlank());
      assertFalse(fm.payload().path("grant").path("grantId").asText().isBlank());
      assertFalse(fm.payload().path("auditId").asText().isBlank());

      // Can authenticate with generated password and publish on floor 4 (forbidden on floor 5)
      try (TestTlsClient fmClient = loginOp("fm.floor4", otp)) {
        Envelope okF4 = fmClient.request("ALERT_PUBLISH", Json.obj()
            .put("requestId", "req-uc-f4").put("floorNumber", 4)
            .put("category", "FIRE").put("priority", "WARNING")
            .put("title", "F4 drill").put("instruction", "SIMULATION"), 10000);
        assertTrue(okF4.payload().path("ok").asBoolean(), okF4.payload().toString());
        Envelope denyF5 = fmClient.request("ALERT_PUBLISH", Json.obj()
            .put("requestId", "req-uc-f5").put("floorNumber", 5)
            .put("category", "FIRE").put("priority", "WARNING")
            .put("title", "F5 drill").put("instruction", "SIMULATION"), 10000);
        assertEquals("FORBIDDEN", denyF5.payload().path("code").asText());
      }

      // 2) Custom password + autoGrant for SECURITY_OPERATOR
      String customPw = "MyCustom-SecOps-Pass!99";
      Envelope so = admin.request("ADMIN_USER_CREATE", Json.obj()
          .put("username", "secops2")
          .put("role", "SECURITY_OPERATOR")
          .put("password", customPw)
          .put("autoGrant", true), 10000);
      assertTrue(so.payload().path("ok").asBoolean(), so.payload().toString());
      assertFalse(so.payload().path("generated").asBoolean());
      assertFalse(so.payload().has("oneTimePassword"), "custom password must not echo oneTimePassword");
      assertTrue(so.payload().path("grant").path("floorId").isNull());
      try (TestTlsClient soClient = loginOp("secops2", customPw)) {
        Envelope okWide = soClient.request("ALERT_PUBLISH", Json.obj()
            .put("requestId", "req-uc-wide")
            .put("category", "FIRE").put("priority", "INFO")
            .put("title", "Building notice").put("instruction", "SIMULATION"), 10000);
        assertTrue(okWide.payload().path("ok").asBoolean(), okWide.payload().toString());
      }

      // 3) EMPLOYEE ignores autoGrant
      Envelope emp = admin.request("ADMIN_USER_CREATE", Json.obj()
          .put("username", "emp_new")
          .put("role", "EMPLOYEE")
          .put("password", "EmployeePass123!")
          .put("autoGrant", true), 10000);
      assertTrue(emp.payload().path("ok").asBoolean(), emp.payload().toString());
      assertFalse(emp.payload().has("grant"));

      // Verify audit events contain NO plaintext passwords and hash chain is intact
      AuditRepo auditRepo = new AuditRepo(db);
      List<AuditEvent> events = auditRepo.recent(200);
      List<AuditEvent> created = events.stream().filter(e -> "USER_CREATED".equals(e.action())).toList();
      assertEquals(3, created.size());
      for (AuditEvent ev : created) {
        String raw = ev.payloadJson() == null ? "" : ev.payloadJson();
        assertFalse(raw.contains(otp), "audit must never contain generated password");
        assertFalse(raw.contains(customPw), "audit must never contain custom password");
        assertFalse(raw.contains("EmployeePass123!"), "audit must never contain password");
        assertFalse(raw.contains("$argon2"), "audit must never contain password hash");
      }
      assertTrue(server.verifyAuditChain().valid(), "audit hash chain must stay valid");
    }
  }

  @Test
  void userUpdateRoleClearsIncompatibleGrantsKicksSessionsAndRefusesSelfChange() throws Exception {
    RoleGrantRepo grantRepo = new RoleGrantRepo(db);
    UserRepo userRepo = new UserRepo(db);

    try (TestTlsClient admin = loginOp("admin", "admin-demo-secret");
         TestTlsClient secops = loginOp("secops", "secops-demo-secret")) {
      // Non-admin forbidden
      assertEquals("FORBIDDEN", secops.request("ADMIN_USER_UPDATE_ROLE",
          Json.obj().put("username", "floor7").put("role", "EMPLOYEE"), 10000).payload().path("code").asText());

      // Self role change refused
      assertEquals("BAD_REQUEST", admin.request("ADMIN_USER_UPDATE_ROLE",
          Json.obj().put("username", "admin").put("role", "EMPLOYEE"), 10000).payload().path("code").asText());

      // Unknown user -> NOT_FOUND
      assertEquals("NOT_FOUND", admin.request("ADMIN_USER_UPDATE_ROLE",
          Json.obj().put("username", "ghost_user").put("role", "EMPLOYEE"), 10000).payload().path("code").asText());

      // Reject DEVICE role
      assertEquals("BAD_REQUEST", admin.request("ADMIN_USER_UPDATE_ROLE",
          Json.obj().put("username", "secops").put("role", "DEVICE"), 10000).payload().path("code").asText());

      // Change secops (has building grant) -> FLOOR_MANAGER with floorNumber=6
      Envelope toFm = admin.request("ADMIN_USER_UPDATE_ROLE", Json.obj()
          .put("username", "secops")
          .put("role", "FLOOR_MANAGER")
          .put("autoGrant", true)
          .put("floorNumber", 6), 10000);
      assertTrue(toFm.payload().path("ok").asBoolean(), toFm.payload().toString());
      assertEquals("SECURITY_OPERATOR", toFm.payload().path("oldRole").asText());
      assertEquals("FLOOR_MANAGER", toFm.payload().path("user").path("role").asText());
      assertTrue(toFm.payload().path("clearedGrants").asInt() >= 1,
          "building grant must be cleared on change to FLOOR_MANAGER");
      assertFalse(toFm.payload().path("grant").path("grantId").asText().isBlank());

      // Existing secops session must be disconnected immediately so privileges drop
      secops.awaitClosed(5000);
      assertTrue(secops.isClosed());

      // Verify only floor-scoped grant exists now
      String secopsId = userRepo.findByUsername("secops").orElseThrow().id();
      var grantsAfterFm = grantRepo.findByUser(secopsId);
      assertEquals(1, grantsAfterFm.size());
      assertTrue(grantsAfterFm.get(0).floorId() != null);

      // Demote secops -> EMPLOYEE: clears all grants and closes active session
      try (TestTlsClient secopsAsFm = loginOp("secops", "secops-demo-secret")) {
        Envelope toEmp = admin.request("ADMIN_USER_UPDATE_ROLE", Json.obj()
            .put("username", "secops").put("role", "EMPLOYEE"), 10000);
        assertTrue(toEmp.payload().path("ok").asBoolean(), toEmp.payload().toString());
        assertEquals("FLOOR_MANAGER", toEmp.payload().path("oldRole").asText());
        assertEquals(1, toEmp.payload().path("clearedGrants").asInt());
        secopsAsFm.awaitClosed(5000);
        assertTrue(secopsAsFm.isClosed());
      }
      assertTrue(grantRepo.findByUser(secopsId).isEmpty(), "EMPLOYEE must have 0 grants");

      // Promote floor7 -> SECURITY_OPERATOR with autoGrant=true: clears floor grant, adds building grant
      String floor7Id = userRepo.findByUsername("floor7").orElseThrow().id();
      Envelope toSecOps = admin.request("ADMIN_USER_UPDATE_ROLE", Json.obj()
          .put("userId", floor7Id)
          .put("role", "SECURITY_OPERATOR")
          .put("autoGrant", true), 10000);
      assertTrue(toSecOps.payload().path("ok").asBoolean(), toSecOps.payload().toString());
      assertTrue(toSecOps.payload().path("clearedGrants").asInt() >= 1);
      assertTrue(toSecOps.payload().path("grant").path("floorId").isNull());
      var f7Grants = grantRepo.findByUser(floor7Id);
      assertEquals(1, f7Grants.size());
      assertEquals(null, f7Grants.get(0).floorId());

      assertTrue(server.verifyAuditChain().valid());
    }
  }

  @Test
  void userResetPasswordKicksOthersImmediatelyAndDelaysSelfDisconnect() throws Exception {
    try (TestTlsClient admin = loginOp("admin", "admin-demo-secret");
         TestTlsClient floor7 = loginOp("floor7", "floor7-demo-secret")) {
      // Non-admin rejected
      assertEquals("FORBIDDEN", floor7.request("ADMIN_USER_RESET_PASSWORD",
          Json.obj().put("username", "secops"), 10000).payload().path("code").asText());

      // Too short custom password rejected
      assertEquals("BAD_REQUEST", admin.request("ADMIN_USER_RESET_PASSWORD",
          Json.obj().put("username", "floor7").put("password", "short"), 10000).payload().path("code").asText());

      // Reset floor7 with auto-generated secret
      Envelope resetGen = admin.request("ADMIN_USER_RESET_PASSWORD",
          Json.obj().put("username", "floor7"), 10000);
      assertTrue(resetGen.payload().path("ok").asBoolean(), resetGen.payload().toString());
      assertTrue(resetGen.payload().path("generated").asBoolean());
      String newGenPw = resetGen.payload().path("oneTimePassword").asText();
      assertEquals(24, newGenPw.length());

      // Active floor7 session kicked immediately
      floor7.awaitClosed(5000);
      assertTrue(floor7.isClosed());

      // Old password fails, new generated password works
      assertFalse(tryLoginOp("floor7", "floor7-demo-secret").payload().path("ok").asBoolean());
      assertTrue(tryLoginOp("floor7", newGenPw).payload().path("ok").asBoolean());

      // Reset floor7 with custom password -> generated=false, no oneTimePassword
      String customPw = "Floor7-NewPass-2026";
      Envelope resetCustom = admin.request("ADMIN_USER_RESET_PASSWORD",
          Json.obj().put("username", "floor7").put("password", customPw), 10000);
      assertTrue(resetCustom.payload().path("ok").asBoolean(), resetCustom.payload().toString());
      assertFalse(resetCustom.payload().path("generated").asBoolean());
      assertFalse(resetCustom.payload().has("oneTimePassword"));
      assertTrue(tryLoginOp("floor7", customPw).payload().path("ok").asBoolean());

      // Self-reset: admin receives COMMAND_RESULT BEFORE disconnect, then gets kicked (~150ms)
      String newAdminPw = "Admin-Rotated-2026!";
      Envelope selfReset = admin.request("ADMIN_USER_RESET_PASSWORD",
          Json.obj().put("username", "admin").put("password", newAdminPw), 10000);
      assertTrue(selfReset.payload().path("ok").asBoolean(), selfReset.payload().toString());
      assertFalse(selfReset.payload().path("generated").asBoolean());
      admin.awaitClosed(5000);
      assertTrue(admin.isClosed(), "self password reset must close caller session after delivering reply");

      // Old admin password rejected, new password works
      assertFalse(tryLoginOp("admin", "admin-demo-secret").payload().path("ok").asBoolean());
      assertTrue(tryLoginOp("admin", newAdminPw).payload().path("ok").asBoolean());

      // Audit contains NO plaintext password
      AuditRepo auditRepo = new AuditRepo(db);
      for (AuditEvent ev : auditRepo.recent(200)) {
        if ("USER_PASSWORD_RESET".equals(ev.action())) {
          String raw = ev.payloadJson() == null ? "" : ev.payloadJson();
          assertFalse(raw.contains(newGenPw));
          assertFalse(raw.contains(customPw));
          assertFalse(raw.contains(newAdminPw));
        }
      }
      assertTrue(server.verifyAuditChain().valid());
    }
  }

  @Test
  void deviceEnrollCustomSecretAndRotateSecretKickActiveDevice() throws Exception {
    try (TestTlsClient admin = loginOp("admin", "admin-demo-secret");
         TestTlsClient secops = loginOp("secops", "secops-demo-secret")) {
      // Short custom secret on enroll rejected
      assertEquals("BAD_REQUEST", admin.request("ADMIN_DEVICE_ENROLL", Json.obj()
          .put("deviceCode", "DEV-A-F05-A-88").put("floorNumber", 5).put("zoneCode", "A")
          .put("secret", "short"), 10000).payload().path("code").asText());

      // Custom secret on enroll
      String initSecret = "Custom-Beacon-Secret-01";
      Envelope enrolled = admin.request("ADMIN_DEVICE_ENROLL", Json.obj()
          .put("deviceCode", "DEV-A-F05-A-88").put("floorNumber", 5).put("zoneCode", "A")
          .put("secret", initSecret), 10000);
      assertTrue(enrolled.payload().path("ok").asBoolean(), enrolled.payload().toString());
      assertFalse(enrolled.payload().path("generated").asBoolean());
      assertFalse(enrolled.payload().has("oneTimeSecret"));

      // Non-admin rotate forbidden
      assertEquals("FORBIDDEN", secops.request("ADMIN_DEVICE_ROTATE_SECRET",
          Json.obj().put("deviceCode", "DEV-A-F05-A-88"), 10000).payload().path("code").asText());

      // Unknown device rotate -> NOT_FOUND
      assertEquals("NOT_FOUND", admin.request("ADMIN_DEVICE_ROTATE_SECRET",
          Json.obj().put("deviceCode", "DEV-UNKNOWN-99"), 10000).payload().path("code").asText());

      // Connect device with initial custom secret, then rotate with auto-generated secret
      try (TestTlsClient dev = loginDevice("DEV-A-F05-A-88", initSecret)) {
        Envelope rot = admin.request("ADMIN_DEVICE_ROTATE_SECRET",
            Json.obj().put("deviceCode", "DEV-A-F05-A-88"), 10000);
        assertTrue(rot.payload().path("ok").asBoolean(), rot.payload().toString());
        assertTrue(rot.payload().path("generated").asBoolean());
        String nextSecret = rot.payload().path("oneTimeSecret").asText();
        assertEquals(24, nextSecret.length());

        // Active device session must disconnect immediately
        dev.awaitClosed(5000);
        assertTrue(dev.isClosed());

        // Old secret fails, new secret works
        assertFalse(tryLoginDevice("DEV-A-F05-A-88", initSecret).payload().path("ok").asBoolean());
        assertTrue(tryLoginDevice("DEV-A-F05-A-88", nextSecret).payload().path("ok").asBoolean());

        // Rotate again with custom secret
        String finalSecret = "Rotated-Custom-Secret-99";
        Envelope rot2 = admin.request("ADMIN_DEVICE_ROTATE_SECRET",
            Json.obj().put("deviceCode", "DEV-A-F05-A-88").put("secret", finalSecret), 10000);
        assertTrue(rot2.payload().path("ok").asBoolean(), rot2.payload().toString());
        assertFalse(rot2.payload().path("generated").asBoolean());
        assertFalse(rot2.payload().has("oneTimeSecret"));
        assertTrue(tryLoginDevice("DEV-A-F05-A-88", finalSecret).payload().path("ok").asBoolean());

        // Audit never logs any secret
        AuditRepo auditRepo = new AuditRepo(db);
        for (AuditEvent ev : auditRepo.recent(200)) {
          String raw = ev.payloadJson() == null ? "" : ev.payloadJson();
          assertFalse(raw.contains(initSecret));
          assertFalse(raw.contains(nextSecret));
          assertFalse(raw.contains(finalSecret));
        }
        assertTrue(server.verifyAuditChain().valid());
      }
    }
  }

  @Test
  void webBridgeForwardsAllNewAdminAccountLifecycleEndpoints() throws Exception {
    HttpResponse<String> login = bridgePost("/api/admin/login",
        Json.write(Json.obj().put("username", "admin").put("password", "admin-demo-secret")), null);
    assertEquals(200, login.statusCode(), login.body());
    String token = Json.MAPPER.readTree(login.body()).path("token").asText();

    // Create user via REST
    HttpResponse<String> created = bridgePost("/api/admin/users/create",
        Json.write(Json.obj().put("username", "rest_op1").put("role", "FLOOR_MANAGER")
            .put("autoGrant", true).put("floorNumber", 2)), token);
    assertEquals(200, created.statusCode(), created.body());
    JsonNode cj = Json.MAPPER.readTree(created.body());
    assertTrue(cj.path("ok").asBoolean());
    assertTrue(cj.path("generated").asBoolean());
    assertEquals(24, cj.path("oneTimePassword").asText().length());

    // Update role via REST
    HttpResponse<String> roleUpd = bridgePost("/api/admin/users/role",
        Json.write(Json.obj().put("username", "rest_op1").put("role", "SECURITY_OPERATOR")
            .put("autoGrant", true)), token);
    assertEquals(200, roleUpd.statusCode(), roleUpd.body());
    assertEquals("SECURITY_OPERATOR", Json.MAPPER.readTree(roleUpd.body()).path("user").path("role").asText());

    // Reset password via REST
    HttpResponse<String> pwReset = bridgePost("/api/admin/users/reset-password",
        Json.write(Json.obj().put("username", "rest_op1").put("password", "RestResetPass!99")), token);
    assertEquals(200, pwReset.statusCode(), pwReset.body());
    assertFalse(Json.MAPPER.readTree(pwReset.body()).path("generated").asBoolean());
    assertTrue(tryLoginOp("rest_op1", "RestResetPass!99").payload().path("ok").asBoolean());

    // Enroll device with custom secret via REST
    HttpResponse<String> enroll = bridgePost("/api/admin/devices/enroll",
        Json.write(Json.obj().put("deviceCode", "DEV-A-F02-A-91").put("floorNumber", 2)
            .put("zoneCode", "A").put("secret", "RestEnrollSecret!1")), token);
    assertEquals(200, enroll.statusCode(), enroll.body());
    assertFalse(Json.MAPPER.readTree(enroll.body()).path("generated").asBoolean());
    assertFalse(Json.MAPPER.readTree(enroll.body()).has("oneTimeSecret"));
    assertTrue(tryLoginDevice("DEV-A-F02-A-91", "RestEnrollSecret!1").payload().path("ok").asBoolean());

    // Rotate device secret via REST
    HttpResponse<String> rot = bridgePost("/api/admin/devices/rotate-secret",
        Json.write(Json.obj().put("deviceCode", "DEV-A-F02-A-91")), token);
    assertEquals(200, rot.statusCode(), rot.body());
    JsonNode rj = Json.MAPPER.readTree(rot.body());
    assertTrue(rj.path("generated").asBoolean());
    assertEquals(24, rj.path("oneTimeSecret").asText().length());
    assertTrue(tryLoginDevice("DEV-A-F02-A-91", rj.path("oneTimeSecret").asText()).payload().path("ok").asBoolean());
  }
}
