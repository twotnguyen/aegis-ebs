package aegis.server;

import aegis.persistence.DbDialect;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;

/**
 * CLI entry point.
 *
 * <pre>
 * scripts/gen-server-cert.sh                       # once: Internal Root CA + server cert
 * mvn -q -DskipTests package
 * java -cp aegis-server/target/classes:$(cat cp.txt) aegis.server.ServerMain \
 *     --db aegis.db --keystore certs/aegis-server.p12 --storepass aegis-demo
 * </pre>
 *
 * Options: --db --keystore --storepass --tls-port --ws-port --building
 *          --devices-per-zone --no-seed --heartbeat-ms --retry-base-ms
 *          --multicast-group --multicast-port --multicast-if --no-multicast
 *          --discovery-port --no-discovery --advertise-host --rmi-port --no-rmi
 *          --rmi-token --http-port --no-http --bridge-port --no-bridge
 *          --bridge-origins --lan-status --archive-port --no-archive
 *          --db-type --pg-url --pg-user --pg-pass --pg-pool-size
 *          --ha-role --ha-port --ha-primary --ha-secret --ha-failover-ms
 *          --ws-tls --require-mtls --truststore --trustpass
 *          --fanout-workers --operator-ttl-ms --unique-device-secrets
 *          --offsite-config
 */
public final class ServerMain {

  public static void main(String[] args) throws Exception {
    ServerConfig config;
    try {
      config = parseArgs(args);
    } catch (IllegalArgumentException e) {
      System.err.println(e.getMessage());
      System.exit(2);
      return;
    }
    if (!Files.exists(config.keystore())) {
      System.err.println("keystore not found: " + config.keystore());
      System.err.println("generate it first: scripts/gen-server-cert.sh");
      System.exit(1);
    }

    AegisServer server = new AegisServer(config);
    CountDownLatch stop = new CountDownLatch(1);
    Runtime.getRuntime().addShutdownHook(new Thread(() -> {
      server.close();
      stop.countDown();
    }, "aegis-shutdown"));
    server.start();

    System.out.println("AEGIS EBS server ready (" + server.haRole() + ")");
    if (server.haRole() == HaRole.STANDBY) {
      System.out.println("  HA standby   : replicating from "
          + config.haPrimaryHost() + ":" + config.haPrimaryPort()
          + " (failover=" + config.haFailoverMs() + "ms)");
      System.out.println("  database     : " + (config.dbDialect() == DbDialect.POSTGRESQL
          ? "PostgreSQL (" + config.pgUrl() + ", pool=" + config.pgPoolSize() + ")"
          : config.dbFile().toAbsolutePath()));
      if (server.httpPort() >= 0) {
        System.out.println("  http health  : http://localhost:" + server.httpPort() + "/healthz");
      }
    } else {
      System.out.println("  EBSP/2.0 TLS : localhost:" + server.tlsPort()
          + (config.requireMtls() ? " (mTLS REQUIRED)" : ""));
      System.out.println("  status feed  : " + (config.wsTls() ? "wss" : "ws")
          + "://localhost:" + server.wsPort() + "/ (status/1)");
      System.out.println("  database     : " + (config.dbDialect() == DbDialect.POSTGRESQL
          ? "PostgreSQL (" + config.pgUrl() + ", pool=" + config.pgPoolSize() + ")"
          : config.dbFile().toAbsolutePath()));
      System.out.println("  fanout       : " + config.fanoutWorkers() + " sharded worker(s)");
      System.out.println("  sensor policy: " + config.sensorPolicy().mode()
          + " (countdown=" + config.sensorPolicy().countdownSec() + "s, fire="
          + config.sensorPolicy().fireScope() + ", gas=" + config.sensorPolicy().gasScope() + ")");
      System.out.println("  multicast    : " + (config.multicastGroup() == null ? "off"
          : config.multicastGroup() + ":" + config.multicastPort() + " (ALERT_HINT, ttl=1)"));
      System.out.println("  discovery    : " + (server.discoveryPort() < 0 ? "off"
          : "udp :" + server.discoveryPort()));
      String httpScheme = server.isHttpApiTls() ? "https" : "http";
      System.out.println("  http api     : " + (server.httpPort() < 0 ? "off"
          : httpScheme + "://localhost:" + server.httpPort() + "/cap/active · /metrics · /healthz"));
      String bridgeHost = server.isWebBridgeLoopbackOnly() ? "127.0.0.1" : AegisServer.detectLanAddress();
      String bridgeScheme = server.isWebBridgeTls() ? "https" : "http";
      System.out.println("  web bridge   : " + (server.bridgePort() < 0 ? "off"
          : bridgeScheme + "://" + bridgeHost + ":" + server.bridgePort()
              + "/client (Java -> loopback TLS :" + server.tlsPort() + ")"));
      System.out.println("  rmi stats    : " + (server.rmiPort() < 0 ? "off"
          : "rmi+tls://127.0.0.1:" + server.rmiPort() + "/" + EbsStatsService.NAME + " (read-only)"));
      System.out.println("  alert archive: " + (server.archivePort() < 0 ? "off"
          : "tls://127.0.0.1:" + server.archivePort() + " (Bài 6)"));
      if (server.offsiteService() != null) {
        OffsiteConfig oc = server.offsiteService().config();
        System.out.println("  off-LAN relay: " + (oc.enabled()
            ? ("ON (" + oc.enabledChannelCount() + " channel(s), minPriority=" + oc.minPriority() + ")")
            : "standby (configure in Admin UI or AEGIS_OFFSITE_ENABLED=true)"));
      }
      if (server.haPort() >= 0) {
        System.out.println("  HA primary   : tls :" + server.haPort() + " (Active-Standby replication)");
      }
      if (config.seedDemo()) {
        System.out.println("  demo operators: admin/admin-demo-secret (SYSTEM_ADMIN),");
        System.out.println("    secops/secops-demo-secret (building), floor7/floor7-demo-secret (floor 7)");
        if (config.uniqueDeviceSecrets()) {
          System.out.println("  demo devices: unique per-device secrets written to "
              + AegisServer.deviceSecretsOutputPath(config));
        } else {
          System.out.println("  demo devices: DEV-A-F01-A-01.. (credential device-demo-secret)");
        }
      }
    }
    stop.await();
  }

  static ServerConfig parseArgs(String[] args) {
    Path db = Path.of("aegis.db");
    Path keystore = Path.of("certs/aegis-server.p12");
    String storepass = "aegis-demo";
    int tlsPort = 9443;
    int wsPort = 9444;
    String building = "AEGIS-BLD-A";
    // Clean default: 1 workstation per zone (10 floors x 4 zones A..D = 40 office workstations)
    // plus 1 dedicated wall-mounted ESP32-S3 fire/gas sensor beacon (DEV-A-F05-A-02).
    int devicesPerZone = 1;
    boolean includeHardwareBeacon = true;
    // Live mode sends alerts ONLY to currently online devices by default (realistic demo);
    // pass --target-all to also target offline registered devices.
    boolean targetOnlineOnly = true;
    boolean seed = true;
    Boolean allowDbReset = null;
    Path offsiteConfigFile = null;
    long heartbeatMs = 10_000;
    long retryBaseMs = 3_000;
    String mcastGroup = "239.10.10.10";
    int mcastPort = 9998;
    String mcastIf = null;
    int discoveryPort = 9999;
    String advertiseHost = null;
    int rmiPort = 9446;
    String rmiToken = System.getenv("AEGIS_RMI_TOKEN");
    int httpPort = 9447;
    int bridgePort = 9445;
    String bridgeOrigins = System.getenv("WEB_BRIDGE_ORIGINS");
    boolean lanStatus = false;
    int archivePort = 9449;
    DbDialect dbDialect = DbDialect.SQLITE;
    String pgUrl = System.getenv("AEGIS_PG_URL");
    String pgUser = System.getenv("AEGIS_PG_USER");
    String pgPass = System.getenv("AEGIS_PG_PASS");
    int pgPoolSize = 16;
    HaRole haRole = HaRole.STANDALONE;
    Integer explicitHaPort = null;
    String haPrimaryHost = null;
    int haPrimaryPort = 9448;
    String haSecret = System.getenv("AEGIS_HA_SECRET");
    long haFailoverMs = 4000L;
    boolean wsTls = false;
    boolean requireMtls = false;
    Path truststore = null;
    String trustpass = null;
    int fanoutWorkers = 4;
    long operatorTtlMs = 28_800_000L;
    boolean uniqueDeviceSecrets = false;
    // Live CLI defaults to COUNTDOWN 10s (Positive Alarm Sequence: blocks false alarms while auto-alerting unattended fires)
    SensorAutoEscalator.Mode sensorMode = SensorAutoEscalator.Mode.COUNTDOWN;
    int sensorCountdownSec = 10;
    int sensorCooldownSec = 60;
    SensorAutoEscalator.ScopeMode sensorFireScope = SensorAutoEscalator.ScopeMode.BUILDING;
    SensorAutoEscalator.ScopeMode sensorGasScope = SensorAutoEscalator.ScopeMode.FLOOR;

    for (int i = 0; i < args.length; i++) {
      switch (args[i]) {
        case "--db" -> db = Path.of(requireArg(args, ++i, "--db"));
        case "--keystore" -> keystore = Path.of(requireArg(args, ++i, "--keystore"));
        case "--storepass" -> storepass = requireArg(args, ++i, "--storepass");
        case "--tls-port" -> tlsPort = Integer.parseInt(requireArg(args, ++i, "--tls-port"));
        case "--ws-port" -> wsPort = Integer.parseInt(requireArg(args, ++i, "--ws-port"));
        case "--building" -> building = requireArg(args, ++i, "--building");
        case "--devices-per-zone" -> devicesPerZone = Integer.parseInt(requireArg(args, ++i, "--devices-per-zone"));
        case "--no-hw-beacon" -> includeHardwareBeacon = false;
        case "--hw-beacon" -> includeHardwareBeacon = true;
        case "--no-seed" -> seed = false;
        case "--heartbeat-ms" -> heartbeatMs = Long.parseLong(requireArg(args, ++i, "--heartbeat-ms"));
        case "--retry-base-ms" -> retryBaseMs = Long.parseLong(requireArg(args, ++i, "--retry-base-ms"));
        case "--multicast-group" -> mcastGroup = requireArg(args, ++i, "--multicast-group");
        case "--multicast-port" -> mcastPort = Integer.parseInt(requireArg(args, ++i, "--multicast-port"));
        case "--multicast-if" -> mcastIf = requireArg(args, ++i, "--multicast-if");
        case "--no-multicast" -> mcastGroup = null;
        case "--discovery-port" -> discoveryPort = Integer.parseInt(requireArg(args, ++i, "--discovery-port"));
        case "--no-discovery" -> discoveryPort = -1;
        case "--advertise-host" -> advertiseHost = requireArg(args, ++i, "--advertise-host");
        case "--rmi-port" -> rmiPort = Integer.parseInt(requireArg(args, ++i, "--rmi-port"));
        case "--no-rmi" -> rmiPort = -1;
        case "--rmi-token" -> rmiToken = requireArg(args, ++i, "--rmi-token");
        case "--http-port" -> httpPort = Integer.parseInt(requireArg(args, ++i, "--http-port"));
        case "--no-http" -> httpPort = -1;
        case "--bridge-port" -> bridgePort = Integer.parseInt(requireArg(args, ++i, "--bridge-port"));
        case "--no-bridge" -> bridgePort = -1;
        case "--bridge-origins" -> bridgeOrigins = requireArg(args, ++i, "--bridge-origins");
        case "--lan-status" -> lanStatus = true;
        case "--archive-port" -> archivePort = Integer.parseInt(requireArg(args, ++i, "--archive-port"));
        case "--no-archive" -> archivePort = -1;
        case "--db-type" -> {
          String raw = requireArg(args, ++i, "--db-type").trim().toLowerCase(Locale.ROOT);
          dbDialect = switch (raw) {
            case "sqlite" -> DbDialect.SQLITE;
            case "postgres", "postgresql", "pg" -> DbDialect.POSTGRESQL;
            default -> throw new IllegalArgumentException("unknown --db-type: " + raw);
          };
        }
        case "--pg-url" -> pgUrl = requireArg(args, ++i, "--pg-url");
        case "--pg-user" -> pgUser = requireArg(args, ++i, "--pg-user");
        case "--pg-pass" -> pgPass = requireArg(args, ++i, "--pg-pass");
        case "--pg-pool-size" -> pgPoolSize = Integer.parseInt(requireArg(args, ++i, "--pg-pool-size"));
        case "--ha-role" -> {
          String raw = requireArg(args, ++i, "--ha-role").trim().toUpperCase(Locale.ROOT);
          haRole = switch (raw) {
            case "STANDALONE" -> HaRole.STANDALONE;
            case "PRIMARY" -> HaRole.PRIMARY;
            case "STANDBY" -> HaRole.STANDBY;
            default -> throw new IllegalArgumentException("unknown --ha-role: " + raw);
          };
        }
        case "--ha-port" -> explicitHaPort = Integer.parseInt(requireArg(args, ++i, "--ha-port"));
        case "--ha-primary" -> {
          String raw = requireArg(args, ++i, "--ha-primary").trim();
          int colon = raw.lastIndexOf(':');
          if (colon > 0 && raw.indexOf(']') < colon) {
            haPrimaryHost = raw.substring(0, colon);
            if (haPrimaryHost.startsWith("[") && haPrimaryHost.endsWith("]")) {
              haPrimaryHost = haPrimaryHost.substring(1, haPrimaryHost.length() - 1);
            }
            haPrimaryPort = Integer.parseInt(raw.substring(colon + 1));
          } else {
            haPrimaryHost = raw;
          }
        }
        case "--ha-secret" -> haSecret = requireArg(args, ++i, "--ha-secret");
        case "--ha-failover-ms" -> haFailoverMs = Long.parseLong(requireArg(args, ++i, "--ha-failover-ms"));
        case "--ws-tls" -> wsTls = true;
        case "--require-mtls" -> requireMtls = true;
        case "--truststore" -> truststore = Path.of(requireArg(args, ++i, "--truststore"));
        case "--trustpass" -> trustpass = requireArg(args, ++i, "--trustpass");
        case "--fanout-workers" -> fanoutWorkers = Integer.parseInt(requireArg(args, ++i, "--fanout-workers"));
        case "--operator-ttl-ms" -> operatorTtlMs = Long.parseLong(requireArg(args, ++i, "--operator-ttl-ms"));
        case "--unique-device-secrets" -> uniqueDeviceSecrets = true;
        case "--sensor-auto-mode" -> sensorMode = SensorAutoEscalator.Mode.parse(requireArg(args, ++i, "--sensor-auto-mode"));
        case "--sensor-countdown-sec" -> sensorCountdownSec = Integer.parseInt(requireArg(args, ++i, "--sensor-countdown-sec"));
        case "--sensor-cooldown-sec" -> sensorCooldownSec = Integer.parseInt(requireArg(args, ++i, "--sensor-cooldown-sec"));
        case "--sensor-fire-scope" -> sensorFireScope = SensorAutoEscalator.ScopeMode.parse(requireArg(args, ++i, "--sensor-fire-scope"));
        case "--sensor-gas-scope" -> sensorGasScope = SensorAutoEscalator.ScopeMode.parse(requireArg(args, ++i, "--sensor-gas-scope"));
        case "--target-all" -> targetOnlineOnly = false;
        case "--target-online-only" -> targetOnlineOnly = true;
        case "--allow-db-reset" -> allowDbReset = Boolean.TRUE;
        case "--no-db-reset" -> allowDbReset = Boolean.FALSE;
        case "--offsite-config" -> offsiteConfigFile = Path.of(requireArg(args, ++i, "--offsite-config"));
        default -> throw new IllegalArgumentException("unknown option: " + args[i]);
      }
    }

    int haPort = explicitHaPort != null ? explicitHaPort : (haRole == HaRole.PRIMARY ? 9448 : -1);
    if (truststore != null && trustpass == null) {
      trustpass = storepass;
    }

    ServerConfig.Builder builder = ServerConfig.builder(db, keystore, storepass)
        .tlsPort(tlsPort).wsPort(wsPort).buildingId(building)
        .devicesPerZone(devicesPerZone).seedDemo(seed)
        .includeHardwareBeacon(includeHardwareBeacon)
        .targetOnlineOnly(targetOnlineOnly)
        .heartbeat(heartbeatMs, 3).retry(retryBaseMs, 3)
        .multicast(mcastGroup, mcastPort, mcastIf)
        .discovery(discoveryPort, advertiseHost)
        .rmi(rmiPort)
        .rmiToken(rmiToken)
        .http(httpPort)
        .bridge(bridgePort)
        .bridgeOrigins(bridgeOrigins)
        .lanStatus(lanStatus)
        .archive(archivePort)
        .dbDialect(dbDialect)
        .pgUrl(pgUrl)
        .pgUser(pgUser)
        .pgPassword(pgPass)
        .pgPoolSize(pgPoolSize)
        .haRole(haRole)
        .haPort(haPort)
        .haPrimary(haPrimaryHost, haPrimaryPort)
        .haSecret(haSecret)
        .haFailoverMs(haFailoverMs)
        .wsTls(wsTls)
        .requireMtls(requireMtls)
        .truststore(truststore, trustpass)
        .fanoutWorkers(fanoutWorkers)
        .operatorSessionTtlMs(operatorTtlMs)
        .uniqueDeviceSecrets(uniqueDeviceSecrets)
        .sensorAutoPolicy(sensorMode, sensorCountdownSec, sensorCooldownSec, sensorFireScope, sensorGasScope)
        .offsiteConfigFile(offsiteConfigFile);
    if (allowDbReset != null) {
      builder.allowDbReset(allowDbReset);
    }

    return builder.build();
  }

  private static String requireArg(String[] args, int idx, String flag) {
    if (idx >= args.length) throw new IllegalArgumentException("missing value for " + flag);
    return args[idx];
  }

  private ServerMain() {}
}
