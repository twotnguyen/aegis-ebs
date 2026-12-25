package aegis.server;

import aegis.persistence.AuditEvent;
import aegis.persistence.AuditRepo;
import aegis.protocol.Envelope;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * End-to-end Active-Standby 2-node HA integration test:
 * <ul>
 *   <li>Primary streams consistent SQLite {@code VACUUM INTO} snapshots + SHA-256 over TLS to Standby;</li>
 *   <li>While STANDBY: gateway/discovery are OFF and {@code /healthz} reports {@code 200 STANDBY};</li>
 *   <li>Primary crashes ({@code close()}) -> Standby auto-promotes ({@link HaRole#PROMOTED}) after {@code haFailoverMs};</li>
 *   <li>Promoted Standby runs {@link aegis.persistence.RecoveryScanner}, serves reconnecting client {@code SYNC_REQUEST},
 *       and appends {@code HA_PROMOTED} continuing Primary's SHA-256 audit hash-chain cleanly!</li>
 * </ul>
 */
class HaActiveStandbyIntegrationTest {

  @TempDir
  Path tmp;

  @Test
  void primaryCrashTriggersStandbyAutoPromotionWithRecoveredAlertsAndIntactAuditChain() throws Exception {
    Path ks = TestSupport.generateKeystore(tmp);
    Path primaryDb = tmp.resolve("primary.db");
    Path standbyDb = tmp.resolve("standby.db");
    String haSecret = "ha-shared-cluster-secret-2026";
    HttpClient http = HttpClient.newHttpClient();

    ServerConfig primaryCfg = ServerConfig.builder(primaryDb, ks, "changeit")
        .tlsPort(0).tlsBindHost("127.0.0.1")
        .wsPort(0)
        .http(0)
        .devicesPerZone(1)
        .argon2(1, 4096, 1)
        .retry(30_000, 3)
        .haRole(HaRole.PRIMARY)
        .haPort(0)
        .haSecret(haSecret)
        .build();

    AegisServer primary = new AegisServer(primaryCfg);
    AegisServer standby = null;
    try {
      primary.start();
      assertEquals(HaRole.PRIMARY, primary.haRole());
      assertEquals(1L, primary.haEpoch(), "fresh primary must start at monotonic epoch 1");
      assertTrue(primary.haPort() > 0, "primary must bind HA replication TLS port");

      ServerConfig standbyCfg = ServerConfig.builder(standbyDb, ks, "changeit")
          .tlsPort(0).tlsBindHost("127.0.0.1")
          .wsPort(0)
          .http(0)
          .bridge(0)
          .devicesPerZone(1)
          .argon2(1, 4096, 1)
          .retry(30_000, 3)
          .haRole(HaRole.STANDBY)
          .haPrimary("127.0.0.1", primary.haPort())
          .haSecret(haSecret)
          .haFailoverMs(1000L)
          .build();

      standby = new AegisServer(standbyCfg);
      standby.start();

      // While STANDBY: TLS gateway & discovery stay OFF, /healthz returns 200 STANDBY
      assertEquals(HaRole.STANDBY, standby.haRole());
      assertEquals(-1, standby.tlsPort(), "standby TLS gateway must stay OFF before promotion");
      assertEquals(-1, standby.discoveryPort(), "standby discovery must stay OFF before promotion");
      HttpResponse<String> standbyHealth = http.send(
          HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + standby.httpPort() + "/healthz"))
              .GET().build(),
          HttpResponse.BodyHandlers.ofString());
      assertEquals(200, standbyHealth.statusCode(), standbyHealth.body());
      JsonNode sh = Json.MAPPER.readTree(standbyHealth.body());
      assertEquals("STANDBY", sh.path("status").asText());
      assertEquals("STANDBY", sh.path("role").asText());

      // Wait for initial snapshot replication
      AegisServer standbyRef = standby;
      TestSupport.until("standby receives initial snapshot",
          () -> standbyRef.haSnapshotsReceived() >= 1 && Files.exists(standbyDb), 8000);
      assertEquals(1L, standby.haHighestSeenEpoch(), "standby must observe primary epoch 1");

      // Publish an alert on Primary (while target device DEV-A-F05-A-01 is offline)
      String alertId;
      try (TestTlsClient admin = new TestTlsClient(primary.tlsPort(), true, true)) {
        admin.request("HELLO", Json.obj().put("clientType", "OPERATOR"), 5000);
        Envelope auth = admin.request("AUTH_OPERATOR",
            Json.obj().put("username", "admin").put("password", "admin-demo-secret"), 10000);
        assertTrue(auth.payload().path("ok").asBoolean(), auth.payload().toString());

        Envelope pub = admin.request("ALERT_PUBLISH", Json.obj()
            .put("requestId", "ha-pub-1")
            .put("floorNumber", 5).put("zoneCode", "A")
            .put("category", "FIRE").put("priority", "CRITICAL")
            .put("title", "HA Failover Fire Alert")
            .put("instruction", "SIMULATION — survive primary crash")
            .put("simulation", true), 15000);
        assertTrue(pub.payload().path("ok").asBoolean(), pub.payload().toString());
        alertId = pub.payload().path("alertId").asText();
      }

      // Wait until Primary's post-publish audit head hash replicates to Standby
      String primaryHeadAfterPublish = new AuditRepo(primary.db()).headHash();
      assertNotEquals(AuditRepo.GENESIS_HASH, primaryHeadAfterPublish);
      TestSupport.until("standby replicates post-publish snapshot",
          () -> primaryHeadAfterPublish.equals(standbyRef.haLastAuditHeadHash()), 8000);

      // Crash Primary!
      primary.close();
      primary = null;

      // Standby must auto-promote after haFailoverMs (1000ms)
      TestSupport.until("standby auto-promotes to PROMOTED",
          () -> standbyRef.haRole() == HaRole.PROMOTED && standbyRef.tlsPort() > 0, 8000);

      // /healthz now reports 200 UP with role=PROMOTED and incremented haEpoch=2
      assertEquals(2L, standby.haEpoch(), "promoted standby must increment monotonic HA epoch to 2");
      HttpResponse<String> promotedHealth = http.send(
          HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + standby.httpPort() + "/healthz"))
              .GET().build(),
          HttpResponse.BodyHandlers.ofString());
      assertEquals(200, promotedHealth.statusCode(), promotedHealth.body());
      JsonNode ph = Json.MAPPER.readTree(promotedHealth.body());
      assertEquals("UP", ph.path("status").asText());
      assertEquals("PROMOTED", ph.path("role").asText());
      assertEquals(2L, ph.path("haEpoch").asLong());
      assertTrue(ph.path("db").asBoolean());

      // Bridge /api/health also reports haRole=PROMOTED and haEpoch=2
      HttpResponse<String> bridgeHealth = http.send(
          HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + standby.bridgePort() + "/api/health"))
              .GET().build(),
          HttpResponse.BodyHandlers.ofString());
      assertEquals(200, bridgeHealth.statusCode(), bridgeHealth.body());
      JsonNode bh = Json.MAPPER.readTree(bridgeHealth.body());
      assertEquals("PROMOTED", bh.path("haRole").asText());
      assertEquals(2L, bh.path("haEpoch").asLong());

      // Client connects to promoted Standby and syncs the alert published on Primary!
      try (TestTlsClient dev = new TestTlsClient(standby.tlsPort(), true, true)) {
        dev.request("HELLO", Json.obj().put("clientType", "DEVICE").put("deviceId", "DEV-A-F05-A-01"), 5000);
        Envelope devAuth = dev.request("AUTH_DEVICE",
            Json.obj().put("deviceCode", "DEV-A-F05-A-01").put("credential", "device-demo-secret"), 10000);
        assertTrue(devAuth.payload().path("ok").asBoolean(), devAuth.payload().toString());

        Envelope sync = dev.request("SYNC_REQUEST", Json.obj(), 10000);
        JsonNode syncedAlerts = sync.payload().path("alerts");
        assertTrue(syncedAlerts.size() >= 1, "promoted standby must return alert on SYNC: " + sync.payload());
        boolean found = false;
        for (JsonNode a : syncedAlerts) {
          if (alertId.equals(a.path("alertId").asText())) {
            found = true;
            assertEquals("HA Failover Fire Alert", a.path("title").asText());
          }
        }
        assertTrue(found, "expected alertId=" + alertId + " in SYNC_RESULT: " + syncedAlerts);
      }

      // Promoted Standby's audit trail must contain HA_PROMOTED (with epoch=2) AND pass full SHA-256 verifyChain()
      AuditRepo promotedAudit = new AuditRepo(standby.db());
      AuditRepo.ChainVerification chain = promotedAudit.verifyChain();
      assertTrue(chain.valid(), "promoted standby audit hash-chain must stay valid: " + chain.reason());
      assertNotEquals(primaryHeadAfterPublish, chain.headHash(),
          "HA_PROMOTED must advance the audit hash-chain beyond primary's last head");
      AuditEvent promotedEvent = promotedAudit.recent(20).stream()
          .filter(e -> "HA_PROMOTED".equals(e.action()))
          .findFirst()
          .orElseThrow(() -> new AssertionError("audit log must record HA_PROMOTED event"));
      JsonNode promotedPayload = Json.MAPPER.readTree(promotedEvent.payloadJson());
      assertEquals(2L, promotedPayload.path("epoch").asLong(),
          "HA_PROMOTED payload must persist incremented epoch=2: " + promotedPayload);
      assertTrue(promotedPayload.path("recoveredDeliveries").asInt() >= 1,
          "HA_PROMOTED payload must record recoveredDeliveries: " + promotedPayload);

      // Generation 2: restarting promoted DB as Primary must load persisted epoch=2 and replicate epoch=2 -> 3
      standby.close();
      standby = null;
      Path standbyDb2 = tmp.resolve("standby-gen2.db");
      ServerConfig gen2PrimaryCfg = ServerConfig.builder(standbyDb, ks, "changeit")
          .tlsPort(0).tlsBindHost("127.0.0.1").wsPort(0)
          .devicesPerZone(1).argon2(1, 4096, 1).seedDemo(false)
          .haRole(HaRole.PRIMARY).haPort(0).haSecret(haSecret).build();
      AegisServer gen2Primary = new AegisServer(gen2PrimaryCfg);
      AegisServer gen2Standby = null;
      try {
        gen2Primary.start();
        assertEquals(2L, gen2Primary.haEpoch(), "restarted Primary on promoted DB must resume persisted epoch=2");

        ServerConfig gen2StandbyCfg = ServerConfig.builder(standbyDb2, ks, "changeit")
            .tlsPort(0).tlsBindHost("127.0.0.1").wsPort(0)
            .devicesPerZone(1).argon2(1, 4096, 1).seedDemo(false)
            .haRole(HaRole.STANDBY).haPrimary("127.0.0.1", gen2Primary.haPort())
            .haSecret(haSecret).haFailoverMs(600L).build();
        gen2Standby = new AegisServer(gen2StandbyCfg);
        gen2Standby.start();
        AegisServer gen2StandbyRef = gen2Standby;
        TestSupport.until("gen2 standby observes epoch 2",
            () -> gen2StandbyRef.haSnapshotsReceived() >= 1 && gen2StandbyRef.haHighestSeenEpoch() == 2L, 8000);

        gen2Primary.close();
        gen2Primary = null;
        TestSupport.until("gen2 standby promotes to epoch 3",
            () -> gen2StandbyRef.haRole() == HaRole.PROMOTED && gen2StandbyRef.haEpoch() == 3L, 8000);
        AuditEvent gen2PromotedEvent = new AuditRepo(gen2Standby.db()).recent(10).stream()
            .filter(e -> "HA_PROMOTED".equals(e.action()))
            .findFirst()
            .orElseThrow();
        assertEquals(3L, Json.MAPPER.readTree(gen2PromotedEvent.payloadJson()).path("epoch").asLong());
      } finally {
        if (gen2Standby != null) gen2Standby.close();
        if (gen2Primary != null) gen2Primary.close();
      }
    } finally {
      if (standby != null) standby.close();
      if (primary != null) primary.close();
    }
  }

  @Test
  void standbyRejectsStaleEpochHeartbeatAndAuthPreventingStaleLeaderHijack() throws Exception {
    Path ks = TestSupport.generateKeystore(tmp);
    String haSecret = "ha-epoch-fence-secret";
    ServerConfig tlsCfg = ServerConfig.builder(tmp.resolve("unused.db"), ks, "changeit")
        .tlsPort(0).wsPort(0).devicesPerZone(1).argon2(1, 4096, 1).build();
    SSLContext serverSsl = TlsGateway.sslContext(tlsCfg);

    AtomicInteger connNum = new AtomicInteger();
    CountDownLatch staleSent = new CountDownLatch(1);
    CountDownLatch releaseEpoch4 = new CountDownLatch(1);

    try (SSLServerSocket mockPrimary = (SSLServerSocket) serverSsl.getServerSocketFactory()
        .createServerSocket(0, 8, InetAddress.getLoopbackAddress())) {
      int mockPort = mockPrimary.getLocalPort();
      Thread serverThread = Thread.ofVirtual().start(() -> {
        while (!mockPrimary.isClosed()) {
          try (SSLSocket sock = (SSLSocket) mockPrimary.accept()) {
            sock.setUseClientMode(false);
            sock.setSoTimeout(5000);
            sock.startHandshake();
            DataInputStream in = new DataInputStream(new BufferedInputStream(sock.getInputStream()));
            DataOutputStream out = new DataOutputStream(new BufferedOutputStream(sock.getOutputStream()));
            byte frameType = in.readByte();
            int hLen = in.readInt();
            byte[] hBytes = new byte[hLen];
            in.readFully(hBytes);
            long bLen = in.readLong();
            assertEquals(HaReplicationServer.FRAME_AUTH, frameType);
            assertEquals(0L, bLen);

            int n = connNum.incrementAndGet();
            if (n == 1) {
              // Valid epoch=3 leader, then stale epoch=2 heartbeat injected mid-stream
              writeHaFrame(out, HaReplicationServer.FRAME_AUTH_OK,
                  Json.obj().put("ok", true).put("epoch", 3L).put("buildingId", "AEGIS-BLD-A"));
              writeHaFrame(out, HaReplicationServer.FRAME_HEARTBEAT,
                  Json.obj().put("epoch", 3L).put("auditHeadHash", "a".repeat(64)));
              Thread.sleep(150);
              writeHaFrame(out, HaReplicationServer.FRAME_HEARTBEAT,
                  Json.obj().put("epoch", 2L).put("auditHeadHash", "f".repeat(64)));
              staleSent.countDown();
              in.read(); // wait for standby to reject & close
            } else if (n == 2) {
              // Returning stale old Primary trying to hijack with epoch=1 in AUTH_OK
              writeHaFrame(out, HaReplicationServer.FRAME_AUTH_OK,
                  Json.obj().put("ok", true).put("epoch", 1L).put("buildingId", "AEGIS-BLD-A"));
              in.read();
            } else {
              // Legitimate newer leader with epoch=4
              releaseEpoch4.await(5, TimeUnit.SECONDS);
              writeHaFrame(out, HaReplicationServer.FRAME_AUTH_OK,
                  Json.obj().put("ok", true).put("epoch", 4L).put("buildingId", "AEGIS-BLD-A"));
              writeHaFrame(out, HaReplicationServer.FRAME_HEARTBEAT,
                  Json.obj().put("epoch", 4L).put("auditHeadHash", "b".repeat(64)));
              while (!mockPrimary.isClosed() && in.read() >= 0) {
                // keep open until test closes standby
              }
            }
          } catch (Exception ignored) {
          }
        }
      });

      ServerConfig standbyCfg = ServerConfig.builder(tmp.resolve("epoch-standby.db"), ks, "changeit")
          .tlsPort(0).tlsBindHost("127.0.0.1").wsPort(0)
          .devicesPerZone(1).argon2(1, 4096, 1)
          .haRole(HaRole.STANDBY).haPrimary("127.0.0.1", mockPort)
          .haSecret(haSecret).haFailoverMs(10_000L).build();
      try (AegisServer standby = new AegisServer(standbyCfg)) {
        standby.start();
        assertTrue(staleSent.await(5, TimeUnit.SECONDS), "mock primary must send stale epoch=2 heartbeat");
        TestSupport.until("standby rejects both stale heartbeat (epoch=2) and stale returning primary (epoch=1)",
            () -> standby.haStaleEpochRejections() >= 2 && standby.haStaleEpochRejected(), 5000);
        assertEquals(3L, standby.haHighestSeenEpoch(), "highestSeenEpoch must never regress below 3");
        assertEquals("a".repeat(64), standby.haLastAuditHeadHash(),
            "stale epoch=2 heartbeat must NOT overwrite lastAuditHeadHash");
        assertEquals(HaRole.STANDBY, standby.haRole());

        releaseEpoch4.countDown();
        TestSupport.until("standby accepts legitimate newer leader epoch=4",
            () -> standby.haHighestSeenEpoch() == 4L
                && "b".repeat(64).equals(standby.haLastAuditHeadHash())
                && !standby.haStaleEpochRejected(), 5000);
        assertTrue(standby.haStaleEpochRejections() >= 2);
      } finally {
        mockPrimary.close();
        serverThread.interrupt();
      }
    }
  }

  private static void writeHaFrame(DataOutputStream out, byte type, com.fasterxml.jackson.databind.node.ObjectNode header)
      throws Exception {
    byte[] json = Json.write(header).getBytes(StandardCharsets.UTF_8);
    out.writeByte(type);
    out.writeInt(json.length);
    out.write(json);
    out.writeLong(0L);
    out.flush();
  }

  @Test
  void standbyWithWrongHaSecretIsRejectedAndDoesNotSplitBrainPromote() throws Exception {
    Path ks = TestSupport.generateKeystore(tmp);
    ServerConfig primaryCfg = ServerConfig.builder(tmp.resolve("p-auth.db"), ks, "changeit")
        .tlsPort(0).tlsBindHost("127.0.0.1").wsPort(0)
        .devicesPerZone(1).argon2(1, 4096, 1)
        .haRole(HaRole.PRIMARY).haPort(0).haSecret("correct-secret").build();

    try (AegisServer primary = new AegisServer(primaryCfg)) {
      primary.start();
      ServerConfig badStandbyCfg = ServerConfig.builder(tmp.resolve("s-auth.db"), ks, "changeit")
          .tlsPort(0).tlsBindHost("127.0.0.1").wsPort(0)
          .devicesPerZone(1).argon2(1, 4096, 1)
          .haRole(HaRole.STANDBY).haPrimary("127.0.0.1", primary.haPort())
          .haSecret("wrong-secret").haFailoverMs(500L).build();
      try (AegisServer badStandby = new AegisServer(badStandbyCfg)) {
        badStandby.start();
        TestSupport.until("bad HA secret rejected by primary", badStandby::haAuthRejected, 5000);
        TestSupport.sleep(700); // wait past haFailoverMs
        assertEquals(HaRole.STANDBY, badStandby.haRole(),
            "auth failure must NOT cause split-brain promotion");
        assertEquals(0, badStandby.haSnapshotsReceived());
      }
    }
  }

  @Test
  void standbyNeverPromotesWhenPrimaryNeverStarts() throws Exception {
    Path ks = TestSupport.generateKeystore(tmp);
    int unusedPort;
    try (java.net.ServerSocket ss = new java.net.ServerSocket(0)) {
      unusedPort = ss.getLocalPort();
    }
    Path standbyDb = tmp.resolve("cold-standby.db");
    ServerConfig coldCfg = ServerConfig.builder(standbyDb, ks, "changeit")
        .tlsPort(0).tlsBindHost("127.0.0.1").wsPort(0)
        .devicesPerZone(1).argon2(1, 4096, 1)
        .haRole(HaRole.STANDBY).haPrimary("127.0.0.1", unusedPort)
        .haSecret("ha-secret").haFailoverMs(300L).build();

    try (AegisServer standby = new AegisServer(coldCfg)) {
      standby.start();
      TestSupport.sleep(800); // > 2x haFailoverMs
      assertEquals(HaRole.STANDBY, standby.haRole(),
          "unauthenticated cold standby must NEVER split-brain promote before initial Primary auth");
      assertEquals(-1, standby.tlsPort(), "cold standby must keep TLS gateway OFF");
      assertTrue(!Files.exists(standbyDb), "cold standby must not create an empty unseeded SQLite DB");
    }
  }

  @Test
  void standbyNeverPromotesOnTlsTrustError() throws Exception {
    Path dirA = Files.createTempDirectory(tmp, "ha-tls-a");
    Path dirB = Files.createTempDirectory(tmp, "ha-tls-b");
    Path ksPrimary = TestSupport.generateKeystore(dirA);
    Path ksUntrusted = TestSupport.generateKeystore(dirB); // different self-signed cert -> SSLHandshakeException

    ServerConfig primaryCfg = ServerConfig.builder(dirA.resolve("p-tls.db"), ksPrimary, "changeit")
        .tlsPort(0).tlsBindHost("127.0.0.1").wsPort(0)
        .devicesPerZone(1).argon2(1, 4096, 1)
        .haRole(HaRole.PRIMARY).haPort(0).haSecret("ha-secret").build();

    try (AegisServer primary = new AegisServer(primaryCfg)) {
      primary.start();
      ServerConfig standbyCfg = ServerConfig.builder(dirB.resolve("s-tls.db"), ksUntrusted, "changeit")
          .tlsPort(0).tlsBindHost("127.0.0.1").wsPort(0)
          .devicesPerZone(1).argon2(1, 4096, 1)
          .haRole(HaRole.STANDBY).haPrimary("127.0.0.1", primary.haPort())
          .truststore(ksUntrusted, "changeit")
          .haSecret("ha-secret").haFailoverMs(300L).build();
      try (AegisServer standby = new AegisServer(standbyCfg)) {
        standby.start();
        TestSupport.until("standby records TLS verification error", standby::haTlsError, 5000);
        TestSupport.sleep(700); // > 2x haFailoverMs
        assertEquals(HaRole.STANDBY, standby.haRole(),
            "TLS certificate/SAN error must NEVER trigger split-brain promotion alongside live Primary");
        assertEquals(-1, standby.tlsPort());
        assertEquals(0, standby.haSnapshotsReceived());
      }
    }
  }
}
