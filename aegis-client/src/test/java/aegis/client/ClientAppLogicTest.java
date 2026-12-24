package aegis.client;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Pure-logic unit tests for ClientApp popup deduplication / single-popup coordination
 * and AlertClientEngine deviceCode scope fallback parsing (no JavaFX display required).
 */
class ClientAppLogicTest {

  @Test
  void popupCoordinatorSkipsSameAlertIdAndRevisionAndAvoidsStacking() {
    ClientApp.PopupTracker tracker = new ClientApp.PopupTracker();

    // First arrival opens popup
    assertEquals(ClientApp.PopupDecision.SHOW_NEW, tracker.onIncoming("ALT-1", 1));
    assertEquals("ALT-1", tracker.activeAlertId());

    // Exact same alertId#revision is skipped (never reopens or stacks)
    assertEquals(ClientApp.PopupDecision.SKIP_DUPLICATE, tracker.onIncoming("ALT-1", 1));
    assertEquals("ALT-1", tracker.activeAlertId());

    // Second alert arriving during SYNC_RESULT batch updates the single open popup instead of stacking
    assertEquals(ClientApp.PopupDecision.REPLACE_ACTIVE, tracker.onIncoming("ALT-2", 1));
    assertEquals("ALT-2", tracker.activeAlertId());

    // Newer revision of ALT-1 is NOT a duplicate and replaces active popup
    assertEquals(ClientApp.PopupDecision.REPLACE_ACTIVE, tracker.onIncoming("ALT-1", 2));
    assertEquals("ALT-1", tracker.activeAlertId());

    // Closing non-active alert leaves active popup alone
    assertFalse(tracker.onClosedOrCancelled("ALT-2"));
    assertEquals("ALT-1", tracker.activeAlertId());

    // Closing active alert clears active popup
    assertTrue(tracker.onClosedOrCancelled("ALT-1"));
    assertNull(tracker.activeAlertId());

    // Next distinct alert opens fresh popup
    assertEquals(ClientApp.PopupDecision.SHOW_NEW, tracker.onIncoming("ALT-3", 1));
    assertEquals("ALT-3", tracker.activeAlertId());
  }

  @Test
  void parseScopeFromDeviceCodeHandlesStandardAndNonStandardCodes() {
    AlertClientEngine.DeviceScope s1 = AlertClientEngine.parseScopeFromDeviceCode("DEV-A-F05-B-01");
    assertEquals(5, s1.floorNumber());
    assertEquals("F05-B", s1.zoneCode());

    AlertClientEngine.DeviceScope s2 = AlertClientEngine.parseScopeFromDeviceCode("DEV-A-F10-A-02");
    assertEquals(10, s2.floorNumber());
    assertEquals("F10-A", s2.zoneCode());

    AlertClientEngine.DeviceScope s3 = AlertClientEngine.parseScopeFromDeviceCode("dev-a-f01-d-99");
    assertEquals(1, s3.floorNumber());
    assertEquals("F01-D", s3.zoneCode());

    AlertClientEngine.DeviceScope unknown = AlertClientEngine.parseScopeFromDeviceCode("DEV-SIM-0001");
    assertEquals(0, unknown.floorNumber());
    assertEquals("", unknown.zoneCode());

    AlertClientEngine.DeviceScope blank = AlertClientEngine.parseScopeFromDeviceCode(null);
    assertEquals(0, blank.floorNumber());
    assertEquals("", blank.zoneCode());
  }
}
