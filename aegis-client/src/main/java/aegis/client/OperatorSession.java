package aegis.client;

import aegis.networklab.DiscoveryClient;
import aegis.networklab.DiscoveryRejectedException;
import aegis.protocol.Envelope;
import aegis.protocol.FrameCodec;
import aegis.protocol.FrameCodecImpl;
import aegis.protocol.FrameException;
import aegis.protocol.Protocol;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Persistent EBSP/2.0 TLS operator session (pure Java, headless and unit-testable).
 * Supports both Operator commands (templates, publish, update, cancel, all-clear,
 * ALERT_STATUS roll-call, STATUS_SUBSCRIBE/SOS) and full SYSTEM_ADMIN operations
 * (overview, users, grants, devices, device enroll, device/user toggle, audit) over
 * a SINGLE pinned TLS port (:9443) — works identically from a second machine over LAN.
 */
public final class OperatorSession implements AutoCloseable {

  /** Invoked at most once when the underlying TLS session drops unexpectedly (EOF, IO error, server kick). */
  @FunctionalInterface
  public interface DisconnectListener {
    void onDisconnect(String reason, Throwable cause);
  }

  /** Target scope of an alert: null floorNumber = building-wide; null zoneCode = whole floor/building. */
  public record AlertScope(Integer floorNumber, String zoneCode) {}

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private final String host;
  private final int port;
  private final String username;
  private final String userId;
  private final String role;
  private final String discoveryNote;
  private final long heartbeatIntervalMs;
  private final Socket socket;
  private final InputStream in;
  private final OutputStream out;
  private final FrameCodec codec = new FrameCodecImpl();
  private final Object writeLock = new Object();
  private final Map<String, CompletableFuture<Envelope>> waiters = new ConcurrentHashMap<>();
  private final AtomicBoolean open = new AtomicBoolean(true);
  private final AtomicBoolean closedByUser = new AtomicBoolean(false);
  private final AtomicBoolean disconnectNotified = new AtomicBoolean(false);
  private final AtomicLong lastFrameAt = new AtomicLong(System.currentTimeMillis());
  private volatile DisconnectListener disconnectListener;
  private volatile String disconnectReason;
  private volatile Throwable disconnectCause;
  private final Thread readerThread;
  private final Thread heartbeatThread;

  private OperatorSession(String host, int port, String username, String userId, String role,
                          String discoveryNote, long heartbeatIntervalMs, Socket socket) throws IOException {
    this.host = host;
    this.port = port;
    this.username = username;
    this.userId = userId;
    this.role = role;
    this.discoveryNote = discoveryNote;
    this.heartbeatIntervalMs = Math.max(100L, heartbeatIntervalMs);
    this.socket = socket;
    this.socket.setSoTimeout((int) Math.min(this.heartbeatIntervalMs, Integer.MAX_VALUE));
    this.in = socket.getInputStream();
    this.out = socket.getOutputStream();
    this.lastFrameAt.set(System.currentTimeMillis());
    this.readerThread = Thread.ofVirtual().name("aegis-op-reader").start(this::readLoop);
    this.heartbeatThread = Thread.ofVirtual().name("aegis-op-hb").start(this::heartbeatLoop);
  }

  public static OperatorSession connect(String hostOrAuto, int port, Path truststore,
                                        String truststorePassword, String username, String password)
      throws IOException, FrameException {
    String envKs = System.getenv(ClientConfig.ENV_CLIENT_KEYSTORE);
    Path clientKs = (envKs != null && !envKs.isBlank()) ? Path.of(envKs.trim()) : null;
    String envKp = System.getenv(ClientConfig.ENV_CLIENT_KEYPASS);
    String clientKp = (envKp != null && !envKp.isBlank()) ? envKp : null;
    return connect(hostOrAuto, port, truststore, truststorePassword, clientKs, clientKp, username, password);
  }

  public static OperatorSession connect(String hostOrAuto, int port, Path truststore,
                                        String truststorePassword,
                                        Path clientKeystore, String clientKeystorePassword,
                                        String username, String password)
      throws IOException, FrameException {
    return connect(hostOrAuto, port, truststore, truststorePassword, clientKeystore, clientKeystorePassword,
        username, password,
        TrustedDiscovery.broadcast(TrustedDiscovery.DEFAULT_DISCOVERY_PORT, TrustedDiscovery.DEFAULT_TIMEOUT_MS));
  }

  public static OperatorSession connect(String hostOrAuto, int port, Path truststore,
                                        String truststorePassword,
                                        Path clientKeystore, String clientKeystorePassword,
                                        String username, String password,
                                        TrustedDiscovery.EndpointResolver resolver)
      throws IOException, FrameException {
    if (clientKeystore != null && (clientKeystorePassword == null || clientKeystorePassword.isBlank())) {
      throw new IOException(
          "clientKeystorePassword required when clientKeystore is set (--client-keypass or AEGIS_CLIENT_KEYPASS)");
    }
    SSLContext sslCtx = TlsSupport.clientContext(
        truststore, truststorePassword, clientKeystore, clientKeystorePassword);
    String targetHost = hostOrAuto;
    int targetPort = port;
    String note = "";
    String discoveryNonce = null;
    String discoveryServerId = null;
    if ("auto".equalsIgnoreCase(hostOrAuto)) {
      TrustedDiscovery.EndpointResolver activeResolver = resolver != null
          ? resolver
          : TrustedDiscovery.broadcast(TrustedDiscovery.DEFAULT_DISCOVERY_PORT, TrustedDiscovery.DEFAULT_TIMEOUT_MS);
      try {
        DiscoveryClient.TrustedServer ts = activeResolver.resolve(sslCtx);
        targetHost = ts.serverHost();
        targetPort = ts.tlsPort();
        discoveryNonce = ts.nonce();
        discoveryServerId = ts.serverId();
        note = "Trusted TLS discovery: " + ts.serverId();
      } catch (DiscoveryRejectedException dre) {
        if (TrustedDiscovery.isTimeoutWithoutReply(dre)) {
          targetHost = "127.0.0.1";
          note = "UDP discovery timeout -> fallback 127.0.0.1 (" + dre.getMessage() + ")";
        } else {
          String reason = "Trusted discovery rejected: " + dre.getMessage();
          System.err.println("[operator] " + reason);
          throw new IOException(reason, dre);
        }
      }
    }
    SSLSocket sock = TlsSupport.createVerifiedSocket(sslCtx, targetHost, targetPort, 15_000);
    sock.setTcpNoDelay(true);
    sock.setSoTimeout(15_000);
    FrameCodec codec = new FrameCodecImpl();
    try {
      ObjectNode helloPayload = MAPPER.createObjectNode().put("clientType", "OPERATOR");
      if (discoveryNonce != null && !discoveryNonce.isBlank()) {
        helloPayload.put("nonce", discoveryNonce);
      }
      Envelope sh = handshakeRequest(sock, codec, "HELLO", helloPayload, "SERVER_HELLO");
      if (discoveryNonce != null && !discoveryNonce.isBlank()) {
        JsonNode echoedNode = sh.payload().get("nonce");
        if (echoedNode == null || !echoedNode.isTextual() || !discoveryNonce.equals(echoedNode.asText())) {
          throw new IOException("SERVER_HELLO missing or mismatched nonce after trusted discovery");
        }
      }
      if (discoveryServerId != null && !discoveryServerId.isBlank()) {
        TlsSupport.verifyPeerCommonName(sock, discoveryServerId);
        JsonNode claimedNode = sh.payload().get("serverId");
        if (claimedNode == null || !claimedNode.isTextual() || !discoveryServerId.equals(claimedNode.asText())) {
          throw new IOException("SERVER_HELLO missing or mismatched serverId after trusted discovery: "
              + (claimedNode == null ? "<missing>" : claimedNode.asText()));
        }
      }
      long hb = sh.payload().path("heartbeatIntervalMs").asLong(10_000L);
      Envelope auth = handshakeRequest(sock, codec, "AUTH_OPERATOR",
          MAPPER.createObjectNode().put("username", username).put("password", password), "AUTH_RESULT");
      if (!auth.payload().path("ok").asBoolean(false)) {
        String code = auth.payload().path("code").asText("AUTH_FAILED");
        String msg = auth.payload().path("message").asText(code);
        sock.close();
        throw new IOException("AUTH_OPERATOR rejected (" + code + "): " + msg);
      }
      long authHb = auth.payload().path("heartbeatIntervalMs").asLong(hb);
      return new OperatorSession(targetHost, targetPort, username,
          auth.payload().path("userId").asText(""),
          auth.payload().path("role").asText(""),
          note, authHb, sock);
    } catch (IOException | FrameException | RuntimeException e) {
      try { sock.close(); } catch (IOException ignored) {}
      throw e;
    }
  }

  private static Envelope handshakeRequest(Socket sock, FrameCodec codec, String type, JsonNode payload,
                                           String expectedReplyType)
      throws IOException, FrameException {
    String msgId = "op-" + UUID.randomUUID();
    codec.writeFrame(sock.getOutputStream(),
        new Envelope(Protocol.VERSION, type, msgId, null, Instant.now().toString(), payload));
    long deadline = System.nanoTime() + 15_000_000_000L;
    while (System.nanoTime() < deadline) {
      Envelope reply = codec.readFrame(sock.getInputStream());
      if (msgId.equals(reply.correlationId())) {
        if (!expectedReplyType.equals(reply.type())) {
          throw new IOException("expected " + expectedReplyType + " for " + type
              + " but got " + reply.type() + ": " + reply.payload());
        }
        return reply;
      }
    }
    throw new IOException("timeout waiting for " + expectedReplyType + " reply to " + type);
  }

  public String host() { return host; }
  public int port() { return port; }
  public String username() { return username; }
  public String userId() { return userId; }
  public String role() { return role; }
  public String discoveryNote() { return discoveryNote; }
  public boolean isAdmin() { return "SYSTEM_ADMIN".equals(role); }
  public boolean isOpen() { return open.get() && !socket.isClosed(); }

  /**
   * Register a callback for unexpected disconnections (server shutdown, network drop, admin kick).
   * If the session already dropped before registration, the listener is invoked immediately.
   * Voluntary {@link #close()} does not invoke this listener.
   */
  public void setDisconnectListener(DisconnectListener listener) {
    this.disconnectListener = listener;
    if (listener != null && !open.get() && !closedByUser.get()
        && disconnectNotified.compareAndSet(false, true)) {
      invokeDisconnectListener(listener,
          disconnectReason == null ? "connection closed" : disconnectReason, disconnectCause);
    }
  }

  /**
   * Infers target scope ({@code floorNumber}, {@code zoneCode}) from an {@code ALERT_STATUS} reply.
   * Uses explicit top-level scope fields when available, otherwise inspects {@code unconfirmed} devices
   * (1 distinct floor + 1 distinct zone -> zone scope; 1 floor + multiple zones -> whole floor;
   * multiple floors -> building-wide). Returns empty when no scope clues are present.
   */
  public static Optional<AlertScope> scopeFromAlertStatus(JsonNode st) {
    if (st == null || !st.isObject() || !st.path("ok").asBoolean(true)) return Optional.empty();
    if (st.has("scopeFloorNumber") || st.has("floorNumber")) {
      int f = st.has("scopeFloorNumber") ? st.path("scopeFloorNumber").asInt(0) : st.path("floorNumber").asInt(0);
      String z = st.has("scopeZoneCode") ? st.path("scopeZoneCode").asText("") : st.path("zoneCode").asText("");
      Integer floor = f > 0 ? f : null;
      String zone = (floor != null && !z.isBlank()) ? z : null;
      return Optional.of(new AlertScope(floor, zone));
    }
    JsonNode unconfirmed = st.path("unconfirmed");
    if (!unconfirmed.isArray() || unconfirmed.isEmpty()) return Optional.empty();
    Set<Integer> floors = new LinkedHashSet<>();
    Set<String> zones = new LinkedHashSet<>();
    for (JsonNode d : unconfirmed) {
      int f = d.path("floorNumber").asInt(0);
      if (f > 0) floors.add(f);
      String z = d.path("zoneCode").asText("");
      if (!z.isBlank()) zones.add(z);
    }
    if (floors.isEmpty()) return Optional.empty();
    if (floors.size() > 1) return Optional.of(new AlertScope(null, null));
    Integer onlyFloor = floors.iterator().next();
    String onlyZone = zones.size() == 1 ? zones.iterator().next() : null;
    return Optional.of(new AlertScope(onlyFloor, onlyZone));
  }

  // ---- Operator commands -----------------------------------------------------

  public JsonNode listTemplates() throws IOException, FrameException {
    return request("TEMPLATE_LIST", MAPPER.createObjectNode()).payload();
  }

  static ObjectNode buildPublishPayload(Integer floorNumber, String zoneCode, String category,
                                        String priority, String title, String instruction,
                                        boolean simulation, Integer expiresInMinutes) {
    // Omit urgency/severity so aegis-server CapXml derives CAP 1.2 defaults from category/priority.
    ObjectNode p = MAPPER.createObjectNode()
        .put("requestId", UUID.randomUUID().toString())
        .put("category", category)
        .put("priority", priority)
        .put("title", title)
        .put("instruction", instruction)
        .put("simulation", simulation)
        .put("certainty", "Observed");
    if (floorNumber != null) p.put("floorNumber", floorNumber);
    if (zoneCode != null && !zoneCode.isBlank()) p.put("zoneCode", zoneCode);
    if (expiresInMinutes != null && expiresInMinutes > 0) {
      p.put("expiresAt", Instant.now().plusSeconds(expiresInMinutes * 60L).toString());
    }
    return p;
  }

  public JsonNode publish(Integer floorNumber, String zoneCode, String category, String priority,
                          String title, String instruction, boolean simulation, Integer expiresInMinutes)
      throws IOException, FrameException {
    return request("ALERT_PUBLISH", buildPublishPayload(
        floorNumber, zoneCode, category, priority, title, instruction, simulation, expiresInMinutes)).payload();
  }

  public JsonNode update(String alertId, String title, String instruction) throws IOException, FrameException {
    ObjectNode p = MAPPER.createObjectNode()
        .put("requestId", UUID.randomUUID().toString())
        .put("alertId", alertId);
    if (title != null && !title.isBlank()) p.put("title", title);
    if (instruction != null && !instruction.isBlank()) p.put("instruction", instruction);
    return request("ALERT_UPDATE", p).payload();
  }

  public JsonNode cancel(String alertId, String reason) throws IOException, FrameException {
    ObjectNode p = MAPPER.createObjectNode()
        .put("requestId", UUID.randomUUID().toString())
        .put("alertId", alertId)
        .put("reason", reason == null ? "" : reason);
    return request("ALERT_CANCEL", p).payload();
  }

  /** Compound All-Clear: cancels old alert (tombstone) + optionally sends INFO ALL_CLEAR (+10m). */
  public JsonNode allClear(String alertId, Integer floorNumber, String zoneCode,
                           boolean sendNotice, String reason) throws IOException, FrameException {
    String cancelledId = null;
    if (alertId != null && !alertId.isBlank()) {
      JsonNode c = cancel(alertId, reason == null || reason.isBlank() ? "ALL-CLEAR: incident resolved" : reason);
      if (!c.path("ok").asBoolean(false)) return c;
      cancelledId = alertId;
    }
    String allClearId = null;
    int deliveries = 0;
    if (sendNotice) {
      JsonNode p = publish(floorNumber, zoneCode, "ALL_CLEAR", "INFO",
          "ĐÃ AN TOÀN (ALL-CLEAR) — SỰ CỐ ĐÃ ĐƯỢC KHẮC PHỤC",
          "Tình huống khẩn cấp trước đó đã được xử lý an toàn. Nhân viên có thể quay trở lại làm việc bình thường. (MÔ PHỎNG)",
          true, 10);
      if (!p.path("ok").asBoolean(false)) return p;
      allClearId = p.path("alertId").asText();
      deliveries = p.path("deliveryCount").asInt();
    }
    ObjectNode out = MAPPER.createObjectNode().put("ok", true).put("deliveryCount", deliveries);
    if (cancelledId != null) out.put("cancelledAlertId", cancelledId);
    if (allClearId != null) out.put("allClearAlertId", allClearId).put("alertId", allClearId);
    return out;
  }

  public JsonNode alertStatus(String alertId) throws IOException, FrameException {
    return request("ALERT_STATUS", MAPPER.createObjectNode().put("alertId", alertId)).payload();
  }

  public JsonNode statusSnapshot() throws IOException, FrameException {
    return request("STATUS_SUBSCRIBE", MAPPER.createObjectNode()).payload();
  }

  // ---- Full Admin commands (SYSTEM_ADMIN over TLS) ---------------------------

  public JsonNode adminOverview() throws IOException, FrameException {
    return request("ADMIN_QUERY", MAPPER.createObjectNode().put("kind", "OVERVIEW")).payload();
  }

  public JsonNode adminUsers() throws IOException, FrameException {
    return request("ADMIN_QUERY", MAPPER.createObjectNode().put("kind", "USERS")).payload();
  }

  public JsonNode adminGrants() throws IOException, FrameException {
    return request("ADMIN_QUERY", MAPPER.createObjectNode().put("kind", "GRANTS")).payload();
  }

  /** Conservative default device query limit staying safely inside the 64 KiB EBSP frame budget. */
  public static final int DEFAULT_ADMIN_DEVICES_LIMIT = 150;

  public JsonNode adminDevices(boolean onlyEnabled) throws IOException, FrameException {
    return adminDevices(onlyEnabled, DEFAULT_ADMIN_DEVICES_LIMIT);
  }

  public JsonNode adminDevices(boolean onlyEnabled, int limit) throws IOException, FrameException {
    return adminDevices(onlyEnabled, limit, null, null);
  }

  public JsonNode adminDevices(boolean onlyEnabled, int limit, String query, Integer floorNumber)
      throws IOException, FrameException {
    int effectiveLimit = limit > 0 ? limit : DEFAULT_ADMIN_DEVICES_LIMIT;
    ObjectNode p = MAPPER.createObjectNode()
        .put("kind", "DEVICES")
        .put("onlyEnabled", onlyEnabled)
        .put("limit", effectiveLimit);
    if (query != null && !query.trim().isEmpty()) {
      p.put("query", query.trim());
    }
    if (floorNumber != null && floorNumber > 0) {
      p.put("floorNumber", floorNumber);
    }
    return request("ADMIN_QUERY", p).payload();
  }

  public JsonNode adminAudit(int limit, String action, String outcome) throws IOException, FrameException {
    return adminAudit(limit, 0, action, outcome, null, null, null, null, null, null, false);
  }

  public JsonNode adminAudit(int limit, int offset, String action, String outcome,
                             String query, String fromIso, String toIso,
                             String incidentType, String severity,
                             Integer floorNumber, boolean excludeDuplicates)
      throws IOException, FrameException {
    return request("ADMIN_QUERY", buildAdminAuditPayload(
        limit, offset, action, outcome, query, fromIso, toIso,
        incidentType, severity, floorNumber, excludeDuplicates)).payload();
  }

  static ObjectNode buildAdminAuditPayload(int limit, int offset, String action, String outcome,
                                           String query, String fromIso, String toIso,
                                           String incidentType, String severity,
                                           Integer floorNumber, boolean excludeDuplicates) {
    ObjectNode p = MAPPER.createObjectNode().put("kind", "AUDIT");
    if (limit > 0) p.put("limit", limit);
    if (offset > 0) p.put("offset", offset);
    putOptionalAuditEnum(p, "action", action);
    putOptionalAuditEnum(p, "outcome", outcome);
    putOptionalAuditText(p, "query", query);
    putOptionalAuditText(p, "from", fromIso);
    putOptionalAuditText(p, "to", toIso);
    putOptionalAuditEnum(p, "incidentType", incidentType);
    putOptionalAuditEnum(p, "severity", severity);
    if (floorNumber != null && floorNumber > 0) {
      p.put("floorNumber", floorNumber);
    }
    if (excludeDuplicates) {
      p.put("excludeDuplicates", true);
    }
    return p;
  }

  private static void putOptionalAuditEnum(ObjectNode node, String key, String value) {
    if (value == null) return;
    String trimmed = value.trim();
    if (!trimmed.isEmpty() && !"ALL".equalsIgnoreCase(trimmed)) {
      node.put(key, trimmed);
    }
  }

  private static void putOptionalAuditText(ObjectNode node, String key, String value) {
    if (value == null) return;
    String trimmed = value.trim();
    if (!trimmed.isEmpty()) {
      node.put(key, trimmed);
    }
  }

  public JsonNode approveGrant(String targetUser, String buildingId, String floorId)
      throws IOException, FrameException {
    ObjectNode p = MAPPER.createObjectNode().put("username", targetUser).put("scope", "PUBLISH");
    if (buildingId != null && !buildingId.isBlank()) p.put("buildingId", buildingId);
    if (floorId != null && !floorId.isBlank()) p.put("floorId", floorId);
    return request("ADMIN_GRANT_APPROVE", p).payload();
  }

  public JsonNode revokeGrant(String grantId) throws IOException, FrameException {
    return request("ADMIN_GRANT_REVOKE", MAPPER.createObjectNode().put("grantId", grantId)).payload();
  }

  /** Default HTTP port for WebBridgeServer hosting `/client`. */
  public static final int DEFAULT_WEB_BRIDGE_PORT = 9445;

  /** Default per-request reply timeout over EBSP/2.0 TLS. */
  public static final long DEFAULT_REQUEST_TIMEOUT_SECONDS = 15L;

  /** Extended timeout (>= 16s) for long-running admin ops (DEVICE_HW_TEST 12s board wait / ADMIN_DB_RESET). */
  public static final long HW_TEST_REQUEST_TIMEOUT_SECONDS = 18L;

  /** Canonical hardware self-test component IDs accepted by DEVICE_HW_TEST. */
  public static final List<String> HW_TEST_COMPONENTS = List.of(
      "ALL", "LED_RED", "LED_YELLOW", "LED_GREEN", "LED_ALL", "RGB",
      "BUZZER", "TFT", "TOUCH", "BUTTONS", "SENSORS", "FLASH", "EXIT");

  /**
   * Builds a copyable Web Client Magic Link pointing to {@code /client#device=...}
   * (and {@code &secret=...} when {@code secret} is non-blank), URL-encoding fragment values.
   * Defaults to {@code https://} for non-loopback hosts and {@code http://} for loopback.
   */
  public static String buildWebClientMagicLink(String host, int bridgePort, String deviceCode, String secret) {
    return buildWebClientMagicLink(null, host, bridgePort, deviceCode, secret);
  }

  /**
   * Builds a copyable Web Client Magic Link with an explicit scheme ({@code "https"} or {@code "http"}),
   * or auto-selected ({@code "https"} for non-loopback hosts, {@code "http"} for loopback) when
   * {@code scheme} is null or blank.
   */
  public static String buildWebClientMagicLink(String scheme, String host, int bridgePort,
                                               String deviceCode, String secret) {
    String cleanHost = (host == null || host.isBlank()) ? "127.0.0.1" : host.trim();
    String effectiveScheme = resolveBridgeScheme(scheme, cleanHost);
    if (cleanHost.contains(":") && !cleanHost.startsWith("[")) {
      cleanHost = "[" + cleanHost + "]";
    }
    int effectivePort = bridgePort > 0 ? bridgePort : DEFAULT_WEB_BRIDGE_PORT;
    String cleanDevice = deviceCode == null ? "" : deviceCode.trim();
    StringBuilder url = new StringBuilder()
        .append(effectiveScheme)
        .append("://")
        .append(cleanHost)
        .append(':')
        .append(effectivePort)
        .append("/client#device=")
        .append(urlEncodeFragmentValue(cleanDevice));
    if (secret != null && !secret.isBlank()) {
      url.append("&secret=").append(urlEncodeFragmentValue(secret));
    }
    return url.toString();
  }

  private static String resolveBridgeScheme(String scheme, String host) {
    if (scheme != null && !scheme.isBlank()) {
      String norm = scheme.trim().toLowerCase(Locale.ROOT);
      if ("http".equals(norm) || "https".equals(norm)) return norm;
      throw new IllegalArgumentException("unsupported Magic Link scheme: " + scheme);
    }
    return isLoopbackHost(host) ? "http" : "https";
  }

  private static boolean isLoopbackHost(String host) {
    String h = host == null ? "" : host.trim().toLowerCase(Locale.ROOT);
    if (h.startsWith("[") && h.endsWith("]")) h = h.substring(1, h.length() - 1);
    if (h.isEmpty() || "localhost".equals(h) || "::1".equals(h)) return true;
    return isIpv4LoopbackLiteral(h);
  }

  private static boolean isIpv4LoopbackLiteral(String h) {
    String[] parts = h.split("\\.", -1);
    if (parts.length != 4) return false;
    for (int i = 0; i < 4; i++) {
      String p = parts[i];
      if (p.isEmpty() || p.length() > 3) return false;
      for (int j = 0; j < p.length(); j++) {
        char c = p.charAt(j);
        if (c < '0' || c > '9') return false;
      }
      int val = Integer.parseInt(p);
      if (val < 0 || val > 255) return false;
      if (i == 0 && val != 127) return false;
    }
    return true;
  }

  private static String urlEncodeFragmentValue(String value) {
    return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8)
        .replace("+", "%20");
  }

  public JsonNode createUser(String username, String role, String customPassword,
                             boolean autoGrant, Integer floorNumber)
      throws IOException, FrameException {
    ObjectNode p = MAPPER.createObjectNode()
        .put("username", username == null ? "" : username.trim())
        .put("role", role == null ? "" : role.trim())
        .put("autoGrant", autoGrant);
    if (customPassword != null && !customPassword.isBlank()) {
      p.put("password", customPassword);
    }
    if (floorNumber != null) {
      p.put("floorNumber", floorNumber);
    }
    return request("ADMIN_USER_CREATE", p).payload();
  }

  public JsonNode updateUserRole(String userIdOrUsername, String role,
                                 boolean autoGrant, Integer floorNumber)
      throws IOException, FrameException {
    ObjectNode p = MAPPER.createObjectNode()
        .put("username", userIdOrUsername == null ? "" : userIdOrUsername.trim())
        .put("role", role == null ? "" : role.trim())
        .put("autoGrant", autoGrant);
    if (floorNumber != null) {
      p.put("floorNumber", floorNumber);
    }
    return request("ADMIN_USER_UPDATE_ROLE", p).payload();
  }

  public JsonNode resetUserPassword(String userIdOrUsername, String customPassword)
      throws IOException, FrameException {
    ObjectNode p = MAPPER.createObjectNode()
        .put("username", userIdOrUsername == null ? "" : userIdOrUsername.trim());
    if (customPassword != null && !customPassword.isBlank()) {
      p.put("password", customPassword);
    }
    return request("ADMIN_USER_RESET_PASSWORD", p).payload();
  }

  public JsonNode enrollDevice(String deviceCode, int floorNumber, String zoneCode)
      throws IOException, FrameException {
    return enrollDevice(deviceCode, floorNumber, zoneCode, null);
  }

  public JsonNode enrollDevice(String deviceCode, int floorNumber, String zoneCode, String customSecret)
      throws IOException, FrameException {
    ObjectNode p = MAPPER.createObjectNode()
        .put("deviceCode", deviceCode == null ? "" : deviceCode.trim())
        .put("floorNumber", floorNumber)
        .put("zoneCode", zoneCode == null ? "" : zoneCode.trim());
    if (customSecret != null && !customSecret.isBlank()) {
      p.put("secret", customSecret);
    }
    return request("ADMIN_DEVICE_ENROLL", p).payload();
  }

  public JsonNode rotateDeviceSecret(String deviceIdOrCode, String customSecret)
      throws IOException, FrameException {
    ObjectNode p = MAPPER.createObjectNode()
        .put("deviceCode", deviceIdOrCode == null ? "" : deviceIdOrCode.trim());
    if (customSecret != null && !customSecret.isBlank()) {
      p.put("secret", customSecret);
    }
    return request("ADMIN_DEVICE_ROTATE_SECRET", p).payload();
  }

  public JsonNode toggleDevice(String deviceIdOrCode, boolean enabled) throws IOException, FrameException {
    return request("ADMIN_DEVICE_TOGGLE", MAPPER.createObjectNode()
        .put("deviceCode", deviceIdOrCode)
        .put("enabled", enabled)).payload();
  }

  public JsonNode toggleUser(String userIdOrUsername, boolean enabled) throws IOException, FrameException {
    return request("ADMIN_USER_TOGGLE", MAPPER.createObjectNode()
        .put("username", userIdOrUsername)
        .put("enabled", enabled)).payload();
  }

  /**
   * Executes {@code ADMIN_DB_RESET} ({@code mode}: {@code FACTORY} or {@code HISTORY_ONLY};
   * {@code confirm} must be exact {@code "RESET"}).
   */
  public JsonNode resetDatabase(String mode, String confirm) throws IOException, FrameException {
    ObjectNode p = MAPPER.createObjectNode();
    if (mode != null && !mode.isBlank()) {
      p.put("mode", mode.trim().toUpperCase(Locale.ROOT));
    }
    if (confirm != null) {
      p.put("confirm", confirm);
    }
    return request("ADMIN_DB_RESET", p, HW_TEST_REQUEST_TIMEOUT_SECONDS).payload();
  }

  /**
   * Triggers a remote hardware component self-test ({@code DEVICE_HW_TEST}) on an online board.
   * Uses {@link #HW_TEST_REQUEST_TIMEOUT_SECONDS} (>= 16s) to accommodate the server's 12s board timeout.
   */
  public JsonNode runDeviceHwTest(String deviceCode, String component, Integer durationMs)
      throws IOException, FrameException {
    ObjectNode p = MAPPER.createObjectNode()
        .put("deviceCode", deviceCode == null ? "" : deviceCode.trim())
        .put("component", component == null ? "" : component.trim().toUpperCase(Locale.ROOT));
    if (durationMs != null && durationMs > 0) {
      p.put("durationMs", durationMs);
    }
    return request("DEVICE_HW_TEST", p, HW_TEST_REQUEST_TIMEOUT_SECONDS).payload();
  }

  // ---- wire I/O --------------------------------------------------------------

  public Envelope request(String type, JsonNode payload) throws IOException, FrameException {
    return request(type, payload, DEFAULT_REQUEST_TIMEOUT_SECONDS);
  }

  public Envelope request(String type, JsonNode payload, long timeoutSeconds) throws IOException, FrameException {
    if (!isOpen()) throw new IOException("operator session closed");
    long effectiveTimeout = timeoutSeconds > 0 ? timeoutSeconds : DEFAULT_REQUEST_TIMEOUT_SECONDS;
    String msgId = "op-" + UUID.randomUUID();
    CompletableFuture<Envelope> fut = new CompletableFuture<>();
    waiters.put(msgId, fut);
    try {
      sendEnvelope(new Envelope(Protocol.VERSION, type, msgId, null, Instant.now().toString(), payload));
      return fut.get(effectiveTimeout, TimeUnit.SECONDS);
    } catch (TimeoutException te) {
      String msg = "timeout waiting reply for " + type;
      failSession(msg, te);
      throw new IOException(msg, te);
    } catch (InterruptedException ie) {
      Thread.currentThread().interrupt();
      throw new IOException("interrupted waiting for " + type);
    } catch (ExecutionException ee) {
      Throwable c = ee.getCause();
      if (c instanceof IOException io) throw io;
      if (c instanceof FrameException fe) throw fe;
      throw new IOException("request failed: " + c, c);
    } finally {
      waiters.remove(msgId);
    }
  }

  private void sendEnvelope(Envelope e) throws IOException, FrameException {
    synchronized (writeLock) {
      codec.writeFrame(out, e);
    }
  }

  private void readLoop() {
    Throwable cause = null;
    String reason = "connection closed";
    try {
      while (open.get() && !socket.isClosed()) {
        Envelope env;
        try {
          env = codec.readFrame(in);
        } catch (SocketTimeoutException ste) {
          long silentMs = System.currentTimeMillis() - lastFrameAt.get();
          if (silentMs >= 3L * heartbeatIntervalMs) {
            throw new IOException("heartbeat suspect: " + silentMs + "ms without frames", ste);
          }
          continue;
        }
        lastFrameAt.set(System.currentTimeMillis());
        if ("HEARTBEAT".equals(env.type())) {
          sendEnvelope(new Envelope(Protocol.VERSION, "HEARTBEAT_ACK", "op-" + UUID.randomUUID(),
              env.messageId(), Instant.now().toString(),
              MAPPER.createObjectNode().put("receivedAt", Instant.now().toString())));
          continue;
        }
        String corr = env.correlationId();
        if (corr != null) {
          CompletableFuture<Envelope> fut = waiters.remove(corr);
          if (fut != null) fut.complete(env);
        }
      }
    } catch (Exception e) {
      cause = e;
      reason = (e.getMessage() == null || e.getMessage().isBlank()) ? e.getClass().getSimpleName() : e.getMessage();
      IOException ex = e instanceof IOException io ? io : new IOException(e);
      for (CompletableFuture<Envelope> f : waiters.values()) f.completeExceptionally(ex);
      waiters.clear();
    } finally {
      open.set(false);
      try { socket.close(); } catch (IOException ignored) {}
      heartbeatThread.interrupt();
      if (!closedByUser.get()) {
        notifyUnexpectedDisconnect(reason, cause);
      }
    }
  }

  private void failSession(String reason, Throwable cause) {
    open.set(false);
    try { socket.close(); } catch (IOException ignored) {}
    readerThread.interrupt();
    heartbeatThread.interrupt();
    IOException ex = new IOException(reason, cause);
    for (CompletableFuture<Envelope> f : waiters.values()) f.completeExceptionally(ex);
    waiters.clear();
    if (!closedByUser.get()) {
      notifyUnexpectedDisconnect(reason, cause);
    }
  }

  private void heartbeatLoop() {
    while (open.get()) {
      try {
        Thread.sleep(heartbeatIntervalMs);
      } catch (InterruptedException ie) {
        Thread.currentThread().interrupt();
        return;
      }
      if (!open.get()) return;
      try {
        sendEnvelope(new Envelope(Protocol.VERSION, "HEARTBEAT", "op-" + UUID.randomUUID(),
            null, Instant.now().toString(),
            MAPPER.createObjectNode().put("sentAt", Instant.now().toString())));
      } catch (Exception e) {
        open.set(false);
        try { socket.close(); } catch (IOException ignored) {}
        if (!closedByUser.get()) {
          String msg = e.getMessage() == null || e.getMessage().isBlank() ? "heartbeat failed" : e.getMessage();
          notifyUnexpectedDisconnect(msg, e);
        }
        return;
      }
    }
  }

  private void notifyUnexpectedDisconnect(String reason, Throwable cause) {
    disconnectReason = reason;
    disconnectCause = cause;
    DisconnectListener listener = this.disconnectListener;
    if (listener != null && disconnectNotified.compareAndSet(false, true)) {
      invokeDisconnectListener(listener, reason, cause);
    }
  }

  private static void invokeDisconnectListener(DisconnectListener listener, String reason, Throwable cause) {
    try {
      listener.onDisconnect(reason, cause);
    } catch (Throwable ignored) {
      // listener failure must not crash reader/heartbeat cleanup
    }
  }

  @Override
  public void close() {
    closedByUser.set(true);
    if (!open.compareAndSet(true, false)) return;
    try { socket.close(); } catch (IOException ignored) {}
    readerThread.interrupt();
    heartbeatThread.interrupt();
    for (CompletableFuture<Envelope> f : waiters.values()) {
      f.completeExceptionally(new IOException("session closed"));
    }
    waiters.clear();
  }
}
