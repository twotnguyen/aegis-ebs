package aegis.persistence;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Applies the bundled schema migrations in order for the active {@link DbDialect}:
 * 001 base (12 tables), 002 showcase expansion (14 tables) = 26 tables,
 * 003 audit append-only triggers, and 004 SHA-256 audit hash-chain columns/index.
 *
 * <p>Each script runs inside a single write transaction. Applied migrations are
 * detected via sentinel schema objects (tables, triggers, indexes) so no extra
 * bookkeeping table is added to the 26-table schema.
 */
public final class MigrationRunner {
  private static final long PG_MIGRATION_ADVISORY_LOCK_KEY = 728_194_021L;
  private static final Pattern SQLITE_TRIGGER_BEGIN =
      Pattern.compile("(?s)^CREATE\\s+TRIGGER\\b.*\\bBEGIN\\b.*");

  private enum SentinelKind {
    TABLE,
    TRIGGER,
    INDEX
  }

  private record Migration(String resource, SentinelKind kind, String sentinel) {}

  private static final List<Migration> SQLITE_MIGRATIONS = List.of(
      new Migration("db/001_base_schema.sql", SentinelKind.TABLE, "buildings"),
      new Migration("db/002_showcase_expansion.sql", SentinelKind.TABLE, "demo_scenarios"),
      new Migration("db/003_audit_append_only.sql", SentinelKind.TRIGGER, "audit_events_no_delete"),
      new Migration("db/004_audit_hash_chain.sql", SentinelKind.INDEX, "idx_audit_events_seq_no")
  );

  private static final List<Migration> PG_MIGRATIONS = List.of(
      new Migration("db/pg/001_base_schema.sql", SentinelKind.TABLE, "buildings"),
      new Migration("db/pg/002_showcase_expansion.sql", SentinelKind.TABLE, "demo_scenarios"),
      new Migration("db/pg/003_audit_append_only.sql", SentinelKind.TRIGGER, "audit_events_no_modify"),
      new Migration("db/pg/004_audit_hash_chain.sql", SentinelKind.INDEX, "idx_audit_events_seq_no")
  );

  private final Db db;

  public MigrationRunner(Db db) {
    this.db = Objects.requireNonNull(db, "db");
  }

  /**
   * Applies pending migrations for {@link Db#dialect()}.
   *
   * @return resource names applied by this call, in order (empty if up to date)
   */
  public List<String> migrate() throws SQLException {
    List<Migration> migrations = db.isPostgres() ? PG_MIGRATIONS : SQLITE_MIGRATIONS;
    List<String> applied = new ArrayList<>();
    try (Connection c = db.open()) {
      for (Migration migration : migrations) {
        if (isApplied(c, migration)) {
          continue;
        }
        String sql = readResource(migration.resource());
        try (Statement s = c.createStatement()) {
          db.beginWrite(c);
          try {
            if (db.isPostgres()) {
              try (ResultSet rs = s.executeQuery(
                  "SELECT pg_advisory_xact_lock(" + PG_MIGRATION_ADVISORY_LOCK_KEY + ")")) {
                rs.next();
              }
            }
            // Re-check inside the serialized write transaction so concurrent
            // first-openers never re-run non-idempotent DDL (e.g. SQLite ALTER TABLE).
            if (isApplied(c, migration)) {
              s.execute("COMMIT");
              continue;
            }
            for (String statement : splitStatements(sql)) {
              s.execute(statement);
            }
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
        applied.add(migration.resource());
      }
    }
    return applied;
  }

  private boolean isApplied(Connection c, Migration migration) throws SQLException {
    if (!db.isPostgres()) {
      try (PreparedStatement ps = c.prepareStatement(
          "SELECT 1 FROM sqlite_master WHERE name=?")) {
        ps.setString(1, migration.sentinel());
        try (ResultSet rs = ps.executeQuery()) {
          return rs.next();
        }
      }
    }
    String query = switch (migration.kind()) {
      case TABLE -> "SELECT 1 FROM information_schema.tables "
          + "WHERE table_schema = current_schema() AND table_name = ?";
      case TRIGGER -> "SELECT 1 FROM pg_trigger t "
          + "JOIN pg_class cl ON cl.oid = t.tgrelid "
          + "JOIN pg_namespace n ON n.oid = cl.relnamespace "
          + "WHERE n.nspname = current_schema() AND t.tgname = ? AND NOT t.tgisinternal";
      case INDEX -> "SELECT 1 FROM pg_indexes "
          + "WHERE schemaname = current_schema() AND indexname = ?";
    };
    try (PreparedStatement ps = c.prepareStatement(query)) {
      ps.setString(1, migration.sentinel());
      try (ResultSet rs = ps.executeQuery()) {
        return rs.next();
      }
    }
  }

  private static String readResource(String resource) {
    try (InputStream in = MigrationRunner.class.getClassLoader().getResourceAsStream(resource)) {
      if (in == null) {
        throw new IllegalStateException("Migration resource missing from classpath: " + resource);
      }
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new IllegalStateException("Cannot read migration resource: " + resource, e);
    }
  }

  /**
   * Splits a SQL script on ';' while respecting single-quoted strings,
   * PostgreSQL dollar-quoted blocks ({@code $$...$$} and {@code $tag$...$tag$}),
   * line comments ({@code --}), block comments ({@code /* ... *\/}), and SQLite
   * {@code CREATE TRIGGER ... BEGIN ...; END;} bodies.
   */
  static List<String> splitStatements(String script) {
    List<String> statements = new ArrayList<>();
    StringBuilder current = new StringBuilder();
    boolean inString = false;
    boolean inLineComment = false;
    boolean inBlockComment = false;
    String dollarTag = null;
    int len = script.length();
    for (int i = 0; i < len; i++) {
      char ch = script.charAt(i);
      if (inLineComment) {
        if (ch == '\n') {
          inLineComment = false;
          current.append(ch);
        }
        continue;
      }
      if (inBlockComment) {
        if (ch == '*' && i + 1 < len && script.charAt(i + 1) == '/') {
          inBlockComment = false;
          i++;
        }
        continue;
      }
      if (dollarTag != null) {
        if (script.startsWith(dollarTag, i)) {
          current.append(dollarTag);
          i += dollarTag.length() - 1;
          dollarTag = null;
        } else {
          current.append(ch);
        }
        continue;
      }
      if (inString) {
        current.append(ch);
        if (ch == '\'') {
          if (i + 1 < len && script.charAt(i + 1) == '\'') {
            current.append('\''); // escaped quote
            i++;
          } else {
            inString = false;
          }
        }
        continue;
      }
      if (ch == '-' && i + 1 < len && script.charAt(i + 1) == '-') {
        inLineComment = true;
        i++;
        continue;
      }
      if (ch == '/' && i + 1 < len && script.charAt(i + 1) == '*') {
        inBlockComment = true;
        i++;
        continue;
      }
      if (ch == '\'') {
        inString = true;
        current.append(ch);
        continue;
      }
      if (ch == '$') {
        String tag = matchDollarTag(script, i);
        if (tag != null) {
          dollarTag = tag;
          current.append(tag);
          i += tag.length() - 1;
          continue;
        }
      }
      if (ch == ';' && !insideSqliteTriggerBody(current)) {
        addIfNotBlank(statements, current);
        continue;
      }
      current.append(ch);
    }
    addIfNotBlank(statements, current);
    return statements;
  }

  private static String matchDollarTag(String script, int start) {
    int len = script.length();
    if (start + 1 >= len || script.charAt(start) != '$') {
      return null;
    }
    if (script.charAt(start + 1) == '$') {
      return "$$";
    }
    char first = script.charAt(start + 1);
    if (!Character.isLetter(first) && first != '_') {
      return null;
    }
    for (int j = start + 2; j < len; j++) {
      char c = script.charAt(j);
      if (c == '$') {
        return script.substring(start, j + 1);
      }
      if (!Character.isLetterOrDigit(c) && c != '_') {
        return null;
      }
    }
    return null;
  }

  /** The semicolon after a SQLite trigger's inner statement does not end CREATE TRIGGER. */
  private static boolean insideSqliteTriggerBody(StringBuilder statement) {
    String text = statement.toString().trim().toUpperCase(Locale.ROOT);
    return text.startsWith("CREATE TRIGGER")
        && SQLITE_TRIGGER_BEGIN.matcher(text).matches()
        && !text.endsWith("END");
  }

  private static void addIfNotBlank(List<String> statements, StringBuilder current) {
    String statement = current.toString().trim();
    current.setLength(0);
    if (!statement.isEmpty()) {
      statements.add(statement);
    }
  }
}
