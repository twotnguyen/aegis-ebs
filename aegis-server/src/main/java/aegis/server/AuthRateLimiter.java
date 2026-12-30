package aegis.server;

import java.net.InetAddress;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Per-source-IP token bucket for FAILED authentications (online password guessing defence,
 * OWASP ASVS V2.2). Successful logins cost nothing, so a fleet of devices behind one NAT/IP is
 * never throttled; a guesser gets {@code capacity} tries, then one try per refill interval.
 * Only sources with recent failures are kept, and the table is pruned at {@code maxTracked}.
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
  private final int maxTracked;
  private final Map<String, Bucket> buckets = new ConcurrentHashMap<>();
  private final Object evictLock = new Object();

  public AuthRateLimiter(int capacity, long refillMillisPerToken, LongSupplier nanoClock) {
    this(capacity, refillMillisPerToken, nanoClock, 10_000);
  }

  AuthRateLimiter(int capacity, long refillMillisPerToken, LongSupplier nanoClock, int maxTracked) {
    if (capacity < 1 || refillMillisPerToken < 1 || maxTracked < 1) {
      throw new IllegalArgumentException("capacity/refill/maxTracked >= 1");
    }
    this.capacity = capacity;
    this.refillNanos = refillMillisPerToken * 1_000_000L;
    this.nanoClock = nanoClock;
    this.maxTracked = maxTracked;
  }

  public static AuthRateLimiter defaults() {
    return new AuthRateLimiter(10, 3_000, System::nanoTime);
  }

  /** True when this source may attempt an authentication now. */
  public boolean allowed(InetAddress source) {
    String key = key(source);
    Bucket b = buckets.get(key);
    if (b == null) return true; // no recent failures: no state is kept
    synchronized (b) {
      refill(b);
      if (b.tokens >= capacity) buckets.remove(key, b); // fully recovered: forget it
      return b.tokens >= 1.0;
    }
  }

  /** Charge one token for a failed attempt. Strictly enforces {@code maxTracked} cap. */
  public void recordFailure(InetAddress source) {
    String k = key(source);
    if (buckets.size() >= maxTracked && !buckets.containsKey(k)) {
      synchronized (evictLock) {
        if (buckets.size() >= maxTracked && !buckets.containsKey(k)) {
          prune();
          while (buckets.size() >= maxTracked) {
            String victim = null;
            long oldestNanos = Long.MAX_VALUE;
            for (Map.Entry<String, Bucket> e : buckets.entrySet()) {
              Bucket b = e.getValue();
              long ts;
              synchronized (b) { ts = b.lastNanos; }
              if (ts < oldestNanos) {
                oldestNanos = ts;
                victim = e.getKey();
              }
            }
            if (victim == null) break;
            buckets.remove(victim);
          }
        }
      }
    }
    long now = nanoClock.getAsLong();
    Bucket b = buckets.computeIfAbsent(k, ignored -> new Bucket(capacity, now));
    synchronized (b) {
      refill(b);
      b.tokens = Math.max(0.0, b.tokens - 1.0);
    }
  }

  /** Seconds until the next attempt is allowed (0 when allowed). */
  public long retryAfterSeconds(InetAddress source) {
    Bucket b = buckets.get(key(source));
    if (b == null) return 0;
    synchronized (b) {
      refill(b);
      if (b.tokens >= 1.0) return 0;
      return Math.max(1, (long) Math.ceil((1.0 - b.tokens) * refillNanos / 1e9));
    }
  }

  int trackedSources() { return buckets.size(); }

  /** Drop sources that have refilled to capacity (they would be recreated full anyway). */
  private void prune() {
    buckets.entrySet().removeIf(e -> {
      Bucket b = e.getValue();
      synchronized (b) {
        refill(b);
        return b.tokens >= capacity;
      }
    });
  }

  private void refill(Bucket b) { // caller holds b's monitor
    long now = nanoClock.getAsLong();
    double add = (double) (now - b.lastNanos) / refillNanos;
    if (add > 0) {
      b.tokens = Math.min(capacity, b.tokens + add);
      b.lastNanos = now;
    }
  }

  private static String key(InetAddress source) {
    return source == null ? "unknown" : source.getHostAddress();
  }
}
