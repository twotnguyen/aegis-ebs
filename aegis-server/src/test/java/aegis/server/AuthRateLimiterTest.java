package aegis.server;

import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuthRateLimiterTest {

  private final AtomicLong now = new AtomicLong();
  private final AuthRateLimiter limiter = new AuthRateLimiter(3, 1000, now::get);

  @Test
  void failuresDrainTheBucketThenRefillOverTime() throws Exception {
    InetAddress a = InetAddress.getByName("10.0.0.1");
    for (int i = 0; i < 3; i++) {
      assertTrue(limiter.allowed(a));
      limiter.recordFailure(a);
    }
    assertFalse(limiter.allowed(a));
    assertEquals(1, limiter.retryAfterSeconds(a));
    now.addAndGet(1_000_000_000L); // one refill interval
    assertTrue(limiter.allowed(a));
    assertEquals(0, limiter.retryAfterSeconds(a));
  }

  @Test
  void sourcesAreIndependentAndRefillIsCapped() throws Exception {
    InetAddress a = InetAddress.getByName("10.0.0.1");
    InetAddress b = InetAddress.getByName("10.0.0.2");
    for (int i = 0; i < 3; i++) limiter.recordFailure(a);
    assertFalse(limiter.allowed(a));
    assertTrue(limiter.allowed(b), "another IP is unaffected");
    now.addAndGet(3_600_000_000_000L); // an hour later: back to capacity, not more
    for (int i = 0; i < 3; i++) limiter.recordFailure(a);
    assertFalse(limiter.allowed(a));
  }

  @Test
  void onlyFailingSourcesAreTrackedAndRecoveredOnesAreForgotten() throws Exception {
    InetAddress ok = InetAddress.getByName("10.0.0.7");
    InetAddress bad = InetAddress.getByName("10.0.0.8");
    assertTrue(limiter.allowed(ok));
    assertEquals(0, limiter.retryAfterSeconds(ok));
    assertEquals(0, limiter.trackedSources(), "successful logins keep no state");
    limiter.recordFailure(bad);
    assertEquals(1, limiter.trackedSources());
    now.addAndGet(1_000_000_000L); // refilled back to capacity
    assertTrue(limiter.allowed(bad));
    assertEquals(0, limiter.trackedSources(), "a fully recovered source is dropped");
  }

  @Test
  void trackedTableIsBoundedUnderManySourceAddresses() throws Exception {
    AuthRateLimiter small = new AuthRateLimiter(3, 1000, now::get, 4);
    for (int i = 0; i < 4; i++) small.recordFailure(InetAddress.getByName("10.1.0." + i));
    now.addAndGet(3_000_000_000L); // the first four have fully recovered but never came back
    for (int i = 0; i < 4; i++) small.recordFailure(InetAddress.getByName("10.2.0." + i));
    assertTrue(small.trackedSources() <= 4, "recovered sources are pruned when the cap is hit");
    small.recordFailure(InetAddress.getByName("10.2.0.0"));
    small.recordFailure(InetAddress.getByName("10.2.0.0"));
    assertFalse(small.allowed(InetAddress.getByName("10.2.0.0")), "an active guesser stays throttled");
  }
}
