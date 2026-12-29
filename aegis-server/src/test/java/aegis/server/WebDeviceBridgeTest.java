package aegis.server;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * TDD suite for WebBridgeServer (:9445) + StatusFeedServer (:9444/device) real-time
 * browser device bridge, static /client serving, LAN binding & strict Origin policy.
 */
class WebDeviceBridgeTest {

  private Path tmp;
  private AegisServer server;
  private HttpClient http;

  @BeforeEach
  void start() throws Exception {
    tmp = Files.createTempDirectory("aegis-web-dev");
    server = new AegisServer(ServerConfig.builder(tmp.resolve("aegis.db"),
            TestSupport.generateKeystore(tmp), "changeit")
        .tlsPort(0).wsPort(0).bridge(0).lanStatus(true)
        .devicesPerZone(1).argon2(1, 4096, 1).build());
    server.start();
    http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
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
  void healthTopologyStaticRoutesAndOriginPolicyWorkCleanly() throws Exception {
    // 1. /api/health carries wsPort, lanStatus, buildingId, deviceSessions, lanUrls
    HttpResponse<String> health = get("/api/health", null);
    assertEquals(200, health.statusCode());
    JsonNode h = Json.MAPPER.readTree(health.body());
    assertTrue(h.path("ok").asBoolean());
    assertEquals(server.wsPort(), h.path("wsPort").asInt());
    assertTrue(h.path("lanStatus").asBoolean());
    assertEquals("AEGIS-BLD-A", h.path("buildingId").asText());
    assertEquals(0, h.path("deviceSessions").asInt());
    assertTrue(h.path("lanUrls").isArray());
    assertTrue(h.path("lanUrls").size() >= 1);
    assertTrue(h.path("lanUrls").get(0).asText().endsWith(":" + server.bridgePort() + "/client"));

    // 2. /api/client/topology returns building floors & zones with NO secrets/users
    HttpResponse<String> topo = get("/api/client/topology", null);
    assertEquals(200, topo.statusCode());
    JsonNode t = Json.MAPPER.readTree(topo.body());
    assertTrue(t.path("ok").asBoolean());
    assertEquals("AEGIS-BLD-A", t.path("buildingId").asText());
    assertEquals(10, t.path("floors").size());
    assertEquals(40, t.path("zones").size());
    assertFalse(topo.body().contains("password"));
    assertFalse(topo.body().contains("secret"));

    // 3. GET / -> 302 Location: /client
    HttpResponse<String> root = get("/", null);
    assertEquals(302, root.statusCode());
    assertEquals("/client", root.headers().firstValue("Location").orElse(""));

    // 3b. GET /client & /client/ return 200 (with security headers) if asset exists, else clean 404 (never 500)
    HttpResponse<String> clientPage = get("/client", null);
    assertTrue(clientPage.statusCode() == 200 || clientPage.statusCode() == 404,
        "GET /client must return 200 or clean 404, got: " + clientPage.statusCode());
    if (clientPage.statusCode() == 200) {
      assertTrue(clientPage.headers().firstValue("Content-Type").orElse("").contains("text/html"));
      assertEquals("nosniff", clientPage.headers().firstValue("X-Content-Type-Options").orElse(""));
      assertEquals("no-store", clientPage.headers().firstValue("Cache-Control").orElse(""));
    }

    // 4. Path traversal on /client/... is rejected (never leaks classpath resources like logback.xml)
    HttpResponse<String> trav1 = get("/client/../logback.xml", null);
    assertTrue(trav1.statusCode() == 400 || trav1.statusCode() == 404,
        "traversal must be rejected: " + trav1.statusCode());
    assertFalse(trav1.body().contains("appender"));

    HttpResponse<String> missing = get("/client/does-not-exist-999.js", null);
    assertEquals(404, missing.statusCode());

    // 5. Same-origin POST on :9445 is allowed; blank & foreign Origin get 403
    String sameOrigin = "http://127.0.0.1:" + server.bridgePort();
    HttpResponse<String> okOrigin = post("/api/device/login",
        Json.write(Json.obj().put("deviceCode", "DEV-A-F05-A-01").put("secret", "wrong")),
        null, sameOrigin);
    assertEquals(401, okOrigin.statusCode(), "same-origin POST must reach auth (401, not 403)");

    assertEquals(403, post("/api/device/login",
        Json.write(Json.obj().put("deviceCode", "DEV-A-F05-A-01").put("secret", "x")),
        null, "https://evil.example").statusCode());
    assertEquals(403, post("/api/device/login",
        Json.write(Json.obj().put("deviceCode", "DEV-A-F05-A-01").put("secret", "x")),
        null, "   ").statusCode());

    // 6. StatusFeedServer /device accepts bridge origin http://<same-host>:<bridgePort> & rejects foreign/blank
    assertTrue(wsUpgradeHead(server.wsPort(), "/device", "127.0.0.1:" + server.wsPort(), sameOrigin)
        .startsWith("HTTP/1.1 101"), "same-host bridgePort Origin must upgrade 101 on /device");
    assertTrue(wsUpgradeHead(server.wsPort(), "/device", "127.0.0.1:" + server.wsPort(), "https://evil.example")
        .startsWith("HTTP/1.1 403"), "foreign Origin must get 403 on /device");
    assertTrue(wsUpgradeHead(server.wsPort(), "/device", "127.0.0.1:" + server.wsPort(), "   ")
        .startsWith("HTTP/1.1 403"), "blank Origin must get 403 on /device");
    assertTrue(wsUpgradeHead(server.wsPort(), "/device", "127.0.0.1:" + server.wsPort(), "http://127.0.0.1:9999")
        .startsWith("HTTP/1.1 403"), "unrelated local port Origin must get 403 on /device");
  }

  @Test
  void deviceBridgeEndToEndPushAckSosReportUpdateCancelAndSync() throws Exception {
    String sameOrigin = "http://127.0.0.1:" + server.bridgePort();

    // 1. Login device via REST
    HttpResponse<String> loginRes = post("/api/device/login",
        Json.write(Json.obj().put("deviceCode", "DEV-A-F05-A-01").put("secret", "device-demo-secret")),
        null, sameOrigin);
    assertEquals(200, loginRes.statusCode(), loginRes.body());
    JsonNode lj = Json.MAPPER.readTree(loginRes.body());
    assertTrue(lj.path("ok").asBoolean());
    String devToken = lj.path("token").asText();
    assertFalse(devToken.isBlank());
    assertEquals("DEV-A-F05-A-01", lj.path("device").path("deviceCode").asText());
    assertEquals(5, lj.path("device").path("floorNumber").asInt());
    assertEquals("F05-A", lj.path("device").path("zoneCode").asText());
    assertEquals(server.wsPort(), lj.path("wsPort").asInt());
    assertFalse(lj.path("wsTls").asBoolean());

    // Device is now online in AegisServer and /api/health reports deviceSessions == 1
    assertEquals(1, server.sessions().onlineDeviceCount());
    assertEquals(1, Json.MAPPER.readTree(get("/api/health", null).body()).path("deviceSessions").asInt());

    // Login admin on bridge to publish / update report / cancel
    String adminToken = Json.MAPPER.readTree(post("/api/admin/login",
        Json.write(Json.obj().put("username", "admin").put("password", "admin-demo-secret")),
        null, sameOrigin).body()).path("token").asText();

    // 2. Connect WebSocket to /device and authenticate via first text frame (never token in URL)
    try (RawWsClient ws = new RawWsClient(server.wsPort(), "/device", sameOrigin)) {
      ws.sendText(Json.write(Json.obj().put("type", "AUTH").put("token", devToken)));
      JsonNode connected = ws.await("CONNECTED", 5000);
      assertEquals("DEV-A-F05-A-01", connected.path("device").path("deviceCode").asText());

      // PING -> PONG
      ws.sendText(Json.write(Json.obj().put("type", "PING")));
      assertNotNull(ws.await("PONG", 3000));

      // 3. Publish alert targeting F05-A -> arrives as ALERT_PUSH on WS /device
      HttpResponse<String> pub = post("/api/publish", Json.write(Json.obj()
          .put("floor", 5).put("zone", "A").put("category", "FIRE").put("priority", "CRITICAL")
          .put("title", "Chay tang 5A").put("instruction", "So tan ngay")),
          adminToken, sameOrigin);
      assertEquals(200, pub.statusCode(), pub.body());
      String alertId = Json.MAPPER.readTree(pub.body()).path("alertId").asText();

      JsonNode push = ws.await("ALERT_PUSH", 5000);
      assertEquals(alertId, push.path("payload").path("alertId").asText());
      String deliveryId = push.path("payload").path("deliveryId").asText();
      int revision = push.path("payload").path("revision").asInt();
      assertFalse(push.path("messageId").asText().isBlank());
      assertFalse(push.path("sentAt").asText().isBlank());

      // 4. ACK_RECEIVED over WS + ACK_USER over REST -> roll-call shows 1/1 confirmed
      ws.sendText(Json.write(Json.obj().put("type", "ACK").put("kind", "RECEIVED")
          .put("alertId", alertId).put("revision", revision).put("deliveryId", deliveryId)));
      TestSupport.sleep(150);

      HttpResponse<String> ackUser = post("/api/device/ack", Json.write(Json.obj()
          .put("kind", "USER").put("alertId", alertId).put("revision", revision)
          .put("deliveryId", deliveryId)), devToken, sameOrigin);
      assertEquals(200, ackUser.statusCode(), ackUser.body());
      assertTrue(Json.MAPPER.readTree(ackUser.body()).path("ok").asBoolean());

      HttpResponse<String> roll = post("/api/alert-status",
          Json.write(Json.obj().put("alertId", alertId)), adminToken, sameOrigin);
      JsonNode rj = Json.MAPPER.readTree(roll.body());
      assertEquals(1, rj.path("received").asInt(), roll.body());
      assertEquals(1, rj.path("userAcked").asInt(), roll.body());

      // 5. Device submits Facility Report via REST, reads own reports, receives live REPORT_UPDATE over WS
      HttpResponse<String> sos = post("/api/device/sos", Json.write(Json.obj()
          .put("reportType", "FACILITY").put("category", "NET_OUTAGE")
          .put("affectedFloor", 5).put("affectedZone", "F05-B")
          .put("affectedAsset", "SW-05").put("note", "Mat mang tang 5B")), devToken, sameOrigin);
      assertEquals(200, sos.statusCode(), sos.body());
      String reportId = Json.MAPPER.readTree(sos.body()).path("reportId").asText();
      assertFalse(reportId.isBlank());

      HttpResponse<String> myReports = get("/api/device/reports?includeZones=true", devToken);
      assertEquals(200, myReports.statusCode(), myReports.body());
      JsonNode mrj = Json.MAPPER.readTree(myReports.body());
      assertEquals(1, mrj.path("reports").size());
      assertEquals(10, mrj.path("floors").size());
      assertEquals(40, mrj.path("zones").size());

      // Operator updates report status -> device WS receives live REPORT_UPDATE!
      HttpResponse<String> updRep = post("/api/operator/reports/status", Json.write(Json.obj()
          .put("reportId", reportId).put("status", "IN_PROGRESS")
          .put("operatorNote", "IT dang kiem tra")), adminToken, sameOrigin);
      assertEquals(200, updRep.statusCode(), updRep.body());

      JsonNode repUpdate = ws.await("REPORT_UPDATE", 5000);
      assertEquals(reportId, repUpdate.path("payload").path("report").path("reportId").asText());
      assertEquals("IN_PROGRESS", repUpdate.path("payload").path("report").path("status").asText());

      // 6. SYNC via WS and REST
      ws.sendText(Json.write(Json.obj().put("type", "SYNC")
          .set("knownLatestRevisionByAlert", Json.obj())));
      JsonNode wsSync = ws.await("SYNC_RESULT", 5000);
      assertEquals(1, wsSync.path("alerts").size());
      assertEquals(alertId, wsSync.path("alerts").get(0).path("alertId").asText());

      // Cancel alert -> CANCEL_PUSH arrives on WS; REST SYNC with known alert returns tombstone
      HttpResponse<String> cancel = post("/api/cancel", Json.write(Json.obj()
          .put("alertId", alertId).put("reason", "Drill done")), adminToken, sameOrigin);
      assertEquals(200, cancel.statusCode(), cancel.body());
      JsonNode cPush = ws.await("CANCEL_PUSH", 5000);
      assertEquals(alertId, cPush.path("payload").path("alertId").asText());

      HttpResponse<String> ackCancel = post("/api/device/ack", Json.write(Json.obj()
          .put("kind", "CANCEL").put("alertId", alertId).put("revision", revision)
          .put("deliveryId", deliveryId)), devToken, sameOrigin);
      assertEquals(200, ackCancel.statusCode(), ackCancel.body());

      HttpResponse<String> restSync = post("/api/device/sync", Json.write(Json.obj()
          .set("knownLatestRevisionByAlert", Json.obj().put(alertId, revision))), devToken, sameOrigin);
      assertEquals(200, restSync.statusCode(), restSync.body());
      JsonNode sj = Json.MAPPER.readTree(restSync.body());
      assertTrue(sj.path("ok").asBoolean());
      assertEquals(0, sj.path("alerts").size());
      assertEquals(1, sj.path("tombstones").size());
      assertEquals(alertId, sj.path("tombstones").get(0).path("alertId").asText());
    }

    // Closing the WS tab must immediately close the backing TLS session -> OFFLINE on server!
    TestSupport.until("device goes OFFLINE when WS closes",
        () -> server.sessions().onlineDeviceCount() == 0, 3000);
    assertEquals(0, Json.MAPPER.readTree(get("/api/health", null).body()).path("deviceSessions").asInt());
  }

  @Test
  void sameDeviceReplacementNotifiesPreviousTabAndAdminRotateClosesSession() throws Exception {
    String sameOrigin = "http://127.0.0.1:" + server.bridgePort();

    // Tab 1 logs in and opens WS /device
    String token1 = Json.MAPPER.readTree(post("/api/device/login",
        Json.write(Json.obj().put("deviceCode", "DEV-A-F05-A-01").put("secret", "device-demo-secret")),
        null, sameOrigin).body()).path("token").asText();

    try (RawWsClient ws1 = new RawWsClient(server.wsPort(), "/device", sameOrigin)) {
      ws1.sendText(Json.write(Json.obj().put("type", "AUTH").put("token", token1)));
      ws1.await("CONNECTED", 5000);

      // Failed login from Tab 2 (wrong secret) MUST NOT disturb Tab 1!
      assertEquals(401, post("/api/device/login",
          Json.write(Json.obj().put("deviceCode", "DEV-A-F05-A-01").put("secret", "bad-secret")),
          null, sameOrigin).statusCode());
      ws1.sendText(Json.write(Json.obj().put("type", "PING")));
      assertNotNull(ws1.await("PONG", 3000), "Tab 1 must stay alive after failed login attempt");

      // Valid login from Tab 2 replaces Tab 1 -> Tab 1 gets REPLACED_BY_NEW_SESSION and closes
      HttpResponse<String> login2 = post("/api/device/login",
          Json.write(Json.obj().put("deviceCode", "DEV-A-F05-A-01").put("secret", "device-demo-secret")),
          null, sameOrigin);
      assertEquals(200, login2.statusCode(), login2.body());
      String token2 = Json.MAPPER.readTree(login2.body()).path("token").asText();

      JsonNode disc1 = ws1.await("DISCONNECTED", 5000);
      assertEquals("REPLACED_BY_NEW_SESSION", disc1.path("reason").asText(), disc1.toString());
      TestSupport.until("tab 1 ws closed", ws1::isClosed, 3000);

      // Tab 2 connects cleanly; then Admin rotates secret -> Tab 2 receives SESSION_CLOSED!
      String adminToken = Json.MAPPER.readTree(post("/api/admin/login",
          Json.write(Json.obj().put("username", "admin").put("password", "admin-demo-secret")),
          null, sameOrigin).body()).path("token").asText();

      try (RawWsClient ws2 = new RawWsClient(server.wsPort(), "/device", sameOrigin)) {
        ws2.sendText(Json.write(Json.obj().put("type", "AUTH").put("token", token2)));
        ws2.await("CONNECTED", 5000);

        HttpResponse<String> rot = post("/api/admin/devices/rotate-secret",
            Json.write(Json.obj().put("deviceCode", "DEV-A-F05-A-01")), adminToken, sameOrigin);
        assertEquals(200, rot.statusCode(), rot.body());

        JsonNode disc2 = ws2.await("DISCONNECTED", 5000);
        assertEquals("SESSION_CLOSED", disc2.path("reason").asText(), disc2.toString());
        TestSupport.until("tab 2 ws closed", ws2::isClosed, 3000);
      }
    }

    TestSupport.until("device offline after rotate", () -> server.sessions().onlineDeviceCount() == 0, 3000);
  }

  @Test
  void deviceLogoutImmediatelyClosesTlsAndWs() throws Exception {
    String sameOrigin = "http://127.0.0.1:" + server.bridgePort();
    String token = Json.MAPPER.readTree(post("/api/device/login",
        Json.write(Json.obj().put("deviceCode", "DEV-A-F05-B-01").put("secret", "device-demo-secret")),
        null, sameOrigin).body()).path("token").asText();

    try (RawWsClient ws = new RawWsClient(server.wsPort(), "/device", sameOrigin)) {
      ws.sendText(Json.write(Json.obj().put("type", "AUTH").put("token", token)));
      ws.await("CONNECTED", 5000);
      assertEquals(1, server.sessions().onlineDeviceCount());

      HttpResponse<String> logout = post("/api/device/logout", "{}", token, sameOrigin);
      assertEquals(200, logout.statusCode(), logout.body());
      TestSupport.until("ws closed on logout", ws::isClosed, 3000);
      TestSupport.until("device offline on logout", () -> server.sessions().onlineDeviceCount() == 0, 3000);
    }
  }

  @Test
  void deviceWsRejectsInvalidAuthAndCollectsMultiFrameSyncResults() throws Exception {
    String sameOrigin = "http://127.0.0.1:" + server.bridgePort();

    // 1. Invalid AUTH token -> ERROR{code:"AUTH_FAILED"} + WS closed
    try (RawWsClient bad = new RawWsClient(server.wsPort(), "/device", sameOrigin)) {
      bad.sendText(Json.write(Json.obj().put("type", "AUTH").put("token", "not-a-valid-token")));
      JsonNode err = bad.await("ERROR", 3000);
      assertEquals("AUTH_FAILED", err.path("code").asText(), err.toString());
      TestSupport.until("invalid auth ws closed", bad::isClosed, 3000);
    }

    // 2. Non-AUTH first frame -> ERROR{code:"AUTH_REQUIRED"} + WS closed
    try (RawWsClient wrongFirst = new RawWsClient(server.wsPort(), "/device", sameOrigin)) {
      wrongFirst.sendText(Json.write(Json.obj().put("type", "PING")));
      JsonNode err = wrongFirst.await("ERROR", 3000);
      assertEquals("AUTH_REQUIRED", err.path("code").asText(), err.toString());
      TestSupport.until("non-auth ws closed", wrongFirst::isClosed, 3000);
    }

    // 3. Publish 75 large alerts (each ~850B -> >60 KiB total > 48 KiB SyncService frame cap)
    //    so SYNC_REQUEST returns multiple SYNC_RESULT frames with more:true -> more:false
    String adminToken = Json.MAPPER.readTree(post("/api/admin/login",
        Json.write(Json.obj().put("username", "admin").put("password", "admin-demo-secret")),
        null, sameOrigin).body()).path("token").asText();
    String longInstruction = "SIMULATION EVACUATION INSTRUCTION ".repeat(22); // ~748 chars
    int alertCount = 75;
    for (int i = 0; i < alertCount; i++) {
      HttpResponse<String> pub = post("/api/publish", Json.write(Json.obj()
          .put("floor", 9).put("zone", "D").put("category", "FIRE").put("priority", "WARNING")
          .put("title", "Multi-frame sync alert #" + i)
          .put("instruction", longInstruction)), adminToken, sameOrigin);
      assertEquals(200, pub.statusCode(), pub.body());
    }

    // Login F09-D device and verify BOTH REST /api/device/sync AND WS SYNC merge all frames
    String devToken = Json.MAPPER.readTree(post("/api/device/login",
        Json.write(Json.obj().put("deviceCode", "DEV-A-F09-D-01").put("secret", "device-demo-secret")),
        null, sameOrigin).body()).path("token").asText();

    HttpResponse<String> restSync = post("/api/device/sync",
        Json.write(Json.obj().set("knownLatestRevisionByAlert", Json.obj())), devToken, sameOrigin);
    assertEquals(200, restSync.statusCode(), restSync.body());
    JsonNode restJson = Json.MAPPER.readTree(restSync.body());
    assertTrue(restJson.path("ok").asBoolean());
    assertEquals(alertCount, restJson.path("alerts").size(),
        "REST /api/device/sync must merge all multi-frame SYNC_RESULT frames");

    try (RawWsClient ws = new RawWsClient(server.wsPort(), "/device", sameOrigin)) {
      ws.sendText(Json.write(Json.obj().put("type", "AUTH").put("token", devToken)));
      ws.await("CONNECTED", 5000);

      ws.sendText(Json.write(Json.obj().put("type", "SYNC")
          .set("knownLatestRevisionByAlert", Json.obj())));
      JsonNode wsSync = ws.await("SYNC_RESULT", 10000);
      assertEquals(alertCount, wsSync.path("alerts").size(),
          "WS SYNC must merge all multi-frame SYNC_RESULT frames");
    }
  }

  // ---- helpers --------------------------------------------------------------

  private static String wsUpgradeHead(int port, String path, String host, String origin) throws Exception {
    try (Socket sock = new Socket("127.0.0.1", port)) {
      sock.setSoTimeout(5000);
      String key = Base64.getEncoder().encodeToString("0123456789abcdef".getBytes(StandardCharsets.UTF_8));
      StringBuilder req = new StringBuilder("GET " + path + " HTTP/1.1\r\n"
          + "Host: " + host + "\r\n"
          + "Upgrade: websocket\r\n"
          + "Connection: Upgrade\r\n"
          + "Sec-WebSocket-Key: " + key + "\r\n"
          + "Sec-WebSocket-Version: 13\r\n");
      if (origin != null) req.append("Origin: ").append(origin).append("\r\n");
      req.append("\r\n");
      OutputStream out = sock.getOutputStream();
      out.write(req.toString().getBytes(StandardCharsets.UTF_8));
      out.flush();
      StringBuilder head = new StringBuilder();
      int b;
      while ((b = sock.getInputStream().read()) >= 0) {
        head.append((char) b);
        if (head.length() >= 4 && head.substring(head.length() - 4).equals("\r\n\r\n")) break;
      }
      return head.toString();
    }
  }

  /** Minimal RFC6455 test WS client supporting custom path, Origin header, and >125-byte payloads. */
  private static final class RawWsClient implements AutoCloseable {
    private final Socket socket;
    private final DataInputStream in;
    private final OutputStream out;
    private final Map<String, BlockingQueue<JsonNode>> queues = new ConcurrentHashMap<>();
    private volatile boolean closed = false;
    private final Thread reader;

    RawWsClient(int port, String path, String origin) throws Exception {
      socket = new Socket("127.0.0.1", port);
      socket.setTcpNoDelay(true);
      in = new DataInputStream(socket.getInputStream());
      out = socket.getOutputStream();
      String key = Base64.getEncoder().encodeToString("0123456789abcdef".getBytes(StandardCharsets.UTF_8));
      StringBuilder req = new StringBuilder("GET " + path + " HTTP/1.1\r\n"
          + "Host: 127.0.0.1:" + port + "\r\n"
          + "Upgrade: websocket\r\n"
          + "Connection: Upgrade\r\n"
          + "Sec-WebSocket-Key: " + key + "\r\n"
          + "Sec-WebSocket-Version: 13\r\n");
      if (origin != null) req.append("Origin: ").append(origin).append("\r\n");
      req.append("\r\n");
      out.write(req.toString().getBytes(StandardCharsets.UTF_8));
      out.flush();
      StringBuilder head = new StringBuilder();
      int b;
      while ((b = in.read()) >= 0) {
        head.append((char) b);
        if (head.length() >= 4 && head.substring(head.length() - 4).equals("\r\n\r\n")) break;
      }
      String response = head.toString();
      assertTrue(response.startsWith("HTTP/1.1 101"), "expected 101, got: " + response);
      String expectedAccept = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1")
          .digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes(StandardCharsets.UTF_8)));
      assertTrue(response.contains("Sec-WebSocket-Accept: " + expectedAccept));
      reader = new Thread(this::readLoop, "raw-ws-reader");
      reader.setDaemon(true);
      reader.start();
    }

    private void readLoop() {
      try {
        while (!closed) {
          int b0 = in.read();
          if (b0 < 0) break;
          int b1 = in.read();
          if (b1 < 0) break;
          int opcode = b0 & 0x0F;
          long len = b1 & 0x7F;
          if (len == 126) len = in.readUnsignedShort();
          else if (len == 127) len = in.readLong();
          byte[] payload = new byte[(int) len];
          in.readFully(payload);
          if (opcode == 0x8) break;
          if (opcode == 0x1) {
            JsonNode node = Json.MAPPER.readTree(new String(payload, StandardCharsets.UTF_8));
            String type = node.path("type").asText("UNKNOWN");
            queues.computeIfAbsent(type, k -> new LinkedBlockingQueue<>()).offer(node);
          }
        }
      } catch (IOException ignored) {
      } finally {
        closed = true;
      }
    }

    JsonNode await(String type, long timeoutMs) {
      try {
        long end = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < end) {
          JsonNode n = queues.computeIfAbsent(type, k -> new LinkedBlockingQueue<>())
              .poll(30, TimeUnit.MILLISECONDS);
          if (n != null) return n;
          if (closed) {
            // Drain once more in case a frame arrived right before close
            n = queues.computeIfAbsent(type, k -> new LinkedBlockingQueue<>()).poll();
            if (n != null) return n;
            fail("ws closed while awaiting " + type);
          }
        }
        fail("timed out awaiting ws " + type);
        return null;
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new RuntimeException(e);
      }
    }

    void sendText(String text) throws IOException {
      byte[] payload = text.getBytes(StandardCharsets.UTF_8);
      byte[] mask = {3, 5, 7, 11};
      synchronized (this) {
        out.write(0x81);
        if (payload.length < 126) {
          out.write(0x80 | payload.length);
        } else {
          out.write(0x80 | 126);
          out.write((payload.length >>> 8) & 0xFF);
          out.write(payload.length & 0xFF);
        }
        out.write(mask);
        for (int i = 0; i < payload.length; i++) out.write(payload[i] ^ mask[i & 3]);
        out.flush();
      }
    }

    boolean isClosed() { return closed || socket.isClosed(); }

    @Override
    public void close() {
      closed = true;
      try { socket.close(); } catch (IOException ignored) { }
      reader.interrupt();
    }
  }
}
