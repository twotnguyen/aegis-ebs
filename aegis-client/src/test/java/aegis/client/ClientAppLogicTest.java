package aegis.client;

import org.junit.jupiter.api.Test;

import java.util.List;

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
  void lowerPriorityAlertDoesNotOverwriteOpenHigherPriorityPopup() {
    ClientApp.PopupTracker tracker = new ClientApp.PopupTracker();

    assertEquals(ClientApp.PopupDecision.SHOW_NEW, tracker.onIncoming("ALT-FIRE", 1, "CRITICAL", "FIRE"));
    assertEquals("CRITICAL", tracker.activePriority());

    // INFO at the tail of a SYNC_RESULT batch must not hijack the CRITICAL popup
    assertEquals(ClientApp.PopupDecision.KEEP_HIGHER_PRIORITY,
        tracker.onIncoming("ALT-MAINT", 1, "INFO", "MAINTENANCE"));
    assertEquals("ALT-FIRE", tracker.activeAlertId());
    assertEquals("CRITICAL", tracker.activePriority());
    assertEquals(ClientApp.PopupDecision.KEEP_HIGHER_PRIORITY,
        tracker.onIncoming("ALT-GAS", 1, "EMERGENCY", "GAS_LEAK"));
    assertEquals("ALT-FIRE", tracker.activeAlertId());

    // Equal priority replaces (latest CRITICAL wins)
    assertEquals(ClientApp.PopupDecision.REPLACE_ACTIVE, tracker.onIncoming("ALT-FIRE2", 1, "CRITICAL", "FIRE"));
    assertEquals("ALT-FIRE2", tracker.activeAlertId());

    // Update of the SAME alertId always refreshes the popup, even if downgraded
    assertEquals(ClientApp.PopupDecision.REPLACE_ACTIVE, tracker.onIncoming("ALT-FIRE2", 2, "WARNING", "FIRE"));
    assertEquals("WARNING", tracker.activePriority());

    // Higher priority replaces lower
    assertEquals(ClientApp.PopupDecision.REPLACE_ACTIVE, tracker.onIncoming("ALT-SEC", 1, "CRITICAL", "SECURITY"));
    assertEquals("ALT-SEC", tracker.activeAlertId());

    // ALL_CLEAR (usually INFO) is always allowed to replace
    assertEquals(ClientApp.PopupDecision.REPLACE_ACTIVE, tracker.onIncoming("ALT-AC", 1, "INFO", "ALL_CLEAR"));
    assertEquals("ALT-AC", tracker.activeAlertId());

    // Closing the popup resets the tracked priority -> a later INFO opens normally
    assertTrue(tracker.onClosedOrCancelled("ALT-AC"));
    assertNull(tracker.activePriority());
    assertEquals(ClientApp.PopupDecision.SHOW_NEW, tracker.onIncoming("ALT-INFO2", 1, "INFO", "MAINTENANCE"));

    // CANCEL_PUSH of the active CRITICAL resets priority as well
    assertTrue(tracker.onClosedOrCancelled("ALT-INFO2"));
    assertEquals(ClientApp.PopupDecision.SHOW_NEW, tracker.onIncoming("ALT-C9", 1, "CRITICAL", "FIRE"));
    assertTrue(tracker.onClosedOrCancelled("ALT-C9"));
    assertNull(tracker.activeAlertId());
    assertNull(tracker.activePriority());
    assertEquals(ClientApp.PopupDecision.SHOW_NEW, tracker.onIncoming("ALT-I9", 1, "INFO", "MAINTENANCE"));
  }

  private record Row(String id, String priority, boolean acked) {}

  @Test
  void selectedRowFollowsHeroCardNotNewestSyncRow() {
    // Newest-first, as ClientApp inserts rows at index 0 during a SYNC_RESULT burst
    List<Row> rows = List.of(
        new Row("ALT-INFO-NEWEST", "INFO", false),
        new Row("ALT-WARN", "WARNING", false),
        new Row("ALT-CRIT-ACKED", "CRITICAL", true),
        new Row("ALT-CRIT", "CRITICAL", false),
        new Row("ALT-CRIT-OLDER", "CRITICAL", false));
    int idx = ClientApp.heroIndex(rows, Row::acked, Row::priority);
    assertEquals("ALT-CRIT", rows.get(idx).id(),
        "bottom-bar ACK must target the Hero Card alert (highest unacked priority, newest on tie)");

    List<Row> allAcked = List.of(new Row("A", "INFO", true), new Row("B", "EMERGENCY", true));
    assertEquals(1, ClientApp.heroIndex(allAcked, Row::acked, Row::priority));
    assertEquals(-1, ClientApp.heroIndex(List.<Row>of(), Row::acked, Row::priority));
    List<Row> nullPri = List.of(new Row("N", null, false), new Row("W", "WARNING", false));
    assertEquals(1, ClientApp.heroIndex(nullPri, Row::acked, Row::priority));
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
