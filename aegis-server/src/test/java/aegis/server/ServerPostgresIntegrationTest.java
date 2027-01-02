package aegis.server;

import aegis.persistence.AuditEvent;
import aegis.persistence.AuditRepo;
import aegis.persistence.DbDialect;
import aegis.persistence.DeliveryRepo;
import aegis.persistence.DeliveryState;
import aegis.protocol.Envelope;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Full end-to-end {@link AegisServer} integration test backed by a real ephemeral
 * native PostgreSQL server spawned via {@code initdb} and {@code pg_ctl}.
 */
class ServerPostgresIntegrationTest {
  private static final String PG_USER = "aegis_srv_test";
  private static final String PG_DB = "postgres";

  private static Path pgBinDir;
  private static Path pgTempRoot;
  private static Path pgDataDir;
  private static Path pgLogFile;
  private static int pgPort;
  private static boolean pgStarted;

  @BeforeAll
  static void startEphemeralPostgres() throws Exception {
    pgBinDir = findPgBinDir();
    Assumptions.assumeTrue(pgBinDir != null,
        "Native PostgreSQL initdb/pg_ctl not available on this host");

    pgTempRoot = Files.createTempDirectory("aegis-srv-pg-it-");
    pgDataDir = pgTempRoot.resolve("data");
    pgLogFile = pgTempRoot.resolve("postgres.log");
    try (ServerSocket ss = new ServerSocket(0)) {
      pgPort = ss.getLocalPort();
    }

    runProcess(List.of(
        pgBinDir.resolve("initdb").toString(),
        "-D", pgDataDir.toString(),
        "-U", PG_USER,
        "--auth=trust",
        "--no-sync",
        "--encoding=UTF8",
        "--locale=C"
    ), null, 0);

    String conf = "\nlisten_addresses = '127.0.0.1'\n"
        + "port = " + pgPort + "\n"
        + "unix_socket_directories = ''\n"
        + "fsync = off\n"
        + "synchronous_commit = off\n"
        + "full_page_writes = off\n";
    Files.writeString(pgDataDir.resolve("postgresql.conf"), conf, StandardOpenOption.APPEND);

    try {
      runProcess(List.of(
          pgBinDir.resolve("pg_ctl").toString(),
          "-D", pgDataDir.toString(),
          "-l", pgLogFile.toString(),
          "-w",
          "start"
      ), "127.0.0.1", pgPort);
    } catch (Exception e) {
      String pgLog = Files.exists(pgLogFile) ? Files.readString(pgLogFile) : "<no log>";
      throw new IllegalStateException(e.getMessage() + "\n--- postgres.log ---\n" + pgLog, e);
    }
    pgStarted = true;
  }

  @AfterAll
  static void stopEphemeralPostgres() {
    if (pgStarted && pgBinDir != null && pgDataDir != null) {
      try {
        runProcess(List.of(
            pgBinDir.resolve("pg_ctl").toString(),
            "-D", pgDataDir.toString(),
            "-m", "immediate",
            "stop"
        ), "127.0.0.1", pgPort);
      } catch (Exception ignored) { }
      pgStarted = false;
    }
    if (pgTempRoot != null && Files.exists(pgTempRoot)) {
      try (Stream<Path> walk = Files.walk(pgTempRoot)) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> {
          try { Files.deleteIfExists(p); } catch (IOException ignored) { }
        });
      } catch (IOException ignored) { }
    }
  }

  @Test
  void fullAegisServerLifecycleRunsOnRealPostgresWithVerifiedAuditChain() throws Exception {
    Path ksDir = Files.createTempDirectory(pgTempRoot, "ks-");
    Path ks = TestSupport.generateKeystore(ksDir);
    String jdbcUrl = "jdbc:postgresql://127.0.0.1:" + pgPort + "/" + PG_DB;

    ServerConfig cfg = ServerConfig.builder(ksDir.resolve("unused.db"), ks, "changeit")
        .postgres(jdbcUrl, PG_USER, "", 8)
        .tlsPort(0).tlsBindHost("127.0.0.1")
        .wsPort(0)
        .http(0)
        .bridge(0)
        .devicesPerZone(1)
        .argon2(1, 4096, 1)
        .retry(2000, 3)
        .fanoutWorkers(4)
        .build();

    try (AegisServer server = new AegisServer(cfg)) {
      server.start();
      assertEquals(DbDialect.POSTGRESQL, server.db().dialect());
      assertTrue(server.db().isPostgres());

      // Check /api/health reports POSTGRESQL dialect + auditHeadHash
      HttpClient http = HttpClient.newHttpClient();
      HttpResponse<String> health = http.send(
          HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.bridgePort() + "/api/health"))
              .GET().build(),
          HttpResponse.BodyHandlers.ofString());
      assertEquals(200, health.statusCode(), health.body());
      JsonNode hJson = Json.MAPPER.readTree(health.body());
      assertEquals("POSTGRESQL", hJson.path("dbDialect").asText());
      assertEquals("STANDALONE", hJson.path("haRole").asText());

      // Authenticate operator & device over TLS
      try (TestTlsClient op = new TestTlsClient(server.tlsPort(), true, true);
           TestTlsClient dev = new TestTlsClient(server.tlsPort(), true, true)) {
        Envelope opHello = op.request("HELLO", Json.obj().put("clientType", "OPERATOR").put("nonce", "pg-nonce-1"), 5000);
        assertEquals("AEGIS-BLD-A", opHello.payload().path("serverId").asText());
        assertEquals("pg-nonce-1", opHello.payload().path("nonce").asText());
        Envelope opAuth = op.request("AUTH_OPERATOR",
            Json.obj().put("username", "admin").put("password", "admin-demo-secret"), 10000);
        assertTrue(opAuth.payload().path("ok").asBoolean(), opAuth.payload().toString());

        dev.request("HELLO", Json.obj().put("clientType", "DEVICE").put("deviceId", "DEV-A-F05-A-01"), 5000);
        Envelope devAuth = dev.request("AUTH_DEVICE",
            Json.obj().put("deviceCode", "DEV-A-F05-A-01").put("credential", "device-demo-secret"), 10000);
        assertTrue(devAuth.payload().path("ok").asBoolean(), devAuth.payload().toString());
        String devId = devAuth.payload().path("deviceId").asText();

        // ALERT_PUBLISH on PostgreSQL
        Envelope pub = op.request("ALERT_PUBLISH", Json.obj()
            .put("requestId", "pg-pub-1")
            .put("floorNumber", 5).put("zoneCode", "A")
            .put("category", "FIRE").put("priority", "CRITICAL")
            .put("title", "PG Fire Drill")
            .put("instruction", "SIMULATION — Evacuate via Stair A")
            .put("simulation", true), 15000);
        assertTrue(pub.payload().path("ok").asBoolean(), pub.payload().toString());
        String alertId = pub.payload().path("alertId").asText();
        assertEquals(1, pub.payload().path("deliveryCount").asInt());

        // Receive ALERT_PUSH -> send ACK_RECEIVED & ACK_USER
        Envelope push = dev.await("ALERT_PUSH", 5000);
        assertEquals(alertId, push.payload().path("alertId").asText());
        String deliveryId = push.payload().path("deliveryId").asText();

        Envelope ackR = dev.request("ACK_RECEIVED", Json.obj()
            .put("alertId", alertId).put("deliveryId", deliveryId)
            .put("revision", 1).put("deviceId", devId), 8000);
        assertTrue(ackR.payload().path("ok").asBoolean(), ackR.payload().toString());
        assertEquals("RECEIVED", ackR.payload().path("state").asText());

        Envelope ackU = dev.request("ACK_USER", Json.obj()
            .put("alertId", alertId).put("deliveryId", deliveryId)
            .put("revision", 1).put("deviceId", devId), 8000);
        assertTrue(ackU.payload().path("ok").asBoolean(), ackU.payload().toString());
        assertEquals("ACKNOWLEDGED", ackU.payload().path("state").asText());

        DeliveryRepo deliveries = new DeliveryRepo(server.db());
        assertEquals(DeliveryState.ACKNOWLEDGED, deliveries.findById(deliveryId).orElseThrow().state());

        // Exercise dual-dialect AdminService + ServerStore queries on PostgreSQL
        Envelope grant = op.request("ADMIN_GRANT_APPROVE", Json.obj()
            .put("username", "floor7").put("floorNumber", 5), 10000);
        assertTrue(grant.payload().path("ok").asBoolean(), grant.payload().toString());

        Envelope auditQuery = op.request("ADMIN_QUERY", Json.obj().put("kind", "AUDIT").put("limit", 20), 10000);
        assertTrue(auditQuery.payload().path("ok").asBoolean(), auditQuery.payload().toString());
        assertTrue(auditQuery.payload().path("audit").size() >= 4);
        assertTrue(auditQuery.payload().has("severityCounts"), auditQuery.payload().toString());
        assertFalse(auditQuery.payload().path("audit").get(0).path("severity").asText("").isBlank());
        assertFalse(auditQuery.payload().path("audit").get(0).path("incidentType").asText("").isBlank());

        // Exercise unified portable AuditFilter SQL (from/to/incidentType/severity/floorNumber) on real PostgreSQL
        Envelope pgFireAudit = op.request("ADMIN_QUERY", Json.obj()
            .put("kind", "AUDIT")
            .put("incidentType", "FIRE")
            .put("severity", "CRITICAL")
            .put("floorNumber", 5)
            .put("from", java.time.Instant.now().minusSeconds(300).toString())
            .put("to", java.time.Instant.now().plusSeconds(300).toString())
            .put("limit", 20), 10000);
        assertTrue(pgFireAudit.payload().path("ok").asBoolean(), pgFireAudit.payload().toString());
        assertTrue(pgFireAudit.payload().path("dbTotalCount").asInt() >= 1, pgFireAudit.payload().toString());
        assertEquals(pgFireAudit.payload().path("dbTotalCount").asInt(),
            pgFireAudit.payload().path("severityCounts").path("CRITICAL").asInt());

        Envelope pgOffsiteGet = op.request("ADMIN_QUERY", Json.obj().put("kind", "OFFSITE_CONFIG_GET"), 10000);
        assertTrue(pgOffsiteGet.payload().path("ok").asBoolean(), pgOffsiteGet.payload().toString());

        Envelope devSearch = op.request("ADMIN_QUERY", Json.obj()
            .put("kind", "DEVICES").put("query", "f05-a").put("floorNumber", 5).put("limit", 10), 10000);
        assertTrue(devSearch.payload().path("ok").asBoolean(), devSearch.payload().toString());
        assertEquals(1, devSearch.payload().path("totalCount").asInt(), devSearch.payload().toString());
        assertEquals(1, devSearch.payload().path("returnedCount").asInt(), devSearch.payload().toString());
        assertFalse(devSearch.payload().path("truncated").asBoolean(), devSearch.payload().toString());
        assertEquals("DEV-A-F05-A-01", devSearch.payload().path("devices").get(0).path("deviceCode").asText());

        Envelope devPaged = op.request("ADMIN_QUERY", Json.obj()
            .put("kind", "DEVICES").put("limit", 5), 10000);
        assertTrue(devPaged.payload().path("ok").asBoolean(), devPaged.payload().toString());
        assertEquals(40, devPaged.payload().path("totalCount").asInt(), devPaged.payload().toString());
        assertEquals(5, devPaged.payload().path("returnedCount").asInt(), devPaged.payload().toString());
        assertTrue(devPaged.payload().path("truncated").asBoolean(), devPaged.payload().toString());

        Envelope sos = dev.request("DEVICE_SOS", Json.obj()
            .put("deviceId", devId).put("kind", "MEDICAL").put("note", "PG SOS check"), 10000);
        assertTrue(sos.payload().path("ok").asBoolean(), sos.payload().toString());

        Envelope upd = op.request("ALERT_UPDATE", Json.obj()
            .put("requestId", "pg-upd-1").put("alertId", alertId)
            .put("title", "PG Fire Drill v2"), 10000);
        assertTrue(upd.payload().path("ok").asBoolean(), upd.payload().toString());
        assertEquals(2, upd.payload().path("revision").asInt());

        Envelope cancel = op.request("ALERT_CANCEL", Json.obj()
            .put("requestId", "pg-cancel-1").put("alertId", alertId).put("reason", "done"), 10000);
        assertTrue(cancel.payload().path("ok").asBoolean(), cancel.payload().toString());
      }

      // Verify SHA-256 audit hash-chain on PostgreSQL
      AuditRepo.ChainVerification v = new AuditRepo(server.db()).verifyChain();
      assertTrue(v.valid(), "PostgreSQL audit chain must verify intact: " + v.reason());
      assertTrue(v.chainedRows() >= 6, "expected >= 6 chained audit rows, got: " + v.chainedRows());
      assertEquals(0, v.legacyUnchainedRows());
      assertFalse(AuditRepo.GENESIS_HASH.equals(v.headHash()));

      // AuditVerifyMain CLI also passes with exit code 0 against PostgreSQL
      ByteArrayOutputStream cliOut = new ByteArrayOutputStream();
      ByteArrayOutputStream cliErr = new ByteArrayOutputStream();
      int exit = AuditVerifyMain.run(new String[] {
          "--pg-url", jdbcUrl, "--pg-user", PG_USER, "--pg-pass", "", "--json"
      }, new PrintStream(cliOut, true, StandardCharsets.UTF_8),
          new PrintStream(cliErr, true, StandardCharsets.UTF_8));
      assertEquals(0, exit, cliErr.toString());
      JsonNode cliJson = Json.MAPPER.readTree(cliOut.toString(StandardCharsets.UTF_8));
      assertTrue(cliJson.path("valid").asBoolean(), cliJson.toString());
      assertEquals(v.headHash(), cliJson.path("headHash").asText());

      // Separate JVM subprocess: --json stdout must be 100% pure parseable JSON (zero HikariCP log spam on stdout)
      String javaBin = Path.of(System.getProperty("java.home"), "bin", "java").toString();
      Process proc = new ProcessBuilder(javaBin, "-cp", System.getProperty("java.class.path"),
          "aegis.server.AuditVerifyMain",
          "--pg-url", jdbcUrl, "--pg-user", PG_USER, "--pg-pass", "", "--json").start();
      String subOut = new String(proc.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
      String subErr = new String(proc.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);
      assertEquals(0, proc.waitFor(), "stdout=" + subOut + " stderr=" + subErr);
      assertFalse(subOut.toLowerCase().contains("hikari"),
          "AuditVerifyMain --json stdout must contain zero HikariCP logs, got:\n" + subOut);
      JsonNode subJson = Json.MAPPER.readTree(subOut);
      assertTrue(subJson.path("valid").asBoolean(), subOut);
      assertEquals(v.headHash(), subJson.path("headHash").asText(), subOut);
      assertFalse(subErr.toLowerCase().contains("com.zaxxer.hikari"),
          "com.zaxxer.hikari DEBUG/INFO must be suppressed at WARN level, got:\n" + subErr);
    }
  }

  @Test
  void sharedPostgresHaAdvisoryLockFencesDualActivePrimaryAndStandbyUntilLeaderCloses() throws Exception {
    Path ksDir = Files.createTempDirectory(pgTempRoot, "ks-pg-ha-");
    Path ks = TestSupport.generateKeystore(ksDir);
    String haDbName = "aegis_ha_fence";
    try (java.sql.Connection admin = java.sql.DriverManager.getConnection(
            "jdbc:postgresql://127.0.0.1:" + pgPort + "/" + PG_DB, PG_USER, "");
         java.sql.Statement st = admin.createStatement()) {
      st.execute("CREATE DATABASE " + haDbName);
    }
    String jdbcUrl = "jdbc:postgresql://127.0.0.1:" + pgPort + "/" + haDbName;
    String buildingId = "AEGIS-PG-HA-FENCE";
    String haSecret = "pg-ha-advisory-secret";

    ServerConfig primaryCfg1 = ServerConfig.builder(null, ks, "changeit")
        .postgres(jdbcUrl, PG_USER, "", 6)
        .buildingId(buildingId)
        .tlsPort(0).tlsBindHost("127.0.0.1").wsPort(0)
        .devicesPerZone(1).argon2(1, 4096, 1)
        .haRole(HaRole.PRIMARY).haPort(0).haSecret(haSecret)
        .build();

    ServerConfig primaryCfg2 = ServerConfig.builder(null, ks, "changeit")
        .postgres(jdbcUrl, PG_USER, "", 6)
        .buildingId(buildingId)
        .tlsPort(0).tlsBindHost("127.0.0.1").wsPort(0)
        .devicesPerZone(1).argon2(1, 4096, 1)
        .haRole(HaRole.PRIMARY).haPort(0).haSecret(haSecret)
        .build();

    AegisServer node1 = new AegisServer(primaryCfg1);
    AegisServer standby = null;
    try {
      node1.start();
      assertEquals(HaRole.PRIMARY, node1.haRole());
      assertEquals(1L, node1.haEpoch());
      assertTrue(node1.holdsPgLeaderLock(), "Primary must hold session-level PG advisory lock");

      // 1. A 2nd PRIMARY node targeting the same shared PG building MUST be fenced / refused!
      IllegalStateException dualErr = assertThrows(IllegalStateException.class, () -> {
        try (AegisServer dual = new AegisServer(primaryCfg2)) {
          dual.start();
        }
      }, "2nd PRIMARY must be refused while 1st node holds PostgreSQL advisory lock");
      assertTrue(dualErr.getMessage().toLowerCase().contains("advisory")
          || dualErr.getMessage().toLowerCase().contains("lock"), dualErr.getMessage());

      // 2. Connect a STANDBY node to node1 over HA TLS
      ServerConfig standbyCfg = ServerConfig.builder(null, ks, "changeit")
          .postgres(jdbcUrl, PG_USER, "", 6)
          .buildingId(buildingId)
          .tlsPort(0).tlsBindHost("127.0.0.1").wsPort(0).http(0)
          .devicesPerZone(1).argon2(1, 4096, 1)
          .haRole(HaRole.STANDBY).haPrimary("127.0.0.1", node1.haPort())
          .haSecret(haSecret).haFailoverMs(500L)
          .build();
      standby = new AegisServer(standbyCfg);
      standby.start();
      AegisServer standbyRef = standby;
      TestSupport.until("PG standby authenticates and receives epoch=1 heartbeat",
          () -> standbyRef.haHighestSeenEpoch() == 1L && standbyRef.haLastAuditHeadHash() != null, 8000);
      assertFalse(standby.holdsPgLeaderLock(), "STANDBY must not hold PG leader lock before promotion");

      // 3. Simulate Primary<->Standby partition while node1 STILL holds the PG advisory lock
      node1.stopHaReplicationForTest();
      TestSupport.until("partitioned standby is fenced by PG advisory lock",
          standbyRef::haFenced, 5000);
      TestSupport.sleep(600);
      assertEquals(HaRole.STANDBY, standby.haRole(),
          "fenced standby must stay STANDBY while Primary still holds PG advisory lock");
      assertEquals(-1, standby.tlsPort(), "fenced standby must keep TLS gateway OFF");
      assertFalse(standby.holdsPgLeaderLock());

      // 4. Now close node1 (releasing the PG advisory lock) -> standby acquires lock and promotes cleanly!
      node1.close();
      node1 = null;
      TestSupport.until("standby acquires PG advisory lock and promotes to PROMOTED",
          () -> standbyRef.haRole() == HaRole.PROMOTED && standbyRef.tlsPort() > 0, 8000);
      assertTrue(standby.holdsPgLeaderLock(), "promoted standby must hold PG advisory lock");
      assertFalse(standby.haFenced(), "fenced flag must clear once promotion succeeds");
      assertEquals(2L, standby.haEpoch(), "promoted PG standby must advance monotonic epoch to 2");

      AuditRepo audit = new AuditRepo(standby.db());
      AuditRepo.ChainVerification chain = audit.verifyChain();
      assertTrue(chain.valid(), "PG audit chain must stay valid after failover: " + chain.reason());
      AuditEvent haEvt = audit.recent(20).stream()
          .filter(e -> "HA_PROMOTED".equals(e.action()) && buildingId.equals(e.scope()))
          .findFirst()
          .orElseThrow(() -> new AssertionError("expected HA_PROMOTED audit row in PostgreSQL"));
      assertEquals(2L, Json.MAPPER.readTree(haEvt.payloadJson()).path("epoch").asLong());

      // 5. While promoted standby holds PG advisory lock, returning Primary is fenced; once standby closes, it succeeds!
      assertThrows(IllegalStateException.class, () -> {
        try (AegisServer returning = new AegisServer(primaryCfg2)) {
          returning.start();
        }
      }, "returning Primary must be fenced while promoted Standby holds PG advisory lock");

      standby.close();
      standby = null;

      try (AegisServer cleanNext = new AegisServer(primaryCfg2)) {
        cleanNext.start();
        assertTrue(cleanNext.holdsPgLeaderLock(), "new Primary must acquire PG advisory lock after previous leader closes");
        assertEquals(2L, cleanNext.haEpoch(), "new Primary on shared PG must resume persisted epoch=2");
      }
    } finally {
      if (standby != null) standby.close();
      if (node1 != null) node1.close();
    }
  }

  private static Path findPgBinDir() {
    List<Path> candidates = new ArrayList<>();
    candidates.add(Path.of("/opt/homebrew/bin"));
    candidates.add(Path.of("/usr/local/bin"));
    String pathEnv = System.getenv("PATH");
    if (pathEnv != null) {
      for (String entry : pathEnv.split(":")) {
        if (!entry.isBlank()) candidates.add(Path.of(entry));
      }
    }
    for (Path dir : candidates) {
      if (Files.isExecutable(dir.resolve("initdb")) && Files.isExecutable(dir.resolve("pg_ctl"))) {
        return dir;
      }
    }
    return null;
  }

  private static void runProcess(List<String> cmd, String pgHost, int port) throws Exception {
    ProcessBuilder pb = new ProcessBuilder(cmd);
    pb.redirectErrorStream(true);
    pb.environment().put("LC_ALL", "C");
    pb.environment().put("LANG", "C");
    if (pgHost != null) {
      pb.environment().put("PGHOST", pgHost);
      pb.environment().put("PGPORT", String.valueOf(port));
      pb.environment().put("PGUSER", PG_USER);
    }
    Process p = pb.start();
    String output = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    int code = p.waitFor();
    if (code != 0) {
      throw new IllegalStateException("Command failed (" + code + "): " + cmd + "\n" + output);
    }
  }
}
