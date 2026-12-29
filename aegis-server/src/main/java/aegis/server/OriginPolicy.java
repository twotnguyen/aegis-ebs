package aegis.server;

import java.net.URI;
import java.util.Locale;
import java.util.Set;

/**
 * Shared Origin allowlist + same-origin checker for {@link WebBridgeServer} (:9445)
 * and {@link StatusFeedServer} (:9444). Allows explicitly configured origins, exact
 * same-origin requests matching the HTTP {@code Host} header, and (when configured on
 * {@code StatusFeedServer}) the sibling {@code WebBridgeServer} port on the same host.
 * Strictly rejects empty/blank {@code Origin:} headers and foreign origins.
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
   * Returns true if {@code rawOrigin} is allowed for a request carrying {@code rawHost}.
   *
   * @param rawOrigin       value of the HTTP {@code Origin} header (present on the request)
   * @param rawHost         value of the HTTP {@code Host} header (may be null)
   * @param allowedOrigins  normalized allowlist from {@code --bridge-origins}
   * @param extraSameHostPort optional additional port allowed on the exact same host as
   *                          {@code rawHost} (e.g. WebBridgeServer port for WS {@code /device});
   *                          {@code <= 0} disables
   */
  static boolean isAllowed(String rawOrigin, String rawHost, Set<String> allowedOrigins,
                           int extraSameHostPort) {
    String norm = normalizeOrigin(rawOrigin);
    if (norm.isEmpty()) return false;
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
