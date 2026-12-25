package aegis.server;

import aegis.networklab.AlertArchive;
import aegis.networklab.AlertContent;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import javax.net.ssl.SSLContext;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Bài 6 TLS AlertArchive CLI client:
 * {@code java -cp ... aegis.server.AlertArchiveMain [--host 127.0.0.1] [--port 9449] [--truststore certs/aegis-truststore.p12] [--trustpass aegis-demo] [--out archive.json]}.
 * Fetches a JEP 290-filtered serialized {@code AlertContent} archive over pinned TLS.
 */
public final class AlertArchiveMain {

  private AlertArchiveMain() { }

  public static void main(String[] args) {
    try {
      int code = run(args, System.out, System.err);
      if (code != 0) System.exit(code);
    } catch (Exception e) {
      System.err.println("error: " + formatError(e));
      System.exit(1);
    }
  }

  private static String formatError(Throwable e) {
    String msg = e.getMessage();
    if (msg == null || msg.isBlank()) {
      Throwable cause = e.getCause();
      msg = (cause != null && cause.getMessage() != null && !cause.getMessage().isBlank())
          ? cause.getMessage()
          : e.getClass().getSimpleName();
    }
    return msg.replaceAll("\\s+", " ").trim();
  }

  static int run(String[] args, PrintStream out, PrintStream err) throws Exception {
    String host = "127.0.0.1";
    int port = 9449;
    Path truststore = null;
    String trustpass = "aegis-demo";
    String envClientKs = System.getenv("AEGIS_CLIENT_KEYSTORE");
    Path clientKeystore = (envClientKs != null && !envClientKs.isBlank()) ? Path.of(envClientKs) : null;
    String clientKeypass = System.getenv("AEGIS_CLIENT_KEYPASS");
    Path outFile = null;
    boolean verifyHostname = true;

    try {
      for (int i = 0; i < args.length; i++) {
        switch (args[i]) {
          case "-h", "--help" -> {
            printUsage(out);
            return 0;
          }
          case "--host" -> host = requireArg(args, ++i, "--host");
          case "--port" -> port = Integer.parseInt(requireArg(args, ++i, "--port"));
          case "--truststore" -> truststore = Path.of(requireArg(args, ++i, "--truststore"));
          case "--trustpass" -> trustpass = requireArg(args, ++i, "--trustpass");
          case "--client-keystore" -> clientKeystore = Path.of(requireArg(args, ++i, "--client-keystore"));
          case "--client-keypass" -> clientKeypass = requireArg(args, ++i, "--client-keypass");
          case "--out" -> outFile = Path.of(requireArg(args, ++i, "--out"));
          case "--no-hostname-verify" -> verifyHostname = false;
          default -> throw new IllegalArgumentException("unknown option: " + args[i]);
        }
      }
    } catch (IllegalArgumentException e) {
      err.println(e.getMessage());
      return 2;
    }
    if (truststore == null) {
      Path defaultTs = Path.of("certs/aegis-truststore.p12");
      truststore = Files.exists(defaultTs) ? defaultTs : Path.of("certs/aegis-server.p12");
    }
    if (!Files.exists(truststore)) {
      err.println("truststore not found: " + truststore);
      return 1;
    }
    if (clientKeystore != null) {
      if (!Files.exists(clientKeystore)) {
        err.println("client keystore not found: " + clientKeystore);
        return 1;
      }
      if (clientKeypass == null) {
        clientKeypass = trustpass;
      }
    }

    SSLContext ssl = TlsGateway.clientContext(truststore, trustpass, clientKeystore, clientKeypass);
    List<AlertContent> items = AlertArchive.fetchTls(ssl, host, port, 10_000, verifyHostname);

    out.println("AEGIS EBS — TLS AlertArchive (tls://" + host + ":" + port + ") · " + items.size() + " alert(s)");
    for (AlertContent a : items) {
      out.printf("  %-36s rev=%-2d %-10s %-28s %s%n",
          a.alertId(), a.revision(), a.priority(), a.issuedAt(), a.title());
    }

    if (outFile != null) {
      Path abs = outFile.toAbsolutePath();
      if (abs.getParent() != null) Files.createDirectories(abs.getParent());
      ArrayNode arr = Json.MAPPER.createArrayNode();
      for (AlertContent a : items) {
        ObjectNode node = arr.addObject();
        node.put("alertId", a.alertId());
        node.put("revision", a.revision());
        node.put("title", a.title());
        node.put("body", a.body());
        node.put("priority", a.priority());
        node.put("issuedAt", a.issuedAt());
      }
      String pretty = Json.MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(arr) + "\n";
      Files.writeString(abs, pretty, StandardCharsets.UTF_8);
      out.println("  saved JSON archive to " + abs);
    }
    return 0;
  }

  private static void printUsage(PrintStream out) {
    out.println("AEGIS EBS — TLS AlertArchive Client (Bài 6 JEP 290 Serialized Archive)");
    out.println("Usage: ./run archive [--host 127.0.0.1] [--port 9449] [--truststore <p12>] [--trustpass <pw>]");
    out.println("                     [--client-keystore <p12>] [--client-keypass <pw>] [--out <file.json>] [-h|--help]");
    out.println();
    out.println("Options:");
    out.println("  --host <host>             Archive server host (default: 127.0.0.1)");
    out.println("  --port <port>             Archive TLS port (default: 9449)");
    out.println("  --truststore <path>       PKCS12/JKS truststore (default: certs/aegis-truststore.p12)");
    out.println("  --trustpass <pass>        Truststore password (default: aegis-demo)");
    out.println("  --client-keystore <path>  Optional client PKCS12 keystore for mTLS (env: AEGIS_CLIENT_KEYSTORE)");
    out.println("  --client-keypass <pass>   Client keystore password (env: AEGIS_CLIENT_KEYPASS)");
    out.println("  --out <path>              Save fetched archive as pretty JSON");
    out.println("  --no-hostname-verify      Disable HTTPS SAN verification (pinned lab cert only)");
    out.println("  -h, --help                Print this usage message and exit 0");
  }

  private static String requireArg(String[] args, int idx, String flag) {
    if (idx >= args.length) throw new IllegalArgumentException("missing value for " + flag);
    return args[idx];
  }
}
