package aegis.server;

import aegis.persistence.Db;
import aegis.protocol.Envelope;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Content limits, chunked SYNC, immediate revocation and a tamper-resistant audit trail. */
class CoreLimitsTest {

  private static AegisServer server;
  private static Db db;
  private static TestTlsClient admin;

  @BeforeAll
  static void startServer() throws Exception {
    Path tmp = Files.createTempDirectory("aegis-limits");
    ServerConfig config = ServerConfig.builder(tmp.resolve("limits.db"),
            TestSupport.generateKeystore(tmp), "changeit")
        .tlsPort(0).wsPort(0).http(0).devicesPerZone(1).retry(60_000, 3).argon2(1, 4096, 1).build();
    server = new AegisServer(config);
    server.start();
    db = new Db(config.dbFile());
    admin = operator("admin", "admin-demo-secret");
  }

  @AfterAll
  static void stopServer() throws Exception {
    if (admin != null) admin.close();
    if (server != null) server.close();
  }

  private static TestTlsClient operator(String user, String password) throws Exception {
    TestTlsClient c = new TestTlsClient(server.tlsPort(), true, true);
    assertTrue(c.request("AUTH_OPERATOR",
        Json.obj().put("username", user).put("password", password), 10000)
        .payload().get("ok").asBoolean());
    return c;
  }

  private record Device(TestTlsClient client, String id) {}

  private static Device device(int floor) throws Exception {
    TestTlsClient c = new TestTlsClient(server.tlsPort(), true, true);
    JsonNode auth = c.request("AUTH_DEVICE", Json.obj()
        .put("deviceCode", String.format("DEV-A-F%02d-A-01", floor))
        .put("credential", "device-demo-secret"), 10000).payload();
    assertTrue(auth.get("ok").asBoolean(), auth.toString());
    return new Device(c, auth.get("deviceId").asText());
  }

  private static ObjectNode alert(int floor, String priority, String title, String instruction) {
    return Json.obj().put("requestId", UUID.randomUUID().toString()).put("floorNumber", floor)
        .put("zoneCode", "A").put("category", "FIRE").put("priority", priority)
        .put("title", title).put("instruction", instruction).put("simulation", true);
  }

  private static JsonNode command(TestTlsClient who, String type, ObjectNode payload) {
    return who.request(type, payload, 15000).payload();
  }

  private static String publish(int floor, String priority, String instruction) {
    JsonNode r = command(admin, "ALERT_PUBLISH", alert(floor, priority, "t", instruction));
    assertTrue(r.get("ok").asBoolean(), r.toString());
    return r.get("alertId").asText();
  }

  /** All SYNC_RESULT frames answering one request, in arrival order. */
  private static List<JsonNode> sync(Device d, List<String> knownAlertIds) {
    ObjectNode payload = Json.obj().put("deviceId", d.id());
    ObjectNode known = payload.putObject("knownRevisions");
    knownAlertIds.forEach(id -> known.put(id, 1));
    Envelope first = d.client().request("SYNC_REQUEST", payload, 10000);
    List<JsonNode> frames = new ArrayList<>(List.of(first.payload()));
    while (frames.get(frames.size() - 1).path("more").asBoolean()) {
      frames.add(d.client().awaitReply("SYNC_RESULT", first.correlationId(), 10000).payload());
    }
    return frames;
  }

  private static int count(String sql) throws SQLException {
    try (Connection c = db.open(); Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
      rs.next();
      return rs.getInt(1);
    }
  }

  private static void sql(String statement) throws SQLException {
    try (Connection c = db.open(); Statement s = c.createStatement()) {
      s.execute(statement);
    }
  }

  @Test
  void overlongContentIsRejectedAndNothingIsStored() throws Exception {
    String exact = "ữ".repeat(1000);
    publish(1, "INFO", exact);
    int before = count("SELECT COUNT(*) FROM alerts");

    for (ObjectNode tooLong : List.of(alert(1, "INFO", "t", exact + "ữ"),
        alert(1, "INFO", "t".repeat(121), "ok"),
        alert(1, "INFO", "t", "ok").put("category", "c".repeat(65)))) {
      JsonNode r = command(admin, "ALERT_PUBLISH", tooLong);
      assertEquals("BAD_REQUEST", r.path("code").asText(), r.toString());
    }
    assertEquals(before, count("SELECT COUNT(*) FROM alerts"));

    String id = publish(1, "INFO", "short");
    assertEquals("BAD_REQUEST", command(admin, "ALERT_CANCEL", Json.obj().put("requestId", "long-reason")
        .put("alertId", id).put("reason", exact + "ữ")).path("code").asText());
    JsonNode r = command(admin, "ALERT_UPDATE", Json.obj().put("requestId", "long-update")
        .put("alertId", id).put("instruction", exact + "ữ"));
    assertEquals("BAD_REQUEST", r.path("code").asText(), r.toString());
  }

  @Test
  void syncSplitsIntoFramesOrderedByPriority() throws Exception {
    for (int i = 0; i < 40; i++) publish(2, "INFO", "ữ".repeat(1000));
    String critical = publish(2, "CRITICAL", "go");
    Device d = device(2);

    List<JsonNode> frames = sync(d, List.of());

    assertTrue(frames.size() > 1, "expected several frames");
    for (JsonNode f : frames) assertTrue(Json.write(f).getBytes("UTF-8").length <= 49_152);
    assertEquals(critical, frames.get(0).get("alerts").get(0).get("alertId").asText());
    assertEquals(41, frames.stream().mapToInt(f -> f.get("alerts").size()).sum());
    d.client().close();
  }

  @Test
  void tombstonesAreSentOnlyForAlertsTheDeviceKnows() throws Exception {
    String known = publish(3, "INFO", "a");
    String unknown = publish(3, "INFO", "b");
    for (String id : List.of(known, unknown)) {
      assertTrue(command(admin, "ALERT_CANCEL",
          Json.obj().put("requestId", UUID.randomUUID().toString()).put("alertId", id))
          .get("ok").asBoolean());
    }
    Device d = device(3);

    JsonNode tombstones = sync(d, List.of(known)).get(0).get("tombstones");

    assertEquals(1, tombstones.size(), tombstones.toString());
    assertEquals(known, tombstones.get(0).get("alertId").asText());
    d.client().close();
  }

  @Test
  void demotionAndDisablingApplyToAnOpenSession() throws Exception {
    TestTlsClient secops = operator("secops", "secops-demo-secret");
    assertTrue(command(secops, "ALERT_PUBLISH", alert(4, "INFO", "t", "x")).get("ok").asBoolean());

    sql("UPDATE users SET role='EMPLOYEE' WHERE username='secops'");
    assertEquals("FORBIDDEN",
        command(secops, "ALERT_PUBLISH", alert(4, "INFO", "t", "x")).path("code").asText());

    sql("UPDATE users SET role='SECURITY_OPERATOR', enabled=0 WHERE username='secops'");
    assertEquals("FORBIDDEN",
        command(secops, "ALERT_PUBLISH", alert(4, "INFO", "t", "x")).path("code").asText());
    assertTrue(count("SELECT COUNT(*) FROM audit_events WHERE action='ALERT_PUBLISH' AND outcome='FORBIDDEN'") >= 2);
    sql("UPDATE users SET enabled=1 WHERE username='secops'");
    secops.close();
  }

  @Test
  void disabledDeviceIsRefusedOnItsOpenSession() throws Exception {
    Device d = device(5);
    sql("UPDATE devices SET enabled=0 WHERE id='" + d.id() + "'");
    Envelope reply = d.client().request("DEVICE_SOS", Json.obj().put("deviceId", d.id()), 5000);
    assertEquals("FORBIDDEN", reply.payload().path("code").asText(), reply.payload().toString());
    sql("UPDATE devices SET enabled=1 WHERE id='" + d.id() + "'");
    d.client().close();
  }

  @Test
  void statusNamesTheDevicesThatHaveNotConfirmed() throws Exception {
    Device d = device(8); // the other zones of floor 8 stay offline
    String id = publish(8, "CRITICAL", "x");
    JsonNode push = d.client().await("ALERT_PUSH", 8000).payload();
    ObjectNode ack = Json.obj().put("alertId", id).put("deliveryId", push.get("deliveryId").asText())
        .put("revision", 1).put("deviceId", d.id());
    d.client().request("ACK_RECEIVED", ack, 5000);
    JsonNode floor = command(admin, "ALERT_PUBLISH",
        alert(8, "INFO", "t", "x").put("zoneCode", (String) null));
    String wide = floor.get("alertId").asText();

    JsonNode before = command(admin, "ALERT_STATUS", Json.obj().put("alertId", id));
    assertEquals(1, before.get("targeted").asInt(), before.toString());
    assertEquals(1, before.get("received").asInt());
    assertEquals(0, before.get("userAcked").asInt());
    assertEquals("DEV-A-F08-A-01", before.get("unconfirmed").get(0).get("deviceCode").asText());

    d.client().request("ACK_USER", ack, 5000);
    JsonNode after = command(admin, "ALERT_STATUS", Json.obj().put("alertId", id));
    assertEquals(1, after.get("userAcked").asInt(), after.toString());
    assertEquals(0, after.get("unconfirmed").size());
    assertTrue(command(admin, "ALERT_STATUS", Json.obj().put("alertId", wide)).get("targeted").asInt() > 1);

    TestTlsClient floor7 = operator("floor7", "floor7-demo-secret");
    assertEquals("FORBIDDEN",
        command(floor7, "ALERT_STATUS", Json.obj().put("alertId", id)).path("code").asText());
    floor7.close();
    d.client().close();
  }

  @Test
  void statusFeedAndHttpApiListenOnLoopbackOnly() throws Exception {
    var lan = java.net.NetworkInterface.networkInterfaces()
        .filter(n -> { try { return n.isUp() && !n.isLoopback(); } catch (Exception e) { return false; } })
        .flatMap(java.net.NetworkInterface::inetAddresses)
        .filter(a -> a instanceof java.net.Inet4Address).findFirst();
    org.junit.jupiter.api.Assumptions.assumeTrue(lan.isPresent(), "machine has no LAN address");
    for (int port : new int[] {server.wsPort(), server.httpPort()}) {
      assertThrows(java.io.IOException.class, () -> {
        try (java.net.Socket s = new java.net.Socket()) {
          s.connect(new java.net.InetSocketAddress(lan.get(), port), 1000);
        }
      }, "port " + port + " is reachable from the LAN");
    }
  }

  /** Every role, inside and outside its scope, for every alert command. floor7 is granted floor 7. */
  @Test
  void permissionMatrix() throws Exception {
    String[][] roles = {
        // user, password, may act on floor 7, may act on floor 6
        {"admin", "admin-demo-secret", "yes", "yes"},
        {"secops", "secops-demo-secret", "yes", "yes"},
        {"floor7", "floor7-demo-secret", "yes", "no"},
        {"employee", "employee-demo-secret", "no", "no"},
    };
    for (String[] role : roles) {
      TestTlsClient who = operator(role[0], role[1]);
      for (int floor : new int[] {7, 6}) {
        boolean allowed = role[floor == 7 ? 2 : 3].equals("yes");
        String target = publish(floor, "INFO", "matrix");
        for (String type : new String[] {"ALERT_PUBLISH", "ALERT_UPDATE", "ALERT_STATUS", "ALERT_CANCEL"}) {
          ObjectNode payload = type.equals("ALERT_PUBLISH") ? alert(floor, "INFO", "t", "x")
              : Json.obj().put("requestId", UUID.randomUUID().toString()).put("alertId", target)
                  .put("title", "v2");
          JsonNode r = command(who, type, payload);
          String cell = role[0] + " floor " + floor + " " + type + " " + r;
          assertEquals(allowed, r.path("ok").asBoolean(), cell);
          if (!allowed) assertEquals("FORBIDDEN", r.path("code").asText(), cell);
        }
      }
      who.close();
    }
  }

  @Test
  void cancellingAnUpdatedAlertPushesOnce() throws Exception {
    Device d = device(9);
    String id = publish(9, "INFO", "x");
    assertTrue(command(admin, "ALERT_UPDATE", Json.obj().put("requestId", UUID.randomUUID().toString())
        .put("alertId", id).put("title", "v2")).get("ok").asBoolean());
    assertTrue(command(admin, "ALERT_CANCEL", Json.obj().put("requestId", UUID.randomUUID().toString())
        .put("alertId", id)).get("ok").asBoolean());
    d.client().await("CANCEL_PUSH", 5000);
    TestSupport.sleep(300);
    assertEquals(0, d.client().queued("CANCEL_PUSH"));
    d.client().close();
  }

  @Test
  void auditRowsCannotBeChangedOrDeleted() throws Exception {
    publish(6, "INFO", "x");
    assertThrows(SQLException.class, () -> sql("DELETE FROM audit_events"));
    assertThrows(SQLException.class, () -> sql("UPDATE audit_events SET outcome='OK'"));
  }

  @Test
  void publishIsRolledBackWhenItsAuditRowCannotBeWritten() throws Exception {
    int before = count("SELECT COUNT(*) FROM alerts");
    sql("CREATE TRIGGER test_audit_down BEFORE INSERT ON audit_events WHEN NEW.action='PUBLISH' "
        + "BEGIN SELECT RAISE(ABORT,'audit down'); END");
    try {
      JsonNode r = command(admin, "ALERT_PUBLISH", alert(7, "INFO", "t", "x"));
      assertEquals("INTERNAL", r.path("code").asText(), r.toString());
      assertEquals(before, count("SELECT COUNT(*) FROM alerts"));
    } finally {
      sql("DROP TRIGGER test_audit_down");
    }
  }
}
