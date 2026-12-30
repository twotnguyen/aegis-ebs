package aegis.networklab;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InvalidClassException;
import java.io.ObjectInputFilter;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;

/**
 * Bài 6 (object serialization over TCP/TLS): a tiny alert-archive service. The server writes an
 * {@code ArrayList<AlertContent>} with {@link ObjectOutputStream}; the client reads it back with
 * {@link ObjectInputStream} guarded by an {@link ObjectInputFilter} allow-list, so a hostile
 * peer cannot make the client instantiate any other class (deserialization gadget defence).
 *
 * <p>Kept OUT of the production EBSP wire on purpose: the main protocol is length-prefixed JSON,
 * which never executes code paths chosen by the sender.
 */
public final class AlertArchive {

  private static final int MAX_CONCURRENT_TLS_CONNECTIONS = 16;
  private static final int TLS_CLIENT_SO_TIMEOUT_MS = 10_000;

  /** Only the archive's own types (plus String/Object needed by ArrayList), bounded size. */
  public static final ObjectInputFilter FILTER = ObjectInputFilter.Config.createFilter(
      "maxdepth=5;maxrefs=10000;maxbytes=1048576;maxarray=10000;"
          + "java.util.ArrayList;aegis.networklab.AlertContent;java.lang.String;java.lang.Object;!*");

  private AlertArchive() { }

  /** Serve one snapshot per loopback TCP connection until the socket is closed. Returns the bound socket. */
  public static ServerSocket serve(int port, Supplier<List<AlertContent>> snapshot) throws IOException {
    Objects.requireNonNull(snapshot, "snapshot");
    ServerSocket server = new ServerSocket();
    boolean ok = false;
    try {
      server.setReuseAddress(true);
      server.bind(new InetSocketAddress("127.0.0.1", port));
      ok = true;
    } finally {
      if (!ok) {
        try { server.close(); } catch (IOException ignore) { }
      }
    }
    Semaphore permits = new Semaphore(MAX_CONCURRENT_TLS_CONNECTIONS);
    Thread t = new Thread(() -> {
      while (!server.isClosed()) {
        Socket s;
        try {
          s = server.accept();
        } catch (IOException e) {
          if (server.isClosed()) return; // close() is how the accept loop stops
          continue;
        }
        if (!permits.tryAcquire()) {
          try { s.close(); } catch (IOException ignore) { }
          continue;
        }
        boolean handedOff = false;
        try {
          Thread.ofVirtual().name("alert-archive-tcp-conn").start(() -> {
            try (Socket conn = s) {
              conn.setSoTimeout(TLS_CLIENT_SO_TIMEOUT_MS);
              try (ObjectOutputStream out = new ObjectOutputStream(
                  new BufferedOutputStream(conn.getOutputStream()))) {
                List<AlertContent> items = snapshot.get();
                out.writeObject(items == null ? new ArrayList<>() : new ArrayList<>(items));
                out.flush();
              }
            } catch (IOException ignored) {
              // client closed or timed out
            } finally {
              permits.release();
            }
          });
          handedOff = true;
        } finally {
          if (!handedOff) {
            permits.release();
            try { s.close(); } catch (IOException ignore) { }
          }
        }
      }
    }, "alert-archive");
    t.setDaemon(true);
    t.start();
    return server;
  }

  /**
   * Serve one serialized snapshot per TLS connection until the socket is closed.
   * Binds {@code 127.0.0.1} when {@code loopbackOnly} is {@code true}, sets
   * {@code needClientAuth(false)}, and writes {@code ArrayList<AlertContent>} via
   * {@link ObjectOutputStream}.
   */
  public static SSLServerSocket serveTls(SSLContext sslContext, int port, boolean loopbackOnly,
                                         Supplier<List<AlertContent>> snapshot) throws IOException {
    return serveTls(sslContext, port, loopbackOnly, false, snapshot);
  }

  /**
   * Serve one serialized snapshot per TLS connection until the socket is closed.
   * Configures {@code needClientAuth} strictly BEFORE {@code bind()} and BEFORE starting the
   * accept loop so there is no startup TOCTOU mTLS bypass window.
   */
  public static SSLServerSocket serveTls(SSLContext sslContext, int port, boolean loopbackOnly,
                                         boolean needClientAuth,
                                         Supplier<List<AlertContent>> snapshot) throws IOException {
    Objects.requireNonNull(sslContext, "sslContext");
    Objects.requireNonNull(snapshot, "snapshot");
    SSLServerSocket server = (SSLServerSocket) sslContext.getServerSocketFactory().createServerSocket();
    boolean ok = false;
    try {
      server.setReuseAddress(true);
      server.setNeedClientAuth(needClientAuth);
      InetSocketAddress bindAddr = loopbackOnly
          ? new InetSocketAddress("127.0.0.1", port)
          : new InetSocketAddress(port);
      server.bind(bindAddr);
      ok = true;
    } finally {
      if (!ok) {
        try { server.close(); } catch (IOException ignore) { }
      }
    }
    Semaphore permits = new Semaphore(MAX_CONCURRENT_TLS_CONNECTIONS);
    Thread t = new Thread(() -> {
      while (!server.isClosed()) {
        SSLSocket s;
        try {
          s = (SSLSocket) server.accept();
        } catch (IOException e) {
          if (server.isClosed()) return; // close() is how the accept loop stops
          continue;
        }
        if (!permits.tryAcquire()) {
          try { s.close(); } catch (IOException ignore) { }
          continue;
        }
        boolean handedOff = false;
        try {
          Thread.ofVirtual().name("alert-archive-tls-conn").start(() -> {
            try (SSLSocket conn = s) {
              conn.setSoTimeout(TLS_CLIENT_SO_TIMEOUT_MS);
              conn.startHandshake();
              try (ObjectOutputStream out = new ObjectOutputStream(
                  new BufferedOutputStream(conn.getOutputStream()))) {
                List<AlertContent> items = snapshot.get();
                out.writeObject(items == null ? new ArrayList<>() : new ArrayList<>(items));
                out.flush();
              }
            } catch (IOException ignored) {
              // client closed, timed out, or failed TLS handshake
            } finally {
              permits.release();
            }
          });
          handedOff = true;
        } finally {
          if (!handedOff) {
            permits.release();
            try { s.close(); } catch (IOException ignore) { }
          }
        }
      }
    }, "alert-archive-tls");
    t.setDaemon(true);
    t.start();
    return server;
  }

  /** Fetch a snapshot over plain TCP; any class outside the allow-list fails with InvalidClassException. */
  public static List<AlertContent> fetch(String host, int port, int timeoutMs) throws IOException {
    try (Socket s = new Socket()) {
      s.connect(new InetSocketAddress(host, port), timeoutMs);
      s.setSoTimeout(timeoutMs);
      return readFilteredSnapshot(s.getInputStream());
    }
  }

  /**
   * Fetch a snapshot over TLS with HTTPS endpoint identification enabled (verifies both the
   * pinned/CA {@link SSLContext} trust store and certificate SAN/hostname). Enforces
   * {@link #FILTER} before {@link ObjectInputStream#readObject()}.
   */
  public static List<AlertContent> fetchTls(SSLContext sslContext, String host, int port, int timeoutMs)
      throws IOException {
    return fetchTls(sslContext, host, port, timeoutMs, true);
  }

  /**
   * Fetch a snapshot over TLS with configurable hostname verification (pass {@code verifyHostname=false}
   * only when trusting a pinned self-signed cert whose SAN does not list the dialled host).
   * Always enforces {@link #FILTER} before {@link ObjectInputStream#readObject()} and validates
   * every deserialized element is an {@link AlertContent}.
   */
  public static List<AlertContent> fetchTls(SSLContext sslContext, String host, int port, int timeoutMs,
                                            boolean verifyHostname) throws IOException {
    Objects.requireNonNull(sslContext, "sslContext");
    Objects.requireNonNull(host, "host");
    try (SSLSocket s = (SSLSocket) sslContext.getSocketFactory().createSocket()) {
      s.connect(new InetSocketAddress(host, port), timeoutMs);
      s.setSoTimeout(timeoutMs);
      SSLParameters params = s.getSSLParameters();
      params.setEndpointIdentificationAlgorithm(verifyHostname ? "HTTPS" : null);
      s.setSSLParameters(params);
      s.startHandshake();
      return readFilteredSnapshot(s.getInputStream());
    }
  }

  @SuppressWarnings("unchecked")
  private static List<AlertContent> readFilteredSnapshot(InputStream rawIn) throws IOException {
    try (ObjectInputStream in = new ObjectInputStream(new BufferedInputStream(rawIn))) {
      in.setObjectInputFilter(FILTER);
      Object o = in.readObject();
      if (!(o instanceof ArrayList<?> list)) {
        throw new InvalidClassException("not an archive list");
      }
      for (Object e : list) {
        if (!(e instanceof AlertContent)) {
          throw new InvalidClassException("unexpected element");
        }
      }
      return (List<AlertContent>) list;
    } catch (ClassNotFoundException e) {
      throw new InvalidClassException(e.getMessage());
    }
  }
}
