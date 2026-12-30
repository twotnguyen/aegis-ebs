package aegis.networklab;

import java.security.PublicKey;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * The secure subscriber pattern: joinGroup → receive advisory ALERT_HINT → verify Ed25519
 * signature (when configured) → fetch authoritative content over the verified TLS session →
 * deliver ONLY TLS-verified content to the sink.
 * Hints are triggers, never content: stale/duplicate revisions (≤ last VERIFIED revision) are
 * ignored without a fetch, and unfulfilled higher-revision hints only coalesce for a short
 * cooldown so a spoofed future revision can never permanently suppress a genuine update.
 */
public final class VerifiedAlertSubscriber implements HintListener {

  public static final long DEFAULT_FETCH_COOLDOWN_MS = 200L;
  public static final int DEFAULT_MAX_TRACKED_ALERTS = 4096;

  public record VerifiedDelivery(AlertContent alert, AlertHint triggeringHint) {}

  private record AttemptedHint(long revision, long atMillis) {}

  private final LabTlsClient client;
  private final Consumer<VerifiedDelivery> sink;
  private final BiConsumer<AlertHint, Exception> failureHook;
  private final PublicKey hintPublicKey;
  private final LongSupplier clockMillis;
  private final long fetchCooldownMillis;
  private final Map<String, Long> lastVerifiedRevision;
  private final Map<String, AttemptedHint> lastAttemptedHint;
  private final AtomicLong hintsReceived = new AtomicLong();
  private final AtomicLong hintsRejected = new AtomicLong();
  private final AtomicLong fetchesIssued = new AtomicLong();
  private final AtomicLong verifiedDelivered = new AtomicLong();
  private final AtomicLong staleIgnored = new AtomicLong();
  private final AtomicLong fetchMisses = new AtomicLong();
  private final AtomicLong fetchFailures = new AtomicLong();

  public VerifiedAlertSubscriber(LabTlsClient client, Consumer<VerifiedDelivery> sink) {
    this(client, sink, (h, ex) -> { }, null, System::currentTimeMillis,
        DEFAULT_FETCH_COOLDOWN_MS, DEFAULT_MAX_TRACKED_ALERTS);
  }

  public VerifiedAlertSubscriber(LabTlsClient client, Consumer<VerifiedDelivery> sink,
                                 BiConsumer<AlertHint, Exception> failureHook) {
    this(client, sink, failureHook, null, System::currentTimeMillis,
        DEFAULT_FETCH_COOLDOWN_MS, DEFAULT_MAX_TRACKED_ALERTS);
  }

  /** Signed mode: requires valid Ed25519 signature by {@code hintPublicKey} before any TLS fetch. */
  public VerifiedAlertSubscriber(LabTlsClient client, Consumer<VerifiedDelivery> sink,
                                 BiConsumer<AlertHint, Exception> failureHook,
                                 PublicKey hintPublicKey) {
    this(client, sink, failureHook, Objects.requireNonNull(hintPublicKey, "hintPublicKey"),
        System::currentTimeMillis, DEFAULT_FETCH_COOLDOWN_MS, DEFAULT_MAX_TRACKED_ALERTS);
  }

  public VerifiedAlertSubscriber(LabTlsClient client, Consumer<VerifiedDelivery> sink,
                                 BiConsumer<AlertHint, Exception> failureHook,
                                 PublicKey hintPublicKey, LongSupplier clockMillis,
                                 long fetchCooldownMillis, int maxTrackedAlerts) {
    if (fetchCooldownMillis < 0) throw new IllegalArgumentException("fetchCooldownMillis must be >= 0");
    if (maxTrackedAlerts < 1) throw new IllegalArgumentException("maxTrackedAlerts must be >= 1");
    this.client = Objects.requireNonNull(client, "client");
    this.sink = Objects.requireNonNull(sink, "sink");
    this.failureHook = failureHook != null ? failureHook : (h, ex) -> { };
    this.hintPublicKey = hintPublicKey;
    this.clockMillis = clockMillis != null ? clockMillis : System::currentTimeMillis;
    this.fetchCooldownMillis = fetchCooldownMillis;
    this.lastVerifiedRevision = lruMap(maxTrackedAlerts);
    this.lastAttemptedHint = lruMap(maxTrackedAlerts);
  }

  private static <V> Map<String, V> lruMap(int maxSize) {
    return new LinkedHashMap<>(Math.min(64, maxSize), 0.75f, true) {
      @Override protected boolean removeEldestEntry(Map.Entry<String, V> eldest) {
        return size() > maxSize;
      }
    };
  }

  @Override
  public void onHint(AlertHint hint) {
    if (hint == null || hint.alertId() == null) return;
    hintsReceived.incrementAndGet();
    long nowMs = clockMillis.getAsLong();
    if (hintPublicKey != null && !HintSigner.verify(hint, hintPublicKey, nowMs)) {
      hintsRejected.incrementAndGet();
      return;
    }
    synchronized (this) { // one TLS socket; serialize fetch + revision-guard updates
      Long lastVerified = lastVerifiedRevision.get(hint.alertId());
      if (lastVerified != null && hint.revision() <= lastVerified) {
        staleIgnored.incrementAndGet();
        return;
      }
      AttemptedHint prev = lastAttemptedHint.get(hint.alertId());
      if (prev != null && prev.revision() == hint.revision()
          && (nowMs - prev.atMillis()) < fetchCooldownMillis) {
        staleIgnored.incrementAndGet();
        return;
      }
      fetchesIssued.incrementAndGet();
      lastAttemptedHint.put(hint.alertId(), new AttemptedHint(hint.revision(), nowMs));
      Optional<AlertContent> fetched;
      try {
        fetched = client.fetchAlert(hint.alertId());
      } catch (Exception ex) {
        fetchFailures.incrementAndGet();
        lastAttemptedHint.remove(hint.alertId()); // allow retry after failure
        failureHook.accept(hint, ex);
        return;
      }
      if (fetched.isEmpty()) {
        fetchMisses.incrementAndGet();
        lastAttemptedHint.remove(hint.alertId()); // alert may appear later
        return;
      }
      AlertContent content = fetched.get();
      if (content.revision() >= hint.revision()) {
        lastAttemptedHint.remove(hint.alertId()); // covered by lastVerifiedRevision below
      }
      Long curVerified = lastVerifiedRevision.get(hint.alertId());
      if (curVerified != null && content.revision() <= curVerified) {
        staleIgnored.incrementAndGet(); // authoritative content not newer than what we displayed
        return;
      }
      lastVerifiedRevision.put(hint.alertId(), content.revision());
      verifiedDelivered.incrementAndGet();
      sink.accept(new VerifiedDelivery(content, hint));
    }
  }

  public long hintsReceived() { return hintsReceived.get(); }
  public long hintsRejected() { return hintsRejected.get(); }
  public long fetchesIssued() { return fetchesIssued.get(); }
  public long verifiedDelivered() { return verifiedDelivered.get(); }
  public long staleIgnored() { return staleIgnored.get(); }
  public long fetchMisses() { return fetchMisses.get(); }
  public long fetchFailures() { return fetchFailures.get(); }
  synchronized int trackedAlertCount() {
    return Math.max(lastVerifiedRevision.size(), lastAttemptedHint.size());
  }
}
