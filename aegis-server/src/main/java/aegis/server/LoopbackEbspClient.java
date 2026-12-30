package aegis.server;

import aegis.protocol.Envelope;
import aegis.protocol.FrameCodec;
import aegis.protocol.FrameCodecImpl;
import aegis.protocol.FrameException;
import aegis.protocol.Protocol;
import com.fasterxml.jackson.databind.JsonNode;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManagerFactory;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.security.cert.Certificate;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Pure-Java EBSP/2.0 client that connects over real loopback TLS (127.0.0.1:&lt;tlsPort&gt;)
 * pinned directly to the server's own keystore certificate. Used by {@link WebBridgeServer}
 * so every HTTP command from the dashboard travels through the exact same TLS socket,
 * length-prefix framing, rate limiter, RBAC router and audit trail as external clients.
 *
 * <p>Once authenticated, a lightweight background virtual thread reads incoming frames,
 * answers server {@code HEARTBEAT} pings with {@code HEARTBEAT_ACK} (keeping idle admin
 * sessions alive past 30s), and dispatches correlated command replies to awaiting callers.
 */
final class LoopbackEbspClient implements AutoCloseable {

  private static final long REQUEST_TIMEOUT_MS = 20_000L;

  record DeviceDetails(String deviceId, String deviceCode, String buildingId, String floorId,
                       int floorNumber, String zoneCode, String zoneLabel, String sessionId,
                       long heartbeatIntervalMs) {}

  private static final class MultiPending {
    final List<Envelope> frames = new ArrayList<>();
    final CompletableFuture<List<Envelope>> future = new CompletableFuture<>();
  }

  private final SSLSocket socket;
  private final InputStream in;
  private final OutputStream out;
  private final FrameCodec codec = new FrameCodecImpl();
  private final Object writeLock = new Object();
  private final Map<String, CompletableFuture<Envelope>> pending = new ConcurrentHashMap<>();
  private final Map<String, MultiPending> pendingMulti = new ConcurrentHashMap<>();
  private final AtomicBoolean closed = new AtomicBoolean(false);
  private final AtomicBoolean closeNotified = new AtomicBoolean(false);
  private final String userId;
  private final String role;
  private final DeviceDetails deviceDetails;
  private final Consumer<Envelope> onPush;
  private final Runnable onClose;
  private volatile Thread reader;

  private LoopbackEbspClient(SSLSocket socket, String userId, String role,
                             DeviceDetails deviceDetails, Consumer<Envelope> onPush,
                             Runnable onClose) throws IOException {
    this.socket = socket;
    this.in = socket.getInputStream();
    this.out = socket.getOutputStream();
    this.userId = userId;
    this.role = role;
    this.deviceDetails = deviceDetails;
    this.onPush = onPush;
    this.onClose = onClose;
  }

  String userId() { return userId; }
  String role() { return role; }
  DeviceDetails deviceDetails() { return deviceDetails; }

  /** Builds an SSLContext trusting ONLY the public certificate(s) inside the server keystore. */
  static SSLContext pinnedContext(Path keystorePath, String password) throws Exception {
    return TlsGateway.clientContext(keystorePath, password, null, null);
  }

  /**
   * Builds a loopback client SSLContext for the bridge/fleet: trusts the server keystore
   * (or configured truststore) and presents the server keystore as client cert when mTLS is on.
   */
  static SSLContext pinnedContext(ServerConfig config) throws Exception {
    Path trustPath = config.truststore() != null ? config.truststore() : config.keystore();
    String trustPass = (config.truststore() != null && config.truststorePassword() != null)
        ? config.truststorePassword() : config.keystorePassword();
    if (config.requireMtls()) {
      return TlsGateway.clientContext(trustPath, trustPass, config.keystore(), config.keystorePassword());
    }
    return TlsGateway.clientContext(config.keystore(), config.keystorePassword(), null, null);
  }

  /** Connects over loopback TLS and authenticates an operator; throws AuthFailure if rejected. */
  static LoopbackEbspClient openOperator(SSLContext ssl, int tlsPort, String username, String password)
      throws IOException, FrameException, AuthFailure {
    return openOperator(ssl, tlsPort, username, password, null, null);
  }

  /** Connects over loopback TLS attributing the real remote client IP for rate limiting. */
  static LoopbackEbspClient openOperator(SSLContext ssl, int tlsPort, String username, String password,
                                         InetAddress clientIp, Map<Integer, InetAddress> bridgeClientIps)
      throws IOException, FrameException, AuthFailure {
    SSLSocket sock = (SSLSocket) ssl.getSocketFactory().createSocket("127.0.0.1", tlsPort);
    int localPort = sock.getLocalPort();
    if (bridgeClientIps != null && clientIp != null && localPort > 0) {
      bridgeClientIps.put(localPort, clientIp);
    }
    try {
      sock.setTcpNoDelay(true);
      sock.setSoTimeout(15_000);
      SSLParameters params = sock.getSSLParameters();
      params.setEndpointIdentificationAlgorithm("HTTPS");
      sock.setSSLParameters(params);
      sock.startHandshake();
      LoopbackEbspClient handshake = new LoopbackEbspClient(sock, null, null, null, null, null);
      handshake.handshakeRequest("HELLO", Json.obj().put("clientType", "OPERATOR"));
      Envelope auth = handshake.handshakeRequest("AUTH_OPERATOR",
          Json.obj().put("username", username).put("password", password));
      if (!auth.payload().path("ok").asBoolean(false)) {
        String code = auth.payload().path("code").asText("AUTH_FAILED");
        int retryAfter = auth.payload().path("retryAfterSeconds").asInt(0);
        throw new AuthFailure(code, retryAfter);
      }
      sock.setSoTimeout(0);
      LoopbackEbspClient authed = new LoopbackEbspClient(sock,
          auth.payload().path("userId").asText(""),
          auth.payload().path("role").asText(""),
          null, null, null);
      authed.startReader();
      return authed;
    } catch (Throwable t) {
      try {
        sock.close();
      } catch (IOException ignored) {
      }
      throw t;
    } finally {
      if (bridgeClientIps != null && localPort > 0) {
        bridgeClientIps.remove(localPort);
      }
    }
  }

  /**
   * Connects over loopback TLS (HTTPS endpoint identification, mTLS-ready) and authenticates
   * as a real EBSP/2.0 {@code DEVICE}. Unsolicited server pushes ({@code ALERT_PUSH},
   * {@code CANCEL_PUSH}, {@code REPORT_UPDATE}) are dispatched to {@code onPush}, and
   * socket termination invokes {@code onClose} at most once.
   */
  static LoopbackEbspClient openDevice(SSLContext ssl, int tlsPort, String deviceCode, String secret,
                                       Consumer<Envelope> onPush, Runnable onClose)
      throws IOException, FrameException, AuthFailure {
    return openDevice(ssl, tlsPort, deviceCode, secret, onPush, onClose, null, null);
  }

  static LoopbackEbspClient openDevice(SSLContext ssl, int tlsPort, String deviceCode, String secret,
                                       Consumer<Envelope> onPush, Runnable onClose,
                                       InetAddress clientIp, Map<Integer, InetAddress> bridgeClientIps)
      throws IOException, FrameException, AuthFailure {
    SSLSocket sock = (SSLSocket) ssl.getSocketFactory().createSocket("127.0.0.1", tlsPort);
    int localPort = sock.getLocalPort();
    if (bridgeClientIps != null && clientIp != null && localPort > 0) {
      bridgeClientIps.put(localPort, clientIp);
    }
    try {
      sock.setTcpNoDelay(true);
      sock.setSoTimeout(15_000);
      SSLParameters params = sock.getSSLParameters();
      params.setEndpointIdentificationAlgorithm("HTTPS");
      sock.setSSLParameters(params);
      sock.startHandshake();
      LoopbackEbspClient handshake = new LoopbackEbspClient(sock, null, null, null, null, null);
      handshake.handshakeRequest("HELLO",
          Json.obj().put("clientType", "DEVICE").put("deviceId", deviceCode));
      Envelope auth = handshake.handshakeRequest("AUTH_DEVICE",
          Json.obj().put("deviceCode", deviceCode).put("credential", secret));
      if (!auth.payload().path("ok").asBoolean(false)) {
        String code = auth.payload().path("code").asText("AUTH_FAILED");
        int retryAfter = auth.payload().path("retryAfterSeconds").asInt(0);
        throw new AuthFailure(code, retryAfter);
      }
      JsonNode ap = auth.payload();
      DeviceDetails details = new DeviceDetails(
          ap.path("deviceId").asText(""),
          ap.path("deviceCode").asText(deviceCode),
          ap.path("buildingId").asText(""),
          ap.path("floorId").asText(""),
          ap.path("floorNumber").asInt(0),
          ap.path("zoneCode").asText(""),
          ap.path("zoneLabel").asText(""),
          ap.path("sessionId").asText(""),
          ap.path("heartbeatIntervalMs").asLong(10_000L));
      sock.setSoTimeout(0);
      LoopbackEbspClient authed = new LoopbackEbspClient(sock, null, "DEVICE", details, onPush, onClose);
      authed.startReader();
      return authed;
    } catch (Throwable t) {
      try {
        sock.close();
      } catch (IOException ignored) {
      }
      throw t;
    } finally {
      if (bridgeClientIps != null && localPort > 0) {
        bridgeClientIps.remove(localPort);
      }
    }
  }

  private void startReader() {
    this.reader = Thread.ofVirtual().name("ebsp-bridge-reader").start(this::readLoop);
  }

  private void readLoop() {
    Throwable cause = new IOException("loopback EBSP connection closed");
    try {
      while (!closed.get() && !socket.isClosed()) {
        Envelope env = codec.readFrame(in);
        if ("HEARTBEAT".equals(env.type())) {
          var hbAck = Json.obj().put("receivedAt", Instant.now().toString());
          if (deviceDetails != null) hbAck.put("deviceId", deviceDetails.deviceId());
          writeFrame(new Envelope(Protocol.VERSION, "HEARTBEAT_ACK", "br-" + UUID.randomUUID(),
              env.messageId(), Instant.now().toString(), hbAck));
          continue;
        }
        String corr = env.correlationId();
        if (corr != null) {
          CompletableFuture<Envelope> fut = pending.remove(corr);
          if (fut != null) {
            fut.complete(env);
            continue;
          }
          MultiPending mp = pendingMulti.get(corr);
          if (mp != null) {
            synchronized (mp) {
              mp.frames.add(env);
              boolean hasMore = "SYNC_RESULT".equals(env.type())
                  && env.payload().path("more").asBoolean(false);
              if (!hasMore) {
                pendingMulti.remove(corr, mp);
                mp.future.complete(List.copyOf(mp.frames));
              }
            }
            continue;
          }
        }
        if (onPush != null && ("ALERT_PUSH".equals(env.type())
            || "CANCEL_PUSH".equals(env.type())
            || "REPORT_UPDATE".equals(env.type())
            || "SYNC_RESULT".equals(env.type()))) {
          try {
            onPush.accept(env);
          } catch (RuntimeException ignored) {
            // keep reader loop healthy
          }
        }
      }
    } catch (IOException | FrameException | RuntimeException e) {
      cause = e;
    } finally {
      closed.set(true);
      try {
        socket.close();
      } catch (IOException ignored) {
      }
      failPending(cause);
      notifyClosedOnce();
    }
  }

  private void notifyClosedOnce() {
    if (onClose != null && closeNotified.compareAndSet(false, true)) {
      try {
        onClose.run();
      } catch (RuntimeException ignored) {
        // best effort
      }
    }
  }

  private void failPending(Throwable cause) {
    for (Map.Entry<String, CompletableFuture<Envelope>> e : pending.entrySet()) {
      if (pending.remove(e.getKey(), e.getValue())) {
        e.getValue().completeExceptionally(cause);
      }
    }
    for (Map.Entry<String, MultiPending> e : pendingMulti.entrySet()) {
      if (pendingMulti.remove(e.getKey(), e.getValue())) {
        e.getValue().future.completeExceptionally(cause);
      }
    }
  }

  private void writeFrame(Envelope env) throws IOException, FrameException {
    synchronized (writeLock) {
      codec.writeFrame(out, env);
    }
  }

  Envelope request(String type, JsonNode payload) throws IOException, FrameException {
    if (isClosed()) {
      throw new IOException("loopback EBSP client closed");
    }
    String msgId = "br-" + UUID.randomUUID();
    CompletableFuture<Envelope> fut = new CompletableFuture<>();
    pending.put(msgId, fut);
    if (isClosed()) {
      pending.remove(msgId, fut);
      throw new IOException("loopback EBSP client closed");
    }
    try {
      writeFrame(new Envelope(Protocol.VERSION, type, msgId, null, Instant.now().toString(), payload));
    } catch (IOException | FrameException | RuntimeException e) {
      pending.remove(msgId, fut);
      close();
      throw e;
    }
    try {
      return fut.get(REQUEST_TIMEOUT_MS, TimeUnit.MILLISECONDS);
    } catch (TimeoutException e) {
      pending.remove(msgId, fut);
      close();
      throw new IOException("EBSP request timed out: " + type, e);
    } catch (InterruptedException e) {
      pending.remove(msgId, fut);
      Thread.currentThread().interrupt();
      throw new IOException("EBSP request interrupted: " + type, e);
    } catch (ExecutionException e) {
      Throwable c = e.getCause();
      if (c instanceof IOException io) throw io;
      if (c instanceof FrameException fe) throw fe;
      throw new IOException("EBSP request failed: " + c, c);
    }
  }

  /** Sends a request expecting 1..N correlated frames (e.g. multi-frame {@code SYNC_RESULT} with {@code more:true}). */
  List<Envelope> requestMulti(String type, JsonNode payload) throws IOException, FrameException {
    if (isClosed()) {
      throw new IOException("loopback EBSP client closed");
    }
    String msgId = "br-" + UUID.randomUUID();
    MultiPending mp = new MultiPending();
    pendingMulti.put(msgId, mp);
    if (isClosed()) {
      pendingMulti.remove(msgId, mp);
      throw new IOException("loopback EBSP client closed");
    }
    try {
      writeFrame(new Envelope(Protocol.VERSION, type, msgId, null, Instant.now().toString(), payload));
    } catch (IOException | FrameException | RuntimeException e) {
      pendingMulti.remove(msgId, mp);
      close();
      throw e;
    }
    try {
      return mp.future.get(REQUEST_TIMEOUT_MS, TimeUnit.MILLISECONDS);
    } catch (TimeoutException e) {
      pendingMulti.remove(msgId, mp);
      close();
      throw new IOException("EBSP request timed out: " + type, e);
    } catch (InterruptedException e) {
      pendingMulti.remove(msgId, mp);
      Thread.currentThread().interrupt();
      throw new IOException("EBSP request interrupted: " + type, e);
    } catch (ExecutionException e) {
      Throwable c = e.getCause();
      if (c instanceof IOException io) throw io;
      if (c instanceof FrameException fe) throw fe;
      throw new IOException("EBSP request failed: " + c, c);
    }
  }

  /** Synchronous pre-auth handshake request before the background reader thread starts. */
  private Envelope handshakeRequest(String type, JsonNode payload) throws IOException, FrameException {
    String msgId = "br-" + UUID.randomUUID();
    codec.writeFrame(out, new Envelope(Protocol.VERSION, type, msgId, null, Instant.now().toString(), payload));
    while (true) {
      Envelope reply = codec.readFrame(in);
      if ("HEARTBEAT".equals(reply.type())) {
        codec.writeFrame(out, new Envelope(Protocol.VERSION, "HEARTBEAT_ACK", "br-" + UUID.randomUUID(),
            reply.messageId(), Instant.now().toString(),
            Json.obj().put("receivedAt", Instant.now().toString())));
        continue;
      }
      if (msgId.equals(reply.correlationId())) {
        return reply;
      }
    }
  }

  boolean isClosed() { return closed.get() || socket.isClosed(); }

  @Override
  public void close() {
    if (!closed.compareAndSet(false, true)) return;
    try {
      socket.close();
    } catch (IOException ignored) {
    }
    failPending(new IOException("loopback EBSP client closed"));
    Thread r = reader;
    if (r != null) r.interrupt();
    notifyClosedOnce();
  }

  static final class AuthFailure extends Exception {
    final String code;
    final int retryAfterSeconds;
    AuthFailure(String code, int retryAfterSeconds) {
      super(code);
      this.code = code;
      this.retryAfterSeconds = retryAfterSeconds;
    }
  }
}
