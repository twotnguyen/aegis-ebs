package aegis.client;

import aegis.networklab.DiscoveryClient;
import aegis.networklab.DiscoveryRejectedException;
import aegis.networklab.DiscoveryServer;
import aegis.protocol.Envelope;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import javax.net.ssl.SSLContext;
import java.io.IOException;
import java.net.Socket;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static aegis.client.TestServer.alertPayload;
import static aegis.client.TestUtil.await;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Live Auto-Failover Reconnect tests for AlertClientEngine:
 * verifies that EndpointSupplier is re-invoked on every reconnect so killing Primary
 * automatically discovers and connects to Standby, sends SYNC_REQUEST, resends pending ACKs,
 * and receives new alerts with zero manual restart.
 */
@Timeout(90)
class ClientFailoverTest {

  @TempDir Path tmp;

  @Test
  void engineAutoFailsOverFromPrimaryPortAToStandbyPortBAndReceivesAlert2() throws Exception {
    JsonNode alert1 = alertPayload("ALT-FAILOVER-1", 1, "DLV-F1", "SIMULATION — from Primary");
    JsonNode alert2 = alertPayload("ALT-FAILOVER-2", 1, "DLV-F2", "SIMULATION — from Standby");

    TestServer primary = new TestServer(TestServer.pushScript(List.of(alert1), List.of(), false));
    TestServer standby = new TestServer(TestServer.pushScript(List.of(), List.of(alert1, alert2), false));

    AtomicReference<AlertClientEngine.Endpoint> activeEndpoint =
        new AtomicReference<>(new AlertClientEngine.Endpoint("127.0.0.1", primary.port()));
    AtomicInteger resolveCalls = new AtomicInteger();

    ClientConfig cfg = new ClientConfig("auto", primary.port(), "DEV-HA-01", "USER-HA-01",
        "simulation-secret", tmp.resolve("unused.p12"), "changeit", tmp.resolve("inbox-ha.db"),
        false, 6, 15, 10_000);
    InboxStore inbox = new InboxStore(cfg.inboxDb(), cfg.deviceId());
    ClientEngineTest.RecordingListener listener = new ClientEngineTest.RecordingListener();

    AlertClientEngine engine = new AlertClientEngine(
        cfg, inbox, Socket::new,
        () -> {
          resolveCalls.incrementAndGet();
          return activeEndpoint.get();
        },
        Thread::sleep, Clock.systemUTC(), new Random(1), listener);

    try {
      engine.start();

      // 1. Connected to Primary (port A) and receives Alert #1
      await("Alert #1 ACKed on Primary", 10_000, () ->
          primary.framesOfType("ACK_RECEIVED").stream()
              .anyMatch(e -> "ALT-FAILOVER-1".equals(e.payload().path("alertId").asText())));
      assertEquals(AlertClientEngine.State.ONLINE, engine.state());
      assertEquals(primary.port(), engine.currentEndpoint().port());
      assertEquals(List.of("ALT-FAILOVER-1"), listener.fresh.stream().map(AlertRecord::alertId).toList());

      // 2. Standby becomes active, then Primary dies abruptly
      activeEndpoint.set(new AlertClientEngine.Endpoint("127.0.0.1", standby.port()));
      primary.close();

      // 3. Engine automatically rediscovers Standby (port B), sends SYNC_REQUEST, receives Alert #2
      await("Standby receives SYNC_REQUEST carrying ALT-FAILOVER-1", 15_000, () ->
          standby.framesOfType("SYNC_REQUEST").stream()
              .anyMatch(e -> e.payload().path("knownRevisions").path("ALT-FAILOVER-1").asLong(0) == 1));
      await("Alert #2 ACKed on Standby", 10_000, () ->
          standby.framesOfType("ACK_RECEIVED").stream()
              .anyMatch(e -> "ALT-FAILOVER-2".equals(e.payload().path("alertId").asText())));
      await("Engine ONLINE on Standby", 5_000, () ->
          engine.isOnline() && engine.currentEndpoint().port() == standby.port());

      assertTrue(resolveCalls.get() >= 2, "EndpointSupplier must be called on initial connect and reconnect");
      assertTrue(listener.states.contains(AlertClientEngine.State.RECONNECTING));
      assertEquals(List.of("ALT-FAILOVER-1", "ALT-FAILOVER-2"),
          listener.fresh.stream().map(AlertRecord::alertId).toList(),
          "Alert #1 from Primary must not be redisplayed after SYNC from Standby");
      assertTrue(inbox.find("ALT-FAILOVER-1").isPresent());
      assertTrue(inbox.find("ALT-FAILOVER-2").isPresent());
    } finally {
      engine.close();
      inbox.close();
      primary.close();
      standby.close();
    }
  }

  @Test
  void engineAutoFailoverOverRealCaTrustedDiscoveryResendsPendingUserAckAndSendsNonce() throws Exception {
    String san = "dns:AEGIS-BLD-A,dns:localhost,ip:127.0.0.1";
    TestUtil.CaPki pki = TestUtil.generateCaPki(tmp.resolve("ha-pki"), "AEGIS-BLD-A", san, "dev-ha");
    Path standbyServerKs = TestUtil.signLeafKeystore(
        tmp.resolve("ha-pki"), "standby-server",
        pki.caKeystore(), pki.caCert(), pki.password(),
        "AEGIS-BLD-A", "serverAuth", san);

    SSLContext primaryTls = TlsSupport.serverContext(pki.serverKeystore(), pki.password());
    SSLContext standbyTls = TlsSupport.serverContext(standbyServerKs, pki.password());
    SSLContext clientCtx = TlsSupport.clientContext(pki.truststore(), pki.password());

    JsonNode alert1 = alertPayload("ALT-CA-1", 1, "DLV-CA-1", "SIMULATION — CA Primary");
    JsonNode alert2 = alertPayload("ALT-CA-2", 1, "DLV-CA-2", "SIMULATION — CA Standby");

    TestServer primary = new TestServer(TestServer.pushScript(List.of(alert1), List.of(), false), primaryTls);
    primary.serverId = "AEGIS-BLD-A";
    TestServer standby = new TestServer(TestServer.pushScript(List.of(), List.of(alert1, alert2), false), standbyTls);
    standby.serverId = "AEGIS-BLD-A";

    DiscoveryServer primaryDisc = new DiscoveryServer(
        new DiscoveryServer.Config(0, "127.0.0.1", primary.port(), "AEGIS-BLD-A"));
    DiscoveryServer standbyDisc = new DiscoveryServer(
        new DiscoveryServer.Config(0, "127.0.0.1", standby.port(), "AEGIS-BLD-A"));
    primaryDisc.start();

    AtomicInteger activeDiscPort = new AtomicInteger(primaryDisc.port());
    AlertClientEngine.EndpointSupplier trustedSupplier = () -> {
      try {
        DiscoveryClient.TrustedServer ts = TrustedDiscovery
            .unicastOrBroadcast("127.0.0.1", activeDiscPort.get(), 1500, null)
            .resolve(clientCtx);
        return new AlertClientEngine.Endpoint(ts.serverHost(), ts.tlsPort(), ts.serverId(), ts.nonce());
      } catch (DiscoveryRejectedException ex) {
        throw new IOException("discoverTrusted failed: " + ex.getMessage(), ex);
      }
    };

    ClientConfig cfg = new ClientConfig("auto", 9443, "DEV-HA-CA-01", "USER-HA-01",
        "simulation-secret", pki.truststore(), pki.password(), tmp.resolve("inbox-ca.db"),
        false, 8, 25, 10_000);
    InboxStore inbox = new InboxStore(cfg.inboxDb(), cfg.deviceId());
    ClientEngineTest.RecordingListener listener = new ClientEngineTest.RecordingListener();

    AlertClientEngine engine = new AlertClientEngine(
        cfg, inbox,
        (host, port) -> TlsSupport.createVerifiedSocket(clientCtx, host, port),
        trustedSupplier,
        Thread::sleep, Clock.systemUTC(), new Random(2), listener);

    try {
      engine.start();

      // 1. Primary discovered via discoverTrusted + Alert #1 delivered
      await("Alert #1 ACKed on CA Primary", 15_000, () ->
          primary.framesOfType("ACK_RECEIVED").stream()
              .anyMatch(e -> "ALT-CA-1".equals(e.payload().path("alertId").asText())));
      assertEquals(primary.port(), engine.currentEndpoint().port());
      assertFalse(primary.helloFrames.isEmpty());
      assertFalse(primary.helloFrames.get(primary.helloFrames.size() - 1).payload().path("nonce").asText("").isBlank(),
          "device HELLO must include discovery nonce");

      // 2. Kill Primary, record offline ACK_USER, promote Standby
      primaryDisc.close();
      primary.close();
      await("Engine notices Primary drop", 10_000, () -> !engine.isOnline());
      assertTrue(engine.ackUser("ALT-CA-1", "USER-HA-01"), "offline ACK_USER must persist durably");

      standbyDisc.start();
      activeDiscPort.set(standbyDisc.port());

      // 3. Engine rediscovers CA-signed Standby via discoverTrusted(), resends pending ACK_USER & receives Alert #2
      await("Pending ACK_USER resent to promoted Standby", 20_000, () ->
          standby.framesOfType("ACK_USER").stream()
              .anyMatch(e -> "ALT-CA-1".equals(e.payload().path("alertId").asText())));
      await("Alert #2 synced and ACKed from promoted Standby", 15_000, () ->
          standby.framesOfType("ACK_RECEIVED").stream()
              .anyMatch(e -> "ALT-CA-2".equals(e.payload().path("alertId").asText())));
      await("Engine ONLINE on promoted Standby", 5_000, () ->
          engine.isOnline() && engine.currentEndpoint().port() == standby.port());
      await("Pending user ACK cleared", 5_000, () -> inbox.pendingUserAcks().isEmpty());

      // Verify Standby session HELLO also carried the fresh discovery nonce
      assertFalse(standby.helloFrames.isEmpty());
      Envelope standbyHello = standby.helloFrames.get(standby.helloFrames.size() - 1);
      assertFalse(standbyHello.payload().path("nonce").asText("").isBlank(),
          "Standby reconnect HELLO must carry fresh discovery nonce");
    } finally {
      engine.close();
      inbox.close();
      primaryDisc.close();
      standbyDisc.close();
      primary.close();
      standby.close();
    }
  }
}
