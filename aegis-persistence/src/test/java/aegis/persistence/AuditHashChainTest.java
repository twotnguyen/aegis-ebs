package aegis.persistence;

import aegis.protocol.Priority;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuditHashChainTest {
  @TempDir Path dir;

  @Test
  void emptyTableHasGenesisHeadAndValidChain() throws Exception {
    Db db = TestDb.fresh(dir);
    AuditRepo repo = new AuditRepo(db, Fixtures.CLOCK);
    assertEquals(64, AuditRepo.GENESIS_HASH.length());
    assertEquals("0".repeat(64), AuditRepo.GENESIS_HASH);
    assertEquals(AuditRepo.GENESIS_HASH, repo.headHash());

    AuditRepo.ChainVerification v = repo.verifyChain();
    assertTrue(v.valid());
    assertEquals(0, v.totalRows());
    assertEquals(0, v.chainedRows());
    assertEquals(0, v.legacyUnchainedRows());
    assertEquals(AuditRepo.GENESIS_HASH, v.headHash());
    assertNull(v.firstBrokenId());
    assertEquals(0, v.firstBrokenSeq());
  }

  @Test
  void sequentialAppendsFormValidSha256Chain() throws Exception {
    Db db = TestDb.fresh(dir);
    AuditRepo repo = new AuditRepo(db, Fixtures.CLOCK);

    AuditEvent e1 = repo.append("actor-1", "LOGIN", "GLOBAL", "OK", "corr-1", "{\"ip\":\"127.0.0.1\"}");
    String h1 = repo.headHash();
    assertNotEquals(AuditRepo.GENESIS_HASH, h1);
    assertEquals(64, h1.length());

    AuditEvent e2 = repo.append("actor-2", "ALERT_PUBLISH", "BLD-A", "OK", "corr-2", "{\"rev\":1}");
    String h2 = repo.headHash();
    assertNotEquals(h1, h2);

    AuditEvent e3 = repo.append(null, "HEARTBEAT_SUSPECT", null, "WARN", null, null);
    String h3 = repo.headHash();
    assertNotEquals(h2, h3);

    // Inspect stored seq_no & prev_hash linkage directly
    try (Connection c = db.open();
         PreparedStatement ps = c.prepareStatement(
             "SELECT id, seq_no, prev_hash, entry_hash FROM audit_events ORDER BY seq_no ASC");
         ResultSet rs = ps.executeQuery()) {
      assertTrue(rs.next());
      assertEquals(e1.id(), rs.getString("id"));
      assertEquals(1L, rs.getLong("seq_no"));
      assertEquals(AuditRepo.GENESIS_HASH, rs.getString("prev_hash"));
      assertEquals(h1, rs.getString("entry_hash"));

      assertTrue(rs.next());
      assertEquals(e2.id(), rs.getString("id"));
      assertEquals(2L, rs.getLong("seq_no"));
      assertEquals(h1, rs.getString("prev_hash"));
      assertEquals(h2, rs.getString("entry_hash"));

      assertTrue(rs.next());
      assertEquals(e3.id(), rs.getString("id"));
      assertEquals(3L, rs.getLong("seq_no"));
      assertEquals(h2, rs.getString("prev_hash"));
      assertEquals(h3, rs.getString("entry_hash"));
      assertFalse(rs.next());
    }

    AuditRepo.ChainVerification v = repo.verifyChain();
    assertTrue(v.valid(), "expected valid chain, got reason=" + v.reason());
    assertEquals(3, v.totalRows());
    assertEquals(3, v.chainedRows());
    assertEquals(0, v.legacyUnchainedRows());
    assertEquals(h3, v.headHash());
    assertNull(v.firstBrokenId());
    assertEquals(0, v.firstBrokenSeq());
  }

  @Test
  void transactionalPublisherAuditParticipatesInHashChain() throws Exception {
    Db db = TestDb.fresh(dir);
    Fixtures.Base base = Fixtures.base(db, 2);
    AuditRepo audit = new AuditRepo(db, Fixtures.CLOCK);
    audit.append(base.operatorId(), "LOGIN", "GLOBAL", "OK", "c0", "{}");

    TransactionalPublisher publisher = new TransactionalPublisher(db, Fixtures.CLOCK, b -> {});
    publisher.publish(
        new TransactionalPublisher.Request("req-chain", base.buildingId(), base.operatorId(),
            "FIRE", Priority.EMERGENCY, "Fire", "Evacuate", "{}", null, base.deviceIds()),
        alertId -> new AuditEvent(Sql.uuid(), Fixtures.NOW, base.operatorId(),
            "ALERT_PUBLISH", "BUILDING:" + base.buildingId(), "OK", alertId, "{\"tx\":true}"));

    audit.append(base.operatorId(), "POST_PUBLISH", "GLOBAL", "OK", "c2", "{}");

    AuditRepo.ChainVerification v = audit.verifyChain();
    assertTrue(v.valid(), "combined standalone + transactional audit chain must verify: " + v.reason());
    assertEquals(3, v.chainedRows());
    assertEquals(3, v.totalRows());
  }

  @Test
  void concurrentAppendsProduceUnbrokenLinearChain() throws Exception {
    Db db = TestDb.fresh(dir);
    AuditRepo repo = new AuditRepo(db, Fixtures.CLOCK);
    int threads = 8;
    int perThread = 10;
    ExecutorService pool = Executors.newFixedThreadPool(threads);
    CyclicBarrier barrier = new CyclicBarrier(threads);
    List<Future<?>> futures = new ArrayList<>();
    try {
      for (int t = 0; t < threads; t++) {
        final int tid = t;
        futures.add(pool.submit(() -> {
          barrier.await();
          for (int i = 0; i < perThread; i++) {
            repo.append("actor-" + tid, "CONCURRENT_EVENT", "SCOPE-" + tid, "OK",
                "corr-" + tid + "-" + i, "{\"i\":" + i + "}");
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

    AuditRepo.ChainVerification v = repo.verifyChain();
    assertTrue(v.valid(), "concurrent appends must serialize without forks/gaps: " + v.reason());
    assertEquals(threads * perThread, v.totalRows());
    assertEquals(threads * perThread, v.chainedRows());
    assertEquals(0, v.legacyUnchainedRows());
    assertEquals(repo.headHash(), v.headHash());
  }

  @Test
  void detectsTamperedPayloadAfterTriggerDrop() throws Exception {
    Db db = TestDb.fresh(dir);
    AuditRepo repo = new AuditRepo(db, Fixtures.CLOCK);
    repo.append("u1", "EVT_1", "S1", "OK", "c1", "{\"v\":1}");
    AuditEvent victim = repo.append("u2", "EVT_2", "S2", "OK", "c2", "{\"v\":2}");
    repo.append("u3", "EVT_3", "S3", "OK", "c3", "{\"v\":3}");

    // Simulate privileged attacker dropping SQLite trigger and modifying row 2 payload
    try (Connection c = db.open(); Statement s = c.createStatement()) {
      s.execute("DROP TRIGGER audit_events_no_update");
      s.executeUpdate("UPDATE audit_events SET payload_json='{\"v\":999}' WHERE id='" + victim.id() + "'");
    }

    AuditRepo.ChainVerification v = repo.verifyChain();
    assertFalse(v.valid());
    assertEquals(3, v.totalRows());
    assertEquals(3, v.chainedRows());
    assertEquals(victim.id(), v.firstBrokenId());
    assertEquals(2L, v.firstBrokenSeq());
    assertNotNull(v.reason());
  }

  @Test
  void detectsDeletedRowGapAfterTriggerDrop() throws Exception {
    Db db = TestDb.fresh(dir);
    AuditRepo repo = new AuditRepo(db, Fixtures.CLOCK);
    repo.append("u1", "EVT_1", "S1", "OK", "c1", "{}");
    AuditEvent deleted = repo.append("u2", "EVT_2", "S2", "OK", "c2", "{}");
    AuditEvent afterGap = repo.append("u3", "EVT_3", "S3", "OK", "c3", "{}");

    try (Connection c = db.open(); Statement s = c.createStatement()) {
      s.execute("DROP TRIGGER audit_events_no_delete");
      s.executeUpdate("DELETE FROM audit_events WHERE id='" + deleted.id() + "'");
    }

    AuditRepo.ChainVerification v = repo.verifyChain();
    assertFalse(v.valid());
    assertEquals(2, v.totalRows());
    assertEquals(2, v.chainedRows());
    assertEquals(afterGap.id(), v.firstBrokenId());
    assertEquals(3L, v.firstBrokenSeq());
    assertNotNull(v.reason());
  }

  @Test
  void legacyV3DatabaseMigratesCleanlyAndVerifiesWithUnchainedPrefix() throws Exception {
    Path file = dir.resolve("legacy-v3.db");
    Db db = new Db(file);
    // Apply only 001..003 (simulating a DB created before migration 004 existed)
    try (Connection c = db.open(); Statement s = c.createStatement()) {
      for (String res : List.of("db/001_base_schema.sql", "db/002_showcase_expansion.sql",
          "db/003_audit_append_only.sql")) {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream(res)) {
          String sql = new String(in.readAllBytes(), StandardCharsets.UTF_8);
          for (String stmt : MigrationRunner.splitStatements(sql)) {
            s.execute(stmt);
          }
        }
      }
      // Insert 2 legacy rows without hash-chain columns
      s.executeUpdate("INSERT INTO audit_events(id,occurred_at,actor_id,action,scope,outcome,correlation_id,payload_json) "
          + "VALUES('" + UUID.randomUUID() + "','2026-11-20T01:00:00.000000000Z','old-admin','LEGACY_1','GLOBAL','OK','lc-1','{}')");
      s.executeUpdate("INSERT INTO audit_events(id,occurred_at,actor_id,action,scope,outcome,correlation_id,payload_json) "
          + "VALUES('" + UUID.randomUUID() + "','2026-11-20T02:00:00.000000000Z','old-admin','LEGACY_2','GLOBAL','OK','lc-2','{}')");
    }

    // Now run MigrationRunner: only 004 should be applied
    List<String> applied = new MigrationRunner(db).migrate();
    assertEquals(List.of("db/004_audit_hash_chain.sql"), applied);

    AuditRepo repo = new AuditRepo(db, Fixtures.CLOCK);
    AuditRepo.ChainVerification beforeNew = repo.verifyChain();
    assertTrue(beforeNew.valid());
    assertEquals(2, beforeNew.totalRows());
    assertEquals(0, beforeNew.chainedRows());
    assertEquals(2, beforeNew.legacyUnchainedRows());
    assertEquals(AuditRepo.GENESIS_HASH, beforeNew.headHash());

    // Append 3 new chained rows after upgrade
    repo.append("u1", "NEW_1", "GLOBAL", "OK", "nc-1", "{}");
    repo.append("u2", "NEW_2", "GLOBAL", "OK", "nc-2", "{}");
    repo.append("u3", "NEW_3", "GLOBAL", "OK", "nc-3", "{}");

    AuditRepo.ChainVerification afterNew = repo.verifyChain();
    assertTrue(afterNew.valid(), "migrated legacy + new chained rows must verify: " + afterNew.reason());
    assertEquals(5, afterNew.totalRows());
    assertEquals(3, afterNew.chainedRows());
    assertEquals(2, afterNew.legacyUnchainedRows());
    assertEquals(repo.headHash(), afterNew.headHash());
    assertNotEquals(AuditRepo.GENESIS_HASH, afterNew.headHash());
    assertEquals(5, repo.recent(10).size());
  }

  @Test
  void detectsTamperedPrevHashAndPartialMetadata() throws Exception {
    Db db = TestDb.fresh(dir);
    AuditRepo repo = new AuditRepo(db, Fixtures.CLOCK);
    repo.append("u1", "A1", "S1", "OK", "c1", "{}");
    AuditEvent e2 = repo.append("u2", "A2", "S2", "OK", "c2", "{}");
    repo.append("u3", "A3", "S3", "OK", "c3", "{}");

    try (Connection c = db.open(); Statement s = c.createStatement()) {
      s.execute("DROP TRIGGER audit_events_no_update");
      s.executeUpdate("UPDATE audit_events SET prev_hash='" + "f".repeat(64)
          + "' WHERE id='" + e2.id() + "'");
    }

    AuditRepo.ChainVerification v = repo.verifyChain();
    assertFalse(v.valid());
    assertEquals(e2.id(), v.firstBrokenId());
    assertEquals(2L, v.firstBrokenSeq());
    assertTrue(v.reason().contains("prev_hash"));

    // Partial metadata (seq_no NULL while entry_hash remains non-null) is also flagged
    Db db2 = TestDb.fresh(dir);
    AuditRepo repo2 = new AuditRepo(db2, Fixtures.CLOCK);
    AuditEvent only = repo2.append("u1", "ONLY", "S1", "OK", "c1", "{}");
    try (Connection c = db2.open(); Statement s = c.createStatement()) {
      s.execute("DROP TRIGGER audit_events_no_update");
      s.executeUpdate("UPDATE audit_events SET seq_no=NULL WHERE id='" + only.id() + "'");
    }
    AuditRepo.ChainVerification v2 = repo2.verifyChain();
    assertFalse(v2.valid());
    assertEquals(only.id(), v2.firstBrokenId());
    assertEquals(0L, v2.firstBrokenSeq());
  }

  @Test
  void uniqueSeqNoIndexBlocksDuplicateNonNullButAllowsMultipleNullLegacyRows() throws Exception {
    Db db = TestDb.fresh(dir);
    AuditRepo repo = new AuditRepo(db, Fixtures.CLOCK);
    // Multiple NULL seq_no legacy rows are allowed by UNIQUE index
    try (Connection c = db.open(); Statement s = c.createStatement()) {
      s.executeUpdate("INSERT INTO audit_events(id,occurred_at,action,outcome) VALUES('"
          + UUID.randomUUID() + "','2026-11-20T01:00:00.000000000Z','LEG1','OK')");
      s.executeUpdate("INSERT INTO audit_events(id,occurred_at,action,outcome) VALUES('"
          + UUID.randomUUID() + "','2026-11-20T02:00:00.000000000Z','LEG2','OK')");
    }
    repo.append("u1", "FIRST", "S", "OK", "c1", "{}");
    // Inserting duplicate non-null seq_no=1 must be rejected by idx_audit_events_seq_no UNIQUE index
    try (Connection c = db.open(); Statement s = c.createStatement()) {
      org.junit.jupiter.api.Assertions.assertThrows(java.sql.SQLException.class, () ->
          s.executeUpdate("INSERT INTO audit_events(id,occurred_at,action,outcome,seq_no,prev_hash,entry_hash) "
              + "VALUES('" + UUID.randomUUID() + "','2026-11-21T07:00:00.000000000Z','DUP','OK',1,'"
              + AuditRepo.GENESIS_HASH + "','" + "a".repeat(64) + "')"));
    }
  }

  @Test
  void standaloneInsertOnSerializesConcurrentSqliteCallersWithoutForking() throws Exception {
    Db db = TestDb.fresh(dir);
    int threads = 8;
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
            AuditEvent ev = new AuditEvent(Sql.uuid(), Fixtures.NOW, "actor-" + tid,
                "STANDALONE_INSERT_ON", "SCOPE-" + tid, "OK", "c-" + tid + "-" + i,
                "{\"i\":" + i + "}");
            try (Connection c = db.open()) {
              AuditRepo.insertOn(c, ev);
            }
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

    AuditRepo repo = new AuditRepo(db, Fixtures.CLOCK);
    AuditRepo.ChainVerification v = repo.verifyChain();
    assertTrue(v.valid(), "standalone SQLite insertOn must serialize cleanly: " + v.reason());
    assertEquals(threads * perThread, v.chainedRows());
    assertEquals(threads * perThread, v.totalRows());
  }

  @Test
  void insertOnInsideExistingSqliteTransactionPreservesOuterAtomicity() throws Exception {
    Db db = TestDb.fresh(dir);
    // 1. Rollback of outer BEGIN IMMEDIATE must roll back both prior write and AuditRepo.insertOn
    try (Connection c = db.open(); Statement s = c.createStatement()) {
      db.beginWrite(c);
      s.executeUpdate("INSERT INTO buildings(id,code,name) VALUES('b-rb','RB','Rollback')");
      AuditRepo.insertOn(c, new AuditEvent(Sql.uuid(), Fixtures.NOW, "u1", "RB_EVT",
          "GLOBAL", "OK", "c-rb", "{}"));
      s.execute("ROLLBACK");
    }
    try (Connection c = db.open(); Statement s = c.createStatement()) {
      try (ResultSet rs = s.executeQuery("SELECT count(*) FROM buildings WHERE id='b-rb'")) {
        assertTrue(rs.next());
        assertEquals(0, rs.getInt(1), "outer rollback must roll back building");
      }
      try (ResultSet rs = s.executeQuery("SELECT count(*) FROM audit_events")) {
        assertTrue(rs.next());
        assertEquals(0, rs.getInt(1), "outer rollback must also roll back audit_events row");
      }
    }

    // 2. Commit of outer BEGIN IMMEDIATE commits both cleanly
    try (Connection c = db.open(); Statement s = c.createStatement()) {
      db.beginWrite(c);
      s.executeUpdate("INSERT INTO buildings(id,code,name) VALUES('b-ok','OK','Commit')");
      AuditRepo.insertOn(c, new AuditEvent(Sql.uuid(), Fixtures.NOW, "u1", "OK_EVT",
          "GLOBAL", "OK", "c-ok", "{}"));
      s.execute("COMMIT");
    }
    AuditRepo repo = new AuditRepo(db, Fixtures.CLOCK);
    AuditRepo.ChainVerification v = repo.verifyChain();
    assertTrue(v.valid(), v.reason());
    assertEquals(1, v.chainedRows());
  }

  @Test
  void entryHashDisambiguatesDelimitersAndNullVsEmptyStrings() throws Exception {
    String id = "00000000-0000-0000-0000-000000000001";
    String ts = "2026-11-21T07:00:00.000000000Z";
    // Pipe boundary shift must produce distinct hashes
    String hPipe1 = AuditRepo.computeEntryHash(AuditRepo.GENESIS_HASH, 1L, id, ts,
        "u1", "ACT", "a|b", "c", "corr", "{}");
    String hPipe2 = AuditRepo.computeEntryHash(AuditRepo.GENESIS_HASH, 1L, id, ts,
        "u1", "ACT", "a", "b|c", "corr", "{}");
    assertNotEquals(hPipe1, hPipe2, "pipe delimiters inside values must not collide");

    // null vs empty string must produce distinct hashes
    String hNull = AuditRepo.computeEntryHash(AuditRepo.GENESIS_HASH, 1L, id, ts,
        null, "ACT", null, "OK", null, null);
    String hEmpty = AuditRepo.computeEntryHash(AuditRepo.GENESIS_HASH, 1L, id, ts,
        "", "ACT", "", "OK", "", "");
    assertNotEquals(hNull, hEmpty, "null and empty string must not hash identically");

    // Literal "null;" text must not collide with actual null
    String hLiteralNull = AuditRepo.computeEntryHash(AuditRepo.GENESIS_HASH, 1L, id, ts,
        "null;", "ACT", null, "OK", null, null);
    assertNotEquals(hNull, hLiteralNull);

    // End-to-end tamper check: mutating NULL scope -> '' must fail verifyChain()
    Db db = TestDb.fresh(dir);
    AuditRepo repo = new AuditRepo(db, Fixtures.CLOCK);
    AuditEvent ev = repo.append(null, "NULL_SCOPE_EVT", null, "OK", null, null);
    assertTrue(repo.verifyChain().valid());
    try (Connection c = db.open(); Statement s = c.createStatement()) {
      s.execute("DROP TRIGGER audit_events_no_update");
      s.executeUpdate("UPDATE audit_events SET scope='' WHERE id='" + ev.id() + "'");
    }
    AuditRepo.ChainVerification v = repo.verifyChain();
    assertFalse(v.valid(), "changing NULL column to empty string must be detected as tamper");
    assertEquals(ev.id(), v.firstBrokenId());
    assertEquals(1L, v.firstBrokenSeq());
  }

  @Test
  void triggerBlocksPartialMetadataAndUnchainedInsertAfterChainStarts() throws Exception {
    Db db = TestDb.fresh(dir);
    AuditRepo repo = new AuditRepo(db, Fixtures.CLOCK);

    // Partial hash-chain metadata is always rejected on INSERT
    try (Connection c = db.open(); Statement s = c.createStatement()) {
      org.junit.jupiter.api.Assertions.assertThrows(java.sql.SQLException.class, () ->
          s.executeUpdate("INSERT INTO audit_events(id,occurred_at,action,outcome,entry_hash) VALUES('"
              + UUID.randomUUID() + "','2026-11-20T01:00:00.000000000Z','PARTIAL','OK','"
              + "a".repeat(64) + "')"));
    }

    // Once the first chained row is appended, unchained NULL inserts must be blocked by trigger
    repo.append("u1", "FIRST_CHAINED", "GLOBAL", "OK", "c1", "{}");
    try (Connection c = db.open(); Statement s = c.createStatement()) {
      java.sql.SQLException ex = org.junit.jupiter.api.Assertions.assertThrows(java.sql.SQLException.class, () ->
          s.executeUpdate("INSERT INTO audit_events(id,occurred_at,action,outcome) VALUES('"
              + UUID.randomUUID() + "','2026-11-21T08:00:00.000000000Z','FORGED','OK')"));
      assertTrue(ex.getMessage().contains("unchained"), "unexpected message: " + ex.getMessage());
    }
  }

  @Test
  void verifyChainRejectsUnchainedRowAtOrAfterChainStartAndInvalidTimestamp() throws Exception {
    Db db = TestDb.fresh(dir);
    AuditRepo repo = new AuditRepo(db, Fixtures.CLOCK);
    // Insert a backdated/future-dated unchained row before chain starts (same timestamp as Fixtures.NOW)
    String forgedId = UUID.randomUUID().toString();
    try (Connection c = db.open(); Statement s = c.createStatement()) {
      s.executeUpdate("INSERT INTO audit_events(id,occurred_at,action,outcome) VALUES('"
          + forgedId + "','2026-11-21T07:00:00.000000000Z','FORGED_FUTURE','OK')");
    }
    repo.append("u1", "CHAIN_1", "GLOBAL", "OK", "c1", "{}");

    AuditRepo.ChainVerification v = repo.verifyChain();
    assertFalse(v.valid(), "unchained row at or after hash-chain start must fail verification");
    assertEquals(forgedId, v.firstBrokenId());
    assertEquals(0L, v.firstBrokenSeq());
    assertNotNull(v.reason());

    // Malformed timestamp on an unchained row must also fail verification
    Db db2 = TestDb.fresh(dir);
    AuditRepo repo2 = new AuditRepo(db2, Fixtures.CLOCK);
    String badTsId = UUID.randomUUID().toString();
    try (Connection c = db2.open(); Statement s = c.createStatement()) {
      s.executeUpdate("INSERT INTO audit_events(id,occurred_at,action,outcome) VALUES('"
          + badTsId + "','not-a-timestamp','BAD_TS','OK')");
    }
    AuditRepo.ChainVerification v2 = repo2.verifyChain();
    assertFalse(v2.valid());
    assertEquals(badTsId, v2.firstBrokenId());
  }

  @Test
  void recentRejectsNegativeLimitAndHandlesZero() throws Exception {
    Db db = TestDb.fresh(dir);
    AuditRepo repo = new AuditRepo(db, Fixtures.CLOCK);
    repo.append("u1", "E1", "S", "OK", "c1", "{}");
    org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
        () -> repo.recent(-1));
    assertTrue(repo.recent(0).isEmpty());
  }
}
