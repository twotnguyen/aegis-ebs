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

  @Test
  void adminDevicesDefaultLimitStaysWithinFrameBudgetAndCustomLimitOverloadWorks() throws Exception {
    assertTrue(OperatorSession.DEFAULT_ADMIN_DEVICES_LIMIT > 0
            && OperatorSession.DEFAULT_ADMIN_DEVICES_LIMIT <= 200,
        "default adminDevices limit must be <= 200 to stay inside 64 KiB EBSP frame budget");

    java.util.List<JsonNode> seenQueries = new java.util.concurrent.CopyOnWriteArrayList<>();
    TestUtil.TlsPair tls = TestUtil.generateTls(tmp.resolve("mock-tls"));
    javax.net.ssl.SSLContext serverCtx = TlsSupport.serverContext(tls.keystore(), tls.password());
    try (TestServer mock = new TestServer((idx, s) -> {
      aegis.protocol.Envelope hello = s.read();
      com.fasterxml.jackson.databind.node.ObjectNode sh = TestServer.MAPPER.createObjectNode()
          .put("version", aegis.protocol.Protocol.VERSION)
          .put("serverId", "MOCK-BLD")
          .put("heartbeatIntervalMs", 10_000);
      sh.putArray("supportedVersions").add(aegis.protocol.Protocol.VERSION);
      s.write("SERVER_HELLO", hello.messageId(), sh);

      aegis.protocol.Envelope auth = s.read();
      s.write("AUTH_RESULT", auth.messageId(), TestServer.MAPPER.createObjectNode()
          .put("ok", true).put("userId", "u-admin").put("role", "SYSTEM_ADMIN")
          .put("heartbeatIntervalMs", 10_000));

      while (!s.socket.isClosed()) {
        aegis.protocol.Envelope req = s.read();
        if ("ADMIN_QUERY".equals(req.type())) {
          seenQueries.add(req.payload());
          com.fasterxml.jackson.databind.node.ObjectNode reply = TestServer.MAPPER.createObjectNode()
              .put("ok", true).put("truncated", false).put("totalCount", 0).put("returnedCount", 0);
          reply.putArray("devices");
          s.write("COMMAND_RESULT", req.messageId(), reply);
        }
      }
    }, serverCtx);
         OperatorSession op = OperatorSession.connect("127.0.0.1", mock.port(),
             tls.truststore(), tls.password(), "admin", "secret")) {

      assertTrue(op.adminDevices(false).path("ok").asBoolean());
      assertTrue(op.adminDevices(true, 42).path("ok").asBoolean());
    }

    assertEquals(2, seenQueries.size());
    JsonNode defaultQ = seenQueries.get(0);
    assertEquals("DEVICES", defaultQ.path("kind").asText());
    assertFalse(defaultQ.path("onlyEnabled").asBoolean());
    int defaultLimit = defaultQ.path("limit").asInt();
    assertTrue(defaultLimit > 0 && defaultLimit <= 200,
        "1-arg adminDevices(false) requested unsafe limit=" + defaultLimit);
    assertEquals(OperatorSession.DEFAULT_ADMIN_DEVICES_LIMIT, defaultLimit);

    JsonNode customQ = seenQueries.get(1);
    assertEquals("DEVICES", customQ.path("kind").asText());
    assertTrue(customQ.path("onlyEnabled").asBoolean());
    assertEquals(42, customQ.path("limit").asInt());

    // Also verify real server honors custom limit
    try (OperatorSession real = OperatorSession.connect("127.0.0.1", server.tlsPort(),
        truststore, "changeit", "admin", "admin-demo-secret")) {
      JsonNode limited = real.adminDevices(false, 10);
      assertTrue(limited.path("ok").asBoolean(), limited.toString());
      assertEquals(10, limited.path("devices").size());
    }
  }

  @Test
  void adminDevicesOverloadForwardsOptionalQueryAndFloorNumberOverTls() throws Exception {
    java.util.List<JsonNode> seenQueries = new java.util.concurrent.CopyOnWriteArrayList<>();
    TestUtil.TlsPair tls = TestUtil.generateTls(tmp.resolve("mock-filter-tls"));
    javax.net.ssl.SSLContext serverCtx = TlsSupport.serverContext(tls.keystore(), tls.password());
    try (TestServer mock = new TestServer((idx, s) -> {
      aegis.protocol.Envelope hello = s.read();
      com.fasterxml.jackson.databind.node.ObjectNode sh = TestServer.MAPPER.createObjectNode()
          .put("version", aegis.protocol.Protocol.VERSION)
          .put("serverId", "MOCK-BLD")
          .put("heartbeatIntervalMs", 10_000);
      sh.putArray("supportedVersions").add(aegis.protocol.Protocol.VERSION);
      s.write("SERVER_HELLO", hello.messageId(), sh);

      aegis.protocol.Envelope auth = s.read();
      s.write("AUTH_RESULT", auth.messageId(), TestServer.MAPPER.createObjectNode()
          .put("ok", true).put("userId", "u-admin").put("role", "SYSTEM_ADMIN")
          .put("heartbeatIntervalMs", 10_000));

      while (!s.socket.isClosed()) {
        aegis.protocol.Envelope req = s.read();
        if ("ADMIN_QUERY".equals(req.type())) {
          seenQueries.add(req.payload());
          com.fasterxml.jackson.databind.node.ObjectNode reply = TestServer.MAPPER.createObjectNode()
              .put("ok", true).put("truncated", false).put("totalCount", 0).put("returnedCount", 0);
          reply.putArray("devices");
          s.write("COMMAND_RESULT", req.messageId(), reply);
        }
      }
    }, serverCtx);
         OperatorSession op = OperatorSession.connect("127.0.0.1", mock.port(),
             tls.truststore(), tls.password(), "admin", "secret")) {

      assertTrue(op.adminDevices(false, 150, "WIN-QA", 5).path("ok").asBoolean());
      assertTrue(op.adminDevices(true, 50, "  F05-A  ", null).path("ok").asBoolean());
      assertTrue(op.adminDevices(false, 100, "   ", 10).path("ok").asBoolean());
      assertTrue(op.adminDevices(false).path("ok").asBoolean());
    }

    assertEquals(4, seenQueries.size());

    JsonNode q1 = seenQueries.get(0);
    assertEquals("DEVICES", q1.path("kind").asText());
    assertFalse(q1.path("onlyEnabled").asBoolean());
    assertEquals(150, q1.path("limit").asInt());
    assertEquals("WIN-QA", q1.path("query").asText());
    assertEquals(5, q1.path("floorNumber").asInt());

    JsonNode q2 = seenQueries.get(1);
    assertTrue(q2.path("onlyEnabled").asBoolean());
    assertEquals(50, q2.path("limit").asInt());
    assertEquals("F05-A", q2.path("query").asText());
    assertFalse(q2.has("floorNumber"), "null floorNumber must be omitted");

    JsonNode q3 = seenQueries.get(2);
    assertFalse(q3.has("query"), "blank query must be omitted");
    assertEquals(10, q3.path("floorNumber").asInt());

    JsonNode q4 = seenQueries.get(3);
    assertFalse(q4.has("query"), "1-arg overload must omit query");
    assertFalse(q4.has("floorNumber"), "1-arg overload must omit floorNumber");
    assertEquals(OperatorSession.DEFAULT_ADMIN_DEVICES_LIMIT, q4.path("limit").asInt());
  }
}
