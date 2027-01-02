package aegis.server;

import aegis.persistence.AuditRepo;
import aegis.protocol.Envelope;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsParameters;
import com.sun.net.httpserver.HttpsServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Built-in Java HTTP bridge (default loopback {@code 127.0.0.1:9445}) replacing the former
 * Python {@code web-operator-bridge.py}. Every operator and admin command is forwarded over a
 * real pinned loopback TLS EBSP/2.0 socket ({@link LoopbackEbspClient}) to {@code 127.0.0.1:tlsPort},
 * keeping 100% of authorization, rate-limiting and audit enforcement inside {@link MessageRouter}.
 */
final class WebBridgeServer {
  private static final Logger LOG = LoggerFactory.getLogger(WebBridgeServer.class);
  private static final int MAX_BODY = 65_536;
  private static final long ADMIN_TTL_MS = 30 * 60_000L;
  private static final long CLEANUP_INTERVAL_SEC = 60L;
  private static final SecureRandom RANDOM = new SecureRandom();
  private static final Pattern SECRET_RE = Pattern.compile(
      "(?i)(\"?(?:one[_-]?time[_-]?)?(?:password(?:_hash|Hash)?|credential(?:_hash|Hash)?|secret|token|bot[_-]?token|keyB64|api[_-]?key)\"?\\s*[=:]\\s*)(?:\"[^\"]*\"|'[^']*'|[^\\s,;}]+)");
  private static final Pattern ARGON2_RE = Pattern.compile(
      "\\$argon2(?:id|i|d)\\$(?:v=\\d+\\$)?[A-Za-z0-9_=,-]+\\$[A-Za-z0-9+/=_-]+(?:\\$[A-Za-z0-9+/=_-]+)?|\\$argon2(?:id|i|d)\\$[^\\s\"';}]+");
  private static final Pattern ZONE_WITH_FLOOR_RE = Pattern.compile("(?i)^F(\\d{1,2})-[A-D]$");
  private static final Pattern SAFE_ASSET_REL_RE = Pattern.compile("^[A-Za-z0-9._/-]+$");

  private final ServerConfig config;
  private final int tlsPort;
  private final ServerStore store;
  private final aegis.persistence.Db db;
  private final AuditRepo auditRepo;
  private final AlertService alertService;
  private final StatusFeedService status;
  private final PostIncidentReportBuilder reportBuilder;
  private final Clock clock;
  private final Supplier<HaRole> roleSupplier;
  private final LongSupplier haEpochSupplier;
  private final IntSupplier wsPortSupplier;
  private final Set<String> allowedOrigins;
  private volatile Set<String> allowedHosts;
  private volatile Map<Integer, InetAddress> bridgeClientIps;
  private volatile OffsiteNotificationService offsiteNotifier;
  private volatile Function<HttpExchange, InetAddress> clientIpResolver =
      ex -> ex.getRemoteAddress() == null ? null : ex.getRemoteAddress().getAddress();
  private final AuthRateLimiter bridgeAuthLimiter = AuthRateLimiter.defaults();
  private final Map<String, AdminSession> adminSessions = new ConcurrentHashMap<>();
  static final int MAX_ADMIN_SESSIONS = 32;
  private final AtomicLong adminSessionSeq = new AtomicLong();
  /** Bearer operator sessions (POST /api/operator/login), TTL 30m, cap 32 (max 8 per user). */
  private final Map<String, AdminSession> operatorSessions = new ConcurrentHashMap<>();
  static final int MAX_OPERATOR_SESSIONS = 32;
  static final int MAX_OPERATOR_SESSIONS_PER_USER = 8;
  private static final long OPERATOR_TTL_MS = 30 * 60_000L;
  private final AtomicLong operatorSessionSeq = new AtomicLong();
  /** Roll-call read sessions reused across /api/alert-status polls (no Argon2id/audit per poll). */
  private final Map<String, OperatorReadSession> operatorReadSessions = new ConcurrentHashMap<>();
  static final int OPERATOR_READ_MAX = 16;
  static final long OPERATOR_READ_TTL_MS = 5 * 60_000L;
  /** Per-process random key: cached password digests are HMACs, never raw/unsalted hashes. */
  private final byte[] readSessionKey = new byte[32];

  private SSLContext ssl;
  private JavaFleetManager fleet;
  private WebDeviceBridgeRegistry deviceBridge;
  private HttpServer http;
  private ExecutorService executor;
  private ScheduledExecutorService janitor;

  private record AdminSession(String token, LoopbackEbspClient client, String username,
                              String role, long seq, long expiresAtMs) {}

  private record OperatorReadSession(String username, byte[] secretDigest, LoopbackEbspClient client,
                                     long expiresAtMs) {}

  WebBridgeServer(ServerConfig config, int tlsPort, ServerStore store, aegis.persistence.Db db,
                  AlertService alertService, StatusFeedService status, Clock clock) {
    this(config, tlsPort, store, db, alertService, status, clock, config::haRole, () -> 1L);
  }

  WebBridgeServer(ServerConfig config, int tlsPort, ServerStore store, aegis.persistence.Db db,
                  AlertService alertService, StatusFeedService status, Clock clock,
                  Supplier<HaRole> roleSupplier) {
    this(config, tlsPort, store, db, alertService, status, clock, roleSupplier, () -> 1L);
  }

  WebBridgeServer(ServerConfig config, int tlsPort, ServerStore store, aegis.persistence.Db db,
                  AlertService alertService, StatusFeedService status, Clock clock,
                  Supplier<HaRole> roleSupplier, LongSupplier haEpochSupplier) {
    this(config, tlsPort, store, db, alertService, status, clock, roleSupplier, haEpochSupplier,
        config::wsPort);
  }

  WebBridgeServer(ServerConfig config, int tlsPort, ServerStore store, aegis.persistence.Db db,
                  AlertService alertService, StatusFeedService status, Clock clock,
                  Supplier<HaRole> roleSupplier, LongSupplier haEpochSupplier,
                  IntSupplier wsPortSupplier) {
    this.config = config;
    this.tlsPort = tlsPort;
    this.store = store;
    this.db = db;
    this.auditRepo = new AuditRepo(db, clock);
    this.alertService = alertService;
    this.status = status;
    this.reportBuilder = new PostIncidentReportBuilder(db, store, this.auditRepo, status, clock, config.buildingId());
    this.clock = clock;
    this.roleSupplier = roleSupplier == null ? config::haRole : roleSupplier;
    this.haEpochSupplier = haEpochSupplier == null ? () -> 1L : haEpochSupplier;
    this.wsPortSupplier = wsPortSupplier == null ? config::wsPort : wsPortSupplier;
    this.allowedOrigins = parseOrigins(config.bridgeOrigins());
    this.allowedHosts = OriginPolicy.buildAllowedHosts(!isLoopbackOnly(), this.allowedOrigins, config.advertiseHost());
    RANDOM.nextBytes(readSessionKey);
  }

  void setBridgeClientIps(Map<Integer, InetAddress> map) {
    this.bridgeClientIps = map;
  }

  void setOffsiteNotifier(OffsiteNotificationService offsite) {
    this.offsiteNotifier = offsite;
  }

  void setClientIpResolverForTest(Function<HttpExchange, InetAddress> resolver) {
    this.clientIpResolver = resolver == null
        ? (ex -> ex.getRemoteAddress() == null ? null : ex.getRemoteAddress().getAddress())
        : resolver;
  }

  private InetAddress remoteClientIp(HttpExchange ex) {
    return clientIpResolver.apply(ex);
  }

  /**
   * Keeps WebBridgeServer loopback-only whenever {@code --lan-status} is off OR
   * {@code --require-mtls} is enabled without {@code --ws-tls} (blocks cleartext LAN bypass).
   */
  boolean isLoopbackOnly() {
    return !config.lanStatus() || (config.requireMtls() && !config.wsTls());
  }

  boolean isTls() {
    return config.wsTls();
  }

  private static Set<String> parseOrigins(String raw) {
    Set<String> out = new LinkedHashSet<>();
    if (raw == null || raw.isBlank()) {
      out.add("http://localhost:5173");
      out.add("http://127.0.0.1:5173");
      return out;
    }
    for (String part : raw.split(",")) {
      String norm = normalizeOrigin(part);
      if (!norm.isEmpty()) out.add(norm);
    }
    if (out.isEmpty()) {
      out.add("http://localhost:5173");
      out.add("http://127.0.0.1:5173");
    }
    return out;
  }

  private static String normalizeOrigin(String origin) {
    if (origin == null) return "";
    String s = origin.trim().toLowerCase(java.util.Locale.ROOT);
    while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
    return s;
  }

  /** Extracts a Bearer token case-insensitively ({@code Bearer }, {@code bearer }, etc.), or null if absent. */
  private static String extractBearerToken(HttpExchange ex) {
    String auth = ex.getRequestHeaders().getFirst("Authorization");
    if (auth == null || auth.length() < 7 || !auth.regionMatches(true, 0, "Bearer ", 0, 7)) {
      return null;
    }
    return auth.substring(7).trim();
  }

  int start(int port) throws Exception {
    this.ssl = LoopbackEbspClient.pinnedContext(config);
    this.executor = Executors.newVirtualThreadPerTaskExecutor();
    this.janitor = Executors.newSingleThreadScheduledExecutor(r -> {
      Thread t = new Thread(r, "aegis-bridge-janitor");
      t.setDaemon(true);
      return t;
    });
    this.janitor.scheduleAtFixedRate(this::cleanupAdminSessions,
        CLEANUP_INTERVAL_SEC, CLEANUP_INTERVAL_SEC, TimeUnit.SECONDS);
    this.fleet = new JavaFleetManager(ssl, tlsPort, store, db, alertService, status, executor,
        clock, config.buildingId());
    this.deviceBridge = new WebDeviceBridgeRegistry(ssl, tlsPort, clock, bridgeClientIps);
    boolean loopbackOnly = isLoopbackOnly();
    if (config.lanStatus() && config.requireMtls() && !config.wsTls()) {
      LOG.warn("--require-mtls without --ws-tls: keeping WebBridgeServer loopback-only (127.0.0.1)");
    }
    this.allowedHosts = OriginPolicy.buildAllowedHosts(!loopbackOnly, this.allowedOrigins, config.advertiseHost());
    InetSocketAddress bindAddr = loopbackOnly
        ? new InetSocketAddress(InetAddress.getLoopbackAddress(), port)
        : new InetSocketAddress(port);
    if (config.wsTls()) {
      SSLContext serverSsl = TlsGateway.sslContext(config);
      HttpsServer https = HttpsServer.create(bindAddr, 64);
      https.setHttpsConfigurator(new HttpsConfigurator(serverSsl) {
        @Override
        public void configure(HttpsParameters params) {
          SSLParameters sslParams = getSSLContext().getDefaultSSLParameters();
          sslParams.setNeedClientAuth(config.requireMtls());
          params.setSSLParameters(sslParams);
        }
      });
      this.http = https;
    } else {
      this.http = HttpServer.create(bindAddr, 64);
    }
    this.http.setExecutor(executor);
    this.http.createContext("/", this::handle);
    this.http.start();
    return this.http.getAddress().getPort();
  }

  int port() { return http == null ? -1 : http.getAddress().getPort(); }
  WebDeviceBridgeRegistry deviceBridge() { return deviceBridge; }

  /** Stops any running simulation fleet and closes web device sessions after a FACTORY DB reset. */
  void onFactoryReset() {
    if (fleet != null) fleet.stopWithoutRestoringFlags();
    if (deviceBridge != null) deviceBridge.closeAll();
  }

  void stop() {
    if (http != null) http.stop(0);
    if (janitor != null) janitor.shutdownNow();
    if (fleet != null) fleet.stop();
    if (deviceBridge != null) deviceBridge.closeAll();
    for (AdminSession s : adminSessions.values()) s.client().close();
    adminSessions.clear();
    for (AdminSession s : operatorSessions.values()) s.client().close();
    operatorSessions.clear();
    for (OperatorReadSession s : operatorReadSessions.values()) s.client().close();
    operatorReadSessions.clear();
    if (executor != null) executor.shutdownNow();
  }

  void cleanupAdminSessions() {
    long now = clock.millis();
    if (deviceBridge != null) deviceBridge.cleanupExpired();
    for (Map.Entry<String, AdminSession> entry : adminSessions.entrySet()) {
      AdminSession s = entry.getValue();
      if (now >= s.expiresAtMs() || s.client().isClosed()) {
        if (adminSessions.remove(entry.getKey(), s)) {
          s.client().close();
        }
      }
    }
    for (Map.Entry<String, AdminSession> entry : operatorSessions.entrySet()) {
      AdminSession s = entry.getValue();
      if (now >= s.expiresAtMs() || s.client().isClosed()) {
        if (operatorSessions.remove(entry.getKey(), s)) {
          s.client().close();
        }
      }
    }
    for (Map.Entry<String, OperatorReadSession> entry : operatorReadSessions.entrySet()) {
      OperatorReadSession s = entry.getValue();
      if (now >= s.expiresAtMs() || s.client().isClosed()) {
        if (operatorReadSessions.remove(entry.getKey(), s)) {
          s.client().close();
        }
      }
    }
  }

  private void handle(HttpExchange ex) {
    try {
      String origin = ex.getRequestHeaders().getFirst("Origin");
      String hostHeader = ex.getRequestHeaders().getFirst("Host");
      if (hostHeader != null && !hostHeader.isBlank()
          && !OriginPolicy.isAllowedHost(hostHeader, allowedHosts)) {
        sendJson(ex, 403, Json.obj().put("ok", false).put("error", "host not allowed"));
        return;
      }
      addCors(ex, origin, hostHeader);
      String method = ex.getRequestMethod();
      if ("OPTIONS".equalsIgnoreCase(method)) {
        ex.sendResponseHeaders(204, -1);
        return;
      }
      String path = ex.getRequestURI().getPath();
      String rawPath = ex.getRequestURI().getRawPath();
      Map<String, String> query = parseQuery(ex.getRequestURI().getRawQuery());
      if ("GET".equalsIgnoreCase(method)) {
        routeGet(ex, path, rawPath, query);
      } else if ("POST".equalsIgnoreCase(method)) {
        if (ex.getRequestHeaders().containsKey("Origin")) {
          if (!OriginPolicy.isAllowed(origin, hostHeader, allowedOrigins, -1, allowedHosts, config.wsTls())) {
            sendJson(ex, 403, Json.obj().put("ok", false).put("error", "origin not allowed"));
            return;
          }
        }
        JsonNode body = readJsonBody(ex);
        routePost(ex, path, body);
      } else {
        sendJson(ex, 405, Json.obj().put("ok", false).put("error", "method not allowed"));
      }
    } catch (BadRequest e) {
      safeSendJson(ex, 400, Json.obj().put("ok", false).put("error", scrub(e.getMessage())));
    } catch (WebDeviceBridgeRegistry.BeaconForbiddenException e) {
      safeSendJson(ex, 403, Json.obj().put("ok", false).put("code", "FORBIDDEN")
          .put("error", scrub(e.getMessage())));
    } catch (WebDeviceBridgeRegistry.CapacityExceededException e) {
      safeSendJson(ex, 503, Json.obj().put("ok", false).put("code", "CAPACITY_EXCEEDED")
          .put("error", scrub(e.getMessage())));
    } catch (LoopbackEbspClient.AuthFailure e) {
      if (!"RATE_LIMITED".equals(e.code)) {
        bridgeAuthLimiter.recordFailure(remoteClientIp(ex));
      }
      int code = "RATE_LIMITED".equals(e.code) ? 429 : 401;
      ObjectNode err = Json.obj().put("ok", false).put("code", e.code)
          .put("error", "authentication rejected: " + e.code);
      if (e.retryAfterSeconds > 0) err.put("retryAfterSeconds", e.retryAfterSeconds);
      safeSendJson(ex, code, err);
    } catch (Exception e) {
      LOG.warn("web bridge error: {}", e.toString());
      safeSendJson(ex, 500, Json.obj().put("ok", false).put("error", scrub(e.getMessage())));
    } finally {
      ex.close();
    }
  }

  // ---- GET routes ------------------------------------------------------------

  private void routeGet(HttpExchange ex, String path, String rawPath, Map<String, String> query) throws Exception {
    if ("/".equals(path)) {
      ex.getResponseHeaders().set("Location", "/client");
      ex.sendResponseHeaders(302, -1);
      return;
    }
    if ("/client".equals(path) || "/client/".equals(path)) {
      serveWebClientAsset(ex, "index.html", rawPath);
      return;
    }
    if (path != null && path.startsWith("/client/")) {
      serveWebClientAsset(ex, path.substring("/client/".length()), rawPath);
      return;
    }
    switch (path) {
      case "/api/health" -> {
        String auditHead = null;
        try {
          auditHead = auditRepo.headHash();
        } catch (Exception e) {
          LOG.debug("bridge /api/health audit headHash read failed: {}", e.toString());
        }
        int boundBridgePort = port();
        ObjectNode h = Json.obj()
            .put("ok", true)
            .put("mode", "java-ebsp-bridge")
            .put("tlsPort", tlsPort)
            .put("tlsOpen", true)
            .put("bridgePort", boundBridgePort)
            .put("wsPort", wsPortSupplier.getAsInt())
            .put("lanStatus", config.lanStatus())
            .put("buildingId", config.buildingId())
            .put("deviceSessions", deviceBridge == null ? 0 : deviceBridge.sessionCount())
            .put("fleetCount", fleet.activeCount())
            .put("haRole", roleSupplier.get().name())
            .put("haEpoch", haEpochSupplier.getAsLong())
            .put("dbDialect", db.dialect().name())
            .put("wsTls", config.wsTls())
            .put("mtlsRequired", config.requireMtls());
        var lanUrls = Json.MAPPER.createArrayNode();
        for (String url : buildLanClientUrls(boundBridgePort)) {
          lanUrls.add(url);
        }
        h.set("lanUrls", lanUrls);
        if (auditHead != null) h.put("auditHeadHash", auditHead);
        OffsiteNotificationService offsite = this.offsiteNotifier;
        if (offsite != null) {
          h.set("offsiteSummary", offsite.healthSummaryJson());
        } else {
          ObjectNode off = Json.obj().put("enabled", false).put("activeChannels", 0);
          off.putObject("channels").put("relay", false).put("telegram", false)
              .put("email", false).put("webhook", false);
          h.set("offsiteSummary", off);
        }
        sendJson(ex, 200, h);
      }
      case "/api/client/topology" -> {
        ObjectNode o = Json.obj().put("ok", true).put("buildingId", config.buildingId());
        o.set("floors", store.listFloors(config.buildingId()));
        o.set("zones", store.listZones(config.buildingId()));
        sendJson(ex, 200, o);
      }
      case "/api/device/reports" -> handleDeviceReports(ex, query);
      case "/api/fleet/stats" -> {
        if (requireFleetAdminBearer(ex) == null) return;
        sendJson(ex, 200, fleet.stats());
      }
      case "/api/templates" -> {
        ObjectNode o = Json.obj().put("ok", true).put("buildingId", config.buildingId());
        o.set("templates", store.listTemplates());
        o.set("floors", store.listFloors(config.buildingId()));
        o.set("zones", store.listZones(config.buildingId()));
        sendJson(ex, 200, o);
      }
      case "/api/operator/reports" -> handleOperatorReports(ex, query);
      case "/api/sensor-policy" -> handleSensorPolicyGet(ex);
      case "/api/reports/post-incident" -> handlePostIncidentReport(ex, query);
      case "/api/admin/overview" -> {
        AdminSession s = requireAdmin(ex);
        if (s == null) return;
        Envelope rep = adminRequest(ex, s, "ADMIN_QUERY", Json.obj().put("kind", "OVERVIEW"));
        if (rep == null) return;
        if (!rep.payload().path("ok").asBoolean(false)) { forwardDenied(ex, rep); return; }
        ObjectNode out = ((ObjectNode) rep.payload()).deepCopy();
        out.set("fleet", fleet.stats());
        sendJson(ex, 200, out);
      }
      case "/api/admin/users" -> forwardAdminQuery(ex, Json.obj().put("kind", "USERS"));
      case "/api/admin/grants" -> forwardAdminQuery(ex, Json.obj().put("kind", "GRANTS"));
      case "/api/admin/devices" -> {
        ObjectNode req = Json.obj().put("kind", "DEVICES")
            .put("onlyEnabled", "true".equalsIgnoreCase(query.get("onlyEnabled")))
            .put("onlyOnline", "true".equalsIgnoreCase(query.get("onlyOnline")))
            .put("limit", parseInt(query.get("limit"), 200, 1, 500));
        String q = query.get("query");
        if (q != null && !q.isBlank()) {
          req.put("query", q.trim());
        }
        String rawFloor = query.get("floorNumber");
        if (rawFloor == null || rawFloor.isBlank()) rawFloor = query.get("floor");
        Integer floorNumber = parseOptionalFloor(rawFloor);
        if (floorNumber != null) {
          req.put("floorNumber", floorNumber);
        }
        forwardAdminQuery(ex, req);
      }
      case "/api/admin/audit" -> {
        ObjectNode req = buildAuditQueryPayload(query, parseInt(query.get("limit"), 100, 1, 300));
        forwardAdminQuery(ex, req);
      }
      case "/api/admin/audit/export.csv" -> handleAdminAuditExportCsv(ex, query);
      case "/api/admin/audit/verify" -> forwardAdminQuery(ex, Json.obj().put("kind", "AUDIT_VERIFY"));
      case "/api/admin/offsite/config" -> forwardAdminQuery(ex, Json.obj().put("kind", "OFFSITE_CONFIG_GET"));
      default -> sendJson(ex, 404, Json.obj().put("ok", false).put("error", "unknown endpoint"));
    }
  }

  // ---- POST routes -----------------------------------------------------------

  private void routePost(HttpExchange ex, String path, JsonNode body) throws Exception {
    switch (path) {
      case "/api/fleet/start" -> {
        String actorId = requireFleetAdmin(ex, body);
        if (actorId == null) return;
        if (!config.seedDemo() || config.uniqueDeviceSecrets()) {
          sendJson(ex, 403, Json.obj().put("ok", false).put("code", "FORBIDDEN")
              .put("error", "simulated demo fleet is disabled when seedDemo=false or --unique-device-secrets is active"));
          return;
        }
        int count = intField(body, "count", 20, 1, 200);
        int silentFloor = intField(body, "silentFloor", 0, 0, 10);
        sendJson(ex, 200, fleet.start(count, silentFloor, actorId));
      }
      case "/api/fleet/stop" -> {
        String actorId = requireFleetAdmin(ex, body);
        if (actorId == null) return;
        sendJson(ex, 200, Json.obj().put("ok", true).put("stopped", fleet.stop(actorId)));
      }
      case "/api/operator/login" -> handleOperatorLogin(ex, body);
      case "/api/operator/logout" -> handleOperatorLogout(ex);
      case "/api/operator/reports/status" -> handleOperatorReportStatus(ex, body);
      case "/api/sensor-policy" -> handleSensorPolicySet(ex, body);
      case "/api/sensor-countdown/dismiss" -> handleSensorCountdownAction(ex, body, "SENSOR_COUNTDOWN_DISMISS");
      case "/api/sensor-countdown/fire" -> handleSensorCountdownAction(ex, body, "SENSOR_COUNTDOWN_FIRE");
      case "/api/admin/login" -> handleAdminLogin(ex, body);
      case "/api/admin/logout" -> handleAdminLogout(ex);
      case "/api/admin/grants/approve" -> forwardAdminCommand(ex, "ADMIN_GRANT_APPROVE", buildGrantApprove(body));
      case "/api/admin/grants/revoke" -> forwardAdminCommand(ex, "ADMIN_GRANT_REVOKE",
          Json.obj().put("grantId", reqText(body, "grantId")));
      case "/api/admin/devices/enroll" -> {
        ObjectNode p = Json.obj()
            .put("deviceCode", reqText(body, "deviceCode"))
            .put("buildingId", optText(body, "buildingId", config.buildingId()))
            .put("floorNumber", intField(body, "floorNumber", 0, 1, 10))
            .put("zoneCode", reqText(body, "zoneCode"));
        String customSecret = optText(body, "secret", null);
        if (customSecret != null) p.put("secret", customSecret);
        forwardAdminCommand(ex, "ADMIN_DEVICE_ENROLL", p);
      }
      case "/api/admin/devices/rotate-secret" -> {
        ObjectNode p = Json.obj();
        if (body.hasNonNull("deviceId") && !body.get("deviceId").asText().isBlank()) {
          p.put("deviceId", body.get("deviceId").asText());
        } else {
          p.put("deviceCode", reqText(body, "deviceCode"));
        }
        String customSecret = optText(body, "secret", null);
        if (customSecret != null) p.put("secret", customSecret);
        forwardAdminCommand(ex, "ADMIN_DEVICE_ROTATE_SECRET", p);
      }
      case "/api/admin/devices/hw-test" -> {
        ObjectNode p = Json.obj()
            .put("deviceCode", reqText(body, "deviceCode"))
            .put("component", reqText(body, "component"));
        if (body.hasNonNull("durationMs")) {
          p.put("durationMs", intField(body, "durationMs", 1500, 100, 10_000));
        }
        forwardAdminCommand(ex, "DEVICE_HW_TEST", p);
      }
      case "/api/admin/db/reset" -> {
        ObjectNode p = Json.obj();
        String mode = optText(body, "mode", null);
        if (mode != null) p.put("mode", mode);
        String confirm = optText(body, "confirm", null);
        if (confirm != null) p.put("confirm", confirm);
        forwardAdminCommand(ex, "ADMIN_DB_RESET", p);
      }
      case "/api/admin/offsite/config" -> {
        ObjectNode p = body instanceof ObjectNode obj ? obj.deepCopy() : Json.obj();
        p.put("kind", "OFFSITE_CONFIG_SET");
        forwardAdminQuery(ex, p);
      }
      case "/api/admin/offsite/test" -> {
        ObjectNode p = Json.obj().put("kind", "OFFSITE_TEST");
        String channel = optText(body, "channel", null);
        if (channel != null) p.put("channel", channel);
        forwardAdminQuery(ex, p);
      }
      case "/api/admin/devices/toggle" -> {
        ObjectNode p = Json.obj().put("enabled", reqBool(body, "enabled"));
        if (body.hasNonNull("deviceId")) p.put("deviceId", body.get("deviceId").asText());
        else p.put("deviceCode", reqText(body, "deviceCode"));
        forwardAdminCommand(ex, "ADMIN_DEVICE_TOGGLE", p);
      }
      case "/api/admin/users/create" -> forwardAdminCommand(ex, "ADMIN_USER_CREATE", buildUserCreate(body));
      case "/api/admin/users/role" -> forwardAdminCommand(ex, "ADMIN_USER_UPDATE_ROLE", buildUserUpdateRole(body));
      case "/api/admin/users/reset-password" -> {
        ObjectNode p = Json.obj();
        if (body.hasNonNull("userId") && !body.get("userId").asText().isBlank()) {
          p.put("userId", body.get("userId").asText());
        } else {
          p.put("username", reqText(body, "username"));
        }
        String customPassword = optText(body, "password", null);
        if (customPassword != null) p.put("password", customPassword);
        forwardAdminCommand(ex, "ADMIN_USER_RESET_PASSWORD", p);
      }
      case "/api/admin/users/toggle" -> {
        ObjectNode p = Json.obj().put("enabled", reqBool(body, "enabled"));
        if (body.hasNonNull("userId")) p.put("userId", body.get("userId").asText());
        else p.put("username", reqText(body, "username"));
        forwardAdminCommand(ex, "ADMIN_USER_TOGGLE", p);
      }
      case "/api/device/login" -> handleDeviceLogin(ex, body);
      case "/api/device/logout" -> handleDeviceLogout(ex);
      case "/api/device/ack" -> handleDeviceAck(ex, body);
      case "/api/device/sos" -> handleDeviceSos(ex, body);
      case "/api/device/sync" -> handleDeviceSync(ex, body);
      case "/api/publish" -> handlePublish(ex, body);
      case "/api/update" -> handleUpdate(ex, body);
      case "/api/cancel" -> handleCancel(ex, body);
      case "/api/all-clear" -> handleAllClear(ex, body);
      case "/api/alert-status" -> handleAlertStatus(ex, body);
      default -> sendJson(ex, 404, Json.obj().put("ok", false).put("error", "unknown endpoint"));
    }
  }

  private boolean checkBridgeRateLimit(HttpExchange ex) throws IOException {
    InetAddress ip = remoteClientIp(ex);
    if (bridgeAuthLimiter.allowed(ip)) return true;
    sendJson(ex, 429, Json.obj().put("ok", false).put("code", "RATE_LIMITED")
        .put("error", "authentication rejected: RATE_LIMITED")
        .put("retryAfterSeconds", bridgeAuthLimiter.retryAfterSeconds(ip)));
    return false;
  }

  /**
   * Validates a Bearer token for fleet endpoints: accepts either an active {@code adminSessions}
   * token OR an active {@code operatorSessions} token whose role is {@code SYSTEM_ADMIN}.
   * Non-admin operator tokens get {@code 403 FORBIDDEN}; missing/expired tokens get {@code 401}.
   */
  private String requireFleetAdminBearer(HttpExchange ex) throws IOException {
    String token = extractBearerToken(ex);
    if (token == null || token.isEmpty()) {
      sendJson(ex, 401, Json.obj().put("ok", false).put("error", "admin login required"));
      return null;
    }
    AdminSession adm = adminSessions.get(token);
    if (adm != null) {
      if (clock.millis() >= adm.expiresAtMs() || adm.client().isClosed()) {
        evictAdminSession(token, adm);
        sendJson(ex, 401, Json.obj().put("ok", false).put("error", "admin session expired"));
        return null;
      }
      return adm.client().userId();
    }
    AdminSession op = operatorSessions.get(token);
    if (op != null) {
      if (clock.millis() >= op.expiresAtMs() || op.client().isClosed()) {
        evictOperatorSession(token, op);
        sendJson(ex, 401, Json.obj().put("ok", false).put("error", "operator session expired"));
        return null;
      }
      if ("SYSTEM_ADMIN".equals(op.role())) {
        return op.client().userId();
      }
      sendJson(ex, 403, Json.obj().put("ok", false).put("code", "FORBIDDEN")
          .put("error", "SYSTEM_ADMIN role required"));
      return null;
    }
    sendJson(ex, 401, Json.obj().put("ok", false).put("error", "admin login required"));
    return null;
  }

  /**
   * Fleet start/stop strictly requires SYSTEM_ADMIN (either an active admin/SYSTEM_ADMIN Bearer
   * session OR valid SYSTEM_ADMIN username/password credentials). Non-admin operators get 403.
   */
  private String requireFleetAdmin(HttpExchange ex, JsonNode body) throws Exception {
    if (extractBearerToken(ex) != null) {
      return requireFleetAdminBearer(ex);
    }
    String username = optText(body, "username", null);
    String password = optText(body, "password", null);
    if (username == null || password == null) {
      sendJson(ex, 401, Json.obj().put("ok", false).put("error", "authentication required"));
      return null;
    }
    if (!checkBridgeRateLimit(ex)) return null;
    try (LoopbackEbspClient op = LoopbackEbspClient.openOperator(
        ssl, tlsPort, username, password, remoteClientIp(ex), bridgeClientIps)) {
      if (!"SYSTEM_ADMIN".equals(op.role())) {
        sendJson(ex, 403, Json.obj().put("ok", false).put("code", "FORBIDDEN")
            .put("error", "SYSTEM_ADMIN role required"));
        return null;
      }
      return op.userId();
    }
  }

  private void handleOperatorLogin(HttpExchange ex, JsonNode body) throws Exception {
    cleanupAdminSessions();
    if (!checkBridgeRateLimit(ex)) return;
    String username = reqText(body, "username");
    String password = reqText(body, "password");
    LoopbackEbspClient client = LoopbackEbspClient.openOperator(
        ssl, tlsPort, username, password, remoteClientIp(ex), bridgeClientIps);
    if ("EMPLOYEE".equals(client.role()) || "DEVICE".equals(client.role())) {
      client.close();
      sendJson(ex, 403, Json.obj().put("ok", false).put("code", "FORBIDDEN")
          .put("error", "operator role required"));
      return;
    }
    byte[] raw = new byte[24];
    RANDOM.nextBytes(raw);
    String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
    synchronized (operatorSessions) {
      cleanupAdminSessions();
      while (countSessionsForUser(operatorSessions, username) >= MAX_OPERATOR_SESSIONS_PER_USER) {
        AdminSession oldestSame = findOldestSessionForUser(operatorSessions, username);
        if (oldestSame == null) break;
        evictOperatorSession(oldestSame.token(), oldestSame);
      }
      while (operatorSessions.size() >= MAX_OPERATOR_SESSIONS) {
        AdminSession victim = findFairEvictionVictim(operatorSessions);
        if (victim == null) break;
        evictOperatorSession(victim.token(), victim);
      }
      operatorSessions.put(token, new AdminSession(token, client, username, client.role(),
          operatorSessionSeq.incrementAndGet(), clock.millis() + OPERATOR_TTL_MS));
    }
    sendJson(ex, 200, Json.obj()
        .put("ok", true)
        .put("token", token)
        .put("username", username)
        .put("role", client.role()));
  }

  private void handleOperatorLogout(HttpExchange ex) throws IOException {
    String token = extractBearerToken(ex);
    if (token == null || token.isEmpty()) {
      sendJson(ex, 401, Json.obj().put("ok", false).put("error", "operator login required"));
      return;
    }
    AdminSession s = operatorSessions.remove(token);
    if (s != null) {
      s.client().close();
    }
    sendJson(ex, 200, Json.obj().put("ok", true));
  }

  private static int countSessionsForUser(Map<String, AdminSession> map, String username) {
    int count = 0;
    for (AdminSession s : map.values()) {
      if (username.equals(s.username())) count++;
    }
    return count;
  }

  private static AdminSession findOldestSessionForUser(Map<String, AdminSession> map, String username) {
    AdminSession oldest = null;
    for (AdminSession s : map.values()) {
      if (!username.equals(s.username())) continue;
      if (oldest == null
          || s.expiresAtMs() < oldest.expiresAtMs()
          || (s.expiresAtMs() == oldest.expiresAtMs() && s.seq() < oldest.seq())) {
        oldest = s;
      }
    }
    return oldest;
  }

  /**
   * Fairly picks an eviction victim when a session pool hits capacity: always evicts the oldest
   * session belonging to whichever user currently holds the MOST sessions, preventing one user
   * from evicting another user's active session.
   */
  private static AdminSession findFairEvictionVictim(Map<String, AdminSession> map) {
    Map<String, Integer> counts = new HashMap<>();
    int maxCount = 0;
    for (AdminSession s : map.values()) {
      int c = counts.merge(s.username(), 1, Integer::sum);
      if (c > maxCount) maxCount = c;
    }
    AdminSession victim = null;
    for (AdminSession s : map.values()) {
      if (counts.getOrDefault(s.username(), 0) < maxCount) continue;
      if (victim == null
          || s.expiresAtMs() < victim.expiresAtMs()
          || (s.expiresAtMs() == victim.expiresAtMs() && s.seq() < victim.seq())) {
        victim = s;
      }
    }
    return victim;
  }

  private void evictOperatorSession(String token, AdminSession s) {
    operatorSessions.remove(token, s);
    s.client().close();
  }

  private record BearerHandle(AdminSession session, boolean isAdminMap) {}

  private BearerHandle requireOperatorOrAdminBearer(HttpExchange ex) throws IOException {
    String token = extractBearerToken(ex);
    if (token == null || token.isEmpty()) {
      sendJson(ex, 401, Json.obj().put("ok", false).put("error", "operator login required"));
      return null;
    }
    AdminSession op = operatorSessions.get(token);
    if (op != null) {
      if (clock.millis() >= op.expiresAtMs() || op.client().isClosed()) {
        evictOperatorSession(token, op);
        sendJson(ex, 401, Json.obj().put("ok", false).put("error", "operator session expired"));
        return null;
      }
      return new BearerHandle(op, false);
    }
    AdminSession adm = adminSessions.get(token);
    if (adm != null) {
      if (clock.millis() >= adm.expiresAtMs() || adm.client().isClosed()) {
        evictAdminSession(token, adm);
        sendJson(ex, 401, Json.obj().put("ok", false).put("error", "operator session expired"));
        return null;
      }
      return new BearerHandle(adm, true);
    }
    sendJson(ex, 401, Json.obj().put("ok", false).put("error", "operator session expired"));
    return null;
  }

  private void evictBearer(BearerHandle h) {
    if (h.isAdminMap()) evictAdminSession(h.session().token(), h.session());
    else evictOperatorSession(h.session().token(), h.session());
  }

  /**
   * Sends ONE EBSP request over a Bearer session's loopback TLS client (P2-2).
   * Catches {@code IOException | FrameException} ONLY around {@code client.request(...)},
   * never around HTTP {@code sendJson(...)}, so a browser abort never evicts a healthy session.
   */
  private Envelope operatorRequest(HttpExchange ex, BearerHandle handle, String type, ObjectNode payload)
      throws IOException {
    try {
      return handle.session().client().request(type, payload);
    } catch (IOException | aegis.protocol.FrameException e) {
      evictBearer(handle);
      sendJson(ex, 401, Json.obj().put("ok", false).put("error", "operator session expired"));
      return null;
    }
  }

  private void handleAdminLogin(HttpExchange ex, JsonNode body) throws Exception {
    cleanupAdminSessions();
    if (!checkBridgeRateLimit(ex)) return;
    String username = reqText(body, "username");
    String password = reqText(body, "password");
    LoopbackEbspClient client = LoopbackEbspClient.openOperator(
        ssl, tlsPort, username, password, remoteClientIp(ex), bridgeClientIps);
    if (!"SYSTEM_ADMIN".equals(client.role())) {
      client.close();
      sendJson(ex, 403, Json.obj().put("ok", false).put("code", "FORBIDDEN")
          .put("error", "SYSTEM_ADMIN role required"));
      return;
    }
    byte[] raw = new byte[24];
    RANDOM.nextBytes(raw);
    String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
    synchronized (adminSessions) {
      cleanupAdminSessions();
      while (adminSessions.size() >= MAX_ADMIN_SESSIONS) {
        AdminSession victim = findFairEvictionVictim(adminSessions);
        if (victim == null) break;
        evictAdminSession(victim.token(), victim);
      }
      adminSessions.put(token, new AdminSession(token, client, username, client.role(),
          adminSessionSeq.incrementAndGet(), clock.millis() + ADMIN_TTL_MS));
    }
    sendJson(ex, 200, Json.obj()
        .put("ok", true)
        .put("token", token)
        .put("username", username)
        .put("role", client.role()));
  }

  private void handleAdminLogout(HttpExchange ex) throws IOException {
    String token = extractBearerToken(ex);
    if (token == null || token.isEmpty()) {
      sendJson(ex, 401, Json.obj().put("ok", false).put("error", "admin login required"));
      return;
    }
    AdminSession s = adminSessions.remove(token);
    if (s != null) {
      s.client().close();
    }
    sendJson(ex, 200, Json.obj().put("ok", true));
  }

  int adminSessionCount() { return adminSessions.size(); }
  int operatorSessionCount() { return operatorSessions.size(); }

  private void handlePublish(HttpExchange ex, JsonNode body) throws Exception {
    boolean silent = body.path("silent").asBoolean(false);
    Integer floor = optFloor(body.get("floor"));
    if (floor == null) floor = optFloor(body.get("floorNumber"));
    JsonNode rawZone = body.hasNonNull("zone") ? body.get("zone") : body.get("zoneCode");
    if (floor == null) floor = floorFromZoneNode(rawZone);
    String zone = optZone(rawZone);
    ObjectNode p = Json.obj()
        .put("requestId", optText(body, "requestId", UUID.randomUUID().toString()))
        .put("category", optText(body, "category", "FIRE_DRILL"))
        .put("priority", optText(body, "priority", "CRITICAL"))
        .put("title", reqText(body, "title"))
        .put("instruction", optText(body, "instruction", "SIMULATION."))
        .put("simulation", body.path("simulation").asBoolean(true))
        .put("certainty", optText(body, "certainty", "Observed"));
    String urgency = optText(body, "urgency", null);
    if (urgency != null) p.put("urgency", urgency);
    String severity = optText(body, "severity", null);
    if (severity != null) p.put("severity", severity);
    if (floor != null) p.put("floorNumber", floor);
    if (zone != null) p.put("zoneCode", zone);
    int expiresMin = body.path("expiresInMinutes").asInt(0);
    if (expiresMin > 0) {
      p.put("expiresAt", Json.ts(clock.instant().plusSeconds(expiresMin * 60L)));
    }
    if (extractBearerToken(ex) != null) {
      BearerHandle handle = requireOperatorOrAdminBearer(ex);
      if (handle == null) return;
      String role = handle.session().role();
      if (silent && fleet.silentCode() == null
          && "SYSTEM_ADMIN".equals(role) && config.seedDemo() && !config.uniqueDeviceSecrets()) {
        fleet.start(12, floor == null ? 1 : floor, handle.session().client().userId());
      }
      Envelope rep = operatorRequest(ex, handle, "ALERT_PUBLISH", p);
      if (rep != null) forwardCommandReply(ex, rep);
      return;
    }
    if (!checkBridgeRateLimit(ex)) return;
    String username = reqText(body, "username");
    String password = reqText(body, "password");
    try (LoopbackEbspClient op = LoopbackEbspClient.openOperator(
        ssl, tlsPort, username, password, remoteClientIp(ex), bridgeClientIps)) {
      if (silent && fleet.silentCode() == null
          && "SYSTEM_ADMIN".equals(op.role()) && config.seedDemo() && !config.uniqueDeviceSecrets()) {
        fleet.start(12, floor == null ? 1 : floor, op.userId());
      }
      Envelope rep = op.request("ALERT_PUBLISH", p);
      forwardCommandReply(ex, rep);
    }
  }

  private void handleUpdate(HttpExchange ex, JsonNode body) throws Exception {
    ObjectNode p = Json.obj()
        .put("requestId", optText(body, "requestId", UUID.randomUUID().toString()))
        .put("alertId", reqText(body, "alertId"));
    if (body.hasNonNull("title") && !body.get("title").asText().isBlank()) {
      p.put("title", body.get("title").asText());
    }
    if (body.hasNonNull("instruction") && !body.get("instruction").asText().isBlank()) {
      p.put("instruction", body.get("instruction").asText());
    }
    if (extractBearerToken(ex) != null) {
      BearerHandle handle = requireOperatorOrAdminBearer(ex);
      if (handle == null) return;
      Envelope rep = operatorRequest(ex, handle, "ALERT_UPDATE", p);
      if (rep != null) forwardCommandReply(ex, rep);
      return;
    }
    if (!checkBridgeRateLimit(ex)) return;
    String username = reqText(body, "username");
    String password = reqText(body, "password");
    try (LoopbackEbspClient op = LoopbackEbspClient.openOperator(
        ssl, tlsPort, username, password, remoteClientIp(ex), bridgeClientIps)) {
      forwardCommandReply(ex, op.request("ALERT_UPDATE", p));
    }
  }

  private void handleCancel(HttpExchange ex, JsonNode body) throws Exception {
    ObjectNode p = Json.obj()
        .put("requestId", optText(body, "requestId", UUID.randomUUID().toString()))
        .put("alertId", reqText(body, "alertId"))
        .put("reason", optText(body, "reason", "Operator cancel via dashboard"));
    if (extractBearerToken(ex) != null) {
      BearerHandle handle = requireOperatorOrAdminBearer(ex);
      if (handle == null) return;
      Envelope rep = operatorRequest(ex, handle, "ALERT_CANCEL", p);
      if (rep != null) forwardCommandReply(ex, rep);
      return;
    }
    if (!checkBridgeRateLimit(ex)) return;
    String username = reqText(body, "username");
    String password = reqText(body, "password");
    try (LoopbackEbspClient op = LoopbackEbspClient.openOperator(
        ssl, tlsPort, username, password, remoteClientIp(ex), bridgeClientIps)) {
      forwardCommandReply(ex, op.request("ALERT_CANCEL", p));
    }
  }

  /** Compound All-Clear: cancels the prior incident (tombstone) + optionally sends INFO ALL_CLEAR (+10m expiry). */
  private void handleAllClear(HttpExchange ex, JsonNode body) throws Exception {
    String alertId = optText(body, "alertId", null);
    boolean sendNotice = !body.has("sendNotice") || body.get("sendNotice").asBoolean(true);
    Integer floor = optFloor(body.get("floor"));
    if (floor == null) floor = optFloor(body.get("floorNumber"));
    JsonNode rawZone = body.hasNonNull("zone") ? body.get("zone") : body.get("zoneCode");
    if (floor == null) floor = floorFromZoneNode(rawZone);
    String zone = optZone(rawZone);

    if (extractBearerToken(ex) != null) {
      BearerHandle handle = requireOperatorOrAdminBearer(ex);
      if (handle == null) return;
      String cancelledId = null;
      if (alertId != null && !alertId.isBlank()) {
        Envelope c = operatorRequest(ex, handle, "ALERT_CANCEL", Json.obj()
            .put("requestId", UUID.randomUUID().toString())
            .put("alertId", alertId)
            .put("reason", optText(body, "reason", "ALL-CLEAR: incident resolved")));
        if (c == null) return;
        if (!c.payload().path("ok").asBoolean(false)) {
          forwardCommandReply(ex, c);
          return;
        }
        cancelledId = alertId;
        if (floor == null && zone == null) {
          var inferred = store.alertScope(alertId);
          if (inferred.isPresent()) {
            floor = inferred.get().floorNumber();
            zone = inferred.get().zoneCode();
          }
        }
      }
      String allClearId = null;
      int deliveryCount = 0;
      if (sendNotice) {
        ObjectNode pub = buildAllClearPublish(body, floor, zone);
        Envelope p = operatorRequest(ex, handle, "ALERT_PUBLISH", pub);
        if (p == null) return;
        if (!p.payload().path("ok").asBoolean(false)) {
          forwardCommandReply(ex, p);
          return;
        }
        allClearId = p.payload().path("alertId").asText();
        deliveryCount = p.payload().path("deliveryCount").asInt();
      }
      sendAllClearResponse(ex, cancelledId, allClearId, deliveryCount);
      return;
    }

    if (!checkBridgeRateLimit(ex)) return;
    String username = reqText(body, "username");
    String password = reqText(body, "password");
    try (LoopbackEbspClient op = LoopbackEbspClient.openOperator(
        ssl, tlsPort, username, password, remoteClientIp(ex), bridgeClientIps)) {
      String cancelledId = null;
      if (alertId != null && !alertId.isBlank()) {
        Envelope c = op.request("ALERT_CANCEL", Json.obj()
            .put("requestId", UUID.randomUUID().toString())
            .put("alertId", alertId)
            .put("reason", optText(body, "reason", "ALL-CLEAR: incident resolved")));
        if (!c.payload().path("ok").asBoolean(false)) {
          forwardCommandReply(ex, c);
          return;
        }
        cancelledId = alertId;
        if (floor == null && zone == null) {
          var inferred = store.alertScope(alertId);
          if (inferred.isPresent()) {
            floor = inferred.get().floorNumber();
            zone = inferred.get().zoneCode();
          }
        }
      }
      String allClearId = null;
      int deliveryCount = 0;
      if (sendNotice) {
        ObjectNode pub = buildAllClearPublish(body, floor, zone);
        Envelope p = op.request("ALERT_PUBLISH", pub);
        if (!p.payload().path("ok").asBoolean(false)) {
          forwardCommandReply(ex, p);
          return;
        }
        allClearId = p.payload().path("alertId").asText();
        deliveryCount = p.payload().path("deliveryCount").asInt();
      }
      sendAllClearResponse(ex, cancelledId, allClearId, deliveryCount);
    }
  }

  private ObjectNode buildAllClearPublish(JsonNode body, Integer floor, String zone) {
    ObjectNode pub = Json.obj()
        .put("requestId", UUID.randomUUID().toString())
        .put("category", "ALL_CLEAR")
        .put("priority", "INFO")
        .put("title", optText(body, "title", ServerStore.ALL_CLEAR_TITLE_VI))
        .put("instruction", optText(body, "instruction",
            "Tình huống khẩn cấp trước đó đã được xử lý an toàn. Nhân viên có thể quay trở lại làm việc bình thường. (MÔ PHỎNG)"))
        .put("simulation", body.path("simulation").asBoolean(true))
        .put("expiresAt", Json.ts(clock.instant().plusSeconds(600)));
    if (floor != null) pub.put("floorNumber", floor);
    if (zone != null) pub.put("zoneCode", zone);
    return pub;
  }

  private static void sendAllClearResponse(HttpExchange ex, String cancelledId,
                                           String allClearId, int deliveryCount) throws IOException {
    ObjectNode out = Json.obj().put("ok", true).put("deliveryCount", deliveryCount);
    if (cancelledId != null) out.put("cancelledAlertId", cancelledId);
    if (allClearId != null) {
      out.put("allClearAlertId", allClearId);
      out.put("alertId", allClearId);
    }
    sendJson(ex, 200, out);
  }

  private void handleOperatorReports(HttpExchange ex, Map<String, String> query) throws Exception {
    BearerHandle handle = requireOperatorOrAdminBearer(ex);
    if (handle == null) return;
    ObjectNode req = Json.obj().put("limit", parseInt(query.get("limit"), 100, 1, 200));
    String type = query.get("type");
    if (type == null || type.isBlank()) type = query.get("reportType");
    if (type != null && !type.isBlank()) req.put("reportType", type.trim().toUpperCase());
    String statusFilter = query.get("status");
    if (statusFilter != null && !statusFilter.isBlank()) req.put("status", statusFilter.trim().toUpperCase());
    Integer floorNumber = parseOptionalFloor(query.get("floorNumber") != null ? query.get("floorNumber") : query.get("floor"));
    if (floorNumber != null) req.put("floorNumber", floorNumber);
    Envelope rep = operatorRequest(ex, handle, "REPORT_LIST", req);
    if (rep != null) forwardCommandReply(ex, rep);
  }

  private void handleSensorPolicyGet(HttpExchange ex) throws Exception {
    BearerHandle handle = requireOperatorOrAdminBearer(ex);
    if (handle == null) return;
    Envelope rep = operatorRequest(ex, handle, "ADMIN_QUERY",
        Json.obj().put("kind", "SENSOR_POLICY_GET"));
    if (rep != null) forwardCommandReply(ex, rep);
  }

  private void handleSensorPolicySet(HttpExchange ex, JsonNode body) throws Exception {
    BearerHandle handle = requireOperatorOrAdminBearer(ex);
    if (handle == null) return;
    ObjectNode req = Json.obj().put("kind", "SENSOR_POLICY_SET");
    if (body.hasNonNull("mode")) req.put("mode", body.get("mode").asText());
    if (body.hasNonNull("countdownSec")) req.put("countdownSec", body.get("countdownSec").asInt());
    if (body.hasNonNull("cooldownSec")) req.put("cooldownSec", body.get("cooldownSec").asInt());
    if (body.hasNonNull("fireScope")) req.put("fireScope", body.get("fireScope").asText());
    if (body.hasNonNull("gasScope")) req.put("gasScope", body.get("gasScope").asText());
    if (body.hasNonNull("systemMode")) req.put("systemMode", body.get("systemMode").asText());
    Envelope rep = operatorRequest(ex, handle, "ADMIN_QUERY", req);
    if (rep != null) forwardCommandReply(ex, rep);
  }

  private void handleSensorCountdownAction(HttpExchange ex, JsonNode body, String kind) throws Exception {
    BearerHandle handle = requireOperatorOrAdminBearer(ex);
    if (handle == null) return;
    ObjectNode req = Json.obj()
        .put("kind", kind)
        .put("reportId", reqText(body, "reportId"));
    String note = optText(body, "operatorNote", null);
    if (note != null && !note.isBlank()) req.put("operatorNote", note);
    Envelope rep = operatorRequest(ex, handle, "ADMIN_QUERY", req);
    if (rep != null) forwardCommandReply(ex, rep);
  }

  private void handlePostIncidentReport(HttpExchange ex, Map<String, String> query) throws Exception {
    BearerHandle handle = requireOperatorOrAdminBearer(ex);
    if (handle == null) return;
    String alertId = query.get("alertId");
    if (alertId == null || alertId.isBlank()) {
      sendJson(ex, 400, Json.obj().put("ok", false).put("error", "alertId is required"));
      return;
    }
    alertId = alertId.trim();
    String format = query.get("format");
    if (format == null || format.isBlank()) format = "html";
    else format = format.trim().toLowerCase(java.util.Locale.ROOT);
    if (!"html".equals(format) && !"csv".equals(format)) {
      sendJson(ex, 400, Json.obj().put("ok", false).put("error", "format must be html or csv"));
      return;
    }
    // Enforce wire-level RBAC & existence via loopback TLS ALERT_STATUS inside MessageRouter.
    Envelope check = operatorRequest(ex, handle, "ALERT_STATUS", Json.obj().put("alertId", alertId));
    if (check == null) return;
    if ("ERROR".equals(check.type()) || !check.payload().path("ok").asBoolean(false)) {
      forwardDenied(ex, check);
      return;
    }
    var dataOpt = reportBuilder.load(alertId, handle.session().username(), handle.session().role());
    if (dataOpt.isEmpty()) {
      sendJson(ex, 404, Json.obj().put("ok", false).put("code", "NOT_FOUND").put("error", "unknown alert"));
      return;
    }
    String safeId = alertId.replaceAll("[^A-Za-z0-9._-]", "_");
    if ("csv".equals(format)) {
      byte[] bytes = reportBuilder.renderCsvBytes(dataOpt.get());
      ex.getResponseHeaders().set("Content-Type", "text/csv; charset=utf-8");
      ex.getResponseHeaders().set("Content-Disposition",
          "attachment; filename=\"aegis-post-incident-" + safeId + ".csv\"");
      ex.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
      ex.getResponseHeaders().set("Cache-Control", "no-store");
      ex.sendResponseHeaders(200, bytes.length);
      try (OutputStream os = ex.getResponseBody()) {
        os.write(bytes);
      }
    } else {
      byte[] bytes = reportBuilder.renderHtml(dataOpt.get()).getBytes(StandardCharsets.UTF_8);
      ex.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
      ex.getResponseHeaders().set("Content-Disposition",
          "inline; filename=\"aegis-post-incident-" + safeId + ".html\"");
      ex.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
      ex.getResponseHeaders().set("Cache-Control", "no-store");
      ex.getResponseHeaders().set("Content-Security-Policy",
          "default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; img-src data:");
      ex.sendResponseHeaders(200, bytes.length);
      try (OutputStream os = ex.getResponseBody()) {
        os.write(bytes);
      }
    }
  }

  private void handleOperatorReportStatus(HttpExchange ex, JsonNode body) throws Exception {
    BearerHandle handle = requireOperatorOrAdminBearer(ex);
    if (handle == null) return;
    ObjectNode req = Json.obj()
        .put("reportId", reqText(body, "reportId"))
        .put("status", reqText(body, "status").trim().toUpperCase());
    String note = optText(body, "operatorNote", null);
    if (note != null && !note.isBlank()) req.put("operatorNote", note.trim());
    String alertId = optText(body, "escalatedAlertId", null);
    if (alertId != null && !alertId.isBlank()) req.put("escalatedAlertId", alertId.trim());
    Envelope rep = operatorRequest(ex, handle, "REPORT_STATUS_UPDATE", req);
    if (rep != null) forwardCommandReply(ex, rep);
  }

  private void handleAlertStatus(HttpExchange ex, JsonNode body) throws Exception {
    String alertId = reqText(body, "alertId");
    ObjectNode payload = Json.obj().put("alertId", alertId);
    if (extractBearerToken(ex) != null) {
      BearerHandle handle = requireOperatorOrAdminBearer(ex);
      if (handle == null) return;
      Envelope rep = operatorRequest(ex, handle, "ALERT_STATUS", payload);
      if (rep != null) forwardCommandReply(ex, rep);
      return;
    }
    String username = reqText(body, "username");
    String password = reqText(body, "password");
    byte[] digest = secretDigest(username, password);
    OperatorReadSession cached = operatorReadSessions.get(username);
    if (cached != null && MessageDigest.isEqual(cached.secretDigest(), digest)
        && clock.millis() < cached.expiresAtMs() && !cached.client().isClosed()) {
      try {
        forwardCommandReply(ex, cached.client().request("ALERT_STATUS", payload));
        return;
      } catch (IOException | aegis.protocol.FrameException e) {
        evictReadSession(username, cached); // broken socket -> reopen once below
      }
    }
    // Cache miss, expired, different password or broken socket: authenticate for real.
    // Wrong password throws AuthFailure -> 401 and never touches cached data.
    if (!checkBridgeRateLimit(ex)) return;
    LoopbackEbspClient op = LoopbackEbspClient.openOperator(
        ssl, tlsPort, username, password, remoteClientIp(ex), bridgeClientIps);
    OperatorReadSession fresh = new OperatorReadSession(username, digest, op,
        clock.millis() + OPERATOR_READ_TTL_MS);
    Envelope rep;
    try {
      rep = op.request("ALERT_STATUS", payload);
    } catch (IOException | aegis.protocol.FrameException | RuntimeException e) {
      op.close();
      throw e;
    }
    cacheReadSession(fresh);
    forwardCommandReply(ex, rep);
  }

  private void cacheReadSession(OperatorReadSession fresh) {
    cleanupAdminSessions(); // also sweeps expired/closed read sessions
    while (operatorReadSessions.size() >= OPERATOR_READ_MAX
        && !operatorReadSessions.containsKey(fresh.username())) {
      OperatorReadSession oldest = null;
      for (OperatorReadSession s : operatorReadSessions.values()) {
        if (oldest == null || s.expiresAtMs() < oldest.expiresAtMs()) oldest = s;
      }
      if (oldest == null) break;
      evictReadSession(oldest.username(), oldest);
    }
    OperatorReadSession prev = operatorReadSessions.put(fresh.username(), fresh);
    if (prev != null && prev != fresh) prev.client().close();
  }

  private void evictReadSession(String username, OperatorReadSession s) {
    operatorReadSessions.remove(username, s);
    s.client().close();
  }

  private byte[] secretDigest(String username, String password) {
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec(readSessionKey, "HmacSHA256"));
      mac.update(username.getBytes(StandardCharsets.UTF_8));
      mac.update((byte) 0);
      return mac.doFinal(password.getBytes(StandardCharsets.UTF_8));
    } catch (java.security.GeneralSecurityException e) {
      throw new IllegalStateException("HmacSHA256 unavailable", e);
    }
  }

  int operatorReadSessionCount() { return operatorReadSessions.size(); }

  // ---- Admin session helpers -------------------------------------------------

  private AdminSession requireAdmin(HttpExchange ex) throws IOException {
    String token = extractBearerToken(ex);
    if (token == null || token.isEmpty()) {
      sendJson(ex, 401, Json.obj().put("ok", false).put("error", "admin login required"));
      return null;
    }
    AdminSession s = adminSessions.get(token);
    if (s == null || clock.millis() >= s.expiresAtMs() || s.client().isClosed()) {
      if (s != null) evictAdminSession(token, s);
      sendJson(ex, 401, Json.obj().put("ok", false).put("error", "admin session expired"));
      return null;
    }
    return s;
  }

  private void evictAdminSession(String token, AdminSession s) {
    adminSessions.remove(token, s);
    s.client().close();
  }

  private Envelope adminRequest(HttpExchange ex, AdminSession s, String type, ObjectNode payload)
      throws Exception {
    try {
      return s.client().request(type, payload);
    } catch (IOException | aegis.protocol.FrameException e) {
      evictAdminSession(s.token(), s);
      sendJson(ex, 401, Json.obj().put("ok", false).put("error", "admin session expired"));
      return null;
    }
  }

  private ObjectNode buildAuditQueryPayload(Map<String, String> query, int limit) {
    ObjectNode req = Json.obj().put("kind", "AUDIT").put("limit", limit);
    if (query.containsKey("offset")) {
      req.put("offset", parseInt(query.get("offset"), 0, 0, Integer.MAX_VALUE));
    }
    String action = query.get("action");
    if (action != null && !action.isBlank()) req.put("action", action.trim());
    String outcome = query.get("outcome");
    if (outcome != null && !outcome.isBlank()) req.put("outcome", outcome.trim());
    String q = query.get("query");
    if (q != null && !q.isBlank()) req.put("query", q.trim());
    String excl = query.get("excludeDuplicates");
    if (excl != null && !excl.isBlank()) {
      req.put("excludeDuplicates", "true".equalsIgnoreCase(excl.trim()) || "1".equals(excl.trim()));
    }
    String from = query.get("from");
    if (from != null && !from.isBlank()) req.put("from", from.trim());
    String to = query.get("to");
    if (to != null && !to.isBlank()) req.put("to", to.trim());
    String incidentType = query.get("incidentType");
    if (incidentType != null && !incidentType.isBlank()) req.put("incidentType", incidentType.trim());
    String severity = query.get("severity");
    if (severity != null && !severity.isBlank()) req.put("severity", severity.trim());
    String rawFloor = query.get("floorNumber");
    if (rawFloor == null || rawFloor.isBlank()) rawFloor = query.get("floor");
    if (rawFloor != null && !rawFloor.isBlank()) req.put("floorNumber", rawFloor.trim());
    return req;
  }

  private void handleAdminAuditExportCsv(HttpExchange ex, Map<String, String> query) throws Exception {
    AdminSession s = requireAdmin(ex);
    if (s == null) return;
    ObjectNode checkReq = buildAuditQueryPayload(query, 1);
    // Validate live SYSTEM_ADMIN RBAC/revocation & filter syntax inside MessageRouter over TLS.
    Envelope check = adminRequest(ex, s, "ADMIN_QUERY", checkReq);
    if (check == null) return;
    if ("ERROR".equals(check.type()) || !check.payload().path("ok").asBoolean(false)) {
      forwardDenied(ex, check);
      return;
    }
    ServerStore.AuditFilter filter;
    try {
      filter = MessageRouter.parseAuditFilterFromJson(checkReq);
    } catch (IllegalArgumentException bad) {
      sendJson(ex, 400, Json.obj().put("ok", false).put("code", "BAD_REQUEST")
          .put("error", scrub(bad.getMessage())));
      return;
    }
    List<ServerStore.AuditExportRow> rows = store.exportAuditRows(filter, 5000);
    StringBuilder csv = new StringBuilder(Math.max(256, rows.size() * 160));
    csv.append("seq_no,occurred_at,severity,incident_type,outcome,action,actor,scope,detail,sha256_hash,prev_hash\r\n");
    for (ServerStore.AuditExportRow r : rows) {
      csv.append(r.seqNo() == null ? "" : r.seqNo()).append(',')
          .append(PostIncidentReportBuilder.csvCell(r.occurredAt())).append(',')
          .append(PostIncidentReportBuilder.csvCell(r.severity())).append(',')
          .append(PostIncidentReportBuilder.csvCell(r.incidentType())).append(',')
          .append(PostIncidentReportBuilder.csvCell(r.outcome())).append(',')
          .append(PostIncidentReportBuilder.csvCell(r.action())).append(',')
          .append(PostIncidentReportBuilder.csvCell(r.actor())).append(',')
          .append(PostIncidentReportBuilder.csvCell(r.scope())).append(',')
          .append(PostIncidentReportBuilder.csvCell(r.detail())).append(',')
          .append(PostIncidentReportBuilder.csvCell(r.entryHash())).append(',')
          .append(PostIncidentReportBuilder.csvCell(r.prevHash()))
          .append("\r\n");
    }
    byte[] bytes = csv.toString().getBytes(StandardCharsets.UTF_8);
    ex.getResponseHeaders().set("Content-Type", "text/csv; charset=utf-8");
    ex.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"aegis-audit-export.csv\"");
    ex.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
    ex.getResponseHeaders().set("Cache-Control", "no-store");
    ex.sendResponseHeaders(200, bytes.length);
    try (OutputStream os = ex.getResponseBody()) {
      os.write(bytes);
    }
  }

  private void forwardAdminQuery(HttpExchange ex, ObjectNode payload) throws Exception {
    AdminSession s = requireAdmin(ex);
    if (s == null) return;
    Envelope rep = adminRequest(ex, s, "ADMIN_QUERY", payload);
    if (rep != null) forwardCommandReply(ex, rep);
  }

  private void forwardAdminCommand(HttpExchange ex, String type, ObjectNode payload) throws Exception {
    AdminSession s = requireAdmin(ex);
    if (s == null) return;
    Envelope rep = adminRequest(ex, s, type, payload);
    if (rep != null) forwardCommandReply(ex, rep);
  }

  private ObjectNode buildGrantApprove(JsonNode body) {
    ObjectNode p = Json.obj()
        .put("username", reqText(body, "username"))
        .put("buildingId", optText(body, "buildingId", config.buildingId()))
        .put("scope", optText(body, "scope", "PUBLISH"));
    String floorId = optText(body, "floorId", null);
    if (floorId != null && !floorId.isBlank()) {
      p.put("floorId", floorId);
    } else {
      Integer floorNumber = optFloor(body.get("floorNumber"));
      if (floorNumber == null) floorNumber = optFloor(body.get("floor"));
      if (floorNumber != null) {
        if (floorNumber < 1 || floorNumber > 10) {
          throw new BadRequest("floorNumber out of range 1..10");
        }
        p.put("floorNumber", floorNumber);
      }
    }
    return p;
  }

  private ObjectNode buildUserCreate(JsonNode body) {
    ObjectNode p = Json.obj()
        .put("username", reqText(body, "username"))
        .put("role", reqText(body, "role"))
        .put("buildingId", optText(body, "buildingId", config.buildingId()));
    String password = optText(body, "password", null);
    if (password != null) p.put("password", password);
    if (body.hasNonNull("autoGrant") && body.get("autoGrant").isBoolean()) {
      p.put("autoGrant", body.get("autoGrant").asBoolean());
    }
    String floorId = optText(body, "floorId", null);
    if (floorId != null) {
      p.put("floorId", floorId);
    } else {
      Integer floorNumber = optFloor(body.get("floorNumber"));
      if (floorNumber == null) floorNumber = optFloor(body.get("floor"));
      if (floorNumber != null) p.put("floorNumber", floorNumber);
    }
    return p;
  }

  private ObjectNode buildUserUpdateRole(JsonNode body) {
    ObjectNode p = Json.obj()
        .put("role", reqText(body, "role"))
        .put("buildingId", optText(body, "buildingId", config.buildingId()));
    if (body.hasNonNull("userId") && !body.get("userId").asText().isBlank()) {
      p.put("userId", body.get("userId").asText());
    } else {
      p.put("username", reqText(body, "username"));
    }
    if (body.hasNonNull("autoGrant") && body.get("autoGrant").isBoolean()) {
      p.put("autoGrant", body.get("autoGrant").asBoolean());
    }
    String floorId = optText(body, "floorId", null);
    if (floorId != null) {
      p.put("floorId", floorId);
    } else {
      Integer floorNumber = optFloor(body.get("floorNumber"));
      if (floorNumber == null) floorNumber = optFloor(body.get("floor"));
      if (floorNumber != null) p.put("floorNumber", floorNumber);
    }
    return p;
  }

  // ---- Real-Time Device Bridge REST routes -----------------------------------

  private WebDeviceBridgeRegistry.DeviceSession requireDeviceSession(HttpExchange ex) throws IOException {
    String token = extractBearerToken(ex);
    if (token == null || token.isEmpty()) {
      sendJson(ex, 401, Json.obj().put("ok", false).put("error", "device login required"));
      return null;
    }
    WebDeviceBridgeRegistry.DeviceSession s = deviceBridge == null ? null : deviceBridge.requireSession(token);
    if (s == null) {
      sendJson(ex, 401, Json.obj().put("ok", false).put("error", "device session expired"));
      return null;
    }
    return s;
  }

  private void handleDeviceLogin(HttpExchange ex, JsonNode body) throws Exception {
    if (!checkBridgeRateLimit(ex)) return;
    String deviceCode = reqText(body, "deviceCode");
    String secret = reqText(body, "secret");
    WebDeviceBridgeRegistry.DeviceSession session = deviceBridge.login(
        deviceCode, secret, remoteClientIp(ex));
    ObjectNode out = Json.obj()
        .put("ok", true)
        .put("token", session.token)
        .put("wsPort", wsPortSupplier.getAsInt())
        .put("wsTls", config.wsTls());
    out.set("device", session.deviceJson());
    sendJson(ex, 200, out);
  }

  private void handleDeviceLogout(HttpExchange ex) throws IOException {
    String token = extractBearerToken(ex);
    if (token == null || token.isEmpty()) {
      sendJson(ex, 401, Json.obj().put("ok", false).put("error", "device login required"));
      return;
    }
    if (deviceBridge != null) deviceBridge.logout(token);
    sendJson(ex, 200, Json.obj().put("ok", true));
  }

  private void handleDeviceAck(HttpExchange ex, JsonNode body) throws Exception {
    WebDeviceBridgeRegistry.DeviceSession s = requireDeviceSession(ex);
    if (s == null) return;
    String kind = reqText(body, "kind");
    String alertId = reqText(body, "alertId");
    int revision = intField(body, "revision", 0, 1, Integer.MAX_VALUE);
    String deliveryId = optText(body, "deliveryId", null);
    Envelope rep;
    try {
      rep = deviceBridge.sendAck(s, kind, alertId, revision, deliveryId);
    } catch (IllegalArgumentException bad) {
      throw new BadRequest(bad.getMessage());
    } catch (IOException | aegis.protocol.FrameException e) {
      deviceBridge.logout(s.token);
      sendJson(ex, 401, Json.obj().put("ok", false).put("error", "device session expired"));
      return;
    }
    forwardCommandReply(ex, rep);
  }

  private void handleDeviceSos(HttpExchange ex, JsonNode body) throws Exception {
    WebDeviceBridgeRegistry.DeviceSession s = requireDeviceSession(ex);
    if (s == null) return;
    Envelope rep;
    try {
      rep = deviceBridge.sendSos(s, body);
    } catch (IllegalArgumentException bad) {
      throw new BadRequest(bad.getMessage());
    } catch (IOException | aegis.protocol.FrameException e) {
      deviceBridge.logout(s.token);
      sendJson(ex, 401, Json.obj().put("ok", false).put("error", "device session expired"));
      return;
    }
    forwardCommandReply(ex, rep);
  }

  private void handleDeviceReports(HttpExchange ex, Map<String, String> query) throws Exception {
    WebDeviceBridgeRegistry.DeviceSession s = requireDeviceSession(ex);
    if (s == null) return;
    Envelope rep;
    try {
      rep = deviceBridge.listReports(s, query);
    } catch (IOException | aegis.protocol.FrameException e) {
      deviceBridge.logout(s.token);
      sendJson(ex, 401, Json.obj().put("ok", false).put("error", "device session expired"));
      return;
    }
    forwardCommandReply(ex, rep);
  }

  private void handleDeviceSync(HttpExchange ex, JsonNode body) throws Exception {
    WebDeviceBridgeRegistry.DeviceSession s = requireDeviceSession(ex);
    if (s == null) return;
    JsonNode known = body.has("knownLatestRevisionByAlert")
        ? body.get("knownLatestRevisionByAlert")
        : body.get("knownRevisions");
    ObjectNode res;
    try {
      res = deviceBridge.sync(s, known);
    } catch (IOException | aegis.protocol.FrameException e) {
      deviceBridge.logout(s.token);
      sendJson(ex, 401, Json.obj().put("ok", false).put("error", "device session expired"));
      return;
    }
    if (!res.path("ok").asBoolean(false)) {
      sendJson(ex, 400, res);
      return;
    }
    sendJson(ex, 200, res);
  }

  // ---- Static /client asset serving & LAN URL discovery ----------------------

  private void serveWebClientAsset(HttpExchange ex, String rel, String rawPath) throws IOException {
    String rawLower = rawPath == null ? "" : rawPath.toLowerCase(Locale.ROOT);
    if (rel == null || rel.isEmpty()
        || rel.contains("..") || rel.contains("//")
        || rel.startsWith("/") || rel.endsWith("/")
        || rawLower.contains("..") || rawLower.contains("%2e")
        || rawLower.contains("%2f") || rawLower.contains("%5c")
        || rawLower.contains("\\")
        || !SAFE_ASSET_REL_RE.matcher(rel).matches()) {
      sendJson(ex, 400, Json.obj().put("ok", false).put("error", "invalid asset path"));
      return;
    }
    String mime = staticMimeType(rel);
    if (mime == null) {
      sendJson(ex, 404, Json.obj().put("ok", false).put("error", "asset not found"));
      return;
    }
    try (InputStream is = WebBridgeServer.class.getResourceAsStream("/webclient/" + rel)) {
      if (is == null) {
        sendJson(ex, 404, Json.obj().put("ok", false).put("error", "web client asset not found"));
        return;
      }
      byte[] bytes = is.readAllBytes();
      ex.getResponseHeaders().set("Content-Type", mime);
      ex.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
      ex.getResponseHeaders().set("X-Frame-Options", "DENY");
      ex.getResponseHeaders().set("Referrer-Policy", "no-referrer");
      ex.getResponseHeaders().set("Cache-Control", "no-store");
      if (rel.toLowerCase(Locale.ROOT).endsWith(".html")) {
        ex.getResponseHeaders().set("Content-Security-Policy",
            "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; "
                + "img-src 'self' data:; connect-src 'self' ws: wss:; frame-ancestors 'none'");
      }
      ex.sendResponseHeaders(200, bytes.length);
      try (OutputStream os = ex.getResponseBody()) {
        os.write(bytes);
      }
    }
  }

  private static String staticMimeType(String path) {
    String lower = path.toLowerCase(Locale.ROOT);
    if (lower.endsWith(".html")) return "text/html; charset=utf-8";
    if (lower.endsWith(".css")) return "text/css; charset=utf-8";
    if (lower.endsWith(".js") || lower.endsWith(".mjs")) return "application/javascript; charset=utf-8";
    if (lower.endsWith(".svg")) return "image/svg+xml";
    if (lower.endsWith(".png")) return "image/png";
    if (lower.endsWith(".json")) return "application/json; charset=utf-8";
    if (lower.endsWith(".ico")) return "image/x-icon";
    return null;
  }

  private List<String> buildLanClientUrls(int boundPort) {
    LinkedHashSet<String> hosts = new LinkedHashSet<>();
    String adv = config.advertiseHost();
    if (adv != null && !adv.isBlank() && !"127.0.0.1".equals(adv.trim())
        && !"localhost".equalsIgnoreCase(adv.trim())) {
      hosts.add(adv.trim());
    }
    hosts.addAll(AegisServer.detectLanAddresses());
    if (hosts.isEmpty()) {
      hosts.add("127.0.0.1");
    }
    String scheme = config.wsTls() ? "https://" : "http://";
    List<String> urls = new java.util.ArrayList<>(hosts.size());
    for (String host : hosts) {
      urls.add(scheme + host + ":" + boundPort + "/client");
    }
    return urls;
  }

  private void forwardCommandReply(HttpExchange ex, Envelope reply) throws IOException {
    JsonNode p = reply.payload();
    if ("ERROR".equals(reply.type()) || !p.path("ok").asBoolean(false)) {
      forwardDenied(ex, reply);
      return;
    }
    sendJson(ex, 200, p);
  }

  private void forwardDenied(HttpExchange ex, Envelope reply) throws IOException {
    JsonNode p = reply.payload();
    String code = p.path("code").asText("ERROR");
    int status = switch (code) {
      case "FORBIDDEN" -> 403;
      case "NOT_FOUND" -> 404;
      case "CONFLICT", "DEVICE_OFFLINE", "HW_TEST_BLOCKED" -> 409;
      case "BAD_REQUEST", "BAD_PAYLOAD", "NO_TARGETS" -> 400;
      case "RATE_LIMITED" -> 429;
      case "TIMEOUT" -> 504;
      default -> 500;
    };
    ObjectNode err = Json.obj()
        .put("ok", false)
        .put("code", code)
        .put("error", scrub(p.path("message").asText(code)));
    if (p.has("passed") && p.get("passed").isBoolean()) err.put("passed", p.get("passed").asBoolean());
    if (p.hasNonNull("summary")) err.put("summary", scrub(p.get("summary").asText()));
    if (p.hasNonNull("component")) err.put("component", p.get("component").asText());
    if (p.hasNonNull("deviceCode")) err.put("deviceCode", p.get("deviceCode").asText());
    if (p.hasNonNull("testId")) err.put("testId", p.get("testId").asText());
    if (p.hasNonNull("durationMs") && p.get("durationMs").isIntegralNumber()) {
      err.put("durationMs", p.get("durationMs").asInt());
    }
    if (p.hasNonNull("details")) err.set("details", p.get("details"));
    if (p.hasNonNull("auditId")) err.put("auditId", p.get("auditId").asText());
    sendJson(ex, status, err);
  }

  // ---- HTTP helpers ----------------------------------------------------------

  private void addCors(HttpExchange ex, String origin, String hostHeader) {
    if (origin != null && !origin.isBlank()
        && OriginPolicy.isAllowed(origin, hostHeader, allowedOrigins, -1, allowedHosts, config.wsTls())) {
      ex.getResponseHeaders().set("Access-Control-Allow-Origin", origin);
      ex.getResponseHeaders().set("Vary", "Origin");
    }
    ex.getResponseHeaders().set("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
    ex.getResponseHeaders().set("Access-Control-Allow-Headers", "Content-Type, Authorization");
    ex.getResponseHeaders().set("Access-Control-Expose-Headers", "Content-Disposition");
    ex.getResponseHeaders().set("Access-Control-Max-Age", "600");
  }

  private static JsonNode readJsonBody(HttpExchange ex) throws IOException {
    byte[] raw;
    try (InputStream is = ex.getRequestBody()) {
      raw = is.readNBytes(MAX_BODY + 1);
    }
    if (raw.length > MAX_BODY) throw new BadRequest("body too large");
    if (raw.length == 0) return Json.obj();
    try {
      JsonNode n = Json.MAPPER.readTree(raw);
      if (!n.isObject()) throw new BadRequest("JSON body must be an object");
      return n;
    } catch (BadRequest e) {
      throw e;
    } catch (Exception e) {
      throw new BadRequest("invalid JSON body");
    }
  }

  private static void sendJson(HttpExchange ex, int status, JsonNode payload) throws IOException {
    byte[] bytes = Json.write(payload).getBytes(StandardCharsets.UTF_8);
    ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
    ex.sendResponseHeaders(status, bytes.length);
    try (OutputStream os = ex.getResponseBody()) {
      os.write(bytes);
    }
  }

  private static void safeSendJson(HttpExchange ex, int status, JsonNode payload) {
    try {
      sendJson(ex, status, payload);
    } catch (IOException ignored) {
      // client already gone
    }
  }

  private static Map<String, String> parseQuery(String raw) {
    Map<String, String> out = new HashMap<>();
    if (raw == null || raw.isBlank()) return out;
    for (String pair : raw.split("&")) {
      int eq = pair.indexOf('=');
      if (eq <= 0) continue;
      String k = URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8);
      String v = URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
      out.put(k, v);
    }
    return out;
  }

  private static String reqText(JsonNode n, String field) {
    JsonNode v = n.get(field);
    if (v == null || !v.isTextual() || v.asText().isBlank()) {
      throw new BadRequest(field + " is required");
    }
    return v.asText();
  }

  private static boolean reqBool(JsonNode n, String field) {
    JsonNode v = n.get(field);
    if (v == null || !v.isBoolean()) throw new BadRequest(field + " boolean is required");
    return v.asBoolean();
  }

  private static String optText(JsonNode n, String field, String fallback) {
    JsonNode v = n.get(field);
    if (v == null || v.isNull()) return fallback;
    String s = v.asText();
    return s.isBlank() ? fallback : s;
  }

  private static int intField(JsonNode n, String field, int fallback, int lo, int hi) {
    JsonNode v = n.get(field);
    if (v == null || v.isNull() || (v.isTextual() && v.asText().isBlank())) return fallback;
    int val;
    if (v.isIntegralNumber()) val = v.asInt();
    else if (v.isTextual()) {
      try { val = Integer.parseInt(v.asText().trim()); }
      catch (NumberFormatException e) { throw new BadRequest(field + " must be an integer"); }
    } else throw new BadRequest(field + " must be an integer");
    if (val < lo || val > hi) throw new BadRequest(field + " out of range " + lo + ".." + hi);
    return val;
  }

  private static int parseInt(String raw, int fallback, int lo, int hi) {
    if (raw == null || raw.isBlank()) return fallback;
    try {
      int v = Integer.parseInt(raw.trim());
      return Math.max(lo, Math.min(v, hi));
    } catch (NumberFormatException e) {
      return fallback;
    }
  }

  private static Integer parseOptionalFloor(String raw) {
    if (raw == null) return null;
    String s = raw.trim();
    if (s.isEmpty() || "ALL".equalsIgnoreCase(s)) return null;
    if ((s.startsWith("F") || s.startsWith("f")) && s.length() > 1) {
      s = s.substring(1);
    }
    try {
      int v = Integer.parseInt(s);
      if (v == 0) return null;
      if (v < 0) throw new BadRequest("invalid floor: " + raw);
      return v;
    } catch (NumberFormatException e) {
      throw new BadRequest("invalid floor: " + raw);
    }
  }

  private static Integer optFloor(JsonNode v) {
    if (v == null || v.isNull()) return null;
    if (v.isIntegralNumber()) return v.asInt();
    String s = v.asText().trim();
    if (s.isEmpty() || "ALL".equalsIgnoreCase(s)) return null;
    try { return Integer.parseInt(s); }
    catch (NumberFormatException e) { throw new BadRequest("invalid floor: " + s); }
  }

  private static Integer floorFromZoneNode(JsonNode v) {
    if (v == null || v.isNull() || !v.isTextual()) return null;
    Matcher m = ZONE_WITH_FLOOR_RE.matcher(v.asText().trim());
    return m.matches() ? Integer.parseInt(m.group(1)) : null;
  }

  private static String optZone(JsonNode v) {
    if (v == null || v.isNull()) return null;
    String s = v.asText().trim().toUpperCase();
    if (s.isEmpty() || "ALL".equals(s)) return null;
    if (s.contains("-")) s = s.substring(s.lastIndexOf('-') + 1);
    if (s.length() != 1 || "ABCD".indexOf(s.charAt(0)) < 0) {
      throw new BadRequest("zone must be A..D");
    }
    return s;
  }

  static String scrub(String msg) {
    if (msg == null) return "error";
    String clean = ARGON2_RE.matcher(msg).replaceAll("***");
    clean = SECRET_RE.matcher(clean).replaceAll("$1***").replace('\n', ' ');
    return clean.length() > 300 ? clean.substring(0, 300) : clean;
  }

  private static final class BadRequest extends RuntimeException {
    BadRequest(String m) { super(m); }
  }
}
