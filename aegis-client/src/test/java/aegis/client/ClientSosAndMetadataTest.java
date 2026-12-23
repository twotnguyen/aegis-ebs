package aegis.client;

import aegis.server.AegisServer;
import aegis.server.ServerConfig;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * TDD suite for Step 1.4: JavaFX client engine captures realistic room/zone labels from
 * AUTH_RESULT, sends DEVICE_SOS with note over TLS, and supports non-blocking ackUserAsync.
 */
class ClientSosAndMetadataTest {

  private Path tmp;
  private Path truststore;
  private AegisServer server;
  private InboxStore inbox;
  private AlertClientEngine engine;

  @BeforeEach
  void start() throws Exception {
    tmp = Files.createTempDirectory("aegis-cl-sos");
    TestUtil.TlsPair tls = TestUtil.generateTls(tmp);
    truststore = tls.truststore();
    server = new AegisServer(ServerConfig.builder(tmp.resolve("aegis.db"), tls.keystore(), tls.password())
        .tlsPort(0).wsPort(0).devicesPerZone(1).argon2(1, 4096, 1).build());
    server.start();
  }

  @AfterEach
  void stop() {
    if (engine != null) engine.close();
    if (inbox != null) inbox.close();
    if (server != null) server.close();
  }

  @Test
  void clientEngineCapturesZoneLabelSendsSosAndAsyncAckUser() throws Exception {
    List<AlertRecord> received = new CopyOnWriteArrayList<>();
    ClientConfig cfg = ClientConfig.fromArgs(new String[]{
        "--host", "127.0.0.1", "--port", Integer.toString(server.tlsPort()),
        "--device-id", "DEV-A-F05-A-01", "--device-secret", "device-demo-secret",
        "--truststore", truststore.toString(), "--truststore-password", "changeit",
        "--inbox", tmp.resolve("inbox.db").toString(), "--no-multicast"
    });
    inbox = new InboxStore(cfg.inboxDb(), cfg.deviceId());
    engine = new AlertClientEngine(cfg, inbox,
        (h, p) -> TlsSupport.clientContext(cfg.truststore(), cfg.truststorePassword())
            .getSocketFactory().createSocket(h, p),
        Thread::sleep, Clock.systemUTC(), new Random(1), new ClientListener() {
          @Override public void onAlert(AlertRecord alert, boolean fresh) { if (fresh) received.add(alert); }
        });
    engine.start();
    TestUtil.await("engine online", 10_000, engine::isOnline);

    assertEquals(5, engine.floorNumber());
    assertEquals("F05-A", engine.zoneCode());
    assertFalse(engine.zoneLabel().isBlank());
    assertNotEquals("Zone F05-A", engine.zoneLabel());

    // Send SOS from PC client over TLS
    JsonNode sosReply = engine.sendSos("Khoi boc len tai phong ky thuat").get(10, TimeUnit.SECONDS);
    assertTrue(sosReply.path("ok").asBoolean(), sosReply.toString());
    assertFalse(sosReply.path("sosId").asText().isBlank());

    try (OperatorSession op = OperatorSession.connect("127.0.0.1", server.tlsPort(),
        truststore, "changeit", "admin", "admin-demo-secret")) {
      JsonNode snap = op.statusSnapshot();
      assertEquals(1, snap.path("sosReports").size());
      assertEquals("Khoi boc len tai phong ky thuat", snap.path("sosReports").get(0).path("note").asText());

      // Publish alert, client receives, ackUserAsync confirms without blocking UI thread
      JsonNode pub = op.publish(5, "A", "FIRE", "CRITICAL", "Chay tang 5", "So tan ngay", true, null);
      assertTrue(pub.path("ok").asBoolean());
      String alertId = pub.path("alertId").asText();
      TestUtil.await("alert received", 10_000, () -> !received.isEmpty());

      Boolean ackOk = engine.ackUserAsync(alertId, null).get(10, TimeUnit.SECONDS);
      assertTrue(ackOk);
      TestUtil.await("server records ACK_USER", 10_000, () -> {
        try { return op.alertStatus(alertId).path("userAcked").asInt() == 1; }
        catch (Exception e) { return false; }
      });
    }
  }
}
