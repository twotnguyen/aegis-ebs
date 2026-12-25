package aegis.client;

import aegis.networklab.DiscoveryClient;
import aegis.networklab.DiscoveryRejectedException;

import javax.net.ssl.SSLContext;
import java.io.IOException;
import java.util.Objects;

/**
 * Production bridge to {@link DiscoveryClient#discoverTrusted(SSLContext)} (SIMULATION/TRAINING).
 *
 * <p>Enforces the full two-stage trust model for {@code "auto"} discovery:
 * UDP {@code DISCOVER_EBS} -> pinned TLS handshake (CA truststore + HTTPS SAN verification) ->
 * certificate {@code CN == serverId} -> EBSP {@code HELLO{nonce}} / {@code SERVER_HELLO{nonce, serverId}}.
 * Any certificate, SAN, CN, or nonce failure raises {@link DiscoveryRejectedException} and is never
 * silently bypassed.
 */
public final class TrustedDiscovery {

  public static final String DEFAULT_BROADCAST_HOST = "255.255.255.255";
  public static final int DEFAULT_DISCOVERY_PORT = 9999;
  public static final int DEFAULT_TIMEOUT_MS = 2500;

  /** Injectable trusted-discovery resolver for production clients and headless unit tests. */
  @FunctionalInterface
  public interface EndpointResolver {
    DiscoveryClient.TrustedServer resolve(SSLContext sslContext)
        throws IOException, DiscoveryRejectedException;
  }

  private TrustedDiscovery() {}

  /** Standard LAN broadcast trusted discovery on the given UDP port. */
  public static EndpointResolver broadcast(int discoveryPort, int timeoutMs) {
    return unicastOrBroadcast(DEFAULT_BROADCAST_HOST, discoveryPort, timeoutMs, null);
  }

  /** Targeted or broadcast trusted discovery (tests target 127.0.0.1 on an ephemeral UDP port). */
  public static EndpointResolver unicastOrBroadcast(
      String discoveryHost, int discoveryPort, int timeoutMs, String expectedServerId) {
    DiscoveryClient.Config cfg = new DiscoveryClient.Config(
        discoveryHost, discoveryPort, timeoutMs, expectedServerId);
    return sslContext -> discover(cfg, sslContext);
  }

  /** Executes full two-stage trusted discovery against the given {@link DiscoveryClient.Config}. */
  public static DiscoveryClient.TrustedServer discover(
      DiscoveryClient.Config cfg, SSLContext sslContext)
      throws IOException, DiscoveryRejectedException {
    Objects.requireNonNull(cfg, "cfg");
    Objects.requireNonNull(sslContext, "sslContext");
    return new DiscoveryClient(cfg).discoverTrusted(sslContext);
  }

  /**
   * Returns {@code true} ONLY when UDP discovery timed out with zero replies (e.g., single-host dev
   * where UDP broadcast is unavailable). Returns {@code false} for EVERY trust or TLS violation
   * (untrusted cert, SAN mismatch, wrong CN, nonce mismatch, bad SERVER_HELLO, or TLS connect failure)
   * so security rejections are never downgraded to a fallback.
   */
  public static boolean isTimeoutWithoutReply(DiscoveryRejectedException ex) {
    if (ex == null || ex.getCause() != null) return false;
    String msg = ex.getMessage();
    return msg != null && msg.startsWith("no DISCOVER_EBS reply within ");
  }
}
