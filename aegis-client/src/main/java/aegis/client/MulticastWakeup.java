package aegis.client;

import aegis.networklab.AlertHint;
import aegis.networklab.HintListener;

import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Multicast wake-up (Bài 8) on the client's main path. A hint is an UNTRUSTED trigger with no
 * content: if it names a revision this device does not hold yet, the client asks the server for
 * it over authenticated TLS (SYNC_REQUEST). A forged hint therefore costs one harmless SYNC and
 * can never display anything; the TLS push + ACK/retry path still delivers when UDP is blocked.
 */
public final class MulticastWakeup implements HintListener {

  private final Supplier<Map<String, Long>> knownRevisions;
  private final BooleanSupplier requestSync;
  private final Consumer<AlertHint> observer;
  private final Set<String> seen = ConcurrentHashMap.newKeySet();
  private final AtomicLong hints = new AtomicLong();
  private final AtomicLong syncs = new AtomicLong();

  public MulticastWakeup(Supplier<Map<String, Long>> knownRevisions, BooleanSupplier requestSync,
                         Consumer<AlertHint> observer) {
    this.knownRevisions = Objects.requireNonNull(knownRevisions);
    this.requestSync = Objects.requireNonNull(requestSync);
    this.observer = Objects.requireNonNull(observer);
  }

  @Override
  public void onHint(AlertHint hint) {
    if (hint == null || hint.alertId() == null) return;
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
}
