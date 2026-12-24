package aegis.server;

import aegis.core.RetryPolicy;
import aegis.core.TargetResolver;
import aegis.persistence.AlertRepo;
import aegis.persistence.AuditRepo;
import aegis.persistence.Db;
import aegis.persistence.DeviceRepo;
import aegis.persistence.DeliveryRepo;
import aegis.persistence.MigrationRunner;
import aegis.persistence.RecoveryScanner;
import aegis.persistence.RoleGrantRepo;
import aegis.persistence.TransactionalPublisher;
import aegis.persistence.UserRepo;
import aegis.protocol.Envelope;
import aegis.protocol.Priority;
import aegis.protocol.Protocol;
import aegis.networklab.DiscoveryServer;
import aegis.networklab.HintSigner;
import aegis.networklab.MulticastConfig;
import aegis.networklab.MulticastHintPublisher;
import aegis.networklab.MulticastSupport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.time.Clock;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Wires the whole engine and owns its lifecycle:
 * migrate -&gt; seed -&gt; RecoveryScanner rebuild -&gt; WS feed + TLS gateway +
 * heartbeat/retry/status/expiry timers. Close stops accepting, drains sessions
 * and shuts the executors down; durable state survives for the next recovery.
 */
public final class AegisServer implements AutoCloseable {
  private static final Logger LOG = LoggerFactory.getLogger(AegisServer.class);

  private final ServerConfig config;
  private final Clock clock = Clock.systemUTC();
  private final Db db;
  private final AlertRepo alerts;
  private final DeliveryRepo deliveries;
  private final SessionRegistry sessions = new SessionRegistry();
  private final MetricsRegistry metrics = new MetricsRegistry();
  private final ScheduledExecutorService timers;
  private final ExecutorService ioExecutor;
  private final FanoutEngine engine;
  private final TlsGateway gateway;
  private final StatusFeedServer feedServer;
  private final StatusFeedService status;
  private final ServerStore store;
  private final AuditService audit;
  private volatile boolean started = false;
  private volatile MulticastHintPublisher hints;
  private volatile DiscoveryServer discovery;
  private final EbsStatsServer rmiStats;
  private final HintSigner hintSigner = new HintSigner();
  private final HttpApiServer httpApi;
  private final AlertService alertService;
  private volatile WebBridgeServer webBridge;

  public AegisServer(ServerConfig config) throws Exception {
    this.config = config;
    this.db = new Db(config.dbFile());
    new MigrationRunner(db).migrate();

    UserRepo users = new UserRepo(db, clock);
    DeviceRepo devices = new DeviceRepo(db, clock);
    this.alerts = new AlertRepo(db, clock);
    this.deliveries = new DeliveryRepo(db, clock);
    AuditRepo auditRepo = new AuditRepo(db, clock);
    RoleGrantRepo grantRepo = new RoleGrantRepo(db, clock);

    PasswordHasher hasher = new Argon2idHasher(config.argon2Iterations(), config.argon2MemoryKib(),
        config.argon2Parallelism());
    this.store = new ServerStore(db, clock, alerts, deliveries);
    if (config.seedDemo()) {
      store.seedWorld(config.buildingId(), config.devicesPerZone(), hasher);
    }
    store.ensureRealWorldMetadata(config.buildingId());
    this.audit = new AuditService(auditRepo);
    this.rmiStats = new EbsStatsServer(config, sessions, store, auditRepo, this::hintsSent);
    this.httpApi = new HttpApiServer(config, alerts, store, metrics, sessions, this::hintsSent, clock);
    this.status = new StatusFeedService(config.buildingId(), store, alerts, sessions, metrics, clock);
    status.init();

    ThreadFactory timerFactory = new ThreadFactory() {
      private final AtomicInteger n = new AtomicInteger();
      @Override public Thread newThread(Runnable r) {
        Thread t = new Thread(r, "aegis-timer-" + n.incrementAndGet());
        t.setDaemon(true);
        return t;
      }
    };
    this.timers = Executors.newScheduledThreadPool(2, timerFactory);
    this.ioExecutor = Executors.newVirtualThreadPerTaskExecutor();

    RetryPolicy retryPolicy = new RetryPolicy(Math.max(1, config.maxRetries()), config.retryBaseDelayMs());
    this.engine = new FanoutEngine(alerts, deliveries, sessions, retryPolicy, timers, clock,
        metrics, audit, status);
    engine.start(ioExecutor);

    TransactionalPublisher publisher = new TransactionalPublisher(db, clock, engine);
    TargetResolver targets = TargetResolver.of(store.deviceLocations());
    this.alertService = new AlertService(alerts, deliveries, store, publisher, engine,
        targets, audit, metrics, status, clock);
    alertService.setScopedHintSink(this::sendHint);
    RbacService rbac = new RbacService(grantRepo);
    IncidentService incidents = new IncidentService(store, audit, sessions, clock, rbac);
    SyncService sync = new SyncService(store, clock);
    AuthService auth = new AuthService(users, devices, hasher);
    MessageRouter router = new MessageRouter(config, auth, rbac, alertService, incidents, sync,
        engine, sessions, store, alerts, deliveries, users, audit, status, clock,
        new AdminService(db, clock, hasher), AuthRateLimiter.defaults(), hintSigner.publicKeyBase64());

    this.gateway = new TlsGateway(config, sessions, router, ioExecutor, clock, audit, metrics, status);
    this.feedServer = new StatusFeedServer(config.wsPort(), config.lanStatus(), status, ioExecutor);
  }

  public void start() throws Exception {
    // (8) crash recovery: rebuild the scheduler from durable deliveries BEFORE
    // accepting connections, so reconnecting devices find their queue intact.
    int recovered = new RecoveryScanner(db).recover(engine::recoverEnqueue);
    if (recovered > 0) {
      audit.append(null, "RECOVERY", config.buildingId(), "OK", null,
          Json.obj().put("recoveredDeliveries", recovered));
      LOG.info("recovered {} active deliveries from durable state", recovered);
    }
    feedServer.start();
    gateway.start();
    startUdpChannels();
    if (config.httpEnabled()) {
      try {
        LOG.info("HTTP API (CAP 1.2 /cap/active, /metrics, /healthz) on :{}", httpApi.start(config.httpPort()));
      } catch (Exception e) {
        LOG.warn("HTTP API disabled: {}", e.toString());
      }
    }
    if (config.bridgeEnabled()) {
      try {
        webBridge = new WebBridgeServer(config, gateway.port(), store, db, alertService, status, clock);
        LOG.info("Java HTTP command bridge on http://127.0.0.1:{} (-> loopback TLS :{})",
            webBridge.start(config.bridgePort()), gateway.port());
      } catch (Exception e) {
        LOG.warn("Java HTTP bridge disabled: {}", e.toString());
      }
    }
    if (config.rmiEnabled()) {
      try {
        LOG.info("RMI stats (read-only) on rmi://127.0.0.1:{}/{}", rmiStats.start(config.rmiPort()),
            EbsStatsService.NAME);
      } catch (Exception e) {
        LOG.warn("RMI stats disabled: {}", e.toString()); // management view only, never fatal
      }
    }

    long hb = config.heartbeatIntervalMs();
    timers.scheduleAtFixedRate(this::sweepHeartbeats, hb, hb, TimeUnit.MILLISECONDS);
    timers.scheduleAtFixedRate(this::broadcastHeartbeat, hb, hb, TimeUnit.MILLISECONDS);
    timers.scheduleAtFixedRate(status::broadcastDelta, config.statusBatchMs(), config.statusBatchMs(),
        TimeUnit.MILLISECONDS);
    timers.scheduleAtFixedRate(this::expireAlerts, 1000, 1000, TimeUnit.MILLISECONDS);
    timers.scheduleAtFixedRate(this::flushMetrics, 30_000, 30_000, TimeUnit.MILLISECONDS);
    started = true;
    LOG.info("aegis-server up: TLS {} WS {} building {} db {}",
        gateway.port(), feedServer.port(), config.buildingId(), config.dbFile());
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

  /** First up, non-virtual, site-local IPv4 (skips loopback, utun/Tailscale, bridges); else loopback. */
  static String detectLanAddress() {
    try {
      for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
        String name = ni.getName().toLowerCase();
        if (!ni.isUp() || ni.isLoopback() || ni.isVirtual() || name.startsWith("utun")
            || name.startsWith("bridge") || name.startsWith("vmnet") || name.startsWith("docker")
            || ni.getDisplayName().toLowerCase().contains("virtual")) continue;
        for (InetAddress a : Collections.list(ni.getInetAddresses())) {
          if (a instanceof Inet4Address && a.isSiteLocalAddress()) return a.getHostAddress();
        }
      }
    } catch (Exception e) {
      LOG.warn("LAN address detection failed: {}", e.toString());
    }
    return "127.0.0.1";
  }

  public long hintsSent() { MulticastHintPublisher p = hints; return p == null ? 0 : p.packetsSent(); }
  public int httpPort() { return config.httpEnabled() ? httpApi.port() : -1; }
  public int bridgePort() { WebBridgeServer b = webBridge; return b == null ? -1 : b.port(); }
  public int rmiPort() { return config.rmiEnabled() ? rmiStats.port() : -1; }
  public int discoveryPort() { DiscoveryServer d = discovery; return d == null ? -1 : d.port(); }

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
    } catch (RuntimeException e) {
      LOG.warn("heartbeat sweep failed", e);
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

  public int tlsPort() { return gateway.port(); }
  public int wsPort() { return feedServer.port(); }
  public SessionRegistry sessions() { return sessions; }
  public MetricsRegistry metrics() { return metrics; }
  public StatusFeedService statusFeed() { return status; }
  public FanoutEngine engine() { return engine; }
  public ServerStore store() { return store; }
  public Db db() { return db; }
  public ServerConfig config() { return config; }
  public boolean isStarted() { return started; }

  @Override
  public void close() {
    started = false;
    gateway.stop();
    feedServer.stop();
    rmiStats.stop();
    httpApi.stop();
    if (webBridge != null) webBridge.stop();
    if (discovery != null) discovery.close();
    if (hints != null) hints.close();
    engine.shutdown();
    timers.shutdownNow();
    ioExecutor.shutdown();
    try {
      ioExecutor.awaitTermination(3, TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
    sessions.closeAll();
  }
}
