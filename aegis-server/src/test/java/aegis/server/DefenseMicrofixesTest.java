package aegis.server;

import aegis.persistence.Db;
import aegis.persistence.DeviceRepo;
import aegis.protocol.Envelope;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Defense micro-fixes: exact per-alert funnel counters (received/acknowledged from real
 * DeliveryState), FLOOR_MANAGER SOS scoping, and a short ALL_CLEAR title that fits the TFT.
 */
class DefenseMicrofixesTest {

  private Path tmp;
  private AegisServer server;
  private DeviceRepo devices;

  @BeforeEach
  void setUp() throws Exception {
    tmp = Files.createTempDirectory("aegis-microfix");
    server = new AegisServer(ServerConfig.builder(tmp.resolve("aegis.db"),
            TestSupport.generateKeystore(tmp), "changeit")
        .tlsPort(0).wsPort(0)
        .devicesPerZone(1)
        .retry(60_000, 3)
        .statusBatchMs(100)
        .argon2(1, 4096, 1)
        .build());
    server.start();
    devices = new DeviceRepo(new Db(server.config().dbFile()));
  }

  @AfterEach
  void tearDown() {
    if (server != null) server.close();
  }

  private TestTlsClient loginOp(String user, String pass) throws Exception {
    TestTlsClient c = new TestTlsClient(server.tlsPort(), true, true);
    c.request("HELLO", Json.obj().put("clientType", "OPERATOR"), 5000);
    Envelope auth = c.request("AUTH_OPERATOR", Json.obj().put("username", user).put("password", pass), 10000);
    assertTrue(auth.payload().path("ok").asBoolean(), auth.payload().toString());
    return c;
  }

  private TestTlsClient loginDevice(String code) throws Exception {
    TestTlsClient c = new TestTlsClient(server.tlsPort(), true, true);
    c.request("HELLO", Json.obj().put("clientType", "DEVICE").put("deviceId", code), 5000);
    Envelope auth = c.request("AUTH_DEVICE",
        Json.obj().put("deviceCode", code).put("credential", "device-demo-secret"), 10000);
    assertTrue(auth.payload().path("ok").asBoolean(), auth.payload().toString());
    return c;
  }

  private static JsonNode findAlert(JsonNode arr, String alertId) {
    for (JsonNode n : arr) {
      if (alertId.equals(n.path("alertId").asText())) return n;
    }
    return null;
  }

  @Test
  void activeAlertsExposeExactReceivedAndAcknowledgedFromDeliveryState() throws Exception {
    String devCode = "DEV-A-F07-A-01";
    String devId = devices.findByCode(devCode).orElseThrow().id();
    try (TestTlsClient admin = loginOp("admin", "admin-demo-secret");
         TestTlsClient dev = loginDevice(devCode)) {
      // Floor 7 has 4 devices (1 per zone A..D); only F07-A is online.
      Envelope pub = admin.request("ALERT_PUBLISH", Json.obj()
          .put("requestId", "req-funnel").put("category", "FIRE").put("priority", "CRITICAL")
          .put("title", "Funnel").put("instruction", "SIMULATION").put("simulation", true)
          .put("floorNumber", 7), 10000);
      assertTrue(pub.payload().path("ok").asBoolean(), pub.payload().toString());
      String alertId = pub.payload().path("alertId").asText();
      Envelope push = dev.await("ALERT_PUSH", 5000);
      String deliveryId = push.payload().path("deliveryId").asText();

      JsonNode before = findAlert(server.statusFeed().snapshot().get("activeAlerts"), alertId);
      assertNotNull(before);
      assertEquals(4, before.path("targeted").asInt());
      assertTrue(before.has("received") && before.has("acknowledged"), before.toString());
      assertEquals(0, before.path("received").asInt(), before.toString());
      assertEquals(0, before.path("acknowledged").asInt(), before.toString());

      Envelope ackR = dev.request("ACK_RECEIVED", Json.obj().put("alertId", alertId)
          .put("deliveryId", deliveryId).put("revision", 1).put("deviceId", devId), 5000);
      assertTrue(ackR.payload().path("ok").asBoolean(), ackR.payload().toString());
      JsonNode afterR = findAlert(server.statusFeed().snapshot().get("activeAlerts"), alertId);
      assertEquals(1, afterR.path("received").asInt(), afterR.toString());
      assertEquals(1, afterR.path("acknowledged").asInt(), afterR.toString());
      assertEquals(0, afterR.path("userAcknowledged").asInt(), afterR.toString());

      Envelope ackU = dev.request("ACK_USER", Json.obj().put("alertId", alertId)
          .put("deliveryId", deliveryId).put("revision", 1).put("deviceId", devId), 5000);
      assertTrue(ackU.payload().path("ok").asBoolean(), ackU.payload().toString());
      JsonNode afterU = findAlert(server.statusFeed().snapshot().get("activeAlerts"), alertId);
      assertEquals(4, afterU.path("targeted").asInt());
      assertEquals(1, afterU.path("received").asInt(), "offline devices must keep received < targeted: " + afterU);
      assertEquals(1, afterU.path("acknowledged").asInt(), afterU.toString());
      assertEquals(1, afterU.path("userAcknowledged").asInt(), afterU.toString());
    }
  }

  @Test
  void floorManagerSnapshotHidesSosReportsFromOtherFloors() throws Exception {
    Instant now = Instant.now();
    server.statusFeed().sosReported("sos-f5", devices.findByCode("DEV-A-F05-A-01").orElseThrow().id(),
        5, "F05-A", now);
    server.statusFeed().sosReported("sos-f7", devices.findByCode("DEV-A-F07-A-01").orElseThrow().id(),
        7, "F07-A", now);
    try (TestTlsClient admin = loginOp("admin", "admin-demo-secret");
         TestTlsClient floor7 = loginOp("floor7", "floor7-demo-secret")) {
      JsonNode adminSos = admin.request("STATUS_SUBSCRIBE", Json.obj(), 8000).payload().get("sosReports");
      assertEquals(2, adminSos.size(), adminSos.toString());
      JsonNode f7Sos = floor7.request("STATUS_SUBSCRIBE", Json.obj(), 8000).payload().get("sosReports");
      assertEquals(1, f7Sos.size(), "FLOOR_MANAGER must only see SOS from granted floors: " + f7Sos);
      assertEquals("sos-f7", f7Sos.get(0).path("sosId").asText());
    }
  }

  @Test
  void allClearTemplateTitleIsShortForTftAndLegacyTitleIsMigrated() throws Exception {
    String shortTitle = "ĐÃ AN TOÀN — Hủy cảnh báo";
    assertEquals(shortTitle, allClearTitleVi());

    // Legacy DB seeded with the old long title is upgraded on the next metadata pass.
    try (Connection c = server.db().open(); PreparedStatement ps = c.prepareStatement(
        "UPDATE alert_template_locales SET title=? WHERE locale='vi' AND template_id="
            + "(SELECT id FROM alert_templates WHERE code='ALL_CLEAR')")) {
      ps.setString(1, "ĐÃ AN TOÀN (ALL-CLEAR) — SỰ CỐ ĐÃ ĐƯỢC KHẮC PHỤC");
      ps.executeUpdate();
    }
    server.store().ensureRealWorldMetadata(server.config().buildingId());
    assertEquals(shortTitle, allClearTitleVi());
  }

  private String allClearTitleVi() throws Exception {
    for (JsonNode t : server.store().listTemplates()) {
      if ("ALL_CLEAR".equals(t.path("code").asText())) return t.path("titleVi").asText();
    }
    return null;
  }
}
