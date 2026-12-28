package aegis.server;

import aegis.networklab.AlertHint;
import aegis.networklab.DiscoveryClient;
import aegis.networklab.HintSigner;
import aegis.networklab.MulticastConfig;
import aegis.networklab.MulticastHintSubscriber;
import aegis.networklab.MulticastSupport;
import aegis.protocol.Envelope;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.net.DatagramSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Bài 7 + Bài 8 on the MAIN server path: a committed ALERT_PUBLISH emits one multicast
 * ALERT_HINT, and the UDP discovery responder advertises the real TLS port.
 */
class UdpChannelsIntegrationTest {

  private static final String GROUP = "239.10.10.10";
  private static Path tmp;
  private static AegisServer server;
  private static int mcastPort;

  @BeforeAll
  static void start() throws Exception {
    tmp = Files.createTempDirectory("aegis-udp");
    try (DatagramSocket probe = new DatagramSocket(0)) {
      mcastPort = probe.getLocalPort(); // free port so parallel runs never cross-talk
    }
    ServerConfig config = ServerConfig.builder(tmp.resolve("aegis.db"),
            TestSupport.generateKeystore(tmp), "changeit")
        .tlsPort(0).tlsBindHost("127.0.0.1").wsPort(0).devicesPerZone(1).argon2(1, 4096, 1)
        .multicast(GROUP, mcastPort, null)
        .discovery(0, "127.0.0.1")
        .build();
    server = new AegisServer(config);
    server.start();
  }

  @AfterAll
  static void stop() {
    if (server != null) server.close();
  }

  @Test
  void publishEmitsOneMulticastHintWithAlertIdAndRevision() throws Exception {
    MulticastConfig cfg = new MulticastConfig(GROUP, mcastPort, 1, null, true);
    assumeTrue(MulticastSupport.probe(cfg.withPort(mcastPort)).available(),
        "no multicast route on this host");
    CopyOnWriteArrayList<AlertHint> got = new CopyOnWriteArrayList<>();
    try (MulticastHintSubscriber sub = new MulticastHintSubscriber(cfg, got::add);
         TestTlsClient op = new TestTlsClient(server.tlsPort(), true, true);
         TestTlsClient dev = new TestTlsClient(server.tlsPort(), true, true)) {
      dev.request("HELLO", Json.obj().put("clientType", "DEVICE"), 5000);
      Envelope devAuth = dev.request("AUTH_DEVICE",
          Json.obj().put("deviceCode", "DEV-A-F01-A-01").put("credential", "device-demo-secret"), 10000);
      assertTrue(devAuth.payload().get("ok").asBoolean(), devAuth.payload().toString());
      java.security.PublicKey hintKey =
          HintSigner.decodePublicKey(devAuth.payload().get("hintPublicKey").asText());

      op.request("HELLO", Json.obj().put("clientType", "OPERATOR"), 5000);
      Envelope auth = op.request("AUTH_OPERATOR",
          Json.obj().put("username", "admin").put("password", "admin-demo-secret"), 10000);
      assertTrue(auth.payload().get("ok").asBoolean(), auth.payload().toString());

      ObjectNode p = Json.obj();
      p.put("requestId", "req-udp-1");
      p.put("floorNumber", 1);
      p.put("zoneCode", "A");
      p.put("category", "FIRE");
      p.put("priority", "CRITICAL");
      p.put("title", "SIMULATION — hint test");
      p.put("instruction", "SIMULATION — training only.");
      p.put("simulation", true);
      Envelope result = op.request("ALERT_PUBLISH", p, 15000);
      assertTrue(result.payload().get("ok").asBoolean(), result.payload().toString());
      String alertId = result.payload().get("alertId").asText();

      TestSupport.until("multicast hint received", () -> !got.isEmpty(), 5000);
      AlertHint hint = got.get(0);
      assertEquals(alertId, hint.alertId());
      assertEquals(1, hint.revision());
      assertEquals(server.config().buildingId(), hint.serverId());
      assertEquals(1, server.hintsSent());
      assertTrue(hint.signed(), "production hints are Ed25519-signed");
      assertEquals(1, hint.floorNumber(), "zone-scoped hint must carry floorNumber");
      assertEquals("F01-A", hint.zoneCode(), "zone-scoped hint must carry zoneCode");
      assertTrue(hint.matchesScope(1, "F01-A"));
      assertTrue(!hint.matchesScope(5, "F05-A"), "out-of-scope devices must ignore hint");
      assertTrue(HintSigner.verify(hint, hintKey, System.currentTimeMillis()),
          "signature verifies with the key from AUTH_RESULT (TLS)");

      // Update preserves scope on rev 2 hint (filter by alertId+revision: macOS multi-NIC can duplicate a multicast datagram)
      Envelope upd = op.request("ALERT_UPDATE", Json.obj()
          .put("requestId", "req-udp-upd-1").put("alertId", alertId)
          .put("title", "SIMULATION — updated hint test"), 15000);
      assertTrue(upd.payload().get("ok").asBoolean(), upd.payload().toString());
      TestSupport.until("rev 2 multicast hint received",
          () -> got.stream().anyMatch(h -> alertId.equals(h.alertId()) && h.revision() == 2), 5000);
      AlertHint rev2 = got.stream()
          .filter(h -> alertId.equals(h.alertId()) && h.revision() == 2)
          .findFirst().orElseThrow();
      assertEquals(alertId, rev2.alertId());
      assertEquals(2, rev2.revision());
      assertEquals(1, rev2.floorNumber());
      assertEquals("F01-A", rev2.zoneCode());
      assertTrue(HintSigner.verify(rev2, hintKey, System.currentTimeMillis()));

      // Building-wide publish carries null floor/zone (matches all devices)
      Envelope wide = op.request("ALERT_PUBLISH", Json.obj()
          .put("requestId", "req-udp-wide")
          .put("category", "FIRE").put("priority", "WARNING")
          .put("title", "SIMULATION — wide").put("instruction", "SIMULATION")
          .put("simulation", true), 15000);
      assertTrue(wide.payload().get("ok").asBoolean(), wide.payload().toString());
      String wideAlertId = wide.payload().get("alertId").asText();
      TestSupport.until("building-wide hint received",
          () -> got.stream().anyMatch(h -> wideAlertId.equals(h.alertId())), 5000);
      AlertHint wideHint = got.stream()
          .filter(h -> wideAlertId.equals(h.alertId()))
          .findFirst().orElseThrow();
      assertEquals(null, wideHint.floorNumber());
      assertEquals(null, wideHint.zoneCode());
      assertTrue(wideHint.matchesScope(7, "F07-B"));
      assertTrue(HintSigner.verify(wideHint, hintKey, System.currentTimeMillis()));
    }
  }

  @Test
  void discoveryAdvertisesTheRealTlsPort() throws Exception {
    DiscoveryClient client = new DiscoveryClient(
        new DiscoveryClient.Config("127.0.0.1", server.discoveryPort(), 2000, null));
    DiscoveryClient.UntrustedEndpoint ep = client.discoverUntrusted();
    assertEquals("127.0.0.1", ep.serverHost());
    assertEquals(server.tlsPort(), ep.tlsPort());
    assertEquals(server.config().buildingId(), ep.serverId());
  }
}
