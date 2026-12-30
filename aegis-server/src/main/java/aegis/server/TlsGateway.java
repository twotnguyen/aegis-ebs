package aegis.server;

import aegis.protocol.Envelope;
import aegis.protocol.FrameCodec;
import aegis.protocol.FrameCodecImpl;
import aegis.protocol.FrameException;
import aegis.protocol.Priority;
import aegis.protocol.Protocol;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.net.ssl.KeyManager;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLServerSocketFactory;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.security.cert.Certificate;
import java.time.Clock;
import java.util.Enumeration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

/**
 * TLS gateway (EBSP/2.0 primary channel, default port 9443). Server identity
 * comes from a PKCS12 keystore (scripts/gen-server-cert.sh generates the
 * self-signed demo cert + client truststore). One reader thread per connection
 * (virtual threads); all writes go through the session's bounded writer queue.
 */
public final class TlsGateway {
  private static final Logger LOG = LoggerFactory.getLogger(TlsGateway.class);

  private final ServerConfig config;
  private final SessionRegistry sessions;
  private final MessageRouter router;
  private final Executor executor;
  private final Clock clock;
  private final AuditService audit;
  private final MetricsRegistry metrics;
  private final StatusNotifier status;
  private final FrameCodec codec = new FrameCodecImpl();
  private volatile SSLServerSocket serverSocket;
  private volatile boolean running = false;

  public TlsGateway(ServerConfig config, SessionRegistry sessions, MessageRouter router,
                    Executor executor, Clock clock, AuditService audit, MetricsRegistry metrics,
                    StatusNotifier status) {
    this.config = config;
    this.sessions = sessions;
    this.router = router;
    this.executor = executor;
    this.clock = clock;
    this.audit = audit;
    this.metrics = metrics;
    this.status = status;
  }

  /** Builds an SSLContext from the configured PKCS12/JKS keystore and optional truststore (for mTLS). */
  public static SSLContext sslContext(ServerConfig config) throws Exception {
    KeyStore ks = loadKeyStore(config.keystore(), config.keystorePassword());
    KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
    kmf.init(ks, config.keystorePassword().toCharArray());
    TrustManager[] tms = null;
    if (config.requireMtls() || config.truststore() != null) {
      Path tsPath = config.truststore() != null ? config.truststore() : config.keystore();
      String tsPass = (config.truststore() != null && config.truststorePassword() != null)
          ? config.truststorePassword() : config.keystorePassword();
      tms = buildTrustManagers(tsPath, tsPass);
    }
    SSLContext ctx = SSLContext.getInstance("TLS");
    ctx.init(kmf.getKeyManagers(), tms, new SecureRandom());
    return ctx;
  }

  /**
   * Builds a pinned client SSLContext trusting certificates from {@code truststore}
   * (supporting both TrustedCertificateEntry truststores and server PKCS12 keystores)
   * and optionally presenting a client keystore for mTLS.
   */
  public static SSLContext clientContext(Path truststore, String trustPass,
                                         Path clientKeystore, String clientKeyPass) throws Exception {
    KeyManager[] kms = null;
    if (clientKeystore != null) {
      KeyStore ks = loadKeyStore(clientKeystore, clientKeyPass);
      KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
      kmf.init(ks, clientKeyPass.toCharArray());
      kms = kmf.getKeyManagers();
    }
    TrustManager[] tms = buildTrustManagers(truststore, trustPass);
    SSLContext ctx = SSLContext.getInstance("TLS");
    ctx.init(kms, tms, new SecureRandom());
    return ctx;
  }

  static KeyStore loadKeyStore(Path path, String password) throws Exception {
    String lower = path.toString().toLowerCase();
    String type = (lower.endsWith(".p12") || lower.endsWith(".pfx")) ? "PKCS12" : "JKS";
    KeyStore ks = KeyStore.getInstance(type);
    try (InputStream in = new FileInputStream(path.toFile())) {
      ks.load(in, password == null ? null : password.toCharArray());
    }
    return ks;
  }

  /**
   * Loads a TrustManagerFactory from either a dedicated truststore (TrustedCertificateEntry)
   * or a fallback PKCS12/JKS keystore (extracting its leaf + chain certs as trusted entries).
   */
  static TrustManager[] buildTrustManagers(Path storePath, String password) throws Exception {
    KeyStore raw = loadKeyStore(storePath, password);
    KeyStore trust = KeyStore.getInstance("PKCS12");
    trust.load(null, null);
    int idx = 0;
    Enumeration<String> aliases = raw.aliases();
    while (aliases.hasMoreElements()) {
      String alias = aliases.nextElement();
      if (raw.isCertificateEntry(alias)) {
        Certificate cert = raw.getCertificate(alias);
        if (cert != null) trust.setCertificateEntry("ca-" + (++idx), cert);
      } else if (raw.isKeyEntry(alias)) {
        Certificate[] chain = raw.getCertificateChain(alias);
        if (chain != null && chain.length > 0) {
          for (Certificate cert : chain) {
            if (cert != null) trust.setCertificateEntry("keycert-" + (++idx), cert);
          }
        } else {
          Certificate cert = raw.getCertificate(alias);
          if (cert != null) trust.setCertificateEntry("keycert-" + (++idx), cert);
        }
      }
    }
    TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
    tmf.init(trust);
    return tmf.getTrustManagers();
  }

  public void start() throws Exception {
    SSLContext ctx = sslContext(config);
    SSLServerSocketFactory factory = ctx.getServerSocketFactory();
    InetAddress bindAddr = (config.tlsBindHost() == null || config.tlsBindHost().isBlank())
        ? null : InetAddress.getByName(config.tlsBindHost());
    serverSocket = (SSLServerSocket) factory.createServerSocket(config.tlsPort(), 128, bindAddr);
    serverSocket.setNeedClientAuth(config.requireMtls());
    running = true;
    CountDownLatch ready = new CountDownLatch(1);
    executor.execute(() -> acceptLoop(ready));
    try {
      ready.await(5, TimeUnit.SECONDS);
    } catch (InterruptedException ie) {
      Thread.currentThread().interrupt();
    }
    LOG.info("EBSP/2.0 TLS gateway listening on {}:{} (mTLS={})",
        bindAddr == null ? "*" : bindAddr.getHostAddress(), serverSocket.getLocalPort(),
        config.requireMtls());
  }

  public int port() {
    SSLServerSocket s = serverSocket;
    return s == null ? config.tlsPort() : s.getLocalPort();
  }

  private void acceptLoop(CountDownLatch ready) {
    ready.countDown();
    while (running) {
      SSLSocket socket = null;
      try {
        socket = (SSLSocket) serverSocket.accept();
        // S-07: hard connection cap (pre-auth sessions included) — excess
        // sockets are dropped immediately instead of lingering unauthenticated.
        if (sessions.size() >= config.maxConnections()) {
          LOG.warn("connection cap {} reached; rejecting {}", config.maxConnections(),
              socket.getRemoteSocketAddress());
          socket.close();
          continue;
        }
        socket.setUseClientMode(false);
        socket.setTcpNoDelay(true);
        // S-07: pre-auth read timeout; cleared once the session authenticates
        // (authenticated liveness is owned by the heartbeat sweep).
        socket.setSoTimeout((int) Math.min(config.preAuthTimeoutMs(), Integer.MAX_VALUE));
        ClientSession session = new ClientSession(Json.uuid(), socket, codec,
            config.writerQueueCapacity(), clock, executor,
            this::onSessionClosed, this::onSlowClient, metrics);
        sessions.register(session);
        executor.execute(() -> readLoop(session));
      } catch (IOException e) {
        if (socket != null) {
          try { socket.close(); } catch (IOException ignored) { }
        }
        SSLServerSocket ss = serverSocket;
        if (!running || ss == null || ss.isClosed()) {
          return;
        }
        LOG.warn("TLS accept failed (continuing): {}", e.toString());
        if (socket == null) {
          try {
            Thread.sleep(50);
          } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            return;
          }
        }
      }
    }
  }

  private void readLoop(ClientSession session) {
    try {
      if (session.socket() instanceof SSLSocket ssl) {
        ssl.startHandshake();
      }
      // S-07 / SRV-04: absolute monotonic deadline across pre-auth reads prevents
      // byte-drip slowloris clients from extending SO_TIMEOUT indefinitely.
      InputStream preAuthIn = new DeadlineInputStream(session.socket(), session.input(),
          config.preAuthTimeoutMs());
      while (!session.isClosed()) {
        Envelope env;
        try {
          env = codec.readFrame(session.isAuthenticated() ? session.input() : preAuthIn);
        } catch (java.net.SocketTimeoutException e) {
          // S-07: an idle or slow-drip pre-auth connection hit the deadline -> drop it.
          if (!session.isAuthenticated()) {
            preAuthExpired(session, "read timeout");
            return;
          }
          continue; // authenticated sessions keep soTimeout=0; defensive only
        }
        router.route(session, env);
        if (session.isAuthenticated()) {
          // authenticated: liveness belongs to the heartbeat sweep, not a read
          // timeout (a mid-frame timeout could corrupt the stream).
          if (session.socket().getSoTimeout() != 0) session.socket().setSoTimeout(0);
        } else if (java.time.Duration.between(session.createdAt(), clock.instant()).toMillis()
            >= config.preAuthTimeoutMs()) {
          // S-07: absolute pre-auth TTL — keepalive frames (HEARTBEAT/HELLO)
          // must NOT extend an unauthenticated connection's lifetime forever.
          preAuthExpired(session, "ttl");
          return;
        }
      }
    } catch (FrameException e) {
      // wire violation: tell the peer, then drop (oversize frames never allocate)
      try {
        session.send(Priority.CRITICAL, new Envelope(Protocol.VERSION, "ERROR", Json.uuid(), null,
            Json.ts(clock.instant()),
            Json.obj().put("code", "BAD_FRAME").put("message", String.valueOf(e.getMessage()))));
      } catch (RuntimeException ignored) {
        // session already gone
      }
    } catch (IOException e) {
      // EOF / reset: normal disconnect
    } finally {
      session.close();
    }
  }

  private void preAuthExpired(ClientSession session, String reason) {
    audit.append(null, "PRE_AUTH_EXPIRED", session.sessionId(), "DISCONNECTED", null,
        Json.obj().put("reason", reason).put("ttlMs", config.preAuthTimeoutMs()));
    LOG.info("pre-auth session expired session={} reason={}", session.sessionId(), reason);
    session.close();
  }

  private void onSessionClosed(ClientSession session) {
    boolean wasDevice = session.kind() == ClientSession.Kind.DEVICE;
    sessions.unregister(session);
    if (wasDevice) {
      status.connectivityChanged();
    }
  }

  private void onSlowClient(ClientSession session) {
    metrics.incSlowClientDisconnects();
    audit.append(session.kind() == ClientSession.Kind.DEVICE ? session.deviceId() : session.userId(),
        "SLOW_CLIENT_DISCONNECT", session.sessionId(), "DISCONNECTED", null,
        Json.obj().put("queueCapacity", config.writerQueueCapacity()));
    LOG.warn("slow client disconnected session={} device={}", session.sessionId(), session.deviceId());
    session.close();
  }

  public void stop() {
    running = false;
    try {
      SSLServerSocket s = serverSocket;
      if (s != null) s.close();
    } catch (IOException ignored) {
      // shutting down
    }
    sessions.closeAll();
  }
}
