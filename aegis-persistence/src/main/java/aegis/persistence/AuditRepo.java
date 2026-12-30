package aegis.persistence;

import org.sqlite.SQLiteErrorCode;
import org.sqlite.SQLiteException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Repository for tamper-evident {@code audit_events} (UUID text ids, UTC ISO-8601
 * timestamps, and a serialized SHA-256 hash chain across {@code seq_no},
 * {@code prev_hash}, {@code entry_hash}).
 */
public final class AuditRepo {
  /** Initial {@code prev_hash} for sequence #1 (64 zero hex characters). */
  public static final String GENESIS_HASH = "0".repeat(64);
  /** Upper bound for {@link #recent(int)} to prevent unbounded memory reads. */
  public static final int MAX_RECENT_LIMIT = 10_000;

  /** Verification outcome for {@link #verifyChain()}. */
  public record ChainVerification(boolean valid, long totalRows, long chainedRows,
                                  long legacyUnchainedRows, String headHash,
                                  String firstBrokenId, long firstBrokenSeq, String reason) {}

  private final Db db;
  private final Clock clock;

  public AuditRepo(Db db) {
    this(db, Clock.systemUTC());
  }

  public AuditRepo(Db db, Clock clock) {
    this.db = Objects.requireNonNull(db, "db");
    this.clock = Objects.requireNonNull(clock, "clock");
  }

  public AuditEvent append(String actorId, String action, String scope, String outcome,
                           String correlationId, String payloadJson) throws SQLException {
    AuditEvent event = new AuditEvent(Sql.uuid(), clock.instant(), actorId, action, scope,
        outcome, correlationId, payloadJson);
    try (Connection c = db.open(); Statement s = c.createStatement()) {
      db.beginWrite(c);
      try {
        insertChainedLocked(c, event, db.isPostgres());
        s.execute("COMMIT");
      } catch (SQLException | RuntimeException e) {
        try {
          s.execute("ROLLBACK");
        } catch (SQLException rollback) {
          e.addSuppressed(rollback);
        }
        throw e;
      }
    }
    return event;
  }

  /**
   * Inserts an audit event linked into the SHA-256 hash chain on {@code c}.
   *
   * <p>When called inside an existing transaction (e.g. {@link TransactionalPublisher}
   * or {@code AdminService}), this reuses the open transaction without nested
   * {@code BEGIN}/{@code COMMIT} and acquires {@code LOCK TABLE audit_events IN
   * SHARE ROW EXCLUSIVE MODE} on PostgreSQL so concurrent writers serialize
   * cleanly. When invoked on a standalone autocommit connection (outside any
   * active transaction), this method wraps the chain read + insert in its own
   * {@code BEGIN IMMEDIATE}/{@code COMMIT} on SQLite or {@code BEGIN}/{@code LOCK TABLE}/
   * {@code COMMIT} on PostgreSQL so concurrent callers can never fork the chain.
   */
  public static void insertOn(Connection c, AuditEvent e) throws SQLException {
    boolean pg = Db.isPostgres(c);
    if (pg) {
      if (!Db.isInPostgresTransaction(c)) {
        runInTransaction(c, "BEGIN", () -> insertChainedLocked(c, e, true));
      } else {
        insertChainedLocked(c, e, true);
      }
      return;
    }
    // SQLite: JDBC autoCommit stays true when callers run explicit SQL BEGIN/BEGIN IMMEDIATE.
    // Attempt BEGIN IMMEDIATE if autoCommit is true; SQLITE_ERROR ("within a transaction")
    // means the caller already owns an active transaction that we must join without committing.
    if (c.getAutoCommit()) {
      boolean began = false;
      try (Statement s = c.createStatement()) {
        s.execute("BEGIN IMMEDIATE");
        began = true;
      } catch (SQLException ex) {
        if (!isSqliteNestedTransactionError(ex)) {
          throw ex;
        }
      }
      if (began) {
        try {
          insertChainedLocked(c, e, false);
          try (Statement s = c.createStatement()) {
            s.execute("COMMIT");
          }
        } catch (SQLException | RuntimeException ex) {
          try (Statement s = c.createStatement()) {
            s.execute("ROLLBACK");
          } catch (SQLException rollback) {
            ex.addSuppressed(rollback);
          }
          throw ex;
        }
        return;
      }
    }
    insertChainedLocked(c, e, false);
  }

  @FunctionalInterface
  private interface SqlAction {
    void run() throws SQLException;
  }

  private static void runInTransaction(Connection c, String beginSql, SqlAction action)
      throws SQLException {
    try (Statement s = c.createStatement()) {
      s.execute(beginSql);
    }
    try {
      action.run();
      try (Statement s = c.createStatement()) {
        s.execute("COMMIT");
      }
    } catch (SQLException | RuntimeException ex) {
      try (Statement s = c.createStatement()) {
        s.execute("ROLLBACK");
      } catch (SQLException rollback) {
        ex.addSuppressed(rollback);
      }
      throw ex;
    }
  }

  private static boolean isSqliteNestedTransactionError(SQLException ex) {
    if (!(ex instanceof SQLiteException se)
        || se.getResultCode() != SQLiteErrorCode.SQLITE_ERROR) {
      return false;
    }
    String msg = ex.getMessage();
    return msg != null && msg.toLowerCase(Locale.ROOT).contains("within a transaction");
  }

  private static void insertChainedLocked(Connection c, AuditEvent e, boolean pg)
      throws SQLException {
    if (pg) {
      try (Statement s = c.createStatement()) {
        s.execute("LOCK TABLE audit_events IN SHARE ROW EXCLUSIVE MODE");
      }
    }
    long prevSeq = 0L;
    String lastHash = null;
    try (PreparedStatement ps = c.prepareStatement(
        "SELECT seq_no, entry_hash FROM audit_events "
            + "WHERE seq_no IS NOT NULL ORDER BY seq_no DESC LIMIT 1");
         ResultSet rs = ps.executeQuery()) {
      if (rs.next()) {
        prevSeq = rs.getLong(1);
        lastHash = rs.getString(2);
      }
    }
    long nextSeq = prevSeq + 1L;
    String prevHash = (lastHash == null ? GENESIS_HASH : lastHash);
    String occurredAtTs = Sql.ts(e.occurredAt());
    String entryHash = computeEntryHash(prevHash, nextSeq, e.id(), occurredAtTs,
        e.actorId(), e.action(), e.scope(), e.outcome(), e.correlationId(), e.payloadJson());
    try (PreparedStatement ps = c.prepareStatement(
        "INSERT INTO audit_events(id,occurred_at,actor_id,action,scope,outcome,correlation_id,"
            + "payload_json,seq_no,prev_hash,entry_hash) VALUES(?,?,?,?,?,?,?,?,?,?,?)")) {
      ps.setString(1, e.id());
      ps.setString(2, occurredAtTs);
      ps.setString(3, e.actorId());
      ps.setString(4, e.action());
      ps.setString(5, e.scope());
      ps.setString(6, e.outcome());
      ps.setString(7, e.correlationId());
      ps.setString(8, e.payloadJson());
      ps.setLong(9, nextSeq);
      ps.setString(10, prevHash);
      ps.setString(11, entryHash);
      ps.executeUpdate();
    }
  }

  /** Most recent events first (sequence order breaks equal-timestamp ties). */
  public List<AuditEvent> recent(int limit) throws SQLException {
    if (limit < 0) {
      throw new IllegalArgumentException("limit must be >= 0: " + limit);
    }
    if (limit == 0) {
      return List.of();
    }
    int effectiveLimit = Math.min(limit, MAX_RECENT_LIMIT);
    List<AuditEvent> out = new ArrayList<>();
    try (Connection c = db.open();
         PreparedStatement ps = c.prepareStatement(
             "SELECT * FROM audit_events ORDER BY occurred_at DESC, COALESCE(seq_no, 0) DESC, id DESC LIMIT ?")) {
      ps.setInt(1, effectiveLimit);
      try (ResultSet rs = ps.executeQuery()) {
        while (rs.next()) {
          out.add(map(rs));
        }
      }
    }
    return out;
  }

  public List<AuditEvent> findByCorrelation(String correlationId) throws SQLException {
    List<AuditEvent> out = new ArrayList<>();
    try (Connection c = db.open();
         PreparedStatement ps = c.prepareStatement(
             "SELECT * FROM audit_events WHERE correlation_id=? ORDER BY occurred_at, COALESCE(seq_no, 0), id")) {
      ps.setString(1, correlationId);
      try (ResultSet rs = ps.executeQuery()) {
        while (rs.next()) {
          out.add(map(rs));
        }
      }
    }
    return out;
  }

  /** Returns the latest chained {@code entry_hash}, or {@link #GENESIS_HASH} if no chained rows exist. */
  public String headHash() throws SQLException {
    try (Connection c = db.open();
         PreparedStatement ps = c.prepareStatement(
             "SELECT entry_hash FROM audit_events "
                 + "WHERE seq_no IS NOT NULL ORDER BY seq_no DESC LIMIT 1");
         ResultSet rs = ps.executeQuery()) {
      if (rs.next()) {
        String hash = rs.getString(1);
        return hash != null ? hash : GENESIS_HASH;
      }
      return GENESIS_HASH;
    }
  }

  /**
   * Verifies the integrity of every chained row in {@code audit_events}:
   * contiguous {@code seq_no} starting at 1, unbroken {@code prev_hash}
   * linkage from {@link #GENESIS_HASH}, and exact SHA-256 {@code entry_hash}
   * recomputation over every row column. Legacy rows written before migration
   * {@code 004} (all three chain columns NULL) are counted in
   * {@code legacyUnchainedRows}.
   */
  public ChainVerification verifyChain() throws SQLException {
    long totalRows = 0L;
    long chainedRows = 0L;
    long legacyUnchainedRows = 0L;
    long expectedSeq = 1L;
    String expectedPrevHash = GENESIS_HASH;
    String headHash = GENESIS_HASH;
    String firstBrokenId = null;
    long firstBrokenSeq = 0L;
    String firstBrokenReason = null;
    Instant maxLegacyOccurredAt = null;
    String maxLegacyId = null;

    try (Connection c = db.open();
         PreparedStatement ps = c.prepareStatement(
             "SELECT id, occurred_at, actor_id, action, scope, outcome, correlation_id, "
                 + "payload_json, seq_no, prev_hash, entry_hash "
                 + "FROM audit_events "
                 + "ORDER BY CASE WHEN seq_no IS NULL THEN 0 ELSE 1 END, seq_no ASC, occurred_at ASC, id ASC");
         ResultSet rs = ps.executeQuery()) {
      while (rs.next()) {
        totalRows++;
        String id = rs.getString("id");
        String occurredAtRaw = rs.getString("occurred_at");
        String actorId = rs.getString("actor_id");
        String action = rs.getString("action");
        String scope = rs.getString("scope");
        String outcome = rs.getString("outcome");
        String correlationId = rs.getString("correlation_id");
        String payloadJson = rs.getString("payload_json");
        long seqNo = rs.getLong("seq_no");
        boolean seqNull = rs.wasNull();
        String prevHash = rs.getString("prev_hash");
        String entryHash = rs.getString("entry_hash");

        if (seqNull) {
          if (prevHash != null || entryHash != null) {
            if (firstBrokenReason == null) {
              firstBrokenId = id;
              firstBrokenSeq = 0L;
              firstBrokenReason = "partial hash-chain metadata: seq_no is null";
            }
          } else {
            Instant legacyTs = parseInstantOrNull(occurredAtRaw);
            if (legacyTs == null) {
              if (firstBrokenReason == null) {
                firstBrokenId = id;
                firstBrokenSeq = 0L;
                firstBrokenReason = "invalid occurred_at timestamp on unchained row";
              }
            } else if (maxLegacyOccurredAt == null || legacyTs.isAfter(maxLegacyOccurredAt)) {
              maxLegacyOccurredAt = legacyTs;
              maxLegacyId = id;
            }
            legacyUnchainedRows++;
          }
          continue;
        }

        chainedRows++;
        if (entryHash != null) {
          headHash = entryHash;
        }

        Instant chainedTs = parseInstantOrNull(occurredAtRaw);
        if (chainedTs == null) {
          if (firstBrokenReason == null) {
            firstBrokenId = id;
            firstBrokenSeq = seqNo;
            firstBrokenReason = "invalid occurred_at timestamp at seq " + seqNo;
          }
        } else if (maxLegacyOccurredAt != null && !maxLegacyOccurredAt.isBefore(chainedTs)) {
          if (firstBrokenReason == null) {
            firstBrokenId = maxLegacyId;
            firstBrokenSeq = 0L;
            firstBrokenReason = "unchained row occurred at or after hash-chain start";
          }
        }

        if (seqNo != expectedSeq) {
          if (firstBrokenReason == null) {
            firstBrokenId = id;
            firstBrokenSeq = seqNo;
            firstBrokenReason = seqNo > expectedSeq
                ? "sequence gap: expected seq " + expectedSeq + " but found seq " + seqNo
                : "duplicate or out-of-order seq_no: expected " + expectedSeq + " but found " + seqNo;
          }
        } else if (prevHash == null || entryHash == null) {
          if (firstBrokenReason == null) {
            firstBrokenId = id;
            firstBrokenSeq = seqNo;
            firstBrokenReason = "missing prev_hash or entry_hash at seq " + seqNo;
          }
        } else if (!expectedPrevHash.equals(prevHash)) {
          if (firstBrokenReason == null) {
            firstBrokenId = id;
            firstBrokenSeq = seqNo;
            firstBrokenReason = "prev_hash mismatch at seq " + seqNo;
          }
        } else {
          String recomputed = computeEntryHash(prevHash, seqNo, id, occurredAtRaw,
              actorId, action, scope, outcome, correlationId, payloadJson);
          if (!recomputed.equals(entryHash)) {
            if (firstBrokenReason == null) {
              firstBrokenId = id;
              firstBrokenSeq = seqNo;
              firstBrokenReason = "entry_hash mismatch at seq " + seqNo;
            }
          }
        }

        expectedSeq = seqNo + 1L;
        if (entryHash != null) {
          expectedPrevHash = entryHash;
        }
      }
    }

    return new ChainVerification(firstBrokenReason == null, totalRows, chainedRows,
        legacyUnchainedRows, headHash, firstBrokenId, firstBrokenSeq, firstBrokenReason);
  }

  private static Instant parseInstantOrNull(String raw) {
    if (raw == null || raw.isBlank()) {
      return null;
    }
    try {
      return Instant.parse(raw);
    } catch (DateTimeParseException e) {
      return null;
    }
  }

  /**
   * Unambiguous length-prefixed SHA-256 hash over every audit row field:
   * {@code null} encodes as {@code null;} while any non-null string encodes as
   * {@code <charLength>:<value>;}, preventing delimiter collisions ({@code |},
   * {@code :}, {@code ;}) and distinguishing {@code null} from {@code ""}.
   */
  static String computeEntryHash(String prevHash, long seqNo, String id,
                                 String occurredAtTs, String actorId, String action,
                                 String scope, String outcome, String correlationId,
                                 String payloadJson) {
    StringBuilder sb = new StringBuilder(256);
    appendField(sb, prevHash);
    sb.append(seqNo).append(';');
    appendField(sb, id);
    appendField(sb, occurredAtTs);
    appendField(sb, actorId);
    appendField(sb, action);
    appendField(sb, scope);
    appendField(sb, outcome);
    appendField(sb, correlationId);
    appendField(sb, payloadJson);
    return sha256Hex(sb.toString());
  }

  private static void appendField(StringBuilder sb, String value) {
    if (value == null) {
      sb.append("null;");
    } else {
      sb.append(value.length()).append(':').append(value).append(';');
    }
  }

  private static String sha256Hex(String text) {
    try {
      MessageDigest md = MessageDigest.getInstance("SHA-256");
      return HexFormat.of().formatHex(md.digest(text.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 unavailable", e);
    }
  }

  private static AuditEvent map(ResultSet rs) throws SQLException {
    return new AuditEvent(rs.getString("id"), Sql.instant(rs, "occurred_at"),
        rs.getString("actor_id"), rs.getString("action"), rs.getString("scope"),
        rs.getString("outcome"), rs.getString("correlation_id"), rs.getString("payload_json"));
  }
}
