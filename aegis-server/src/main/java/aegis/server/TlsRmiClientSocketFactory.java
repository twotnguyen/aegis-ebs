package aegis.server;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import java.io.IOException;
import java.io.Serializable;
import java.net.Socket;
import java.rmi.server.RMIClientSocketFactory;
import java.security.NoSuchAlgorithmException;

/**
 * Serializable TLS {@link RMIClientSocketFactory} for hardened loopback RMI (Bài 9).
 *
 * <p>Carries zero secrets on the wire: the client JVM configures its pinned truststore
 * {@link SSLContext} locally via {@link #setClientContext(SSLContext)} (or thread-local
 * {@link #setThreadClientContext(SSLContext)}). Equality is class-based so Registry and
 * exported remote objects share a single listening TLS port.
 */
public final class TlsRmiClientSocketFactory implements RMIClientSocketFactory, Serializable {
  private static final long serialVersionUID = 1L;
  private static final int SOCKET_TIMEOUT_MS = 15_000;

  private static volatile SSLContext defaultClientContext;
  private static final ThreadLocal<SSLContext> THREAD_CONTEXT = new ThreadLocal<>();

  public static void setClientContext(SSLContext ctx) {
    defaultClientContext = ctx;
  }

  public static SSLContext clientContext() {
    SSLContext tl = THREAD_CONTEXT.get();
    return tl != null ? tl : defaultClientContext;
  }

  static void setThreadClientContext(SSLContext ctx) {
    if (ctx == null) THREAD_CONTEXT.remove();
    else THREAD_CONTEXT.set(ctx);
  }

  @Override
  public Socket createSocket(String host, int port) throws IOException {
    SSLContext ctx = clientContext();
    if (ctx == null) {
      try {
        ctx = SSLContext.getDefault();
      } catch (NoSuchAlgorithmException e) {
        throw new IOException("TLS SSLContext unavailable", e);
      }
    }
    SSLSocket socket = (SSLSocket) ctx.getSocketFactory().createSocket(host, port);
    boolean ok = false;
    try {
      socket.setTcpNoDelay(true);
      socket.setSoTimeout(SOCKET_TIMEOUT_MS);
      SSLParameters params = socket.getSSLParameters();
      params.setEndpointIdentificationAlgorithm("HTTPS");
      socket.setSSLParameters(params);
      socket.startHandshake();
      ok = true;
      return socket;
    } finally {
      if (!ok) {
        try { socket.close(); } catch (IOException ignored) { }
      }
    }
  }

  @Override
  public boolean equals(Object o) {
    return o instanceof TlsRmiClientSocketFactory;
  }

  @Override
  public int hashCode() {
    return TlsRmiClientSocketFactory.class.hashCode();
  }
}
