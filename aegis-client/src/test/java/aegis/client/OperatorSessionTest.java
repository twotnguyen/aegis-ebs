package aegis.client;

import aegis.server.AegisServer;
import aegis.server.ServerConfig;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * TDD suite for Step 1.3: headless OperatorSession powering JavaFX OperatorApp
 * over a single EBSP/2.0 TLS port (works identically from Laptop 2 over LAN).
 */
class OperatorSessionTest {

  private Path tmp;
  private Path truststore;
  private AegisServer server;

  @BeforeEach
  void start() throws Exception {
    tmp = Files.createTempDirectory("aegis-op-sess");
    TestUtil.TlsPair tls = TestUtil.generateTls(tmp);
    truststore = tls.truststore();
    server = new AegisServer(ServerConfig.builder(tmp.resolve("aegis.db"), tls.keystore(), tls.password())
        .tlsPort(0).wsPort(0).devicesPerZone(1).argon2(1, 4096, 1).build());
    server.start();
  }

  @AfterEach
  void stop() {
    if (server != null) server.close();
  }

  @Test
  void operatorSessionDrivesTemplatesPublishUpdateStatusAllClearAndFullAdminOverTls() throws Exception {
    try (OperatorSession op = OperatorSession.connect("127.0.0.1", server.tlsPort(),
        truststore, "changeit", "admin", "admin-demo-secret")) {
      assertEquals("SYSTEM_ADMIN", op.role());

      JsonNode tpls = op.listTemplates();
      assertTrue(tpls.path("ok").asBoolean());
      assertTrue(tpls.path("templates").size() >= 8);
      assertEquals(40, tpls.path("zones").size());

      JsonNode pubPayload = OperatorSession.buildPublishPayload(5, "A", "POWER_OUTAGE", "WARNING",
          "Cup dien tang 5", "Luu cong viec", true, null);
      assertFalse(pubPayload.has("urgency"), "publish must omit urgency so server CapXml applies priority default");
      assertFalse(pubPayload.has("severity"), "publish must omit severity so server CapXml applies priority default");

      JsonNode pub = op.publish(5, "A", "POWER_OUTAGE", "WARNING",
          "Cup dien tang 5", "Luu cong viec", true, null);
      assertTrue(pub.path("ok").asBoolean(), pub.toString());
      String alertId = pub.path("alertId").asText();

      JsonNode upd = op.update(alertId, "Cup dien tang 5 (cap nhat)", "Co dien sau 10 phut");
      assertTrue(upd.path("ok").asBoolean());
      assertEquals(2, upd.path("revision").asInt());

      JsonNode st = op.alertStatus(alertId);
      assertTrue(st.path("ok").asBoolean());
      assertEquals(1, st.path("targeted").asInt());
      assertEquals(1, st.path("unconfirmed").size());

      JsonNode snap = op.statusSnapshot();
      assertTrue(snap.path("activeAlerts").isArray());
      assertTrue(snap.path("sosReports").isArray());

      JsonNode ac = op.allClear(alertId, 5, "A", true, "Power restored");
      assertTrue(ac.path("ok").asBoolean(), ac.toString());
      assertEquals(alertId, ac.path("cancelledAlertId").asText());
      assertFalse(ac.path("allClearAlertId").asText().isBlank());

      // Full Admin over the same single TLS session
      assertTrue(op.adminOverview().path("ok").asBoolean());
      assertTrue(op.adminUsers().path("users").size() >= 4);
      assertTrue(op.adminDevices(false).path("devices").size() >= 40);
      assertTrue(op.adminAudit(20, null, null).path("audit").size() >= 1);

      JsonNode enrolled = op.enrollDevice("DEV-A-F05-D-88", 5, "D");
      assertTrue(enrolled.path("ok").asBoolean(), enrolled.toString());
      assertTrue(enrolled.path("oneTimeSecret").asText().length() >= 16);

      assertTrue(op.toggleDevice("DEV-A-F05-D-88", false).path("ok").asBoolean());
      assertTrue(op.toggleUser("floor7", false).path("ok").asBoolean());
      assertTrue(op.toggleUser("floor7", true).path("ok").asBoolean());
    }
  }

  @Test
  void floorManagerEnforcedOnOperatorSessionOverTls() throws Exception {
    try (OperatorSession f7 = OperatorSession.connect("127.0.0.1", server.tlsPort(),
        truststore, "changeit", "floor7", "floor7-demo-secret")) {
      assertEquals("FLOOR_MANAGER", f7.role());
      JsonNode denied = f7.publish(5, "A", "FIRE", "CRITICAL", "Out of scope", "No", true, null);
      assertFalse(denied.path("ok").asBoolean());
      assertEquals("FORBIDDEN", denied.path("code").asText());
      JsonNode adminDenied = f7.adminUsers();
      assertFalse(adminDenied.path("ok").asBoolean());
      assertEquals("FORBIDDEN", adminDenied.path("code").asText());
    }
  }

  @Test
  void disconnectListenerFiresPromptlyWhenServerDropsConnection() throws Exception {
    java.util.concurrent.CountDownLatch disconnected = new java.util.concurrent.CountDownLatch(1);
    java.util.concurrent.atomic.AtomicReference<String> reasonRef = new java.util.concurrent.atomic.AtomicReference<>();
    try (OperatorSession op = OperatorSession.connect("127.0.0.1", server.tlsPort(),
        truststore, "changeit", "admin", "admin-demo-secret")) {
      op.setDisconnectListener((reason, cause) -> {
        reasonRef.set(reason);
        disconnected.countDown();
      });
      assertTrue(op.isOpen());
      server.close();
      server = null;
      assertTrue(disconnected.await(5, java.util.concurrent.TimeUnit.SECONDS),
          "disconnect listener must fire immediately when server closes socket");
      assertFalse(op.isOpen());
      assertFalse(reasonRef.get() == null || reasonRef.get().isBlank());
    }
  }

  @Test
  void voluntaryCloseDoesNotFireUnexpectedDisconnectListener() throws Exception {
    java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
    OperatorSession op = OperatorSession.connect("127.0.0.1", server.tlsPort(),
        truststore, "changeit", "admin", "admin-demo-secret");
    op.setDisconnectListener((reason, cause) -> calls.incrementAndGet());
    op.close();
    Thread.sleep(150);
    assertFalse(op.isOpen());
    assertEquals(0, calls.get(), "voluntary close() must not trigger unexpected disconnect callback");
  }
}
