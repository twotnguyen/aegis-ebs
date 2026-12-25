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

  public static void main(String[] args) throws Exception {
    int code = run(args, System.out, System.err);
    if (code != 0) System.exit(code);
  }

  static int run(String[] args, PrintStream out, PrintStream err) throws Exception {
    String host = "127.0.0.1";
    int port = 9449;
    Path truststore = null;
    String trustpass = "aegis-demo";
    Path outFile = null;
    boolean verifyHostname = true;

    try {
      for (int i = 0; i < args.length; i++) {
        switch (args[i]) {
          case "--host" -> host = requireArg(args, ++i, "--host");
          case "--port" -> port = Integer.parseInt(requireArg(args, ++i, "--port"));
          case "--truststore" -> truststore = Path.of(requireArg(args, ++i, "--truststore"));
          case "--trustpass" -> trustpass = requireArg(args, ++i, "--trustpass");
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

    SSLContext ssl = TlsGateway.clientContext(truststore, trustpass, null, null);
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

  private static String requireArg(String[] args, int idx, String flag) {
    if (idx >= args.length) throw new IllegalArgumentException("missing value for " + flag);
    return args[idx];
  }
}
