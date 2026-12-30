package aegis.server;

import aegis.protocol.Envelope;
import aegis.protocol.FrameException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.net.ssl.SSLContext;
import java.io.IOException;
import java.net.InetAddress;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Manages live browser Web Client device sessions bridged to real loopback EBSP/2.0 TLS
 * connections ({@link LoopbackEbspClient}) and WebSocket {@code /device} streams.
 *
 * <p>Guarantees:
 * <ul>
 *   <li>CSPRNG Bearer tokens held in RAM only (never logged or passed in URLs), TTL 8h, cap 128;</li>
 *   <li>Same-{@code deviceCode} replacement notifies the previous tab with
 *       {@code DISCONNECTED{reason:"REPLACED_BY_NEW_SESSION"}} only after the new login
 *       authenticates (a failed login never disturbs an existing live tab);</li>
 *   <li>Closing the browser WebSocket immediately closes the backing TLS socket so the device
 *       transitions OFFLINE on the 3D Digital Twin within milliseconds;</li>
 *   <li>Server-side TLS disconnect (admin disable, secret rotate, server stop) immediately
 *       pushes {@code DISCONNECTED{reason:"SESSION_CLOSED"}} to the browser tab and closes it.</li>
 * </ul>
 */
final class WebDeviceBridgeRegistry {
  private static final Logger LOG = LoggerFactory.getLogger(WebDeviceBridgeRegistry.class);
  static final int MAX_DEVICE_SESSIONS = 128;
  static final long DEVICE_TTL_MS = 8 * 60 * 60_000L;
  private static final int EARLY_PUSH_BUFFER_CAP = 64;
  private static final SecureRandom RANDOM = new SecureRandom();

  static final class CapacityExceededException extends RuntimeException {
    CapacityExceededException(String msg) { super(msg); }
  }

  static final class BeaconForbiddenException extends RuntimeException {
    BeaconForbiddenException(String msg) { super(msg); }
  }

  private final SSLContext ssl;
  private final int tlsPort;
  private final Clock clock;
  private final Map<Integer, InetAddress> bridgeClientIps;
  private final Map<String, DeviceSession> byToken = new ConcurrentHashMap<>();
  private final Map<String, DeviceSession> byDeviceCode = new ConcurrentHashMap<>();
  private final Object[] deviceLockStripes = new Object[64];

  WebDeviceBridgeRegistry(SSLContext ssl, int tlsPort, Clock clock) {
    this(ssl, tlsPort, clock, null);
  }

  WebDeviceBridgeRegistry(SSLContext ssl, int tlsPort, Clock clock,
                          Map<Integer, InetAddress> bridgeClientIps) {
    this.ssl = ssl;
    this.tlsPort = tlsPort;
    this.clock = clock;
    this.bridgeClientIps = bridgeClientIps;
    for (int i = 0; i < deviceLockStripes.length; i++) {
      deviceLockStripes[i] = new Object();
    }
  }

  static final class DeviceSession {
    final String token;
    final String deviceCode;
    final LoopbackEbspClient client;
    final long expiresAtMs;
    final Object wsLock = new Object();
    WsConnection ws;
    final ArrayDeque<Envelope> earlyPushes = new ArrayDeque<>();
    final AtomicBoolean disconnectedNotified = new AtomicBoolean(false);
    final AtomicBoolean sessionEnded = new AtomicBoolean(false);

    // Coordinates same-deviceCode login replacement vs. TLS EOF from SessionRegistry.deviceOnline
    volatile boolean inReplacement = false;
    volatile boolean replacedByNew = false;
    volatile CountDownLatch replacementLatch;

    DeviceSession(String token, String deviceCode, LoopbackEbspClient client, long expiresAtMs) {
      this.token = token;
      this.deviceCode = deviceCode;
      this.client = client;
      this.expiresAtMs = expiresAtMs;
    }

    ObjectNode deviceJson() {
      LoopbackEbspClient.DeviceDetails d = client.deviceDetails();
      return Json.obj()
          .put("deviceId", d.deviceId())
          .put("deviceCode", d.deviceCode())
          .put("buildingId", d.buildingId())
          .put("floorId", d.floorId())
          .put("floorNumber", d.floorNumber())
          .put("zoneCode", d.zoneCode())
          .put("zoneLabel", d.zoneLabel())
          .put("sessionId", d.sessionId());
    }

    void beginReplacement() {
      this.replacementLatch = new CountDownLatch(1);
      this.replacedByNew = false;
      this.inReplacement = true;
    }

    void cancelReplacement() {
      this.replacedByNew = false;
      this.inReplacement = false;
      CountDownLatch latch = this.replacementLatch;
      if (latch != null) latch.countDown();
    }

    void markReplacedAndClose() {
      this.replacedByNew = true;
      this.sessionEnded.set(true);
      CountDownLatch latch = this.replacementLatch;
      if (latch != null) latch.countDown();
      WsConnection target;
      synchronized (wsLock) {
        target = this.ws;
        this.ws = null;
        this.earlyPushes.clear();
      }
      if (target != null && disconnectedNotified.compareAndSet(false, true)) {
        target.closeWithText(Json.write(Json.obj()
            .put("type", "DISCONNECTED")
            .put("reason", "REPLACED_BY_NEW_SESSION")));
      } else if (target != null) {
        target.close();
      }
      client.close();
    }
  }

  DeviceSession login(String rawDeviceCode, String secret)
      throws IOException, FrameException, LoopbackEbspClient.AuthFailure {
    return login(rawDeviceCode, secret, null);
  }

  DeviceSession login(String rawDeviceCode, String secret, InetAddress clientIp)
      throws IOException, FrameException, LoopbackEbspClient.AuthFailure {
    cleanupExpired();
    String deviceCode = rawDeviceCode == null ? "" : rawDeviceCode.trim();
    if (ServerStore.isHardwareBeaconCode(deviceCode)) {
      throw new BeaconForbiddenException(
          "hardware sensor beacons cannot authenticate via browser web client");
    }
    Object lock = deviceLockStripes[Math.floorMod(deviceCode.hashCode(), deviceLockStripes.length)];
    synchronized (lock) {
      cleanupExpired();
      DeviceSession existing = byDeviceCode.get(deviceCode);
      if (existing != null && (clock.millis() >= existing.expiresAtMs || existing.client.isClosed())) {
        evict(existing, "SESSION_CLOSED");
        existing = null;
      }
      if (existing == null && byToken.size() >= MAX_DEVICE_SESSIONS) {
        throw new CapacityExceededException("maximum web device sessions reached (" + MAX_DEVICE_SESSIONS + ")");
      }
      if (existing != null) {
        existing.beginReplacement();
      }

      Object bindLock = new Object();
      ArrayDeque<Envelope> preBind = new ArrayDeque<>();
      AtomicReference<DeviceSession> ref = new AtomicReference<>();

      LoopbackEbspClient client;
      try {
        client = LoopbackEbspClient.openDevice(ssl, tlsPort, deviceCode, secret,
            env -> {
              synchronized (bindLock) {
                DeviceSession s = ref.get();
                if (s == null) {
                  if (preBind.size() < EARLY_PUSH_BUFFER_CAP) preBind.addLast(env);
                } else {
                  onServerPush(s, env);
                }
              }
            },
            () -> {
              DeviceSession s = ref.get();
              if (s != null) onTlsClosed(s);
            },
            clientIp, bridgeClientIps);
      } catch (Throwable t) {
        if (existing != null) existing.cancelReplacement();
        throw t;
      }

      byte[] raw = new byte[24];
      RANDOM.nextBytes(raw);
      String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
      DeviceSession fresh = new DeviceSession(token, client.deviceDetails().deviceCode(),
          client, clock.millis() + DEVICE_TTL_MS);

      synchronized (bindLock) {
        synchronized (fresh.wsLock) {
          fresh.earlyPushes.addAll(preBind);
        }
        preBind.clear();
        ref.set(fresh);
      }

      if (existing != null) {
        byToken.remove(existing.token, existing);
        byDeviceCode.remove(existing.deviceCode, existing);
        existing.markReplacedAndClose();
      }

      byToken.put(token, fresh);
      byDeviceCode.put(fresh.deviceCode, fresh);

      if (client.isClosed()) {
        onTlsClosed(fresh);
      }
      return fresh;
    }
  }

  DeviceSession requireSession(String token) {
    if (token == null || token.isEmpty()) return null;
    DeviceSession s = byToken.get(token);
    if (s == null) return null;
    if (clock.millis() >= s.expiresAtMs || s.client.isClosed() || s.sessionEnded.get()) {
      evict(s, "SESSION_CLOSED");
      return null;
    }
    return s;
  }

  /** Attaches a freshly authenticated `/device` WebSocket, sends CONNECTED, and flushes early pushes. */
  DeviceSession attachWs(String token, WsConnection conn) {
    DeviceSession s = requireSession(token);
    if (s == null) return null;
    WsConnection previous;
    synchronized (s.wsLock) {
      if (s.sessionEnded.get() || s.client.isClosed()) return null;
      previous = s.ws;
      s.ws = conn;
      conn.sendText(Json.write(Json.obj().put("type", "CONNECTED").set("device", s.deviceJson())));
      while (!s.earlyPushes.isEmpty()) {
        Envelope env = s.earlyPushes.pollFirst();
        if (env != null) conn.sendText(formatPush(env));
      }
    }
    if (previous != null && previous != conn) {
      previous.close();
    }
    return s;
  }

  /** Called when the browser WebSocket disconnects: immediately closes backing TLS socket. */
  void onWsClosed(DeviceSession session, WsConnection conn) {
    if (session == null || conn == null) return;
    boolean owned;
    synchronized (session.wsLock) {
      if (session.ws == conn) {
        session.ws = null;
        owned = true;
      } else {
        owned = false;
      }
    }
    if (!owned) return;
    if (!session.sessionEnded.compareAndSet(false, true)) return;
    session.disconnectedNotified.set(true);
    byToken.remove(session.token, session);
    byDeviceCode.remove(session.deviceCode, session);
    session.client.close();
  }

  boolean logout(String token) {
    if (token == null || token.isEmpty()) return false;
    DeviceSession s = byToken.remove(token);
    if (s == null) return false;
    byDeviceCode.remove(s.deviceCode, s);
    s.sessionEnded.set(true);
    WsConnection target;
    synchronized (s.wsLock) {
      target = s.ws;
      s.ws = null;
      s.earlyPushes.clear();
    }
    if (target != null && s.disconnectedNotified.compareAndSet(false, true)) {
      target.closeWithText(Json.write(Json.obj().put("type", "DISCONNECTED").put("reason", "LOGOUT")));
    } else if (target != null) {
      target.close();
    }
    s.client.close();
    return true;
  }

  private void onServerPush(DeviceSession session, Envelope env) {
    if (session.sessionEnded.get()) return;
    WsConnection target;
    synchronized (session.wsLock) {
      target = session.ws;
      if (target == null) {
        if (session.earlyPushes.size() < EARLY_PUSH_BUFFER_CAP) {
          session.earlyPushes.addLast(env);
        }
        return;
      }
    }
    target.sendText(formatPush(env));
  }

  private void onTlsClosed(DeviceSession session) {
    if (session.inReplacement) {
      CountDownLatch latch = session.replacementLatch;
      if (latch != null) {
        try {
          latch.await(1500, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ie) {
          Thread.currentThread().interrupt();
        }
      }
      if (session.replacedByNew) {
        return;
      }
    }
    evict(session, "SESSION_CLOSED");
  }

  private void evict(DeviceSession session, String reason) {
    if (!session.sessionEnded.compareAndSet(false, true)) return;
    byToken.remove(session.token, session);
    byDeviceCode.remove(session.deviceCode, session);
    WsConnection target;
    synchronized (session.wsLock) {
      target = session.ws;
      session.ws = null;
      session.earlyPushes.clear();
    }
    if (target != null && session.disconnectedNotified.compareAndSet(false, true)) {
      target.closeWithText(Json.write(Json.obj().put("type", "DISCONNECTED").put("reason", reason)));
    } else if (target != null) {
      target.close();
    }
    session.client.close();
  }

  static String formatPush(Envelope env) {
    ObjectNode msg = Json.obj()
        .put("type", env.type())
        .put("messageId", env.messageId())
        .put("sentAt", env.sentAt());
    if (env.correlationId() != null) msg.put("correlationId", env.correlationId());
    msg.set("payload", env.payload());
    return Json.write(msg);
  }

  // ---- Bridged device commands (all over real loopback TLS :9443) -----------

  Envelope sendAck(DeviceSession session, String kindRaw, String alertId, int revision, String deliveryId)
      throws IOException, FrameException {
    String kind = kindRaw == null ? "" : kindRaw.trim().toUpperCase(Locale.ROOT);
    String ebspType = switch (kind) {
      case "RECEIVED" -> "ACK_RECEIVED";
      case "USER" -> "ACK_USER";
      case "CANCEL" -> "ACK_CANCEL";
      default -> throw new IllegalArgumentException("kind must be RECEIVED, USER, or CANCEL");
    };
    if (alertId == null || alertId.isBlank()) {
      throw new IllegalArgumentException("alertId is required");
    }
    if (revision < 1) {
      throw new IllegalArgumentException("revision must be >= 1");
    }
    if (!"CANCEL".equals(kind) && (deliveryId == null || deliveryId.isBlank())) {
      throw new IllegalArgumentException("deliveryId is required");
    }
    ObjectNode p = Json.obj()
        .put("alertId", alertId)
        .put("revision", revision)
        .put("deviceId", session.client.deviceDetails().deviceId())
        .put("ackAt", Json.ts(clock.instant()));
    if (deliveryId != null && !deliveryId.isBlank()) {
      p.put("deliveryId", deliveryId);
    }
    return session.client.request(ebspType, p);
  }

  Envelope sendSos(DeviceSession session, JsonNode body) throws IOException, FrameException {
    ObjectNode p = Json.obj().put("deviceId", session.client.deviceDetails().deviceId());
    if (body != null && body.isObject()) {
      copyOptText(body, p, "reportType");
      copyOptText(body, p, "category");
      copyOptText(body, p, "kind");
      copyOptText(body, p, "affectedZone");
      copyOptText(body, p, "affectedAsset");
      copyOptText(body, p, "note");
      if (body.hasNonNull("affectedFloor")) {
        JsonNode af = body.get("affectedFloor");
        if (af.isIntegralNumber()) {
          p.put("affectedFloor", af.asInt());
        } else if (af.isTextual() && !af.asText().isBlank()) {
          try {
            p.put("affectedFloor", Integer.parseInt(af.asText().trim()));
          } catch (NumberFormatException e) {
            throw new IllegalArgumentException("affectedFloor must be an integer");
          }
        }
      }
    }
    // Normalize reportType identically to MessageRouter.deviceSos() so non-"FACILITY" values
    // (e.g. "BYPASS") cannot slip past the browser sensor/MANUAL_EVAC rejection gate.
    String rawType = p.path("reportType").asText("SOS").trim().toUpperCase(Locale.ROOT);
    String normType = "FACILITY".equals(rawType) ? "FACILITY" : "SOS";
    p.put("reportType", normType);
    String category = p.path("category").asText("");
    String kind = p.path("kind").asText("");
    String note = p.path("note").asText("");
    if (SensorAutoEscalator.isManualEvacTrigger(normType, category, kind, note)
        || SensorAutoEscalator.isSensorAlertCategory(normType, category, kind)) {
      throw new IllegalArgumentException(
          "browser web client cannot submit hardware sensor or manual evacuation triggers");
    }
    return session.client.request("DEVICE_SOS", p);
  }

  Envelope listReports(DeviceSession session, Map<String, String> query)
      throws IOException, FrameException {
    ObjectNode p = Json.obj();
    if (query != null) {
      if ("true".equalsIgnoreCase(query.get("includeZones"))) {
        p.put("includeZones", true);
      }
      String type = query.get("reportType");
      if (type == null || type.isBlank()) type = query.get("type");
      if (type != null && !type.isBlank()) p.put("reportType", type.trim().toUpperCase(Locale.ROOT));
      String st = query.get("status");
      if (st != null && !st.isBlank()) p.put("status", st.trim().toUpperCase(Locale.ROOT));
      String lim = query.get("limit");
      if (lim != null && !lim.isBlank()) {
        try {
          p.put("limit", Math.max(1, Math.min(200, Integer.parseInt(lim.trim()))));
        } catch (NumberFormatException ignored) { }
      }
    }
    return session.client.request("REPORT_LIST", p);
  }

  /**
   * Sends {@code SYNC_REQUEST} over TLS and merges all {@code SYNC_RESULT} frames
   * (handling {@code more:true}) into one {@code {ok:true, alerts:[...], tombstones:[...]}} payload.
   */
  ObjectNode sync(DeviceSession session, JsonNode knownMap) throws IOException, FrameException {
    ObjectNode req = Json.obj();
    if (knownMap != null && knownMap.isObject()) {
      req.set("knownRevisions", knownMap);
    } else {
      req.set("knownRevisions", Json.obj());
    }
    List<Envelope> frames = session.client.requestMulti("SYNC_REQUEST", req);
    ArrayNode alerts = Json.MAPPER.createArrayNode();
    ArrayNode tombstones = Json.MAPPER.createArrayNode();
    boolean fullReset = false;
    for (Envelope f : frames) {
      if ("ERROR".equals(f.type())) {
        ObjectNode err = Json.obj().put("ok", false);
        err.put("code", f.payload().path("code").asText("ERROR"));
        err.put("message", f.payload().path("message").asText("sync failed"));
        return err;
      }
      JsonNode a = f.payload().path("alerts");
      if (a.isArray()) a.forEach(alerts::add);
      JsonNode t = f.payload().path("tombstones");
      if (t.isArray()) t.forEach(tombstones::add);
      if (f.payload().path("fullReset").asBoolean(false)) fullReset = true;
    }
    ObjectNode out = Json.obj().put("ok", true);
    out.set("alerts", alerts);
    out.set("tombstones", tombstones);
    if (fullReset) out.put("fullReset", true);
    return out;
  }

  private static void copyOptText(JsonNode src, ObjectNode dst, String field) {
    JsonNode v = src.get(field);
    if (v != null && !v.isNull() && v.isTextual()) {
      String s = v.asText();
      if (!s.isBlank()) dst.put(field, s);
    }
  }

  void cleanupExpired() {
    long now = clock.millis();
    for (Map.Entry<String, DeviceSession> e : byToken.entrySet()) {
      DeviceSession s = e.getValue();
      if (now >= s.expiresAtMs || s.client.isClosed()) {
        evict(s, "SESSION_CLOSED");
      }
    }
  }

  void closeAll() {
    for (DeviceSession s : List.copyOf(byToken.values())) {
      evict(s, "SESSION_CLOSED");
    }
    byToken.clear();
    byDeviceCode.clear();
  }

  int sessionCount() {
    cleanupExpired();
    return byToken.size();
  }
}
