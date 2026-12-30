package aegis.server;

import javax.net.ssl.SSLContext;
import java.io.ObjectInputFilter;
import java.io.ObjectOutput;
import java.io.PrintStream;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.rmi.registry.LocateRegistry;
import java.rmi.server.RemoteObjectInvocationHandler;
import java.rmi.server.RemoteRef;
import java.util.List;

/**
 * Bài 9 TLS RMI client:
 * {@code java -cp ... aegis.server.RmiStatsMain [--port 9446] [--audit 10] [--truststore certs/aegis-truststore.p12] [--trustpass aegis-demo] [--client-keystore certs/client.p12] [--client-keypass aegis-demo] [--token <secret>]}.
 * Connects over pinned loopback TLS (with optional mTLS client keystore), installs a strict
 * JEP 290 serial filter, and prints read-only server stats.
 */
public final class RmiStatsMain {

  /** RMI replies are Java-deserialized: accept only the stats records, TLS client factory, and minimal JDK RMI/collection types. */
  static final String FILTER = "maxdepth=20;maxrefs=100000;maxbytes=4194304;"
      // the stub is a JDK dynamic proxy (jdk.proxyN.$ProxyM); its interfaces are filtered separately
      + "aegis.server.EbsStatsService;aegis.server.EbsStatsService$*;"
      + "aegis.server.TlsRmiClientSocketFactory;jdk.proxy*;"
      + "java.util.ArrayList;java.util.LinkedHashMap;java.util.HashMap;java.util.Map$Entry;"
      + "java.util.Collections$*;java.util.ImmutableCollections$*;"
      + "java.lang.**;java.rmi.**;java.io.*;!*";

  private RmiStatsMain() { }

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
    int port = 9446;
    int auditRows = 10;
    Path truststore = null;
    String trustpass = "aegis-demo";
    String envClientKs = System.getenv("AEGIS_CLIENT_KEYSTORE");
    Path clientKeystore = (envClientKs != null && !envClientKs.isBlank()) ? Path.of(envClientKs) : null;
    String clientKeypass = System.getenv("AEGIS_CLIENT_KEYPASS");
    String token = System.getenv("AEGIS_RMI_TOKEN");
    try {
      for (int i = 0; i < args.length; i++) {
        switch (args[i]) {
          case "-h", "--help" -> {
            printUsage(out);
            return 0;
          }
          case "--port" -> port = Integer.parseInt(requireArg(args, ++i, "--port"));
          case "--audit" -> auditRows = Integer.parseInt(requireArg(args, ++i, "--audit"));
          case "--truststore" -> truststore = Path.of(requireArg(args, ++i, "--truststore"));
          case "--trustpass" -> trustpass = requireArg(args, ++i, "--trustpass");
          case "--client-keystore" -> clientKeystore = Path.of(requireArg(args, ++i, "--client-keystore"));
          case "--client-keypass" -> clientKeypass = requireArg(args, ++i, "--client-keypass");
          case "--token" -> token = requireArg(args, ++i, "--token");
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

    SSLContext clientSsl = TlsGateway.clientContext(truststore, trustpass, clientKeystore, clientKeypass);
    TlsRmiClientSocketFactory.setClientContext(clientSsl);
    ObjectInputFilter.Config.setSerialFilter(ObjectInputFilter.Config.createFilter(FILTER));

    EbsStatsService stats = (EbsStatsService) LocateRegistry
        .getRegistry("127.0.0.1", port, new TlsRmiClientSocketFactory())
        .lookup(EbsStatsService.NAME);
    if (!isVerifiedTlsLoopbackStub(stats)) {
      err.println("refusing unverified RMI stub (must be loopback TLS)");
      return 1;
    }

    EbsStatsService.Overview o = stats.overview(token);
    out.println("AEGIS EBS — TLS RMI stats (rmi+tls://127.0.0.1:" + port + "/" + EbsStatsService.NAME + ")");
    out.printf("  building %s | devices online %d | sessions %d | active alerts %d | multicast hints %d%n",
        o.buildingId(), o.onlineDevices(), o.openSessions(), o.activeAlerts(), o.multicastHintsSent());

    List<EbsStatsService.AlertRow> alerts = stats.activeAlerts(token);
    out.println("\nActive alerts:");
    if (alerts.isEmpty()) out.println("  (none)");
    for (EbsStatsService.AlertRow a : alerts) {
      out.printf("  %-36s %-10s %-12s %s%n", a.alertId(), a.priority(), a.category(), a.states());
    }

    out.println("\nRecent audit:");
    for (EbsStatsService.AuditRow r : stats.recentAudit(auditRows, token)) {
      out.printf("  %-30s %-26s %-8s %s%n", r.occurredAt(), r.action(), r.outcome(), r.actorId());
    }
    return 0;
  }

  private static void printUsage(PrintStream out) {
    out.println("AEGIS EBS — Read-Only TLS RMI Stats Client (Bài 9)");
    out.println("Usage: ./run rmi [--port 9446] [--audit 10] [--truststore <p12>] [--trustpass <pw>]");
    out.println("                 [--client-keystore <p12>] [--client-keypass <pw>] [--token <secret>] [-h|--help]");
    out.println();
    out.println("Options:");
    out.println("  --port <port>             Loopback TLS RMI port (default: 9446)");
    out.println("  --audit <rows>            Recent audit rows to display (default: 10)");
    out.println("  --truststore <path>       PKCS12/JKS truststore (default: certs/aegis-truststore.p12)");
    out.println("  --trustpass <pass>        Truststore password (default: aegis-demo)");
    out.println("  --client-keystore <path>  Optional client PKCS12 keystore for mTLS (env: AEGIS_CLIENT_KEYSTORE)");
    out.println("  --client-keypass <pass>   Client keystore password (env: AEGIS_CLIENT_KEYPASS)");
    out.println("  --token <secret>          Optional RMI bearer token (env: AEGIS_RMI_TOKEN)");
    out.println("  -h, --help                Print this usage message and exit 0");
  }

  /**
   * Verifies that a looked-up {@link EbsStatsService} stub uses {@link TlsRmiClientSocketFactory}
   * targeting a loopback endpoint before sending any bearer token over the stub.
   */
  static boolean isVerifiedTlsLoopbackStub(EbsStatsService stub) {
    if (stub == null || !Proxy.isProxyClass(stub.getClass())) return false;
    InvocationHandler handler = Proxy.getInvocationHandler(stub);
    if (!(handler instanceof RemoteObjectInvocationHandler roih)) return false;
    RemoteRef ref = roih.getRef();
    if (ref == null || !"UnicastRef2".equals(ref.getRefClass(null))) return false;
    try {
      StubRefInspector inspector = new StubRefInspector();
      ref.writeExternal(inspector);
      if (inspector.host == null || !isLoopbackHost(inspector.host)) return false;
      return inspector.csf instanceof TlsRmiClientSocketFactory;
    } catch (Exception e) {
      return false;
    }
  }

  private static boolean isLoopbackHost(String host) {
    String h = host.trim();
    return "127.0.0.1".equals(h) || "localhost".equalsIgnoreCase(h)
        || "::1".equals(h) || "[::1]".equals(h);
  }

  private static final class StubRefInspector implements ObjectOutput {
    String host;
    Object csf;

    @Override public void writeUTF(String s) { if (host == null) host = s; }
    @Override public void writeObject(Object obj) { if (csf == null) csf = obj; }
    @Override public void write(int b) { }
    @Override public void write(byte[] b) { }
    @Override public void write(byte[] b, int off, int len) { }
    @Override public void writeBoolean(boolean v) { }
    @Override public void writeByte(int v) { }
    @Override public void writeShort(int v) { }
    @Override public void writeChar(int v) { }
    @Override public void writeInt(int v) { }
    @Override public void writeLong(long v) { }
    @Override public void writeFloat(float v) { }
    @Override public void writeDouble(double v) { }
    @Override public void writeBytes(String s) { }
    @Override public void writeChars(String s) { }
    @Override public void flush() { }
    @Override public void close() { }
  }

  private static String requireArg(String[] args, int idx, String flag) {
    if (idx >= args.length) throw new IllegalArgumentException("missing value for " + flag);
    return args[idx];
  }
}
