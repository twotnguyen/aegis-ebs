package aegis.server;

import aegis.persistence.DbDialect;

import java.nio.file.Path;
import java.util.Objects;

/**
 * Immutable server configuration. Defaults follow docs/design/PROTOCOL.md and the
 * dashboard status contract: TLS 9443, WS 9444, heartbeat 10s / suspect after
 * 3 missed, retries 3s/6s/12s max 3, bounded writer queue 256, OWASP Argon2id
 * 19 MiB (19456 KiB), sharded fanout (4 workers), 8h operator absolute TTL.
 *
 * <p>Ports may be 0 (ephemeral) for tests; the actual bound ports are exposed
 * by {@link AegisServer#tlsPort()} / {@link AegisServer#wsPort()}.
 */
public record ServerConfig(
    int tlsPort,
    int wsPort,
    Path dbFile,
    Path keystore,
    String keystorePassword,
    String buildingId,
    long heartbeatIntervalMs,
    int heartbeatMaxMissed,
    long retryBaseDelayMs,
    int maxRetries,
    int writerQueueCapacity,
    long statusBatchMs,
    boolean seedDemo,
    int devicesPerZone,
    int argon2Iterations,
    int argon2MemoryKib,
    int argon2Parallelism,
    long preAuthTimeoutMs,
    int maxConnections,
    String multicastGroup,
    int multicastPort,
    String multicastInterface,
    int discoveryPort,
    String advertiseHost,
    int rmiPort,
    int httpPort,
    boolean lanStatus,
    int bridgePort,
    String bridgeOrigins,
    String tlsBindHost,
    DbDialect dbDialect,
    String pgUrl,
    String pgUser,
    String pgPassword,
    int pgPoolSize,
    HaRole haRole,
    int haPort,
    String haPrimaryHost,
    int haPrimaryPort,
    String haSecret,
    long haFailoverMs,
    boolean wsTls,
    boolean requireMtls,
    Path truststore,
    String truststorePassword,
    int archivePort,
    String rmiToken,
    int fanoutWorkers,
    long operatorSessionTtlMs,
    boolean uniqueDeviceSecrets,
    SensorAutoEscalator.Policy sensorPolicy,
    boolean includeHardwareBeacon,
    boolean targetOnlineOnly,
    boolean allowDbReset,
    Path offsiteConfigFile) {

  /** Backward-compatible 54-arg constructor (offsiteConfigFile defaults beside dbFile). */
  public ServerConfig(
      int tlsPort, int wsPort, Path dbFile, Path keystore, String keystorePassword,
      String buildingId, long heartbeatIntervalMs, int heartbeatMaxMissed, long retryBaseDelayMs,
      int maxRetries, int writerQueueCapacity, long statusBatchMs, boolean seedDemo,
      int devicesPerZone, int argon2Iterations, int argon2MemoryKib, int argon2Parallelism,
      long preAuthTimeoutMs, int maxConnections, String multicastGroup, int multicastPort,
      String multicastInterface, int discoveryPort, String advertiseHost, int rmiPort,
      int httpPort, boolean lanStatus, int bridgePort, String bridgeOrigins, String tlsBindHost,
      DbDialect dbDialect, String pgUrl, String pgUser, String pgPassword, int pgPoolSize,
      HaRole haRole, int haPort, String haPrimaryHost, int haPrimaryPort, String haSecret,
      long haFailoverMs, boolean wsTls, boolean requireMtls, Path truststore,
      String truststorePassword, int archivePort, String rmiToken, int fanoutWorkers,
      long operatorSessionTtlMs, boolean uniqueDeviceSecrets,
      SensorAutoEscalator.Policy sensorPolicy, boolean includeHardwareBeacon,
      boolean targetOnlineOnly, boolean allowDbReset) {
    this(tlsPort, wsPort, dbFile, keystore, keystorePassword, buildingId, heartbeatIntervalMs,
        heartbeatMaxMissed, retryBaseDelayMs, maxRetries, writerQueueCapacity, statusBatchMs,
        seedDemo, devicesPerZone, argon2Iterations, argon2MemoryKib, argon2Parallelism,
        preAuthTimeoutMs, maxConnections, multicastGroup, multicastPort, multicastInterface,
        discoveryPort, advertiseHost, rmiPort, httpPort, lanStatus, bridgePort, bridgeOrigins,
        tlsBindHost, dbDialect, pgUrl, pgUser, pgPassword, pgPoolSize, haRole, haPort,
        haPrimaryHost, haPrimaryPort, haSecret, haFailoverMs, wsTls, requireMtls, truststore,
        truststorePassword, archivePort, rmiToken, fanoutWorkers, operatorSessionTtlMs,
        uniqueDeviceSecrets, sensorPolicy, includeHardwareBeacon, targetOnlineOnly, allowDbReset,
        null);
  }

  /** Backward-compatible 53-arg constructor (allowDbReset defaults to seedDemo). */
  public ServerConfig(
      int tlsPort, int wsPort, Path dbFile, Path keystore, String keystorePassword,
      String buildingId, long heartbeatIntervalMs, int heartbeatMaxMissed, long retryBaseDelayMs,
      int maxRetries, int writerQueueCapacity, long statusBatchMs, boolean seedDemo,
      int devicesPerZone, int argon2Iterations, int argon2MemoryKib, int argon2Parallelism,
      long preAuthTimeoutMs, int maxConnections, String multicastGroup, int multicastPort,
      String multicastInterface, int discoveryPort, String advertiseHost, int rmiPort,
      int httpPort, boolean lanStatus, int bridgePort, String bridgeOrigins, String tlsBindHost,
      DbDialect dbDialect, String pgUrl, String pgUser, String pgPassword, int pgPoolSize,
      HaRole haRole, int haPort, String haPrimaryHost, int haPrimaryPort, String haSecret,
      long haFailoverMs, boolean wsTls, boolean requireMtls, Path truststore,
      String truststorePassword, int archivePort, String rmiToken, int fanoutWorkers,
      long operatorSessionTtlMs, boolean uniqueDeviceSecrets,
      SensorAutoEscalator.Policy sensorPolicy, boolean includeHardwareBeacon,
      boolean targetOnlineOnly) {
    this(tlsPort, wsPort, dbFile, keystore, keystorePassword, buildingId, heartbeatIntervalMs,
        heartbeatMaxMissed, retryBaseDelayMs, maxRetries, writerQueueCapacity, statusBatchMs,
        seedDemo, devicesPerZone, argon2Iterations, argon2MemoryKib, argon2Parallelism,
        preAuthTimeoutMs, maxConnections, multicastGroup, multicastPort, multicastInterface,
        discoveryPort, advertiseHost, rmiPort, httpPort, lanStatus, bridgePort, bridgeOrigins,
        tlsBindHost, dbDialect, pgUrl, pgUser, pgPassword, pgPoolSize, haRole, haPort,
        haPrimaryHost, haPrimaryPort, haSecret, haFailoverMs, wsTls, requireMtls, truststore,
        truststorePassword, archivePort, rmiToken, fanoutWorkers, operatorSessionTtlMs,
        uniqueDeviceSecrets, sensorPolicy, includeHardwareBeacon, targetOnlineOnly, seedDemo);
  }

  /** Backward-compatible 52-arg constructor (targets all registered devices for unit tests). */
  public ServerConfig(
      int tlsPort, int wsPort, Path dbFile, Path keystore, String keystorePassword,
      String buildingId, long heartbeatIntervalMs, int heartbeatMaxMissed, long retryBaseDelayMs,
      int maxRetries, int writerQueueCapacity, long statusBatchMs, boolean seedDemo,
      int devicesPerZone, int argon2Iterations, int argon2MemoryKib, int argon2Parallelism,
      long preAuthTimeoutMs, int maxConnections, String multicastGroup, int multicastPort,
      String multicastInterface, int discoveryPort, String advertiseHost, int rmiPort,
      int httpPort, boolean lanStatus, int bridgePort, String bridgeOrigins, String tlsBindHost,
      DbDialect dbDialect, String pgUrl, String pgUser, String pgPassword, int pgPoolSize,
      HaRole haRole, int haPort, String haPrimaryHost, int haPrimaryPort, String haSecret,
      long haFailoverMs, boolean wsTls, boolean requireMtls, Path truststore,
      String truststorePassword, int archivePort, String rmiToken, int fanoutWorkers,
      long operatorSessionTtlMs, boolean uniqueDeviceSecrets,
      SensorAutoEscalator.Policy sensorPolicy, boolean includeHardwareBeacon) {
    this(tlsPort, wsPort, dbFile, keystore, keystorePassword, buildingId, heartbeatIntervalMs,
        heartbeatMaxMissed, retryBaseDelayMs, maxRetries, writerQueueCapacity, statusBatchMs,
        seedDemo, devicesPerZone, argon2Iterations, argon2MemoryKib, argon2Parallelism,
        preAuthTimeoutMs, maxConnections, multicastGroup, multicastPort, multicastInterface,
        discoveryPort, advertiseHost, rmiPort, httpPort, lanStatus, bridgePort, bridgeOrigins,
        tlsBindHost, dbDialect, pgUrl, pgUser, pgPassword, pgPoolSize, haRole, haPort,
        haPrimaryHost, haPrimaryPort, haSecret, haFailoverMs, wsTls, requireMtls, truststore,
        truststorePassword, archivePort, rmiToken, fanoutWorkers, operatorSessionTtlMs,
        uniqueDeviceSecrets, sensorPolicy, includeHardwareBeacon, false);
  }

  /** Backward-compatible 51-arg constructor (hardware beacon extra row disabled for unit tests). */
  public ServerConfig(
      int tlsPort, int wsPort, Path dbFile, Path keystore, String keystorePassword,
      String buildingId, long heartbeatIntervalMs, int heartbeatMaxMissed, long retryBaseDelayMs,
      int maxRetries, int writerQueueCapacity, long statusBatchMs, boolean seedDemo,
      int devicesPerZone, int argon2Iterations, int argon2MemoryKib, int argon2Parallelism,
      long preAuthTimeoutMs, int maxConnections, String multicastGroup, int multicastPort,
      String multicastInterface, int discoveryPort, String advertiseHost, int rmiPort,
      int httpPort, boolean lanStatus, int bridgePort, String bridgeOrigins, String tlsBindHost,
      DbDialect dbDialect, String pgUrl, String pgUser, String pgPassword, int pgPoolSize,
      HaRole haRole, int haPort, String haPrimaryHost, int haPrimaryPort, String haSecret,
      long haFailoverMs, boolean wsTls, boolean requireMtls, Path truststore,
      String truststorePassword, int archivePort, String rmiToken, int fanoutWorkers,
      long operatorSessionTtlMs, boolean uniqueDeviceSecrets,
      SensorAutoEscalator.Policy sensorPolicy) {
    this(tlsPort, wsPort, dbFile, keystore, keystorePassword, buildingId, heartbeatIntervalMs,
        heartbeatMaxMissed, retryBaseDelayMs, maxRetries, writerQueueCapacity, statusBatchMs,
        seedDemo, devicesPerZone, argon2Iterations, argon2MemoryKib, argon2Parallelism,
        preAuthTimeoutMs, maxConnections, multicastGroup, multicastPort, multicastInterface,
        discoveryPort, advertiseHost, rmiPort, httpPort, lanStatus, bridgePort, bridgeOrigins,
        tlsBindHost, dbDialect, pgUrl, pgUser, pgPassword, pgPoolSize, haRole, haPort,
        haPrimaryHost, haPrimaryPort, haSecret, haFailoverMs, wsTls, requireMtls, truststore,
        truststorePassword, archivePort, rmiToken, fanoutWorkers, operatorSessionTtlMs,
        uniqueDeviceSecrets, sensorPolicy, false);
  }

  /** Backward-compatible 50-arg constructor (MANUAL HITL sensor policy default). */
  public ServerConfig(
      int tlsPort, int wsPort, Path dbFile, Path keystore, String keystorePassword,
      String buildingId, long heartbeatIntervalMs, int heartbeatMaxMissed, long retryBaseDelayMs,
      int maxRetries, int writerQueueCapacity, long statusBatchMs, boolean seedDemo,
      int devicesPerZone, int argon2Iterations, int argon2MemoryKib, int argon2Parallelism,
      long preAuthTimeoutMs, int maxConnections, String multicastGroup, int multicastPort,
      String multicastInterface, int discoveryPort, String advertiseHost, int rmiPort,
      int httpPort, boolean lanStatus, int bridgePort, String bridgeOrigins, String tlsBindHost,
      DbDialect dbDialect, String pgUrl, String pgUser, String pgPassword, int pgPoolSize,
      HaRole haRole, int haPort, String haPrimaryHost, int haPrimaryPort, String haSecret,
      long haFailoverMs, boolean wsTls, boolean requireMtls, Path truststore,
      String truststorePassword, int archivePort, String rmiToken, int fanoutWorkers,
      long operatorSessionTtlMs, boolean uniqueDeviceSecrets) {
    this(tlsPort, wsPort, dbFile, keystore, keystorePassword, buildingId, heartbeatIntervalMs,
        heartbeatMaxMissed, retryBaseDelayMs, maxRetries, writerQueueCapacity, statusBatchMs,
        seedDemo, devicesPerZone, argon2Iterations, argon2MemoryKib, argon2Parallelism,
        preAuthTimeoutMs, maxConnections, multicastGroup, multicastPort, multicastInterface,
        discoveryPort, advertiseHost, rmiPort, httpPort, lanStatus, bridgePort, bridgeOrigins,
        tlsBindHost, dbDialect, pgUrl, pgUser, pgPassword, pgPoolSize, haRole, haPort,
        haPrimaryHost, haPrimaryPort, haSecret, haFailoverMs, wsTls, requireMtls, truststore,
        truststorePassword, archivePort, rmiToken, fanoutWorkers, operatorSessionTtlMs,
        uniqueDeviceSecrets, SensorAutoEscalator.Policy.manualDefault());
  }

  /** Backward-compatible 29-arg constructor (wildcard TLS bind, SQLite standalone defaults). */
  public ServerConfig(
      int tlsPort, int wsPort, Path dbFile, Path keystore, String keystorePassword,
      String buildingId, long heartbeatIntervalMs, int heartbeatMaxMissed, long retryBaseDelayMs,
      int maxRetries, int writerQueueCapacity, long statusBatchMs, boolean seedDemo,
      int devicesPerZone, int argon2Iterations, int argon2MemoryKib, int argon2Parallelism,
      long preAuthTimeoutMs, int maxConnections, String multicastGroup, int multicastPort,
      String multicastInterface, int discoveryPort, String advertiseHost, int rmiPort,
      int httpPort, boolean lanStatus, int bridgePort, String bridgeOrigins) {
    this(tlsPort, wsPort, dbFile, keystore, keystorePassword, buildingId, heartbeatIntervalMs,
        heartbeatMaxMissed, retryBaseDelayMs, maxRetries, writerQueueCapacity, statusBatchMs,
        seedDemo, devicesPerZone, argon2Iterations, argon2MemoryKib, argon2Parallelism,
        preAuthTimeoutMs, maxConnections, multicastGroup, multicastPort, multicastInterface,
        discoveryPort, advertiseHost, rmiPort, httpPort, lanStatus, bridgePort, bridgeOrigins, null);
  }

  /** Backward-compatible 30-arg constructor (SQLite standalone defaults). */
  public ServerConfig(
      int tlsPort, int wsPort, Path dbFile, Path keystore, String keystorePassword,
      String buildingId, long heartbeatIntervalMs, int heartbeatMaxMissed, long retryBaseDelayMs,
      int maxRetries, int writerQueueCapacity, long statusBatchMs, boolean seedDemo,
      int devicesPerZone, int argon2Iterations, int argon2MemoryKib, int argon2Parallelism,
      long preAuthTimeoutMs, int maxConnections, String multicastGroup, int multicastPort,
      String multicastInterface, int discoveryPort, String advertiseHost, int rmiPort,
      int httpPort, boolean lanStatus, int bridgePort, String bridgeOrigins, String tlsBindHost) {
    this(tlsPort, wsPort, dbFile, keystore, keystorePassword, buildingId, heartbeatIntervalMs,
        heartbeatMaxMissed, retryBaseDelayMs, maxRetries, writerQueueCapacity, statusBatchMs,
        seedDemo, devicesPerZone, argon2Iterations, argon2MemoryKib, argon2Parallelism,
        preAuthTimeoutMs, maxConnections, multicastGroup, multicastPort, multicastInterface,
        discoveryPort, advertiseHost, rmiPort, httpPort, lanStatus, bridgePort, bridgeOrigins,
        tlsBindHost, DbDialect.SQLITE, null, null, null, 16, HaRole.STANDALONE, -1, null, 9448,
        null, 4000L, false, false, null, null, -1, null, 4, 28_800_000L, false);
  }

  public ServerConfig {
    dbDialect = dbDialect == null ? DbDialect.SQLITE : dbDialect;
    haRole = haRole == null ? HaRole.STANDALONE : haRole;
    sensorPolicy = sensorPolicy == null ? SensorAutoEscalator.Policy.manualDefault() : sensorPolicy;
    if (dbDialect == DbDialect.SQLITE) {
      Objects.requireNonNull(dbFile, "dbFile");
    } else {
      if (pgUrl == null || pgUrl.isBlank()) {
        throw new IllegalArgumentException("pgUrl required when dbDialect == POSTGRESQL");
      }
    }
    Objects.requireNonNull(keystore, "keystore");
    Objects.requireNonNull(keystorePassword, "keystorePassword");
    Objects.requireNonNull(buildingId, "buildingId");
    if (heartbeatIntervalMs <= 0) throw new IllegalArgumentException("heartbeatIntervalMs > 0");
    if (heartbeatMaxMissed < 1) throw new IllegalArgumentException("heartbeatMaxMissed >= 1");
    if (retryBaseDelayMs < 0) throw new IllegalArgumentException("retryBaseDelayMs >= 0");
    if (maxRetries < 0) throw new IllegalArgumentException("maxRetries >= 0");
    if (writerQueueCapacity < 1) throw new IllegalArgumentException("writerQueueCapacity >= 1");
    if (statusBatchMs <= 0) throw new IllegalArgumentException("statusBatchMs > 0");
    if (devicesPerZone < 0) throw new IllegalArgumentException("devicesPerZone >= 0");
    if (preAuthTimeoutMs <= 0) throw new IllegalArgumentException("preAuthTimeoutMs > 0");
    if (maxConnections < 1) throw new IllegalArgumentException("maxConnections >= 1");
    if (multicastPort < 1 || multicastPort > 65535) throw new IllegalArgumentException("multicastPort 1..65535");
    if (discoveryPort < -1 || discoveryPort > 65535) throw new IllegalArgumentException("discoveryPort -1..65535");
    if (rmiPort < -1 || rmiPort > 65535) throw new IllegalArgumentException("rmiPort -1..65535");
    if (httpPort < -1 || httpPort > 65535) throw new IllegalArgumentException("httpPort -1..65535");
    if (bridgePort < -1 || bridgePort > 65535) throw new IllegalArgumentException("bridgePort -1..65535");
    if (pgPoolSize < 1) throw new IllegalArgumentException("pgPoolSize >= 1");
    if (haPort < -1 || haPort > 65535) throw new IllegalArgumentException("haPort -1..65535");
    if (haPrimaryPort < 1 || haPrimaryPort > 65535) throw new IllegalArgumentException("haPrimaryPort 1..65535");
    if (haFailoverMs < 100) throw new IllegalArgumentException("haFailoverMs >= 100");
    if (archivePort < -1 || archivePort > 65535) throw new IllegalArgumentException("archivePort -1..65535");
    if (fanoutWorkers < 1) throw new IllegalArgumentException("fanoutWorkers >= 1");
    if (operatorSessionTtlMs <= 0) throw new IllegalArgumentException("operatorSessionTtlMs > 0");
  }

  /** Multicast ALERT_HINT wake-up channel (Bài 8); null group = disabled. */
  public boolean multicastEnabled() { return multicastGroup != null; }

  /** UDP discovery responder (Bài 7); -1 = disabled. */
  public boolean discoveryEnabled() { return discoveryPort >= 0; }

  /** Read-only RMI stats service (Bài 9), loopback TLS; -1 = disabled. */
  public boolean rmiEnabled() { return rmiPort >= 0; }

  /** Read-only HTTP API (CAP 1.2 feed, Prometheus /metrics, /healthz); -1 = disabled. */
  public boolean httpEnabled() { return httpPort >= 0; }

  /** Built-in Java HTTP bridge for the web dashboard (loopback only, forwards via TLS); -1 = disabled. */
  public boolean bridgeEnabled() { return bridgePort >= 0; }

  /** Integrated TLS AlertArchive service (Bài 6); -1 = disabled. */
  public boolean archiveEnabled() { return archivePort >= 0; }

  /** Active-Standby HA primary replication listener enabled. */
  public boolean haReplicationEnabled() { return haRole == HaRole.PRIMARY && haPort >= 0; }

  public static Builder builder(Path dbFile, Path keystore, String keystorePassword) {
    return new Builder(dbFile, keystore, keystorePassword);
  }

  public static final class Builder {
    private int tlsPort = 9443;
    private int wsPort = 9444;
    private final Path dbFile;
    private final Path keystore;
    private final String keystorePassword;
    private String buildingId = "AEGIS-BLD-A";
    private long heartbeatIntervalMs = 10_000;
    private int heartbeatMaxMissed = 3;
    private long retryBaseDelayMs = 3_000;
    private int maxRetries = 3;
    private int writerQueueCapacity = 256;
    private long statusBatchMs = 500;
    private boolean seedDemo = true;
    private int devicesPerZone = 12;
    private int argon2Iterations = 2;
    private int argon2MemoryKib = 19_456;
    private int argon2Parallelism = 1;
    private long preAuthTimeoutMs = 10_000;
    private int maxConnections = 512;
    // off by default so unit/integration tests never touch the LAN; ServerMain turns them on
    private String multicastGroup = null;
    private int multicastPort = 9998;
    private String multicastInterface = null;
    private int discoveryPort = -1;
    private String advertiseHost = null;
    private int rmiPort = -1;
    private int httpPort = -1;
    private boolean lanStatus = false;
    private int bridgePort = -1;
    private String bridgeOrigins = "http://localhost:5173,http://127.0.0.1:5173";
    private String tlsBindHost = null;
    private DbDialect dbDialect = DbDialect.SQLITE;
    private String pgUrl = null;
    private String pgUser = null;
    private String pgPassword = null;
    private int pgPoolSize = 16;
    private HaRole haRole = HaRole.STANDALONE;
    private int haPort = -1;
    private String haPrimaryHost = null;
    private int haPrimaryPort = 9448;
    private String haSecret = null;
    private long haFailoverMs = 4000L;
    private boolean wsTls = false;
    private boolean requireMtls = false;
    private Path truststore = null;
    private String truststorePassword = null;
    private int archivePort = -1;
    private String rmiToken = null;
    private int fanoutWorkers = 4;
    private long operatorSessionTtlMs = 28_800_000L;
    private boolean uniqueDeviceSecrets = false;
    private SensorAutoEscalator.Policy sensorPolicy = SensorAutoEscalator.Policy.manualDefault();
    private boolean includeHardwareBeacon = false;
    private boolean targetOnlineOnly = false;
    private Boolean allowDbReset = null;
    private Path offsiteConfigFile = null;

    private Builder(Path dbFile, Path keystore, String keystorePassword) {
      this.dbFile = dbFile;
      this.keystore = keystore;
      this.keystorePassword = keystorePassword;
    }

    public Builder tlsPort(int v) { this.tlsPort = v; return this; }
    public Builder wsPort(int v) { this.wsPort = v; return this; }
    public Builder buildingId(String v) { this.buildingId = v; return this; }
    public Builder heartbeat(long intervalMs, int maxMissed) {
      this.heartbeatIntervalMs = intervalMs; this.heartbeatMaxMissed = maxMissed; return this;
    }
    public Builder retry(long baseDelayMs, int maxRetries) {
      this.retryBaseDelayMs = baseDelayMs; this.maxRetries = maxRetries; return this;
    }
    public Builder writerQueueCapacity(int v) { this.writerQueueCapacity = v; return this; }
    public Builder statusBatchMs(long v) { this.statusBatchMs = v; return this; }
    public Builder seedDemo(boolean v) { this.seedDemo = v; return this; }
    public Builder devicesPerZone(int v) { this.devicesPerZone = v; return this; }
    public Builder argon2(int iterations, int memoryKib, int parallelism) {
      this.argon2Iterations = iterations; this.argon2MemoryKib = memoryKib;
      this.argon2Parallelism = parallelism; return this;
    }
    /** Absolute TTL for connections that never authenticate (S-07). */
    public Builder preAuthTimeoutMs(long v) { this.preAuthTimeoutMs = v; return this; }
    /** Hard cap on concurrent TLS sessions, pre-auth included (S-07). */
    public Builder maxConnections(int v) { this.maxConnections = v; return this; }
    /** Enable multicast hints on group:port, optionally pinned to a NIC name (null = default route). */
    public Builder multicast(String group, int port, String interfaceName) {
      this.multicastGroup = group; this.multicastPort = port; this.multicastInterface = interfaceName;
      return this;
    }
    /** Enable the RMI stats registry on this loopback port (0 = ephemeral, -1 = off). */
    public Builder rmi(int port) { this.rmiPort = port; return this; }
    /** Enable the read-only HTTP API on this port (0 = ephemeral, -1 = off). */
    public Builder http(int port) { this.httpPort = port; return this; }
    /** Let other machines reach the unauthenticated status feed and HTTP API (default: loopback). */
    public Builder lanStatus(boolean v) { this.lanStatus = v; return this; }
    /** Enable the built-in Java HTTP command bridge on loopback (0 = ephemeral, -1 = off). */
    public Builder bridge(int port) { this.bridgePort = port; return this; }
    /** Comma-separated CORS/Origin allowlist for the web bridge and WebSocket feed. */
    public Builder bridgeOrigins(String origins) { this.bridgeOrigins = origins; return this; }
    /** Bind the TLS gateway to a specific host/IP (e.g. "127.0.0.1"); null = wildcard (LAN). */
    public Builder tlsBindHost(String host) { this.tlsBindHost = host; return this; }
    /** Enable UDP discovery on this port (0 = ephemeral); advertiseHost null = auto-detect LAN IPv4. */
    public Builder discovery(int port, String advertiseHost) {
      this.discoveryPort = port; this.advertiseHost = advertiseHost; return this;
    }
    public Builder dbDialect(DbDialect v) { this.dbDialect = v; return this; }
    public Builder pgUrl(String v) { this.pgUrl = v; return this; }
    public Builder pgUser(String v) { this.pgUser = v; return this; }
    public Builder pgPassword(String v) { this.pgPassword = v; return this; }
    public Builder pgPoolSize(int v) { this.pgPoolSize = v; return this; }
    public Builder postgres(String url, String user, String password, int poolSize) {
      this.dbDialect = DbDialect.POSTGRESQL;
      this.pgUrl = url;
      this.pgUser = user;
      this.pgPassword = password;
      this.pgPoolSize = poolSize;
      return this;
    }
    public Builder haRole(HaRole v) { this.haRole = v; return this; }
    public Builder haPort(int v) { this.haPort = v; return this; }
    public Builder haPrimaryHost(String v) { this.haPrimaryHost = v; return this; }
    public Builder haPrimaryPort(int v) { this.haPrimaryPort = v; return this; }
    public Builder haPrimary(String host, int port) {
      this.haPrimaryHost = host;
      this.haPrimaryPort = port;
      return this;
    }
    public Builder haSecret(String v) { this.haSecret = v; return this; }
    public Builder haFailoverMs(long v) { this.haFailoverMs = v; return this; }
    public Builder wsTls(boolean v) { this.wsTls = v; return this; }
    public Builder requireMtls(boolean v) { this.requireMtls = v; return this; }
    public Builder truststore(Path path) { this.truststore = path; return this; }
    public Builder truststorePassword(String pass) { this.truststorePassword = pass; return this; }
    public Builder truststore(Path path, String pass) {
      this.truststore = path;
      this.truststorePassword = pass;
      return this;
    }
    public Builder archive(int port) { this.archivePort = port; return this; }
    public Builder archivePort(int port) { this.archivePort = port; return this; }
    public Builder rmiToken(String token) { this.rmiToken = token; return this; }
    public Builder fanoutWorkers(int workers) { this.fanoutWorkers = workers; return this; }
    public Builder operatorSessionTtlMs(long ms) { this.operatorSessionTtlMs = ms; return this; }
    public Builder uniqueDeviceSecrets(boolean v) { this.uniqueDeviceSecrets = v; return this; }
    public Builder sensorAutoPolicy(SensorAutoEscalator.Policy p) {
      this.sensorPolicy = p == null ? SensorAutoEscalator.Policy.manualDefault() : p;
      return this;
    }
    public Builder sensorAutoPolicy(SensorAutoEscalator.Mode mode, int countdownSec, int cooldownSec,
                                    SensorAutoEscalator.ScopeMode fireScope,
                                    SensorAutoEscalator.ScopeMode gasScope) {
      this.sensorPolicy = new SensorAutoEscalator.Policy(mode, countdownSec, cooldownSec, fireScope, gasScope);
      return this;
    }

    public Builder includeHardwareBeacon(boolean v) { this.includeHardwareBeacon = v; return this; }
    public Builder targetOnlineOnly(boolean v) { this.targetOnlineOnly = v; return this; }
    public Builder allowDbReset(boolean v) { this.allowDbReset = v; return this; }
    public Builder offsiteConfigFile(Path path) { this.offsiteConfigFile = path; return this; }

    public ServerConfig build() {
      boolean effectiveAllowDbReset = allowDbReset != null ? allowDbReset : seedDemo;
      return new ServerConfig(tlsPort, wsPort, dbFile, keystore, keystorePassword, buildingId,
          heartbeatIntervalMs, heartbeatMaxMissed, retryBaseDelayMs, maxRetries,
          writerQueueCapacity, statusBatchMs, seedDemo, devicesPerZone,
          argon2Iterations, argon2MemoryKib, argon2Parallelism, preAuthTimeoutMs, maxConnections,
          multicastGroup, multicastPort, multicastInterface, discoveryPort, advertiseHost, rmiPort, httpPort,
          lanStatus, bridgePort, bridgeOrigins, tlsBindHost,
          dbDialect, pgUrl, pgUser, pgPassword, pgPoolSize,
          haRole, haPort, haPrimaryHost, haPrimaryPort, haSecret, haFailoverMs,
          wsTls, requireMtls, truststore, truststorePassword, archivePort, rmiToken,
          fanoutWorkers, operatorSessionTtlMs, uniqueDeviceSecrets, sensorPolicy,
          includeHardwareBeacon, targetOnlineOnly, effectiveAllowDbReset, offsiteConfigFile);
    }
  }
}
