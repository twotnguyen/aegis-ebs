package aegis.persistence;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DbTest {
  @TempDir Path dir;

  @Test
  void everyConnectionGetsRequiredPragmas() throws Exception {
    Db db = TestDb.fresh(dir);
    for (int i = 0; i < 2; i++) {
      try (Connection c = db.open(); Statement s = c.createStatement()) {
        try (ResultSet rs = s.executeQuery("PRAGMA foreign_keys")) {
          assertTrue(rs.next());
          assertEquals(1, rs.getInt(1), "foreign_keys must be ON per connection");
        }
        try (ResultSet rs = s.executeQuery("PRAGMA journal_mode")) {
          assertTrue(rs.next());
          assertEquals("wal", rs.getString(1), "journal_mode must be WAL");
        }
        try (ResultSet rs = s.executeQuery("PRAGMA busy_timeout")) {
          assertTrue(rs.next());
          assertEquals(5000, rs.getInt(1), "busy_timeout must be 5000ms");
        }
      }
    }
  }

  @Test
  void foreignKeyViolationsAreRejected() throws Exception {
    Db db = TestDb.fresh(dir);
    try (Connection c = db.open();
         PreparedStatement ps = c.prepareStatement(
             "INSERT INTO floors(id,building_id,floor_number) VALUES(?,?,?)")) {
      ps.setString(1, Sql.uuid());
      ps.setString(2, Sql.uuid()); // no such building
      ps.setInt(3, 1);
      assertThrows(SQLException.class, ps::executeUpdate);
    }
  }

  @Test
  void walAllowsSecondReaderWhileWriteTransactionOpen() throws Exception {
    Db db = TestDb.fresh(dir);
    try (Connection writer = db.open();
         Statement ws = writer.createStatement();
         Connection reader = db.open();
         Statement rs = reader.createStatement()) {
      ws.execute("BEGIN IMMEDIATE");
      ws.executeUpdate("INSERT INTO buildings(id,code,name) VALUES('b-wal','W','WAL')");
      // Uncommitted row invisible to the other connection...
      try (ResultSet r = rs.executeQuery("SELECT count(*) FROM buildings")) {
        assertTrue(r.next());
        assertEquals(0, r.getInt(1));
      }
      ws.execute("COMMIT");
      // ...visible after commit.
      try (ResultSet r = rs.executeQuery("SELECT count(*) FROM buildings")) {
        assertTrue(r.next());
        assertEquals(1, r.getInt(1));
      }
    }
  }

  @Test
  void sqliteDialectAccessorsBeginWriteAndCloseNoOp() throws Exception {
    Db db = TestDb.fresh(dir);
    assertEquals(DbDialect.SQLITE, db.dialect());
    assertTrue(db.isSqlite());
    org.junit.jupiter.api.Assertions.assertFalse(db.isPostgres());
    try (Connection c = db.open(); Statement s = c.createStatement()) {
      db.beginWrite(c);
      s.executeUpdate("INSERT INTO buildings(id,code,name) VALUES('b-bw','BW','BeginWrite')");
      s.execute("COMMIT");
    }
    db.close(); // no-op on SQLite; subsequent open still works
    try (Connection c = db.open(); Statement s = c.createStatement();
         ResultSet rs = s.executeQuery("SELECT count(*) FROM buildings WHERE id='b-bw'")) {
      assertTrue(rs.next());
      assertEquals(1, rs.getInt(1));
    }
  }

  @Test
  void postgresUrlValidationTlsDefaultsAndRedaction() {
    assertThrows(IllegalArgumentException.class,
        () -> Db.postgres("jdbc:sqlite:/tmp/test.db", "u", "p", 2));
    assertThrows(IllegalArgumentException.class,
        () -> Db.postgres("jdbc:h2:mem:test", "u", "p", 2));

    // Loopback hosts stay untouched so local/test PG works cleanly
    assertEquals("jdbc:postgresql://127.0.0.1:5432/aegis",
        Db.preparePostgresUrl("jdbc:postgresql://127.0.0.1:5432/aegis"));
    assertEquals("jdbc:postgresql://localhost:5432/aegis",
        Db.preparePostgresUrl("jdbc:postgresql://localhost:5432/aegis"));
    assertEquals("jdbc:postgresql://[::1]:5432/aegis",
        Db.preparePostgresUrl("jdbc:postgresql://[::1]:5432/aegis"));

    // Non-loopback hosts default to sslmode=verify-full when sslmode is not specified
    assertEquals("jdbc:postgresql://db.corp.internal:5432/aegis?sslmode=verify-full",
        Db.preparePostgresUrl("jdbc:postgresql://db.corp.internal:5432/aegis"));
    assertEquals("jdbc:postgresql://db.corp.internal:5432/aegis?ApplicationName=aegis&sslmode=verify-full",
        Db.preparePostgresUrl("jdbc:postgresql://db.corp.internal:5432/aegis?ApplicationName=aegis"));
    // Explicit sslmode is preserved
    assertEquals("jdbc:postgresql://db.corp.internal:5432/aegis?sslmode=require",
        Db.preparePostgresUrl("jdbc:postgresql://db.corp.internal:5432/aegis?sslmode=require"));

    // Redaction strips embedded userinfo and query parameters (passwords)
    assertEquals("jdbc:postgresql://db.corp.internal:5432/aegis",
        Db.redactUrl("jdbc:postgresql://admin:s3cr3t@db.corp.internal:5432/aegis?password=pw&sslmode=verify-full"));
    assertEquals("jdbc:postgresql://127.0.0.1:5432/aegis",
        Db.redactUrl("jdbc:postgresql://127.0.0.1:5432/aegis?user=aegis&password=secret"));
  }

  @Test
  void postgresCheckoutEvictsPoisonedConnectionAndRetriesUpToTwoTimes() throws Exception {
    java.util.List<Connection> evicted = new java.util.ArrayList<>();
    Connection poisoned1 = fakePgConn(true, true);
    Connection poisoned2 = fakePgConn(true, true);
    Connection clean = fakePgConn(false, false);

    // 2 poisoned connections followed by a clean one (2nd retry succeeds)
    java.util.ArrayDeque<Connection> queue = new java.util.ArrayDeque<>(
        java.util.List.of(poisoned1, poisoned2, clean));
    Connection acquired = Db.acquireCleanPostgresConnection(queue::removeFirst, evicted::add);
    assertTrue(acquired == clean, "expected fresh clean connection after evicting poisoned ones");
    assertEquals(2, evicted.size(), "both poisoned connections must be evicted");
    assertTrue(evicted.get(0) == poisoned1 && evicted.get(1) == poisoned2);
    assertTrue(poisoned1.isClosed() && poisoned2.isClosed(), "evicted connections must be closed");

    // Dirty connection whose ROLLBACK succeeds is recovered without eviction
    evicted.clear();
    Connection recoverable = fakePgConn(true, false);
    Connection recovered = Db.acquireCleanPostgresConnection(() -> recoverable, evicted::add);
    assertTrue(recovered == recoverable);
    assertTrue(evicted.isEmpty(), "recoverable dirty connection should not be evicted");
    assertTrue(recovered.getAutoCommit(), "rollback should leave connection clean");

    // Exhausting retries (3 poisoned connections) evicts all 3 and throws SQLException
    evicted.clear();
    java.util.ArrayDeque<Connection> allBad = new java.util.ArrayDeque<>(
        java.util.List.of(fakePgConn(true, true), fakePgConn(true, true), fakePgConn(true, true)));
    assertThrows(SQLException.class,
        () -> Db.acquireCleanPostgresConnection(allBad::removeFirst, evicted::add));
    assertEquals(3, evicted.size(), "all 3 poisoned attempts must be evicted before failing");
  }

  /** Minimal dynamic proxy simulating a pooled PG Connection (autoCommit=false => in transaction). */
  private static Connection fakePgConn(boolean startsInTx, boolean rollbackFails) {
    boolean[] inTx = { startsInTx };
    boolean[] closed = { false };
    Statement fakeStmt = (Statement) java.lang.reflect.Proxy.newProxyInstance(
        DbTest.class.getClassLoader(),
        new Class<?>[] { Statement.class },
        (p, m, a) -> switch (m.getName()) {
          case "execute" -> {
            if (rollbackFails) throw new SQLException("broken socket during ROLLBACK");
            inTx[0] = false;
            yield false;
          }
          case "close" -> null;
          default -> throw new UnsupportedOperationException(m.getName());
        });
    return (Connection) java.lang.reflect.Proxy.newProxyInstance(
        DbTest.class.getClassLoader(),
        new Class<?>[] { Connection.class },
        (p, m, a) -> switch (m.getName()) {
          case "isWrapperFor" -> false;
          case "getAutoCommit" -> !inTx[0];
          case "createStatement" -> fakeStmt;
          case "close" -> { closed[0] = true; yield null; }
          case "isClosed" -> closed[0];
          case "equals" -> p == a[0];
          case "hashCode" -> System.identityHashCode(p);
          default -> throw new UnsupportedOperationException(m.getName());
        });
  }
}
