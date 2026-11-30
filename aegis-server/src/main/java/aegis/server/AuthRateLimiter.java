package aegis.server;

import java.net.InetAddress;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Per-source-IP token bucket for FAILED authentications (online password guessing defence,
 * OWASP ASVS V2.2). Successful logins cost nothing, so a fleet of devices behind one NAT/IP is
 * never throttled; a guesser gets {@code capacity} tries, then one try per refill interval.
 */
public final class AuthRateLimiter {

  private static final class Bucket {
    double tokens;
    long lastNanos;
    Bucket(double tokens, long now) { this.tokens = tokens; this.lastNanos = now; }
  }

  private final int capacity;
  private final long refillNanos;
  private final LongSupplier nanoClock;
  private final Map<String, Bucket> buckets = new ConcurrentHashMap<>();

  public AuthRateLimiter(int capacity, long refillMillisPerToken, LongSupplier nanoClock) {
    if (capacity < 1 || refillMillisPerToken < 1) throw new IllegalArgumentException("capacity/refill >= 1");
    this.capacity = capacity;
    this.refillNanos = refillMillisPerToken * 1_000_000L;
    this.nanoClock = nanoClock;
  }

  public static AuthRateLimiter defaults() {
    return new AuthRateLimiter(10, 3_000, System::nanoTime);
  }

  /** True when this source may attempt an authentication now. */
  public boolean allowed(InetAddress source) {
    Bucket b = refill(key(source));
    synchronized (b) {
      return b.tokens >= 1.0;
    }
  }

  /** Charge one token for a failed attempt. */
  public void recordFailure(InetAddress source) {
    Bucket b = refill(key(source));
    synchronized (b) {
      b.tokens = Math.max(0.0, b.tokens - 1.0);
    }
  }

  /** Seconds until the next attempt is allowed (0 when allowed). */
  public long retryAfterSeconds(InetAddress source) {
    Bucket b = refill(key(source));
    synchronized (b) {
      if (b.tokens >= 1.0) return 0;
      return Math.max(1, (long) Math.ceil((1.0 - b.tokens) * refillNanos / 1e9));
    }
  }

  private Bucket refill(String key) {
    long now = nanoClock.getAsLong();
    Bucket b = buckets.computeIfAbsent(key, k -> new Bucket(capacity, now));
    synchronized (b) {
      double add = (double) (now - b.lastNanos) / refillNanos;
      if (add > 0) {
        b.tokens = Math.min(capacity, b.tokens + add);
        b.lastNanos = now;
      }
    }
    return b;
  }

  private static String key(InetAddress source) {
    return source == null ? "unknown" : source.getHostAddress();
  }
}
