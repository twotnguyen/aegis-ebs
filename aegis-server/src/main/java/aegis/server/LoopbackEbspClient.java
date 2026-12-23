package aegis.server;

import aegis.protocol.Envelope;
import aegis.protocol.FrameCodec;
import aegis.protocol.FrameCodecImpl;
import aegis.protocol.FrameException;
import aegis.protocol.Protocol;
import com.fasterxml.jackson.databind.JsonNode;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManagerFactory;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.security.cert.Certificate;
import java.time.Instant;
import java.util.Enumeration;
import java.util.UUID;

/**
 * Pure-Java EBSP/2.0 client that connects over real loopback TLS (127.0.0.1:&lt;tlsPort&gt;)
 * pinned directly to the server's own keystore certificate. Used by {@link WebBridgeServer}
 * so every HTTP command from the dashboard travels through the exact same TLS socket,
 * length-prefix framing, rate limiter, RBAC router and audit trail as external clients.
 */
final class LoopbackEbspClient implements AutoCloseable {

  private final SSLSocket socket;
  private final InputStream in;
  private final OutputStream out;
  private final FrameCodec codec = new FrameCodecImpl();
  private final Object ioLock = new Object();
  private final String userId;
  private final String role;

  private LoopbackEbspClient(SSLSocket socket, String userId, String role) throws IOException {
    this.socket = socket;
    this.in = socket.getInputStream();
    this.out = socket.getOutputStream();
    this.userId = userId;
    this.role = role;
  }

  String userId() { return userId; }
  String role() { return role; }

  /** Builds an SSLContext trusting ONLY the public certificate(s) inside the server keystore. */
  static SSLContext pinnedContext(Path keystorePath, String password) throws Exception {
    KeyStore ks = KeyStore.getInstance("PKCS12");
    char[] pass = password.toCharArray();
    try (InputStream fis = Files.newInputStream(keystorePath)) {
      ks.load(fis, pass);
    }
    KeyStore trust = KeyStore.getInstance("PKCS12");
    trust.load(null, null);
    Enumeration<String> aliases = ks.aliases();
    int added = 0;
    while (aliases.hasMoreElements()) {
      String alias = aliases.nextElement();
      Certificate cert = ks.getCertificate(alias);
      if (cert != null) {
        trust.setCertificateEntry("pinned-" + (++added), cert);
      }
    }
    TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
    tmf.init(trust);
    SSLContext ctx = SSLContext.getInstance("TLS");
    ctx.init(null, tmf.getTrustManagers(), new SecureRandom());
    return ctx;
  }

  /** Connects over loopback TLS and authenticates an operator; throws AuthFailure if rejected. */
  static LoopbackEbspClient openOperator(SSLContext ssl, int tlsPort, String username, String password)
      throws IOException, FrameException, AuthFailure {
    SSLSocket sock = (SSLSocket) ssl.getSocketFactory().createSocket("127.0.0.1", tlsPort);
    sock.setTcpNoDelay(true);
    sock.setSoTimeout(15_000);
    sock.startHandshake();
    LoopbackEbspClient client = new LoopbackEbspClient(sock, null, null);
    try {
      client.sendAndReceive("HELLO", Json.obj().put("clientType", "OPERATOR"));
      Envelope auth = client.sendAndReceive("AUTH_OPERATOR",
          Json.obj().put("username", username).put("password", password));
      if (!auth.payload().path("ok").asBoolean(false)) {
        String code = auth.payload().path("code").asText("AUTH_FAILED");
        int retryAfter = auth.payload().path("retryAfterSeconds").asInt(0);
        client.close();
        throw new AuthFailure(code, retryAfter);
      }
      return new LoopbackEbspClient(sock,
          auth.payload().path("userId").asText(""),
          auth.payload().path("role").asText(""));
    } catch (IOException | FrameException | RuntimeException e) {
      client.close();
      throw e;
    }
  }

  Envelope request(String type, JsonNode payload) throws IOException, FrameException {
    synchronized (ioLock) {
      return sendAndReceive(type, payload);
    }
  }

  private Envelope sendAndReceive(String type, JsonNode payload) throws IOException, FrameException {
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

  boolean isClosed() { return socket.isClosed(); }

  @Override
  public void close() {
    try {
      socket.close();
    } catch (IOException ignored) {
    }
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
