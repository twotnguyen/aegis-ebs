package aegis.server;

import aegis.protocol.Envelope;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * TDD security regression tests for Wave B Pass 2:
 * SRV-01 (hardware-beacon gate for MANUAL_EVAC / SENSOR_FIRE / SENSOR_GAS + unified dedup/cooldown + webclient rejection),
 * SRV-03 (FLOOR_MANAGER blocked from firing BUILDING-scoped SENSOR_COUNTDOWN_FIRE),
 * SRV-07 (telemetry string clamping, strict TELEMETRY_MAX cap, HW_TEST_RESULT details truncation, STATUS_SUBSCRIBE frame cap),
 * SRV-09 (ADMIN_DB_RESET disabled when seedDemo=false unless allowDbReset=true; FACTORY blocked when uniqueDeviceSecrets or !seedDemo),
 * SRV-13 (per-device DEVICE_SOS rate limit + bounded dedup map + FanoutEngine cancelAlert ledger/dedup cleanup),
 * SRV-14 (FLOOR_MANAGER liveEvents scoping + /api/admin/audit/verify via TLS revocation check + per-user session cap).
 */
class WaveBPass2SecurityTest {

  @TempDir
  Path tmp;

  private static Envelope authDevice(TestTlsClient c, String code, String secret) throws Exception {
    c.request("HELLO", Json.obj().put("clientType", "DEVICE"), 5000);
    Envelope res = c.request("AUTH_DEVICE",
        Json.obj().put("deviceCode", code).put("credential", secret), 10000);
    assertTrue(res.payload().path("ok").asBoolean(false), res.payload().toString());
    return res;
  }

  private static Envelope authOperator(TestTlsClient c, String user, String pass) throws Exception {
    c.request("HELLO", Json.obj().put("clientType", "OPERATOR"), 5000);
    Envelope res = c.request("AUTH_OPERATOR",
        Json.obj().put("username", user).put("password", pass), 10000);
    assertTrue(res.payload().path("ok").asBoolean(false), res.payload().toString());
    return res;
  }

  private static HttpResponse<String> post(HttpClient http, String url, String body, String bearer) throws Exception {
    HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url))
        .header("Content-Type", "application/json")
        .header("Origin", "http://localhost:5173")
        .POST(HttpRequest.BodyPublishers.ofString(body));
    if (bearer != null) b.header("Authorization", "Bearer " + bearer);
    return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
  }

  // ---- SRV-01: Hardware beacon gate + unified MANUAL_EVAC dedup/cooldown + webclient block ----

  @Test
  void workstationCannotTriggerManualEvacOrSensorAutoEscalationAndWebBridgeRejectsThem() throws Exception {
    Path dir = Files.createTempDirectory(tmp, "srv01-beacon-gate");
    ServerConfig cfg = ServerConfig.builder(
            dir.resolve("aegis.db"), TestSupport.generateKeystore(dir), "changeit")
        .tlsPort(0).tlsBindHost("127.0.0.1").wsPort(0).bridge(0)
        .devicesPerZone(1).includeHardwareBeacon(true).argon2(1, 4096, 1)
        .sensorAutoPolicy(SensorAutoEscalator.Mode.INSTANT, 5, 60,
            SensorAutoEscalator.ScopeMode.BUILDING, SensorAutoEscalator.ScopeMode.FLOOR)
        .build();
    try (AegisServer srv = new AegisServer(cfg)) {
      srv.start();
      try (TestTlsClient workstation = new TestTlsClient(srv.tlsPort(), true, true);
           TestTlsClient beacon = new TestTlsClient(srv.tlsPort(), true, true);
           TestTlsClient op = new TestTlsClient(srv.tlsPort(), true, true)) {
      String wsId = authDevice(workstation, "DEV-A-F05-A-01", "device-demo-secret")
          .payload().path("deviceId").asText();
      String beaconId = authDevice(beacon, ServerStore.HARDWARE_BEACON_CODE, "device-demo-secret")
          .payload().path("deviceId").asText();
      authOperator(op, "admin", "admin-demo-secret");

      // 1. Workstation trying MANUAL_EVAC, "button held 3s", and SENSOR_FIRE MUST NOT broadcast any alert!
      Envelope wsEvac = workstation.request("DEVICE_SOS", Json.obj()
          .put("deviceId", wsId).put("reportType", "SOS").put("category", "MANUAL_EVAC")
          .put("note", "spoofed evac"), 5000);
      assertEquals("DENIED", wsEvac.payload().path("sensorAutoAction").asText(), wsEvac.payload().toString());

      // Second workstation tests legacy "button held 3s" note path independently (without hitting first workstation's dedup)
      try (TestTlsClient ws2 = new TestTlsClient(srv.tlsPort(), true, true)) {
        String ws2Id = authDevice(ws2, "DEV-A-F02-A-01", "device-demo-secret")
            .payload().path("deviceId").asText();
        Envelope wsHold = ws2.request("DEVICE_SOS", Json.obj()
            .put("deviceId", ws2Id).put("reportType", "SOS").put("category", "X1")
            .put("note", "button held 3s"), 5000);
        assertEquals("DENIED", wsHold.payload().path("sensorAutoAction").asText(), wsHold.payload().toString());
      }

      Envelope wsFire = workstation.request("DEVICE_SOS", Json.obj()
          .put("deviceId", wsId).put("reportType", "SOS").put("category", "SENSOR_FIRE")
          .put("note", "spoofed flame"), 5000);
      assertEquals("DENIED", wsFire.payload().path("sensorAutoAction").asText(), wsFire.payload().toString());

      Envelope st0 = op.request("STATUS_SUBSCRIBE", Json.obj(), 5000);
      assertEquals(0, st0.payload().path("activeAlerts").size(),
          "workstation SOS must never trigger auto-escalation or MANUAL_EVAC");

      // 2. WebDeviceBridge (/api/device/sos) rejects MANUAL_EVAC, SENSOR_FIRE, and "button held 3s" with 400
      HttpClient http = HttpClient.newHttpClient();
      String base = "http://127.0.0.1:" + srv.bridgePort();
      HttpResponse<String> loginRes = post(http, base + "/api/device/login",
          Json.write(Json.obj().put("deviceCode", "DEV-A-F01-A-01").put("secret", "device-demo-secret")), null);
      assertEquals(200, loginRes.statusCode(), loginRes.body());
      String devToken = Json.MAPPER.readTree(loginRes.body()).path("token").asText();

      assertEquals(400, post(http, base + "/api/device/sos",
          Json.write(Json.obj().put("reportType", "SOS").put("category", "MANUAL_EVAC")), devToken).statusCode());
      assertEquals(400, post(http, base + "/api/device/sos",
          Json.write(Json.obj().put("reportType", "SOS").put("category", "SENSOR_FIRE")), devToken).statusCode());
      assertEquals(400, post(http, base + "/api/device/sos",
          Json.write(Json.obj().put("reportType", "SOS").put("note", "button held 3s")), devToken).statusCode());

      // 3. Hardware beacon CAN trigger MANUAL_EVAC once, but varying category with "button held 3s" deduplicates!
      Envelope b1 = beacon.request("DEVICE_SOS", Json.obj()
          .put("deviceId", beaconId).put("reportType", "SOS").put("category", "CAT_A")
          .put("note", "button held 3s"), 5000);
      assertEquals("ESCALATED", b1.payload().path("sensorAutoAction").asText(), b1.payload().toString());
      Envelope b2 = beacon.request("DEVICE_SOS", Json.obj()
          .put("deviceId", beaconId).put("reportType", "SOS").put("category", "CAT_B")
          .put("note", "button held 3s"), 5000);
      assertTrue(b2.payload().path("duplicate").asBoolean(false),
          "varying category on button held 3s must deduplicate on unified MANUAL_EVAC key: " + b2.payload());
      Envelope st1 = op.request("STATUS_SUBSCRIBE", Json.obj(), 5000);
      assertEquals(1, st1.payload().path("activeAlerts").size());
      }
    }
  }

  // ---- SRV-03: FLOOR_MANAGER blocked from firing BUILDING-scoped countdown ----

  @Test
  void floorManagerCannotFireBuildingScopedSensorCountdownOnOwnFloor() throws Exception {
    Path dir = Files.createTempDirectory(tmp, "srv03-countdown-rbac");
    ServerConfig cfg = ServerConfig.builder(
            dir.resolve("aegis.db"), TestSupport.generateKeystore(dir), "changeit")
        .tlsPort(0).tlsBindHost("127.0.0.1").wsPort(0)
        .devicesPerZone(1).includeHardwareBeacon(true).argon2(1, 4096, 1)
        .sensorAutoPolicy(SensorAutoEscalator.Mode.COUNTDOWN, 30, 0,
            SensorAutoEscalator.ScopeMode.BUILDING, SensorAutoEscalator.ScopeMode.FLOOR)
        .build();
    try (AegisServer srv = new AegisServer(cfg)) {
      srv.start();
      try (TestTlsClient admin = new TestTlsClient(srv.tlsPort(), true, true);
           TestTlsClient floor7 = new TestTlsClient(srv.tlsPort(), true, true)) {
        authOperator(admin, "admin", "admin-demo-secret");
        authOperator(floor7, "floor7", "floor7-demo-secret");

        // Enroll a hardware beacon on Floor 7
        Envelope enrolled = admin.request("ADMIN_DEVICE_ENROLL", Json.obj()
            .put("deviceCode", "BEACON-F07-A").put("floorNumber", 7).put("zoneCode", "A")
            .put("secret", "BeaconF7!Secret"), 10000);
        assertTrue(enrolled.payload().path("ok").asBoolean(false), enrolled.payload().toString());

        try (TestTlsClient beacon7 = new TestTlsClient(srv.tlsPort(), true, true)) {
          String b7Id = authDevice(beacon7, "BEACON-F07-A", "BeaconF7!Secret")
              .payload().path("deviceId").asText();

          // Fire sensor on Floor 7 arms a BUILDING-scoped countdown
          Envelope fireSos = beacon7.request("DEVICE_SOS", Json.obj()
              .put("deviceId", b7Id).put("reportType", "SOS").put("category", "SENSOR_FIRE")
              .put("note", "KY-026 Floor 7"), 5000);
          assertEquals("COUNTDOWN_ARMED", fireSos.payload().path("sensorAutoAction").asText());
          String fireRepId = fireSos.payload().path("reportId").asText();

          // floor7 MUST be denied SENSOR_COUNTDOWN_FIRE because targetScope == BUILDING!
          Envelope denied = floor7.request("ADMIN_QUERY", Json.obj()
              .put("kind", "SENSOR_COUNTDOWN_FIRE").put("reportId", fireRepId), 5000);
          assertFalse(denied.payload().path("ok").asBoolean(true), denied.payload().toString());
          assertEquals("FORBIDDEN", denied.payload().path("code").asText());

          // Gas sensor on Floor 7 arms a FLOOR-scoped countdown -> floor7 CAN fire it!
          Envelope gasSos = beacon7.request("DEVICE_SOS", Json.obj()
              .put("deviceId", b7Id).put("reportType", "SOS").put("category", "SENSOR_GAS")
              .put("note", "MQ-2 Floor 7"), 5000);
          assertEquals("COUNTDOWN_ARMED", gasSos.payload().path("sensorAutoAction").asText());
          String gasRepId = gasSos.payload().path("reportId").asText();

          Envelope allowed = floor7.request("ADMIN_QUERY", Json.obj()
              .put("kind", "SENSOR_COUNTDOWN_FIRE").put("reportId", gasRepId), 5000);
          assertTrue(allowed.payload().path("ok").asBoolean(false),
              "floor7 should be allowed to fire FLOOR-scoped countdown on floor 7: " + allowed.payload());
        }
      }
    }
  }

  // ---- SRV-07: Oversize telemetry & HW_TEST_RESULT details cannot drop admin TLS ----

  @Test
  void oversizeTelemetryAndHwTestDetailsAreClampedSoAdminSessionStaysAlive() throws Exception {
    Path dir = Files.createTempDirectory(tmp, "srv07-oversize");
    ServerConfig cfg = ServerConfig.builder(
            dir.resolve("aegis.db"), TestSupport.generateKeystore(dir), "changeit")
        .tlsPort(0).tlsBindHost("127.0.0.1").wsPort(0)
        .devicesPerZone(1).argon2(1, 4096, 1).build();
    try (AegisServer srv = new AegisServer(cfg)) {
      srv.start();
      try (TestTlsClient dev = new TestTlsClient(srv.tlsPort(), true, true);
           TestTlsClient admin = new TestTlsClient(srv.tlsPort(), true, true)) {
        String devId = authDevice(dev, "DEV-A-F05-A-01", "device-demo-secret")
            .payload().path("deviceId").asText();
        authOperator(admin, "admin", "admin-demo-secret");

        // 1. Device sends 55 KiB firmwareVersion in HEARTBEAT telemetry
        String hugeFw = "X".repeat(55_000);
        Envelope hbAck = dev.request("HEARTBEAT", Json.obj()
            .put("deviceId", devId)
            .set("telemetry", Json.obj()
                .put("firmwareVersion", hugeFw)
                .put("sensorStage", "S".repeat(5_000))
                .put("ky026Do", "H".repeat(5_000))), 5000);
        assertEquals("HEARTBEAT_ACK", hbAck.type());

        // Admin STATUS_SUBSCRIBE MUST succeed cleanly with clamped telemetry!
        Envelope snap = admin.request("STATUS_SUBSCRIBE", Json.obj(), 5000);
        assertEquals("STATUS_SNAPSHOT", snap.type());
        JsonNode tel = snap.payload().path("deviceTelemetry").get(0);
        assertTrue(tel.path("firmwareVersion").asText().length() <= 64,
            "firmwareVersion must be clamped <= 64 chars");
        assertTrue(tel.path("sensorStage").asText().length() <= 32,
            "sensorStage must be clamped <= 32 chars");
        assertTrue(tel.path("ky026Do").asText().length() <= 16,
            "ky026Do must be clamped <= 16 chars");

        // 2. Strict TELEMETRY_MAX cap even when all entries belong to online or distinct devices
        for (int i = 0; i < StatusFeedService.TELEMETRY_MAX + 20; i++) {
          srv.statusFeed().recordDeviceTelemetry("synthetic-dev-" + i,
              Json.obj().put("firmwareVersion", "1.0"));
        }
        assertTrue(srv.statusFeed().snapshot().path("deviceTelemetry").size() <= StatusFeedService.TELEMETRY_MAX,
            "deviceTelemetry must never exceed TELEMETRY_MAX");

        // 3. Device sends 58 KiB DEVICE_HW_TEST_RESULT.details -> admin reply succeeds & stays connected
        Thread devResponder = Thread.ofVirtual().start(() -> {
          try {
            Envelope req = dev.await("DEVICE_HW_TEST", 5000);
            String testId = req.payload().path("testId").asText();
            dev.request("DEVICE_HW_TEST_RESULT", Json.obj()
                .put("testId", testId)
                .put("ok", true)
                .put("passed", true)
                .put("summary", "S".repeat(2_000))
                .set("details", Json.obj().put("blob", "B".repeat(58_000))), 5000);
          } catch (Exception ignored) { }
        });
        Envelope hwReply = admin.request("DEVICE_HW_TEST", Json.obj()
            .put("deviceCode", "DEV-A-F05-A-01").put("component", "SENSORS"), 8000);
        devResponder.join(5000);
        assertTrue(hwReply.payload().path("ok").asBoolean(false), hwReply.payload().toString());
        assertTrue(hwReply.payload().path("summary").asText().length() <= 512);
        assertFalse(admin.isClosed(), "admin TLS session must remain open after oversized device details");
      }
    }
  }

  // ---- SRV-09: ADMIN_DB_RESET disabled when !seedDemo; FACTORY blocked on uniqueDeviceSecrets ----

  @Test
  void adminDbResetIsGatedByAllowDbResetAndUniqueDeviceSecrets() throws Exception {
    Path dir = Files.createTempDirectory(tmp, "srv09-db-reset");
    Path ks = TestSupport.generateKeystore(dir);

    // Case A: uniqueDeviceSecrets=true -> FACTORY reset MUST be FORBIDDEN, HISTORY_ONLY allowed
    ServerConfig uniqCfg = ServerConfig.builder(dir.resolve("uniq.db"), ks, "changeit")
        .tlsPort(0).tlsBindHost("127.0.0.1").wsPort(0)
        .devicesPerZone(1).argon2(1, 4096, 1)
        .uniqueDeviceSecrets(true)
        .build();
    try (AegisServer srv = new AegisServer(uniqCfg)) {
      srv.start();
      try (TestTlsClient admin = new TestTlsClient(srv.tlsPort(), true, true)) {
        authOperator(admin, "admin", "admin-demo-secret");
        Envelope factoryDenied = admin.request("ADMIN_DB_RESET",
            Json.obj().put("mode", "FACTORY").put("confirm", "RESET"), 5000);
        assertFalse(factoryDenied.payload().path("ok").asBoolean(true));
        assertEquals("FORBIDDEN", factoryDenied.payload().path("code").asText());

        Envelope histOk = admin.request("ADMIN_DB_RESET",
            Json.obj().put("mode", "HISTORY_ONLY").put("confirm", "RESET"), 5000);
        assertTrue(histOk.payload().path("ok").asBoolean(false), histOk.payload().toString());
      }
    }

    // Case B: allowDbReset=false -> BOTH FACTORY and HISTORY_ONLY MUST be FORBIDDEN
    ServerConfig disabledCfg = ServerConfig.builder(dir.resolve("disabled.db"), ks, "changeit")
        .tlsPort(0).tlsBindHost("127.0.0.1").wsPort(0)
        .devicesPerZone(1).argon2(1, 4096, 1)
        .allowDbReset(false)
        .build();
    try (AegisServer srv = new AegisServer(disabledCfg)) {
      srv.start();
      try (TestTlsClient admin = new TestTlsClient(srv.tlsPort(), true, true)) {
        authOperator(admin, "admin", "admin-demo-secret");
        Envelope denied = admin.request("ADMIN_DB_RESET",
            Json.obj().put("mode", "HISTORY_ONLY").put("confirm", "RESET"), 5000);
        assertFalse(denied.payload().path("ok").asBoolean(true));
        assertEquals("FORBIDDEN", denied.payload().path("code").asText());
      }
    }

    // Case C: ServerMain --no-seed defaults allowDbReset to false unless --allow-db-reset passed
    ServerConfig noSeed = ServerMain.parseArgs(new String[] {"--no-seed"});
    assertFalse(noSeed.allowDbReset(), "--no-seed must default allowDbReset to false");
    ServerConfig noSeedOptIn = ServerMain.parseArgs(new String[] {"--no-seed", "--allow-db-reset"});
    assertTrue(noSeedOptIn.allowDbReset(), "--allow-db-reset must opt in");
  }

  // ---- SRV-13: Per-device DEVICE_SOS rate limit ----------------------------

  @Test
  void deviceSosIsRateLimitedPerDevice() throws Exception {
    Path dir = Files.createTempDirectory(tmp, "srv13-sos-rl");
    ServerConfig cfg = ServerConfig.builder(
            dir.resolve("aegis.db"), TestSupport.generateKeystore(dir), "changeit")
        .tlsPort(0).tlsBindHost("127.0.0.1").wsPort(0)
        .devicesPerZone(1).argon2(1, 4096, 1).build();
    try (AegisServer srv = new AegisServer(cfg)) {
      srv.start();
      try (TestTlsClient dev = new TestTlsClient(srv.tlsPort(), true, true)) {
        String devId = authDevice(dev, "DEV-A-F05-A-01", "device-demo-secret")
            .payload().path("deviceId").asText();
        boolean sawRateLimited = false;
        for (int i = 0; i < 20; i++) {
          Envelope rep = dev.request("DEVICE_SOS", Json.obj()
              .put("deviceId", devId)
              .put("reportType", "FACILITY")
              .put("category", "OTHER")
              .put("note", "spam-" + i), 5000);
          if ("RATE_LIMITED".equals(rep.payload().path("code").asText())) {
            sawRateLimited = true;
            break;
          }
        }
        assertTrue(sawRateLimited, "rapid DEVICE_SOS flood must return RATE_LIMITED");
      }
    }
  }

  // ---- SRV-14: FLOOR_MANAGER liveEvents scoping + audit/verify revocation + per-user cap ----

  @Test
  void floorManagerLiveEventsScopedAuditVerifyChecksRevocationAndNoCrossUserEviction() throws Exception {
    Path dir = Files.createTempDirectory(tmp, "srv14-isolation");
    ServerConfig cfg = ServerConfig.builder(
            dir.resolve("aegis.db"), TestSupport.generateKeystore(dir), "changeit")
        .tlsPort(0).tlsBindHost("127.0.0.1").wsPort(0).bridge(0)
        .devicesPerZone(1).argon2(1, 4096, 1).build();
    try (AegisServer srv = new AegisServer(cfg)) {
      srv.start();
      String base = "http://127.0.0.1:" + srv.bridgePort();
      HttpClient http = HttpClient.newHttpClient();

      // 1. FLOOR_MANAGER (floor7) must NOT see floor 5 DEVICE_ONLINE / ALERT_PUBLISH liveEvents
      try (TestTlsClient f5Dev = new TestTlsClient(srv.tlsPort(), true, true);
           TestTlsClient f7Op = new TestTlsClient(srv.tlsPort(), true, true);
           TestTlsClient secOp = new TestTlsClient(srv.tlsPort(), true, true)) {
        authDevice(f5Dev, "DEV-A-F05-A-01", "device-demo-secret");
        authOperator(secOp, "secops", "secops-demo-secret");
        authOperator(f7Op, "floor7", "floor7-demo-secret");

        secOp.request("ALERT_PUBLISH", Json.obj()
            .put("requestId", "f5-secret-alert").put("floorNumber", 5)
            .put("category", "SECURITY").put("priority", "WARNING")
            .put("title", "Floor 5 Confidential Security Event")
            .put("instruction", "Floor 5 only"), 5000);

        Envelope f7Snap = f7Op.request("STATUS_SUBSCRIBE", Json.obj(), 5000);
        String liveJson = f7Snap.payload().path("liveEvents").toString();
        assertFalse(liveJson.contains("DEV-A-F05-A-01"),
            "floor7 must not see floor 5 device events in liveEvents: " + liveJson);
        assertFalse(liveJson.contains("Floor 5 Confidential Security Event"),
            "floor7 must not see floor 5 alert title in liveEvents: " + liveJson);
      }

      // 2. Per-user session cap: floor7 logging in 35 times must NOT evict secops's session!
      HttpResponse<String> secLogin = post(http, base + "/api/operator/login",
          Json.write(Json.obj().put("username", "secops").put("password", "secops-demo-secret")), null);
      assertEquals(200, secLogin.statusCode());
      String secToken = Json.MAPPER.readTree(secLogin.body()).path("token").asText();

      List<String> f7Tokens = new ArrayList<>();
      for (int i = 0; i < 35; i++) {
        HttpResponse<String> r = post(http, base + "/api/operator/login",
            Json.write(Json.obj().put("username", "floor7").put("password", "floor7-demo-secret")), null);
        assertEquals(200, r.statusCode(), r.body());
        f7Tokens.add(Json.MAPPER.readTree(r.body()).path("token").asText());
      }
      // secops session MUST STILL BE ALIVE (200)!
      HttpResponse<String> secCheck = http.send(
          HttpRequest.newBuilder(URI.create(base + "/api/sensor-policy"))
              .header("Authorization", "Bearer " + secToken).GET().build(),
          HttpResponse.BodyHandlers.ofString());
      assertEquals(200, secCheck.statusCode(),
          "floor7 login flood must never evict secops session: " + secCheck.body());
      // floor7's own oldest token must have been evicted by per-user cap
      HttpResponse<String> f7OldCheck = http.send(
          HttpRequest.newBuilder(URI.create(base + "/api/sensor-policy"))
              .header("Authorization", "Bearer " + f7Tokens.get(0)).GET().build(),
          HttpResponse.BodyHandlers.ofString());
      assertEquals(401, f7OldCheck.statusCode(),
          "floor7 oldest session must be evicted by per-user cap");

      // 3. /api/admin/audit/verify forwards over TLS so a demoted/disabled admin is rejected immediately!
      HttpResponse<String> admLogin = post(http, base + "/api/admin/login",
          Json.write(Json.obj().put("username", "admin").put("password", "admin-demo-secret")), null);
      assertEquals(200, admLogin.statusCode());
      String admToken = Json.MAPPER.readTree(admLogin.body()).path("token").asText();

      // Create second admin, log in, then disable it in DB directly (simulating revocation race before FIN)
      HttpResponse<String> createRes = post(http, base + "/api/admin/users/create",
          Json.write(Json.obj().put("username", "admin2").put("role", "SYSTEM_ADMIN")
              .put("password", "Admin2Pass!99")), admToken);
      assertEquals(200, createRes.statusCode(), createRes.body());
      HttpResponse<String> adm2Login = post(http, base + "/api/admin/login",
          Json.write(Json.obj().put("username", "admin2").put("password", "Admin2Pass!99")), null);
      assertEquals(200, adm2Login.statusCode());
      String adm2Token = Json.MAPPER.readTree(adm2Login.body()).path("token").asText();

      // Disable admin2 directly in DB without closing socket -> MessageRouter.revoked() must reject!
      try (var c = srv.db().open(); var ps = c.prepareStatement("UPDATE users SET enabled=0 WHERE username='admin2'")) {
        ps.executeUpdate();
      }
      HttpResponse<String> verifyRevoked = http.send(
          HttpRequest.newBuilder(URI.create(base + "/api/admin/audit/verify"))
              .header("Authorization", "Bearer " + adm2Token).GET().build(),
          HttpResponse.BodyHandlers.ofString());
      assertTrue(verifyRevoked.statusCode() == 401 || verifyRevoked.statusCode() == 403,
          "disabled admin must be rejected on /api/admin/audit/verify: " + verifyRevoked.statusCode()
              + " " + verifyRevoked.body());
    }
  }
}
