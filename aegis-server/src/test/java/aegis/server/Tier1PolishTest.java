package aegis.server;

import aegis.persistence.Alert;
import aegis.persistence.AlertRepo;
import aegis.persistence.AlertState;
import aegis.persistence.Db;
import aegis.persistence.Delivery;
import aegis.persistence.DeliveryRepo;
import aegis.persistence.DeliveryState;
import aegis.persistence.DeviceRepo;
import aegis.persistence.MigrationRunner;
import aegis.protocol.Envelope;
import aegis.protocol.FrameCodec;
import aegis.protocol.FrameCodecImpl;
import aegis.protocol.Priority;
import aegis.protocol.Protocol;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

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
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * TDD verification suite for Tier 1 polish:
 * 1. Persistent SOS across server restart (rebuilt from audit_events within SOS_TTL).
 * 2. P2-A: applyUpdate & applyCancel state='ACTIVE' TOCTOU guard.
 * 3. P2-B: ScopedRBAC floor grant separation + FLOOR_MANAGER visibility.
 * 4. P2-C: WebBridgeServer MAX_ADMIN_SESSIONS cap + POST /api/admin/logout + socket cleanup.
 * 5. P2-D: StatusFeedServer bounded HTTP upgrade headers + RFC 6455 control frame len <= 125.
 * 6. P2-E: FanoutEngine immediate resumeDevice on RETRY_SCHEDULED + trackedByDevice.
 * 7. P2-F: Operator AUTH_RESULT guaranteed before HEARTBEAT.
 * 8. P2-G: StatusFeedService atomic refreshTopology + ClientSession slowClientDrops metric.
 */
class Tier1PolishTest {

  @TempDir
  Path tmp;

  private ServerConfig baseConfig(Path dir) throws Exception {
    return ServerConfig.builder(dir.resolve("aegis.db"),
            TestSupport.generateKeystore(dir), "changeit")
        .tlsPort(0).wsPort(0)
        .devicesPerZone(1)
        .argon2(1, 4096, 1)
        .retry(60_000, 3)
        .statusBatchMs(100)
        .build();
  }

  private static TestTlsClient loginOp(int port, String user, String pass) throws Exception {
    TestTlsClient c = new TestTlsClient(port, true, true);
    c.request("HELLO", Json.obj().put("clientType", "OPERATOR"), 5000);
    Envelope auth = c.request("AUTH_OPERATOR",
        Json.obj().put("username", user).put("password", pass), 10000);
    assertTrue(auth.payload().path("ok").asBoolean(), auth.payload().toString());
    return c;
  }

  private static Envelope loginDeviceAuth(TestTlsClient c, String code) {
    c.request("HELLO", Json.obj().put("clientType", "DEVICE").put("deviceId", code), 5000);
    Envelope auth = c.request("AUTH_DEVICE",
        Json.obj().put("deviceCode", code).put("credential", "device-demo-secret"), 10000);
    assertTrue(auth.payload().path("ok").asBoolean(), auth.payload().toString());
    return auth;
  }

  // ---- Task 1: Persistent SOS across server restart --------------------------

  @Test
  void sosReportPersistsAcrossServerRestartAndExcludesExpired() throws Exception {
    Path dir = Files.createTempDirectory(tmp, "sos-restart");
    ServerConfig cfg = baseConfig(dir);

    String sosId;
    String expectedZoneLabel;
    String expectedAt;
    String devId;
    try (AegisServer first = new AegisServer(cfg)) {
      first.start();
      try (TestTlsClient admin = loginOp(first.tlsPort(), "admin", "admin-demo-secret");
           TestTlsClient dev = new TestTlsClient(first.tlsPort(), true, true)) {
        Envelope devAuth = loginDeviceAuth(dev, "DEV-A-F05-A-01");
        devId = devAuth.payload().path("deviceId").asText();

        Envelope sos = dev.request("DEVICE_SOS", Json.obj()
            .put("deviceId", devId)
            .put("kind", "MEDICAL")
            .put("note", "Nguoi ngat xiu tai hanh lang A"), 10000);
        assertTrue(sos.payload().path("ok").asBoolean(), sos.payload().toString());
        sosId = sos.payload().path("sosId").asText();

        JsonNode beforeSnap = admin.request("STATUS_SUBSCRIBE", Json.obj(), 8000).payload();
        JsonNode reports = beforeSnap.path("sosReports");
        assertEquals(1, reports.size(), reports.toString());
        JsonNode r = reports.get(0);
        assertEquals(sosId, r.path("sosId").asText());
        assertEquals("MEDICAL", r.path("kind").asText(), "SOS kind must be exposed before restart: " + r);
        assertEquals("Nguoi ngat xiu tai hanh lang A", r.path("note").asText());
        expectedZoneLabel = r.path("zoneLabel").asText();
        assertFalse(expectedZoneLabel.isBlank());
        assertNotEquals("Zone F05-A", expectedZoneLabel);
        expectedAt = r.path("at").asText();
      }
    }

    // Insert an expired DEVICE_SOS (> 30 min old) directly into audit_events to verify TTL filtering
    Instant oldTs = Instant.now().minus(StatusFeedService.SOS_TTL).minusSeconds(120);
    try (Connection c = new Db(cfg.dbFile()).open();
         PreparedStatement ps = c.prepareStatement(
             "INSERT INTO audit_events(id,occurred_at,actor_id,action,scope,outcome,correlation_id,payload_json) "
                 + "VALUES(?,?,?,?,?,?,?,?)")) {
      ps.setString(1, UUID.randomUUID().toString());
      ps.setString(2, Json.ts(oldTs));
      ps.setString(3, devId);
      ps.setString(4, "DEVICE_SOS");
      ps.setString(5, "F05-A");
      ps.setString(6, "OK");
      ps.setString(7, "old-corr");
      ps.setString(8, Json.write(Json.obj()
          .put("sosId", "sos-expired-old")
          .put("deviceId", devId)
          .put("deviceCode", "DEV-A-F05-A-01")
          .put("floorNumber", 5)
          .put("zoneCode", "F05-A")
          .put("zoneLabel", expectedZoneLabel)
          .put("kind", "FIRE")
          .put("note", "Should be expired")
          .put("at", Json.ts(oldTs))));
      ps.executeUpdate();
    }

    // Restart server on the SAME SQLite DB file
    try (AegisServer restarted = new AegisServer(cfg)) {
      restarted.start();
      try (TestTlsClient admin = loginOp(restarted.tlsPort(), "admin", "admin-demo-secret");
           TestWsClient ws = new TestWsClient(restarted.wsPort())) {
        JsonNode tlsSnap = admin.request("STATUS_SUBSCRIBE", Json.obj(), 8000).payload();
        JsonNode tlsReports = tlsSnap.path("sosReports");
        assertEquals(1, tlsReports.size(), "recent SOS must survive restart, expired must not: " + tlsReports);
        JsonNode restored = tlsReports.get(0);
        assertEquals(sosId, restored.path("sosId").asText());
        assertEquals(devId, restored.path("deviceId").asText());
        assertEquals("DEV-A-F05-A-01", restored.path("deviceCode").asText());
        assertEquals(5, restored.path("floorNumber").asInt());
        assertEquals("F05-A", restored.path("zoneCode").asText());
        assertEquals(expectedZoneLabel, restored.path("zoneLabel").asText());
        assertEquals("MEDICAL", restored.path("kind").asText());
        assertEquals("Nguoi ngat xiu tai hanh lang A", restored.path("note").asText());
        assertEquals(expectedAt, restored.path("at").asText());

        // WebSocket STATUS_SNAPSHOT also carries the restored SOS
        JsonNode wsSnap = ws.await("STATUS_SNAPSHOT", 8000);
        assertEquals(1, wsSnap.path("sosReports").size(), wsSnap.path("sosReports").toString());
        assertEquals(sosId, wsSnap.path("sosReports").get(0).path("sosId").asText());
        assertEquals("MEDICAL", wsSnap.path("sosReports").get(0).path("kind").asText());
      }
    }
  }

  // ---- P2-A: applyUpdate & applyCancel TOCTOU guard --------------------------

  @Test
  void applyUpdateAndApplyCancelRejectNonActiveAlertsAndRollBack() throws Exception {
    Db db = new Db(tmp.resolve("p2a.db"));
    new MigrationRunner(db).migrate();
    Clock clock = Clock.systemUTC();
    AlertRepo alerts = new AlertRepo(db, clock);
    DeliveryRepo deliveries = new DeliveryRepo(db, clock);
    ServerStore store = new ServerStore(db, clock, alerts, deliveries);
    store.seedWorld("AEGIS-BLD-A", 1, new Argon2idHasher(1, 4096, 1));

    String adminId;
    try (Connection c = db.open(); ResultSet rs = c.createStatement()
        .executeQuery("SELECT id FROM users WHERE username='admin'")) {
      assertTrue(rs.next());
      adminId = rs.getString(1);
    }
    String devId = store.deviceIdByCode("DEV-A-F01-A-01").orElseThrow();

    Alert a = alerts.createDraft("AEGIS-BLD-A", adminId, "FIRE", Priority.CRITICAL, null);
    alerts.addRevision(a.id(), 1, "Initial", "Body", "{}", adminId);
    alerts.addTarget(a.id(), 1, devId);
    deliveries.create(a.id(), 1, devId);
    alerts.updateState(a.id(), AlertState.ACTIVE);

    // Cancel the alert cleanly
    store.applyCancel(a.id(), 1, adminId, "req-cancel-1", "hash-c1");
    assertEquals(AlertState.CANCELLED, alerts.findById(a.id()).orElseThrow().state());

    // Racing applyUpdate after cancel MUST fail (rows == 0) and leave no rev 2 / no operation
    assertThrows(SQLException.class, () ->
        store.applyUpdate(a.id(), 2, "Stale update", "Body 2", "{}", adminId, "req-upd-race", "hash-u1"));
    assertEquals(1, alerts.findById(a.id()).orElseThrow().currentRevision(),
        "cancelled alert revision must not bump");
    assertTrue(alerts.findRevision(a.id(), 2).isEmpty(),
        "rolled-back update must leave no rev 2 row");
    assertTrue(store.findOperationByRequestId("req-upd-race").isEmpty(),
        "rolled-back update must leave no operation row");

    // Racing second applyCancel on already-CANCELLED alert MUST fail (rows == 0) and insert no op
    assertThrows(SQLException.class, () ->
        store.applyCancel(a.id(), 1, adminId, "req-cancel-race", "hash-c2"));
    assertTrue(store.findOperationByRequestId("req-cancel-race").isEmpty(),
        "second applyCancel on CANCELLED alert must not commit an operation row");
  }

  // ---- P2-B: FLOOR_MANAGER keeps STATUS_SUBSCRIBE + INCIDENT_EVENT -----------

  @Test
  void floorManagerStillReceivesStatusAndIncidentEventsWithoutBuildingWideGrant() throws Exception {
    Path dir = Files.createTempDirectory(tmp, "p2b-fm");
    try (AegisServer server = new AegisServer(baseConfig(dir))) {
      server.start();
      try (TestTlsClient admin = loginOp(server.tlsPort(), "admin", "admin-demo-secret");
           TestTlsClient floor7 = loginOp(server.tlsPort(), "floor7", "floor7-demo-secret")) {
        // STATUS_SUBSCRIBE still succeeds for floor7 and is scoped to floor 7 only
        Envelope snap = floor7.request("STATUS_SUBSCRIBE", Json.obj(), 8000);
        assertEquals("STATUS_SNAPSHOT", snap.type(), snap.payload().toString());
        assertEquals(1, snap.payload().path("floors").size());
        assertEquals(7, snap.payload().path("floors").get(0).path("floorNumber").asInt());

        // INCIDENT_EVENT still reaches floor7
        Envelope created = admin.request("INCIDENT_CREATE", Json.obj()
            .put("kind", "FIRE").put("summary", "Floor 7 visibility check").put("simulation", true), 10000);
        assertTrue(created.payload().path("ok").asBoolean(), created.payload().toString());
        Envelope ev = floor7.await("INCIDENT_EVENT", 5000);
        assertEquals(created.payload().path("incidentId").asText(), ev.payload().path("incidentId").asText());
      }
    }
  }

  // ---- P2-C: WebBridgeServer logout + MAX_ADMIN_SESSIONS cap -----------------

  @Test
  void webBridgeAdminLogoutAndSessionCapEvictOldest() throws Exception {
    Path dir = Files.createTempDirectory(tmp, "p2c-bridge");
    ServerConfig cfg = ServerConfig.builder(dir.resolve("aegis.db"),
            TestSupport.generateKeystore(dir), "changeit")
        .tlsPort(0).wsPort(0).bridge(0).devicesPerZone(1).argon2(1, 4096, 1).build();
    try (AegisServer server = new AegisServer(cfg)) {
      server.start();
      String base = "http://127.0.0.1:" + server.bridgePort();
      HttpClient http = HttpClient.newHttpClient();

      // Logout without Bearer -> 401
      HttpResponse<String> noAuthLogout = http.send(HttpRequest.newBuilder(URI.create(base + "/api/admin/logout"))
          .header("Content-Type", "application/json")
          .header("Origin", "http://localhost:5173")
          .POST(HttpRequest.BodyPublishers.ofString("{}")).build(), HttpResponse.BodyHandlers.ofString());
      assertEquals(401, noAuthLogout.statusCode(), noAuthLogout.body());

      // Login -> overview 200 -> logout 200 {"ok":true} -> overview 401
      String token = adminLogin(http, base);
      assertEquals(200, adminOverview(http, base, token).statusCode());
      HttpResponse<String> logout = http.send(HttpRequest.newBuilder(URI.create(base + "/api/admin/logout"))
          .header("Content-Type", "application/json")
          .header("Authorization", "Bearer " + token)
          .header("Origin", "http://localhost:5173")
          .POST(HttpRequest.BodyPublishers.ofString("{}")).build(), HttpResponse.BodyHandlers.ofString());
      assertEquals(200, logout.statusCode(), logout.body());
      assertTrue(Json.MAPPER.readTree(logout.body()).path("ok").asBoolean(), logout.body());
      assertEquals(401, adminOverview(http, base, token).statusCode(),
          "logged-out token must no longer be accepted");

      // Cap at 32 sessions: 33 logins evict & close the oldest session (token #0)
      List<String> tokens = new ArrayList<>();
      for (int i = 0; i < 33; i++) {
        tokens.add(adminLogin(http, base));
      }
      assertEquals(401, adminOverview(http, base, tokens.get(0)).statusCode(),
          "oldest admin session must be evicted when MAX_ADMIN_SESSIONS=32 is exceeded");
      assertEquals(200, adminOverview(http, base, tokens.get(1)).statusCode(),
          "second admin session must still be active");
      assertEquals(200, adminOverview(http, base, tokens.get(32)).statusCode(),
          "newest admin session must be active");
    }
  }

  private static String adminLogin(HttpClient http, String base) throws Exception {
    HttpResponse<String> res = http.send(HttpRequest.newBuilder(URI.create(base + "/api/admin/login"))
        .header("Content-Type", "application/json")
        .header("Origin", "http://localhost:5173")
        .POST(HttpRequest.BodyPublishers.ofString(
            Json.write(Json.obj().put("username", "admin").put("password", "admin-demo-secret"))))
        .build(), HttpResponse.BodyHandlers.ofString());
    assertEquals(200, res.statusCode(), res.body());
    return Json.MAPPER.readTree(res.body()).path("token").asText();
  }

  private static HttpResponse<String> adminOverview(HttpClient http, String base, String token) throws Exception {
    return http.send(HttpRequest.newBuilder(URI.create(base + "/api/admin/overview"))
        .header("Authorization", "Bearer " + token).GET().build(), HttpResponse.BodyHandlers.ofString());
  }

  // ---- P2-D: StatusFeedServer header bounds + RFC 6455 control frame <= 125 --

  @Test
  void statusFeedRejectsOversizedUpgradeHeadersAndOversizedControlFrames() throws Exception {
    Path dir = Files.createTempDirectory(tmp, "p2d-ws");
    try (AegisServer server = new AegisServer(baseConfig(dir))) {
      server.start();
      int wsPort = server.wsPort();

      // 1. > 64 header lines -> rejected (431) & socket closed
      try (Socket s = new Socket("127.0.0.1", wsPort)) {
        s.setSoTimeout(3000);
        StringBuilder req = new StringBuilder("GET / HTTP/1.1\r\nHost: localhost\r\n");
        for (int i = 0; i < 70; i++) {
          req.append("X-Hdr-").append(i).append(": val\r\n");
        }
        req.append("Upgrade: websocket\r\nConnection: Upgrade\r\n")
            .append("Sec-WebSocket-Key: ").append(Base64.getEncoder().encodeToString("0123456789abcdef".getBytes()))
            .append("\r\n\r\n");
        try {
          s.getOutputStream().write(req.toString().getBytes(StandardCharsets.UTF_8));
          s.getOutputStream().flush();
        } catch (IOException ignored) { }
        String statusLine = readFirstLine(s);
        assertTrue(statusLine.startsWith("HTTP/1.1 431"), "expected 431 for >64 headers, got: " + statusLine);
      }

      // 2. > 16 KiB single header line -> rejected (431) & socket closed
      try (Socket s = new Socket("127.0.0.1", wsPort)) {
        s.setSoTimeout(3000);
        String huge = "GET / HTTP/1.1\r\nHost: localhost\r\nX-Big: " + "A".repeat(18 * 1024) + "\r\n\r\n";
        OutputStream out = s.getOutputStream();
        try {
          out.write(huge.getBytes(StandardCharsets.UTF_8));
          out.flush();
        } catch (IOException ignored) {
          // server may already have rejected and closed the socket after reading 16 KiB
        }
        String statusLine = readFirstLine(s);
        assertTrue(statusLine.startsWith("HTTP/1.1 431"), "expected 431 for >16KiB header, got: " + statusLine);
      }

      // 3. RFC 6455 Ping with 125-byte payload -> valid Pong echoed back
      try (Socket s = upgradeRawWs(wsPort)) {
        s.setSoTimeout(3000);
        DataInputStream in = new DataInputStream(s.getInputStream());
        readOneWsFrame(in); // consume initial STATUS_SNAPSHOT
        byte[] ping125 = new byte[125];
        for (int i = 0; i < ping125.length; i++) ping125[i] = (byte) (i & 0x7F);
        sendMaskedFrame(s.getOutputStream(), 0x9, ping125);
        WsFrame reply = readUntilNonText(in);
        assertEquals(0xA, reply.opcode, "valid 125-byte ping must elicit Pong");
        assertEquals(125, reply.payload.length);
      }

      // 4. RFC 6455 Ping with 126-byte payload -> MUST NOT echo corrupted Pong; MUST close cleanly
      try (Socket s = upgradeRawWs(wsPort)) {
        s.setSoTimeout(3000);
        DataInputStream in = new DataInputStream(s.getInputStream());
        readOneWsFrame(in); // consume initial STATUS_SNAPSHOT
        byte[] ping126 = new byte[126];
        sendMaskedFrame(s.getOutputStream(), 0x9, ping126);
        // Drain any queued text frame until Close (0x8) or EOF — must NEVER receive Pong (0xA)
        boolean closedCleanly = false;
        for (int i = 0; i < 10; i++) {
          WsFrame f = readOneWsFrame(in);
          if (f == null || f.opcode == 0x8) {
            closedCleanly = true;
            break;
          }
          assertNotEquals(0xA, f.opcode, "server must NEVER send Pong for control frame > 125 bytes");
        }
        assertTrue(closedCleanly, "oversized control frame must close the WebSocket connection cleanly");
      }

      // 5. RFC 6455 Ping with 64-bit length MSB=1 (negative signed long) -> Close 1002 + closed cleanly
      try (Socket s = upgradeRawWs(wsPort)) {
        s.setSoTimeout(3000);
        DataInputStream in = new DataInputStream(s.getInputStream());
        readOneWsFrame(in); // consume initial STATUS_SNAPSHOT
        OutputStream out = s.getOutputStream();
        out.write(0x89); // FIN + Ping
        out.write(0x80 | 127); // MASK + 64-bit length
        out.write(new byte[] {(byte) 0x80, 0, 0, 0, 0, 0, 0, 1}); // negative signed long
        out.write(new byte[] {1, 2, 3, 4});
        out.flush();
        WsFrame closeFrame = readUntilNonText(in);
        assertNotNull(closeFrame, "negative 64-bit control frame length must elicit Close 1002");
        assertEquals(0x8, closeFrame.opcode);
        assertEquals(2, closeFrame.payload.length);
        int code = ((closeFrame.payload[0] & 0xFF) << 8) | (closeFrame.payload[1] & 0xFF);
        assertEquals(1002, code);
      }
    }
  }

  private static String readFirstLine(Socket s) throws IOException {
    StringBuilder line = new StringBuilder();
    int b;
    while ((b = s.getInputStream().read()) >= 0) {
      if (b == '\n') break;
      if (b != '\r') line.append((char) b);
    }
    return line.toString();
  }

  private record WsFrame(int opcode, byte[] payload) {}

  private static Socket upgradeRawWs(int port) throws Exception {
    Socket s = new Socket("127.0.0.1", port);
    s.setTcpNoDelay(true);
    String key = Base64.getEncoder().encodeToString("0123456789abcdef".getBytes(StandardCharsets.UTF_8));
    String req = "GET / HTTP/1.1\r\nHost: 127.0.0.1:" + port + "\r\nUpgrade: websocket\r\n"
        + "Connection: Upgrade\r\nSec-WebSocket-Key: " + key + "\r\nSec-WebSocket-Version: 13\r\n\r\n";
    s.getOutputStream().write(req.getBytes(StandardCharsets.UTF_8));
    s.getOutputStream().flush();
    StringBuilder head = new StringBuilder();
    int b;
    while ((b = s.getInputStream().read()) >= 0) {
      head.append((char) b);
      if (head.length() >= 4 && head.substring(head.length() - 4).equals("\r\n\r\n")) break;
    }
    assertTrue(head.toString().startsWith("HTTP/1.1 101"), head.toString());
    return s;
  }

  private static void sendMaskedFrame(OutputStream out, int opcode, byte[] payload) throws IOException {
    out.write(0x80 | (opcode & 0x0F));
    if (payload.length < 126) {
      out.write(0x80 | payload.length);
    } else {
      out.write(0x80 | 126);
      out.write((payload.length >>> 8) & 0xFF);
      out.write(payload.length & 0xFF);
    }
    byte[] mask = {1, 2, 3, 4};
    out.write(mask);
    byte[] masked = new byte[payload.length];
    for (int i = 0; i < payload.length; i++) masked[i] = (byte) (payload[i] ^ mask[i & 3]);
    out.write(masked);
    out.flush();
  }

  private static WsFrame readOneWsFrame(DataInputStream in) throws IOException {
    int b0 = in.read();
    if (b0 < 0) return null;
    int b1 = in.read();
    if (b1 < 0) return null;
    int opcode = b0 & 0x0F;
    long len = b1 & 0x7F;
    if (len == 126) len = in.readUnsignedShort();
    else if (len == 127) len = in.readLong();
    byte[] payload = new byte[(int) len];
    in.readFully(payload);
    return new WsFrame(opcode, payload);
  }

  private static WsFrame readUntilNonText(DataInputStream in) throws IOException {
    for (int i = 0; i < 10; i++) {
      WsFrame f = readOneWsFrame(in);
      if (f == null || f.opcode != 0x1) return f;
    }
    return null;
  }

  // ---- P2-E: resumeDevice dispatches RETRY_SCHEDULED immediately -------------

  @Test
  void reconnectDispatchesRetryScheduledImmediatelyWithoutWaitingForNextRetryAt() throws Exception {
    Path dir = Files.createTempDirectory(tmp, "p2e-resume");
    // Very long retry backoff (30 seconds) so timer CANNOT fire during this test
    ServerConfig cfg = ServerConfig.builder(dir.resolve("aegis.db"),
            TestSupport.generateKeystore(dir), "changeit")
        .tlsPort(0).wsPort(0).devicesPerZone(1).argon2(1, 4096, 1)
        .retry(30_000, 3).build();
    try (AegisServer server = new AegisServer(cfg)) {
      server.start();
      DeviceRepo devices = new DeviceRepo(server.db());
      DeliveryRepo deliveries = new DeliveryRepo(server.db());
      String devId = devices.findByCode("DEV-A-F04-A-01").orElseThrow().id();

      try (TestTlsClient admin = loginOp(server.tlsPort(), "admin", "admin-demo-secret")) {
        Envelope pub = admin.request("ALERT_PUBLISH", Json.obj()
            .put("requestId", "req-p2e-1").put("floorNumber", 4).put("zoneCode", "A")
            .put("category", "FIRE").put("priority", "CRITICAL")
            .put("title", "Immediate resume").put("instruction", "SIMULATION")
            .put("simulation", true), 10000);
        assertTrue(pub.payload().path("ok").asBoolean());
        String alertId = pub.payload().path("alertId").asText();

        TestSupport.until("offline delivery parked in RETRY_SCHEDULED", () -> {
          try {
            return deliveries.findByAlert(alertId).stream()
                .anyMatch(d -> d.deviceId().equals(devId) && d.state() == DeliveryState.RETRY_SCHEDULED);
          } catch (SQLException e) {
            return false;
          }
        }, 5000);

        // Device comes online -> MUST receive ALERT_PUSH immediately (< 2s), NOT wait 30s!
        long startMs = System.currentTimeMillis();
        try (TestTlsClient dev = new TestTlsClient(server.tlsPort(), true, true)) {
          loginDeviceAuth(dev, "DEV-A-F04-A-01");
          Envelope push = dev.await("ALERT_PUSH", 2500);
          long elapsed = System.currentTimeMillis() - startMs;
          assertEquals(alertId, push.payload().path("alertId").asText());
          assertTrue(elapsed < 2500, "resumed push should arrive immediately, took " + elapsed + "ms");
        }
      }
    }
  }

  // ---- P2-F: Operator AUTH_RESULT precedes HEARTBEAT -------------------------

  @Test
  void authOperatorAlwaysDeliversAuthResultBeforeHeartbeat() throws Exception {
    Path dir = Files.createTempDirectory(tmp, "p2f-hb");
    ServerConfig cfg = ServerConfig.builder(dir.resolve("aegis.db"),
            TestSupport.generateKeystore(dir), "changeit")
        .tlsPort(0).wsPort(0).devicesPerZone(1).argon2(1, 4096, 1)
        .heartbeat(15, 200).build();
    try (AegisServer server = new AegisServer(cfg)) {
      server.start();
      FrameCodec codec = new FrameCodecImpl();
      for (int i = 0; i < 8; i++) {
        try (TestTlsClient raw = new TestTlsClient(server.tlsPort(), false, false)) {
          String msgId = Json.uuid();
          codec.writeFrame(raw.socket().getOutputStream(), new Envelope(
              Protocol.VERSION, "AUTH_OPERATOR", msgId, null, Json.ts(Instant.now()),
              Json.obj().put("username", "admin").put("password", "admin-demo-secret")));
          raw.socket().setSoTimeout(5000);
          Envelope first = codec.readFrame(raw.socket().getInputStream());
          assertEquals("AUTH_RESULT", first.type(),
              "AUTH_RESULT must arrive BEFORE any HEARTBEAT on iteration " + i);
          assertTrue(first.payload().path("ok").asBoolean());
        }
      }
    }
  }

  // ---- P2-G: Atomic refreshTopology + slowClientDrops Prometheus metric ------

  @Test
  void concurrentRefreshTopologyNeverExposesEmptyMapsToSnapshot() throws Exception {
    Path dir = Files.createTempDirectory(tmp, "p2g-topo");
    try (AegisServer server = new AegisServer(baseConfig(dir))) {
      server.start();
      AtomicBoolean stop = new AtomicBoolean(false);
      AtomicReference<Throwable> failure = new AtomicReference<>();
      ExecutorService pool = Executors.newFixedThreadPool(2);
      CountDownLatch started = new CountDownLatch(1);
      try {
        Future<?> refresher = pool.submit(() -> {
          started.countDown();
          try {
            for (int i = 0; i < 80 && !stop.get(); i++) {
              server.statusFeed().refreshTopology();
            }
          } catch (Throwable t) {
            failure.compareAndSet(null, t);
          } finally {
            stop.set(true);
          }
        });
        started.await();
        while (!stop.get()) {
          JsonNode snap = server.statusFeed().snapshot();
          JsonNode floors = snap.path("floors");
          assertEquals(10, floors.size(), "snapshot must never see empty floors");
          for (JsonNode f : floors) {
            for (JsonNode z : f.path("zones")) {
              assertEquals(1, z.path("devicesTotal").asInt(),
                  "concurrent refreshTopology must never expose devicesTotal=0 for " + z);
              assertFalse(z.path("zoneLabel").asText("").isBlank(),
                  "concurrent refreshTopology must never drop zoneLabel for " + z);
            }
          }
        }
        refresher.get();
        if (failure.get() != null) throw new AssertionError(failure.get());
      } finally {
        stop.set(true);
        pool.shutdownNow();
      }
    }
  }

  @Test
  void clientSessionIncrementsSlowClientDropsOnEvictedLower() throws Exception {
    MetricsRegistry metrics = new MetricsRegistry();
    AtomicBoolean slowDisconnected = new AtomicBoolean(false);
    try (TestSupport.SocketPair pair = TestSupport.socketPair()) {
      // No-op writer executor keeps queue undrained so EVICTED_LOWER is 100% deterministic
      ClientSession session = new ClientSession("sess-drop", pair.sessionSide(),
          new FrameCodecImpl(), 2, Clock.systemUTC(), r -> { }, x -> { },
          x -> slowDisconnected.set(true), metrics);
      Envelope env = new Envelope(Protocol.VERSION, "ALERT_PUSH", Json.uuid(), null,
          Json.ts(Instant.now()), Json.obj());
      assertEquals(BoundedWriterQueue.OfferResult.ACCEPTED, session.send(Priority.INFO, env));
      assertEquals(BoundedWriterQueue.OfferResult.ACCEPTED, session.send(Priority.INFO, env));
      assertEquals(0, metrics.slowClientDrops());

      // Higher priority evicts lower priority -> EVICTED_LOWER increments slowClientDrops
      assertEquals(BoundedWriterQueue.OfferResult.EVICTED_LOWER, session.send(Priority.CRITICAL, env));
      assertEquals(1, metrics.slowClientDrops());
      assertFalse(slowDisconnected.get());

      assertEquals(BoundedWriterQueue.OfferResult.EVICTED_LOWER, session.send(Priority.EMERGENCY, env));
      assertEquals(2, metrics.slowClientDrops());
      assertFalse(slowDisconnected.get());

      // Equal/lower priority on full queue -> REJECTED_SLOW triggers disconnect, does not inc drops
      assertEquals(BoundedWriterQueue.OfferResult.REJECTED_SLOW, session.send(Priority.INFO, env));
      assertEquals(2, metrics.slowClientDrops());
      assertTrue(slowDisconnected.get());
      session.close();
    }
  }

  @Test
  void slowClientQueueEvictionIncrementsSlowClientDropsMetric() throws Exception {
    Path dir = Files.createTempDirectory(tmp, "p2g-drops");
    ServerConfig cfg = ServerConfig.builder(dir.resolve("aegis.db"),
            TestSupport.generateKeystore(dir), "changeit")
        .tlsPort(0).tlsBindHost("127.0.0.1").wsPort(0).http(0).devicesPerZone(1).argon2(1, 4096, 1)
        .heartbeat(60_000, 3).retry(60_000, 3)
        .writerQueueCapacity(4)
        .build();
    try (AegisServer server = new AegisServer(cfg)) {
      server.start();
      try (TestTlsClient slow = new TestTlsClient(server.tlsPort(), false, false)) {
        slow.socket().setReceiveBufferSize(4096);
        Envelope auth = loginDeviceAuth(slow, "DEV-A-F03-A-01");
        String devId = auth.payload().path("deviceId").asText();
        ClientSession session = server.sessions().deviceSession(devId);
        assertNotNull(session);

        // Fill the loopback TCP buffer + cap-4 writer queue with INFO frames; whenever the queue
        // reaches capacity 4, probe with a CRITICAL frame until writerLoop stalls in the kernel
        // write() and BoundedWriterQueue deterministically returns EVICTED_LOWER.
        Envelope infoFrame = new Envelope(Protocol.VERSION, "ALERT_PUSH", Json.uuid(), null,
            Json.ts(Instant.now()), Json.obj().put("body", "x".repeat(4000)));
        Envelope critFrame = new Envelope(Protocol.VERSION, "ALERT_PUSH", Json.uuid(), null,
            Json.ts(Instant.now()), Json.obj().put("priority", "CRITICAL"));
        boolean evicted = false;
        for (int i = 0; i < 800 && !evicted; i++) {
          if (session.writerQueue().size() < 4) {
            BoundedWriterQueue.OfferResult r = session.send(Priority.INFO, infoFrame);
            assertNotEquals(BoundedWriterQueue.OfferResult.REJECTED_SLOW, r);
          } else {
            BoundedWriterQueue.OfferResult r = session.send(Priority.CRITICAL, critFrame);
            if (r == BoundedWriterQueue.OfferResult.EVICTED_LOWER) {
              evicted = true;
            }
          }
        }
        assertTrue(evicted, "expected EVICTED_LOWER once loopback TCP buffer stalled writerLoop");
        assertTrue(server.metrics().slowClientDrops() >= 1,
            "aegis_slow_client_drops_total must reflect EVICTED_LOWER drops (got "
                + server.metrics().slowClientDrops() + ")");

        HttpClient http = HttpClient.newHttpClient();
        String body = http.send(
            HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.httpPort() + "/metrics")).build(),
            HttpResponse.BodyHandlers.ofString()).body();
        Matcher m = Pattern.compile("(?m)^aegis_slow_client_drops_total (\\d+)$").matcher(body);
        assertTrue(m.find(), body);
        assertTrue(Long.parseLong(m.group(1)) >= 1, body);
      }
    }
  }

  @Test
  void recentSosReportsFiltersByTimeLimitAndDeduplicates() throws Exception {
    Db db = new Db(tmp.resolve("sos-store.db"));
    new MigrationRunner(db).migrate();
    Clock clock = Clock.systemUTC();
    ServerStore store = new ServerStore(db, clock, new AlertRepo(db, clock), new DeliveryRepo(db, clock));
    Instant now = clock.instant();
    try (Connection c = db.open();
         PreparedStatement ps = c.prepareStatement(
             "INSERT INTO audit_events(id,occurred_at,actor_id,action,scope,outcome,correlation_id,payload_json) "
                 + "VALUES(?,?,?,?,?,?,?,?)")) {
      // 1. Old event (> 30 min ago) -> excluded
      insertSosAudit(ps, now.minusSeconds(3600), "d1", "F01-A", "OK", "sos-old", "FIRE", "old");
      // 2. Recent OK #1
      insertSosAudit(ps, now.minusSeconds(120), "d1", "F01-A", "OK", "sos-1", "MEDICAL", "first");
      // 3. Duplicate bounce of #1 -> excluded by outcome='OK'
      insertSosAudit(ps, now.minusSeconds(115), "d1", "F01-A", "DUPLICATE", "sos-1", "MEDICAL", "first");
      // 4. Recent OK #2 (newest)
      insertSosAudit(ps, now.minusSeconds(10), "d2", "F05-A", "OK", "sos-2", "SECURITY", "second");
    }

    var allRecent = store.recentSosReports(now.minusSeconds(1800), 10);
    assertEquals(2, allRecent.size());
    assertEquals("sos-2", allRecent.get(0).path("sosId").asText());
    assertEquals("SECURITY", allRecent.get(0).path("kind").asText());
    assertEquals("sos-1", allRecent.get(1).path("sosId").asText());
    assertEquals("MEDICAL", allRecent.get(1).path("kind").asText());

    var limited = store.recentSosReports(now.minusSeconds(1800), 1);
    assertEquals(1, limited.size());
    assertEquals("sos-2", limited.get(0).path("sosId").asText());
  }

  private static void insertSosAudit(PreparedStatement ps, Instant at, String devId, String zone,
                                     String outcome, String sosId, String kind, String note)
      throws SQLException {
    ps.setString(1, UUID.randomUUID().toString());
    ps.setString(2, Json.ts(at));
    ps.setString(3, devId);
    ps.setString(4, "DEVICE_SOS");
    ps.setString(5, zone);
    ps.setString(6, outcome);
    ps.setString(7, "corr-" + sosId);
    ps.setString(8, Json.write(Json.obj()
        .put("sosId", sosId)
        .put("deviceId", devId)
        .put("deviceCode", "DEV-" + devId)
        .put("floorNumber", 5)
        .put("zoneCode", zone)
        .put("zoneLabel", "Zone Label " + zone)
        .put("kind", kind)
        .put("note", note)
        .put("at", Json.ts(at))));
    ps.executeUpdate();
  }

  // ---- P2-C: SSLSocket closes immediately on handshake failure ---------------

  @Test
  void loopbackEbspClientClosesSocketOnTlsHandshakeFailure() throws Exception {
    Path dirA = Files.createTempDirectory(tmp, "p2c-ks-a");
    Path dirB = Files.createTempDirectory(tmp, "p2c-ks-b");
    Path ksServer = TestSupport.generateKeystore(dirA);
    Path ksOther = TestSupport.generateKeystore(dirB);
    var clientSsl = LoopbackEbspClient.pinnedContext(ksOther, "changeit"); // does NOT trust ksServer

    ServerConfig serverCfg = ServerConfig.builder(dirA.resolve("s.db"), ksServer, "changeit")
        .tlsPort(0).tlsBindHost("127.0.0.1").wsPort(0).devicesPerZone(1).argon2(1, 4096, 1).build();
    var serverCtx = TlsGateway.sslContext(serverCfg);
    AtomicReference<Socket> acceptedRef = new AtomicReference<>();
    CountDownLatch closedOnServer = new CountDownLatch(1);
    try (var ss = (javax.net.ssl.SSLServerSocket) serverCtx.getServerSocketFactory()
        .createServerSocket(0, 16, java.net.InetAddress.getLoopbackAddress())) {
      int port = ss.getLocalPort();
      Thread serverThread = Thread.ofVirtual().start(() -> {
        try (Socket s = ss.accept()) {
          acceptedRef.set(s);
          s.setSoTimeout(3000);
          try {
            ((javax.net.ssl.SSLSocket) s).startHandshake();
          } catch (IOException ignored) {
            // expected certificate rejection
          }
          // After client closes its socket on failure, read returns -1 or IOException immediately
          try {
            while (s.getInputStream().read() != -1) { }
          } catch (IOException ignored) { }
          closedOnServer.countDown();
        } catch (IOException ignored) {
          closedOnServer.countDown();
        }
      });

      assertThrows(IOException.class, () ->
          LoopbackEbspClient.openOperator(clientSsl, port, "admin", "admin-demo-secret"));
      assertTrue(closedOnServer.await(3, java.util.concurrent.TimeUnit.SECONDS),
          "client must close SSLSocket immediately when startHandshake fails");
      serverThread.join(2000);
    }
  }

  // ---- P2-A: concurrent ALERT_UPDATE vs ALERT_CANCEL via real server ---------

  @Test
  void concurrentAlertUpdateAndCancelLeavesConsistentDatabaseState() throws Exception {
    Path dir = Files.createTempDirectory(tmp, "p2a-race");
    try (AegisServer server = new AegisServer(baseConfig(dir))) {
      server.start();
      AlertRepo alerts = new AlertRepo(server.db());
      DeliveryRepo deliveries = new DeliveryRepo(server.db());
      try (TestTlsClient op1 = loginOp(server.tlsPort(), "admin", "admin-demo-secret");
           TestTlsClient op2 = loginOp(server.tlsPort(), "admin", "admin-demo-secret")) {
        for (int i = 0; i < 5; i++) {
          Envelope pub = op1.request("ALERT_PUBLISH", Json.obj()
              .put("requestId", "req-race-pub-" + i)
              .put("floorNumber", 2).put("zoneCode", "A")
              .put("category", "FIRE").put("priority", "CRITICAL")
              .put("title", "Race " + i).put("instruction", "SIMULATION")
              .put("simulation", true), 10000);
          assertTrue(pub.payload().path("ok").asBoolean());
          String alertId = pub.payload().path("alertId").asText();

          CountDownLatch go = new CountDownLatch(1);
          ExecutorService pool = Executors.newFixedThreadPool(2);
          try {
            int round = i;
            Future<Envelope> fUpd = pool.submit(() -> {
              go.await();
              return op1.request("ALERT_UPDATE", Json.obj()
                  .put("requestId", "req-race-upd-" + round).put("alertId", alertId)
                  .put("title", "Updated " + round), 10000);
            });
            Future<Envelope> fCan = pool.submit(() -> {
              go.await();
              return op2.request("ALERT_CANCEL", Json.obj()
                  .put("requestId", "req-race-can-" + round).put("alertId", alertId)
                  .put("reason", "cancelled"), 10000);
            });
            go.countDown();
            Envelope rUpd = fUpd.get();
            Envelope rCan = fCan.get();

            // Cancel MUST succeed (either first or after update), never INTERNAL error
            assertTrue(rCan.payload().path("ok").asBoolean(), rCan.payload().toString());
            if (!rUpd.payload().path("ok").asBoolean()) {
              assertEquals("CONFLICT", rUpd.payload().path("code").asText(),
                  "lost update race must return CONFLICT, not INTERNAL: " + rUpd.payload());
            }
            // Post-condition: alert is CANCELLED and NO delivery is left active
            assertEquals(AlertState.CANCELLED, alerts.findById(alertId).orElseThrow().state());
            for (Delivery d : deliveries.findByAlert(alertId)) {
              assertFalse(d.state().isActive(),
                  "cancelled alert must never have an active delivery after update/cancel race: " + d);
            }
          } finally {
            pool.shutdownNow();
          }
        }
      }
    }
  }
}
