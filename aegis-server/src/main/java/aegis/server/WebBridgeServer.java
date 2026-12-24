package aegis.server;

import aegis.protocol.Envelope;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.net.ssl.SSLContext;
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
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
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
      "(?i)(\"?(?:password(?:_hash|Hash)?|credential(?:_hash|Hash)?|secret|token|api[_-]?key)\"?\\s*[=:]\\s*)(?:\"[^\"]*\"|'[^']*'|[^\\s,;}]+)");
  private static final Pattern ARGON2_RE = Pattern.compile(
      "\\$argon2(?:id|i|d)\\$(?:v=\\d+\\$)?[A-Za-z0-9_=,-]+\\$[A-Za-z0-9+/=_-]+(?:\\$[A-Za-z0-9+/=_-]+)?|\\$argon2(?:id|i|d)\\$[^\\s\"';}]+");
  private static final Pattern ZONE_WITH_FLOOR_RE = Pattern.compile("(?i)^F(\\d{1,2})-[A-D]$");

  private final ServerConfig config;
  private final int tlsPort;
  private final ServerStore store;
  private final aegis.persistence.Db db;
  private final AlertService alertService;
  private final StatusFeedService status;
  private final Clock clock;
  private final Set<String> allowedOrigins;
  private final Map<String, AdminSession> adminSessions = new ConcurrentHashMap<>();
  static final int MAX_ADMIN_SESSIONS = 32;
  private final AtomicLong adminSessionSeq = new AtomicLong();
  /** Roll-call read sessions reused across /api/alert-status polls (no Argon2id/audit per poll). */
  private final Map<String, OperatorReadSession> operatorReadSessions = new ConcurrentHashMap<>();
  static final int OPERATOR_READ_MAX = 16;
  static final long OPERATOR_READ_TTL_MS = 5 * 60_000L;
  /** Per-process random key: cached password digests are HMACs, never raw/unsalted hashes. */
  private final byte[] readSessionKey = new byte[32];

  private SSLContext ssl;
  private JavaFleetManager fleet;
  private HttpServer http;
  private ExecutorService executor;
  private ScheduledExecutorService janitor;

  private record AdminSession(String token, LoopbackEbspClient client, String username,
                              String role, long seq, long expiresAtMs) {}

  private record OperatorReadSession(String username, byte[] secretDigest, LoopbackEbspClient client,
                                     long expiresAtMs) {}

  WebBridgeServer(ServerConfig config, int tlsPort, ServerStore store, aegis.persistence.Db db,
                  AlertService alertService, StatusFeedService status, Clock clock) {
    this.config = config;
    this.tlsPort = tlsPort;
    this.store = store;
    this.db = db;
    this.alertService = alertService;
    this.status = status;
    this.clock = clock;
    this.allowedOrigins = parseOrigins(config.bridgeOrigins());
    RANDOM.nextBytes(readSessionKey);
  }

  private static Set<String> parseOrigins(String raw) {
    Set<String> out = new LinkedHashSet<>();
    out.add("http://localhost:5173");
    out.add("http://127.0.0.1:5173");
    if (raw != null) {
      for (String part : raw.split(",")) {
        String s = part.trim();
        if (!s.isEmpty()) out.add(s);
      }
    }
    return out;
  }

  int start(int port) throws Exception {
    this.ssl = LoopbackEbspClient.pinnedContext(config.keystore(), config.keystorePassword());
    this.executor = Executors.newVirtualThreadPerTaskExecutor();
    this.janitor = Executors.newSingleThreadScheduledExecutor(r -> {
      Thread t = new Thread(r, "aegis-bridge-janitor");
      t.setDaemon(true);
      return t;
    });
    this.janitor.scheduleAtFixedRate(this::cleanupAdminSessions,
        CLEANUP_INTERVAL_SEC, CLEANUP_INTERVAL_SEC, TimeUnit.SECONDS);
    this.fleet = new JavaFleetManager(ssl, tlsPort, store, db, alertService, status, executor);
    this.http = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 64);
    this.http.setExecutor(executor);
    this.http.createContext("/", this::handle);
    this.http.start();
    return this.http.getAddress().getPort();
  }

  int port() { return http == null ? -1 : http.getAddress().getPort(); }

  void stop() {
    if (http != null) http.stop(0);
    if (janitor != null) janitor.shutdownNow();
    if (fleet != null) fleet.stop();
    for (AdminSession s : adminSessions.values()) s.client().close();
    adminSessions.clear();
    for (OperatorReadSession s : operatorReadSessions.values()) s.client().close();
    operatorReadSessions.clear();
    if (executor != null) executor.shutdownNow();
  }

  void cleanupAdminSessions() {
    long now = clock.millis();
    for (Map.Entry<String, AdminSession> entry : adminSessions.entrySet()) {
      AdminSession s = entry.getValue();
      if (now >= s.expiresAtMs() || s.client().isClosed()) {
        if (adminSessions.remove(entry.getKey(), s)) {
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
      addCors(ex, origin);
      String method = ex.getRequestMethod();
      if ("OPTIONS".equalsIgnoreCase(method)) {
        ex.sendResponseHeaders(204, -1);
        return;
      }
      String path = ex.getRequestURI().getPath();
      Map<String, String> query = parseQuery(ex.getRequestURI().getRawQuery());
      if ("GET".equalsIgnoreCase(method)) {
        routeGet(ex, path, query);
      } else if ("POST".equalsIgnoreCase(method)) {
        if (origin != null && !origin.isBlank() && !allowedOrigins.contains(origin)) {
          sendJson(ex, 403, Json.obj().put("ok", false).put("error", "origin not allowed"));
          return;
        }
        JsonNode body = readJsonBody(ex);
        routePost(ex, path, body);
      } else {
        sendJson(ex, 405, Json.obj().put("ok", false).put("error", "method not allowed"));
      }
    } catch (BadRequest e) {
      safeSendJson(ex, 400, Json.obj().put("ok", false).put("error", scrub(e.getMessage())));
    } catch (LoopbackEbspClient.AuthFailure e) {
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

  private void routeGet(HttpExchange ex, String path, Map<String, String> query) throws Exception {
    switch (path) {
      case "/api/health" -> sendJson(ex, 200, Json.obj()
          .put("ok", true)
          .put("mode", "java-ebsp-bridge")
          .put("tlsPort", tlsPort)
          .put("tlsOpen", true)
          .put("bridgePort", port())
          .put("fleetCount", fleet.activeCount()));
      case "/api/fleet/stats" -> sendJson(ex, 200, fleet.stats());
      case "/api/templates" -> {
        ObjectNode o = Json.obj().put("ok", true).put("buildingId", config.buildingId());
        o.set("templates", store.listTemplates());
        o.set("floors", store.listFloors(config.buildingId()));
        o.set("zones", store.listZones(config.buildingId()));
        sendJson(ex, 200, o);
      }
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
            .put("limit", parseInt(query.get("limit"), 200, 1, 500));
        forwardAdminQuery(ex, req);
      }
      case "/api/admin/audit" -> {
        ObjectNode req = Json.obj().put("kind", "AUDIT")
            .put("limit", parseInt(query.get("limit"), 100, 1, 300));
        if (query.containsKey("action")) req.put("action", query.get("action"));
        if (query.containsKey("outcome")) req.put("outcome", query.get("outcome"));
        forwardAdminQuery(ex, req);
      }
      default -> sendJson(ex, 404, Json.obj().put("ok", false).put("error", "unknown endpoint"));
    }
  }

  // ---- POST routes -----------------------------------------------------------

  private void routePost(HttpExchange ex, String path, JsonNode body) throws Exception {
    switch (path) {
      case "/api/fleet/start" -> {
        if (!requireFleetAuth(ex, body)) return;
        int count = intField(body, "count", 20, 1, 200);
        int silentFloor = intField(body, "silentFloor", 0, 0, 10);
        sendJson(ex, 200, fleet.start(count, silentFloor));
      }
      case "/api/fleet/stop" -> {
        if (!requireFleetAuth(ex, body)) return;
        sendJson(ex, 200, Json.obj().put("ok", true).put("stopped", fleet.stop()));
      }
      case "/api/admin/login" -> handleAdminLogin(ex, body);
      case "/api/admin/logout" -> handleAdminLogout(ex);
      case "/api/admin/grants/approve" -> forwardAdminCommand(ex, "ADMIN_GRANT_APPROVE", buildGrantApprove(body));
      case "/api/admin/grants/revoke" -> forwardAdminCommand(ex, "ADMIN_GRANT_REVOKE",
          Json.obj().put("grantId", reqText(body, "grantId")));
      case "/api/admin/devices/enroll" -> forwardAdminCommand(ex, "ADMIN_DEVICE_ENROLL", Json.obj()
          .put("deviceCode", reqText(body, "deviceCode"))
          .put("buildingId", optText(body, "buildingId", config.buildingId()))
          .put("floorNumber", intField(body, "floorNumber", 0, 1, 10))
          .put("zoneCode", reqText(body, "zoneCode")));
      case "/api/admin/devices/toggle" -> {
        ObjectNode p = Json.obj().put("enabled", reqBool(body, "enabled"));
        if (body.hasNonNull("deviceId")) p.put("deviceId", body.get("deviceId").asText());
        else p.put("deviceCode", reqText(body, "deviceCode"));
        forwardAdminCommand(ex, "ADMIN_DEVICE_TOGGLE", p);
      }
      case "/api/admin/users/toggle" -> {
        ObjectNode p = Json.obj().put("enabled", reqBool(body, "enabled"));
        if (body.hasNonNull("userId")) p.put("userId", body.get("userId").asText());
        else p.put("username", reqText(body, "username"));
        forwardAdminCommand(ex, "ADMIN_USER_TOGGLE", p);
      }
      case "/api/publish" -> handlePublish(ex, body);
      case "/api/update" -> handleUpdate(ex, body);
      case "/api/cancel" -> handleCancel(ex, body);
      case "/api/all-clear" -> handleAllClear(ex, body);
      case "/api/alert-status" -> handleAlertStatus(ex, body);
      default -> sendJson(ex, 404, Json.obj().put("ok", false).put("error", "unknown endpoint"));
    }
  }

  /**
   * Fleet start/stop requires either a valid admin Bearer session token OR valid operator
   * username/password credentials (EMPLOYEE/DEVICE rejected with 403).
   */
  private boolean requireFleetAuth(HttpExchange ex, JsonNode body) throws Exception {
    String auth = ex.getRequestHeaders().getFirst("Authorization");
    if (auth != null && auth.startsWith("Bearer ")) {
      return requireAdmin(ex) != null;
    }
    String username = optText(body, "username", null);
    String password = optText(body, "password", null);
    if (username == null || password == null) {
      sendJson(ex, 401, Json.obj().put("ok", false).put("error", "authentication required"));
      return false;
    }
    try (LoopbackEbspClient op = LoopbackEbspClient.openOperator(ssl, tlsPort, username, password)) {
      if ("EMPLOYEE".equals(op.role()) || "DEVICE".equals(op.role())) {
        sendJson(ex, 403, Json.obj().put("ok", false).put("code", "FORBIDDEN")
            .put("error", "operator role required"));
        return false;
      }
      return true;
    }
  }

  private void handleAdminLogin(HttpExchange ex, JsonNode body) throws Exception {
    cleanupAdminSessions();
    String username = reqText(body, "username");
    String password = reqText(body, "password");
    LoopbackEbspClient client = LoopbackEbspClient.openOperator(ssl, tlsPort, username, password);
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
        AdminSession oldest = null;
        for (AdminSession existing : adminSessions.values()) {
          if (oldest == null
              || existing.expiresAtMs() < oldest.expiresAtMs()
              || (existing.expiresAtMs() == oldest.expiresAtMs() && existing.seq() < oldest.seq())) {
            oldest = existing;
          }
        }
        if (oldest == null) break;
        evictAdminSession(oldest.token(), oldest);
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
    String auth = ex.getRequestHeaders().getFirst("Authorization");
    if (auth == null || !auth.startsWith("Bearer ")) {
      sendJson(ex, 401, Json.obj().put("ok", false).put("error", "admin login required"));
      return;
    }
    String token = auth.substring(7).trim();
    if (token.isEmpty()) {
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

  private void handlePublish(HttpExchange ex, JsonNode body) throws Exception {
    String username = reqText(body, "username");
    String password = reqText(body, "password");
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
    try (LoopbackEbspClient op = LoopbackEbspClient.openOperator(ssl, tlsPort, username, password)) {
      if (silent && fleet.silentCode() == null
          && !"EMPLOYEE".equals(op.role()) && !"DEVICE".equals(op.role())) {
        int sf = floor == null ? 1 : floor;
        fleet.start(12, sf);
      }
      Envelope rep = op.request("ALERT_PUBLISH", p);
      forwardCommandReply(ex, rep);
    }
  }

  private void handleUpdate(HttpExchange ex, JsonNode body) throws Exception {
    String username = reqText(body, "username");
    String password = reqText(body, "password");
    ObjectNode p = Json.obj()
        .put("requestId", optText(body, "requestId", UUID.randomUUID().toString()))
        .put("alertId", reqText(body, "alertId"));
    if (body.hasNonNull("title") && !body.get("title").asText().isBlank()) {
      p.put("title", body.get("title").asText());
    }
    if (body.hasNonNull("instruction") && !body.get("instruction").asText().isBlank()) {
      p.put("instruction", body.get("instruction").asText());
    }
    try (LoopbackEbspClient op = LoopbackEbspClient.openOperator(ssl, tlsPort, username, password)) {
      forwardCommandReply(ex, op.request("ALERT_UPDATE", p));
    }
  }

  private void handleCancel(HttpExchange ex, JsonNode body) throws Exception {
    String username = reqText(body, "username");
    String password = reqText(body, "password");
    ObjectNode p = Json.obj()
        .put("requestId", optText(body, "requestId", UUID.randomUUID().toString()))
        .put("alertId", reqText(body, "alertId"))
        .put("reason", optText(body, "reason", "Operator cancel via dashboard"));
    try (LoopbackEbspClient op = LoopbackEbspClient.openOperator(ssl, tlsPort, username, password)) {
      forwardCommandReply(ex, op.request("ALERT_CANCEL", p));
    }
  }

  /** Compound All-Clear: cancels the prior incident (tombstone) + optionally sends INFO ALL_CLEAR (+10m expiry). */
  private void handleAllClear(HttpExchange ex, JsonNode body) throws Exception {
    String username = reqText(body, "username");
    String password = reqText(body, "password");
    String alertId = optText(body, "alertId", null);
    boolean sendNotice = !body.has("sendNotice") || body.get("sendNotice").asBoolean(true);
    Integer floor = optFloor(body.get("floor"));
    if (floor == null) floor = optFloor(body.get("floorNumber"));
    JsonNode rawZone = body.hasNonNull("zone") ? body.get("zone") : body.get("zoneCode");
    if (floor == null) floor = floorFromZoneNode(rawZone);
    String zone = optZone(rawZone);

    try (LoopbackEbspClient op = LoopbackEbspClient.openOperator(ssl, tlsPort, username, password)) {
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
        // Infer scope from the cancelled alert when caller omitted floor/zone
        // so ALL_CLEAR is never sent to the wrong floor or entire building.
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
        Envelope p = op.request("ALERT_PUBLISH", pub);
        if (!p.payload().path("ok").asBoolean(false)) {
          forwardCommandReply(ex, p);
          return;
        }
        allClearId = p.payload().path("alertId").asText();
        deliveryCount = p.payload().path("deliveryCount").asInt();
      }
      ObjectNode out = Json.obj().put("ok", true).put("deliveryCount", deliveryCount);
      if (cancelledId != null) out.put("cancelledAlertId", cancelledId);
      if (allClearId != null) {
        out.put("allClearAlertId", allClearId);
        out.put("alertId", allClearId);
      }
      sendJson(ex, 200, out);
    }
  }

  private void handleAlertStatus(HttpExchange ex, JsonNode body) throws Exception {
    String username = reqText(body, "username");
    String password = reqText(body, "password");
    String alertId = reqText(body, "alertId");
    ObjectNode payload = Json.obj().put("alertId", alertId);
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
    LoopbackEbspClient op = LoopbackEbspClient.openOperator(ssl, tlsPort, username, password);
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
    String auth = ex.getRequestHeaders().getFirst("Authorization");
    if (auth == null || !auth.startsWith("Bearer ")) {
      sendJson(ex, 401, Json.obj().put("ok", false).put("error", "admin login required"));
      return null;
    }
    String token = auth.substring(7).trim();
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
    } catch (IOException e) {
      evictAdminSession(s.token(), s);
      sendJson(ex, 401, Json.obj().put("ok", false).put("error", "admin session expired"));
      return null;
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
      case "CONFLICT" -> 409;
      case "BAD_REQUEST", "BAD_PAYLOAD", "NO_TARGETS" -> 400;
      case "RATE_LIMITED" -> 429;
      default -> 500;
    };
    ObjectNode err = Json.obj()
        .put("ok", false)
        .put("code", code)
        .put("error", scrub(p.path("message").asText(code)));
    sendJson(ex, status, err);
  }

  // ---- HTTP helpers ----------------------------------------------------------

  private void addCors(HttpExchange ex, String origin) {
    if (origin != null && allowedOrigins.contains(origin)) {
      ex.getResponseHeaders().set("Access-Control-Allow-Origin", origin);
      ex.getResponseHeaders().set("Vary", "Origin");
    }
    ex.getResponseHeaders().set("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
    ex.getResponseHeaders().set("Access-Control-Allow-Headers", "Content-Type, Authorization");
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
