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

    // Start Java fleet (6 devices, silent on floor 1) — must NOT fail with AUTH_FAILED!
    HttpResponse<String> started = post("/api/fleet/start",
        Json.write(Json.obj().put("count", 6).put("silentFloor", 1)),
        null, "http://localhost:5173");
    assertEquals(200, started.statusCode(), started.body());
    JsonNode sj = Json.MAPPER.readTree(started.body());
    assertTrue(sj.path("ok").asBoolean());
    assertEquals(6, sj.path("online").asInt());
    assertEquals("DEV-A-F01-A-01", sj.path("silentCode").asText());

    // Stop fleet -> temporary simulation devices disabled again
    HttpResponse<String> stopped = post("/api/fleet/stop", "{}", null, "http://localhost:5173");
    assertEquals(200, stopped.statusCode(), stopped.body());
    assertEquals(6, Json.MAPPER.readTree(stopped.body()).path("stopped").asInt());
    assertFalse(server.store().deviceEnabled(server.store().deviceIdByCode("DEV-A-F01-A-01").orElseThrow()));
    assertTrue(server.store().deviceEnabled(server.store().deviceIdByCode("DEV-A-F05-A-01").orElseThrow()));
  }
}
