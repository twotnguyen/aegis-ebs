package aegis.client;

import aegis.networklab.AlertHint;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MulticastWakeupTest {

  private final Map<String, Long> known = new HashMap<>();
  private final AtomicInteger syncCalls = new AtomicInteger();
  private final AtomicBoolean online = new AtomicBoolean(true);
  private final List<AlertHint> observed = new ArrayList<>();
  private final MulticastWakeup wakeup = new MulticastWakeup(() -> known,
      () -> { syncCalls.incrementAndGet(); return online.get(); }, observed::add);

  @Test
  void unknownAlertTriggersOneSync() {
    wakeup.onHint(new AlertHint("A1", 1, "BLD"));
    assertEquals(1, syncCalls.get());
    assertEquals(1, wakeup.syncsTriggered());
    assertEquals(1, observed.size());
  }

  @Test
  void alreadyHeldRevisionDoesNotSync() {
    known.put("A1", 2L);
    wakeup.onHint(new AlertHint("A1", 2, "BLD"));
    wakeup.onHint(new AlertHint("A1", 1, "BLD"));
    assertEquals(0, syncCalls.get());
    assertEquals(2, wakeup.hintsReceived());
  }

  @Test
  void newerRevisionSyncs() {
    known.put("A1", 1L);
    wakeup.onHint(new AlertHint("A1", 2, "BLD"));
    assertEquals(1, syncCalls.get());
  }

  @Test
  void duplicateDatagramIsIgnored() {
    AlertHint h = new AlertHint("A1", 1, "BLD");
    wakeup.onHint(h);
    wakeup.onHint(h);
    assertEquals(1, syncCalls.get());
    assertEquals(1, wakeup.hintsReceived());
  }

  @Test
  void offlineSyncFailureAllowsALaterRetry() {
    online.set(false);
    AlertHint h = new AlertHint("A1", 1, "BLD");
    wakeup.onHint(h);
    online.set(true);
    wakeup.onHint(h);
    assertEquals(2, syncCalls.get());
    assertEquals(1, wakeup.syncsTriggered());
  }
}
