package aegis.client;

import aegis.networklab.AlertHint;
import aegis.networklab.HintSigner;
import org.junit.jupiter.api.Test;

import java.security.PublicKey;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MulticastWakeupTest {

  private static final long NOW = 1_800_000_000_000L;
  private final HintSigner server = new HintSigner();
  private final Map<String, Long> known = new HashMap<>();
  private final AtomicInteger syncCalls = new AtomicInteger();
  private final AtomicBoolean online = new AtomicBoolean(true);
  private final List<AlertHint> observed = new ArrayList<>();
  private final AtomicReference<PublicKey> key = new AtomicReference<>(decode(server));
  private final MulticastWakeup wakeup = new MulticastWakeup(() -> known,
      () -> { syncCalls.incrementAndGet(); return online.get(); }, observed::add, key::get, () -> NOW);

  private static PublicKey decode(HintSigner s) {
    try {
      return HintSigner.decodePublicKey(s.publicKeyBase64());
    } catch (Exception e) {
      throw new AssertionError(e);
    }
  }

  private AlertHint hint(String id, long rev) {
    return server.sign(id, rev, "BLD", NOW);
  }

  @Test
  void unknownAlertTriggersOneSync() {
    wakeup.onHint(hint("A1", 1));
    assertEquals(1, syncCalls.get());
    assertEquals(1, wakeup.syncsTriggered());
    assertEquals(1, observed.size());
  }

  @Test
  void alreadyHeldRevisionDoesNotSync() {
    known.put("A1", 2L);
    wakeup.onHint(hint("A1", 2));
    wakeup.onHint(hint("A1", 1));
    assertEquals(0, syncCalls.get());
    assertEquals(2, wakeup.hintsReceived());
  }

  @Test
  void newerRevisionSyncs() {
    known.put("A1", 1L);
    wakeup.onHint(hint("A1", 2));
    assertEquals(1, syncCalls.get());
  }

  @Test
  void duplicateDatagramIsIgnored() {
    AlertHint h = hint("A1", 1);
    wakeup.onHint(h);
    wakeup.onHint(h);
    assertEquals(1, syncCalls.get());
    assertEquals(1, wakeup.hintsReceived());
  }

  @Test
  void offlineSyncFailureAllowsALaterRetry() {
    online.set(false);
    AlertHint h = hint("A1", 1);
    wakeup.onHint(h);
    online.set(true);
    wakeup.onHint(h);
    assertEquals(2, syncCalls.get());
    assertEquals(1, wakeup.syncsTriggered());
  }

  @Test
  void forgedUnsignedAndForeignKeyHintsNeverReachSync() {
    wakeup.onHint(new AlertHint("A1", 1, "BLD"));                       // unsigned (lab format)
    wakeup.onHint(new HintSigner().sign("A1", 1, "BLD", NOW));          // attacker's own key
    AlertHint real = hint("A1", 1);
    wakeup.onHint(new AlertHint("A9", 1, "BLD", NOW, real.signature())); // signature moved
    assertEquals(0, syncCalls.get());
    assertEquals(3, wakeup.hintsRejected());
    assertEquals(0, observed.size());
  }

  @Test
  void replayedOldHintIsRejected() {
    wakeup.onHint(server.sign("A1", 1, "BLD", NOW - HintSigner.MAX_SKEW_MILLIS - 1));
    assertEquals(0, syncCalls.get());
    assertEquals(1, wakeup.hintsRejected());
  }

  @Test
  void beforeAuthenticationHintsAreIgnoredNotCounted() {
    key.set(null);
    wakeup.onHint(hint("A1", 1));
    assertEquals(0, syncCalls.get());
    assertEquals(0, wakeup.hintsRejected());
  }

  @Test
  void outOfScopeFloorAndZoneHintsAreIgnoredWithoutSync() {
    MulticastWakeup scoped = new MulticastWakeup(() -> known,
        () -> { syncCalls.incrementAndGet(); return online.get(); }, observed::add, key::get, () -> NOW,
        () -> 5, () -> "F05-B");

    // Different floor -> skip SYNC_REQUEST
    scoped.onHint(server.sign("A-F7", 1, "BLD", NOW, 7, null));
    // Same floor, different zone -> skip SYNC_REQUEST
    scoped.onHint(server.sign("A-F5A", 1, "BLD", NOW, 5, "F05-A"));
    assertEquals(0, syncCalls.get());
    assertEquals(0, scoped.syncsTriggered());
    assertEquals(0, scoped.hintsReceived());
    assertEquals(0, scoped.hintsRejected());
    assertEquals(2, scoped.hintsIgnoredOutOfScope());
    assertEquals(0, observed.size());

    // Exact zone match -> SYNC
    scoped.onHint(server.sign("A-F5B", 1, "BLD", NOW, 5, "F05-B"));
    // Whole-floor match -> SYNC
    scoped.onHint(server.sign("A-F5ALL", 1, "BLD", NOW, 5, null));
    // Building-wide match -> SYNC
    scoped.onHint(server.sign("A-BLD", 1, "BLD", NOW, null, null));
    assertEquals(3, syncCalls.get());
    assertEquals(3, scoped.syncsTriggered());
    assertEquals(3, observed.size());
    assertEquals(2, scoped.hintsIgnoredOutOfScope());
  }

  @Test
  void unknownDeviceScopeFailsOpenForLifeSafetyAndForgedScopedHintStillRejected() {
    MulticastWakeup unknownLoc = new MulticastWakeup(() -> known,
        () -> { syncCalls.incrementAndGet(); return online.get(); }, observed::add, key::get, () -> NOW,
        () -> null, () -> null);

    unknownLoc.onHint(server.sign("A-F7", 1, "BLD", NOW, 7, "F07-A"));
    assertEquals(1, syncCalls.get());
    assertEquals(0, unknownLoc.hintsIgnoredOutOfScope());

    MulticastWakeup scoped = new MulticastWakeup(() -> known,
        () -> { syncCalls.incrementAndGet(); return online.get(); }, observed::add, key::get, () -> NOW,
        () -> 5, () -> "F05-B");
    AlertHint forged = new HintSigner().sign("A-FORGED", 1, "BLD", NOW, 7, "F07-A");
    scoped.onHint(forged);
    assertEquals(1, scoped.hintsRejected(), "forged hint must be rejected even if out of scope");
    assertEquals(0, scoped.hintsIgnoredOutOfScope());
  }
}
