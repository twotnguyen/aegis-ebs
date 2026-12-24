package aegis.server;

import aegis.persistence.AuditRepo;
import aegis.persistence.Db;
import aegis.protocol.Envelope;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Grant approval/revocation is a server command: SYSTEM_ADMIN only, audited, effective at once. */
class AdminCommandsIntegrationTest {

  private static Path tmp;
  private static AegisServer server;
  private static Db db;

  @BeforeAll
  static void start() throws Exception {
    tmp = Files.createTempDirectory("aegis-admin");
    server = new AegisServer(ServerConfig.builder(tmp.resolve("aegis.db"),
            TestSupport.generateKeystore(tmp), "changeit")
        .tlsPort(0).wsPort(0).devicesPerZone(1).argon2(1, 4096, 1).build());
    server.start();
    db = new Db(server.config().dbFile());
  }

  @AfterAll
  static void stop() {
    if (server != null) server.close();
  }

  private static TestTlsClient login(String user, String password) throws Exception {
    TestTlsClient c = new TestTlsClient(server.tlsPort(), true, true);
    c.request("HELLO", Json.obj().put("clientType", "OPERATOR"), 5000);
    Envelope auth = c.request("AUTH_OPERATOR", Json.obj().put("username", user).put("password", password), 10000);
    assertTrue(auth.payload().get("ok").asBoolean(), auth.payload().toString());
    return c;
  }

  private static String floorId(int number) throws Exception {
    try (Connection c = db.open();
         PreparedStatement ps = c.prepareStatement("SELECT id FROM floors WHERE building_id=? AND floor_number=?")) {
      ps.setString(1, server.config().buildingId());
      ps.setInt(2, number);
      try (ResultSet rs = ps.executeQuery()) {
        assertTrue(rs.next(), "floor " + number + " seeded");
        return rs.getString(1);
      }
    }
  }

  private static Envelope publishOnFloor(TestTlsClient op, String requestId, int floor) {
    ObjectNode p = Json.obj();
    p.put("requestId", requestId);
    p.put("floorNumber", floor);
    p.put("category", "FIRE");
    p.put("priority", "WARNING");
    p.put("title", "SIMULATION — grant test");
    p.put("instruction", "SIMULATION — training only.");
    p.put("simulation", true);
    return op.request("ALERT_PUBLISH", p, 15000);
  }

  @Test
  void nonAdminIsForbidden() throws Exception {
    try (TestTlsClient secops = login("secops", "secops-demo-secret")) {
      Envelope r = secops.request("ADMIN_GRANT_APPROVE", Json.obj().put("username", "floor7"), 10000);
      assertFalse(r.payload().get("ok").asBoolean());
      assertEquals("FORBIDDEN", r.payload().get("code").asText());
    }
  }

  @Test
  void employeeCannotReceiveAPublishGrant() throws Exception {
    try (TestTlsClient admin = login("admin", "admin-demo-secret")) {
      Envelope r = admin.request("ADMIN_GRANT_APPROVE", Json.obj().put("username", "employee"), 10000);
      assertFalse(r.payload().get("ok").asBoolean());
      assertEquals("BAD_REQUEST", r.payload().get("code").asText());
    }
  }

  @Test
  void viewScopeAndFloorScopedSecopsAreRejected() throws Exception {
    String floor1 = floorId(1);
    try (TestTlsClient admin = login("admin", "admin-demo-secret")) {
      Envelope view = admin.request("ADMIN_GRANT_APPROVE",
          Json.obj().put("username", "secops").put("scope", "VIEW"), 10000);
      assertEquals("BAD_REQUEST", view.payload().get("code").asText());
      Envelope floor = admin.request("ADMIN_GRANT_APPROVE",
          Json.obj().put("username", "secops").put("floorId", floor1), 10000);
      assertEquals("BAD_REQUEST", floor.payload().get("code").asText());
    }
  }

  @Test
  void approveEnablesPublishAndRevokeRemovesItImmediately() throws Exception {
    String floor3 = floorId(3);
    try (TestTlsClient admin = login("admin", "admin-demo-secret");
         TestTlsClient floor7 = login("floor7", "floor7-demo-secret")) {
      assertFalse(publishOnFloor(floor7, "req-g-0", 3).payload().get("ok").asBoolean(),
          "floor7 has no grant for floor 3 yet");

      ObjectNode req = Json.obj().put("username", "floor7").put("floorId", floor3);
      Envelope approved = admin.request("ADMIN_GRANT_APPROVE", req, 10000);
      assertTrue(approved.payload().get("ok").asBoolean(), approved.payload().toString());
      assertFalse(approved.payload().get("duplicate").asBoolean());
      assertTrue(approved.payload().hasNonNull("auditId"));
      String grantId = approved.payload().get("grant").get("grantId").asText();

      Envelope again = admin.request("ADMIN_GRANT_APPROVE", req, 10000);
      assertTrue(again.payload().get("duplicate").asBoolean(), "idempotent re-approve");

      assertTrue(publishOnFloor(floor7, "req-g-1", 3).payload().get("ok").asBoolean(),
          "grant is effective on the next command");

      Envelope revoked = admin.request("ADMIN_GRANT_REVOKE", Json.obj().put("grantId", grantId), 10000);
      assertTrue(revoked.payload().get("ok").asBoolean(), revoked.payload().toString());
      assertFalse(publishOnFloor(floor7, "req-g-2", 3).payload().get("ok").asBoolean(),
          "revocation is immediate");

      AuditRepo audit = new AuditRepo(db);
      assertTrue(audit.recent(500).stream().anyMatch(e -> e.action().equals("OPERATOR_GRANT_APPROVED")));
      assertTrue(audit.recent(500).stream().anyMatch(e -> e.action().equals("OPERATOR_GRANT_REVOKED")));
    }
  }

  @Test
  void approveGrantAcceptsFloorNumberAndResolvesFloorId() throws Exception {
    String floor4 = floorId(4);
    try (TestTlsClient admin = login("admin", "admin-demo-secret");
         TestTlsClient floor7 = login("floor7", "floor7-demo-secret")) {
      assertFalse(publishOnFloor(floor7, "req-fn-0", 4).payload().get("ok").asBoolean());

      Envelope approved = admin.request("ADMIN_GRANT_APPROVE",
          Json.obj().put("username", "floor7").put("floorNumber", 4), 10000);
      assertTrue(approved.payload().get("ok").asBoolean(), approved.payload().toString());
      assertEquals(floor4, approved.payload().path("grant").path("floorId").asText());
      String grantId = approved.payload().path("grant").path("grantId").asText();

      assertTrue(publishOnFloor(floor7, "req-fn-1", 4).payload().get("ok").asBoolean(),
          "grant created via floorNumber must allow publishing on that floor");

      Envelope revoked = admin.request("ADMIN_GRANT_REVOKE", Json.obj().put("grantId", grantId), 10000);
      assertTrue(revoked.payload().get("ok").asBoolean(), revoked.payload().toString());
    }
  }
}
