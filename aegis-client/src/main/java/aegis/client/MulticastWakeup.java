package aegis.client;

import aegis.networklab.AlertHint;
import aegis.networklab.HintListener;
import aegis.networklab.HintSigner;

import java.security.PublicKey;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Multicast wake-up (Bài 8) on the client's main path. A hint carries no content: if it names a
 * revision this device does not hold yet, the client asks the server for it over authenticated
 * TLS (SYNC_REQUEST). Hints must carry a valid Ed25519 signature by the key received in
 * AUTH_RESULT, so a forged or replayed datagram is dropped before it costs even a SYNC; the TLS
 * push + ACK/retry path still delivers when UDP is blocked.
 */
public final class MulticastWakeup implements HintListener {

  private final Supplier<Map<String, Long>> knownRevisions;
  private final BooleanSupplier requestSync;
  private final Consumer<AlertHint> observer;
  private final Supplier<PublicKey> hintKey;
  private final LongSupplier clockMillis;
  private final Supplier<Integer> deviceFloor;
  private final Supplier<String> deviceZone;
  private final AtomicLong rejected = new AtomicLong();
  private final AtomicLong ignoredOutOfScope = new AtomicLong();
  private final Set<String> seen = ConcurrentHashMap.newKeySet();
  private final AtomicLong hints = new AtomicLong();
  private final AtomicLong syncs = new AtomicLong();

  public MulticastWakeup(Supplier<Map<String, Long>> knownRevisions, BooleanSupplier requestSync,
                         Consumer<AlertHint> observer, Supplier<PublicKey> hintKey,
                         LongSupplier clockMillis) {
    this(knownRevisions, requestSync, observer, hintKey, clockMillis, () -> null, () -> null);
  }

  public MulticastWakeup(Supplier<Map<String, Long>> knownRevisions, BooleanSupplier requestSync,
                         Consumer<AlertHint> observer, Supplier<PublicKey> hintKey,
                         LongSupplier clockMillis,
                         Supplier<Integer> deviceFloor, Supplier<String> deviceZone) {
    this.knownRevisions = Objects.requireNonNull(knownRevisions);
    this.requestSync = Objects.requireNonNull(requestSync);
    this.observer = Objects.requireNonNull(observer);
    this.hintKey = Objects.requireNonNull(hintKey);
    this.clockMillis = Objects.requireNonNull(clockMillis);
    this.deviceFloor = Objects.requireNonNull(deviceFloor);
    this.deviceZone = Objects.requireNonNull(deviceZone);
  }

  @Override
  public void onHint(AlertHint hint) {
    if (hint == null || hint.alertId() == null) return;
    PublicKey key = hintKey.get();
    if (key == null) return; // not authenticated yet: the reconnect SYNC covers this alert
    if (!HintSigner.verify(hint, key, clockMillis.getAsLong())) {
      rejected.incrementAndGet(); // forged, tampered, unsigned or replayed
      return;
    }
    if (!hint.matchesScope(deviceFloor.get(), deviceZone.get())) {
      ignoredOutOfScope.incrementAndGet(); // different floor/zone: skip SYNC_REQUEST
      return;
    }
    if (!seen.add(hint.alertId() + "#" + hint.revision())) return; // UDP duplicate
    hints.incrementAndGet();
    observer.accept(hint);
    Long known = knownRevisions.get().get(hint.alertId());
    if (known != null && known >= hint.revision()) return; // TLS push already won the race
    if (requestSync.getAsBoolean()) {
      syncs.incrementAndGet();
    } else {
      seen.remove(hint.alertId() + "#" + hint.revision()); // offline: reconnect SYNC covers it, allow retry
    }
  }

  public long hintsReceived() { return hints.get(); }
  public long syncsTriggered() { return syncs.get(); }
  public long hintsRejected() { return rejected.get(); }
  public long hintsIgnoredOutOfScope() { return ignoredOutOfScope.get(); }
}
