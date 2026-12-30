package aegis.server;

import aegis.persistence.AuditRepo;
import aegis.protocol.Envelope;
import aegis.protocol.FrameCodec;
import aegis.protocol.FrameCodecImpl;
import aegis.protocol.Protocol;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * TDD regression tests for Bug #1 (frame-budget overflow > 65,536 B on 480-device buildings):
 * verifies that ADMIN_QUERY (DEVICES, AUDIT, USERS, GRANTS), ALERT_STATUS, TEMPLATE_LIST,
 * and WebBridgeServer /api/admin/devices?limit=500 never exceed Protocol.MAX_FRAME_BYTES
 * or drop the operator TLS socket.
 */
class AdminFrameBudgetTest {

  private static final FrameCodec CODEC = new FrameCodecImpl();

  private static Path tmp;
  private static AegisServer server;
  private static HttpClient http;

  @BeforeAll
  static void start() throws Exception {
    tmp = Files.createTempDirectory("aegis-frame-budget");
    // Full 480-device building: 10 floors x 4 zones x 12 devices/zone = 480 devices
    server = new AegisServer(ServerConfig.builder(tmp.resolve("aegis.db"),
            TestSupport.generateKeystore(tmp), "changeit")
        .tlsPort(0).wsPort(0).bridge(0).devicesPerZone(12).argon2(1, 4096, 1).build());
    server.start();
    http = HttpClient.newHttpClient();

    // Seed 320 audit events with realistic Vietnamese scope labels so 300 raw rows > 65,536 B
    AuditRepo audit = new AuditRepo(server.db());
    for (int i = 0; i < 320; i++) {
      audit.append("admin", "ADMIN_DEVICE_TOGGLE",
          "AEGIS-BLD-A/Phòng Kỹ thuật điện & UPS/DEV-A-F01-C-" + String.format("%03d", i),
          "OK", "corr-budget-" + i, null);
    }
  }

  @AfterAll
  static void stop() {
    if (server != null) server.close();
  }

  private static TestTlsClient loginAdmin() throws Exception {
    TestTlsClient c = new TestTlsClient(server.tlsPort(), true, true);
    c.request("HELLO", Json.obj().put("clientType", "OPERATOR"), 5000);
    Envelope auth = c.request("AUTH_OPERATOR",
        Json.obj().put("username", "admin").put("password", "admin-demo-secret"), 10000);
    assertTrue(auth.payload().path("ok").asBoolean(), auth.payload().toString());
    return c;
  }

  private static TestTlsClient loginDevice(String deviceCode) throws Exception {
    TestTlsClient c = new TestTlsClient(server.tlsPort(), true, true);
    c.request("HELLO", Json.obj().put("clientType", "DEVICE").put("deviceId", deviceCode), 5000);
    Envelope auth = c.request("AUTH_DEVICE",
        Json.obj().put("deviceCode", deviceCode).put("credential", "device-demo-secret"), 10000);
    assertTrue(auth.payload().path("ok").asBoolean(), auth.payload().toString());
    return c;
  }

  private static int assertWithinFrameBudget(Envelope reply, String label) throws Exception {
    byte[] encoded = CODEC.encode(reply);
    int bodyBytes = encoded.length - Protocol.PREFIX_BYTES;
    assertTrue(bodyBytes <= Protocol.MAX_FRAME_BYTES,
        label + " body bytes " + bodyBytes + " exceeded MAX_FRAME_BYTES " + Protocol.MAX_FRAME_BYTES);
    assertTrue(encoded.length <= Protocol.MAX_FRAME_BYTES,
        label + " encoded frame bytes " + encoded.length + " exceeded MAX_FRAME_BYTES " + Protocol.MAX_FRAME_BYTES);
    System.out.printf("FRAME_BUDGET_VERIFIED %s: wireBytes=%d bodyBytes=%d (limit=%d)%n",
        label, encoded.length, bodyBytes, Protocol.MAX_FRAME_BYTES);
    return encoded.length;
  }

  @Test
  void adminQueryDevicesAndAuditOn480DeviceBuildingStayWithinFrameBudgetAndKeepSocketAlive()
      throws Exception {
    try (TestTlsClient admin = loginAdmin()) {
      // 1) Exact live OperatorApp query (limit=300 on 480-device building: previously 70,965 B -> EOFException)
      Envelope dev300 = admin.request("ADMIN_QUERY",
          Json.obj().put("kind", "DEVICES").put("onlyEnabled", false).put("limit", 300), 10000);
      assertEquals("COMMAND_RESULT", dev300.type());
      assertTrue(dev300.payload().path("ok").asBoolean(), dev300.payload().toString());
      assertWithinFrameBudget(dev300, "ADMIN_QUERY(DEVICES, limit=300)");
      assertTrue(dev300.payload().path("truncated").asBoolean(), "300 devices must be trimmed to fit frame");
      assertEquals(480, dev300.payload().path("totalCount").asInt());
      int ret300 = dev300.payload().path("returnedCount").asInt();
      assertTrue(ret300 > 0 && ret300 < 300, "returnedCount=" + ret300);
      assertEquals(ret300, dev300.payload().path("devices").size());

      // 2) Full 480-device query (limit=500)
      Envelope dev500 = admin.request("ADMIN_QUERY",
          Json.obj().put("kind", "DEVICES").put("onlyEnabled", false).put("limit", 500), 10000);
      assertEquals("COMMAND_RESULT", dev500.type());
      assertTrue(dev500.payload().path("ok").asBoolean(), dev500.payload().toString());
      assertWithinFrameBudget(dev500, "ADMIN_QUERY(DEVICES, limit=500)");
      assertTrue(dev500.payload().path("truncated").asBoolean(), "480 devices must be trimmed to fit frame");
      assertEquals(480, dev500.payload().path("totalCount").asInt());
      int ret500 = dev500.payload().path("returnedCount").asInt();
      assertTrue(ret500 > 0 && ret500 < 480, "returnedCount=" + ret500);
      assertEquals(ret500, dev500.payload().path("devices").size());

      // 3) Large AUDIT query (limit=300 over >320 audit rows)
      Envelope audit = admin.request("ADMIN_QUERY",
          Json.obj().put("kind", "AUDIT").put("limit", 300), 10000);
      assertEquals("COMMAND_RESULT", audit.type());
      assertTrue(audit.payload().path("ok").asBoolean(), audit.payload().toString());
      assertWithinFrameBudget(audit, "ADMIN_QUERY(AUDIT, limit=300)");
      assertTrue(audit.payload().path("truncated").asBoolean(), "300 large audit rows must be trimmed to fit frame");
      assertEquals(300, audit.payload().path("totalCount").asInt());
      int retAudit = audit.payload().path("returnedCount").asInt();
      assertTrue(retAudit > 0 && retAudit < 300, "returnedCount=" + retAudit);
      assertEquals(retAudit, audit.payload().path("audit").size());

      // 4) Follow-up OVERVIEW on the exact same TLS socket must succeed (socket not dropped)
      Envelope ov = admin.request("ADMIN_QUERY", Json.obj().put("kind", "OVERVIEW"), 10000);
      assertEquals("COMMAND_RESULT", ov.type());
      assertTrue(ov.payload().path("ok").asBoolean(), ov.payload().toString());
      assertEquals(480, ov.payload().path("devicesTotal").asInt());
      assertFalse(admin.isClosed(), "admin TLS session must stay open");
    }
  }

  @Test
  void onlineDevicesArePrioritizedBeforeTailTruncation() throws Exception {
    // DEV-A-F10-D-12 is the very last device alphabetically on floor 10; when online, it must not be truncated away
    try (TestTlsClient dev = loginDevice("DEV-A-F10-D-12");
         TestTlsClient admin = loginAdmin()) {
      Envelope dev500 = admin.request("ADMIN_QUERY",
          Json.obj().put("kind", "DEVICES").put("onlyEnabled", false).put("limit", 500), 10000);
      assertTrue(dev500.payload().path("ok").asBoolean(), dev500.payload().toString());
      assertWithinFrameBudget(dev500, "ADMIN_QUERY(DEVICES, online prioritized)");
      JsonNode first = dev500.payload().path("devices").get(0);
      assertEquals("DEV-A-F10-D-12", first.path("deviceCode").asText(),
          "online device on floor 10 must be prioritized first before offline tail");
      assertTrue(first.path("online").asBoolean());
    }
  }

  @Test
  void alertStatusAndTemplateListStayWithinFrameBudgetOn480Devices() throws Exception {
    try (TestTlsClient admin = loginAdmin()) {
      Envelope pub = admin.request("ALERT_PUBLISH", Json.obj()
          .put("requestId", "req-budget-480")
          .put("category", "FIRE_DRILL")
          .put("priority", "WARNING")
          .put("title", "SIMULATION — 480 device frame budget drill")
          .put("instruction", "SIMULATION — training only.")
          .put("simulation", true), 15000);
      assertTrue(pub.payload().path("ok").asBoolean(), pub.payload().toString());
      assertEquals(480, pub.payload().path("deliveryCount").asInt());
      String alertId = pub.payload().path("alertId").asText();

      Envelope st = admin.request("ALERT_STATUS", Json.obj().put("alertId", alertId), 10000);
      assertTrue(st.payload().path("ok").asBoolean(), st.payload().toString());
      assertWithinFrameBudget(st, "ALERT_STATUS(480 unconfirmed)");
      assertEquals(480, st.payload().path("targeted").asInt());
      assertEquals(480, st.payload().path("totalCount").asInt());
      assertTrue(st.payload().path("truncated").asBoolean());
      int retUnconf = st.payload().path("returnedCount").asInt();
      assertTrue(retUnconf > 0 && retUnconf < 480, "returnedCount=" + retUnconf);
      assertEquals(retUnconf, st.payload().path("unconfirmed").size());

      Envelope tpl = admin.request("TEMPLATE_LIST", Json.obj(), 10000);
      assertTrue(tpl.payload().path("ok").asBoolean(), tpl.payload().toString());
      assertWithinFrameBudget(tpl, "TEMPLATE_LIST");
      assertTrue(tpl.payload().path("templates").size() >= 8);
      assertEquals(10, tpl.payload().path("floors").size());
      assertEquals(40, tpl.payload().path("zones").size());

      // Cancel test alert so it doesn't interfere with other tests
      Envelope cancel = admin.request("ALERT_CANCEL", Json.obj()
          .put("requestId", "req-budget-480-cancel")
          .put("alertId", alertId)
          .put("reason", "test cleanup"), 10000);
      assertTrue(cancel.payload().path("ok").asBoolean(), cancel.payload().toString());
    }
  }

  @Test
  void webBridgeAdminDevicesLimit500On480DeviceSeedReturns200Cleanly() throws Exception {
    String base = "http://127.0.0.1:" + server.bridgePort();
    HttpResponse<String> login = http.send(HttpRequest.newBuilder(URI.create(base + "/api/admin/login"))
        .header("Content-Type", "application/json")
        .header("Origin", "http://localhost:5173")
        .POST(HttpRequest.BodyPublishers.ofString(
            Json.write(Json.obj().put("username", "admin").put("password", "admin-demo-secret"))))
        .build(), HttpResponse.BodyHandlers.ofString());
    assertEquals(200, login.statusCode(), login.body());
    String token = Json.MAPPER.readTree(login.body()).path("token").asText();

    HttpResponse<String> devs = http.send(
        HttpRequest.newBuilder(URI.create(base + "/api/admin/devices?limit=500"))
            .header("Authorization", "Bearer " + token).GET().build(),
        HttpResponse.BodyHandlers.ofString());
    assertEquals(200, devs.statusCode(), devs.body());
    JsonNode dj = Json.MAPPER.readTree(devs.body());
    assertTrue(dj.path("ok").asBoolean(), devs.body());
    assertTrue(dj.path("truncated").asBoolean(), devs.body());
    assertEquals(480, dj.path("totalCount").asInt(), devs.body());
    assertEquals(dj.path("devices").size(), dj.path("returnedCount").asInt(), devs.body());
    assertTrue(dj.path("returnedCount").asInt() > 0);

    // Follow-up overview with the same Bearer token must stay 200 (bridge TLS socket stayed alive)
    HttpResponse<String> ov = http.send(
        HttpRequest.newBuilder(URI.create(base + "/api/admin/overview"))
            .header("Authorization", "Bearer " + token).GET().build(),
        HttpResponse.BodyHandlers.ofString());
    assertEquals(200, ov.statusCode(), ov.body());
    assertEquals(480, Json.MAPPER.readTree(ov.body()).path("devicesTotal").asInt());
  }

  @Test
  void adminQueryUsersAndGrantsWithHundredsOfRowsStayWithinFrameBudget() throws Exception {
    Path extraTmp = Files.createTempDirectory("aegis-users-grants-budget");
    try (AegisServer extraServer = new AegisServer(ServerConfig.builder(extraTmp.resolve("aegis.db"),
            TestSupport.generateKeystore(extraTmp), "changeit")
        .tlsPort(0).wsPort(0).devicesPerZone(1).argon2(1, 4096, 1).build())) {
      extraServer.start();
      String now = Json.ts(Instant.now());
      String buildingId = extraServer.config().buildingId();
      try (Connection c = extraServer.db().open()) {
        c.setAutoCommit(false);
        try (PreparedStatement pu = c.prepareStatement(
                 "INSERT INTO users(id,username,password_hash,role,enabled,created_at) VALUES(?,?,?,?,0,?)");
             PreparedStatement pg = c.prepareStatement(
                 "INSERT INTO role_grants(id,user_id,building_id,floor_id,scope,granted_at) VALUES(?,?,?,NULL,'PUBLISH',?)")) {
          for (int i = 0; i < 450; i++) {
            String uid = UUID.randomUUID().toString();
            pu.setString(1, uid);
            pu.setString(2, "bulk-operator-user-" + String.format("%04d", i));
            pu.setString(3, "disabled-placeholder-hash");
            pu.setString(4, "SECURITY_OPERATOR");
            pu.setString(5, now);
            pu.addBatch();

            pg.setString(1, UUID.randomUUID().toString());
            pg.setString(2, uid);
            pg.setString(3, buildingId);
            pg.setString(4, now);
            pg.addBatch();
          }
          pu.executeBatch();
          pg.executeBatch();
        }
        c.commit();
      }

      try (TestTlsClient admin = new TestTlsClient(extraServer.tlsPort(), true, true)) {
        admin.request("HELLO", Json.obj().put("clientType", "OPERATOR"), 5000);
        Envelope auth = admin.request("AUTH_OPERATOR",
            Json.obj().put("username", "admin").put("password", "admin-demo-secret"), 10000);
        assertTrue(auth.payload().path("ok").asBoolean());

        Envelope users = admin.request("ADMIN_QUERY", Json.obj().put("kind", "USERS"), 10000);
        assertTrue(users.payload().path("ok").asBoolean(), users.payload().toString());
        assertWithinFrameBudget(users, "ADMIN_QUERY(USERS, 454 rows)");
        assertTrue(users.payload().path("truncated").asBoolean());
        assertTrue(users.payload().path("totalCount").asInt() >= 454);
        assertEquals(users.payload().path("users").size(), users.payload().path("returnedCount").asInt());
        assertTrue(users.payload().path("returnedCount").asInt() > 0);

        Envelope grants = admin.request("ADMIN_QUERY", Json.obj().put("kind", "GRANTS"), 10000);
        assertTrue(grants.payload().path("ok").asBoolean(), grants.payload().toString());
        assertWithinFrameBudget(grants, "ADMIN_QUERY(GRANTS, 452 rows)");
        assertTrue(grants.payload().path("truncated").asBoolean());
        assertTrue(grants.payload().path("totalCount").asInt() >= 452);
        assertEquals(grants.payload().path("grants").size(), grants.payload().path("returnedCount").asInt());
        assertTrue(grants.payload().path("returnedCount").asInt() > 0);

        Envelope ov = admin.request("ADMIN_QUERY", Json.obj().put("kind", "OVERVIEW"), 10000);
        assertTrue(ov.payload().path("ok").asBoolean());
      }
    }
  }

  @Test
  void oversizedTemplateListStaysWithinFrameBudgetOverTls() throws Exception {
    Path tplTmp = Files.createTempDirectory("aegis-tpl-budget");
    try (AegisServer tplServer = new AegisServer(ServerConfig.builder(tplTmp.resolve("aegis.db"),
            TestSupport.generateKeystore(tplTmp), "changeit")
        .tlsPort(0).wsPort(0).devicesPerZone(1).argon2(1, 4096, 1).build())) {
      tplServer.start();
      String longVi = "Cảnh báo khẩn cấp — Hướng dẫn sơ tán chi tiết theo quy trình an toàn tòa nhà. ".repeat(8);
      try (Connection c = tplServer.db().open()) {
        c.setAutoCommit(false);
        try (PreparedStatement pt = c.prepareStatement(
                 "INSERT INTO alert_templates(id,code,category,priority,enabled) VALUES(?,?,?,'WARNING',1)");
             PreparedStatement pl = c.prepareStatement(
                 "INSERT INTO alert_template_locales(template_id,locale,title,body) VALUES(?,?,?,?)")) {
          for (int i = 0; i < 120; i++) {
            String tid = UUID.randomUUID().toString();
            pt.setString(1, tid);
            pt.setString(2, "BULK_TPL_" + String.format("%03d", i));
            pt.setString(3, "DRILL");
            pt.addBatch();

            pl.setString(1, tid);
            pl.setString(2, "vi");
            pl.setString(3, "Mẫu cảnh báo mở rộng số " + i);
            pl.setString(4, longVi);
            pl.addBatch();
          }
          pt.executeBatch();
          pl.executeBatch();
        }
        c.commit();
      }
      try (TestTlsClient admin = new TestTlsClient(tplServer.tlsPort(), true, true)) {
        admin.request("HELLO", Json.obj().put("clientType", "OPERATOR"), 5000);
        Envelope auth = admin.request("AUTH_OPERATOR",
            Json.obj().put("username", "admin").put("password", "admin-demo-secret"), 10000);
        assertTrue(auth.payload().path("ok").asBoolean());

        Envelope tpl = admin.request("TEMPLATE_LIST", Json.obj(), 10000);
        assertTrue(tpl.payload().path("ok").asBoolean(), tpl.payload().toString());
        assertWithinFrameBudget(tpl, "TEMPLATE_LIST(120+ large templates)");
        assertTrue(tpl.payload().path("truncated").asBoolean());
        assertTrue(tpl.payload().path("templates").size() > 0);
        assertEquals(10, tpl.payload().path("floors").size(), "floors must not be starved");
        assertEquals(40, tpl.payload().path("zones").size(), "zones must not be starved");
      }
    }
  }

  @Test
  void fitArrayToFrameBudgetRespectsExactUtf8ByteLength() throws Exception {
    com.fasterxml.jackson.databind.node.ArrayNode src = Json.MAPPER.createArrayNode();
    for (int i = 0; i < 50; i++) {
      // Multi-byte Vietnamese text: UTF-8 byte length is substantially larger than String.length()
      src.addObject().put("idx", i).put("label", "Phòng Kỹ thuật điện & Điều hòa trung tâm #" + i);
    }
    com.fasterxml.jackson.databind.node.ObjectNode extra = Json.obj().put("kind", "DEVICES");
    com.fasterxml.jackson.databind.node.ArrayNode fitted =
        MessageRouter.fitArrayToFrameBudget(extra, "devices", src, 1_000);
    assertTrue(MessageRouter.utf8Bytes(fitted) <= 1_000,
        "fitted array bytes=" + MessageRouter.utf8Bytes(fitted));
    assertEquals(50, extra.path("totalCount").asInt());
    assertEquals(fitted.size(), extra.path("returnedCount").asInt());
    assertTrue(fitted.size() > 0 && fitted.size() < 50);
    assertTrue(extra.path("truncated").asBoolean());

    // Even with a max-length correlationId (128 chars) + large pre-existing payload metadata,
    // remainingArrayBudget keeps the full encoded envelope <= 65,536 B
    Envelope bigCorrReq = new Envelope(Protocol.VERSION, "ADMIN_QUERY",
        "c".repeat(128), null, Json.ts(Instant.now()), Json.obj().put("kind", "DEVICES"));
    com.fasterxml.jackson.databind.node.ArrayNode bigSrc = Json.MAPPER.createArrayNode();
    for (int i = 0; i < 480; i++) {
      bigSrc.addObject().put("deviceCode", "DEV-" + i)
          .put("zoneLabel", "Phòng Kỹ thuật điện & UPS — Tầng " + (i % 10 + 1));
    }
    com.fasterxml.jackson.databind.node.ObjectNode out = Json.obj()
        .put("kind", "DEVICES")
        .put("note", "n".repeat(12_000));
    int budget = MessageRouter.remainingArrayBudget(bigCorrReq, out, MessageRouter.MAX_REPLY_ARRAY_BYTES);
    MessageRouter.fitArrayToFrameBudget(out, "devices", bigSrc, budget);
    out.put("ok", true);
    Envelope reply = new Envelope(Protocol.VERSION, "COMMAND_RESULT", Json.uuid(),
        bigCorrReq.messageId(), Json.ts(Instant.now()), out);
    assertWithinFrameBudget(reply, "synthetic max-length correlationId + large metadata reply");
  }
}
