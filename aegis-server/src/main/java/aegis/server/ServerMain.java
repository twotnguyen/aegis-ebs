package aegis.server;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;

/**
 * CLI entry point.
 *
 * <pre>
 * scripts/gen-server-cert.sh                       # once: self-signed identity
 * mvn -q -DskipTests package
 * java -cp aegis-server/target/classes:$(cat cp.txt) aegis.server.ServerMain \
 *     --db aegis.db --keystore certs/aegis-server.p12 --storepass aegis-demo
 * </pre>
 *
 * Options: --db --keystore --storepass --tls-port --ws-port --building
 *          --devices-per-zone --no-seed --heartbeat-ms --retry-base-ms
 *          --multicast-group --multicast-port --multicast-if --no-multicast
 *          --discovery-port --no-discovery --advertise-host --rmi-port --no-rmi
 *          --http-port --no-http --lan-status (status feed + HTTP API reachable from the LAN)
 */
public final class ServerMain {

  public static void main(String[] args) throws Exception {
    Path db = Path.of("aegis.db");
    Path keystore = Path.of("certs/aegis-server.p12");
    String storepass = "aegis-demo";
    ServerConfig.Builder builder = null;
    int tlsPort = 9443;
    int wsPort = 9444;
    String building = "AEGIS-BLD-A";
    int devicesPerZone = 12;
    boolean seed = true;
    long heartbeatMs = 10_000;
    long retryBaseMs = 3_000;
    String mcastGroup = "239.10.10.10";
    int mcastPort = 9998;
    String mcastIf = null;
    int discoveryPort = 9999;
    String advertiseHost = null;
    int rmiPort = 9446;
    int httpPort = 9447;
    int bridgePort = 9445;
    String bridgeOrigins = System.getenv("WEB_BRIDGE_ORIGINS");
    boolean lanStatus = false;

    for (int i = 0; i < args.length; i++) {
      switch (args[i]) {
        case "--db" -> db = Path.of(args[++i]);
        case "--keystore" -> keystore = Path.of(args[++i]);
        case "--storepass" -> storepass = args[++i];
        case "--tls-port" -> tlsPort = Integer.parseInt(args[++i]);
        case "--ws-port" -> wsPort = Integer.parseInt(args[++i]);
        case "--building" -> building = args[++i];
        case "--devices-per-zone" -> devicesPerZone = Integer.parseInt(args[++i]);
        case "--no-seed" -> seed = false;
        case "--heartbeat-ms" -> heartbeatMs = Long.parseLong(args[++i]);
        case "--retry-base-ms" -> retryBaseMs = Long.parseLong(args[++i]);
        case "--multicast-group" -> mcastGroup = args[++i];
        case "--multicast-port" -> mcastPort = Integer.parseInt(args[++i]);
        case "--multicast-if" -> mcastIf = args[++i];
        case "--no-multicast" -> mcastGroup = null;
        case "--discovery-port" -> discoveryPort = Integer.parseInt(args[++i]);
        case "--no-discovery" -> discoveryPort = -1;
        case "--advertise-host" -> advertiseHost = args[++i];
        case "--rmi-port" -> rmiPort = Integer.parseInt(args[++i]);
        case "--no-rmi" -> rmiPort = -1;
        case "--http-port" -> httpPort = Integer.parseInt(args[++i]);
        case "--no-http" -> httpPort = -1;
        case "--bridge-port" -> bridgePort = Integer.parseInt(args[++i]);
        case "--no-bridge" -> bridgePort = -1;
        case "--bridge-origins" -> bridgeOrigins = args[++i];
        case "--lan-status" -> lanStatus = true;
        default -> {
          System.err.println("unknown option: " + args[i]);
          System.exit(2);
        }
      }
    }
    if (!Files.exists(keystore)) {
      System.err.println("keystore not found: " + keystore);
      System.err.println("generate it first: scripts/gen-server-cert.sh");
      System.exit(1);
    }

    ServerConfig config = ServerConfig.builder(db, keystore, storepass)
        .tlsPort(tlsPort).wsPort(wsPort).buildingId(building)
        .devicesPerZone(devicesPerZone).seedDemo(seed)
        .heartbeat(heartbeatMs, 3).retry(retryBaseMs, 3)
        .multicast(mcastGroup, mcastPort, mcastIf)
        .discovery(discoveryPort, advertiseHost)
        .rmi(rmiPort)
        .http(httpPort)
        .bridge(bridgePort)
        .bridgeOrigins(bridgeOrigins)
        .lanStatus(lanStatus)
        .build();

    AegisServer server = new AegisServer(config);
    CountDownLatch stop = new CountDownLatch(1);
    Runtime.getRuntime().addShutdownHook(new Thread(() -> {
      server.close();
      stop.countDown();
    }, "aegis-shutdown"));
    server.start();

    System.out.println("AEGIS EBS server ready");
    System.out.println("  EBSP/2.0 TLS : localhost:" + server.tlsPort());
    System.out.println("  status feed  : ws://localhost:" + server.wsPort() + "/ (status/1)");
    System.out.println("  database     : " + db.toAbsolutePath());
    System.out.println("  multicast    : " + (mcastGroup == null ? "off"
        : mcastGroup + ":" + mcastPort + " (ALERT_HINT, ttl=1)"));
    System.out.println("  discovery    : " + (server.discoveryPort() < 0 ? "off"
        : "udp :" + server.discoveryPort()));
    System.out.println("  http api     : " + (server.httpPort() < 0 ? "off"
        : "http://localhost:" + server.httpPort() + "/cap/active · /metrics · /healthz"));
    System.out.println("  web bridge   : " + (server.bridgePort() < 0 ? "off"
        : "http://127.0.0.1:" + server.bridgePort() + " (Java -> loopback TLS :" + server.tlsPort() + ")"));
    System.out.println("  rmi stats    : " + (server.rmiPort() < 0 ? "off"
        : "rmi://127.0.0.1:" + server.rmiPort() + "/" + EbsStatsService.NAME + " (read-only)"));
    if (seed) {
      System.out.println("  demo operators: admin/admin-demo-secret (SYSTEM_ADMIN),");
      System.out.println("    secops/secops-demo-secret (building), floor7/floor7-demo-secret (floor 7)");
      System.out.println("  demo devices: DEV-A-F01-A-01.. (credential device-demo-secret)");
    }
    stop.await();
  }

  private ServerMain() {}
}
