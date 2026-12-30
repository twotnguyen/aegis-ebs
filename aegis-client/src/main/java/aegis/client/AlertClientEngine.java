package aegis.client;

import aegis.core.DedupIndex;
import aegis.core.RetryPolicy;
import aegis.protocol.Envelope;
import aegis.protocol.FrameCodec;
import aegis.protocol.FrameCodecImpl;
import aegis.protocol.FrameException;
import aegis.protocol.Protocol;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.random.RandomGenerator;

/**
 * Headless connection engine for the AEGIS device client (SIMULATION/TRAINING).
 *
 * <p>Wire flow: HELLO -> SERVER_HELLO -> AUTH_DEVICE -> AUTH_RESULT, then
 * ALERT_PUSH / CANCEL_PUSH / SYNC_RESULT / HEARTBEAT dispatch. Guarantees:
 * <ul>
 *   <li>durable-first: inbox commit (WAL, synchronous=FULL) BEFORE ACK_RECEIVED;</li>
 *   <li>ACK_RECEIVED (transport) is distinct from ACK_USER (human gesture);</li>
 *   <li>dedup via {@link DedupIndex} seeded from the durable inbox — duplicates are
 *       re-ACKed (idempotent) but never redisplayed; cancel tombstones suppress stale pushes;</li>
 *   <li>reconnect with {@link RetryPolicy} exponential backoff + jitter, then SYNC_REQUEST
 *       with knownRevisions and re-send of durably-pending ACKs;</li>
 *   <li>heartbeat watchdog: silence of 3 x the negotiated heartbeat interval (advertised
 *       by the server in SERVER_HELLO/AUTH_RESULT, fallback cfg heartbeatTimeout) => suspect,
 *       reconnect;</li>
 *   <li>malformed-frame resilience: a RuntimeException while dispatching one frame (bad
 *       payload, local inbox failure) is reported via listenerError and the frame dropped —
 *       the controller keeps the connection and processes the next frame.</li>
 * </ul>
 * The JavaFX layer ({@link ClientApp}) is a thin listener over this engine; all logic
 * here is unit-testable over loopback with injected transport/sleeper/clock.
 */
public final class AlertClientEngine implements AutoCloseable {

  public enum State { NEW, CONNECTING, ONLINE, RECONNECTING, STOPPED, FAILED }

  /** Parsed floor/zone fallback from a standard device code (e.g. DEV-A-F05-B-01 -> 5, F05-B). */
  public record DeviceScope(int floorNumber, String zoneCode) {}

  private static final java.util.regex.Pattern DEVICE_CODE_SCOPE_RE =
      java.util.regex.Pattern.compile("(?:^|[-_])F(\\d{1,3})-([A-Za-z0-9]+)(?:[-_]|$)",
          java.util.regex.Pattern.CASE_INSENSITIVE);

  /** Infer (floorNumber, zoneCode) from a device code when an older server omits them in AUTH_RESULT. */
  public static DeviceScope parseScopeFromDeviceCode(String deviceCode) {
    if (deviceCode == null || deviceCode.isBlank()) return new DeviceScope(0, "");
    java.util.regex.Matcher m = DEVICE_CODE_SCOPE_RE.matcher(deviceCode.trim());
    if (!m.find()) return new DeviceScope(0, "");
    try {
      int floor = Integer.parseInt(m.group(1));
      if (floor < 1 || floor > 1000) return new DeviceScope(0, "");
      String zoneLetter = m.group(2).toUpperCase(java.util.Locale.ROOT);
      String zone = String.format("F%02d-%s", floor, zoneLetter);
      return new DeviceScope(floor, zone);
    } catch (NumberFormatException ignored) {
      return new DeviceScope(0, "");
    }
  }

  /** Transport injection: TLS in production, plain loopback in logic tests. */
  public interface ConnectionFactory { Socket connect(String host, int port) throws IOException; }

  /** Resolved server endpoint (with optional trusted-discovery serverId &amp; nonce for HELLO binding). */
  public record Endpoint(String host, int port, String serverId, String nonce) {
    public Endpoint(String host, int port) {
      this(host, port, null, null);
    }

    public Endpoint {
      if (host == null || host.isBlank()) throw new IllegalArgumentException("host required");
      if (port < 1 || port > 65535) throw new IllegalArgumentException("port out of range: " + port);
    }
  }

  /** Endpoint resolver invoked before initial connect and every reconnect attempt (HA failover). */
  @FunctionalInterface
  public interface EndpointSupplier {
    Endpoint resolve() throws IOException;
  }

  /** Backoff sleep injection (tests record delays instead of sleeping). */
  public interface Sleeper { void sleep(long ms) throws InterruptedException; }

  /** Permanent auth rejection — do not retry. */
  private static final class AuthRejectedException extends IOException {
    AuthRejectedException(String m) { super(m); }
  }

  private static final long MAX_RECONNECT_BACKOFF_MS = 30_000L;

  private final ClientConfig cfg;
  private final InboxStore inbox;
  private final ConnectionFactory connections;
  private final EndpointSupplier endpointSupplier;
  private final Sleeper sleeper;
  private final Clock clock;
  private final RetryPolicy retry;
  private final boolean indefiniteReconnect;
  private final DedupIndex dedup = new DedupIndex();
  private final Map<String, CompletableFuture<JsonNode>> pendingAckResults = new ConcurrentHashMap<>();
  private final ClientListener listener;
  private final FrameCodec codec = new FrameCodecImpl();
  private final ObjectMapper mapper = new ObjectMapper();

  private final AtomicReference<State> state = new AtomicReference<>(State.NEW);
  private final AtomicBoolean running = new AtomicBoolean(false);
  private final AtomicBoolean connectedOnce = new AtomicBoolean(false);
  private final AtomicLong lastFrameAt = new AtomicLong();
  private final AtomicInteger missedHeartbeats = new AtomicInteger();
  private final Object writeLock = new Object();
  private volatile Endpoint currentEndpoint;
  private volatile Socket socket;
  private volatile OutputStream out;
  private volatile Thread controller;
  private volatile Thread heartbeatThread;
  private volatile long heartbeatIntervalMs;
  private volatile String authenticatedDeviceId;
  private volatile int floorNumber;
  private volatile String zoneCode = "";
  private volatile String zoneLabel = "";
  private volatile java.security.PublicKey hintPublicKey;

  public AlertClientEngine(ClientConfig cfg, InboxStore inbox, ConnectionFactory connections,
                           Sleeper sleeper, Clock clock, RandomGenerator jitter, ClientListener listener) {
    this(cfg, inbox, connections, () -> new Endpoint(cfg.host(), cfg.port()),
        sleeper, clock, jitter, listener);
  }

  public AlertClientEngine(ClientConfig cfg, InboxStore inbox, ConnectionFactory connections,
                           EndpointSupplier endpointSupplier,
                           Sleeper sleeper, Clock clock, RandomGenerator jitter, ClientListener listener) {
    this(cfg, inbox, connections, endpointSupplier, sleeper, clock, jitter, listener, false);
  }

  public AlertClientEngine(ClientConfig cfg, InboxStore inbox, ConnectionFactory connections,
                           EndpointSupplier endpointSupplier,
                           Sleeper sleeper, Clock clock, RandomGenerator jitter, ClientListener listener,
                           boolean indefiniteReconnect) {
    this.cfg = cfg;
    this.inbox = inbox;
    this.connections = connections;
    this.endpointSupplier = endpointSupplier != null
        ? endpointSupplier : () -> new Endpoint(cfg.host(), cfg.port());
    this.sleeper = sleeper;
    this.clock = clock;
    this.retry = new RetryPolicy(cfg.retryMaxAttempts(), cfg.retryBaseDelayMs(), jitter);
    this.indefiniteReconnect = indefiniteReconnect;
    this.listener = listener;
    this.heartbeatIntervalMs = cfg.heartbeatTimeoutMs();
  }

  public State state() { return state.get(); }
  public boolean isOnline() { return state.get() == State.ONLINE; }
  public ClientConfig config() { return cfg; }
  public Endpoint currentEndpoint() { return currentEndpoint; }
  public int floorNumber() { return floorNumber; }
  public String zoneCode() { return zoneCode; }
  public String zoneLabel() { return zoneLabel; }

  /** Start the connect/read/reconnect controller on a virtual thread. */
  public void start() {
    if (!running.compareAndSet(false, true)) return;
    for (Map.Entry<String, Long> e : inbox.knownRevisions().entrySet()) {
      dedup.seen(e.getKey(), e.getValue(), cfg.deviceId()); // seed durable dedup state
    }
    Thread t = Thread.ofVirtual().name("aegis-client-controller").start(this::runLoop);
    controller = t;
    heartbeatThread = Thread.ofVirtual().name("aegis-client-heartbeat").start(this::heartbeatLoop);
  }

  /** Client-initiated HEARTBEAT every interval (server suspects after 3 missed). */
  private void heartbeatLoop() {
    while (running.get()) {
      try {
        Thread.sleep(heartbeatIntervalMs);
      } catch (InterruptedException ie) {
        Thread.currentThread().interrupt();
        return;
      }
      if (!running.get()) return;
      if (isOnline()) {
        try {
          ObjectNode p = mapper.createObjectNode();
          p.put("deviceId", wireDeviceId());
          p.put("sentAt", now());
          send("HEARTBEAT", null, p);
        } catch (IOException | FrameException ex) {
          // link is down; the reader loop owns reconnect
        }
      }
    }
  }

  /** Stop gracefully; durably-pending ACKs survive in the inbox for the next session. */
  public void stop() {
    if (!running.compareAndSet(true, false)) {
      setState(State.STOPPED);
      return;
    }
    closeSocket();
    Thread t = controller;
    if (t != null) {
      t.interrupt();
      try { t.join(3000); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
    }
    Thread hb = heartbeatThread;
    if (hb != null) hb.interrupt();
    setState(State.STOPPED);
  }

  @Override public void close() { stop(); }

  /**
   * Human acknowledgement (UI button). Durable mark first; the ACK_USER frame is sent
   * when online, otherwise it stays pending and is re-sent after reconnect.
   * Returns false for unknown/cancelled/already-acknowledged alerts.
   */
  public boolean ackUser(String alertId, String userId) {
    var alert = inbox.find(alertId);
    if (alert.isEmpty()) return false;
    AlertRecord a = alert.get();
    String now = now();
    if (!inbox.markUserAck(alertId, a.revision(), userId, now)) return false;
    try {
      if (sendUserAck(a.alertId(), a.revision(), a.deliveryId(), a.messageId(), userId, true)) {
        inbox.markUserAckSent(alertId, a.revision(), now());
      } else {
        listenerError("ACK_USER not confirmed (queued for reconnect)",
            new IOException("no successful COMMAND_RESULT for ACK_USER"));
      }
    } catch (IOException | FrameException ex) {
      listenerError("ACK_USER send (queued for reconnect)", ex); // durable mark stands
    }
    return true;
  }

  /** Non-blocking human acknowledgement for UI threads (runs durable mark + TLS wait off-thread). */
  public CompletableFuture<Boolean> ackUserAsync(String alertId, String userId) {
    return CompletableFuture.supplyAsync(() -> ackUser(alertId, userId));
  }

  /**
   * Sends DEVICE_SOS from a desktop workstation (same EBSP/2.0 frame as the physical ESP32 beacon).
   * Location is always derived by the server from the authenticated session; note is advisory.
   */
  public CompletableFuture<JsonNode> sendSos(String note) {
    CompletableFuture<JsonNode> fut = new CompletableFuture<>();
    if (!isOnline()) {
      fut.complete(mapper.createObjectNode().put("ok", false).put("code", "OFFLINE")
          .put("message", "Device is offline"));
      return fut;
    }
    Thread.ofVirtual().name("aegis-client-sos").start(() -> {
      String messageId = "msg-" + UUID.randomUUID();
      CompletableFuture<JsonNode> reply = new CompletableFuture<>();
      pendingAckResults.put(messageId, reply);
      try {
        ObjectNode p = mapper.createObjectNode();
        p.put("deviceId", wireDeviceId());
        if (note != null && !note.isBlank()) p.put("note", note.trim());
        writeEnvelope(new Envelope(Protocol.VERSION, "DEVICE_SOS", messageId, null, now(), p));
        JsonNode res = reply.get(8, TimeUnit.SECONDS);
        fut.complete(res == null ? mapper.createObjectNode().put("ok", false) : res);
      } catch (Exception ex) {
        fut.complete(mapper.createObjectNode().put("ok", false).put("code", "IO_ERROR")
            .put("message", ex.getMessage() == null ? ex.toString() : ex.getMessage()));
      } finally {
        pendingAckResults.remove(messageId);
      }
    });
    return fut;
  }

  /** Manual SYNC_REQUEST (UI "Sync now"); no-op when offline. */
  public boolean requestSync() {
    if (!isOnline()) return false;
    try {
      sendSyncRequest();
      return true;
    } catch (IOException | FrameException ex) {
      listenerError("SYNC_REQUEST send", ex);
      return false;
    }
  }

  /** Non-blocking SYNC_REQUEST for UI threads (runs socket write on a virtual thread). */
  public CompletableFuture<Boolean> requestSyncAsync() {
    CompletableFuture<Boolean> fut = new CompletableFuture<>();
    Thread.ofVirtual().name("aegis-client-sync").start(() -> {
      try {
        fut.complete(requestSync());
      } catch (Throwable t) {
        fut.complete(false);
      }
    });
    return fut;
  }

  // ---- controller loop ----

  private void runLoop() {
    int attempts = 0;
    Throwable lastError = null;
    try {
      while (running.get()) {
        setState(attempts == 0 && !connectedOnce.get() ? State.CONNECTING : State.RECONNECTING);
        try {
          Endpoint ep = endpointSupplier.resolve();
          if (ep == null) throw new IOException("endpointSupplier returned null");
          currentEndpoint = ep;
          Socket s = connections.connect(ep.host(), ep.port());
          s.setTcpNoDelay(true);
          s.setSoTimeout((int) Math.min(cfg.heartbeatTimeoutMs(), Integer.MAX_VALUE));
          socket = s;
          out = s.getOutputStream();
          handshake(s, ep);
          // L1: anchor the read timeout to the interval negotiated in SERVER_HELLO/AUTH_RESULT
          // (fallback cfg.heartbeatTimeoutMs when the server advertises nothing) — a healthy
          // server whose interval exceeds 3 x the local timeout must not cause false suspects.
          s.setSoTimeout((int) Math.min(heartbeatIntervalMs, Integer.MAX_VALUE));
          attempts = 0;
          missedHeartbeats.set(0);
          lastFrameAt.set(clock.millis());
          connectedOnce.set(true);
          setState(State.ONLINE);
          sendSyncRequest(); // authoritative state on first connect and every reconnect
          resendPendingAcks();
          readLoop(s);
        } catch (AuthRejectedException ex) {
          lastError = ex;
          listenerError("authentication rejected", ex);
          closeSocket();
          setState(State.FAILED);
          return;
        } catch (IOException | FrameException | RuntimeException ex) {
          lastError = ex;
          if (running.get()) listenerError("connection", ex);
        } finally {
          closeSocket();
        }
        if (!running.get()) break;
        attempts++;
        if (!indefiniteReconnect && !retry.shouldRetry(attempts)) {
          listenerError("retry exhausted after " + attempts + " attempts", lastError);
          setState(State.FAILED);
          return;
        }
        long delay = retry.delayMs(Math.min(attempts - 1, 10));
        if (indefiniteReconnect) delay = Math.min(delay, MAX_RECONNECT_BACKOFF_MS);
        try {
          sleeper.sleep(delay);
        } catch (InterruptedException ex) {
          Thread.currentThread().interrupt();
          break;
        }
      }
      setState(State.STOPPED);
    } finally {
      running.set(false);
      Thread hb = heartbeatThread;
      if (hb != null) hb.interrupt();
    }
  }

  private void handshake(Socket s, Endpoint ep) throws IOException, FrameException {
    // Negotiate per connection: fall back to the local cfg until the server advertises.
    heartbeatIntervalMs = cfg.heartbeatTimeoutMs();
    InputStream in = s.getInputStream();
    ObjectNode hello = mapper.createObjectNode();
    hello.put("clientType", "DEVICE");
    hello.put("deviceId", cfg.deviceId());
    hello.putArray("supportedVersions").add(Protocol.VERSION);
    if (ep != null && ep.nonce() != null && !ep.nonce().isBlank()) {
      hello.put("nonce", ep.nonce());
    }
    send("HELLO", null, hello);
    Envelope serverHello = expect(readFrame(in), "SERVER_HELLO");
    if (ep != null && ep.nonce() != null && !ep.nonce().isBlank()) {
      JsonNode echoedNode = serverHello.payload().get("nonce");
      if (echoedNode == null || !echoedNode.isTextual() || !ep.nonce().equals(echoedNode.asText())) {
        throw new IOException("SERVER_HELLO missing or mismatched nonce: expected " + ep.nonce()
            + ", got " + (echoedNode == null ? "<missing>" : echoedNode.asText()));
      }
    }
    if (ep != null && ep.serverId() != null && !ep.serverId().isBlank()) {
      if (s instanceof javax.net.ssl.SSLSocket sslSock) {
        TlsSupport.verifyPeerCommonName(sslSock, ep.serverId());
      }
      JsonNode claimedNode = serverHello.payload().get("serverId");
      if (claimedNode == null || !claimedNode.isTextual() || !ep.serverId().equals(claimedNode.asText())) {
        throw new IOException("SERVER_HELLO missing or mismatched serverId: expected " + ep.serverId()
            + ", got " + (claimedNode == null ? "<missing>" : claimedNode.asText()));
      }
    }
    captureHeartbeatInterval(serverHello.payload());
    ObjectNode auth = mapper.createObjectNode();
    // aegis-server AuthService contract: deviceCode + credential (deviceId/secret kept
    // as aliases for older fixtures; extra fields are ignored by the server).
    auth.put("deviceCode", cfg.deviceId());
    auth.put("credential", cfg.deviceSecret());
    auth.put("deviceId", cfg.deviceId());
    auth.put("secret", cfg.deviceSecret());
    send("AUTH_DEVICE", null, auth);
    Envelope result = expect(readFrame(in), "AUTH_RESULT");
    captureHeartbeatInterval(result.payload());
    JsonNode ok = result.payload().get("ok");
    if (ok == null || !ok.isBoolean() || !ok.booleanValue()) {
      String reason = result.payload().hasNonNull("reason") ? result.payload().get("reason").asText()
          : result.payload().path("code").asText("unspecified");
      throw new AuthRejectedException("AUTH_RESULT ok!=true: " + reason);
    }
    authenticatedDeviceId = result.payload().hasNonNull("deviceId")
        ? result.payload().get("deviceId").asText() : cfg.deviceId();
    String deviceCode = result.payload().path("deviceCode").asText(cfg.deviceId());
    int authFloor = result.payload().path("floorNumber").asInt(0);
    String authZone = result.payload().path("zoneCode").asText("");
    DeviceScope fallback = parseScopeFromDeviceCode(deviceCode);
    floorNumber = authFloor > 0 ? authFloor : fallback.floorNumber();
    if (!authZone.isBlank()) {
      zoneCode = authZone;
    } else if (authFloor <= 0 || authFloor == fallback.floorNumber()) {
      zoneCode = fallback.zoneCode();
    } else {
      zoneCode = "";
    }
    zoneLabel = result.payload().path("zoneLabel").asText(zoneCode);
    captureHintKey(result.payload());
  }

  /** Ed25519 key for multicast hints; it only ever arrives here, over the pinned TLS session. */
  private void captureHintKey(JsonNode payload) {
    JsonNode k = payload.get("hintPublicKey");
    if (k == null || !k.isTextual()) return;
    try {
      hintPublicKey = aegis.networklab.HintSigner.decodePublicKey(k.asText());
    } catch (java.security.GeneralSecurityException e) {
      listenerError("hintPublicKey", e); // multicast wake-up stays off; TLS push still works
    }
  }

  /** Null until the first successful AUTH_RESULT carrying a key. */
  public java.security.PublicKey hintPublicKey() { return hintPublicKey; }

  private void captureHeartbeatInterval(JsonNode payload) {
    JsonNode n = payload.get("heartbeatIntervalMs");
    if (n != null && n.canConvertToLong() && n.longValue() >= 100) {
      heartbeatIntervalMs = n.longValue();
    }
  }

  private void readLoop(Socket s) throws IOException, FrameException {
    InputStream in = s.getInputStream();
    while (running.get()) {
      Envelope e;
      try {
        e = codec.readFrame(in);
      } catch (SocketTimeoutException ste) {
        long silentMs = clock.millis() - lastFrameAt.get();
        missedHeartbeats.incrementAndGet();
        // L1: judge silence against the negotiated interval, not the local cfg timeout.
        if (silentMs >= 3 * heartbeatIntervalMs) {
          throw new IOException("heartbeat suspect: " + silentMs + "ms without frames ("
              + missedHeartbeats.get() + " missed)");
        }
        continue;
      }
      lastFrameAt.set(clock.millis());
      missedHeartbeats.set(0);
      try {
        dispatch(e);
      } catch (RuntimeException ex) {
        // M1: a malformed frame (IllegalArgumentException from AlertRecord) or a local
        // inbox failure (IllegalStateException from SQLite) must not kill the controller.
        // Drop this frame, report it, keep the connection and process the next frame.
        listenerError("malformed frame " + e.type(), ex);
      }
    }
  }

  private void dispatch(Envelope e) throws IOException, FrameException {
    switch (e.type()) {
      case "ALERT_PUSH" -> handleAlert(AlertRecord.fromPush(e, now()));
      case "CANCEL_PUSH" -> handleCancel(e.payload(), e.messageId());
      case "SYNC_RESULT" -> {
        JsonNode alerts = e.payload().get("alerts");
        if (alerts != null && alerts.isArray()) {
          for (JsonNode a : alerts) handleAlert(AlertRecord.fromPayload(a, e.messageId(), e.correlationId(), e.sentAt(), now()));
        }
        // aegis-server SyncService sends "tombstones"; fixtures/lab servers may send "cancels".
        for (String field : new String[]{"cancels", "tombstones"}) {
          JsonNode cancels = e.payload().get(field);
          if (cancels != null && cancels.isArray()) {
            for (JsonNode c : cancels) handleCancel(c, e.messageId());
          }
        }
      }
      case "HEARTBEAT" -> {
        ObjectNode p = mapper.createObjectNode();
        p.put("deviceId", wireDeviceId());
        p.put("receivedAt", now());
        send("HEARTBEAT_ACK", e.messageId(), p);
      }
      case "COMMAND_RESULT" -> {
        CompletableFuture<JsonNode> pending = e.correlationId() == null
            ? null : pendingAckResults.get(e.correlationId());
        if (pending != null) pending.complete(e.payload());
      }
      case "ERROR" -> {
        CompletableFuture<JsonNode> pending = e.correlationId() == null
            ? null : pendingAckResults.remove(e.correlationId());
        if (pending != null) pending.complete(e.payload());
        listenerError("server ERROR frame", new IOException(String.valueOf(e.payload())));
      }
      default -> { /* SERVER_HELLO/AUTH_RESULT outside handshake, STATUS_* etc: ignore */ }
    }
  }

  /** Durable-first alert handling; a committed inbox row is the only dedup authority. */
  private void handleAlert(AlertRecord a) throws IOException, FrameException {
    // If store() throws, no ACK is sent and the in-memory dedup index is untouched;
    // a redelivery after the store recovers must still be displayed and ACKed.
    InboxStore.StoreResult r = inbox.store(a);
    boolean duplicate = r != InboxStore.StoreResult.STORED
        || dedup.seen(a.alertId(), a.revision(), cfg.deviceId());
    if (duplicate) {
      sendAckReceived(a.alertId(), a.revision(), a.deliveryId(), a.messageId());
      fireAlert(a, false);
      return;
    }
    fireAlert(a, true);
    sendAckReceived(a.alertId(), a.revision(), a.deliveryId(), a.messageId());
    inbox.markAckReceivedSent(a.alertId(), a.revision(), now());
  }

  private void handleCancel(JsonNode p, String pushMessageId) throws IOException, FrameException {
    String alertId = p.path("alertId").asText(null);
    long revision = p.path("revision").asLong(0);
    if (alertId == null || alertId.isBlank() || revision < 1) {
      listenerError("malformed CANCEL_PUSH", new IOException(String.valueOf(p)));
      return;
    }
    String reason = p.hasNonNull("reason") ? p.get("reason").asText() : null;
    String deliveryId = p.hasNonNull("deliveryId") ? p.get("deliveryId").asText()
        : inbox.deliveryId(alertId).orElse(null);
    dedup.seen(alertId, revision, cfg.deviceId()); // tombstone revision suppresses stale pushes
    boolean applied = inbox.applyCancel(alertId, revision, cfg.deviceId(), reason, now());
    // aegis-server matches ACK_CANCEL against a delivery row and rejects one without it, so
    // there is nothing to acknowledge for an alert this device never received.
    if (deliveryId != null) {
      ObjectNode ack = mapper.createObjectNode();
      ack.put("alertId", alertId);
      ack.put("revision", revision);
      ack.put("deliveryId", deliveryId);
      ack.put("deviceId", wireDeviceId());
      ack.put("ackAt", now());
      if (p.hasNonNull("operationId")) ack.put("operationId", p.get("operationId").asText());
      send("ACK_CANCEL", pushMessageId, ack);
    }
    if (applied) {
      try { listener.onCancel(alertId, revision, reason); }
      catch (RuntimeException ex) { listenerError("listener.onCancel", ex); }
    }
  }

  // ---- outbound frames ----

  private void sendAckReceived(String alertId, long revision, String deliveryId, String correlationId)
      throws IOException, FrameException {
    ObjectNode p = mapper.createObjectNode();
    p.put("alertId", alertId);
    p.put("deliveryId", deliveryId);
    p.put("revision", revision);
    p.put("deviceId", wireDeviceId());
    p.put("ackAt", now());
    send("ACK_RECEIVED", correlationId, p);
  }

  private boolean sendUserAck(String alertId, long revision, String deliveryId, String correlationId,
                              String userId, boolean waitForResult)
      throws IOException, FrameException {
    ObjectNode p = mapper.createObjectNode();
    p.put("alertId", alertId);
    p.put("deliveryId", deliveryId);
    p.put("revision", revision);
    p.put("deviceId", wireDeviceId());
    if (userId != null && !userId.isBlank()) p.put("userId", userId); // blank = device-level ack (server-optional)
    p.put("action", "ACKNOWLEDGE");
    String messageId = "msg-" + UUID.randomUUID();
    CompletableFuture<JsonNode> result = new CompletableFuture<>();
    // A reconnect resend is written before the reader loop starts, so it must not
    // block waiting for its own COMMAND_RESULT: the reader marks it sent later.
    result.whenComplete((reply, error) -> {
      pendingAckResults.remove(messageId);
      if (!waitForResult && reply != null && reply.path("ok").asBoolean(false)) {
        inbox.markUserAckSent(alertId, revision, now());
      }
    });
    pendingAckResults.put(messageId, result);
    try {
      writeEnvelope(new Envelope(Protocol.VERSION, "ACK_USER", messageId, correlationId, now(), p));
    } catch (IOException | FrameException e) {
      pendingAckResults.remove(messageId);
      result.completeExceptionally(e);
      throw e;
    }
    if (!waitForResult) return true;
    try {
      JsonNode reply = result.get(3, TimeUnit.SECONDS);
      return reply != null && reply.path("ok").asBoolean(false);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return false;
    } catch (ExecutionException | TimeoutException e) {
      return false; // still durably pending; reconnect will re-send
    } finally {
      pendingAckResults.remove(messageId);
    }
  }

  private void sendSyncRequest() throws IOException, FrameException {
    ObjectNode p = mapper.createObjectNode();
    p.put("deviceId", wireDeviceId());
    ObjectNode known = p.putObject("knownRevisions");
    inbox.liveRevisions().forEach(known::put);
    send("SYNC_REQUEST", null, p);
  }

  /** Re-send durably-pending ACKs (crash between commit and send, or offline user gesture). */
  private void resendPendingAcks() throws IOException, FrameException {
    for (InboxStore.PendingAck pending : inbox.pendingReceivedAcks()) {
      sendAckReceived(pending.alertId(), pending.revision(), pending.deliveryId(), pending.messageId());
      inbox.markAckReceivedSent(pending.alertId(), pending.revision(), now());
    }
    for (InboxStore.PendingAck pending : inbox.pendingUserAcks()) {
      sendUserAck(pending.alertId(), pending.revision(), pending.deliveryId(),
          pending.messageId(), pending.userId(), false);
    }
  }

  private String send(String type, String correlationId, JsonNode payload) throws IOException, FrameException {
    Envelope e = new Envelope(Protocol.VERSION, type, "msg-" + UUID.randomUUID(), correlationId, now(), payload);
    writeEnvelope(e);
    return e.messageId();
  }

  private void writeEnvelope(Envelope e) throws IOException, FrameException {
    synchronized (writeLock) {
      OutputStream o = out;
      Socket s = socket;
      if (o == null || s == null || s.isClosed() || !s.isConnected()) throw new IOException("offline: no connection");
      codec.writeFrame(o, e);
    }
  }

  // ---- helpers ----

  private Envelope readFrame(InputStream in) throws IOException, FrameException {
    return codec.readFrame(in);
  }

  private static Envelope expect(Envelope e, String type) throws IOException {
    if (!type.equals(e.type())) throw new IOException("expected " + type + " but got " + e.type());
    return e;
  }

  /** The server binds sessions to its canonical device UUID, not the login code. */
  private String wireDeviceId() {
    return authenticatedDeviceId == null ? cfg.deviceId() : authenticatedDeviceId;
  }

  private void closeSocket() {
    Socket s = socket;
    socket = null;
    out = null;
    for (CompletableFuture<JsonNode> pending : pendingAckResults.values()) {
      pending.completeExceptionally(new IOException("connection closed"));
    }
    pendingAckResults.clear();
    if (s != null) {
      try { s.close(); } catch (IOException ignored) { }
    }
  }

  private void setState(State next) {
    State prev = state.getAndSet(next);
    if (prev != next) {
      try { listener.onState(prev, next); }
      catch (RuntimeException ex) { listenerError("listener.onState", ex); }
    }
  }

  private void fireAlert(AlertRecord a, boolean fresh) {
    try { listener.onAlert(a, fresh); }
    catch (RuntimeException ex) { listenerError("listener.onAlert", ex); }
  }

  private void listenerError(String context, Throwable t) {
    try { listener.onError(context, t); }
    catch (RuntimeException ignored) { }
  }

  private String now() { return Instant.now(clock).toString(); }
}
