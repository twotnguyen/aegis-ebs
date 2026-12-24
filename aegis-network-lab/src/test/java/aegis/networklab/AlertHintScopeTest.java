package aegis.networklab;

import org.junit.jupiter.api.Test;

import java.security.PublicKey;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * TDD unit + transport tests for scoped AlertHint (floorNumber / zoneCode) preventing
 * building-wide SYNC_REQUEST thundering herd while preserving 100% backward compatibility.
 */
class AlertHintScopeTest {

  @Test
  void backwardCompatibleConstructorsDefaultScopeToNull() {
    AlertHint unsigned = new AlertHint("A-1", 1, "S-1");
    assertNull(unsigned.floorNumber());
    assertNull(unsigned.zoneCode());
    assertFalse(unsigned.signed());
    assertTrue(unsigned.matchesScope(5, "F05-A"));
    assertTrue(unsigned.matchesScope(null, null));

    AlertHint signedFiveArg = new AlertHint("A-1", 2, "S-1", 1_800_000_000_000L, "sig-value");
    assertNull(signedFiveArg.floorNumber());
    assertNull(signedFiveArg.zoneCode());
    assertTrue(signedFiveArg.signed());
    assertTrue(signedFiveArg.matchesScope(5, "F05-A"));
  }

  @Test
  void matchesScopeBuildingWideFloorAndZoneCases() {
    AlertHint buildingWide = new AlertHint("A-1", 1, "S-1", 0L, null, null, null);
    assertTrue(buildingWide.matchesScope(1, "F01-A"));
    assertTrue(buildingWide.matchesScope(10, "F10-D"));
    assertTrue(buildingWide.matchesScope(null, null));
    assertTrue(buildingWide.matchesScope(0, ""));

    AlertHint floorFive = new AlertHint("A-2", 1, "S-1", 0L, null, 5, null);
    assertTrue(floorFive.matchesScope(5, "F05-A"));
    assertTrue(floorFive.matchesScope(5, "F05-B"));
    assertTrue(floorFive.matchesScope(5, null));
    assertTrue(floorFive.matchesScope(null, "F06-A"), "unknown device floor fails open for safety");
    assertTrue(floorFive.matchesScope(0, null), "non-positive device floor fails open for safety");
    assertFalse(floorFive.matchesScope(6, "F06-A"));
    assertFalse(floorFive.matchesScope(6, null));

    AlertHint zoneOnly = new AlertHint("A-3", 1, "S-1", 0L, null, null, "F05-A");
    assertTrue(zoneOnly.matchesScope(5, "F05-A"));
    assertTrue(zoneOnly.matchesScope(5, null), "unknown device zone fails open");
    assertTrue(zoneOnly.matchesScope(null, null));
    assertFalse(zoneOnly.matchesScope(5, "F05-B"));
    assertFalse(zoneOnly.matchesScope(6, "F06-A"));

    AlertHint floorAndZone = new AlertHint("A-4", 1, "S-1", 0L, null, 5, "F05-A");
    assertTrue(floorAndZone.matchesScope(5, "F05-A"));
    assertTrue(floorAndZone.matchesScope(5, null), "matching floor + unknown zone fails open");
    assertTrue(floorAndZone.matchesScope(null, "F05-A"), "unknown floor + matching zone fails open");
    assertTrue(floorAndZone.matchesScope(null, null));
    assertFalse(floorAndZone.matchesScope(5, "F05-B"));
    assertFalse(floorAndZone.matchesScope(6, "F06-A"));
    assertFalse(floorAndZone.matchesScope(6, null));
    assertFalse(floorAndZone.matchesScope(null, "F05-B"));
  }

  @Test
  void scopedSignedHintOverUdpFiltersOutOfScopeSubscribers() throws Exception {
    HintSigner signer = new HintSigner();
    PublicKey key = HintSigner.decodePublicKey(signer.publicKeyBase64());
    long now = System.currentTimeMillis();

    AtomicInteger syncF05A = new AtomicInteger();
    AtomicInteger syncF05B = new AtomicInteger();
    AtomicInteger syncF07A = new AtomicInteger();

    HintListener listenerF05A = h -> {
      if (HintSigner.verify(h, key, now) && h.matchesScope(5, "F05-A")) syncF05A.incrementAndGet();
    };
    HintListener listenerF05B = h -> {
      if (HintSigner.verify(h, key, now) && h.matchesScope(5, "F05-B")) syncF05B.incrementAndGet();
    };
    HintListener listenerF07A = h -> {
      if (HintSigner.verify(h, key, now) && h.matchesScope(7, "F07-A")) syncF07A.incrementAndGet();
    };

    try (UnicastHintPublisher pub = new UnicastHintPublisher();
         UnicastHintSubscriber subA = new UnicastHintSubscriber(listenerF05A);
         UnicastHintSubscriber subB = new UnicastHintSubscriber(listenerF05B);
         UnicastHintSubscriber sub7 = new UnicastHintSubscriber(listenerF07A)) {
      pub.addTarget(subA.unicastEndpoint());
      pub.addTarget(subB.unicastEndpoint());
      pub.addTarget(sub7.unicastEndpoint());

      // Scoped to Floor 5 Zone F05-A: only F05-A should sync
      pub.publish(signer.sign("alert-f5a", 1, "AEGIS-BLD-A", now, 5, "F05-A"));
      MulticastLoopbackTest.await(
          () -> subA.hintsReceived() == 1 && subB.hintsReceived() == 1 && sub7.hintsReceived() == 1, 5000);
      Thread.sleep(50);
      assertEquals(1, syncF05A.get(), "matching floor+zone device must sync");
      assertEquals(0, syncF05B.get(), "different zone on same floor must skip sync");
      assertEquals(0, syncF07A.get(), "different floor must skip sync");

      // Scoped to Floor 5 (all zones): both F05-A and F05-B should sync, F07-A still skips
      pub.publish(signer.sign("alert-f5", 1, "AEGIS-BLD-A", now, 5, null));
      MulticastLoopbackTest.await(
          () -> subA.hintsReceived() == 2 && subB.hintsReceived() == 2 && sub7.hintsReceived() == 2, 5000);
      Thread.sleep(50);
      assertEquals(2, syncF05A.get());
      assertEquals(1, syncF05B.get());
      assertEquals(0, syncF07A.get());

      // Building-wide (unscoped): all 3 sync
      pub.publish(signer.sign("alert-all", 1, "AEGIS-BLD-A", now));
      MulticastLoopbackTest.await(
          () -> subA.hintsReceived() == 3 && subB.hintsReceived() == 3 && sub7.hintsReceived() == 3, 5000);
      Thread.sleep(50);
      assertEquals(3, syncF05A.get());
      assertEquals(2, syncF05B.get());
      assertEquals(1, syncF07A.get());
      assertEquals(0, subA.invalidDropped());
      assertEquals(0, subB.invalidDropped());
      assertEquals(0, sub7.invalidDropped());
    }
  }
}
