package aegis.persistence;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.postgresql.core.BaseConnection;
import org.postgresql.core.TransactionState;
import org.sqlite.SQLiteException;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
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
    String effectiveUrl = preparePostgresUrl(jdbcUrl);
    String redactedUrl = redactUrl(effectiveUrl);
    HikariConfig cfg = new HikariConfig();
    cfg.setJdbcUrl(effectiveUrl);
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
    return new Db(DbDialect.POSTGRESQL, redactedUrl, new HikariDataSource(cfg));
  }

  /**
   * Validates that {@code jdbcUrl} uses the {@code jdbc:postgresql:} scheme and
   * defaults {@code sslmode=verify-full} for non-loopback hosts whenever no
   * explicit {@code sslmode} parameter is provided.
   */
  static String preparePostgresUrl(String jdbcUrl) {
    Objects.requireNonNull(jdbcUrl, "jdbcUrl");
    if (!jdbcUrl.regionMatches(true, 0, "jdbc:postgresql:", 0, "jdbc:postgresql:".length())) {
      throw new IllegalArgumentException("PostgreSQL JDBC URL must start with jdbc:postgresql:");
    }
    if (isLoopbackPostgresUrl(jdbcUrl) || hasQueryParam(jdbcUrl, "sslmode")) {
      return jdbcUrl;
    }
    return jdbcUrl + (jdbcUrl.indexOf('?') >= 0 ? "&" : "?") + "sslmode=verify-full";
  }

  /** Strips embedded credentials (userinfo@) and query parameters from a JDBC URL for safe logging. */
  static String redactUrl(String jdbcUrl) {
    if (jdbcUrl == null) {
      return null;
    }
    int q = jdbcUrl.indexOf('?');
    String base = q >= 0 ? jdbcUrl.substring(0, q) : jdbcUrl;
    String prefix = "jdbc:postgresql://";
    if (base.regionMatches(true, 0, prefix, 0, prefix.length())) {
      int authStart = prefix.length();
      int slash = base.indexOf('/', authStart);
      int authEnd = slash >= 0 ? slash : base.length();
      int at = base.lastIndexOf('@', authEnd - 1);
      if (at >= authStart) {
        return base.substring(0, authStart) + base.substring(at + 1);
      }
    }
    return base;
  }

  private static boolean isLoopbackPostgresUrl(String jdbcUrl) {
    String prefix = "jdbc:postgresql://";
    if (!jdbcUrl.regionMatches(true, 0, prefix, 0, prefix.length())) {
      // jdbc:postgresql:dbname -> local/default host
      return true;
    }
    int authStart = prefix.length();
    int q = jdbcUrl.indexOf('?', authStart);
    int limit = q >= 0 ? q : jdbcUrl.length();
    int slash = jdbcUrl.indexOf('/', authStart);
    int authEnd = (slash >= 0 && slash < limit) ? slash : limit;
    String authority = jdbcUrl.substring(authStart, authEnd);
    int at = authority.lastIndexOf('@');
    if (at >= 0) {
      authority = authority.substring(at + 1);
    }
    if (authority.isEmpty()) {
      return true;
    }
    for (String hostPort : authority.split(",")) {
      String host = extractHost(hostPort.trim()).toLowerCase(Locale.ROOT);
      if (!host.isEmpty() && !host.equals("localhost") && !host.equals("127.0.0.1")
          && !host.equals("::1") && !host.equals("0:0:0:0:0:0:0:1")) {
        return false;
      }
    }
    return true;
  }

  private static String extractHost(String hostPort) {
    if (hostPort.startsWith("[")) {
      int end = hostPort.indexOf(']');
      return end > 0 ? hostPort.substring(1, end) : hostPort;
    }
    int colon = hostPort.lastIndexOf(':');
    return colon >= 0 ? hostPort.substring(0, colon) : hostPort;
  }

  private static boolean hasQueryParam(String jdbcUrl, String key) {
    int q = jdbcUrl.indexOf('?');
    if (q < 0 || q + 1 >= jdbcUrl.length()) {
      return false;
    }
    for (String pair : jdbcUrl.substring(q + 1).split("&")) {
      int eq = pair.indexOf('=');
      String name = (eq >= 0 ? pair.substring(0, eq) : pair).trim();
      if (name.equalsIgnoreCase(key)) {
        return true;
      }
    }
    return false;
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
      Connection raw = acquireCleanPostgresConnection(
          dataSource::getConnection,
          dataSource::evictConnection);
      return wrapPostgresConnection(raw);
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
   * Wraps a HikariCP-managed PostgreSQL connection so closing it while a raw-SQL
   * {@code BEGIN} transaction is still open or aborted rolls back (or evicts)
   * the connection before returning it to the pool.
   */
  private Connection wrapPostgresConnection(Connection raw) {
    return (Connection) Proxy.newProxyInstance(
        Db.class.getClassLoader(),
        new Class<?>[] { Connection.class },
        (proxy, method, args) -> {
          String name = method.getName();
          if ("close".equals(name) && (args == null || args.length == 0)) {
            try {
              if (!raw.isClosed() && isInPostgresTransaction(raw)) {
                rollbackOrEvictPostgres(raw);
              }
            } finally {
              raw.close();
            }
            return null;
          }
          if ("equals".equals(name) && args != null && args.length == 1) {
            return proxy == args[0] || raw.equals(args[0]);
          }
          if ("hashCode".equals(name) && (args == null || args.length == 0)) {
            return System.identityHashCode(proxy);
          }
          try {
            return method.invoke(raw, args);
          } catch (InvocationTargetException e) {
            throw e.getCause();
          }
        });
  }

  private static final int MAX_PG_CHECKOUT_RETRIES = 2;

  @FunctionalInterface
  interface ConnectionSupplier {
    Connection get() throws SQLException;
  }

  /**
   * Acquires a PostgreSQL connection guaranteed to start outside any open or
   * aborted transaction block. If a dirty connection fails {@code ROLLBACK}
   * (or stays in a transaction), it is evicted and closed, and checkout retries
   * up to {@value #MAX_PG_CHECKOUT_RETRIES} times rather than returning an
   * evicted/closed connection.
   */
  static Connection acquireCleanPostgresConnection(ConnectionSupplier checkout,
                                                   java.util.function.Consumer<Connection> evictor)
      throws SQLException {
    SQLException lastRollbackError = null;
    for (int attempt = 0; attempt <= MAX_PG_CHECKOUT_RETRIES; attempt++) {
      Connection raw = checkout.get();
      if (!isInPostgresTransaction(raw)) {
        return raw;
      }
      try (Statement s = raw.createStatement()) {
        s.execute("ROLLBACK");
        if (!isInPostgresTransaction(raw)) {
          return raw;
        }
        lastRollbackError = new SQLException("PostgreSQL connection remained in transaction after ROLLBACK");
      } catch (SQLException rollbackFailed) {
        lastRollbackError = rollbackFailed;
      }
      if (evictor != null) {
        evictor.accept(raw);
      }
      try {
        if (!raw.isClosed()) {
          raw.close();
        }
      } catch (SQLException closeFailed) {
        if (lastRollbackError != null) {
          lastRollbackError.addSuppressed(closeFailed);
        }
      }
    }
    throw new SQLException(
        "Failed to acquire clean PostgreSQL connection after " + (MAX_PG_CHECKOUT_RETRIES + 1) + " attempts",
        lastRollbackError);
  }

  private void rollbackOrEvictPostgres(Connection raw) {
    try (Statement s = raw.createStatement()) {
      s.execute("ROLLBACK");
    } catch (SQLException rollbackFailed) {
      if (dataSource != null) {
        dataSource.evictConnection(raw);
      }
    }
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
