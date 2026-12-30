package aegis.client;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Client configuration (SIMULATION/TRAINING). Defaults target the local TLS server
 * on 9443. CLI flags: --host (or "auto" = trusted UDP+TLS discovery) --port --device-id --user-id
 * --device-secret --truststore --truststore-password --client-keystore --client-keypass
 * --inbox --sound --retry-max --retry-base-ms --heartbeat-timeout-ms --multicast-group
 * --multicast-port --multicast-if --no-multicast --discovery-port.
 * Environment fallbacks for optional mTLS: AEGIS_CLIENT_KEYSTORE, AEGIS_CLIENT_KEYPASS.
 */
public record ClientConfig(
    String host, int port, String deviceId, String userId, String deviceSecret,
    Path truststore, String truststorePassword, Path inboxDb, boolean soundEnabled,
    int retryMaxAttempts, long retryBaseDelayMs, long heartbeatTimeoutMs,
    String multicastGroup, int multicastPort, String multicastInterface, int discoveryPort,
    Path clientKeystore, String clientKeystorePassword, boolean autoDiscover) {

  public static final String AUTO_HOST = "auto";
  public static final String ENV_DEVICE_SECRET = "AEGIS_DEVICE_SECRET";
  public static final String ENV_TRUSTSTORE_PASSWORD = "AEGIS_TRUSTSTORE_PASSWORD";
  public static final String ENV_CLIENT_KEYSTORE = "AEGIS_CLIENT_KEYSTORE";
  public static final String ENV_CLIENT_KEYPASS = "AEGIS_CLIENT_KEYPASS";

  public static ClientConfig defaults() {
    return new ClientConfig("localhost", 9443, "DEV-SIM-0001", "", "simulation-secret",
        Path.of("truststore.p12"), "changeit", Path.of("aegis-client-inbox.db"), false,
        4, 3000L, 10_000L, "239.10.10.10", 9998, null, 9999, null, null, false);
  }

  /** Backward-compatible 16-arg shape (server-auth TLS only, autoDiscover inferred from host). */
  public ClientConfig(String host, int port, String deviceId, String userId, String deviceSecret,
                      Path truststore, String truststorePassword, Path inboxDb, boolean soundEnabled,
                      int retryMaxAttempts, long retryBaseDelayMs, long heartbeatTimeoutMs,
                      String multicastGroup, int multicastPort, String multicastInterface, int discoveryPort) {
    this(host, port, deviceId, userId, deviceSecret, truststore, truststorePassword, inboxDb,
        soundEnabled, retryMaxAttempts, retryBaseDelayMs, heartbeatTimeoutMs,
        multicastGroup, multicastPort, multicastInterface, discoveryPort,
        null, null, AUTO_HOST.equalsIgnoreCase(host));
  }

  /** Pre-multicast shape (tests, embedded use): multicast wake-up off, discovery on 9999. */
  public ClientConfig(String host, int port, String deviceId, String userId, String deviceSecret,
                      Path truststore, String truststorePassword, Path inboxDb, boolean soundEnabled,
                      int retryMaxAttempts, long retryBaseDelayMs, long heartbeatTimeoutMs) {
    this(host, port, deviceId, userId, deviceSecret, truststore, truststorePassword, inboxDb,
        soundEnabled, retryMaxAttempts, retryBaseDelayMs, heartbeatTimeoutMs,
        null, 9998, null, 9999, null, null, AUTO_HOST.equalsIgnoreCase(host));
  }

  public ClientConfig {
    if (host == null || host.isBlank()) throw new IllegalArgumentException("host required");
    if (port < 1 || port > 65535) throw new IllegalArgumentException("port out of range: " + port);
    if (deviceId == null || deviceId.isBlank()) throw new IllegalArgumentException("deviceId required");
    if (retryMaxAttempts < 1) throw new IllegalArgumentException("retryMaxAttempts must be >= 1");
    if (retryBaseDelayMs < 0) throw new IllegalArgumentException("retryBaseDelayMs must be >= 0");
    if (heartbeatTimeoutMs < 100) throw new IllegalArgumentException("heartbeatTimeoutMs must be >= 100");
    if (multicastPort < 1 || multicastPort > 65535) throw new IllegalArgumentException("multicastPort out of range");
    if (discoveryPort < 1 || discoveryPort > 65535) throw new IllegalArgumentException("discoveryPort out of range");
    if (clientKeystore != null && (clientKeystorePassword == null || clientKeystorePassword.isBlank())) {
      throw new IllegalArgumentException(
          "clientKeystorePassword required when clientKeystore is set (--client-keypass or AEGIS_CLIENT_KEYPASS)");
    }
    autoDiscover = autoDiscover || AUTO_HOST.equalsIgnoreCase(host);
  }

  public boolean multicastEnabled() { return multicastGroup != null; }
  public boolean mtlsEnabled() { return clientKeystore != null; }

  /** Same config pointed at a discovered endpoint (preserving autoDiscover &amp; mTLS settings). */
  public ClientConfig withEndpoint(String newHost, int newPort) {
    return new ClientConfig(newHost, newPort, deviceId, userId, deviceSecret, truststore,
        truststorePassword, inboxDb, soundEnabled, retryMaxAttempts, retryBaseDelayMs,
        heartbeatTimeoutMs, multicastGroup, multicastPort, multicastInterface, discoveryPort,
        clientKeystore, clientKeystorePassword, autoDiscover || AUTO_HOST.equalsIgnoreCase(newHost));
  }

  /** Parse CLI flags with process environment fallback (unknown flag or missing value => IllegalArgumentException). */
  public static ClientConfig fromArgs(String[] args) {
    return fromArgs(args, System.getenv());
  }

  /** Parse CLI flags with explicit environment map (testable without mutating process env). */
  public static ClientConfig fromArgs(String[] args, Map<String, String> env) {
    ClientConfig d = defaults();
    String host = d.host(); int port = d.port();
    String deviceId = d.deviceId(), userId = d.userId(), secret = d.deviceSecret();
    Path truststore = d.truststore(); String tsPassword = d.truststorePassword();
    Path inbox = d.inboxDb(); boolean sound = d.soundEnabled();
    int retryMax = d.retryMaxAttempts(); long retryBase = d.retryBaseDelayMs(), hbTimeout = d.heartbeatTimeoutMs();
    String mcastGroup = d.multicastGroup(); int mcastPort = d.multicastPort();
    String mcastIf = d.multicastInterface(); int discoveryPort = d.discoveryPort();
    Path clientKeystore = null;
    String clientKeyPass = null;
    if (env != null) {
      String envSecret = env.get(ENV_DEVICE_SECRET);
      if (envSecret != null && !envSecret.isBlank()) secret = envSecret;
      String envTsPass = env.get(ENV_TRUSTSTORE_PASSWORD);
      if (envTsPass != null && !envTsPass.isBlank()) tsPassword = envTsPass;
      String envKs = env.get(ENV_CLIENT_KEYSTORE);
      if (envKs != null && !envKs.isBlank()) clientKeystore = Path.of(envKs.trim());
      String envKp = env.get(ENV_CLIENT_KEYPASS);
      if (envKp != null && !envKp.isBlank()) clientKeyPass = envKp;
    }
    List<String> unknown = new ArrayList<>();
    for (int i = 0; i < args.length; i++) {
      String a = args[i];
      switch (a) {
        case "--host", "--port", "--device-id", "--user-id", "--device-secret",
             "--truststore", "--truststore-password", "--client-keystore", "--client-keypass",
             "--client-keystore-password", "--inbox", "--retry-max",
             "--retry-base-ms", "--heartbeat-timeout-ms", "--multicast-group",
             "--multicast-port", "--multicast-if", "--discovery-port" -> {
          if (i + 1 >= args.length) throw new IllegalArgumentException("missing value for " + a);
          String v = args[++i];
          switch (a) {
            case "--host" -> host = v;
            case "--port" -> port = Integer.parseInt(v);
            case "--device-id" -> deviceId = v;
            case "--user-id" -> userId = v;
            case "--device-secret" -> secret = v;
            case "--truststore" -> truststore = Path.of(v);
            case "--truststore-password" -> tsPassword = v;
            case "--client-keystore" -> clientKeystore = v.isBlank() ? null : Path.of(v);
            case "--client-keypass", "--client-keystore-password" -> clientKeyPass = v;
            case "--inbox" -> inbox = Path.of(v);
            case "--retry-max" -> retryMax = Integer.parseInt(v);
            case "--retry-base-ms" -> retryBase = Long.parseLong(v);
            case "--heartbeat-timeout-ms" -> hbTimeout = Long.parseLong(v);
            case "--multicast-group" -> mcastGroup = v;
            case "--multicast-port" -> mcastPort = Integer.parseInt(v);
            case "--multicast-if" -> mcastIf = v;
            case "--discovery-port" -> discoveryPort = Integer.parseInt(v);
            default -> throw new IllegalStateException(a);
          }
        }
        case "--sound" -> sound = true;
        case "--no-sound" -> sound = false;
        case "--no-multicast" -> mcastGroup = null;
        default -> unknown.add(a);
      }
    }
    if (!unknown.isEmpty()) throw new IllegalArgumentException("unknown flags: " + unknown);
    return new ClientConfig(host, port, deviceId, userId, secret, truststore, tsPassword, inbox,
        sound, retryMax, retryBase, hbTimeout, mcastGroup, mcastPort, mcastIf, discoveryPort,
        clientKeystore, clientKeyPass, AUTO_HOST.equalsIgnoreCase(host));
  }
}
