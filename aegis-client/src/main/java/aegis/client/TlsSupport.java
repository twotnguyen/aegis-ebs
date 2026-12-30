package aegis.client;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.SecureRandom;
import javax.net.ssl.KeyManager;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;

/** TLS helpers: client SSLContext (server-auth TLS or optional mTLS) and server SSLContext. */
public final class TlsSupport {

  private TlsSupport() {}

  /** SSLContext trusting exactly the certificates in the given truststore (no client cert). */
  public static SSLContext clientContext(Path truststore, String password) throws IOException {
    return clientContext(truststore, password, null, null);
  }

  /**
   * SSLContext trusting the given truststore and, when {@code clientKeystore != null},
   * presenting the client certificate chain for Mutual TLS (mTLS).
   */
  public static SSLContext clientContext(Path truststore, String trustPass,
                                         Path clientKeystore, String clientKeyPass) throws IOException {
    TrustManager[] trustManagers = loadTrustManagers(truststore, trustPass);
    KeyManager[] keyManagers = clientKeystore == null
        ? null : loadKeyManagers(clientKeystore, clientKeyPass);
    try {
      SSLContext ctx = SSLContext.getInstance("TLS");
      ctx.init(keyManagers, trustManagers, new SecureRandom());
      return ctx;
    } catch (Exception ex) {
      throw new IOException("cannot initialize client SSLContext", ex);
    }
  }

  /** SSLContext presenting the given keystore (used by test fixture servers). */
  public static SSLContext serverContext(Path keystore, String password) throws IOException {
    return serverContext(keystore, password, null, null);
  }

  /**
   * SSLContext presenting the given server keystore and, when {@code truststore != null},
   * verifying client certificates against that truststore (mTLS).
   */
  public static SSLContext serverContext(Path keystore, String keyPass,
                                         Path truststore, String trustPass) throws IOException {
    KeyManager[] keyManagers = loadKeyManagers(keystore, keyPass);
    TrustManager[] trustManagers = truststore == null
        ? null : loadTrustManagers(truststore, trustPass);
    try {
      SSLContext ctx = SSLContext.getInstance("TLS");
      ctx.init(keyManagers, trustManagers, new SecureRandom());
      return ctx;
    } catch (Exception ex) {
      throw new IOException("cannot initialize server SSLContext", ex);
    }
  }

  /**
   * Connects an {@link SSLSocket} with strict HTTPS endpoint identification (hostname / IP SAN
   * verification against the peer certificate) enabled prior to the TLS handshake.
   */
  public static SSLSocket createVerifiedSocket(SSLContext ctx, String host, int port) throws IOException {
    return createVerifiedSocket(ctx, host, port, 0);
  }

  /**
   * Connects an {@link SSLSocket} with strict HTTPS endpoint identification (hostname / IP SAN
   * verification) and optional connect timeout in milliseconds ({@code 0} = OS default).
   */
  public static SSLSocket createVerifiedSocket(SSLContext ctx, String host, int port, int connectTimeoutMs)
      throws IOException {
    if (ctx == null) throw new IOException("SSLContext is null");
    SSLSocket socket = (SSLSocket) ctx.getSocketFactory().createSocket();
    boolean ok = false;
    try {
      InetSocketAddress target = new InetSocketAddress(host, port);
      if (connectTimeoutMs > 0) {
        socket.connect(target, connectTimeoutMs);
      } else {
        socket.connect(target);
      }
      SSLParameters params = socket.getSSLParameters();
      params.setEndpointIdentificationAlgorithm("HTTPS");
      socket.setSSLParameters(params);
      ok = true;
      return socket;
    } finally {
      if (!ok) {
        try { socket.close(); } catch (IOException ignored) { }
      }
    }
  }

  /**
   * Verifies that the peer X.509 leaf certificate's unique Subject CN equals {@code expectedServerId}.
   * Must be invoked after the TLS handshake completes (e.g. after reading {@code SERVER_HELLO}).
   */
  public static void verifyPeerCommonName(SSLSocket socket, String expectedServerId) throws IOException {
    if (expectedServerId == null || expectedServerId.isBlank()) return;
    if (socket == null) throw new IOException("SSLSocket is null");
    java.security.cert.Certificate[] chain = socket.getSession().getPeerCertificates();
    if (chain.length == 0 || !(chain[0] instanceof java.security.cert.X509Certificate leaf)) {
      throw new IOException("peer did not present an X.509 certificate");
    }
    String cn;
    try {
      cn = aegis.networklab.CertIdentity.commonName(leaf);
    } catch (IllegalArgumentException ex) {
      throw new IOException("invalid peer certificate CN: " + ex.getMessage(), ex);
    }
    if (cn == null || !expectedServerId.equals(cn)) {
      throw new IOException("peer certificate CN " + cn + " != expected serverId " + expectedServerId);
    }
  }

  private static TrustManager[] loadTrustManagers(Path truststore, String password) throws IOException {
    if (truststore == null) throw new IOException("truststore path is null");
    try {
      KeyStore ts = KeyStore.getInstance(storeType(truststore));
      try (InputStream in = Files.newInputStream(truststore)) {
        ts.load(in, password == null ? null : password.toCharArray());
      }
      TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
      tmf.init(ts);
      return tmf.getTrustManagers();
    } catch (IOException ex) {
      throw ex;
    } catch (Exception ex) {
      throw new IOException("cannot load truststore " + truststore, ex);
    }
  }

  private static KeyManager[] loadKeyManagers(Path keystore, String password) throws IOException {
    if (keystore == null) throw new IOException("keystore path is null");
    try {
      KeyStore ks = KeyStore.getInstance(storeType(keystore));
      try (InputStream in = Files.newInputStream(keystore)) {
        ks.load(in, password == null ? null : password.toCharArray());
      }
      KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
      kmf.init(ks, password == null ? null : password.toCharArray());
      return kmf.getKeyManagers();
    } catch (IOException ex) {
      throw ex;
    } catch (Exception ex) {
      throw new IOException("cannot load keystore " + keystore, ex);
    }
  }

  private static String storeType(Path p) {
    String name = p.getFileName().toString().toLowerCase();
    return (name.endsWith(".jks") || name.endsWith(".keystore")) ? "JKS" : "PKCS12";
  }
}
