package aegis.client;

import aegis.server.AegisServer;
import aegis.server.ServerConfig;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * TDD suite for Step 1.3: headless OperatorSession powering JavaFX OperatorApp
 * over a single EBSP/2.0 TLS port (works identically from Laptop 2 over LAN).
 */
class OperatorSessionTest {

  private Path tmp;
  private Path truststore;
  private AegisServer server;

  @BeforeEach
  void start() throws Exception {
    tmp = Files.createTempDirectory("aegis-op-sess");
    TestUtil.TlsPair tls = TestUtil.generateTls(tmp);
    truststore = tls.truststore();
    server = new AegisServer(ServerConfig.builder(tmp.resolve("aegis.db"), tls.keystore(), tls.password())
        .tlsPort(0).wsPort(0).devicesPerZone(1).argon2(1, 4096, 1).build());
    server.start();
  }

  @AfterEach
  void stop() {
    if (server != null) server.close();
  }

  @Test
  void operatorSessionDrivesTemplatesPublishUpdateStatusAllClearAndFullAdminOverTls() throws Exception {
    try (OperatorSession op = OperatorSession.connect("127.0.0.1", server.tlsPort(),
        truststore, "changeit", "admin", "admin-demo-secret")) {
      assertEquals("SYSTEM_ADMIN", op.role());

      JsonNode tpls = op.listTemplates();
      assertTrue(tpls.path("ok").asBoolean());
      assertTrue(tpls.path("templates").size() >= 8);
      assertEquals(40, tpls.path("zones").size());

      JsonNode pubPayload = OperatorSession.buildPublishPayload(5, "A", "POWER_OUTAGE", "WARNING",
          "Cup dien tang 5", "Luu cong viec", true, null);
      assertFalse(pubPayload.has("urgency"), "publish must omit urgency so server CapXml applies priority default");
      assertFalse(pubPayload.has("severity"), "publish must omit severity so server CapXml applies priority default");

      JsonNode pub = op.publish(5, "A", "POWER_OUTAGE", "WARNING",
          "Cup dien tang 5", "Luu cong viec", true, null);
      assertTrue(pub.path("ok").asBoolean(), pub.toString());
      String alertId = pub.path("alertId").asText();

      JsonNode upd = op.update(alertId, "Cup dien tang 5 (cap nhat)", "Co dien sau 10 phut");
      assertTrue(upd.path("ok").asBoolean());
      assertEquals(2, upd.path("revision").asInt());

      JsonNode st = op.alertStatus(alertId);
      assertTrue(st.path("ok").asBoolean());
      assertEquals(1, st.path("targeted").asInt());
      assertEquals(1, st.path("unconfirmed").size());

      JsonNode snap = op.statusSnapshot();
      assertTrue(snap.path("activeAlerts").isArray());
      assertTrue(snap.path("sosReports").isArray());

      JsonNode ac = op.allClear(alertId, 5, "A", true, "Power restored");
      assertTrue(ac.path("ok").asBoolean(), ac.toString());
      assertEquals(alertId, ac.path("cancelledAlertId").asText());
      assertFalse(ac.path("allClearAlertId").asText().isBlank());

      // Full Admin over the same single TLS session
      assertTrue(op.adminOverview().path("ok").asBoolean());
      assertTrue(op.adminUsers().path("users").size() >= 4);
      assertTrue(op.adminDevices(false).path("devices").size() >= 40);
      assertTrue(op.adminAudit(20, null, null).path("audit").size() >= 1);

      JsonNode enrolled = op.enrollDevice("DEV-A-F05-D-88", 5, "D");
      assertTrue(enrolled.path("ok").asBoolean(), enrolled.toString());
      assertTrue(enrolled.path("oneTimeSecret").asText().length() >= 16);

      assertTrue(op.toggleDevice("DEV-A-F05-D-88", false).path("ok").asBoolean());
      assertTrue(op.toggleUser("floor7", false).path("ok").asBoolean());
      assertTrue(op.toggleUser("floor7", true).path("ok").asBoolean());
    }
  }

  @Test
  void floorManagerEnforcedOnOperatorSessionOverTls() throws Exception {
    try (OperatorSession f7 = OperatorSession.connect("127.0.0.1", server.tlsPort(),
        truststore, "changeit", "floor7", "floor7-demo-secret")) {
      assertEquals("FLOOR_MANAGER", f7.role());
      JsonNode denied = f7.publish(5, "A", "FIRE", "CRITICAL", "Out of scope", "No", true, null);
      assertFalse(denied.path("ok").asBoolean());
      assertEquals("FORBIDDEN", denied.path("code").asText());
      JsonNode adminDenied = f7.adminUsers();
      assertFalse(adminDenied.path("ok").asBoolean());
      assertEquals("FORBIDDEN", adminDenied.path("code").asText());
    }
  }

  @Test
  void disconnectListenerFiresPromptlyWhenServerDropsConnection() throws Exception {
    java.util.concurrent.CountDownLatch disconnected = new java.util.concurrent.CountDownLatch(1);
    java.util.concurrent.atomic.AtomicReference<String> reasonRef = new java.util.concurrent.atomic.AtomicReference<>();
    try (OperatorSession op = OperatorSession.connect("127.0.0.1", server.tlsPort(),
        truststore, "changeit", "admin", "admin-demo-secret")) {
      op.setDisconnectListener((reason, cause) -> {
        reasonRef.set(reason);
        disconnected.countDown();
      });
      assertTrue(op.isOpen());
      server.close();
      server = null;
      assertTrue(disconnected.await(5, java.util.concurrent.TimeUnit.SECONDS),
          "disconnect listener must fire immediately when server closes socket");
      assertFalse(op.isOpen());
      assertFalse(reasonRef.get() == null || reasonRef.get().isBlank());
    }
  }

  @Test
  void voluntaryCloseDoesNotFireUnexpectedDisconnectListener() throws Exception {
    java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
    OperatorSession op = OperatorSession.connect("127.0.0.1", server.tlsPort(),
        truststore, "changeit", "admin", "admin-demo-secret");
    op.setDisconnectListener((reason, cause) -> calls.incrementAndGet());
    op.close();
    Thread.sleep(150);
    assertFalse(op.isOpen());
    assertEquals(0, calls.get(), "voluntary close() must not trigger unexpected disconnect callback");
  }

  @Test
  void adminDevicesDefaultLimitStaysWithinFrameBudgetAndCustomLimitOverloadWorks() throws Exception {
    assertTrue(OperatorSession.DEFAULT_ADMIN_DEVICES_LIMIT > 0
            && OperatorSession.DEFAULT_ADMIN_DEVICES_LIMIT <= 200,
        "default adminDevices limit must be <= 200 to stay inside 64 KiB EBSP frame budget");

    java.util.List<JsonNode> seenQueries = new java.util.concurrent.CopyOnWriteArrayList<>();
    TestUtil.TlsPair tls = TestUtil.generateTls(tmp.resolve("mock-tls"));
    javax.net.ssl.SSLContext serverCtx = TlsSupport.serverContext(tls.keystore(), tls.password());
    try (TestServer mock = new TestServer((idx, s) -> {
      aegis.protocol.Envelope hello = s.read();
      com.fasterxml.jackson.databind.node.ObjectNode sh = TestServer.MAPPER.createObjectNode()
          .put("version", aegis.protocol.Protocol.VERSION)
          .put("serverId", "MOCK-BLD")
          .put("heartbeatIntervalMs", 10_000);
      sh.putArray("supportedVersions").add(aegis.protocol.Protocol.VERSION);
      s.write("SERVER_HELLO", hello.messageId(), sh);

      aegis.protocol.Envelope auth = s.read();
      s.write("AUTH_RESULT", auth.messageId(), TestServer.MAPPER.createObjectNode()
          .put("ok", true).put("userId", "u-admin").put("role", "SYSTEM_ADMIN")
          .put("heartbeatIntervalMs", 10_000));

      while (!s.socket.isClosed()) {
        aegis.protocol.Envelope req = s.read();
        if ("ADMIN_QUERY".equals(req.type())) {
          seenQueries.add(req.payload());
          com.fasterxml.jackson.databind.node.ObjectNode reply = TestServer.MAPPER.createObjectNode()
              .put("ok", true).put("truncated", false).put("totalCount", 0).put("returnedCount", 0);
          reply.putArray("devices");
          s.write("COMMAND_RESULT", req.messageId(), reply);
        }
      }
    }, serverCtx);
         OperatorSession op = OperatorSession.connect("127.0.0.1", mock.port(),
             tls.truststore(), tls.password(), "admin", "secret")) {

      assertTrue(op.adminDevices(false).path("ok").asBoolean());
      assertTrue(op.adminDevices(true, 42).path("ok").asBoolean());
    }

    assertEquals(2, seenQueries.size());
    JsonNode defaultQ = seenQueries.get(0);
    assertEquals("DEVICES", defaultQ.path("kind").asText());
    assertFalse(defaultQ.path("onlyEnabled").asBoolean());
    int defaultLimit = defaultQ.path("limit").asInt();
    assertTrue(defaultLimit > 0 && defaultLimit <= 200,
        "1-arg adminDevices(false) requested unsafe limit=" + defaultLimit);
    assertEquals(OperatorSession.DEFAULT_ADMIN_DEVICES_LIMIT, defaultLimit);

    JsonNode customQ = seenQueries.get(1);
    assertEquals("DEVICES", customQ.path("kind").asText());
    assertTrue(customQ.path("onlyEnabled").asBoolean());
    assertEquals(42, customQ.path("limit").asInt());

    // Also verify real server honors custom limit
    try (OperatorSession real = OperatorSession.connect("127.0.0.1", server.tlsPort(),
        truststore, "changeit", "admin", "admin-demo-secret")) {
      JsonNode limited = real.adminDevices(false, 10);
      assertTrue(limited.path("ok").asBoolean(), limited.toString());
      assertEquals(10, limited.path("devices").size());
    }
  }

  @Test
  void adminDevicesOverloadForwardsOptionalQueryAndFloorNumberOverTls() throws Exception {
    java.util.List<JsonNode> seenQueries = new java.util.concurrent.CopyOnWriteArrayList<>();
    TestUtil.TlsPair tls = TestUtil.generateTls(tmp.resolve("mock-filter-tls"));
    javax.net.ssl.SSLContext serverCtx = TlsSupport.serverContext(tls.keystore(), tls.password());
    try (TestServer mock = new TestServer((idx, s) -> {
      aegis.protocol.Envelope hello = s.read();
      com.fasterxml.jackson.databind.node.ObjectNode sh = TestServer.MAPPER.createObjectNode()
          .put("version", aegis.protocol.Protocol.VERSION)
          .put("serverId", "MOCK-BLD")
          .put("heartbeatIntervalMs", 10_000);
      sh.putArray("supportedVersions").add(aegis.protocol.Protocol.VERSION);
      s.write("SERVER_HELLO", hello.messageId(), sh);

      aegis.protocol.Envelope auth = s.read();
      s.write("AUTH_RESULT", auth.messageId(), TestServer.MAPPER.createObjectNode()
          .put("ok", true).put("userId", "u-admin").put("role", "SYSTEM_ADMIN")
          .put("heartbeatIntervalMs", 10_000));

      while (!s.socket.isClosed()) {
        aegis.protocol.Envelope req = s.read();
        if ("ADMIN_QUERY".equals(req.type())) {
          seenQueries.add(req.payload());
          com.fasterxml.jackson.databind.node.ObjectNode reply = TestServer.MAPPER.createObjectNode()
              .put("ok", true).put("truncated", false).put("totalCount", 0).put("returnedCount", 0);
          reply.putArray("devices");
          s.write("COMMAND_RESULT", req.messageId(), reply);
        }
      }
    }, serverCtx);
         OperatorSession op = OperatorSession.connect("127.0.0.1", mock.port(),
             tls.truststore(), tls.password(), "admin", "secret")) {

      assertTrue(op.adminDevices(false, 150, "WIN-QA", 5).path("ok").asBoolean());
      assertTrue(op.adminDevices(true, 50, "  F05-A  ", null).path("ok").asBoolean());
      assertTrue(op.adminDevices(false, 100, "   ", 10).path("ok").asBoolean());
      assertTrue(op.adminDevices(false).path("ok").asBoolean());
    }

    assertEquals(4, seenQueries.size());

    JsonNode q1 = seenQueries.get(0);
    assertEquals("DEVICES", q1.path("kind").asText());
    assertFalse(q1.path("onlyEnabled").asBoolean());
    assertEquals(150, q1.path("limit").asInt());
    assertEquals("WIN-QA", q1.path("query").asText());
    assertEquals(5, q1.path("floorNumber").asInt());

    JsonNode q2 = seenQueries.get(1);
    assertTrue(q2.path("onlyEnabled").asBoolean());
    assertEquals(50, q2.path("limit").asInt());
    assertEquals("F05-A", q2.path("query").asText());
    assertFalse(q2.has("floorNumber"), "null floorNumber must be omitted");

    JsonNode q3 = seenQueries.get(2);
    assertFalse(q3.has("query"), "blank query must be omitted");
    assertEquals(10, q3.path("floorNumber").asInt());

    JsonNode q4 = seenQueries.get(3);
    assertFalse(q4.has("query"), "1-arg overload must omit query");
    assertFalse(q4.has("floorNumber"), "1-arg overload must omit floorNumber");
    assertEquals(OperatorSession.DEFAULT_ADMIN_DEVICES_LIMIT, q4.path("limit").asInt());
  }

  @Test
  void adminAccountLifecycleMethodsSendExpectedWirePayloads() throws Exception {
    java.util.List<aegis.protocol.Envelope> seen = new java.util.concurrent.CopyOnWriteArrayList<>();
    TestUtil.TlsPair tls = TestUtil.generateTls(tmp.resolve("mock-lifecycle-tls"));
    javax.net.ssl.SSLContext serverCtx = TlsSupport.serverContext(tls.keystore(), tls.password());
    try (TestServer mock = new TestServer((idx, s) -> {
      aegis.protocol.Envelope hello = s.read();
      com.fasterxml.jackson.databind.node.ObjectNode sh = TestServer.MAPPER.createObjectNode()
          .put("version", aegis.protocol.Protocol.VERSION)
          .put("serverId", "MOCK-BLD")
          .put("heartbeatIntervalMs", 10_000);
      sh.putArray("supportedVersions").add(aegis.protocol.Protocol.VERSION);
      s.write("SERVER_HELLO", hello.messageId(), sh);

      aegis.protocol.Envelope auth = s.read();
      s.write("AUTH_RESULT", auth.messageId(), TestServer.MAPPER.createObjectNode()
          .put("ok", true).put("userId", "u-admin").put("role", "SYSTEM_ADMIN")
          .put("heartbeatIntervalMs", 10_000));

      while (!s.socket.isClosed()) {
        aegis.protocol.Envelope req = s.read();
        seen.add(req);
        s.write("COMMAND_RESULT", req.messageId(), TestServer.MAPPER.createObjectNode()
            .put("ok", true).put("echoType", req.type()));
      }
    }, serverCtx);
         OperatorSession op = OperatorSession.connect("127.0.0.1", mock.port(),
             tls.truststore(), tls.password(), "admin", "secret")) {

      assertTrue(op.createUser("  fm_wire  ", "FLOOR_MANAGER", null, true, 4).path("ok").asBoolean());
      assertTrue(op.createUser("so_wire", "SECURITY_OPERATOR", "CustomPass!23", true, null).path("ok").asBoolean());
      assertTrue(op.createUser("emp_wire", "EMPLOYEE", "   ", false, null).path("ok").asBoolean());
      assertTrue(op.updateUserRole("fm_wire", "SECURITY_OPERATOR", true, null).path("ok").asBoolean());
      assertTrue(op.updateUserRole("uid-123", "FLOOR_MANAGER", true, 6).path("ok").asBoolean());
      assertTrue(op.resetUserPassword("fm_wire", null).path("ok").asBoolean());
      assertTrue(op.resetUserPassword("fm_wire", "ResetPass!99").path("ok").asBoolean());
      assertTrue(op.enrollDevice("DEV-A-F05-A-90", 5, "A").path("ok").asBoolean());
      assertTrue(op.enrollDevice("DEV-A-F05-A-91", 5, "A", "CustomDevSecret!1").path("ok").asBoolean());
      assertTrue(op.enrollDevice("DEV-A-F05-A-92", 5, "A", "   ").path("ok").asBoolean());
      assertTrue(op.rotateDeviceSecret("DEV-A-F05-A-91", null).path("ok").asBoolean());
      assertTrue(op.rotateDeviceSecret("DEV-A-F05-A-91", "RotatedSecret!88").path("ok").asBoolean());
    }

    assertEquals(12, seen.size());

    // 1. createUser (auto-gen + floor 4)
    assertEquals("ADMIN_USER_CREATE", seen.get(0).type());
    JsonNode p0 = seen.get(0).payload();
    assertEquals("fm_wire", p0.path("username").asText());
    assertEquals("FLOOR_MANAGER", p0.path("role").asText());
    assertTrue(p0.path("autoGrant").asBoolean());
    assertEquals(4, p0.path("floorNumber").asInt());
    assertFalse(p0.has("password"), "null password must be omitted");

    // 2. createUser (custom password + no floor)
    assertEquals("ADMIN_USER_CREATE", seen.get(1).type());
    JsonNode p1 = seen.get(1).payload();
    assertEquals("so_wire", p1.path("username").asText());
    assertEquals("SECURITY_OPERATOR", p1.path("role").asText());
    assertEquals("CustomPass!23", p1.path("password").asText());
    assertTrue(p1.path("autoGrant").asBoolean());
    assertFalse(p1.has("floorNumber"), "null floorNumber must be omitted");

    // 3. createUser (blank password omitted)
    assertEquals("ADMIN_USER_CREATE", seen.get(2).type());
    assertFalse(seen.get(2).payload().has("password"), "blank password must be omitted");
    assertFalse(seen.get(2).payload().path("autoGrant").asBoolean());

    // 4. updateUserRole (building-wide)
    assertEquals("ADMIN_USER_UPDATE_ROLE", seen.get(3).type());
    JsonNode p3 = seen.get(3).payload();
    assertEquals("fm_wire", p3.path("username").asText());
    assertEquals("SECURITY_OPERATOR", p3.path("role").asText());
    assertTrue(p3.path("autoGrant").asBoolean());
    assertFalse(p3.has("floorNumber"));

    // 5. updateUserRole (by userId + floor 6)
    assertEquals("ADMIN_USER_UPDATE_ROLE", seen.get(4).type());
    JsonNode p4 = seen.get(4).payload();
    assertEquals("uid-123", p4.path("username").asText());
    assertEquals("FLOOR_MANAGER", p4.path("role").asText());
    assertTrue(p4.path("autoGrant").asBoolean());
    assertEquals(6, p4.path("floorNumber").asInt());

    // 6. resetUserPassword (auto-gen)
    assertEquals("ADMIN_USER_RESET_PASSWORD", seen.get(5).type());
    assertEquals("fm_wire", seen.get(5).payload().path("username").asText());
    assertFalse(seen.get(5).payload().has("password"));

    // 7. resetUserPassword (custom)
    assertEquals("ADMIN_USER_RESET_PASSWORD", seen.get(6).type());
    assertEquals("fm_wire", seen.get(6).payload().path("username").asText());
    assertEquals("ResetPass!99", seen.get(6).payload().path("password").asText());

    // 8. enrollDevice 3-arg backward-compat overload omits secret
    assertEquals("ADMIN_DEVICE_ENROLL", seen.get(7).type());
    JsonNode p7 = seen.get(7).payload();
    assertEquals("DEV-A-F05-A-90", p7.path("deviceCode").asText());
    assertEquals(5, p7.path("floorNumber").asInt());
    assertEquals("A", p7.path("zoneCode").asText());
    assertFalse(p7.has("secret"));

    // 9. enrollDevice 4-arg custom secret
    assertEquals("ADMIN_DEVICE_ENROLL", seen.get(8).type());
    assertEquals("CustomDevSecret!1", seen.get(8).payload().path("secret").asText());

    // 10. enrollDevice 4-arg blank secret omitted
    assertEquals("ADMIN_DEVICE_ENROLL", seen.get(9).type());
    assertFalse(seen.get(9).payload().has("secret"));

    // 11. rotateDeviceSecret auto-gen
    assertEquals("ADMIN_DEVICE_ROTATE_SECRET", seen.get(10).type());
    assertEquals("DEV-A-F05-A-91", seen.get(10).payload().path("deviceCode").asText());
    assertFalse(seen.get(10).payload().has("secret"));

    // 12. rotateDeviceSecret custom secret
    assertEquals("ADMIN_DEVICE_ROTATE_SECRET", seen.get(11).type());
    assertEquals("DEV-A-F05-A-91", seen.get(11).payload().path("deviceCode").asText());
    assertEquals("RotatedSecret!88", seen.get(11).payload().path("secret").asText());
  }

  @Test
  void adminAccountLifecycleEndToEndAgainstRealServer() throws Exception {
    try (OperatorSession admin = OperatorSession.connect("127.0.0.1", server.tlsPort(),
             truststore, "changeit", "admin", "admin-demo-secret");
         OperatorSession secops = OperatorSession.connect("127.0.0.1", server.tlsPort(),
             truststore, "changeit", "secops", "secops-demo-secret")) {

      // RBAC denials for non-admin
      assertEquals("FORBIDDEN", secops.createUser("no_perm", "EMPLOYEE", null, false, null).path("code").asText());
      assertEquals("FORBIDDEN", secops.updateUserRole("floor7", "EMPLOYEE", false, null).path("code").asText());
      assertEquals("FORBIDDEN", secops.resetUserPassword("floor7", null).path("code").asText());
      assertEquals("FORBIDDEN", secops.rotateDeviceSecret("DEV-A-F05-A-01", null).path("code").asText());

      // 1. createUser (auto-generated password + autoGrant for FLOOR_MANAGER floor 4)
      JsonNode createdFm = admin.createUser("fm_e2e", "FLOOR_MANAGER", null, true, 4);
      assertTrue(createdFm.path("ok").asBoolean(), createdFm.toString());
      assertTrue(createdFm.path("generated").asBoolean());
      String genPw = createdFm.path("oneTimePassword").asText();
      assertTrue(genPw.length() >= 16);
      assertEquals("fm_e2e", createdFm.path("user").path("username").asText());
      assertEquals("FLOOR_MANAGER", createdFm.path("user").path("role").asText());
      assertFalse(createdFm.path("grant").path("grantId").asText().isBlank());
      assertFalse(createdFm.path("auditId").asText().isBlank());

      // Verify generated password works and floor-4 grant is enforced
      try (OperatorSession fm = OperatorSession.connect("127.0.0.1", server.tlsPort(),
          truststore, "changeit", "fm_e2e", genPw)) {
        assertEquals("FLOOR_MANAGER", fm.role());
        assertTrue(fm.publish(4, "A", "FIRE", "WARNING", "F4 test", "SIMULATION", true, null)
            .path("ok").asBoolean());
        assertEquals("FORBIDDEN", fm.publish(5, "A", "FIRE", "WARNING", "F5 deny", "SIMULATION", true, null)
            .path("code").asText());
      }

      // createUser with custom password & error handling
      JsonNode createdSo = admin.createUser("so_e2e", "SECURITY_OPERATOR", "SecOpsPass!2026", true, null);
      assertTrue(createdSo.path("ok").asBoolean(), createdSo.toString());
      assertFalse(createdSo.path("generated").asBoolean());
      assertFalse(createdSo.has("oneTimePassword"));
      assertEquals("CONFLICT", admin.createUser("fm_e2e", "EMPLOYEE", null, false, null).path("code").asText());
      assertEquals("BAD_REQUEST", admin.createUser("bad_pw", "EMPLOYEE", "short", false, null).path("code").asText());

      // 2. updateUserRole (by userId AND by username; self-change denied; unknown NOT_FOUND)
      String fmUserId = createdFm.path("user").path("userId").asText();
      assertFalse(fmUserId.isBlank());
      JsonNode roleUpd = admin.updateUserRole(fmUserId, "SECURITY_OPERATOR", true, null);
      assertTrue(roleUpd.path("ok").asBoolean(), roleUpd.toString());
      assertEquals("FLOOR_MANAGER", roleUpd.path("oldRole").asText());
      assertEquals("SECURITY_OPERATOR", roleUpd.path("user").path("role").asText());
      assertTrue(roleUpd.path("clearedGrants").asInt() >= 1);
      assertFalse(roleUpd.path("grant").path("grantId").asText().isBlank());
      assertEquals("BAD_REQUEST", admin.updateUserRole("admin", "EMPLOYEE", false, null).path("code").asText());
      assertEquals("NOT_FOUND", admin.updateUserRole("ghost_op", "EMPLOYEE", false, null).path("code").asText());

      // 3. resetUserPassword (auto-gen by userId, custom by username, error)
      JsonNode resetGen = admin.resetUserPassword(fmUserId, null);
      assertTrue(resetGen.path("ok").asBoolean(), resetGen.toString());
      assertTrue(resetGen.path("generated").asBoolean());
      String resetPw = resetGen.path("oneTimePassword").asText();
      assertTrue(resetPw.length() >= 16);
      try (OperatorSession fm2 = OperatorSession.connect("127.0.0.1", server.tlsPort(),
          truststore, "changeit", "fm_e2e", resetPw)) {
        assertEquals("SECURITY_OPERATOR", fm2.role());
      }

      JsonNode resetCustom = admin.resetUserPassword("fm_e2e", "CustomReset!99");
      assertTrue(resetCustom.path("ok").asBoolean(), resetCustom.toString());
      assertFalse(resetCustom.path("generated").asBoolean());
      assertFalse(resetCustom.has("oneTimePassword"));
      try (OperatorSession fm3 = OperatorSession.connect("127.0.0.1", server.tlsPort(),
          truststore, "changeit", "fm_e2e", "CustomReset!99")) {
        assertEquals("SECURITY_OPERATOR", fm3.role());
      }
      assertEquals("BAD_REQUEST", admin.resetUserPassword("fm_e2e", "123").path("code").asText());
      assertEquals("NOT_FOUND", admin.resetUserPassword("ghost_op", null).path("code").asText());

      // 4. enrollDevice (backward-compat 3-arg + 4-arg custom secret + error)
      JsonNode devAuto = admin.enrollDevice("DEV-A-F05-B-77", 5, "B");
      assertTrue(devAuto.path("ok").asBoolean(), devAuto.toString());
      assertTrue(devAuto.path("generated").asBoolean());
      assertTrue(devAuto.path("oneTimeSecret").asText().length() >= 16);

      JsonNode devCustom = admin.enrollDevice("DEV-A-F05-B-78", 5, "B", "InitCustomSecret!1");
      assertTrue(devCustom.path("ok").asBoolean(), devCustom.toString());
      assertFalse(devCustom.path("generated").asBoolean());
      assertFalse(devCustom.has("oneTimeSecret"));
      String devCustomId = devCustom.path("device").path("deviceId").asText();
      assertFalse(devCustomId.isBlank());
      assertEquals("BAD_REQUEST", admin.enrollDevice("DEV-A-F05-B-79", 5, "B", "short").path("code").asText());

      // 5. rotateDeviceSecret (auto-gen by deviceId, custom by deviceCode, error)
      JsonNode rotGen = admin.rotateDeviceSecret(devCustomId, null);
      assertTrue(rotGen.path("ok").asBoolean(), rotGen.toString());
      assertTrue(rotGen.path("generated").asBoolean());
      assertEquals("DEV-A-F05-B-78", rotGen.path("deviceCode").asText());
      assertTrue(rotGen.path("oneTimeSecret").asText().length() >= 16);

      JsonNode rotCustom = admin.rotateDeviceSecret("DEV-A-F05-B-78", "RotatedCustom!22");
      assertTrue(rotCustom.path("ok").asBoolean(), rotCustom.toString());
      assertFalse(rotCustom.path("generated").asBoolean());
      assertFalse(rotCustom.has("oneTimeSecret"));
      assertEquals("NOT_FOUND", admin.rotateDeviceSecret("DEV-UNKNOWN-99", null).path("code").asText());
      assertEquals("BAD_REQUEST", admin.rotateDeviceSecret("DEV-A-F05-B-78", "12345").path("code").asText());

      // Audit actions recorded and queryable
      assertTrue(admin.adminAudit(20, "USER_CREATED", "OK").path("audit").size() >= 2);
      assertTrue(admin.adminAudit(20, "USER_ROLE_UPDATED", "OK").path("audit").size() >= 1);
      assertTrue(admin.adminAudit(20, "USER_PASSWORD_RESET", "OK").path("audit").size() >= 2);
      assertTrue(admin.adminAudit(20, "DEVICE_SECRET_ROTATED", "OK").path("audit").size() >= 2);
    }
  }

  @Test
  void buildWebClientMagicLinkEncodesFragmentAndHandlesOptionalSecret() {
    // Non-loopback hosts default to https:// to protect embedded device secrets on LAN
    assertEquals(
        "https://192.168.1.50:9445/client#device=DEV-A-F05-A-01&secret=XyZ9aBcDefGhIjKlMnOpQrSt",
        OperatorSession.buildWebClientMagicLink(
            "192.168.1.50", 9445, "DEV-A-F05-A-01", "XyZ9aBcDefGhIjKlMnOpQrSt"));

    // Special chars (+, /, =, &, #, space) must be URL-encoded (%20 for space, never '+')
    assertEquals(
        "https://10.0.0.5:9445/client#device=DEV%2001&secret=a%2Bb%2Fc%3Dd%26e%23f%20g",
        OperatorSession.buildWebClientMagicLink(
            " 10.0.0.5 ", 9445, "DEV 01", "a+b/c=d&e#f g"));

    // Explicit scheme override supported via 5-arg overload
    assertEquals(
        "http://192.168.1.50:9445/client#device=DEV-A-F05-A-01",
        OperatorSession.buildWebClientMagicLink("http", "192.168.1.50", 9445, "DEV-A-F05-A-01", null));
    assertEquals(
        "https://127.0.0.1:9445/client#device=DEV-1",
        OperatorSession.buildWebClientMagicLink("https", "127.0.0.1", 9445, "DEV-1", null));

    // Blank or null secret omits &secret=...
    assertEquals(
        "https://192.168.1.50:9445/client#device=DEV-A-F05-A-01",
        OperatorSession.buildWebClientMagicLink("192.168.1.50", 9445, "DEV-A-F05-A-01", null));
    assertEquals(
        "https://192.168.1.50:9445/client#device=DEV-A-F05-A-01",
        OperatorSession.buildWebClientMagicLink("192.168.1.50", 9445, "DEV-A-F05-A-01", ""));
    assertEquals(
        "https://192.168.1.50:9445/client#device=DEV-A-F05-A-01",
        OperatorSession.buildWebClientMagicLink("192.168.1.50", 9445, "DEV-A-F05-A-01", "   "));

    // Defaults for blank host, non-positive port, and IPv6 loopback stay http://
    assertEquals(
        "http://127.0.0.1:9445/client#device=DEV-1",
        OperatorSession.buildWebClientMagicLink(" ", 0, "DEV-1", null));
    assertEquals(
        "http://[::1]:9445/client#device=DEV-1&secret=MySecret1",
        OperatorSession.buildWebClientMagicLink("::1", 9445, "DEV-1", "MySecret1"));
    assertEquals(
        "http://[::1]:8445/client#device=DEV-1",
        OperatorSession.buildWebClientMagicLink("[::1]", 8445, "DEV-1", null));
  }

  @Test
  void dbResetAndHwTestSendExpectedWirePayloads() throws Exception {
    java.util.List<aegis.protocol.Envelope> seen = new java.util.concurrent.CopyOnWriteArrayList<>();
    TestUtil.TlsPair tls = TestUtil.generateTls(tmp.resolve("mock-p2-tls"));
    javax.net.ssl.SSLContext serverCtx = TlsSupport.serverContext(tls.keystore(), tls.password());
    try (TestServer mock = new TestServer((idx, s) -> {
      aegis.protocol.Envelope hello = s.read();
      com.fasterxml.jackson.databind.node.ObjectNode sh = TestServer.MAPPER.createObjectNode()
          .put("version", aegis.protocol.Protocol.VERSION)
          .put("serverId", "MOCK-BLD")
          .put("heartbeatIntervalMs", 10_000);
      sh.putArray("supportedVersions").add(aegis.protocol.Protocol.VERSION);
      s.write("SERVER_HELLO", hello.messageId(), sh);

      aegis.protocol.Envelope auth = s.read();
      s.write("AUTH_RESULT", auth.messageId(), TestServer.MAPPER.createObjectNode()
          .put("ok", true).put("userId", "u-admin").put("role", "SYSTEM_ADMIN")
          .put("heartbeatIntervalMs", 10_000));

      while (!s.socket.isClosed()) {
        aegis.protocol.Envelope req = s.read();
        seen.add(req);
        s.write("COMMAND_RESULT", req.messageId(), TestServer.MAPPER.createObjectNode()
            .put("ok", true).put("echoType", req.type()));
      }
    }, serverCtx);
         OperatorSession op = OperatorSession.connect("127.0.0.1", mock.port(),
             tls.truststore(), tls.password(), "admin", "secret")) {

      assertTrue(op.resetDatabase("FACTORY", "RESET").path("ok").asBoolean());
      assertTrue(op.resetDatabase("history_only", "RESET").path("ok").asBoolean());
      assertTrue(op.resetDatabase(null, "reset").path("ok").asBoolean());
      assertTrue(op.runDeviceHwTest(" DEV-A-F05-A-01 ", "all", null).path("ok").asBoolean());
      assertTrue(op.runDeviceHwTest("DEV-A-F05-A-01", "LED_RED", 1500).path("ok").asBoolean());
    }

    assertEquals(5, seen.size());

    // 1. ADMIN_DB_RESET FACTORY
    assertEquals("ADMIN_DB_RESET", seen.get(0).type());
    assertEquals("FACTORY", seen.get(0).payload().path("mode").asText());
    assertEquals("RESET", seen.get(0).payload().path("confirm").asText());

    // 2. ADMIN_DB_RESET HISTORY_ONLY (mode uppercased)
    assertEquals("ADMIN_DB_RESET", seen.get(1).type());
    assertEquals("HISTORY_ONLY", seen.get(1).payload().path("mode").asText());
    assertEquals("RESET", seen.get(1).payload().path("confirm").asText());

    // 3. ADMIN_DB_RESET null mode omitted, confirm preserved verbatim
    assertEquals("ADMIN_DB_RESET", seen.get(2).type());
    assertFalse(seen.get(2).payload().has("mode"), "null mode should be omitted so server applies default");
    assertEquals("reset", seen.get(2).payload().path("confirm").asText(), "confirm must not be auto-uppercased");

    // 4. DEVICE_HW_TEST without durationMs
    assertEquals("DEVICE_HW_TEST", seen.get(3).type());
    assertEquals("DEV-A-F05-A-01", seen.get(3).payload().path("deviceCode").asText());
    assertEquals("ALL", seen.get(3).payload().path("component").asText());
    assertFalse(seen.get(3).payload().has("durationMs"), "null durationMs must be omitted");

    // 5. DEVICE_HW_TEST with durationMs
    assertEquals("DEVICE_HW_TEST", seen.get(4).type());
    assertEquals("DEV-A-F05-A-01", seen.get(4).payload().path("deviceCode").asText());
    assertEquals("LED_RED", seen.get(4).payload().path("component").asText());
    assertEquals(1500, seen.get(4).payload().path("durationMs").asInt());
  }

  @Test
  void resetDatabaseEndToEndAgainstRealServer() throws Exception {
    try (OperatorSession secops = OperatorSession.connect("127.0.0.1", server.tlsPort(),
             truststore, "changeit", "secops", "secops-demo-secret");
         OperatorSession admin = OperatorSession.connect("127.0.0.1", server.tlsPort(),
             truststore, "changeit", "admin", "admin-demo-secret")) {

      // Non-admin rejected
      assertEquals("FORBIDDEN", secops.resetDatabase("FACTORY", "RESET").path("code").asText());

      // Exact confirm guard & invalid mode guard
      assertEquals("BAD_REQUEST", admin.resetDatabase("FACTORY", "reset").path("code").asText());
      assertEquals("BAD_REQUEST", admin.resetDatabase("FACTORY", "").path("code").asText());
      assertEquals("BAD_REQUEST", admin.resetDatabase("BAD_MODE", "RESET").path("code").asText());

      // Create custom user + publish alert before HISTORY_ONLY reset
      assertTrue(admin.createUser("keep_me", "EMPLOYEE", "KeepMePass!1", false, null).path("ok").asBoolean());
      assertTrue(admin.publish(5, "A", "FIRE", "WARNING", "Drill", "SIMULATION", true, null).path("ok").asBoolean());

      JsonNode hist = admin.resetDatabase("HISTORY_ONLY", "RESET");
      assertTrue(hist.path("ok").asBoolean(), hist.toString());
      assertEquals("HISTORY_ONLY", hist.path("mode").asText());
      assertEquals(0, hist.path("activeAlerts").asInt());
      assertEquals(5, hist.path("usersCount").asInt());
      assertEquals(64, hist.path("auditHeadHash").asText().length());
      assertFalse(hist.path("auditId").asText().isBlank());

      // FACTORY reset restores 4 default users & 40 devices and keeps built-in admin session valid
      JsonNode factory = admin.resetDatabase("FACTORY", "RESET");
      assertTrue(factory.path("ok").asBoolean(), factory.toString());
      assertEquals("FACTORY", factory.path("mode").asText());
      assertEquals(4, factory.path("usersCount").asInt());
      assertEquals(40, factory.path("devicesCount").asInt());
      assertEquals(0, factory.path("activeAlerts").asInt());
      assertEquals(64, factory.path("auditHeadHash").asText().length());
      assertTrue(admin.adminOverview().path("ok").asBoolean(), "admin session must remain valid after FACTORY reset");
      assertTrue(admin.adminAudit(10, "DB_RESET", "OK").path("audit").size() >= 1);
    }
  }

  @Test
  void runDeviceHwTestEndToEndHandlesOfflineOnlineResultAndTimeout() throws Exception {
    try (OperatorSession secops = OperatorSession.connect("127.0.0.1", server.tlsPort(),
             truststore, "changeit", "secops", "secops-demo-secret");
         OperatorSession admin = OperatorSession.connect("127.0.0.1", server.tlsPort(),
             truststore, "changeit", "admin", "admin-demo-secret")) {

      // RBAC & allowlist checks
      assertEquals("FORBIDDEN", secops.runDeviceHwTest("DEV-A-F05-A-01", "ALL", null).path("code").asText());
      assertEquals("BAD_REQUEST", admin.runDeviceHwTest("DEV-A-F05-A-01", "INVALID_PART", null).path("code").asText());

      // Offline device -> DEVICE_OFFLINE
      JsonNode offline = admin.runDeviceHwTest("DEV-A-F05-A-01", "LED_RED", 1200);
      assertFalse(offline.path("ok").asBoolean());
      assertEquals("DEVICE_OFFLINE", offline.path("code").asText());

      // Connect a raw TLS device socket to simulate ESP32-S3 handling DEVICE_HW_TEST
      javax.net.ssl.SSLContext devCtx = TlsSupport.clientContext(truststore, "changeit", null, null);
      try (java.net.Socket devSock = TlsSupport.createVerifiedSocket(devCtx, "127.0.0.1", server.tlsPort(), 5000)) {
        devSock.setSoTimeout(8000);
        aegis.protocol.FrameCodec codec = new aegis.protocol.FrameCodecImpl();
        com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();

        codec.writeFrame(devSock.getOutputStream(), new aegis.protocol.Envelope(
            aegis.protocol.Protocol.VERSION, "HELLO", "dev-h1", null, java.time.Instant.now().toString(),
            mapper.createObjectNode().put("clientType", "DEVICE").put("deviceId", "DEV-A-F05-A-01")));
        codec.readFrame(devSock.getInputStream()); // SERVER_HELLO

        codec.writeFrame(devSock.getOutputStream(), new aegis.protocol.Envelope(
            aegis.protocol.Protocol.VERSION, "AUTH_DEVICE", "dev-a1", null, java.time.Instant.now().toString(),
            mapper.createObjectNode().put("deviceCode", "DEV-A-F05-A-01").put("credential", "device-demo-secret")));
        aegis.protocol.Envelope authRes = codec.readFrame(devSock.getInputStream());
        assertTrue(authRes.payload().path("ok").asBoolean(), authRes.payload().toString());

        // Start admin HW test in background while mock device receives & replies
        java.util.concurrent.CompletableFuture<JsonNode> adminFut = java.util.concurrent.CompletableFuture.supplyAsync(() -> {
          try {
            return admin.runDeviceHwTest("DEV-A-F05-A-01", "ALL", 1500);
          } catch (Exception e) {
            throw new RuntimeException(e);
          }
        });

        aegis.protocol.Envelope reqToDev = null;
        for (int i = 0; i < 5; i++) {
          aegis.protocol.Envelope env = codec.readFrame(devSock.getInputStream());
          if ("DEVICE_HW_TEST".equals(env.type())) {
            reqToDev = env;
            break;
          }
        }
        assertTrue(reqToDev != null, "connected device must receive DEVICE_HW_TEST frame");
        String testId = reqToDev.payload().path("testId").asText();
        assertEquals("ALL", reqToDev.payload().path("component").asText());
        assertEquals(1500, reqToDev.payload().path("durationMs").asInt());

        com.fasterxml.jackson.databind.node.ObjectNode details = mapper.createObjectNode()
            .put("ky026Do", "HIGH")
            .put("ky026AoMv", 3125)
            .put("mq2AoMv", 410)
            .put("mq2BaselineMv", 395)
            .put("mq2DeltaMv", 15)
            .put("mq2Available", true)
            .put("flashOk", true)
            .put("flashUsedBytes", 12288)
            .put("flashTotalBytes", 3538944)
            .put("inboxCount", 2)
            .put("rssiDbm", -48)
            .put("freeHeap", 245000)
            .put("freePsram", 8300000)
            .put("touchCalibrated", true)
            .put("btnAck", false)
            .put("btnSos", false)
            .put("btnBoot", false);
        details.putArray("items")
            .addObject().put("component", "LED_ALL").put("passed", true).put("summary", "3 LEDs OK");

        com.fasterxml.jackson.databind.node.ObjectNode resPayload = mapper.createObjectNode()
            .put("testId", testId)
            .put("component", "ALL")
            .put("ok", true)
            .put("passed", true)
            .put("summary", "Auto-Test 7/7 PASS")
            .put("durationMs", 2800);
        resPayload.set("details", details);

        codec.writeFrame(devSock.getOutputStream(), new aegis.protocol.Envelope(
            aegis.protocol.Protocol.VERSION, "DEVICE_HW_TEST_RESULT", "dev-r1", reqToDev.messageId(),
            java.time.Instant.now().toString(), resPayload));

        JsonNode reply = adminFut.get(8, java.util.concurrent.TimeUnit.SECONDS);
        assertTrue(reply.path("ok").asBoolean(), reply.toString());
        assertTrue(reply.path("passed").asBoolean());
        assertEquals("DEV-A-F05-A-01", reply.path("deviceCode").asText());
        assertEquals("ALL", reply.path("component").asText());
        assertEquals("Auto-Test 7/7 PASS", reply.path("summary").asText());
        assertEquals(3125, reply.path("details").path("ky026AoMv").asInt());
        assertEquals(-48, reply.path("details").path("rssiDbm").asInt());
        assertFalse(reply.path("auditId").asText().isBlank());
        assertTrue(admin.adminAudit(10, "DEVICE_HW_TEST", "OK").path("audit").size() >= 1);
      }
    }

    // Also verify extended timeout constant (>= 16s) and TIMEOUT / HW_TEST_BLOCKED reply forwarding
    assertTrue(OperatorSession.HW_TEST_REQUEST_TIMEOUT_SECONDS >= 16L,
        "HW test request timeout must be >= 16s to accommodate server's 12s board wait");
    TestUtil.TlsPair mockTls = TestUtil.generateTls(tmp.resolve("mock-hw-err-tls"));
    javax.net.ssl.SSLContext serverCtx = TlsSupport.serverContext(mockTls.keystore(), mockTls.password());
    try (TestServer mock = new TestServer((idx, s) -> {
      aegis.protocol.Envelope hello = s.read();
      com.fasterxml.jackson.databind.node.ObjectNode sh = TestServer.MAPPER.createObjectNode()
          .put("version", aegis.protocol.Protocol.VERSION)
          .put("serverId", "MOCK-BLD")
          .put("heartbeatIntervalMs", 10_000);
      sh.putArray("supportedVersions").add(aegis.protocol.Protocol.VERSION);
      s.write("SERVER_HELLO", hello.messageId(), sh);

      aegis.protocol.Envelope auth = s.read();
      s.write("AUTH_RESULT", auth.messageId(), TestServer.MAPPER.createObjectNode()
          .put("ok", true).put("userId", "u-admin").put("role", "SYSTEM_ADMIN")
          .put("heartbeatIntervalMs", 10_000));

      while (!s.socket.isClosed()) {
        aegis.protocol.Envelope req = s.read();
        String comp = req.payload().path("component").asText();
        if ("BUZZER".equals(comp)) {
          s.write("COMMAND_RESULT", req.messageId(), TestServer.MAPPER.createObjectNode()
              .put("ok", false).put("code", "TIMEOUT")
              .put("message", "device did not respond to hardware test within 12s"));
        } else {
          s.write("COMMAND_RESULT", req.messageId(), TestServer.MAPPER.createObjectNode()
              .put("ok", false).put("code", "HW_TEST_BLOCKED")
              .put("message", "Blocked by active emergency alert"));
        }
      }
    }, serverCtx);
         OperatorSession op = OperatorSession.connect("127.0.0.1", mock.port(),
             mockTls.truststore(), mockTls.password(), "admin", "secret")) {
      JsonNode timedOut = op.runDeviceHwTest("DEV-A-F05-A-01", "BUZZER", null);
      assertFalse(timedOut.path("ok").asBoolean());
      assertEquals("TIMEOUT", timedOut.path("code").asText());

      JsonNode blocked = op.runDeviceHwTest("DEV-A-F05-A-01", "ALL", 1500);
      assertFalse(blocked.path("ok").asBoolean());
      assertEquals("HW_TEST_BLOCKED", blocked.path("code").asText());
    }
  }

  @Test
  void adminAuditPayloadBuilderOmitsDefaultsAndIncludesUnifiedFilters() {
    JsonNode minimal = OperatorSession.buildAdminAuditPayload(
        80, 0, "ALL", "ALL", "   ", null, "", "ALL", "all", null, false);
    assertEquals("AUDIT", minimal.path("kind").asText());
    assertEquals(80, minimal.path("limit").asInt());
    assertFalse(minimal.has("offset"), "offset=0 must be omitted");
    assertFalse(minimal.has("action"), "ALL action must be omitted");
    assertFalse(minimal.has("outcome"), "ALL outcome must be omitted");
    assertFalse(minimal.has("query"), "blank query must be omitted");
    assertFalse(minimal.has("from"), "null fromIso must be omitted");
    assertFalse(minimal.has("to"), "blank toIso must be omitted");
    assertFalse(minimal.has("incidentType"), "ALL incidentType must be omitted");
    assertFalse(minimal.has("severity"), "ALL severity must be omitted");
    assertFalse(minimal.has("floorNumber"), "null floorNumber must be omitted");
    assertFalse(minimal.has("excludeDuplicates"), "false excludeDuplicates must be omitted");

    // Non-positive limit & floorNumber are omitted
    JsonNode nonPos = OperatorSession.buildAdminAuditPayload(
        0, -5, null, null, "ALL", null, null, null, null, 0, false);
    assertFalse(nonPos.has("limit"));
    assertFalse(nonPos.has("offset"));
    assertFalse(nonPos.has("floorNumber"));
    assertEquals("ALL", nonPos.path("query").asText(), "free-text query 'ALL' must not be stripped");

    // Full unified filter set
    JsonNode full = OperatorSession.buildAdminAuditPayload(
        120, 40, " OFFSITE_DISPATCH ", " PARTIAL ", "  F05-A  ",
        " 2026-12-20T00:00:00Z ", " 2026-12-25T23:59:59.999Z ",
        " FIRE ", " CRITICAL ", 5, true);
    assertEquals("AUDIT", full.path("kind").asText());
    assertEquals(120, full.path("limit").asInt());
    assertEquals(40, full.path("offset").asInt());
    assertEquals("OFFSITE_DISPATCH", full.path("action").asText());
    assertEquals("PARTIAL", full.path("outcome").asText());
    assertEquals("F05-A", full.path("query").asText());
    assertEquals("2026-12-20T00:00:00Z", full.path("from").asText());
    assertEquals("2026-12-25T23:59:59.999Z", full.path("to").asText());
    assertEquals("FIRE", full.path("incidentType").asText());
    assertEquals("CRITICAL", full.path("severity").asText());
    assertEquals(5, full.path("floorNumber").asInt());
    assertTrue(full.path("excludeDuplicates").asBoolean());
  }

  @Test
  void adminAuditOverloadSendsUnifiedFilterContractOverTlsAndKeepsBackwardCompat() throws Exception {
    java.util.List<JsonNode> seenQueries = new java.util.concurrent.CopyOnWriteArrayList<>();
    TestUtil.TlsPair tls = TestUtil.generateTls(tmp.resolve("mock-audit-tls"));
    javax.net.ssl.SSLContext serverCtx = TlsSupport.serverContext(tls.keystore(), tls.password());
    try (TestServer mock = new TestServer((idx, s) -> {
      aegis.protocol.Envelope hello = s.read();
      com.fasterxml.jackson.databind.node.ObjectNode sh = TestServer.MAPPER.createObjectNode()
          .put("version", aegis.protocol.Protocol.VERSION)
          .put("serverId", "MOCK-BLD")
          .put("heartbeatIntervalMs", 10_000);
      sh.putArray("supportedVersions").add(aegis.protocol.Protocol.VERSION);
      s.write("SERVER_HELLO", hello.messageId(), sh);

      aegis.protocol.Envelope auth = s.read();
      s.write("AUTH_RESULT", auth.messageId(), TestServer.MAPPER.createObjectNode()
          .put("ok", true).put("userId", "u-admin").put("role", "SYSTEM_ADMIN")
          .put("heartbeatIntervalMs", 10_000));

      while (!s.socket.isClosed()) {
        aegis.protocol.Envelope req = s.read();
        if ("ADMIN_QUERY".equals(req.type())) {
          seenQueries.add(req.payload());
          com.fasterxml.jackson.databind.node.ObjectNode reply = TestServer.MAPPER.createObjectNode()
              .put("ok", true)
              .put("dbTotalCount", 5)
              .put("offset", req.payload().path("offset").asInt(0))
              .put("hasMore", false);
          reply.putObject("severityCounts")
              .put("CRITICAL", 2).put("EMERGENCY", 1).put("WARNING", 1).put("INFO", 1);
          reply.putArray("audit").addObject()
              .put("seqNo", 9)
              .put("occurredAt", "2026-12-25T10:00:00Z")
              .put("severity", "CRITICAL")
              .put("incidentType", "FIRE")
              .put("actor", "admin")
              .put("action", "PUBLISH")
              .put("scope", "F05-A")
              .put("outcome", "OK")
              .put("detail", "Fire F05-A");
          s.write("COMMAND_RESULT", req.messageId(), reply);
        }
      }
    }, serverCtx);
         OperatorSession op = OperatorSession.connect("127.0.0.1", mock.port(),
             tls.truststore(), tls.password(), "admin", "secret")) {

      // 1. Legacy 3-arg overload remains 100% compatible
      JsonNode r1 = op.adminAudit(20, "PUBLISH", "OK");
      assertTrue(r1.path("ok").asBoolean());
      assertEquals(5, r1.path("dbTotalCount").asInt());
      assertEquals(2, r1.path("severityCounts").path("CRITICAL").asInt());

      // 2. Full 11-arg overload with all optional filters active
      JsonNode r2 = op.adminAudit(100, 20, "OFFSITE_DISPATCH", "PARTIAL", "F05-A",
          "2026-12-01T00:00:00Z", "2026-12-25T16:59:59.999Z",
          "FIRE", "CRITICAL", 5, true);
      assertTrue(r2.path("ok").asBoolean());
      assertEquals("FIRE", r2.path("audit").get(0).path("incidentType").asText());

      // 3. Full 11-arg overload with ALL/blank/null defaults omits optional fields
      JsonNode r3 = op.adminAudit(80, 0, "ALL", "ALL", "  ", "", null, "ALL", "ALL", null, false);
      assertTrue(r3.path("ok").asBoolean());
    }

    assertEquals(3, seenQueries.size());

    JsonNode q1 = seenQueries.get(0);
    assertEquals("AUDIT", q1.path("kind").asText());
    assertEquals(20, q1.path("limit").asInt());
    assertEquals("PUBLISH", q1.path("action").asText());
    assertEquals("OK", q1.path("outcome").asText());
    assertFalse(q1.has("offset"));
    assertFalse(q1.has("excludeDuplicates"));

    JsonNode q2 = seenQueries.get(1);
    assertEquals("AUDIT", q2.path("kind").asText());
    assertEquals(100, q2.path("limit").asInt());
    assertEquals(20, q2.path("offset").asInt());
    assertEquals("OFFSITE_DISPATCH", q2.path("action").asText());
    assertEquals("PARTIAL", q2.path("outcome").asText());
    assertEquals("F05-A", q2.path("query").asText());
    assertEquals("2026-12-01T00:00:00Z", q2.path("from").asText());
    assertEquals("2026-12-25T16:59:59.999Z", q2.path("to").asText());
    assertEquals("FIRE", q2.path("incidentType").asText());
    assertEquals("CRITICAL", q2.path("severity").asText());
    assertEquals(5, q2.path("floorNumber").asInt());
    assertTrue(q2.path("excludeDuplicates").asBoolean());

    JsonNode q3 = seenQueries.get(2);
    assertEquals("AUDIT", q3.path("kind").asText());
    assertEquals(80, q3.path("limit").asInt());
    assertFalse(q3.has("offset"));
    assertFalse(q3.has("action"));
    assertFalse(q3.has("outcome"));
    assertFalse(q3.has("query"));
    assertFalse(q3.has("from"));
    assertFalse(q3.has("to"));
    assertFalse(q3.has("incidentType"));
    assertFalse(q3.has("severity"));
    assertFalse(q3.has("floorNumber"));
    assertFalse(q3.has("excludeDuplicates"));
  }
}
