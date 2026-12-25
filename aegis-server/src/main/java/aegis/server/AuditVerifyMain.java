package aegis.server;

import aegis.persistence.AuditRepo;
import aegis.persistence.Db;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Offline/online tamper-evident SHA-256 audit hash-chain verifier CLI.
 *
 * <pre>
 * java -cp ... aegis.server.AuditVerifyMain --db aegis.db
 * java -cp ... aegis.server.AuditVerifyMain --pg-url jdbc:postgresql://127.0.0.1:5432/aegis --pg-user aegis --pg-pass aegis
 * </pre>
 *
 * Exits {@code 0} when the audit hash-chain is intact, {@code 1} when tampering/gaps are detected,
 * and {@code 2} on invalid CLI arguments.
 */
public final class AuditVerifyMain {

  private AuditVerifyMain() { }

  public static void main(String[] args) throws Exception {
    int code = run(args, System.out, System.err);
    System.exit(code);
  }

  static int run(String[] args, PrintStream out, PrintStream err) throws Exception {
    Path dbPath = Path.of("aegis.db");
    String pgUrl = null;
    String pgUser = System.getenv("AEGIS_PG_USER");
    String pgPass = System.getenv("AEGIS_PG_PASS");
    boolean jsonOutput = false;

    try {
      for (int i = 0; i < args.length; i++) {
        switch (args[i]) {
          case "-h", "--help" -> {
            printUsage(out);
            return 0;
          }
          case "--db" -> dbPath = Path.of(requireArg(args, ++i, "--db"));
          case "--pg-url" -> pgUrl = requireArg(args, ++i, "--pg-url");
          case "--pg-user" -> pgUser = requireArg(args, ++i, "--pg-user");
          case "--pg-pass" -> pgPass = requireArg(args, ++i, "--pg-pass");
          case "--json" -> jsonOutput = true;
          default -> throw new IllegalArgumentException("unknown option: " + args[i]);
        }
      }
    } catch (IllegalArgumentException e) {
      err.println(e.getMessage());
      return 2;
    }

    Db db;
    if (pgUrl != null && !pgUrl.isBlank()) {
      db = Db.postgres(pgUrl, pgUser == null ? "aegis" : pgUser, pgPass == null ? "" : pgPass, 2);
    } else {
      if (!Files.exists(dbPath)) {
        err.println("database file not found: " + dbPath.toAbsolutePath());
        return 2;
      }
      db = new Db(dbPath);
    }

    try (db) {
      AuditRepo.ChainVerification v = new AuditRepo(db).verifyChain();
      if (jsonOutput) {
        ObjectNode o = Json.obj()
            .put("valid", v.valid())
            .put("totalRows", v.totalRows())
            .put("chainedRows", v.chainedRows())
            .put("legacyUnchainedRows", v.legacyUnchainedRows())
            .put("headHash", v.headHash());
        if (v.firstBrokenId() == null) o.putNull("firstBrokenId");
        else o.put("firstBrokenId", v.firstBrokenId());
        o.put("firstBrokenSeq", v.firstBrokenSeq());
        if (v.reason() == null) o.putNull("reason");
        else o.put("reason", v.reason());
        out.println(Json.write(o));
      } else {
        out.println("AEGIS EBS — Audit SHA-256 Hash-Chain Verification");
        out.println("  source       : " + (pgUrl != null && !pgUrl.isBlank() ? pgUrl : dbPath.toAbsolutePath()));
        out.println("  status       : " + (v.valid() ? "VALID (intact)" : "TAMPERED / BROKEN"));
        out.println("  total rows   : " + v.totalRows()
            + " (chained=" + v.chainedRows() + ", legacy=" + v.legacyUnchainedRows() + ")");
        out.println("  head hash    : " + v.headHash());
        if (!v.valid()) {
          out.println("  first broken : seq=" + v.firstBrokenSeq() + " id=" + v.firstBrokenId());
          out.println("  reason       : " + v.reason());
        }
      }
      return v.valid() ? 0 : 1;
    }
  }

  private static void printUsage(PrintStream out) {
    out.println("AEGIS EBS — Audit SHA-256 Hash-Chain Verifier");
    out.println("Usage: ./run verify-audit [--db <path>] [--pg-url <jdbc> --pg-user <u> --pg-pass <p>] [--json] [-h|--help]");
    out.println();
    out.println("Options:");
    out.println("  --db <path>       SQLite database path (default: aegis.db)");
    out.println("  --pg-url <url>    PostgreSQL JDBC URL (overrides --db)");
    out.println("  --pg-user <user>  PostgreSQL username (env: AEGIS_PG_USER)");
    out.println("  --pg-pass <pass>  PostgreSQL password (env: AEGIS_PG_PASS)");
    out.println("  --json            Emit machine-readable JSON output");
    out.println("  -h, --help        Print this usage message and exit 0");
    out.println();
    out.println("Exit codes: 0 = intact, 1 = tampered/broken, 2 = invalid arguments");
  }

  private static String requireArg(String[] args, int idx, String flag) {
    if (idx >= args.length) throw new IllegalArgumentException("missing value for " + flag);
    return args[idx];
  }
}
