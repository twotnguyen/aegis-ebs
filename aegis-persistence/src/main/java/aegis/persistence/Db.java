package aegis.persistence;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.postgresql.core.BaseConnection;
import org.postgresql.core.TransactionState;
import org.sqlite.SQLiteException;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Dual-dialect JDBC connection factory supporting SQLite (default, embedded
 * WAL file) and PostgreSQL (backed by a {@link HikariDataSource} connection pool).
 *
 * <p>For SQLite, every connection is configured with {@code PRAGMA foreign_keys=ON},
 * {@code busy_timeout=5000} and {@code journal_mode=WAL} (in that order).
 * Initialization is serialized per database file inside this JVM and the WAL
 * switch retries {@code SQLITE_BUSY} within the busy_timeout budget.
 *
 * <p>For PostgreSQL, connections are pooled via HikariCP; call {@link #close()}
 * on shutdown to release pool resources ({@code close()} is a no-op on SQLite).
 */
public final class Db implements AutoCloseable {
  private static final int BUSY_TIMEOUT_MILLIS = 5000;
  private static final int SQLITE_BUSY_PRIMARY_CODE = 5;
  /** One lock per distinct SQLite database file opened by this JVM (tiny, long-lived). */
  private static final ConcurrentHashMap<String, Object> OPEN_LOCKS = new ConcurrentHashMap<>();
  private static final AtomicInteger PG_POOL_SEQ = new AtomicInteger();

  private final DbDialect dialect;
  private final String url;
  private final HikariDataSource dataSource;
  private volatile boolean walReady;

  /** Creates a SQLite database facade for the given file path. */
  public Db(Path dbFile) {
    Objects.requireNonNull(dbFile, "dbFile");
    this.dialect = DbDialect.SQLITE;
    this.url = "jdbc:sqlite:" + dbFile.toAbsolutePath();
    this.dataSource = null;
  }

  private Db(DbDialect dialect, String url, HikariDataSource dataSource) {
    this.dialect = dialect;
    this.url = url;
    this.dataSource = dataSource;
  }

  /** Creates a PostgreSQL database facade backed by a HikariCP connection pool. */
  public static Db postgres(String jdbcUrl, String user, String password, int maxPoolSize) {
    Objects.requireNonNull(jdbcUrl, "jdbcUrl");
    if (maxPoolSize < 1) {
      throw new IllegalArgumentException("maxPoolSize must be >= 1, got: " + maxPoolSize);
    }
    HikariConfig cfg = new HikariConfig();
    cfg.setJdbcUrl(jdbcUrl);
    if (user != null) {
      cfg.setUsername(user);
    }
    if (password != null) {
      cfg.setPassword(password);
    }
    cfg.setMaximumPoolSize(maxPoolSize);
    cfg.setMinimumIdle(Math.min(2, maxPoolSize));
    cfg.setAutoCommit(true);
    cfg.setConnectionTimeout(10_000L);
    cfg.setPoolName("aegis-pg-" + PG_POOL_SEQ.incrementAndGet());
    return new Db(DbDialect.POSTGRESQL, jdbcUrl, new HikariDataSource(cfg));
  }

  public String url() {
    return url;
  }

  public DbDialect dialect() {
    return dialect;
  }

  public boolean isPostgres() {
    return dialect == DbDialect.POSTGRESQL;
  }

  public boolean isSqlite() {
    return dialect == DbDialect.SQLITE;
  }

  /**
   * Begins a write transaction on {@code c}: {@code BEGIN IMMEDIATE} on SQLite
   * (acquiring the RESERVED write lock up front) or {@code BEGIN} on PostgreSQL.
   */
  public void beginWrite(Connection c) throws SQLException {
    Objects.requireNonNull(c, "c");
    try (Statement s = c.createStatement()) {
      s.execute(isPostgres() ? "BEGIN" : "BEGIN IMMEDIATE");
    }
  }

  /** Opens a new (or pooled) connection configured for this dialect. */
  public Connection open() throws SQLException {
    if (dialect == DbDialect.POSTGRESQL) {
      return dataSource.getConnection();
    }
    // Serialize initialization per file: racing first-openers of a fresh file
    // can hit SQLITE_BUSY and even native IOERR_SHORT_READ/IOERR_FSTAT while
    // the header and WAL sidecar files are being created. Once the file is
    // WAL, later opens are cheap no-ops under the same lock.
    Object lock = OPEN_LOCKS.computeIfAbsent(url, k -> new Object());
    synchronized (lock) {
      Connection c = DriverManager.getConnection(url);
      try (Statement s = c.createStatement()) {
        s.execute("PRAGMA foreign_keys=ON");
        // Arm the busy handler BEFORE the WAL switch so ordinary lock waits
        // (BEGIN IMMEDIATE, writes) ride out contention instead of failing.
        s.execute("PRAGMA busy_timeout=" + BUSY_TIMEOUT_MILLIS);
        // journal_mode=WAL is persistent for the file; re-applying it on every
        // connection serialises opens behind a native SQLite lock and starves
        // high-fanout publishes. Only the first open of this Db pays that cost.
        if (!walReady) {
          switchToWal(s);
          walReady = true;
        }
      } catch (SQLException | RuntimeException e) {
        try {
          c.close();
        } catch (SQLException close) {
          e.addSuppressed(close);
        }
        throw e;
      }
      return c;
    }
  }

  /** Releases the HikariCP pool on PostgreSQL; no-op on SQLite. */
  @Override
  public void close() {
    if (dataSource != null) {
      dataSource.close();
    }
  }

  /** Detects whether a raw JDBC connection targets PostgreSQL without issuing a query. */
  static boolean isPostgres(Connection c) throws SQLException {
    String product = c.getMetaData().getDatabaseProductName();
    return product != null && product.toLowerCase(Locale.ROOT).contains("postgres");
  }

  /** Detects whether a PostgreSQL connection is currently inside an open transaction block. */
  static boolean isInPostgresTransaction(Connection c) throws SQLException {
    if (c.isWrapperFor(BaseConnection.class)) {
      TransactionState state = c.unwrap(BaseConnection.class).getTransactionState();
      return state != TransactionState.IDLE;
    }
    return !c.getAutoCommit();
  }

  /**
   * Converts the file to WAL, retrying SQLITE_BUSY within the busy_timeout
   * budget. The journal_mode switch needs a brief exclusive lock and can fail
   * with SQLITE_BUSY WITHOUT invoking the busy handler when several
   * connections race to convert a fresh file. Once any connection completes
   * the switch the file stays WAL and later opens are no-ops, so a short
   * backoff retry closes the first-open race (also across processes).
   */
  private void switchToWal(Statement s) throws SQLException {
    long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(BUSY_TIMEOUT_MILLIS);
    long backoffMillis = 5;
    while (true) {
      try (ResultSet rs = s.executeQuery("PRAGMA journal_mode=WAL")) {
        if (rs.next() && "wal".equalsIgnoreCase(rs.getString(1))) {
          return;
        }
        throw new SQLException("SQLite refused WAL journal_mode for " + url);
      } catch (SQLException e) {
        boolean busy = e instanceof SQLiteException se
            && (se.getResultCode().code & 0xFF) == SQLITE_BUSY_PRIMARY_CODE;
        if (!busy || System.nanoTime() - deadline >= 0) {
          throw e;
        }
        try {
          Thread.sleep(backoffMillis);
        } catch (InterruptedException ie) {
          Thread.currentThread().interrupt();
          e.addSuppressed(ie);
          throw e;
        }
        backoffMillis = Math.min(backoffMillis * 2, 200);
      }
    }
  }
}
