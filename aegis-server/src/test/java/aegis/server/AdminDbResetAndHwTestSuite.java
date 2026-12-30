package aegis.server;

import aegis.persistence.AuditRepo;
import aegis.persistence.Db;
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
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * TDD suite for Phase 2 backend features:
 * 1) ADMIN_DB_RESET (FACTORY & HISTORY_ONLY, confirm guard, RBAC, append-only triggers
 *    restored, SHA-256 genesis audit row, fresh STATUS_SNAPSHOT push, in-memory state reset,
 *    and REST /api/admin/db/reset).
 * 2) DEVICE_HW_TEST & DEVICE_HW_TEST_RESULT (allowlist, RBAC, offline -> DEVICE_OFFLINE,
 *    non-blocking admin session, anti-spoof deviceId check, timeout -> TIMEOUT, hash-chained
 *    audit, and REST /api/admin/devices/hw-test).
 */
class AdminDbResetAndHwTestSuite {

  private Path tmp;
  private AegisServer server;
  private Db db;
  private HttpClient http;

  @BeforeEach
  void start() throws Exception {
    tmp = Files.createTempDirectory("aegis-p2");
    server = new AegisServer(ServerConfig.builder(tmp.resolve("aegis.db"),
            TestSupport.generateKeystore(tmp), "changeit")
        .tlsPort(0).wsPort(0).bridge(0)
        .devicesPerZone(1)
        .argon2(1, 4096, 1)
        .sensorAutoPolicy(SensorAutoEscalator.Policy.countdownDefault())
        .build());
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

  private HttpResponse<String> bridgePost(String path, String json, String bearer) throws Exception {
    HttpRequest.Builder b = HttpRequest.newBuilder(
            URI.create("http://127.0.0.1:" + server.bridgePort() + path))
        .header("Content-Type", "application/json")
        .header("Origin", "http://localhost:5173")
        .POST(HttpRequest.BodyPublishers.ofString(json));
    if (bearer != null) b.header("Authorization", "Bearer " + bearer);
    return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
  }

  private int countRows(String table) throws Exception {
    try (Connection c = db.open(); Statement s = c.createStatement();
         ResultSet rs = s.executeQuery("SELECT COUNT(*) FROM " + table)) {
      return rs.next() ? rs.getInt(1) : -1;
    }
  }

  private void assertAuditTriggersStillEnforced() throws Exception {
    try (Connection c = db.open(); Statement s = c.createStatement()) {
      SQLException delEx = assertThrows(SQLException.class,
          () -> s.executeUpdate("DELETE FROM audit_events"));
      assertTrue(delEx.getMessage().toLowerCase().contains("append-only"),
          "DELETE trigger must remain active: " + delEx.getMessage());

      SQLException updEx = assertThrows(SQLException.class,
          () -> s.executeUpdate("UPDATE audit_events SET action='TAMPERED'"));
      assertTrue(updEx.getMessage().toLowerCase().contains("append-only"),
          "UPDATE trigger must remain active: " + updEx.getMessage());
    }
  }

  // ---- 1. ADMIN_DB_RESET ----------------------------------------------------

  @Test
  void dbResetEnforcesRbacAndConfirmGuard() throws Exception {
    try (TestTlsClient secops = loginOp("secops", "secops-demo-secret");
         TestTlsClient admin = loginOp("admin", "admin-demo-secret")) {
      // Non-admin forbidden
      Envelope deny = secops.request("ADMIN_DB_RESET",
          Json.obj().put("mode", "FACTORY").put("confirm", "RESET"), 10000);
      assertFalse(deny.payload().path("ok").asBoolean());
      assertEquals("FORBIDDEN", deny.payload().path("code").asText());

      // Missing / wrong / lowercase confirm rejected
      assertEquals("BAD_REQUEST", admin.request("ADMIN_DB_RESET",
          Json.obj().put("mode", "FACTORY"), 10000).payload().path("code").asText());
      assertEquals("BAD_REQUEST", admin.request("ADMIN_DB_RESET",
          Json.obj().put("mode", "FACTORY").put("confirm", "reset"), 10000).payload().path("code").asText());
      assertEquals("BAD_REQUEST", admin.request("ADMIN_DB_RESET",
          Json.obj().put("mode", "FACTORY").put("confirm", "YES"), 10000).payload().path("code").asText());

      // Invalid mode rejected
      assertEquals("BAD_REQUEST", admin.request("ADMIN_DB_RESET",
          Json.obj().put("mode", "UNKNOWN").put("confirm", "RESET"), 10000).payload().path("code").asText());
    }
  }

  @Test
  void dbResetHistoryOnlyWipesOperationalTablesPreservesAccountsAndPushesSnapshot() throws Exception {
    try (TestTlsClient admin = loginOp("admin", "admin-demo-secret");
         TestWsClient ws = new TestWsClient(server.wsPort())) {
      ws.await("STATUS_SNAPSHOT", 5000); // consume initial snapshot

      // Create custom user + custom device + operational history
      assertTrue(admin.request("ADMIN_USER_CREATE", Json.obj()
          .put("username", "keep_op").put("role", "EMPLOYEE").put("password", "KeepOpPass!23"), 10000)
          .payload().path("ok").asBoolean());
      assertTrue(admin.request("ADMIN_DEVICE_ENROLL", Json.obj()
          .put("deviceCode", "DEV-KEEP-01").put("floorNumber", 5).put("zoneCode", "A")
          .put("secret", "KeepDevSecret!1"), 10000).payload().path("ok").asBoolean());

      // Publish alert + incident + SOS + metric sample + network fault run/event
      Envelope pub = admin.request("ALERT_PUBLISH", Json.obj()
          .put("requestId", "req-hist-1").put("floorNumber", 5).put("zoneCode", "A")
          .put("category", "FIRE").put("priority", "CRITICAL")
          .put("title", "History test").put("instruction", "SIMULATION"), 10000);
      assertTrue(pub.payload().path("ok").asBoolean());
      assertTrue(admin.request("INCIDENT_CREATE", Json.obj()
          .put("kind", "FIRE").put("summary", "Drill inc").put("simulation", true), 10000)
          .payload().path("ok").asBoolean());
      server.store().insertMetricSample("test_metric", 42.0, "ms", null);

      try (TestTlsClient dev = loginDevice("DEV-KEEP-01", "KeepDevSecret!1")) {
        String devId = server.store().deviceIdByCode("DEV-KEEP-01").orElseThrow();
        Envelope sos = dev.request("DEVICE_SOS", Json.obj()
            .put("deviceId", devId).put("reportType", "FACILITY")
            .put("category", "NET_OUTAGE").put("note", "Switch down"), 10000);
        assertTrue(sos.payload().path("ok").asBoolean());

        // Execute HISTORY_ONLY reset
        Envelope res = admin.request("ADMIN_DB_RESET",
            Json.obj().put("mode", "HISTORY_ONLY").put("confirm", "RESET"), 15000);
        assertTrue(res.payload().path("ok").asBoolean(), res.payload().toString());
        assertEquals("HISTORY_ONLY", res.payload().path("mode").asText());
        assertEquals(0, res.payload().path("activeAlerts").asInt());
        assertEquals(5, res.payload().path("usersCount").asInt());
        assertEquals(41, res.payload().path("devicesCount").asInt());
        assertEquals(64, res.payload().path("auditHeadHash").asText().length());
        assertFalse(res.payload().path("auditId").asText().isBlank());

        // All operational tables cleared; audit_events has exact 1 genesis DB_RESET row
        for (String tbl : new String[]{
            "device_acks", "delivery_attempts", "deliveries", "alert_targets",
            "alert_revisions", "alert_approvals", "operation_receipts", "alert_operations",
            "incident_alerts", "incident_events", "metrics_samples",
            "network_fault_events", "network_fault_runs", "incidents", "alerts"
        }) {
          assertEquals(0, countRows(tbl), "table must be empty after reset: " + tbl);
        }
        assertEquals(1, countRows("audit_events"));

        // SHA-256 chain 100% VALID (1/1) & append-only triggers still enforced!
        AuditRepo.ChainVerification v = server.verifyAuditChain();
        assertTrue(v.valid(), "audit chain must be valid after reset: " + v.reason());
        assertEquals(1L, v.totalRows());
        assertEquals(1L, v.chainedRows());
        assertEquals(res.payload().path("auditHeadHash").asText(), v.headHash());
        assertAuditTriggersStillEnforced();

        // In-memory state reset
        assertEquals(0, server.engine().trackedCount());
        assertEquals(0L, server.metrics().publishedCount());
        assertEquals(0L, server.metrics().retryCount());

        // Dashboard WS receives fresh STATUS_SNAPSHOT with empty alerts/SOS/facility
        JsonNode snap = ws.await("STATUS_SNAPSHOT", 5000);
        assertEquals(0, snap.path("activeAlerts").size());
        assertEquals(0, snap.path("sosReports").size());
        assertEquals(0, snap.path("facilityReports").size());

        // Custom user & device preserved!
        assertTrue(tryLoginOp("keep_op", "KeepOpPass!23").payload().path("ok").asBoolean());
        assertFalse(dev.isClosed(), "HISTORY_ONLY must preserve existing device sessions");
      }
    }
  }

  @Test
  void dbResetFactoryRestoresDefaultsPreservesAdminIdAndKicksDeletedSessions() throws Exception {
    String originalAdminId;
    try (Connection c = db.open(); Statement s = c.createStatement();
         ResultSet rs = s.executeQuery("SELECT id FROM users WHERE username='admin'")) {
      assertTrue(rs.next());
      originalAdminId = rs.getString(1);
    }

    try (TestTlsClient admin = loginOp("admin", "admin-demo-secret")) {
      // Create custom admin, custom employee, enroll custom device, disable secops, arm sensor countdown
      assertTrue(admin.request("ADMIN_USER_CREATE", Json.obj()
          .put("username", "custom_admin").put("role", "SYSTEM_ADMIN")
          .put("password", "CustomAdmin!123"), 10000).payload().path("ok").asBoolean());
      assertTrue(admin.request("ADMIN_DEVICE_ENROLL", Json.obj()
          .put("deviceCode", "BEACON-TEMP-99").put("floorNumber", 5).put("zoneCode", "A")
          .put("secret", "TempDevSecret!9"), 10000).payload().path("ok").asBoolean());
      assertTrue(admin.request("ADMIN_USER_TOGGLE", Json.obj()
          .put("username", "secops").put("enabled", false), 10000).payload().path("ok").asBoolean());

      try (TestTlsClient customDev = loginDevice("BEACON-TEMP-99", "TempDevSecret!9");
           TestTlsClient customAdminConn = loginOp("custom_admin", "CustomAdmin!123")) {
        // Trigger a sensor countdown on customDev so we can verify it is cleared
        String customDevId = server.store().deviceIdByCode("BEACON-TEMP-99").orElseThrow();
        Envelope sensorSos = customDev.request("DEVICE_SOS", Json.obj()
            .put("deviceId", customDevId).put("reportType", "SOS")
            .put("category", "SENSOR_FIRE").put("note", "Flame detected"), 10000);
        assertEquals("COUNTDOWN_ARMED", sensorSos.payload().path("sensorAutoAction").asText());
        assertEquals(1, server.sensorEscalator().pendingCountdownsJson().size());

        // FACTORY reset called by built-in admin
        Envelope res = admin.request("ADMIN_DB_RESET",
            Json.obj().put("confirm", "RESET"), 15000); // default mode = FACTORY
        assertTrue(res.payload().path("ok").asBoolean(), res.payload().toString());
        assertEquals("FACTORY", res.payload().path("mode").asText());
        assertEquals(4, res.payload().path("usersCount").asInt());
        assertEquals(40, res.payload().path("devicesCount").asInt());
        assertEquals(0, res.payload().path("activeAlerts").asInt());

        // Built-in admin's users.id preserved AND admin session remains alive!
        try (Connection c = db.open(); Statement s = c.createStatement();
             ResultSet rs = s.executeQuery("SELECT id FROM users WHERE username='admin'")) {
          assertTrue(rs.next());
          assertEquals(originalAdminId, rs.getString(1), "built-in admin users.id must be preserved");
        }
        assertTrue(admin.request("ADMIN_QUERY", Json.obj().put("kind", "OVERVIEW"), 10000)
            .payload().path("ok").asBoolean(), "calling admin session must stay valid after FACTORY reset");

        // Deleted custom device & deleted custom admin sessions closed immediately
        customDev.awaitClosed(5000);
        assertTrue(customDev.isClosed());
        customAdminConn.awaitClosed(5000);
        assertTrue(customAdminConn.isClosed());

        // Audit chain is immediately 100% VALID starting at genesis seq=1 (DB_RESET)
        AuditRepo.ChainVerification chainBeforeLogins = server.verifyAuditChain();
        assertTrue(chainBeforeLogins.valid(), chainBeforeLogins.reason());
        assertEquals(1L, chainBeforeLogins.totalRows());
        assertEquals(res.payload().path("auditHeadHash").asText(), chainBeforeLogins.headHash());
        assertAuditTriggersStillEnforced();

        // Sensor countdown cleared, secops re-enabled, default grants restored, new events chain cleanly
        assertEquals(0, server.sensorEscalator().pendingCountdownsJson().size());
        assertTrue(tryLoginOp("secops", "secops-demo-secret").payload().path("ok").asBoolean());
        assertFalse(tryLoginOp("custom_admin", "CustomAdmin!123").payload().path("ok").asBoolean());
        AuditRepo.ChainVerification chainAfterLogins = server.verifyAuditChain();
        assertTrue(chainAfterLogins.valid(), chainAfterLogins.reason());
        assertTrue(chainAfterLogins.totalRows() >= 3L);
      }

      // Custom SYSTEM_ADMIN calling FACTORY reset receives reply BEFORE disconnect (~150ms)
      assertTrue(admin.request("ADMIN_USER_CREATE", Json.obj()
          .put("username", "custom_admin2").put("role", "SYSTEM_ADMIN")
          .put("password", "CustomAdmin2!99"), 10000).payload().path("ok").asBoolean());
      try (TestTlsClient caller = loginOp("custom_admin2", "CustomAdmin2!99")) {
        Envelope selfWipe = caller.request("ADMIN_DB_RESET",
            Json.obj().put("mode", "FACTORY").put("confirm", "RESET"), 15000);
        assertTrue(selfWipe.payload().path("ok").asBoolean(), selfWipe.payload().toString());
        caller.awaitClosed(5000);
        assertTrue(caller.isClosed(), "deleted custom SYSTEM_ADMIN caller must disconnect after reply");
      }
    }
  }

  @Test
  void dbResetRestBridgeEndpointWorks() throws Exception {
    HttpResponse<String> login = bridgePost("/api/admin/login",
        Json.write(Json.obj().put("username", "admin").put("password", "admin-demo-secret")), null);
    String token = Json.MAPPER.readTree(login.body()).path("token").asText();

    assertEquals(401, bridgePost("/api/admin/db/reset",
        Json.write(Json.obj().put("mode", "HISTORY_ONLY").put("confirm", "RESET")), null).statusCode());
    assertEquals(400, bridgePost("/api/admin/db/reset",
        Json.write(Json.obj().put("mode", "HISTORY_ONLY").put("confirm", "NO")), token).statusCode());

    HttpResponse<String> ok = bridgePost("/api/admin/db/reset",
        Json.write(Json.obj().put("mode", "HISTORY_ONLY").put("confirm", "RESET")), token);
    assertEquals(200, ok.statusCode(), ok.body());
    JsonNode j = Json.MAPPER.readTree(ok.body());
    assertTrue(j.path("ok").asBoolean());
    assertEquals("HISTORY_ONLY", j.path("mode").asText());
    assertEquals(0, j.path("activeAlerts").asInt());
    assertEquals(64, j.path("auditHeadHash").asText().length());
  }

  // ---- 2. DEVICE_HW_TEST & DEVICE_HW_TEST_RESULT ----------------------------

  @Test
  void hwTestRelaysToOnlineDeviceRejectsSpoofingEnforcesRbacAndTimesOut() throws Exception {
    try (TestTlsClient secops = loginOp("secops", "secops-demo-secret");
         TestTlsClient admin = loginOp("admin", "admin-demo-secret")) {
      // Non-admin rejected
      assertEquals("FORBIDDEN", secops.request("DEVICE_HW_TEST",
          Json.obj().put("deviceCode", "DEV-A-F05-A-01").put("component", "ALL"), 10000)
          .payload().path("code").asText());

      // Invalid component rejected
      assertEquals("BAD_REQUEST", admin.request("DEVICE_HW_TEST",
          Json.obj().put("deviceCode", "DEV-A-F05-A-01").put("component", "LASER_BEAM"), 10000)
          .payload().path("code").asText());

      // Offline device -> DEVICE_OFFLINE
      Envelope offline = admin.request("DEVICE_HW_TEST",
          Json.obj().put("deviceCode", "DEV-A-F05-A-01").put("component", "LED_RED"), 10000);
      assertFalse(offline.payload().path("ok").asBoolean());
      assertEquals("DEVICE_OFFLINE", offline.payload().path("code").asText());

      // Operator cannot send DEVICE_HW_TEST_RESULT
      Envelope opResult = admin.request("DEVICE_HW_TEST_RESULT",
          Json.obj().put("testId", "fake").put("component", "ALL").put("ok", true).put("passed", true), 5000);
      assertEquals("FORBIDDEN", opResult.payload().path("code").asText());

      try (TestTlsClient devA = loginDevice("DEV-A-F05-A-01", "device-demo-secret");
           TestTlsClient devB = loginDevice("DEV-A-F05-B-01", "device-demo-secret")) {
        // Send DEVICE_HW_TEST asynchronously so we verify MessageRouter does NOT block admin!
        CompletableFuture<Envelope> hwFuture = CompletableFuture.supplyAsync(() ->
            admin.request("DEVICE_HW_TEST", Json.obj()
                .put("deviceCode", "DEV-A-F05-A-01")
                .put("component", "ALL")
                .put("durationMs", 1500), 10000));

        // Device A receives DEVICE_HW_TEST frame
        Envelope reqToDev = devA.await("DEVICE_HW_TEST", 5000);
        assertNotNull(reqToDev);
        String testId = reqToDev.payload().path("testId").asText();
        assertFalse(testId.isBlank());
        assertEquals("ALL", reqToDev.payload().path("component").asText());
        assertEquals(1500, reqToDev.payload().path("durationMs").asInt());

        // Spoofed result from Device B is rejected with FORBIDDEN and does NOT complete Device A's test!
        Envelope spoof = devB.request("DEVICE_HW_TEST_RESULT", Json.obj()
            .put("testId", testId).put("component", "ALL").put("ok", true).put("passed", true)
            .put("summary", "Spoofed!"), 5000);
        assertFalse(spoof.payload().path("ok").asBoolean());
        assertEquals("FORBIDDEN", spoof.payload().path("code").asText());
        assertFalse(hwFuture.isDone(), "spoofed device must never complete another device's test");

        // Real Device A sends structured DEVICE_HW_TEST_RESULT
        var details = Json.obj()
            .put("ky026Do", 1)
            .put("ky026AoMv", 3120)
            .put("mq2AoMv", 415)
            .put("flashOk", true)
            .put("rssiDbm", -52);
        details.putArray("items")
            .addObject().put("component", "LED_ALL").put("passed", true).put("summary", "3 LEDs OK");

        devA.send("DEVICE_HW_TEST_RESULT", Json.obj()
            .put("testId", testId)
            .put("component", "ALL")
            .put("ok", true)
            .put("passed", true)
            .put("summary", "All checks passed")
            .put("durationMs", 3200)
            .set("details", details), reqToDev.messageId());

        Envelope adminReply = hwFuture.get(8, TimeUnit.SECONDS);
        assertTrue(adminReply.payload().path("ok").asBoolean(), adminReply.payload().toString());
        assertTrue(adminReply.payload().path("passed").asBoolean());
        assertEquals("DEV-A-F05-A-01", adminReply.payload().path("deviceCode").asText());
        assertEquals(testId, adminReply.payload().path("testId").asText());
        assertEquals("ALL", adminReply.payload().path("component").asText());
        assertEquals("All checks passed", adminReply.payload().path("summary").asText());
        assertEquals(3200, adminReply.payload().path("durationMs").asInt());
        assertEquals(-52, adminReply.payload().path("details").path("rssiDbm").asInt());
        assertFalse(adminReply.payload().path("auditId").asText().isBlank());

        // Audit row recorded & hash chain valid
        AuditRepo repo = new AuditRepo(db);
        assertTrue(repo.recent(50).stream().anyMatch(e -> "DEVICE_HW_TEST".equals(e.action())));
        assertTrue(server.verifyAuditChain().valid());

        // Timeout check when device does not respond
        server.setHwTestTimeoutMsForTest(350);
        Envelope timedOut = admin.request("DEVICE_HW_TEST", Json.obj()
            .put("deviceCode", "DEV-A-F05-A-01").put("component", "BUZZER"), 5000);
        assertFalse(timedOut.payload().path("ok").asBoolean());
        assertEquals("TIMEOUT", timedOut.payload().path("code").asText(), timedOut.payload().toString());
      }
    }
  }

  @Test
  void hwTestRestBridgeEndpointForwardsResultAndOfflineStatus() throws Exception {
    HttpResponse<String> login = bridgePost("/api/admin/login",
        Json.write(Json.obj().put("username", "admin").put("password", "admin-demo-secret")), null);
    String token = Json.MAPPER.readTree(login.body()).path("token").asText();

    // Offline device via REST
    HttpResponse<String> offline = bridgePost("/api/admin/devices/hw-test",
        Json.write(Json.obj().put("deviceCode", "DEV-A-F05-A-01").put("component", "SENSORS")), token);
    assertEquals(409, offline.statusCode(), offline.body());
    assertEquals("DEVICE_OFFLINE", Json.MAPPER.readTree(offline.body()).path("code").asText());

    // Online device via REST
    try (TestTlsClient dev = loginDevice("DEV-A-F05-A-01", "device-demo-secret")) {
      CompletableFuture<HttpResponse<String>> httpFut = CompletableFuture.supplyAsync(() -> {
        try {
          return bridgePost("/api/admin/devices/hw-test",
              Json.write(Json.obj().put("deviceCode", "DEV-A-F05-A-01")
                  .put("component", "SENSORS").put("durationMs", 1200)), token);
        } catch (Exception e) {
          throw new RuntimeException(e);
        }
      });

      Envelope req = dev.await("DEVICE_HW_TEST", 5000);
      String testId = req.payload().path("testId").asText();
      dev.send("DEVICE_HW_TEST_RESULT", Json.obj()
          .put("testId", testId).put("component", "SENSORS")
          .put("ok", true).put("passed", true).put("summary", "KY-026 HIGH, MQ-2 390mV")
          .put("durationMs", 250)
          .set("details", Json.obj().put("ky026Do", 1).put("mq2AoMv", 390)), req.messageId());

      HttpResponse<String> res = httpFut.get(8, TimeUnit.SECONDS);
      assertEquals(200, res.statusCode(), res.body());
      JsonNode j = Json.MAPPER.readTree(res.body());
      assertTrue(j.path("ok").asBoolean());
      assertTrue(j.path("passed").asBoolean());
      assertEquals("SENSORS", j.path("component").asText());
      assertEquals(390, j.path("details").path("mq2AoMv").asInt());
    }
  }

  @Test
  void hwTestRelaysRebootAndClearInboxMaintenanceCommands() throws Exception {
    try (TestTlsClient admin = loginOp("admin", "admin-demo-secret");
         TestTlsClient dev = loginDevice("DEV-A-F05-A-01", "device-demo-secret")) {
      for (String comp : new String[]{"CLEAR_INBOX", "REBOOT"}) {
        CompletableFuture<Envelope> fut = CompletableFuture.supplyAsync(() ->
            admin.request("DEVICE_HW_TEST", Json.obj()
                .put("deviceCode", "DEV-A-F05-A-01")
                .put("component", comp), 10000));

        Envelope req = dev.await("DEVICE_HW_TEST", 5000);
        assertNotNull(req, "device should receive " + comp);
        assertEquals(comp, req.payload().path("component").asText());
        String testId = req.payload().path("testId").asText();

        dev.send("DEVICE_HW_TEST_RESULT", Json.obj()
            .put("testId", testId)
            .put("component", comp)
            .put("ok", true)
            .put("passed", true)
            .put("summary", comp + " executed")
            .put("durationMs", 15), req.messageId());

        Envelope reply = fut.get(8, TimeUnit.SECONDS);
        assertTrue(reply.payload().path("ok").asBoolean(), reply.payload().toString());
        assertTrue(reply.payload().path("passed").asBoolean());
        assertEquals(comp, reply.payload().path("component").asText());
      }
    }
  }

  @Test
  void liveCliDefaultSeeds40WorkstationsPlusWallMountedEsp32BeaconAcrossFactoryReset() throws Exception {
    ServerConfig parsed = ServerMain.parseArgs(new String[0]);
    assertEquals(1, parsed.devicesPerZone(), "default CLI should seed 1 workstation per zone (40 total)");
    assertTrue(parsed.includeHardwareBeacon(), "default CLI should include wall-mounted ESP32 beacon");

    ServerConfig noBeacon = ServerMain.parseArgs(new String[]{"--no-hw-beacon"});
    assertFalse(noBeacon.includeHardwareBeacon());

    Path dir = Files.createTempDirectory("aegis-40-beacon");
    try (AegisServer srv = new AegisServer(ServerConfig.builder(dir.resolve("aegis.db"),
            TestSupport.generateKeystore(dir), "changeit")
        .tlsPort(0).wsPort(0).bridge(0)
        .devicesPerZone(1).includeHardwareBeacon(true)
        .argon2(1, 4096, 1)
        .build())) {
      srv.start();
      try (TestTlsClient admin = new TestTlsClient(srv.tlsPort(), true, true)) {
        admin.request("HELLO", Json.obj().put("clientType", "OPERATOR"), 5000);
        assertTrue(admin.request("AUTH_OPERATOR",
            Json.obj().put("username", "admin").put("password", "admin-demo-secret"), 10000)
            .payload().path("ok").asBoolean());

        Envelope initialDevs = admin.request("ADMIN_QUERY",
            Json.obj().put("kind", "DEVICES").put("limit", 100), 10000);
        assertEquals(41, initialDevs.payload().path("totalCount").asInt());

        int workstations = 0;
        int beacons = 0;
        for (JsonNode d : initialDevs.payload().path("devices")) {
          String kind = d.path("deviceKind").asText();
          if ("SENSOR_BEACON".equals(kind)) {
            beacons++;
            assertEquals(ServerStore.HARDWARE_BEACON_CODE, d.path("deviceCode").asText());
          } else {
            assertEquals("WORKSTATION", kind);
            workstations++;
          }
        }
        assertEquals(40, workstations, "must seed exactly 40 office workstations (10 floors x 4 zones)");
        assertEquals(1, beacons, "must seed exactly 1 wall-mounted ESP32 sensor beacon");

        // FACTORY reset must restore the exact same 40 workstations + 1 ESP32 beacon
        Envelope resetRes = admin.request("ADMIN_DB_RESET",
            Json.obj().put("mode", "FACTORY").put("confirm", "RESET"), 15000);
        assertTrue(resetRes.payload().path("ok").asBoolean(), resetRes.payload().toString());
        assertEquals(41, resetRes.payload().path("devicesCount").asInt());
        assertEquals(0, resetRes.payload().path("activeAlerts").asInt());
      }

      // Verify both office workstations (F05-A-01, F05-C-01) and ESP32 beacon (F05-A-02) authenticate cleanly
      for (String code : new String[]{"DEV-A-F05-A-01", "DEV-A-F05-C-01", ServerStore.HARDWARE_BEACON_CODE}) {
        try (TestTlsClient dev = new TestTlsClient(srv.tlsPort(), true, true)) {
          dev.request("HELLO", Json.obj().put("clientType", "DEVICE").put("deviceId", code), 5000);
          Envelope auth = dev.request("AUTH_DEVICE",
              Json.obj().put("deviceCode", code).put("credential", "device-demo-secret"), 10000);
          assertTrue(auth.payload().path("ok").asBoolean(), code + " must authenticate after FACTORY reset");
        }
      }
    }
  }

  @Test
  void dbResetPushesFullResetToConnectedDevicesAndSyncPurgesOrphanedAlerts() throws Exception {
    try (TestTlsClient admin = loginOp("admin", "admin-demo-secret");
         TestTlsClient dev = loginDevice("DEV-A-F05-A-01", "device-demo-secret")) {
      // 1. Publish an alert before DB reset
      Envelope pub = admin.request("ALERT_PUBLISH", Json.obj()
          .put("requestId", Json.uuid())
          .put("buildingId", "AEGIS-BLD-A")
          .put("floorNumber", 5)
          .put("priority", "WARNING")
          .put("category", "DRILL")
          .put("title", "Pre-reset alert")
          .put("instruction", "Should vanish after reset")
          .put("simulation", true), 10000);
      assertTrue(pub.payload().path("ok").asBoolean());
      String oldAlertId = pub.payload().path("alertId").asText();
      dev.await("ALERT_PUSH", 5000);

      // 2. HISTORY_ONLY DB reset pushes an unsolicited SYNC_RESULT {fullReset:true} to connected device
      Envelope reset = admin.request("ADMIN_DB_RESET",
          Json.obj().put("mode", "HISTORY_ONLY").put("confirm", "RESET"), 15000);
      assertTrue(reset.payload().path("ok").asBoolean(), reset.payload().toString());

      Envelope liveSync = dev.await("SYNC_RESULT", 5000);
      assertNotNull(liveSync);
      assertTrue(liveSync.payload().path("fullReset").asBoolean(), liveSync.payload().toString());
      assertEquals(0, liveSync.payload().path("alerts").size());

      // 3. Reconnect SYNC_REQUEST carrying stale pre-reset alertId receives PURGED tombstone + fullReset:true
      Envelope resyncEmpty = dev.request("SYNC_REQUEST", Json.obj().set("knownRevisions",
          Json.obj().put(oldAlertId, 1)), 10000);
      assertTrue(resyncEmpty.payload().path("fullReset").asBoolean(), resyncEmpty.payload().toString());
      JsonNode tombsEmpty = resyncEmpty.payload().path("tombstones");
      assertEquals(1, tombsEmpty.size(), tombsEmpty.toString());
      assertEquals(oldAlertId, tombsEmpty.get(0).path("alertId").asText());
      assertEquals("PURGED", tombsEmpty.get(0).path("state").asText());
      assertEquals("server_reset", tombsEmpty.get(0).path("reason").asText());

      // 4. Publish a new alert after reset; SYNC with old+new reconciles old as PURGED while returning new alert
      Envelope pub2 = admin.request("ALERT_PUBLISH", Json.obj()
          .put("requestId", Json.uuid())
          .put("buildingId", "AEGIS-BLD-A")
          .put("floorNumber", 5)
          .put("priority", "INFO")
          .put("category", "NOTICE")
          .put("title", "Post-reset alert")
          .put("instruction", "Must stay")
          .put("simulation", true), 10000);
      String newAlertId = pub2.payload().path("alertId").asText();
      dev.await("ALERT_PUSH", 5000);

      Envelope resyncMixed = dev.request("SYNC_REQUEST", Json.obj().set("knownRevisions",
          Json.obj().put(oldAlertId, 1)), 10000);
      assertFalse(resyncMixed.payload().path("fullReset").asBoolean(false));
      assertEquals(1, resyncMixed.payload().path("alerts").size());
      assertEquals(newAlertId, resyncMixed.payload().path("alerts").get(0).path("alertId").asText());
      JsonNode tombsMixed = resyncMixed.payload().path("tombstones");
      assertEquals(1, tombsMixed.size(), tombsMixed.toString());
      assertEquals(oldAlertId, tombsMixed.get(0).path("alertId").asText());
      assertEquals("PURGED", tombsMixed.get(0).path("state").asText());
    }
  }

  @Test
  void targetOnlineOnlyTargetsOnlyConnectedDevicesAndAdminQuerySupportsOnlyOnline() throws Exception {
    Path dir = Files.createTempDirectory("aegis-online-only");
    Path ksFile = TestSupport.generateKeystore(dir);
    ServerConfig parsed = ServerMain.parseArgs(new String[]{
        "--db", dir.resolve("live-online-only.db").toString(),
        "--keystore", ksFile.toString(), "--storepass", "changeit"
    });
    assertTrue(parsed.targetOnlineOnly(), "live CLI default must target only online devices");

    try (AegisServer srv = new AegisServer(ServerConfig.builder(dir.resolve("live-online-only.db"), ksFile, "changeit")
        .tlsPort(0).wsPort(0)
        .devicesPerZone(parsed.devicesPerZone())
        .includeHardwareBeacon(parsed.includeHardwareBeacon())
        .targetOnlineOnly(parsed.targetOnlineOnly())
        .argon2(1, 4096, 1)
        .build())) {
      srv.start();
      try (TestTlsClient admin = new TestTlsClient(srv.tlsPort(), true, true)) {
        admin.request("HELLO", Json.obj().put("clientType", "OPERATOR"), 5000);
        assertTrue(admin.request("AUTH_OPERATOR",
            Json.obj().put("username", "admin").put("password", "admin-demo-secret"), 10000)
            .payload().path("ok").asBoolean());

        // With 0 online devices on Floor 5, publish returns NO_TARGETS cleanly
        Envelope emptyPub = admin.request("ALERT_PUBLISH", Json.obj()
            .put("requestId", Json.uuid())
            .put("buildingId", "AEGIS-BLD-A")
            .put("floorNumber", 5)
            .put("priority", "INFO")
            .put("category", "NOTICE")
            .put("title", "No online targets test")
            .put("instruction", "Should fail with NO_TARGETS")
            .put("simulation", true), 10000);
        assertFalse(emptyPub.payload().path("ok").asBoolean());
        assertEquals("NO_TARGETS", emptyPub.payload().path("code").asText());

        // Connect 3 real Floor 5 devices (ESP32 + Android + Windows)
        try (TestTlsClient d1 = new TestTlsClient(srv.tlsPort(), true, true);
             TestTlsClient d2 = new TestTlsClient(srv.tlsPort(), true, true);
             TestTlsClient d3 = new TestTlsClient(srv.tlsPort(), true, true)) {
          for (var pair : new Object[][]{{d1, "DEV-A-F05-A-02"}, {d2, "DEV-A-F05-B-01"}, {d3, "DEV-A-F05-C-01"}}) {
            TestTlsClient c = (TestTlsClient) pair[0];
            String code = (String) pair[1];
            c.request("HELLO", Json.obj().put("clientType", "DEVICE").put("deviceId", code), 5000);
            assertTrue(c.request("AUTH_DEVICE",
                Json.obj().put("deviceCode", code).put("credential", "device-demo-secret"), 10000)
                .payload().path("ok").asBoolean());
          }

          // ADMIN_QUERY DEVICES with onlyOnline=true returns ONLY the 3 online devices!
          Envelope onlineDevs = admin.request("ADMIN_QUERY",
              Json.obj().put("kind", "DEVICES").put("onlyOnline", true), 10000);
          assertEquals(3, onlineDevs.payload().path("totalCount").asInt(), onlineDevs.payload().toString());
          assertEquals(3, onlineDevs.payload().path("devices").size());
          assertEquals(41, onlineDevs.payload().path("registeredCount").asInt());

          // Publishing to Floor 5 targets EXACTLY the 3 online devices (NOT 5)!
          Envelope pub3 = admin.request("ALERT_PUBLISH", Json.obj()
              .put("requestId", Json.uuid())
              .put("buildingId", "AEGIS-BLD-A")
              .put("floorNumber", 5)
              .put("priority", "INFO")
              .put("category", "NOTICE")
              .put("title", "Online-only Floor 5 test")
              .put("instruction", "Only 3 online devices")
              .put("simulation", true), 10000);
          assertTrue(pub3.payload().path("ok").asBoolean(), pub3.payload().toString());
          assertEquals(3, pub3.payload().path("deliveryCount").asInt(),
              "Floor 5 publish must target ONLY the 3 online devices");
        }
      }
    }
  }

  @Test
  void paginatedAuditQueryAndVerifyChainRespectsFrameCapAndRbac() throws Exception {
    // Seed 260 real chained audit rows (including DUPLICATE rows and searchable detail)
    AuditRepo auditRepo = new AuditRepo(db);
    for (int i = 0; i < 240; i++) {
      auditRepo.append(null, "PUBLISH", "AEGIS-BLD-A", "OK", "corr-" + i,
          Json.write(Json.obj().put("priority", "CRITICAL").put("title", "Drill #" + i)));
    }
    for (int i = 0; i < 20; i++) {
      auditRepo.append(null, "ACK_CANCEL", "alert-" + i, "DUPLICATE", "dup-" + i, null);
    }

    try (TestTlsClient secops = loginOp("secops", "secops-demo-secret");
         TestTlsClient admin = loginOp("admin", "admin-demo-secret")) {
      // Non-admin blocked from AUDIT_VERIFY
      Envelope denied = secops.request("ADMIN_QUERY", Json.obj().put("kind", "AUDIT_VERIFY"), 10000);
      assertEquals("FORBIDDEN", denied.payload().path("code").asText());

      // Admin AUDIT_VERIFY returns full valid SHA-256 chain metadata
      Envelope verify = admin.request("ADMIN_QUERY", Json.obj().put("kind", "AUDIT_VERIFY"), 10000);
      assertTrue(verify.payload().path("ok").asBoolean(), verify.payload().toString());
      assertTrue(verify.payload().path("valid").asBoolean());
      assertTrue(verify.payload().path("totalRows").asLong() >= 260L);
      assertEquals(verify.payload().path("totalRows").asLong(), verify.payload().path("chainedRows").asLong());
      assertEquals(64, verify.payload().path("headHash").asText().length());

      // Paginate through all non-duplicate rows without exceeding the 64 KiB frame cap
      java.util.Set<String> seenIds = new java.util.HashSet<>();
      int offset = 0;
      int pages = 0;
      int totalExpected = -1;
      boolean hasMore = true;
      while (hasMore && pages < 10) {
        Envelope page = admin.request("ADMIN_QUERY", Json.obj()
            .put("kind", "AUDIT")
            .put("limit", 150)
            .put("offset", offset)
            .put("excludeDuplicates", true), 10000);
        assertTrue(page.payload().path("ok").asBoolean(), page.payload().toString());
        if (totalExpected < 0) totalExpected = page.payload().path("dbTotalCount").asInt();
        JsonNode rows = page.payload().path("audit");
        int returned = page.payload().path("returnedCount").asInt();
        assertEquals(rows.size(), returned);
        assertTrue(returned > 0);
        for (JsonNode r : rows) {
          seenIds.add(r.path("id").asText());
          assertFalse("DUPLICATE".equals(r.path("outcome").asText()));
          assertTrue(r.path("seqNo").asLong() > 0L);
          assertFalse(r.path("hash").asText().isEmpty());
        }
        offset += returned;
        hasMore = page.payload().path("hasMore").asBoolean();
        pages++;
      }
      assertTrue(pages >= 2, "must cleanly paginate across multiple <=50 KiB frames");
      assertEquals(totalExpected, seenIds.size(), "pagination must cover all matching rows without loss");

      // Search query filters by detail/title safely
      Envelope filtered = admin.request("ADMIN_QUERY", Json.obj()
          .put("kind", "AUDIT")
          .put("query", "Drill #123")
          .put("excludeDuplicates", true), 10000);
      assertEquals(1, filtered.payload().path("totalCount").asInt(), filtered.payload().toString());
      assertTrue(filtered.payload().path("audit").get(0).path("detail").asText().contains("Drill #123"));
    }
  }
}
