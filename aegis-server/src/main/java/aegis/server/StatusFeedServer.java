package aegis.server;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

/**
 * Plain-WebSocket status feed endpoint (ws://localhost:9444, status/1
 * contract). Hand-rolled RFC6455 handshake — no external deps. Every path is
 * accepted (the dashboard connects to "/"); "resync" text frames trigger a
 * fresh STATUS_SNAPSHOT.
 *
 * <p><b>Trust model (S-05):</b> this is a trusted-LAN read plane for the
 * dashboard — it carries building status only (no credentials, no command
 * capability) and is documented as such in docs/design/SECURITY.md. Role/scope-gated
 * reads go through TLS STATUS_SUBSCRIBE instead. To bound resource use the
 * feed caps concurrent subscribers ({@value #MAX_SUBSCRIBERS}); excess
 * connections are rejected with HTTP 503 before the upgrade.
 */
public final class StatusFeedServer {
  private static final Logger LOG = LoggerFactory.getLogger(StatusFeedServer.class);
  private static final String WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
  /** Subscriber cap (S-05): bounds memory/threads of the unauthenticated read plane. */
  static final int MAX_SUBSCRIBERS = 64;
  static final int DEFAULT_HANDSHAKE_TIMEOUT_MS = 10_000;
  /** Bounds HTTP upgrade header parsing against unbounded-header DoS (P2-D). */
  static final int MAX_HEADER_LINES = 64;
  static final int MAX_HEADER_BYTES = 16 * 1024;

  private final int port;
  private final StatusFeedService feed;
  private final Executor executor;
  private final boolean lan;
  private final int handshakeTimeoutMs;
  private final Set<String> allowedOrigins;
  private final SSLContext tlsContext;
  private volatile ServerSocket serverSocket;
  private volatile boolean running = false;

  public StatusFeedServer(int port, boolean lan, StatusFeedService feed, Executor executor) {
    this(port, lan, feed, executor, DEFAULT_HANDSHAKE_TIMEOUT_MS, null, null);
  }

  StatusFeedServer(int port, boolean lan, StatusFeedService feed, Executor executor,
                   int handshakeTimeoutMs) {
    this(port, lan, feed, executor, handshakeTimeoutMs, null, null);
  }

  StatusFeedServer(int port, boolean lan, StatusFeedService feed, Executor executor,
                   int handshakeTimeoutMs, String allowedOriginsCsv, SSLContext tlsContext) {
    this.port = port;
    this.lan = lan;
    this.feed = feed;
    this.executor = executor;
    this.handshakeTimeoutMs = Math.max(50, handshakeTimeoutMs);
    this.allowedOrigins = parseOrigins(allowedOriginsCsv);
    this.tlsContext = tlsContext;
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

  public boolean isTls() { return tlsContext != null; }

  public void start() throws IOException {
    // no authentication on this feed: loopback only unless --lan-status
    InetAddress bindAddr = lan ? null : InetAddress.getLoopbackAddress();
    if (tlsContext != null) {
      SSLServerSocket ssl = (SSLServerSocket) tlsContext.getServerSocketFactory()
          .createServerSocket(port, 50, bindAddr);
      ssl.setNeedClientAuth(false);
      serverSocket = ssl;
    } else {
      serverSocket = new ServerSocket(port, 50, bindAddr);
    }
    running = true;
    CountDownLatch ready = new CountDownLatch(1);
    executor.execute(() -> acceptLoop(ready));
    try {
      ready.await(5, TimeUnit.SECONDS);
    } catch (InterruptedException ie) {
      Thread.currentThread().interrupt();
    }
    LOG.info("status feed listening on {}://localhost:{}/ (status/1)",
        tlsContext != null ? "wss" : "ws", serverSocket.getLocalPort());
  }

  public int port() {
    ServerSocket s = serverSocket;
    return s == null ? port : s.getLocalPort();
  }

  private void acceptLoop(CountDownLatch ready) {
    ready.countDown();
    while (running) {
      try {
        Socket socket = serverSocket.accept();
        executor.execute(() -> handle(socket));
      } catch (IOException e) {
        ServerSocket ss = serverSocket;
        if (!running || ss == null || ss.isClosed()) {
          return;
        }
        LOG.warn("status accept failed (continuing): {}", e.toString());
        try {
          Thread.sleep(50);
        } catch (InterruptedException ie) {
          Thread.currentThread().interrupt();
          return;
        }
      }
    }
  }

  /**
   * Reads the HTTP upgrade request line + headers with strict line (64) and byte (16 KiB)
   * ceilings directly from the raw stream (never over-reads into subsequent WebSocket frames).
   * Returns null if limits are exceeded, or an empty list on immediate EOF.
   */
  private static List<String> readHeaderLines(InputStream in) throws IOException {
    ByteArrayOutputStream buf = new ByteArrayOutputStream(512);
    int totalBytes = 0;
    List<String> out = new ArrayList<>();
    int b;
    while ((b = in.read()) >= 0) {
      totalBytes++;
      if (totalBytes > MAX_HEADER_BYTES) {
        return null;
      }
      if (b == '\n') {
        byte[] raw = buf.toByteArray();
        buf.reset();
        int len = raw.length;
        if (len > 0 && raw[len - 1] == '\r') len--;
        if (len == 0) {
          return out;
        }
        // out.get(0) is the request line; allow up to MAX_HEADER_LINES headers after it.
        if (out.size() > MAX_HEADER_LINES) {
          return null;
        }
        out.add(new String(raw, 0, len, StandardCharsets.UTF_8));
      } else {
        buf.write(b);
      }
    }
    return out.isEmpty() ? List.of() : null;
  }

  private void handle(Socket socket) {
    WsConnection conn = null;
    try {
      socket.setTcpNoDelay(true);
      socket.setSoTimeout(handshakeTimeoutMs);
      if (socket instanceof SSLSocket ssl) {
        ssl.setUseClientMode(false);
        ssl.startHandshake();
      }
      List<String> headerLines = readHeaderLines(socket.getInputStream());
      if (headerLines == null) {
        sendHttpErrorAndClose(socket, "HTTP/1.1 431 Request Header Fields Too Large\r\nConnection: close\r\n\r\n");
        return;
      }
      if (headerLines.isEmpty()) { socket.close(); return; }
      Map<String, String> headers = new HashMap<>();
      for (int i = 1; i < headerLines.size(); i++) {
        String line = headerLines.get(i);
        int colon = line.indexOf(':');
        if (colon > 0) {
          headers.put(line.substring(0, colon).trim().toLowerCase(), line.substring(colon + 1).trim());
        }
      }
      if (headers.containsKey("origin")) {
        String origin = normalizeOrigin(headers.get("origin"));
        if (origin.isEmpty() || !allowedOrigins.contains(origin)) {
          sendHttpErrorAndClose(socket, "HTTP/1.1 403 Forbidden\r\nConnection: close\r\n\r\n");
          return;
        }
      }
      String key = headers.get("sec-websocket-key");
      String upgrade = headers.getOrDefault("upgrade", "");
      if (key == null || !upgrade.equalsIgnoreCase("websocket")) {
        sendHttpErrorAndClose(socket, "HTTP/1.1 400 Bad Request\r\nConnection: close\r\n\r\n");
        return;
      }
      if (feed.subscriberCount() >= MAX_SUBSCRIBERS) {
        // S-05: bound the unauthenticated read plane; reject before the upgrade.
        sendHttpErrorAndClose(socket, "HTTP/1.1 503 Service Unavailable\r\nConnection: close\r\n\r\n");
        return;
      }
      String accept = Base64.getEncoder().encodeToString(
          MessageDigest.getInstance("SHA-1").digest((key + WS_GUID).getBytes(StandardCharsets.UTF_8)));
      OutputStream out = socket.getOutputStream();
      String response = "HTTP/1.1 101 Switching Protocols\r\n"
          + "Upgrade: websocket\r\n"
          + "Connection: Upgrade\r\n"
          + "Sec-WebSocket-Accept: " + accept + "\r\n\r\n";
      out.write(response.getBytes(StandardCharsets.UTF_8));
      out.flush();
      socket.setSoTimeout(0);

      conn = new WsConnection(socket);
      feed.subscribe(conn); // sends STATUS_SNAPSHOT immediately
      final WsConnection c = conn;
      conn.readLoop(text -> {
        if (text.trim().equalsIgnoreCase("resync")) {
          c.sendText(Json.write(feed.snapshot()));
        }
      });
    } catch (Exception e) {
      LOG.debug("status connection ended: {}", e.toString());
    } finally {
      if (conn != null) {
        feed.unsubscribe(conn);
        conn.close();
      } else {
        try { socket.close(); } catch (IOException ignored) { }
      }
    }
  }

  private static void sendHttpErrorAndClose(Socket socket, String response) throws IOException {
    OutputStream out = socket.getOutputStream();
    out.write(response.getBytes(StandardCharsets.UTF_8));
    out.flush();
    try { socket.shutdownOutput(); } catch (IOException ignored) { }
    socket.close();
  }

  public void stop() {
    running = false;
    feed.closeAll();
    try {
      ServerSocket s = serverSocket;
      if (s != null) s.close();
    } catch (IOException ignored) {
      // shutting down
    }
  }
}
