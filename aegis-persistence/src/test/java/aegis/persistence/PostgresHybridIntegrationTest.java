package aegis.persistence;

import aegis.protocol.Priority;
import aegis.protocol.Role;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * End-to-end integration test against a real ephemeral native PostgreSQL
 * server spawned with {@code initdb} and {@code pg_ctl}.
 */
class PostgresHybridIntegrationTest {
  private static final String PG_USER = "aegis_test";
  private static final String PG_DB = "postgres";

  private static Path pgBinDir;
  private static Path pgTempRoot;
  private static Path pgDataDir;
  private static Path pgLogFile;
  private static int pgPort;
  private static boolean started;
  private static Db db;

  @BeforeAll
  static void startEphemeralPostgres() throws Exception {
    pgBinDir = findPgBinDir();
    Assumptions.assumeTrue(pgBinDir != null,
        "Native PostgreSQL initdb/pg_ctl not available on this host");

    pgTempRoot = Files.createTempDirectory("aegis-pg-it-");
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
    ));

    // Configure loopback TCP only (no Unix socket file so macOS sun_path length
    // limits can never trigger) and fsync=off for fast ephemeral test runs.
    String conf = "\nlisten_addresses = '127.0.0.1'\n"
        + "port = " + pgPort + "\n"
        + "unix_socket_directories = ''\n"
        + "fsync = off\n"
        + "synchronous_commit = off\n"
        + "full_page_writes = off\n";
    Files.writeString(pgDataDir.resolve("postgresql.conf"), conf,
        java.nio.file.StandardOpenOption.APPEND);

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
    started = true;

    String jdbcUrl = "jdbc:postgresql://127.0.0.1:" + pgPort + "/" + PG_DB;
    db = Db.postgres(jdbcUrl, PG_USER, "", 8);
  }

  @AfterAll
  static void stopEphemeralPostgres() {
    if (db != null) {
      try {
        db.close();
      } catch (Exception ignored) {
      }
      db = null;
    }
    if (started && pgBinDir != null && pgDataDir != null) {
      try {
        runProcess(List.of(
            pgBinDir.resolve("pg_ctl").toString(),
            "-D", pgDataDir.toString(),
            "-m", "immediate",
            "stop"
        ), "127.0.0.1", pgPort);
      } catch (Exception ignored) {
      }
      started = false;
    }
    if (pgTempRoot != null && Files.exists(pgTempRoot)) {
      try (Stream<Path> walk = Files.walk(pgTempRoot)) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> {
          try {
            Files.deleteIfExists(p);
          } catch (IOException ignored) {
          }
        });
      } catch (IOException ignored) {
      }
    }
  }

  @BeforeEach
  void resetSchema() throws Exception {
    try (Connection c = db.open(); Statement s = c.createStatement()) {
      s.execute("DROP SCHEMA IF EXISTS public CASCADE");
      s.execute("CREATE SCHEMA public");
    }
  }

  @Test
  void dialectAccessorsAndMigrationsAreIdempotentWith26Tables() throws Exception {
    assertEquals(DbDialect.POSTGRESQL, db.dialect());
    assertTrue(db.isPostgres());
    assertFalse(db.isSqlite());
    assertTrue(db.url().startsWith("jdbc:postgresql://"));

    List<String> first = new MigrationRunner(db).migrate();
    assertEquals(List.of(
        "db/pg/001_base_schema.sql",
        "db/pg/002_showcase_expansion.sql",
        "db/pg/003_audit_append_only.sql",
        "db/pg/004_audit_hash_chain.sql"), first);

    Set<String> tables = pgTableNames();
    assertEquals(26, tables.size(), "expected exactly 26 tables on Postgres, got: " + tables);
    assertEquals(MigrationRunnerTest.EXPECTED_TABLES, tables);

    // Second run must be a no-op
    List<String> second = new MigrationRunner(db).migrate();
    assertTrue(second.isEmpty(), "second migrate() must be a no-op");
    assertEquals(26, pgTableNames().size());

    // All 26 tables accept FK-consistent seed rows
    Fixtures.seedAll(db);
    try (Connection c = db.open(); Statement s = c.createStatement()) {
      for (String table : MigrationRunnerTest.EXPECTED_TABLES) {
        try (ResultSet rs = s.executeQuery("SELECT count(*) FROM " + table)) {
          assertTrue(rs.next());
          assertTrue(rs.getInt(1) >= 1, "table not seeded on Postgres: " + table);
        }
      }
    }
  }

  @Test
  void auditAppendOnlyTriggerBlocksUpdateAndDelete() throws Exception {
    new MigrationRunner(db).migrate();
    AuditRepo audit = new AuditRepo(db, Fixtures.CLOCK);
    AuditEvent ev = audit.append("admin", "LOGIN", "GLOBAL", "OK", "c-trig", "{\"k\":1}");

    try (Connection c = db.open(); Statement s = c.createStatement()) {
      SQLException updEx = assertThrows(SQLException.class,
          () -> s.executeUpdate("UPDATE audit_events SET outcome='TAMPERED' WHERE id='" + ev.id() + "'"));
      assertTrue(updEx.getMessage().contains("append-only"),
          "expected append-only error, got: " + updEx.getMessage());

      SQLException delEx = assertThrows(SQLException.class,
          () -> s.executeUpdate("DELETE FROM audit_events WHERE id='" + ev.id() + "'"));
      assertTrue(delEx.getMessage().contains("append-only"),
          "expected append-only error, got: " + delEx.getMessage());

      SQLException truncEx = assertThrows(SQLException.class,
          () -> s.execute("TRUNCATE TABLE audit_events"));
      assertTrue(truncEx.getMessage().contains("append-only"),
          "expected append-only error on TRUNCATE, got: " + truncEx.getMessage());

      // Once chained rows exist, unchained NULL inserts must be rejected by 004 trigger
      SQLException unchainedEx = assertThrows(SQLException.class,
          () -> s.executeUpdate("INSERT INTO audit_events(id,occurred_at,action,outcome) VALUES('"
              + UUID.randomUUID() + "','2026-11-21T08:00:00.000000000Z','PG_FORGED','OK')"));
      assertTrue(unchainedEx.getMessage().contains("unchained"),
          "expected unchained insert rejection, got: " + unchainedEx.getMessage());
    }
  }

  @Test
  void pooledConnectionRollsBackLeakedRawBeginTransactionOnClose() throws Exception {
    new MigrationRunner(db).migrate();
    // Simulate a caller opening a raw BEGIN transaction via db.beginWrite(c) and closing without COMMIT/ROLLBACK
    try (Connection c = db.open(); Statement s = c.createStatement()) {
      db.beginWrite(c);
      s.executeUpdate("INSERT INTO buildings(id,code,name) VALUES('b-leak','LK','Leaked')");
      // Intentionally do NOT commit or rollback before try-with-resources closes c
    }
    // Pool must remain healthy and uncommitted row must be rolled back (not leaked or poisoning pool)
    for (int i = 0; i < 10; i++) {
      try (Connection c = db.open(); Statement s = c.createStatement()) {
        assertFalse(Db.isInPostgresTransaction(c), "checked-out connection must start IDLE");
        try (ResultSet rs = s.executeQuery("SELECT count(*) FROM buildings WHERE id='b-leak'")) {
          assertTrue(rs.next());
          assertEquals(0, rs.getInt(1), "leaked raw-SQL BEGIN transaction must be rolled back on close");
        }
      }
    }
  }

  @Test
  void transactionalPublisherDeliveryGuardsAndRecoveryScannerWorkOnPostgres() throws Exception {
    new MigrationRunner(db).migrate();
    Fixtures.Base base = Fixtures.base(db, 3);

    List<Delivery> enqueued = new ArrayList<>();
    TransactionalPublisher publisher = new TransactionalPublisher(db, Fixtures.CLOCK, enqueued::addAll);
    TransactionalPublisher.Result res = publisher.publish(
        new TransactionalPublisher.Request("pg-req-1", base.buildingId(), base.operatorId(),
            "FIRE", Priority.EMERGENCY, "Fire Floor 1", "Evacuate", "{}",
            Fixtures.NOW.plusSeconds(3600), base.deviceIds()),
        alertId -> new AuditEvent(Sql.uuid(), Fixtures.NOW, base.operatorId(),
            "ALERT_PUBLISH", "BUILDING:" + base.buildingId(), "OK", alertId, "{\"pg\":true}"));

    assertEquals(3, res.deliveries().size());
    assertEquals(3, enqueued.size());

    // Duplicate requestId rolls back cleanly
    assertThrows(SQLException.class, () -> publisher.publish(
        new TransactionalPublisher.Request("pg-req-1", base.buildingId(), base.operatorId(),
            "FIRE", Priority.EMERGENCY, "Dup", "Dup", "{}", null, base.deviceIds())));

    DeliveryRepo deliveries = new DeliveryRepo(db, Fixtures.CLOCK);
    Delivery d0 = res.deliveries().get(0);
    Delivery d1 = res.deliveries().get(1);
    Delivery d2 = res.deliveries().get(2);

    // Atomic recordAttemptAndMarkSent advances PENDING -> SENT
    assertTrue(deliveries.recordAttemptAndMarkSent(d0.id(), "pg-msg-1", 1));
    Delivery d0Sent = deliveries.findById(d0.id()).orElseThrow();
    assertEquals(DeliveryState.SENT, d0Sent.state());
    assertEquals(1, d0Sent.attemptCount());

    // Cross-device ACK rejected
    assertThrows(SQLException.class,
        () -> deliveries.recordAck(d1.deviceId(), res.alert().id(), 1, d0.id(), AckKind.USER, base.operatorId()));

    // Valid ACK + idempotent replay
    assertTrue(deliveries.recordAck(d0.deviceId(), res.alert().id(), 1, d0.id(), AckKind.RECEIVED, null));
    assertFalse(deliveries.recordAck(d0.deviceId(), res.alert().id(), 1, d0.id(), AckKind.RECEIVED, null));
    assertEquals(DeliveryState.RECEIVED, deliveries.findById(d0.id()).orElseThrow().state());

    // Rank guards: late recordAttemptAndMarkSent / scheduleRetry / markFailed cannot regress RECEIVED
    assertFalse(deliveries.recordAttemptAndMarkSent(d0.id(), "pg-msg-late", 2));
    assertFalse(deliveries.scheduleRetry(d0.id(), Fixtures.NOW.plusSeconds(10)));
    assertFalse(deliveries.markFailed(d0.id()));
    assertEquals(DeliveryState.RECEIVED, deliveries.findById(d0.id()).orElseThrow().state());

    // User ACK advances RECEIVED -> ACKNOWLEDGED
    assertTrue(deliveries.recordAck(d0.deviceId(), res.alert().id(), 1, d0.id(), AckKind.USER, base.operatorId()));
    assertEquals(DeliveryState.ACKNOWLEDGED, deliveries.findById(d0.id()).orElseThrow().state());

    // Retry and fail on d1 / d2
    assertTrue(deliveries.scheduleRetry(d1.id(), Fixtures.NOW.plusSeconds(5)));
    assertTrue(deliveries.markFailed(d2.id()));

    // RecoveryScanner finds only active (d1=RETRY_SCHEDULED, d2=FAILED), excludes d0=ACKNOWLEDGED
    List<Delivery> recovered = new ArrayList<>();
    int count = new RecoveryScanner(db).recover(recovered::addAll);
    assertEquals(2, count);
    assertEquals(Set.of(d1.id(), d2.id()),
        Set.of(recovered.get(0).id(), recovered.get(1).id()));

    // UserRepo / DeviceRepo / RoleGrantRepo / AlertRepo sanity
    UserRepo users = new UserRepo(db, Fixtures.CLOCK);
    User emp = users.create("pg-emp", "hash", Role.EMPLOYEE);
    assertEquals(emp, users.findByUsername("pg-emp").orElseThrow());
    RoleGrantRepo grants = new RoleGrantRepo(db, Fixtures.CLOCK);
    RoleGrant grant = grants.grant(base.operatorId(), base.buildingId(), base.floorId(), "FLOOR");
    assertEquals(List.of(grant), grants.findByUser(base.operatorId()));
    assertTrue(grants.revoke(grant.id()));
    AlertRepo alerts = new AlertRepo(db, Fixtures.CLOCK);
    assertEquals(Optional.of(res.alert()), alerts.findById(res.alert().id()));
  }

  @Test
  void auditHashChainConcurrentAppendsAndTamperDetectionOnPostgres() throws Exception {
    new MigrationRunner(db).migrate();
    AuditRepo audit = new AuditRepo(db, Fixtures.CLOCK);

    // Concurrent multi-threaded appends using PG SHARE ROW EXCLUSIVE lock serialization
    int threads = 6;
    int perThread = 8;
    ExecutorService pool = Executors.newFixedThreadPool(threads);
    CyclicBarrier barrier = new CyclicBarrier(threads);
    List<Future<?>> futures = new ArrayList<>();
    try {
      for (int t = 0; t < threads; t++) {
        final int tid = t;
        futures.add(pool.submit(() -> {
          barrier.await();
          for (int i = 0; i < perThread; i++) {
            audit.append("pg-actor-" + tid, "PG_EVENT", "SCOPE-" + tid, "OK",
                "pg-corr-" + tid, "{\"n\":" + i + "}");
          }
          return null;
        }));
      }
      for (Future<?> f : futures) {
        f.get();
      }
    } finally {
      pool.shutdownNow();
    }

    // Standalone AuditRepo.insertOn outside an explicit BEGIN must also work safely on Postgres
    AuditEvent standalone = new AuditEvent(Sql.uuid(), Fixtures.NOW, "standalone", "DIRECT_INSERT_ON",
        "GLOBAL", "OK", "pg-direct", "{\"direct\":true}");
    try (Connection c = db.open()) {
      AuditRepo.insertOn(c, standalone);
    }

    int expectedTotal = threads * perThread + 1;
    AuditRepo.ChainVerification valid = audit.verifyChain();
    assertTrue(valid.valid(), "PG audit hash-chain must verify: " + valid.reason());
    assertEquals(expectedTotal, valid.totalRows());
    assertEquals(expectedTotal, valid.chainedRows());
    assertEquals(0, valid.legacyUnchainedRows());
    assertEquals(audit.headHash(), valid.headHash());
    assertNotEquals(AuditRepo.GENESIS_HASH, valid.headHash());

    // recent() and findByCorrelation() work without SQLite rowid
    List<AuditEvent> recent = audit.recent(5);
    assertEquals(5, recent.size());
    assertEquals(standalone.id(), recent.get(0).id());
    assertEquals(List.of(standalone), audit.findByCorrelation("pg-direct"));

    // Tamper test 1: drop trigger & mutate payload on seq_no=10
    String seq10Id;
    try (Connection c = db.open();
         PreparedStatement ps = c.prepareStatement("SELECT id FROM audit_events WHERE seq_no=10");
         ResultSet rs = ps.executeQuery()) {
      assertTrue(rs.next());
      seq10Id = rs.getString(1);
    }
    try (Connection c = db.open(); Statement s = c.createStatement()) {
      s.execute("DROP TRIGGER audit_events_no_modify ON audit_events");
      s.executeUpdate("UPDATE audit_events SET payload_json='{\"tampered\":true}' WHERE id='" + seq10Id + "'");
    }

    AuditRepo.ChainVerification tampered = audit.verifyChain();
    assertFalse(tampered.valid());
    assertEquals(seq10Id, tampered.firstBrokenId());
    assertEquals(10L, tampered.firstBrokenSeq());
    assertNotNull(tampered.reason());

    // Tamper test 2: delete seq_no=1 -> seq_no=2 immediately reports gap/prev_hash failure
    String seq2Id;
    try (Connection c = db.open();
         PreparedStatement ps = c.prepareStatement("SELECT id FROM audit_events WHERE seq_no=2");
         ResultSet rs = ps.executeQuery()) {
      assertTrue(rs.next());
      seq2Id = rs.getString(1);
    }
    try (Connection c = db.open(); Statement s = c.createStatement()) {
      s.executeUpdate("DELETE FROM audit_events WHERE seq_no=1");
    }

    AuditRepo.ChainVerification afterDelete = audit.verifyChain();
    assertFalse(afterDelete.valid());
    assertEquals(seq2Id, afterDelete.firstBrokenId());
    assertEquals(2L, afterDelete.firstBrokenSeq());

    // Unique index rejects duplicate non-null seq_no on PostgreSQL
    try (Connection c = db.open(); Statement s = c.createStatement()) {
      assertThrows(SQLException.class, () ->
          s.executeUpdate("INSERT INTO audit_events(id,occurred_at,action,outcome,seq_no,prev_hash,entry_hash) "
              + "VALUES('" + UUID.randomUUID() + "','2026-11-21T07:00:00.000000000Z','PG_DUP','OK',2,'"
              + AuditRepo.GENESIS_HASH + "','" + "b".repeat(64) + "')"));
    }
  }

  @Test
  void concurrentMigrationsAndLegacyUnchainedRowsWorkOnPostgres() throws Exception {
    // 6 threads racing MigrationRunner.migrate() on a fresh PostgreSQL schema
    int threads = 6;
    ExecutorService pool = Executors.newFixedThreadPool(threads);
    CyclicBarrier barrier = new CyclicBarrier(threads);
    List<Future<List<String>>> futures = new ArrayList<>();
    try {
      for (int i = 0; i < threads; i++) {
        futures.add(pool.submit(() -> {
          barrier.await();
          return new MigrationRunner(db).migrate();
        }));
      }
      int totalAppliedScripts = 0;
      for (Future<List<String>> f : futures) {
        totalAppliedScripts += f.get().size();
      }
      assertEquals(4, totalAppliedScripts,
          "each of the 4 PG migrations must be applied exactly once across concurrent runners");
    } finally {
      pool.shutdownNow();
    }
    assertEquals(26, pgTableNames().size());

    // Legacy rows (seq_no IS NULL) coexist with chained rows despite PG NULLS FIRST for DESC
    try (Connection c = db.open(); Statement s = c.createStatement()) {
      s.executeUpdate("INSERT INTO audit_events(id,occurred_at,actor_id,action,scope,outcome) "
          + "VALUES('" + UUID.randomUUID() + "','2026-11-20T01:00:00.000000000Z','old','PG_LEGACY_1','GLOBAL','OK')");
      s.executeUpdate("INSERT INTO audit_events(id,occurred_at,actor_id,action,scope,outcome) "
          + "VALUES('" + UUID.randomUUID() + "','2026-11-20T02:00:00.000000000Z','old','PG_LEGACY_2','GLOBAL','OK')");
    }
    AuditRepo audit = new AuditRepo(db, Fixtures.CLOCK);
    audit.append("u1", "PG_CHAINED_1", "GLOBAL", "OK", "c1", "{}");
    audit.append("u2", "PG_CHAINED_2", "GLOBAL", "OK", "c2", "{}");

    AuditRepo.ChainVerification v = audit.verifyChain();
    assertTrue(v.valid(), "PG legacy + chained rows must verify cleanly: " + v.reason());
    assertEquals(4, v.totalRows());
    assertEquals(2, v.chainedRows());
    assertEquals(2, v.legacyUnchainedRows());
    assertEquals(audit.headHash(), v.headHash());
    assertNotEquals(AuditRepo.GENESIS_HASH, v.headHash());

    // Verify dedicated Db.postgres AutoCloseable closes pool cleanly
    String jdbcUrl = "jdbc:postgresql://127.0.0.1:" + pgPort + "/" + PG_DB;
    Db ephemeral = Db.postgres(jdbcUrl, PG_USER, "", 2);
    try (Connection c = ephemeral.open()) {
      assertFalse(c.isClosed());
    }
    ephemeral.close();
    assertThrows(SQLException.class, ephemeral::open);
  }

  private Set<String> pgTableNames() throws SQLException {
    Set<String> names = new HashSet<>();
    try (Connection c = db.open();
         Statement s = c.createStatement();
         ResultSet rs = s.executeQuery(
             "SELECT table_name FROM information_schema.tables "
                 + "WHERE table_schema = current_schema() AND table_type = 'BASE TABLE'")) {
      while (rs.next()) {
        names.add(rs.getString(1));
      }
    }
    return names;
  }

  private static Path findPgBinDir() {
    List<Path> candidates = new ArrayList<>();
    candidates.add(Path.of("/opt/homebrew/bin"));
    candidates.add(Path.of("/usr/local/bin"));
    String pathEnv = System.getenv("PATH");
    if (pathEnv != null) {
      for (String entry : pathEnv.split(":")) {
        if (!entry.isBlank()) {
          candidates.add(Path.of(entry));
        }
      }
    }
    for (Path dir : candidates) {
      if (Files.isExecutable(dir.resolve("initdb")) && Files.isExecutable(dir.resolve("pg_ctl"))) {
        return dir;
      }
    }
    return null;
  }

  private static void runProcess(List<String> cmd) throws Exception {
    runProcess(cmd, null, 0);
  }

  private static void runProcess(List<String> cmd, String pgHost, int port) throws Exception {
    ProcessBuilder pb = new ProcessBuilder(cmd);
    pb.redirectErrorStream(true);
    // Avoid macOS CoreFoundation spawning threads inside postmaster when LC_ALL is unset.
    pb.environment().put("LC_ALL", "C");
    pb.environment().put("LANG", "C");
    if (pgHost != null) {
      pb.environment().put("PGHOST", pgHost);
      pb.environment().put("PGPORT", String.valueOf(port));
      pb.environment().put("PGUSER", PG_USER);
    }
    Process p = pb.start();
    String output = new String(p.getInputStream().readAllBytes());
    int code = p.waitFor();
    if (code != 0) {
      throw new IllegalStateException("Command failed (" + code + "): " + cmd + "\n" + output);
    }
  }
}
