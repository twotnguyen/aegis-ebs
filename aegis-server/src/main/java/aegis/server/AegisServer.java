package aegis.server;

import aegis.core.RetryPolicy;
import aegis.core.TargetResolver;
import aegis.networklab.AlertArchive;
import aegis.networklab.AlertContent;
import aegis.networklab.DiscoveryServer;
import aegis.networklab.HintSigner;
import aegis.networklab.MulticastConfig;
import aegis.networklab.MulticastHintPublisher;
import aegis.networklab.MulticastSupport;
import aegis.persistence.AlertRepo;
import aegis.persistence.AuditRepo;
import aegis.persistence.Db;
import aegis.persistence.DbDialect;
import aegis.persistence.DeliveryRepo;
import aegis.persistence.DeviceRepo;
import aegis.persistence.MigrationRunner;
import aegis.persistence.RecoveryScanner;
import aegis.persistence.RoleGrantRepo;
import aegis.persistence.TransactionalPublisher;
import aegis.persistence.UserRepo;
import aegis.protocol.Envelope;
import aegis.protocol.Priority;
import aegis.protocol.Protocol;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Wires the whole engine and owns its lifecycle:
 * migrate -&gt; seed -&gt; RecoveryScanner rebuild -&gt; WS/WSS feed + TLS/mTLS gateway +
 * heartbeat/retry/status/expiry/operator-TTL timers + optional HA replication, TLS AlertArchive,
 * TLS RMI, HTTP CAP/metrics/healthz, and Java WebBridge.
 *
 * <p>In {@link HaRole#STANDBY} mode, {@code AegisServer} defers opening SQLite and keeps
 * Gateway/Discovery/Multicast/Bridge/RMI/Archive OFF while {@link HaStandbyAgent} streams
 * verified snapshots from Primary and {@code /healthz} reports {@code 200 STANDBY}. When
 * Primary is unreachable beyond {@code haFailoverMs}, the standby auto-promotes to
 * {@link HaRole#PROMOTED}, recovers durable deliveries, appends {@code HA_PROMOTED} continuing
 * the SHA-256 audit chain, and starts all active services.
 */
public final class AegisServer implements AutoCloseable {
  private static final Logger LOG = LoggerFactory.getLogger(AegisServer.class);

  private final ServerConfig config;
  private final Clock clock = Clock.systemUTC();
  private final SessionRegistry sessions = new SessionRegistry();
  private final MetricsRegistry metrics = new MetricsRegistry();
  private final ScheduledExecutorService timers;
  private final ExecutorService ioExecutor;
  private final HintSigner hintSigner = new HintSigner();
  private final Object lifecycleLock = new Object();
  private final ConcurrentHashMap<Integer, InetAddress> bridgeClientIps = new ConcurrentHashMap<>();

  private volatile HaRole currentRole;
  private volatile long haEpoch = 1L;
  private volatile boolean started = false;
  private volatile boolean closing = false;
  private volatile Connection pgLeaderLockConn;
  private volatile boolean pgLeaderLockHeld = false;
  private volatile boolean haFenced = false;
  private volatile boolean archiveLoopbackOnly = true;

  private static final class PgLeaderLockFencedException extends IllegalStateException {
    PgLeaderLockFencedException(String message) { super(message); }
  }

  // Active runtime components (initialized in constructor for STANDALONE/PRIMARY,
  // or lazily inside promoteFromStandby() when transitioning STANDBY -> PROMOTED)
  private volatile Db db;
  private volatile AlertRepo alerts;
  private volatile DeliveryRepo deliveries;
  private volatile AuditRepo auditRepo;
  private volatile ServerStore store;
  private volatile AuditService audit;
  private volatile StatusFeedService status;
  private volatile FanoutEngine engine;
  private volatile AlertService alertService;
  private volatile SensorAutoEscalator sensorEscalator;
  private volatile OffsiteNotificationService offsiteService;
  private volatile MessageRouter router;
  private volatile TlsGateway gateway;
  private volatile StatusFeedServer feedServer;
  private volatile EbsStatsServer rmiStats;
  private volatile HttpApiServer httpApi;
  private volatile WebBridgeServer webBridge;
  private volatile MulticastHintPublisher hints;
  private volatile DiscoveryServer discovery;
  private volatile SSLServerSocket archiveServer;
  private volatile HaReplicationServer haServer;
  private volatile HaStandbyAgent haStandby;

  public AegisServer(ServerConfig config) throws Exception {
    this.config = config;
    this.currentRole = config.haRole();

    ThreadFactory timerFactory = new ThreadFactory() {
      private final AtomicInteger n = new AtomicInteger();
      @Override public Thread newThread(Runnable r) {
        Thread t = new Thread(r, "aegis-timer-" + n.incrementAndGet());
        t.setDaemon(true);
        return t;
      }
    };
    this.timers = Executors.newScheduledThreadPool(3, timerFactory);
    this.ioExecutor = Executors.newVirtualThreadPerTaskExecutor();

    if (config.haRole() == HaRole.STANDBY) {
      // Standby does NOT open SQLite yet so HaStandbyAgent can atomically swap dbFile;
      // HTTP API is created immediately so /healthz reports 200 STANDBY before promotion.
      this.haEpoch = 0L;
      this.httpApi = new HttpApiServer(config, null, null, metrics, sessions, this::hintsSent, clock,
          this::haRole, this::lastHaSyncAt, this::haEpoch);
    } else {
      try {
        initActiveRuntime(false);
      } catch (Exception e) {
        releasePgLeaderLock();
        Db opened = this.db;
        this.db = null;
        if (opened != null) opened.close();
        this.timers.shutdownNow();
        this.ioExecutor.shutdownNow();
        throw e;
      }
    }
  }

  private boolean requiresPgHaLeaderLock() {
    return config.dbDialect() == DbDialect.POSTGRESQL
        && (config.haRole() == HaRole.PRIMARY || config.haRole() == HaRole.STANDBY);
  }

  /**
   * Acquires a session-held PostgreSQL advisory lock on a dedicated keeper {@link Connection}
   * kept open until {@link #close()} (and auto-released by PostgreSQL on process crash).
   * Prevents dual-active split-brain between Primary and Standby nodes sharing PostgreSQL.
   */
  private boolean tryAcquirePgLeaderLock() throws SQLException {
    Connection existing = this.pgLeaderLockConn;
    if (this.pgLeaderLockHeld && existing != null && !existing.isClosed()) {
      return true;
    }
    Properties props = new Properties();
    if (config.pgUser() != null) props.setProperty("user", config.pgUser());
    if (config.pgPassword() != null) props.setProperty("password", config.pgPassword());
    props.setProperty("tcpKeepAlive", "true");
    Connection keeper = DriverManager.getConnection(config.pgUrl(), props);
    boolean acquired = false;
    try {
      keeper.setAutoCommit(true);
      try (PreparedStatement ps = keeper.prepareStatement(
          "SELECT pg_try_advisory_lock(hashtext('aegis_ha_leader:' || ?))")) {
        ps.setString(1, config.buildingId());
        try (ResultSet rs = ps.executeQuery()) {
          acquired = rs.next() && rs.getBoolean(1);
        }
      }
      if (acquired) {
        this.pgLeaderLockConn = keeper;
        this.pgLeaderLockHeld = true;
        this.haFenced = false;
        LOG.info("Acquired PostgreSQL HA leader advisory lock for building {}", config.buildingId());
        return true;
      }
      return false;
    } finally {
      if (!acquired) {
        try { keeper.close(); } catch (SQLException ignored) { }
      }
    }
  }

  private void releasePgLeaderLock() {
    Connection keeper = this.pgLeaderLockConn;
    this.pgLeaderLockConn = null;
    this.pgLeaderLockHeld = false;
    if (keeper != null) {
      try (PreparedStatement ps = keeper.prepareStatement(
          "SELECT pg_advisory_unlock(hashtext('aegis_ha_leader:' || ?))")) {
        ps.setString(1, config.buildingId());
        ps.execute();
      } catch (SQLException ignored) {
        // closing the session connection below also releases session advisory locks
      }
      try {
        keeper.close();
      } catch (SQLException ignored) {
      }
    }
  }

  private void initActiveRuntime(boolean promoted) throws Exception {
    if (requiresPgHaLeaderLock()) {
      if (!tryAcquirePgLeaderLock()) {
        this.haFenced = true;
        throw new PgLeaderLockFencedException(
            "Refusing dual-active HA " + (promoted ? "promotion" : "startup")
                + ": PostgreSQL advisory lock 'aegis_ha_leader:" + config.buildingId()
                + "' is already held by another active leader");
      }
    }

    Db openedDb = null;
    FanoutEngine fanout = null;
    try {
      openedDb = config.dbDialect() == DbDialect.POSTGRESQL
          ? Db.postgres(config.pgUrl(), config.pgUser(), config.pgPassword(), config.pgPoolSize())
          : new Db(config.dbFile());
      new MigrationRunner(openedDb).migrate();

      long persistedEpoch = HaReplicationServer.loadPersistedHaEpoch(openedDb, config.buildingId());
      long nextEpoch;
      if (promoted) {
        long seen = haStandby == null ? 0L : haStandby.highestSeenEpoch();
        nextEpoch = Math.max(persistedEpoch, seen) + 1L;
      } else {
        nextEpoch = persistedEpoch;
      }

      UserRepo users = new UserRepo(openedDb, clock);
      DeviceRepo devices = new DeviceRepo(openedDb, clock);
      AlertRepo alertRepo = new AlertRepo(openedDb, clock);
      DeliveryRepo deliveryRepo = new DeliveryRepo(openedDb, clock);
      AuditRepo aRepo = new AuditRepo(openedDb, clock);
      RoleGrantRepo grantRepo = new RoleGrantRepo(openedDb, clock);

      PasswordHasher hasher = new Argon2idHasher(config.argon2Iterations(), config.argon2MemoryKib(),
          config.argon2Parallelism());
      ServerStore serverStore = new ServerStore(openedDb, clock, alertRepo, deliveryRepo);
      if (config.seedDemo() && !promoted) {
        Path secretsOut = config.uniqueDeviceSecrets() ? deviceSecretsOutputPath(config) : null;
        serverStore.seedWorld(config.buildingId(), config.devicesPerZone(), hasher,
            config.uniqueDeviceSecrets(), secretsOut, config.includeHardwareBeacon());
      }
      serverStore.ensureRealWorldMetadata(config.buildingId());

      AuditService auditSvc = new AuditService(aRepo);
      EbsStatsServer rmi = new EbsStatsServer(config, sessions, serverStore, aRepo, this::hintsSent);
      StatusFeedService statusSvc = new StatusFeedService(config.buildingId(), serverStore, alertRepo,
          sessions, metrics, clock);
      statusSvc.init();

      RetryPolicy retryPolicy = new RetryPolicy(Math.max(1, config.maxRetries()), config.retryBaseDelayMs());
      fanout = new FanoutEngine(alertRepo, deliveryRepo, sessions, retryPolicy, timers, clock,
          metrics, auditSvc, statusSvc, config.fanoutWorkers());
      fanout.start(ioExecutor);

      TransactionalPublisher publisher = new TransactionalPublisher(openedDb, clock, fanout);
      TargetResolver targets = TargetResolver.of(serverStore.deviceLocations());
      AlertService alertSvc = new AlertService(alertRepo, deliveryRepo, serverStore, publisher, fanout,
          targets, auditSvc, metrics, statusSvc, clock);
      alertSvc.setOnlineDeviceIdsSupplier(() -> {
        java.util.Set<String> onlineIds = new java.util.HashSet<>();
        for (ClientSession s : sessions.deviceSessions()) {
          if (s.deviceId() != null) onlineIds.add(s.deviceId());
        }
        return onlineIds;
      });
      alertSvc.setTargetOnlineOnlyDefault(config.targetOnlineOnly());
      alertSvc.setScopedHintSink(this::sendHint);
      alertSvc.setStateChangeHook(this::notifyHaStateChanged);

      RbacService rbac = new RbacService(grantRepo);
      IncidentService incidents = new IncidentService(serverStore, auditSvc, sessions, clock, rbac);
      SyncService sync = new SyncService(serverStore, clock);
      AuthService auth = new AuthService(users, devices, hasher);
      SensorAutoEscalator sensorAuto = new SensorAutoEscalator(
          config.buildingId(), config.sensorPolicy(), alertSvc, users, statusSvc,
          auditSvc, sessions, timers, clock);
      sensorAuto.setStateChangeHook(this::notifyHaStateChanged);
      statusSvc.setSensorAutoEscalator(sensorAuto);

      OffsiteNotificationService offsiteSvc = new OffsiteNotificationService(
          config.buildingId(), OffsiteConfig.resolveConfigPath(config), auditSvc, clock);
      offsiteSvc.setSystemModeSupplier(sensorAuto::systemMode);
      alertSvc.setOffsiteNotifier(offsiteSvc);

      MessageRouter msgRouter = new MessageRouter(config, auth, rbac, alertSvc, incidents, sync,
          fanout, sessions, serverStore, alertRepo, deliveryRepo, users, auditSvc, statusSvc, clock,
          new AdminService(openedDb, clock, hasher), AuthRateLimiter.defaults(), hintSigner.publicKeyBase64());
      msgRouter.setSensorAutoEscalator(sensorAuto);
      msgRouter.setOffsiteNotifier(offsiteSvc);
      msgRouter.setBridgeClientIps(bridgeClientIps);
      msgRouter.setStateChangeHook(this::notifyHaStateChanged);
      msgRouter.setPostDbResetHook(this::onDatabaseReset);

      TlsGateway tlsGw = new TlsGateway(config, sessions, msgRouter, ioExecutor, clock, auditSvc, metrics, statusSvc);
      SSLContext wsSsl = config.wsTls() ? TlsGateway.sslContext(config) : null;
      StatusFeedServer wsSrv = new StatusFeedServer(config.wsPort(), config.lanStatus(), statusSvc, ioExecutor,
          StatusFeedServer.DEFAULT_HANDSHAKE_TIMEOUT_MS, config.bridgeOrigins(), wsSsl, config.advertiseHost());

      this.haEpoch = nextEpoch;
      this.db = openedDb;
      this.alerts = alertRepo;
      this.deliveries = deliveryRepo;
      this.auditRepo = aRepo;
      this.store = serverStore;
      this.audit = auditSvc;
      this.rmiStats = rmi;
      this.status = statusSvc;
      this.engine = fanout;
      this.alertService = alertSvc;
      this.sensorEscalator = sensorAuto;
      this.offsiteService = offsiteSvc;
      this.router = msgRouter;
      this.gateway = tlsGw;
      this.feedServer = wsSrv;
      if (this.httpApi == null) {
        this.httpApi = new HttpApiServer(config, alertRepo, serverStore, metrics, sessions,
            this::hintsSent, clock, this::haRole, this::lastHaSyncAt, this::haEpoch);
      } else {
        this.httpApi.attachActiveState(alertRepo, serverStore);
      }
    } catch (Exception e) {
      if (fanout != null) fanout.shutdown();
      if (openedDb != null) openedDb.close();
      releasePgLeaderLock();
      throw e;
    }
  }

  /**
   * Resolves the output path for {@code --unique-device-secrets}: sits beside the server
   * keystore (e.g. gitignored {@code certs/demo-device-secrets.json} in production, or inside
   * the test temp directory during tests).
   */
  static Path deviceSecretsOutputPath(ServerConfig config) {
    Path ksParent = config.keystore().toAbsolutePath().getParent();
    return (ksParent == null ? Path.of("certs") : ksParent).resolve("demo-device-secrets.json");
  }

  public void start() throws Exception {
    synchronized (lifecycleLock) {
      if (closing) return;
      if (currentRole == HaRole.STANDBY) {
        startStandby();
      } else {
        startActiveServices(false);
      }
      started = true;
    }
  }

  private void startStandby() throws Exception {
    if (config.httpEnabled()) {
      try {
        LOG.info("HTTP API (STANDBY /healthz) on :{}", httpApi.start(config.httpPort()));
      } catch (Exception e) {
        LOG.warn("HTTP API disabled: {}", e.toString());
      }
    }
    if (config.haPrimaryHost() == null || config.haPrimaryHost().isBlank()) {
      throw new IllegalStateException("haPrimaryHost is required when haRole == STANDBY");
    }
    this.haStandby = new HaStandbyAgent(config, clock, this::promoteFromStandby);
    this.haStandby.start(ioExecutor);
    LOG.info("aegis-server up in STANDBY mode -> primary {}:{} failover={}ms db={}",
        config.haPrimaryHost(), config.haPrimaryPort(), config.haFailoverMs(),
        config.dbDialect() == DbDialect.POSTGRESQL ? config.pgUrl() : config.dbFile());
  }

  private boolean promoteFromStandby() {
    synchronized (lifecycleLock) {
      if (closing || currentRole != HaRole.STANDBY) return false;
      try {
        LOG.warn("Promoting STANDBY node to PROMOTED active primary (db={})",
            config.dbDialect() == DbDialect.POSTGRESQL ? config.pgUrl() : config.dbFile());
        initActiveRuntime(true);
        startActiveServices(true);
        this.haFenced = false;
        LOG.warn("STANDBY promotion complete: TLS {} WS {} role={} epoch={}",
            gateway.port(), feedServer.port(), currentRole, haEpoch);
        return true;
      } catch (PgLeaderLockFencedException e) {
        LOG.warn("STANDBY promotion fenced (staying STANDBY): {}", e.getMessage());
        return false;
      } catch (Exception e) {
        LOG.error("STANDBY promotion failed", e);
        rollbackFailedPromotion();
        return false;
      }
    }
  }

  private void rollbackFailedPromotion() {
    if (gateway != null) { gateway.stop(); gateway = null; }
    if (feedServer != null) { feedServer.stop(); feedServer = null; }
    if (rmiStats != null) { rmiStats.stop(); rmiStats = null; }
    if (webBridge != null) { webBridge.stop(); webBridge = null; }
    if (archiveServer != null) {
      try { archiveServer.close(); } catch (IOException ignored) { }
      archiveServer = null;
    }
    if (discovery != null) { discovery.close(); discovery = null; }
    if (hints != null) { hints.close(); hints = null; }
    if (offsiteService != null) { offsiteService.close(); offsiteService = null; }
    if (engine != null) { engine.shutdown(); engine = null; }
    if (db != null) { db.close(); db = null; }
    releasePgLeaderLock();
  }

  private void startActiveServices(boolean promoted) throws Exception {
    // (8) crash recovery: rebuild the scheduler from durable deliveries BEFORE
    // accepting connections, so reconnecting devices find their queue intact.
    int recovered = new RecoveryScanner(db).recover(engine::recoverEnqueue);
    if (recovered > 0) {
      audit.append(null, "RECOVERY", config.buildingId(), "OK", null,
          Json.obj().put("recoveredDeliveries", recovered));
      LOG.info("recovered {} active deliveries from durable state", recovered);
    }
    if (promoted) {
      audit.append(null, "HA_PROMOTED", config.buildingId(), "OK", null,
          Json.obj()
              .put("epoch", haEpoch)
              .put("previousPrimary", config.haPrimaryHost() + ":" + config.haPrimaryPort())
              .put("recoveredDeliveries", recovered));
    }

    feedServer.start();
    gateway.start();
    startUdpChannels();
    if (config.httpEnabled() && httpApi.port() < 0) {
      try {
        int boundHttp = httpApi.start(config.httpPort());
        LOG.info("HTTP{} API (CAP 1.2 /cap/active, /metrics, /healthz, /updates/*) on :{}",
            httpApi.isTls() ? "S" : "", boundHttp);
      } catch (Exception e) {
        LOG.warn("HTTP API disabled: {}", e.toString());
      }
    }
    if (config.bridgeEnabled()) {
      try {
        webBridge = new WebBridgeServer(config, gateway.port(), store, db, alertService, status, clock,
            this::haRole, this::haEpoch, this::wsPort);
        webBridge.setBridgeClientIps(bridgeClientIps);
        webBridge.setOffsiteNotifier(offsiteService);
        int boundBridgePort = webBridge.start(config.bridgePort());
        feedServer.setDeviceBridge(webBridge.deviceBridge(), this::bridgePort);
        String bindHost = webBridge.isLoopbackOnly() ? "127.0.0.1" : "0.0.0.0";
        String scheme = webBridge.isTls() ? "https" : "http";
        LOG.info("Java HTTP command bridge on {}://{}:{} (-> loopback TLS :{}, mTLS={})",
            scheme, bindHost, boundBridgePort, gateway.port(), config.requireMtls() && webBridge.isTls());
      } catch (Exception e) {
        LOG.warn("Java HTTP bridge disabled: {}", e.toString());
      }
    }
    if (config.rmiEnabled()) {
      try {
        LOG.info("RMI stats (TLS read-only) on rmi+tls://127.0.0.1:{}/{}", rmiStats.start(config.rmiPort()),
            EbsStatsService.NAME);
      } catch (Exception e) {
        LOG.warn("RMI stats disabled: {}", e.toString()); // management view only, never fatal
      }
    }
    if (config.archiveEnabled()) {
      try {
        // Keep AlertArchive strictly loopback-only (never expose unauthenticated archive on LAN),
        // and pass needClientAuth atomically BEFORE bind() to eliminate the startup accept race.
        boolean loopbackOnly = true;
        this.archiveLoopbackOnly = loopbackOnly;
        archiveServer = AlertArchive.serveTls(TlsGateway.sslContext(config), config.archivePort(),
            loopbackOnly, config.requireMtls(), this::snapshotArchive);
        LOG.info("TLS AlertArchive (Bài 6) listening on :{} (loopbackOnly={}, mTLS={})",
            archiveServer.getLocalPort(), loopbackOnly, config.requireMtls());
      } catch (Exception e) {
        LOG.warn("TLS AlertArchive disabled: {}", e.toString());
      }
    }
    if (config.haReplicationEnabled() && !promoted) {
      haServer = new HaReplicationServer(config, db, auditRepo, ioExecutor, timers, clock, haEpoch);
      haServer.start();
    }

    long hb = config.heartbeatIntervalMs();
    timers.scheduleAtFixedRate(this::sweepHeartbeats, hb, hb, TimeUnit.MILLISECONDS);
    timers.scheduleAtFixedRate(this::broadcastHeartbeat, hb, hb, TimeUnit.MILLISECONDS);
    long ttlSweepMs = Math.min(hb, Math.max(100L, config.operatorSessionTtlMs() / 2));
    if (ttlSweepMs < hb) {
      timers.scheduleAtFixedRate(this::sweepOperatorTtl, ttlSweepMs, ttlSweepMs, TimeUnit.MILLISECONDS);
    }
    long preAuthSweepMs = Math.min(hb, Math.max(100L, config.preAuthTimeoutMs() / 2));
    timers.scheduleAtFixedRate(this::sweepPreAuth, preAuthSweepMs, preAuthSweepMs, TimeUnit.MILLISECONDS);
    timers.scheduleAtFixedRate(status::broadcastDelta, config.statusBatchMs(), config.statusBatchMs(),
        TimeUnit.MILLISECONDS);
    timers.scheduleAtFixedRate(this::expireAlerts, 1000, 1000, TimeUnit.MILLISECONDS);
    timers.scheduleAtFixedRate(this::flushMetrics, 30_000, 30_000, TimeUnit.MILLISECONDS);
    if (promoted) {
      currentRole = HaRole.PROMOTED;
    }
    LOG.info("aegis-server up: TLS {} {} {} building {} db {} ({}) role {} epoch {}",
        gateway.port(), config.wsTls() ? "WSS" : "WS", feedServer.port(),
        config.buildingId(), config.dbDialect() == DbDialect.POSTGRESQL ? config.pgUrl() : config.dbFile(),
        config.dbDialect(), currentRole, haEpoch);
  }

  private List<AlertContent> snapshotArchive() {
    ServerStore st = this.store;
    if (st == null) return List.of();
    try {
      return st.recentArchiveAlerts(config.buildingId(), 200);
    } catch (Exception e) {
      LOG.warn("archive snapshot query failed: {}", e.toString());
      return List.of();
    }
  }

  private void notifyHaStateChanged() {
    HaReplicationServer ha = this.haServer;
    if (ha != null) ha.notifyStateChanged();
  }

  /** Resets all in-memory server runtime state immediately after ADMIN_DB_RESET commits. */
  private void onDatabaseReset(String mode) {
    WebBridgeServer bridge = this.webBridge;
    if ("FACTORY".equals(mode) && bridge != null) {
      bridge.onFactoryReset();
    }
    FanoutEngine eng = this.engine;
    if (eng != null) eng.resetState();
    SensorAutoEscalator esc = this.sensorEscalator;
    if (esc != null) esc.resetState();
    metrics.reset();
    AlertService as = this.alertService;
    if (as != null) {
      try {
        as.refreshTargets();
      } catch (SQLException e) {
        LOG.warn("refreshTargets after DB reset failed: {}", e.toString());
      }
    }
    StatusFeedService sf = this.status;
    if (sf != null) {
      try {
        sf.resetAndBroadcastSnapshot();
      } catch (SQLException e) {
        LOG.warn("resetAndBroadcastSnapshot after DB reset failed: {}", e.toString());
      }
    }
    notifyHaStateChanged();
  }

  /** Test hook to shorten DEVICE_HW_TEST timeout in integration tests. */
  void setHwTestTimeoutMsForTest(long timeoutMs) {
    MessageRouter r = this.router;
    if (r != null) r.setHwTestTimeoutMs(timeoutMs);
  }

  /**
   * Bài 7 + Bài 8 on the main path: UDP discovery lets clients find the TLS endpoint, and every
   * committed publish/update emits ONE multicast ALERT_HINT so clients wake up and SYNC over TLS
   * at once. Both are advisory: a LAN that blocks UDP only loses speed, never an alert (TLS push
   * + ACK/retry still deliver), so a failure here is logged, not fatal.
   */
  private void startUdpChannels() {
    String host = config.advertiseHost() != null ? config.advertiseHost() : detectLanAddress();
    if (config.multicastEnabled()) {
      try {
        // send hints out of the interface we advertise, not the OS default (a VPN on some PCs)
        String nif = config.multicastInterface() != null ? config.multicastInterface()
            : MulticastSupport.interfaceToward(host);
        hints = new MulticastHintPublisher(new MulticastConfig(config.multicastGroup(),
            config.multicastPort(), 1, nif, true));
        LOG.info("multicast ALERT_HINT on {}:{} (ttl=1, if={})", config.multicastGroup(),
            config.multicastPort(), nif == null ? "default" : nif);
      } catch (Exception e) {
        LOG.warn("multicast hints disabled: {}", e.toString());
      }
    }
    if (config.discoveryEnabled()) {
      try {
        discovery = new DiscoveryServer(new DiscoveryServer.Config(config.discoveryPort(), host,
            gateway.port(), config.buildingId()));
        discovery.start();
        LOG.info("UDP discovery on :{} advertising {}:{}", discovery.port(), host, gateway.port());
      } catch (Exception e) {
        LOG.warn("UDP discovery disabled: {}", e.toString());
      }
    }
  }

  private void sendHint(String alertId, int revision, Integer floorNumber, String zoneCode) {
    MulticastHintPublisher p = hints;
    if (p == null) return;
    try {
      p.publish(hintSigner.sign(alertId, revision, config.buildingId(), clock.millis(),
          floorNumber, zoneCode));
    } catch (Exception e) {
      LOG.warn("multicast hint send failed alertId={}: {}", alertId, e.toString());
    }
  }

  /** First up, non-virtual, site-local IPv4 (skips loopback, utun/Tailscale, Linux/Docker bridges); else loopback. */
  static String detectLanAddress() {
    List<String> all = detectLanAddresses();
    return all.isEmpty() ? "127.0.0.1" : all.get(0);
  }

  /** All up, non-virtual, site-local IPv4 addresses (skips loopback, utun/Tailscale, Docker/Linux bridges). */
  static List<String> detectLanAddresses() {
    java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
    try {
      for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
        if (!ni.isUp() || ni.isLoopback() || ni.isVirtual()
            || isVirtualOrIgnoredInterface(ni.getName(), ni.getDisplayName())) continue;
        for (InetAddress a : Collections.list(ni.getInetAddresses())) {
          if (a instanceof Inet4Address && a.isSiteLocalAddress()) {
            out.add(a.getHostAddress());
          }
        }
      }
    } catch (Exception e) {
      LOG.warn("LAN address detection failed: {}", e.toString());
    }
    return List.copyOf(out);
  }

  static boolean isVirtualOrIgnoredInterface(String name, String displayName) {
    String lowerName = name == null ? "" : name.toLowerCase(Locale.ROOT);
    String lowerDisplay = displayName == null ? "" : displayName.toLowerCase(Locale.ROOT);
    return lowerName.startsWith("utun")
        || lowerName.startsWith("bridge")
        || lowerName.startsWith("vmnet")
        || lowerName.startsWith("docker")
        || lowerName.startsWith("br-")
        || lowerName.startsWith("veth")
        || lowerName.startsWith("virbr")
        || lowerName.startsWith("podman")
        || lowerName.startsWith("cni")
        || lowerName.startsWith("flannel")
        || lowerDisplay.contains("virtual");
  }

  public long hintsSent() { MulticastHintPublisher p = hints; return p == null ? 0 : p.packetsSent(); }
  public int httpPort() { return httpApi != null && config.httpEnabled() ? httpApi.port() : -1; }
  public boolean isHttpApiTls() { return httpApi != null && httpApi.isTls(); }
  public int bridgePort() { WebBridgeServer b = webBridge; return b == null ? -1 : b.port(); }
  public boolean isWebBridgeLoopbackOnly() { WebBridgeServer b = webBridge; return b == null || b.isLoopbackOnly(); }
  public boolean isWebBridgeTls() { WebBridgeServer b = webBridge; return b != null && b.isTls(); }
  WebBridgeServer webBridgeForTest() { return webBridge; }
  void setHaAuthTimeoutMsForTest(long timeoutMs) {
    HaReplicationServer h = this.haServer;
    if (h != null) h.setAuthTimeoutMsForTest(timeoutMs);
  }
  int haActiveConnectionsForTest() {
    HaReplicationServer h = this.haServer;
    return h == null ? 0 : h.activeConnections();
  }
  void setStatusHandshakeTimeoutMsForTest(int timeoutMs) {
    StatusFeedServer f = this.feedServer;
    if (f != null) f.setHandshakeTimeoutMsForTest(timeoutMs);
  }
  int statusPendingUpgradesForTest() {
    StatusFeedServer f = this.feedServer;
    return f == null ? 0 : f.pendingUpgrades();
  }
  public int rmiPort() { EbsStatsServer r = rmiStats; return r != null && config.rmiEnabled() ? r.port() : -1; }
  public int discoveryPort() { DiscoveryServer d = discovery; return d == null ? -1 : d.port(); }
  public int archivePort() { SSLServerSocket s = archiveServer; return s == null ? -1 : s.getLocalPort(); }
  public boolean isArchiveLoopbackOnly() { return archiveLoopbackOnly; }
  public int haPort() { HaReplicationServer h = haServer; return h == null ? -1 : h.port(); }
  public HaRole haRole() { return currentRole; }
  public long haEpoch() { return currentRole == HaRole.STANDBY ? haHighestSeenEpoch() : haEpoch; }
  public long haHighestSeenEpoch() { HaStandbyAgent a = haStandby; return a == null ? haEpoch : a.highestSeenEpoch(); }
  public boolean haStaleEpochRejected() { HaStandbyAgent a = haStandby; return a != null && a.isStaleEpochRejected(); }
  public long haStaleEpochRejections() { HaStandbyAgent a = haStandby; return a == null ? 0L : a.staleEpochRejections(); }
  public boolean haFenced() { return haFenced; }
  public boolean holdsPgLeaderLock() { return pgLeaderLockHeld; }
  public Instant lastHaSyncAt() { HaStandbyAgent a = haStandby; return a == null ? null : a.lastSyncAt(); }
  public String haLastAuditHeadHash() { HaStandbyAgent a = haStandby; return a == null ? null : a.lastAuditHeadHash(); }
  public long haSnapshotsReceived() { HaStandbyAgent a = haStandby; return a == null ? 0 : a.snapshotsReceived(); }
  public boolean haAuthRejected() { HaStandbyAgent a = haStandby; return a != null && a.isAuthRejected(); }
  public boolean haTlsError() { HaStandbyAgent a = haStandby; return a != null && a.isTlsError(); }

  /** Test hook simulating a Primary&lt;-&gt;Standby HA network partition while keeping Primary active. */
  void stopHaReplicationForTest() {
    HaReplicationServer h = this.haServer;
    if (h != null) h.stop();
  }

  private void sweepHeartbeats() {
    try {
      List<ClientSession> suspects = sessions.sweep(clock, config.heartbeatIntervalMs(),
          config.heartbeatMaxMissed());
      for (ClientSession s : suspects) {
        audit.append(s.kind() == ClientSession.Kind.DEVICE ? s.deviceId() : s.userId(),
            "HEARTBEAT_SUSPECT", s.sessionId(), "SUSPECT", null,
            Json.obj().put("missed", config.heartbeatMaxMissed()));
        LOG.info("heartbeat suspect session={} device={}", s.sessionId(), s.deviceId());
        s.close();
      }
      sweepOperatorTtl();
    } catch (RuntimeException e) {
      LOG.warn("heartbeat sweep failed", e);
    }
  }

  private void sweepPreAuth() {
    try {
      List<ClientSession> expired = sessions.sweepExpiredPreAuth(clock, config.preAuthTimeoutMs());
      for (ClientSession s : expired) {
        if (s.isClosed() || s.isAuthenticated()) continue;
        AuditService a = this.audit;
        if (a != null) {
          a.append(null, "PRE_AUTH_EXPIRED", s.sessionId(), "DISCONNECTED", null,
              Json.obj().put("reason", "sweep").put("ttlMs", config.preAuthTimeoutMs()));
        }
        LOG.info("pre-auth session expired session={} reason=sweep", s.sessionId());
        s.close();
      }
    } catch (RuntimeException e) {
      LOG.warn("pre-auth sweep failed", e);
    }
  }

  private void sweepOperatorTtl() {
    try {
      List<ClientSession> expired = sessions.sweepExpiredOperators(clock, config.operatorSessionTtlMs());
      for (ClientSession s : expired) {
        if (s.isClosed()) continue;
        AuditService a = this.audit;
        if (a != null) {
          a.append(s.userId(), "SESSION_TTL_EXPIRED", s.sessionId(), "DISCONNECTED", null,
              Json.obj().put("ttlMs", config.operatorSessionTtlMs())
                  .put("role", s.role() == null ? "" : s.role().name()));
        }
        LOG.info("operator session TTL expired session={} user={}", s.sessionId(), s.userId());
        s.close();
      }
    } catch (RuntimeException e) {
      LOG.warn("operator TTL sweep failed", e);
    }
  }

  private void broadcastHeartbeat() {
    try {
      Envelope hb = new Envelope(Protocol.VERSION, "HEARTBEAT", Json.uuid(), null,
          Json.ts(clock.instant()),
          Json.obj().put("intervalMs", config.heartbeatIntervalMs()));
      for (ClientSession s : sessions.all()) {
        if (s.isAuthenticated() && !s.isClosed()) {
          s.send(Priority.CRITICAL, hb);
        }
      }
    } catch (RuntimeException e) {
      LOG.warn("heartbeat broadcast failed", e);
    }
  }

  private void expireAlerts() {
    try {
      List<String> expired = store.expireOverdue();
      for (String alertId : expired) {
        engine.cancelAlert(alertId);
        pushExpiry(alertId);
        audit.append(null, "ALERT_EXPIRED", alertId, "EXPIRED", null);
      }
      if (!expired.isEmpty()) {
        status.alertsChanged();
        notifyHaStateChanged();
      }
    } catch (Exception e) {
      LOG.warn("expiry sweep failed", e);
    }
  }

  /** Same CANCEL_PUSH a cancel sends; offline devices get the tombstone on SYNC. */
  private void pushExpiry(String alertId) throws java.sql.SQLException {
    var alert = alerts.findById(alertId).orElseThrow();
    var payload = Json.obj().put("alertId", alertId).put("revision", alert.currentRevision())
        .put("reason", "expired").put("simulation", true);
    var push = new aegis.protocol.Envelope(aegis.protocol.Protocol.VERSION, "CANCEL_PUSH",
        Json.uuid(), null, Json.ts(java.time.Instant.now()), payload);
    engine.fanoutControl(alert.priority(), push, deliveries.findByAlert(alertId).stream()
        .map(aegis.persistence.Delivery::deviceId).distinct().toList());
  }

  private void flushMetrics() {
    try {
      store.insertMetricSample("delivery_latency_p50", metrics.p50(), "ms", null);
      store.insertMetricSample("delivery_latency_p95", metrics.p95(), "ms", null);
      store.insertMetricSample("delivery_latency_p99", metrics.p99(), "ms", null);
      store.insertMetricSample("transport_retries", metrics.retryCount(), "count", null);
    } catch (Exception e) {
      LOG.warn("metrics flush failed", e);
    }
  }

  public int tlsPort() { TlsGateway g = gateway; return g == null ? -1 : g.port(); }
  public int wsPort() { StatusFeedServer f = feedServer; return f == null ? -1 : f.port(); }
  public SessionRegistry sessions() { return sessions; }
  public MetricsRegistry metrics() { return metrics; }
  public StatusFeedService statusFeed() { return status; }
  public FanoutEngine engine() { return engine; }
  public ServerStore store() { return store; }
  public Db db() { return db; }
  public ServerConfig config() { return config; }
  public SensorAutoEscalator sensorEscalator() { return sensorEscalator; }
  public OffsiteNotificationService offsiteService() { return offsiteService; }
  AuditRepo.ChainVerification verifyAuditChain() throws SQLException {
    return auditRepo.verifyChain();
  }
  public boolean isStarted() { return started; }

  @Override
  public void close() {
    Db dbToClose;
    synchronized (lifecycleLock) {
      closing = true;
      started = false;
      if (sensorEscalator != null) sensorEscalator.shutdown();
      if (offsiteService != null) offsiteService.close();
      if (haStandby != null) haStandby.stop();
      if (haServer != null) haServer.stop();
      if (gateway != null) gateway.stop();
      if (feedServer != null) feedServer.stop();
      if (rmiStats != null) rmiStats.stop();
      if (httpApi != null) httpApi.stop();
      if (webBridge != null) webBridge.stop();
      if (archiveServer != null) {
        try { archiveServer.close(); } catch (IOException ignored) { }
      }
      if (discovery != null) discovery.close();
      if (hints != null) hints.close();
      if (engine != null) engine.shutdown();
      timers.shutdownNow();
      ioExecutor.shutdown();
      sessions.closeAll();
      dbToClose = this.db;
      this.db = null;
    }
    // Release lifecycleLock BEFORE awaiting ioExecutor so any racing promoteFromStandby()
    // waiting on lifecycleLock wakes immediately and observes closing == true (P2-3).
    try {
      ioExecutor.awaitTermination(3, TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
    if (dbToClose != null) dbToClose.close();
    // Release the session-held PostgreSQL advisory lock LAST, after all active services and DB
    // pools are closed, so no trailing write can occur after another node acquires leadership.
    releasePgLeaderLock();
  }
}
