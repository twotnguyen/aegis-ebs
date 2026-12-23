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
        .tlsPort(0).wsPort(0).devicesPerZone(1).retry(60_000, 3).argon2(1, 4096, 1).build();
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
