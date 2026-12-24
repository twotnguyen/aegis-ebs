package aegis.server;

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
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * TDD suite for Step 1.2: built-in Java WebBridgeServer (:9445 loopback) forwarding every
 * operator and admin command over real loopback TLS EBSP/2.0, plus JavaFleetManager.
 */
class WebBridgeServerTest {

  private Path tmp;
  private AegisServer server;
  private HttpClient http;

  @BeforeEach
  void start() throws Exception {
    tmp = Files.createTempDirectory("aegis-bridge");
    server = new AegisServer(ServerConfig.builder(tmp.resolve("aegis.db"),
            TestSupport.generateKeystore(tmp), "changeit")
        .tlsPort(0).wsPort(0).bridge(0).devicesPerZone(2).argon2(1, 4096, 1).build());
    server.start();
    http = HttpClient.newHttpClient();
  }

  @AfterEach
  void stop() {
    if (server != null) server.close();
  }

  private String base() {
    return "http://127.0.0.1:" + server.bridgePort();
  }

  private HttpResponse<String> get(String path, String bearer) throws Exception {
    HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base() + path)).GET();
    if (bearer != null) b.header("Authorization", "Bearer " + bearer);
    return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
  }

  private HttpResponse<String> post(String path, String json, String bearer, String origin) throws Exception {
    HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base() + path))
        .header("Content-Type", "application/json")
        .POST(HttpRequest.BodyPublishers.ofString(json));
    if (bearer != null) b.header("Authorization", "Bearer " + bearer);
    if (origin != null) b.header("Origin", origin);
    return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
  }

  @Test
  void healthAndTemplatesReturnJavaBridgeAndRealSops() throws Exception {
    HttpResponse<String> health = get("/api/health", null);
    assertEquals(200, health.statusCode());
    JsonNode h = Json.MAPPER.readTree(health.body());
    assertTrue(h.path("ok").asBoolean());
    assertEquals("java-ebsp-bridge", h.path("mode").asText());

    HttpResponse<String> tpls = get("/api/templates", null);
    assertEquals(200, tpls.statusCode());
    JsonNode t = Json.MAPPER.readTree(tpls.body());
    assertTrue(t.path("ok").asBoolean());
    assertTrue(t.path("templates").size() >= 8);
    assertEquals(40, t.path("zones").size());
  }

  @Test
  void foreignOriginPostIsRefusedWith403() throws Exception {
    HttpResponse<String> r = post("/api/fleet/stop", "{}", null, "https://evil.example");
    assertEquals(403, r.statusCode());
  }

  @Test
  void publishUpdateAlertStatusAndAllClearGoThroughLoopbackTls() throws Exception {
    // Forbidden operator rejected over TLS
    HttpResponse<String> denied = post("/api/publish",
        Json.write(Json.obj().put("username", "floor7").put("password", "floor7-demo-secret")
            .put("floor", 5).put("zone", "A").put("category", "FIRE").put("priority", "CRITICAL")
            .put("title", "No permission").put("instruction", "Should fail")),
        null, "http://localhost:5173");
    assertEquals(403, denied.statusCode());

    // Admin publishes
    HttpResponse<String> pub = post("/api/publish",
        Json.write(Json.obj().put("username", "admin").put("password", "admin-demo-secret")
            .put("floor", 5).put("zone", "A").put("category", "POWER_OUTAGE").put("priority", "WARNING")
            .put("title", "Cup dien tang 5").put("instruction", "Luu du lieu")),
        null, "http://localhost:5173");
    assertEquals(200, pub.statusCode(), pub.body());
    JsonNode pubJson = Json.MAPPER.readTree(pub.body());
    assertTrue(pubJson.path("ok").asBoolean());
    String alertId = pubJson.path("alertId").asText();
    assertFalse(alertId.isBlank());

    // Update revision 2
    HttpResponse<String> upd = post("/api/update",
        Json.write(Json.obj().put("username", "admin").put("password", "admin-demo-secret")
            .put("alertId", alertId).put("title", "Cup dien tang 5 (cap nhat)")
            .put("instruction", "Du kien co dien sau 15 phut")),
        null, "http://localhost:5173");
    assertEquals(200, upd.statusCode(), upd.body());
    assertEquals(2, Json.MAPPER.readTree(upd.body()).path("revision").asInt());

    // Alert status roll-call
    HttpResponse<String> st = post("/api/alert-status",
        Json.write(Json.obj().put("username", "admin").put("password", "admin-demo-secret")
            .put("alertId", alertId)),
        null, "http://localhost:5173");
    assertEquals(200, st.statusCode(), st.body());
    JsonNode stJson = Json.MAPPER.readTree(st.body());
    assertTrue(stJson.path("targeted").asInt() >= 1);
    assertEquals(stJson.path("targeted").asInt(), stJson.path("unconfirmed").size());

    // All-Clear cancels old alert AND publishes INFO ALL_CLEAR notice
    HttpResponse<String> ac = post("/api/all-clear",
        Json.write(Json.obj().put("username", "admin").put("password", "admin-demo-secret")
            .put("alertId", alertId).put("floor", 5).put("zone", "A").put("sendNotice", true)),
        null, "http://localhost:5173");
    assertEquals(200, ac.statusCode(), ac.body());
    JsonNode acJson = Json.MAPPER.readTree(ac.body());
    assertTrue(acJson.path("ok").asBoolean());
    assertEquals(alertId, acJson.path("cancelledAlertId").asText());
    assertFalse(acJson.path("allClearAlertId").asText().isBlank());
  }

  @Test
  void adminEndpointsAuthenticateAndEnrollAndToggleOverTls() throws Exception {
    // Non-admin refused
    HttpResponse<String> nonAdmin = post("/api/admin/login",
        Json.write(Json.obj().put("username", "secops").put("password", "secops-demo-secret")),
        null, "http://localhost:5173");
    assertEquals(403, nonAdmin.statusCode());

    // Admin login
    HttpResponse<String> login = post("/api/admin/login",
        Json.write(Json.obj().put("username", "admin").put("password", "admin-demo-secret")),
        null, "http://localhost:5173");
    assertEquals(200, login.statusCode(), login.body());
    String token = Json.MAPPER.readTree(login.body()).path("token").asText();
    assertFalse(token.isBlank());

    // Overview, users, devices, audit
    assertEquals(200, get("/api/admin/overview", token).statusCode());
    assertEquals(200, get("/api/admin/users", token).statusCode());
    assertEquals(200, get("/api/admin/devices", token).statusCode());
    assertEquals(200, get("/api/admin/audit?limit=10", token).statusCode());

    // Enroll a new device
    HttpResponse<String> enroll = post("/api/admin/devices/enroll",
        Json.write(Json.obj().put("deviceCode", "DEV-A-F05-C-77").put("floorNumber", 5).put("zoneCode", "C")),
        token, "http://localhost:5173");
    assertEquals(200, enroll.statusCode(), enroll.body());
    JsonNode ej = Json.MAPPER.readTree(enroll.body());
    assertTrue(ej.path("ok").asBoolean());
    assertTrue(ej.path("oneTimeSecret").asText().length() >= 16);

    // Toggle user off & back on
    HttpResponse<String> off = post("/api/admin/users/toggle",
        Json.write(Json.obj().put("username", "floor7").put("enabled", false)),
        token, "http://localhost:5173");
    assertEquals(200, off.statusCode(), off.body());
    HttpResponse<String> on = post("/api/admin/users/toggle",
        Json.write(Json.obj().put("username", "floor7").put("enabled", true)),
        token, "http://localhost:5173");
    assertEquals(200, on.statusCode(), on.body());
  }

  @Test
  void javaFleetEnablesDisabledDemoDevicesAndRestoresThemOnStop() throws Exception {
    // Simulate `./run demo reset`: disable all devices except Floor 5 demo trio
    try (Connection c = server.db().open(); Statement s = c.createStatement()) {
      s.executeUpdate("UPDATE devices SET enabled = device_code IN ('DEV-A-F05-A-01','DEV-A-F05-A-02','DEV-A-F05-B-01')");
    }
    server.store().ensureRealWorldMetadata(server.config().buildingId());

    // Start Java fleet with operator credentials (6 devices, silent on floor 1) — must NOT fail with AUTH_FAILED!
    HttpResponse<String> started = post("/api/fleet/start",
        Json.write(Json.obj().put("username", "admin").put("password", "admin-demo-secret")
            .put("count", 6).put("silentFloor", 1)),
        null, "http://localhost:5173");
    assertEquals(200, started.statusCode(), started.body());
    JsonNode sj = Json.MAPPER.readTree(started.body());
    assertTrue(sj.path("ok").asBoolean());
    assertEquals(6, sj.path("online").asInt());
    assertEquals("DEV-A-F01-A-01", sj.path("silentCode").asText());

    // Stop fleet with operator credentials -> temporary simulation devices disabled again
    HttpResponse<String> stopped = post("/api/fleet/stop",
        Json.write(Json.obj().put("username", "admin").put("password", "admin-demo-secret")),
        null, "http://localhost:5173");
    assertEquals(200, stopped.statusCode(), stopped.body());
    assertEquals(6, Json.MAPPER.readTree(stopped.body()).path("stopped").asInt());
    assertFalse(server.store().deviceEnabled(server.store().deviceIdByCode("DEV-A-F01-A-01").orElseThrow()));
    assertTrue(server.store().deviceEnabled(server.store().deviceIdByCode("DEV-A-F05-A-01").orElseThrow()));
  }

  @Test
  void missingFieldReturns400JsonInsteadOfDisconnect() throws Exception {
    HttpResponse<String> res = post("/api/publish",
        Json.write(Json.obj().put("username", "admin").put("password", "admin-demo-secret")),
        null, "http://localhost:5173");
    assertEquals(400, res.statusCode(), res.body());
    JsonNode j = Json.MAPPER.readTree(res.body());
    assertFalse(j.path("ok").asBoolean());
    assertTrue(j.path("error").asText().contains("title"), res.body());
  }

  @Test
  void wrongPasswordReturns401JsonAndDoesNotStartFleet() throws Exception {
    HttpResponse<String> res = post("/api/publish",
        Json.write(Json.obj().put("username", "admin").put("password", "wrong-password")
            .put("title", "Should not start fleet").put("silent", true).put("floor", 5)),
        null, "http://localhost:5173");
    assertEquals(401, res.statusCode(), res.body());
    JsonNode j = Json.MAPPER.readTree(res.body());
    assertFalse(j.path("ok").asBoolean());
    assertEquals("AUTH_FAILED", j.path("code").asText());

    // Fleet must NOT have been started on failed auth
    JsonNode health = Json.MAPPER.readTree(get("/api/health", null).body());
    assertEquals(0, health.path("fleetCount").asInt(), "wrong password must never start fleet");
  }

  @Test
  void fleetStartAndStopRequireAuthentication() throws Exception {
    // Unauthenticated start & stop -> 401
    HttpResponse<String> noAuthStart = post("/api/fleet/start",
        Json.write(Json.obj().put("count", 2)), null, "http://localhost:5173");
    assertEquals(401, noAuthStart.statusCode(), noAuthStart.body());

    HttpResponse<String> noAuthStop = post("/api/fleet/stop", "{}", null, "http://localhost:5173");
    assertEquals(401, noAuthStop.statusCode(), noAuthStop.body());

    // Employee credentials -> 403
    HttpResponse<String> empStart = post("/api/fleet/start",
        Json.write(Json.obj().put("username", "employee").put("password", "employee-demo-secret")
            .put("count", 2)),
        null, "http://localhost:5173");
    assertEquals(403, empStart.statusCode(), empStart.body());

    // Valid Bearer adminToken -> 200
    HttpResponse<String> login = post("/api/admin/login",
        Json.write(Json.obj().put("username", "admin").put("password", "admin-demo-secret")),
        null, "http://localhost:5173");
    String token = Json.MAPPER.readTree(login.body()).path("token").asText();
    HttpResponse<String> bearerStart = post("/api/fleet/start",
        Json.write(Json.obj().put("count", 2).put("silentFloor", 1)),
        token, "http://localhost:5173");
    assertEquals(200, bearerStart.statusCode(), bearerStart.body());
    HttpResponse<String> bearerStop = post("/api/fleet/stop", "{}", token, "http://localhost:5173");
    assertEquals(200, bearerStop.statusCode(), bearerStop.body());
  }

  @Test
  void adminSessionSurvivesPastThreeHeartbeatsAndEvicts401OnSocketDrop() throws Exception {
    Path fastTmp = Files.createTempDirectory("aegis-bridge-hb");
    try (AegisServer fast = new AegisServer(ServerConfig.builder(fastTmp.resolve("aegis.db"),
            TestSupport.generateKeystore(fastTmp), "changeit")
        .tlsPort(0).wsPort(0).bridge(0).devicesPerZone(1)
        .heartbeat(250, 3).argon2(1, 4096, 1).build())) {
      fast.start();
      String fastBase = "http://127.0.0.1:" + fast.bridgePort();

      HttpResponse<String> login = http.send(HttpRequest.newBuilder(URI.create(fastBase + "/api/admin/login"))
          .header("Content-Type", "application/json")
          .header("Origin", "http://localhost:5173")
          .POST(HttpRequest.BodyPublishers.ofString(
              Json.write(Json.obj().put("username", "admin").put("password", "admin-demo-secret"))))
          .build(), HttpResponse.BodyHandlers.ofString());
      assertEquals(200, login.statusCode(), login.body());
      String token = Json.MAPPER.readTree(login.body()).path("token").asText();

      // Wait well past 3 x heartbeatIntervalMs (3 x 250ms = 750ms)
      TestSupport.sleep(1150);

      HttpResponse<String> stillAlive = http.send(
          HttpRequest.newBuilder(URI.create(fastBase + "/api/admin/overview"))
              .header("Authorization", "Bearer " + token).GET().build(),
          HttpResponse.BodyHandlers.ofString());
      assertEquals(200, stillAlive.statusCode(), "AdminSession must stay alive via background HEARTBEAT_ACK: "
          + stillAlive.body());

      // Forcibly close the server-side operator session -> next request must evict token and return 401
      for (ClientSession s : fast.sessions().all()) {
        if (s.kind() == ClientSession.Kind.OPERATOR) s.close();
      }
      TestSupport.sleep(150);
      HttpResponse<String> evicted = http.send(
          HttpRequest.newBuilder(URI.create(fastBase + "/api/admin/overview"))
              .header("Authorization", "Bearer " + token).GET().build(),
          HttpResponse.BodyHandlers.ofString());
      assertEquals(401, evicted.statusCode(), evicted.body());
      assertTrue(evicted.body().contains("expired"), evicted.body());
    }
  }

  @Test
  void allClearWithoutFloorZoneInfersScopeFromCancelledAlert() throws Exception {
    // Publish on floor 5 zone A (2 seeded devices in F05-A)
    HttpResponse<String> pub = post("/api/publish",
        Json.write(Json.obj().put("username", "admin").put("password", "admin-demo-secret")
            .put("floor", 5).put("zone", "A").put("category", "FIRE").put("priority", "CRITICAL")
            .put("title", "Chay F05-A").put("instruction", "So tan")),
        null, "http://localhost:5173");
    assertEquals(200, pub.statusCode(), pub.body());
    String alertId = Json.MAPPER.readTree(pub.body()).path("alertId").asText();
    int origTargets = Json.MAPPER.readTree(pub.body()).path("deliveryCount").asInt();
    assertEquals(2, origTargets);

    // Call /api/all-clear WITHOUT floor or zone -> must infer F05-A (2 targets, NOT 80 building-wide)
    HttpResponse<String> ac = post("/api/all-clear",
        Json.write(Json.obj().put("username", "admin").put("password", "admin-demo-secret")
            .put("alertId", alertId).put("sendNotice", true)),
        null, "http://localhost:5173");
    assertEquals(200, ac.statusCode(), ac.body());
    JsonNode acJson = Json.MAPPER.readTree(ac.body());
    assertEquals(2, acJson.path("deliveryCount").asInt(),
        "ALL_CLEAR must inherit scope of cancelled alert instead of targeting whole building");
  }

  @Test
  void templatesIncludeFloorsAndGrantApproveAcceptsFloorNumber() throws Exception {
    JsonNode t = Json.MAPPER.readTree(get("/api/templates", null).body());
    assertEquals(10, t.path("floors").size(), "templates must return floors 1..10: " + t);
    assertEquals(1, t.path("floors").get(0).path("floorNumber").asInt());
    assertFalse(t.path("floors").get(0).path("floorId").asText().isBlank());

    String token = Json.MAPPER.readTree(post("/api/admin/login",
        Json.write(Json.obj().put("username", "admin").put("password", "admin-demo-secret")),
        null, "http://localhost:5173").body()).path("token").asText();

    HttpResponse<String> grant = post("/api/admin/grants/approve",
        Json.write(Json.obj().put("username", "floor7").put("floorNumber", 4)),
        token, "http://localhost:5173");
    assertEquals(200, grant.statusCode(), grant.body());
    JsonNode gj = Json.MAPPER.readTree(grant.body());
    assertTrue(gj.path("ok").asBoolean());
    String expectedFloor4Id = server.store().floorId(server.config().buildingId(), 4).orElseThrow();
    assertEquals(expectedFloor4Id, gj.path("grant").path("floorId").asText());
  }

  private int authSuccessCount() throws Exception {
    try (Connection c = server.db().open(); Statement s = c.createStatement();
         java.sql.ResultSet rs = s.executeQuery(
             "SELECT COUNT(*) FROM audit_events WHERE action='AUTH_OPERATOR_SUCCESS'")) {
      return rs.next() ? rs.getInt(1) : 0;
    }
  }

  @Test
  void alertStatusPollingReusesOperatorSessionAndStillRejectsWrongPassword() throws Exception {
    HttpResponse<String> pub = post("/api/publish",
        Json.write(Json.obj().put("username", "admin").put("password", "admin-demo-secret")
            .put("floor", 5).put("zone", "A").put("category", "FIRE").put("priority", "CRITICAL")
            .put("title", "Roll-call").put("instruction", "So tan")),
        null, "http://localhost:5173");
    assertEquals(200, pub.statusCode(), pub.body());
    String alertId = Json.MAPPER.readTree(pub.body()).path("alertId").asText();

    String body = Json.write(Json.obj().put("username", "admin").put("password", "admin-demo-secret")
        .put("alertId", alertId));
    int before = authSuccessCount();
    for (int i = 0; i < 3; i++) {
      HttpResponse<String> st = post("/api/alert-status", body, null, "http://localhost:5173");
      assertEquals(200, st.statusCode(), st.body());
      assertEquals(2, Json.MAPPER.readTree(st.body()).path("targeted").asInt(), st.body());
    }
    assertEquals(before + 1, authSuccessCount(),
        "3 roll-call polls with the same credentials must authenticate (Argon2id + audit) only once");

    // Wrong password never reuses the cached session -> clean 401 JSON
    HttpResponse<String> wrong = post("/api/alert-status",
        Json.write(Json.obj().put("username", "admin").put("password", "wrong-password")
            .put("alertId", alertId)),
        null, "http://localhost:5173");
    assertEquals(401, wrong.statusCode(), wrong.body());
    JsonNode wj = Json.MAPPER.readTree(wrong.body());
    assertFalse(wj.path("ok").asBoolean());
    assertEquals("AUTH_FAILED", wj.path("code").asText());
    assertFalse(wj.has("targeted"), wrong.body());

    // Cached socket dropped server-side -> entry evicted and reopened once, still 200
    for (ClientSession s : server.sessions().all()) {
      if (s.kind() == ClientSession.Kind.OPERATOR) s.close();
    }
    TestSupport.sleep(150);
    HttpResponse<String> again = post("/api/alert-status", body, null, "http://localhost:5173");
    assertEquals(200, again.statusCode(), again.body());
    assertEquals(before + 2, authSuccessCount());
  }

  @Test
  void scrubRedactsQuotedSecretsAndArgon2Hashes() {
    String raw = "failed: \"password\":\"my secret 123\" token='xyz.456' hash=$argon2id$v=19$m=4096,t=1,p=1$c2FsdA$aGFzaA==";
    String cleaned = WebBridgeServer.scrub(raw);
    assertFalse(cleaned.contains("my secret 123"), cleaned);
    assertFalse(cleaned.contains("xyz.456"), cleaned);
    assertFalse(cleaned.contains("$argon2id$"), cleaned);
    assertFalse(cleaned.contains("aGFzaA=="), cleaned);
  }
}
