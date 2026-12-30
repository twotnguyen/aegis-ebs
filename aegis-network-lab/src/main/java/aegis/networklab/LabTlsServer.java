package aegis.networklab;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import aegis.protocol.Envelope;
import aegis.protocol.FrameCodec;
import aegis.protocol.FrameCodecImpl;
import aegis.protocol.FrameException;
import aegis.protocol.MessageType;
import aegis.protocol.Protocol;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import java.io.EOFException;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Minimal lab TLS endpoint speaking EBSP/2.0 (reuses aegis-protocol FrameCodecImpl + Envelope):
 * HELLO → SERVER_HELLO {serverId, nonce echo, version}; SYNC_REQUEST {alertId} →
 * SYNC_RESULT {found, alert{...}} from the authoritative {@link AlertDirectory}.
 * This is the trusted channel the discovery client verifies against and the hint subscriber
 * fetches from. The real aegis-server can replace it without changing the wire contract.
 */
public final class LabTlsServer implements AutoCloseable {

  public static final int DEFAULT_MAX_CONNECTIONS = 300;
  public static final int DEFAULT_HANDSHAKE_TIMEOUT_MS = 5_000;

  private final SSLContext sslContext;
  private final String serverId;
  private final AlertDirectory directory;
  private final Semaphore connectionPermits;
  private final int handshakeTimeoutMs;
  private final ObjectMapper mapper = new ObjectMapper();
  private final FrameCodec codec = new FrameCodecImpl(mapper);
  private final Set<Socket> connections = ConcurrentHashMap.newKeySet();
  private final AtomicLong syncRequests = new AtomicLong();
  private final AtomicLong syncResults = new AtomicLong();
  private final AtomicLong syncRequestBytes = new AtomicLong();
  private final AtomicLong syncResultBytes = new AtomicLong();
  private final AtomicLong rejectedConnections = new AtomicLong();
  private SSLServerSocket serverSocket;
  private Thread acceptor;
  private volatile boolean running;

  public LabTlsServer(SSLContext sslContext, String serverId, AlertDirectory directory) {
    this(sslContext, serverId, directory, DEFAULT_MAX_CONNECTIONS, DEFAULT_HANDSHAKE_TIMEOUT_MS);
  }

  public LabTlsServer(SSLContext sslContext, String serverId, AlertDirectory directory,
                      int maxConnections, int handshakeTimeoutMs) {
    if (maxConnections < 1) throw new IllegalArgumentException("maxConnections must be >= 1");
    if (handshakeTimeoutMs < 100) throw new IllegalArgumentException("handshakeTimeoutMs must be >= 100");
    this.sslContext = sslContext;
    this.serverId = serverId;
    this.directory = directory;
    this.connectionPermits = new Semaphore(maxConnections);
    this.handshakeTimeoutMs = handshakeTimeoutMs;
  }

  /** Bind and start; port 0 → ephemeral. Returns the actual port. */
  public int start(int port) throws IOException {
    serverSocket = (SSLServerSocket) sslContext.getServerSocketFactory().createServerSocket(port);
    running = true;
    acceptor = new Thread(this::acceptLoop, "lab-tls-" + serverSocket.getLocalPort());
    acceptor.setDaemon(true);
    acceptor.start();
    return serverSocket.getLocalPort();
  }

  public int port() { return serverSocket == null ? -1 : serverSocket.getLocalPort(); }
  public long syncRequests() { return syncRequests.get(); }
  public long syncResults() { return syncResults.get(); }
  public long syncRequestBytes() { return syncRequestBytes.get(); }
  public long syncResultBytes() { return syncResultBytes.get(); }
  public long rejectedConnections() { return rejectedConnections.get(); }

  private void acceptLoop() {
    while (running) {
      SSLSocket s;
      try {
        s = (SSLSocket) serverSocket.accept();
      } catch (IOException ex) {
        if (!running) return;
        continue;
      }
      if (!connectionPermits.tryAcquire()) {
        rejectedConnections.incrementAndGet();
        try { s.close(); } catch (IOException ignore) { }
        continue;
      }
      connections.add(s);
      boolean handedOff = false;
      try {
        Thread.ofVirtual().name("lab-tls-conn-" + s.getPort()).start(() -> serve(s));
        handedOff = true;
      } finally {
        if (!handedOff) {
          connections.remove(s);
          connectionPermits.release();
          try { s.close(); } catch (IOException ignore) { }
        }
      }
    }
  }

  private void serve(SSLSocket s) {
    try (s) {
      // Enforce strict pre-handshake & HELLO timeout so idle/slowloris peers cannot pin connections.
      s.setSoTimeout(handshakeTimeoutMs);
      s.startHandshake();
      CountingInputStream cin = new CountingInputStream(s.getInputStream());
      Envelope hello = codec.readFrame(cin);
      if (!MessageType.HELLO.name().equals(hello.type())) {
        codec.writeFrame(s.getOutputStream(), error(hello, "EXPECTED_HELLO"));
        return;
      }
      JsonNode nonceNode = hello.payload().get("nonce");
      if (nonceNode == null || !nonceNode.isTextual() || nonceNode.asText().isBlank()) {
        codec.writeFrame(s.getOutputStream(), error(hello, "HELLO_MISSING_NONCE"));
        return;
      }
      ObjectNode helloPayload = mapper.createObjectNode();
      helloPayload.put("serverId", serverId);
      helloPayload.put("nonce", nonceNode.asText()); // echo binds TLS session to discovery exchange
      helloPayload.put("version", Protocol.VERSION);
      codec.writeFrame(s.getOutputStream(),
          envelope(MessageType.SERVER_HELLO, helloPayload, hello.messageId()));
      // Lab endpoint: verified subscribers keep idle TLS connections between hints after HELLO.
      // (Production EBSP uses HEARTBEAT/HEARTBEAT_ACK every 10s instead of relying on this.)
      s.setSoTimeout(0);
      while (running) {
        long beforeReq = cin.count;
        Envelope req;
        try {
          req = codec.readFrame(cin);
        } catch (EOFException eof) {
          return; // client closed
        }
        long reqBytes = cin.count - beforeReq;
        if (MessageType.SYNC_REQUEST.name().equals(req.type())) {
          syncRequests.incrementAndGet();
          syncRequestBytes.addAndGet(reqBytes);
          JsonNode idNode = req.payload().get("alertId");
          String alertId = idNode != null && idNode.isTextual() ? idNode.asText() : null;
          ObjectNode payload = mapper.createObjectNode();
          payload.put("alertId", alertId);
          var found = alertId == null ? java.util.Optional.<AlertContent>empty() : directory.find(alertId);
          payload.put("found", found.isPresent());
          found.ifPresent(c -> payload.set("alert", alertNode(c)));
          byte[] respFrame = codec.encode(envelope(MessageType.SYNC_RESULT, payload, req.messageId()));
          s.getOutputStream().write(respFrame);
          s.getOutputStream().flush();
          syncResults.incrementAndGet();
          syncResultBytes.addAndGet(respFrame.length);
        } else {
          codec.writeFrame(s.getOutputStream(), error(req, "UNSUPPORTED_TYPE"));
        }
      }
    } catch (IOException | FrameException ex) {
      // connection ended, timed out pre-HELLO, or malformed frame — drop it
    } finally {
      connections.remove(s);
      connectionPermits.release();
    }
  }

  private static final class CountingInputStream extends FilterInputStream {
    long count;
    CountingInputStream(InputStream in) { super(in); }
    @Override public int read() throws IOException {
      int r = super.read();
      if (r >= 0) count++;
      return r;
    }
    @Override public int read(byte[] b, int off, int len) throws IOException {
      int r = super.read(b, off, len);
      if (r > 0) count += r;
      return r;
    }
  }

  private ObjectNode alertNode(AlertContent c) {
    ObjectNode n = mapper.createObjectNode();
    n.put("alertId", c.alertId());
    n.put("revision", c.revision());
    n.put("title", c.title());
    n.put("body", c.body());
    n.put("priority", c.priority());
    n.put("issuedAt", c.issuedAt());
    return n;
  }

  private Envelope error(Envelope cause, String code) {
    ObjectNode payload = mapper.createObjectNode();
    payload.put("code", code);
    payload.put("detail", "lab endpoint rejected the request");
    return envelope(MessageType.ERROR, payload, cause == null ? null : cause.messageId());
  }

  private Envelope envelope(MessageType type, JsonNode payload, String correlationId) {
    return new Envelope(Protocol.VERSION, type.name(), UUID.randomUUID().toString(),
        correlationId, Instant.now().toString(), payload);
  }

  @Override
  public void close() {
    running = false;
    try { if (serverSocket != null) serverSocket.close(); } catch (IOException ignore) { }
    for (Socket s : connections) {
      try { s.close(); } catch (IOException ignore) { }
    }
    if (acceptor != null) {
      try { acceptor.join(1500); } catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
    }
  }
}
