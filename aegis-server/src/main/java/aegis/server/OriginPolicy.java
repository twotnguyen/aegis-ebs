package aegis.server;

import java.net.InetAddress;
import java.net.URI;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Shared Origin + Host allowlist and same-origin checker for {@link WebBridgeServer} (:9445)
 * and {@link StatusFeedServer} (:9444). Validates HTTP {@code Host} headers against configured
 * loopback/LAN hostnames to block DNS-rebinding attacks, enforces HTTPS on implicit same-host
 * origins when TLS is enabled, and rejects blank or foreign origins.
 */
final class OriginPolicy {

  private OriginPolicy() {}

  record HostPort(String host, int port) {}

  static String normalizeOrigin(String origin) {
    if (origin == null) return "";
    String s = origin.trim().toLowerCase(Locale.ROOT);
    while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
    return s;
  }

  /**
   * Builds the set of lowercased hostnames/IPs valid in the HTTP {@code Host} header for this
   * node (always loopback, plus explicit {@code allowedOrigins} hosts, {@code advertiseHost},
   * and local site-local LAN IPv4 addresses/hostname when {@code lanEnabled} is true).
   */
  static Set<String> buildAllowedHosts(boolean lanEnabled, Set<String> allowedOrigins,
                                       String advertiseHost) {
    Set<String> hosts = new LinkedHashSet<>();
    hosts.add("127.0.0.1");
    hosts.add("localhost");
    hosts.add("::1");
    hosts.add("[::1]");
    if (allowedOrigins != null) {
      for (String origin : allowedOrigins) {
        try {
          URI u = URI.create(origin);
          if (u.getHost() != null && !u.getHost().isBlank()) {
            hosts.add(u.getHost().toLowerCase(Locale.ROOT));
          }
        } catch (IllegalArgumentException ignored) {
          // ignore malformed origin entries
        }
      }
    }
    if (advertiseHost != null && !advertiseHost.isBlank()) {
      String adv = advertiseHost.trim().toLowerCase(Locale.ROOT);
      hosts.add(adv);
      if (adv.contains(":") && !adv.startsWith("[")) hosts.add("[" + adv + "]");
    }
    if (lanEnabled) {
      for (String ip : AegisServer.detectLanAddresses()) {
        hosts.add(ip.toLowerCase(Locale.ROOT));
      }
      try {
        String localName = InetAddress.getLocalHost().getHostName();
        if (localName != null && !localName.isBlank()) {
          hosts.add(localName.trim().toLowerCase(Locale.ROOT));
        }
      } catch (Exception ignored) {
        // best-effort local hostname
      }
    }
    return Set.copyOf(hosts);
  }

  /** Returns true if {@code rawHost} parses as a valid {@code host[:port]} matching {@code allowedHosts}. */
  static boolean isAllowedHost(String rawHost, Set<String> allowedHosts) {
    HostPort hp = parseHostHeader(rawHost);
    if (hp == null) return false;
    if (allowedHosts == null || allowedHosts.isEmpty()) return true;
    return allowedHosts.contains(hp.host().toLowerCase(Locale.ROOT));
  }

  /** Backward-compatible 4-arg overload (no host allowlist restriction, HTTP or HTTPS allowed). */
  static boolean isAllowed(String rawOrigin, String rawHost, Set<String> allowedOrigins,
                           int extraSameHostPort) {
    return isAllowed(rawOrigin, rawHost, allowedOrigins, extraSameHostPort, null, false);
  }

  /**
   * Returns true if {@code rawOrigin} is allowed for a request carrying {@code rawHost}.
   * Rejects DNS-rebound {@code Host} headers not in {@code allowedHosts} and rejects plaintext
   * {@code http://} implicit same-host origins when {@code requireHttps} is true.
   */
  static boolean isAllowed(String rawOrigin, String rawHost, Set<String> allowedOrigins,
                           int extraSameHostPort, Set<String> allowedHosts, boolean requireHttps) {
    String norm = normalizeOrigin(rawOrigin);
    if (norm.isEmpty()) return false;
    if (allowedHosts != null && rawHost != null && !rawHost.isBlank()
        && !isAllowedHost(rawHost, allowedHosts)) {
      return false;
    }
    if (allowedOrigins != null && allowedOrigins.contains(norm)) return true;
    if (rawHost == null || rawHost.isBlank()) return false;

    URI originUri;
    try {
      originUri = URI.create(norm);
    } catch (IllegalArgumentException e) {
      return false;
    }
    String scheme = originUri.getScheme();
    if (!"http".equals(scheme) && !"https".equals(scheme)) return false;
    if (requireHttps && !"https".equals(scheme)) return false;
    if (originUri.getRawUserInfo() != null
        || originUri.getRawQuery() != null
        || originUri.getRawFragment() != null) {
      return false;
    }
    String path = originUri.getRawPath();
    if (path != null && !path.isEmpty()) return false;
    String originHost = originUri.getHost();
    if (originHost == null || originHost.isBlank()) return false;
    int originPort = originUri.getPort();
    int effectiveOriginPort = originPort > 0 ? originPort : ("https".equals(scheme) ? 443 : 80);

    HostPort hp = parseHostHeader(rawHost);
    if (hp == null) return false;
    if (allowedHosts != null && !allowedHosts.contains(hp.host().toLowerCase(Locale.ROOT))) {
      return false;
    }
    if (!originHost.equalsIgnoreCase(hp.host())) return false;

    if (hp.port() > 0) {
      if (effectiveOriginPort == hp.port()) return true;
    } else if (effectiveOriginPort == 80 || effectiveOriginPort == 443) {
      return true;
    }
    return extraSameHostPort > 0 && effectiveOriginPort == extraSameHostPort;
  }

  static HostPort parseHostHeader(String rawHost) {
    if (rawHost == null) return null;
    String s = rawHost.trim();
    if (s.isEmpty() || s.indexOf('/') >= 0 || s.indexOf('@') >= 0 || s.indexOf(' ') >= 0) {
      return null;
    }
    if (s.startsWith("[")) {
      int close = s.indexOf(']');
      if (close <= 1) return null;
      String host = s.substring(0, close + 1);
      if (close == s.length() - 1) return new HostPort(host, -1);
      if (s.charAt(close + 1) != ':') return null;
      int port = parsePort(s.substring(close + 2));
      return port > 0 ? new HostPort(host, port) : null;
    }
    int colon = s.lastIndexOf(':');
    if (colon < 0) return new HostPort(s, -1);
    if (s.indexOf(':') != colon) return null; // unbracketed IPv6 invalid in Host header
    String host = s.substring(0, colon);
    if (host.isEmpty()) return null;
    int port = parsePort(s.substring(colon + 1));
    return port > 0 ? new HostPort(host, port) : null;
  }

  private static int parsePort(String raw) {
    if (raw == null || raw.isEmpty()) return -1;
    try {
      int p = Integer.parseInt(raw);
      return (p >= 1 && p <= 65535) ? p : -1;
    } catch (NumberFormatException e) {
      return -1;
    }
  }
}
