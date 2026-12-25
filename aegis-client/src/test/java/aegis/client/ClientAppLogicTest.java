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

  @Test
  void clientAppHasZeroAwtToolkitAndZeroBlockingShowAndWaitReferences() throws Exception {
    java.nio.file.Path sourcePath = java.nio.file.Path.of("src/main/java/aegis/client/ClientApp.java");
    if (!java.nio.file.Files.exists(sourcePath)) {
      sourcePath = java.nio.file.Path.of("aegis-client/src/main/java/aegis/client/ClientApp.java");
    }
    assertTrue(java.nio.file.Files.exists(sourcePath), "ClientApp.java not found at " + sourcePath.toAbsolutePath());
    String src = java.nio.file.Files.readString(sourcePath);
    assertFalse(src.contains("java.awt.Toolkit"), "ClientApp must not reference java.awt.Toolkit");
    assertFalse(src.contains("java.awt."), "ClientApp must not import or reference java.awt.*");
    assertFalse(src.contains("getDefaultToolkit"), "ClientApp must not invoke AWT getDefaultToolkit()");
    assertFalse(src.contains(".showAndWait("), "ClientApp must not block FX/UIA with Dialog.showAndWait()");
  }

  @Test
  void popupTrackerHandlesRapidCriticalCancelAllClearFailoverSequences() {
    ClientApp.PopupTracker tracker = new ClientApp.PopupTracker();

    // Sequence 1 (live push order): CRITICAL -> CANCEL -> ALL_CLEAR
    assertEquals(ClientApp.PopupDecision.SHOW_NEW,
        tracker.onIncoming("CRIT-1", 1, "CRITICAL", "FIRE"));
    assertEquals("CRIT-1", tracker.activeAlertId());
    assertTrue(tracker.onClosedOrCancelled("CRIT-1"));
    assertNull(tracker.activeAlertId());
    assertNull(tracker.activePriority());
    assertEquals(ClientApp.PopupDecision.SHOW_NEW,
        tracker.onIncoming("ALLCLEAR-1", 1, "INFO", "ALL_CLEAR"));
    assertEquals("ALLCLEAR-1", tracker.activeAlertId());
    assertEquals(ClientApp.PopupDecision.SKIP_DUPLICATE,
        tracker.onIncoming("ALLCLEAR-1", 1, "INFO", "ALL_CLEAR"));
    assertFalse(tracker.onClosedOrCancelled("CRIT-1"),
        "stale cancel of old CRITICAL must not close active ALL_CLEAR popup");
    assertEquals("ALLCLEAR-1", tracker.activeAlertId());

    // Sequence 2 (SYNC_RESULT order: ALL_CLEAR arrives BEFORE CANCEL of old CRITICAL)
    assertEquals(ClientApp.PopupDecision.REPLACE_ACTIVE,
        tracker.onIncoming("CRIT-2", 1, "CRITICAL", "FIRE"));
    assertEquals("CRIT-2", tracker.activeAlertId());
    assertEquals(ClientApp.PopupDecision.REPLACE_ACTIVE,
        tracker.onIncoming("ALLCLEAR-2", 1, "INFO", "ALL_CLEAR"));
    assertEquals("ALLCLEAR-2", tracker.activeAlertId());
    assertFalse(tracker.onClosedOrCancelled("CRIT-2"),
        "delayed tombstone for CRIT-2 must leave ALLCLEAR-2 popup visible");
    assertEquals("ALLCLEAR-2", tracker.activeAlertId());

    // Sequence 3 (multi-round failover churn with revision update)
    assertEquals(ClientApp.PopupDecision.REPLACE_ACTIVE,
        tracker.onIncoming("CRIT-3", 1, "CRITICAL", "FIRE"));
    assertEquals(ClientApp.PopupDecision.REPLACE_ACTIVE,
        tracker.onIncoming("CRIT-3", 2, "CRITICAL", "FIRE"));
    assertTrue(tracker.onClosedOrCancelled("CRIT-3"));
    assertEquals(ClientApp.PopupDecision.SHOW_NEW,
        tracker.onIncoming("ALLCLEAR-3", 1, "INFO", "ALL_CLEAR"));
    assertEquals("ALLCLEAR-3", tracker.activeAlertId());
  }

  @Test
  void reloadGateDiscardsStaleAsyncInboxSnapshots() {
    ClientApp.ReloadGate gate = new ClientApp.ReloadGate();
    long g1 = gate.begin();
    long g2 = gate.begin();
    assertFalse(gate.isLatest(g1), "older async read must be rejected once newer read starts");
    assertTrue(gate.isLatest(g2));

    // Live onAlert/onCancel invalidates any in-flight older snapshot
    gate.invalidate();
    assertFalse(gate.isLatest(g2), "snapshot started before live mutation must not overwrite newer UI rows");
    long g3 = gate.begin();
    assertTrue(gate.isLatest(g3));
  }

  @Test
  void clientAppControlsDisableMnemonicParsingPreservingLiteralUnderscores() throws Exception {
    ClientApp.ControlSpec ackSpec = ClientApp.literalControlSpec("✓ Xác nhận dòng đang chọn (ACK_USER)");
    assertFalse(ackSpec.mnemonicParsing(), "ACK_USER button must disable mnemonic parsing");
    assertEquals("✓ Xác nhận dòng đang chọn (ACK_USER)", ackSpec.renderedText());
    assertTrue(ackSpec.renderedText().contains("ACK_USER"));

    ClientApp.ControlSpec sosSpec = ClientApp.literalControlSpec("Báo sự cố khẩn cấp (DEVICE_SOS)");
    assertFalse(sosSpec.mnemonicParsing(), "DEVICE_SOS button must disable mnemonic parsing");
    assertEquals("Báo sự cố khẩn cấp (DEVICE_SOS)", sosSpec.renderedText());

    ClientApp.ControlSpec acSpec = ClientApp.literalControlSpec("Âm thanh ALL_CLEAR");
    assertFalse(acSpec.mnemonicParsing(), "CheckBox must disable mnemonic parsing");
    assertEquals("Âm thanh ALL_CLEAR", acSpec.renderedText());

    // Sanity contrast: mnemonicParsing=true would have stripped '_' into ACKUSER
    assertEquals("Xác nhận (ACKUSER)", new ClientApp.ControlSpec("Xác nhận (ACK_USER)", true).renderedText());

    // Verify every Button/CheckBox in ClientApp.java routes through the no-mnemonic helpers
    // and DialogPane buttons call disableMnemonicParsing(...)
    java.nio.file.Path sourcePath = java.nio.file.Path.of("src/main/java/aegis/client/ClientApp.java");
    if (!java.nio.file.Files.exists(sourcePath)) {
      sourcePath = java.nio.file.Path.of("aegis-client/src/main/java/aegis/client/ClientApp.java");
    }
    String src = java.nio.file.Files.readString(sourcePath);
    assertEquals(1, countOccurrences(src, "new Button("),
        "all Buttons in ClientApp must go through noMnemonicButton()");
    assertEquals(1, countOccurrences(src, "new CheckBox("),
        "all CheckBoxes in ClientApp must go through noMnemonicCheckBox()");
    assertTrue(src.contains("setMnemonicParsing(spec.mnemonicParsing())"));
    assertTrue(src.contains("disableMnemonicParsing(pane, ACKNOWLEDGE, LATER)"));
    assertTrue(src.contains("disableMnemonicParsing(dlg.getDialogPane(), sendBtn, ButtonType.CANCEL)"));
  }

  private static int countOccurrences(String haystack, String needle) {
    int count = 0, idx = 0;
    while ((idx = haystack.indexOf(needle, idx)) >= 0) {
      count++;
      idx += needle.length();
    }
    return count;
  }

  @Test
  void awtFreeChimeSynthesizerProducesValidPcm() {
    byte[] normal = ClientApp.synthesizeChimePcm(false);
    byte[] critical = ClientApp.synthesizeChimePcm(true);
    assertTrue(normal.length >= 2000 && normal.length % 2 == 0);
    assertTrue(critical.length > normal.length && critical.length % 2 == 0);
    boolean hasSignal = false;
    for (byte b : critical) {
      if (b != 0) { hasSignal = true; break; }
    }
    assertTrue(hasSignal, "synthesized PCM must contain non-zero audio samples");
  }

  private record PopupItem(String alertId, long revision, String priority, String category) {}

  @Test
  void reusedPopupAckUserFiresEveryTimeAcrossMultipleShowsAndAllClear() {
    ClientApp.PopupTracker tracker = new ClientApp.PopupTracker();
    java.util.List<String> acked = new java.util.ArrayList<>();
    boolean[] dialogShowing = {false};
    javafx.scene.control.ButtonType[] cachedResult = {null};
    ClientApp.PopupActionController<PopupItem>[] controllerRef = new ClientApp.PopupActionController[1];

    // Simulates JavaFX Dialog.hide() firing onHidden synchronously
    Runnable hideDialog = () -> {
      if (dialogShowing[0]) {
        dialogShowing[0] = false;
        controllerRef[0].onDialogHidden(cachedResult[0]);
      }
    };

    ClientApp.PopupActionController<PopupItem> controller = new ClientApp.PopupActionController<>(
        tracker, PopupItem::alertId, PopupItem::revision,
        item -> acked.add(item.alertId() + "#" + item.revision()),
        hideDialog);
    controllerRef[0] = controller;

    // Simulates ClientApp.showAlertPopup() reusing ONE Dialog where JavaFX Dialog.setResult(null)
    // synchronously triggers Dialog.close() -> onHidden(LATER) whenever cachedResult != null!
    java.util.function.Consumer<PopupItem> showReusedPopup = item -> {
      ClientApp.PopupDecision d = tracker.onIncoming(
          item.alertId(), item.revision(), item.priority(), item.category());
      assertTrue(d == ClientApp.PopupDecision.SHOW_NEW || d == ClientApp.PopupDecision.REPLACE_ACTIVE,
          "expected popup to display for " + item + ", got " + d);
      if (!dialogShowing[0]) {
        controller.runProgrammaticPopupOp(() -> {
          if (cachedResult[0] != null) {
            cachedResult[0] = ClientApp.LATER_BUTTON;
            controller.onDialogHidden(cachedResult[0]);
          }
        });
        controller.bindActive(item);
        dialogShowing[0] = true;
      } else {
        controller.bindActive(item);
      }
    };

    // 1st show (CRITICAL) -> ACK_USER -> close
    PopupItem a1 = new PopupItem("ALT-1", 1, "CRITICAL", "FIRE");
    showReusedPopup.accept(a1);
    assertTrue(dialogShowing[0]);
    cachedResult[0] = ClientApp.ACKNOWLEDGE_BUTTON; // even if JavaFX left prior result cached
    assertTrue(controller.onAcknowledgeAction());
    assertFalse(dialogShowing[0]);
    assertNull(tracker.activeAlertId());
    // Trailing duplicate onHidden must NEVER double-fire
    controller.onDialogHidden(ClientApp.ACKNOWLEDGE_BUTTON);
    assertEquals(List.of("ALT-1#1"), acked);

    // 2nd show (different CRITICAL alert on SAME reused Dialog) -> ACK_USER -> close
    PopupItem a2 = new PopupItem("ALT-2", 1, "CRITICAL", "FIRE");
    showReusedPopup.accept(a2);
    assertTrue(dialogShowing[0]);
    assertEquals("ALT-2", tracker.activeAlertId(),
        "setResult(null) reset must NOT wipe PopupTracker activeAlertId on 2nd show");
    assertEquals(a2, controller.activeItem(),
        "setResult(null) reset must NOT wipe activePopupRow on 2nd show");
    assertTrue(controller.onAcknowledgeAction());
    assertFalse(dialogShowing[0]);
    assertNull(tracker.activeAlertId());
    assertEquals(List.of("ALT-1#1", "ALT-2#1"), acked);

    // 3rd show (ALL_CLEAR on SAME reused Dialog) -> ACK_USER -> close
    PopupItem a3 = new PopupItem("ALT-3", 1, "INFO", "ALL_CLEAR");
    showReusedPopup.accept(a3);
    assertTrue(dialogShowing[0]);
    assertTrue(controller.onAcknowledgeAction());
    assertFalse(dialogShowing[0]);
    assertNull(tracker.activeAlertId());
    assertEquals(List.of("ALT-1#1", "ALT-2#1", "ALT-3#1"), acked,
        "triggerUserAck must fire 3/3 across 1st, 2nd, and 3rd (ALL_CLEAR) popup shows");

    // 4th show -> LATER button closes without acking; 5th show -> ACK_USER still fires
    PopupItem a4 = new PopupItem("ALT-4", 1, "WARNING", "POWER_OUTAGE");
    showReusedPopup.accept(a4);
    controller.onLaterAction();
    assertFalse(dialogShowing[0]);
    assertNull(tracker.activeAlertId());
    assertEquals(3, acked.size(), "LATER must never invoke triggerUserAck");

    // 5th show -> in-place update rev 1 -> rev 2 -> ACK_USER fires for rev 2
    PopupItem a5v1 = new PopupItem("ALT-5", 1, "CRITICAL", "FIRE");
    PopupItem a5v2 = new PopupItem("ALT-5", 2, "CRITICAL", "FIRE");
    showReusedPopup.accept(a5v1);
    showReusedPopup.accept(a5v2);
    assertTrue(dialogShowing[0]);
    assertTrue(controller.onAcknowledgeAction());
    assertFalse(dialogShowing[0]);
    assertEquals(List.of("ALT-1#1", "ALT-2#1", "ALT-3#1", "ALT-5#2"), acked);

    // 6th show -> OS window 'X' dismiss -> no ack; 7th show -> ACK_USER fires
    PopupItem a6 = new PopupItem("ALT-6", 1, "INFO", "MAINTENANCE");
    showReusedPopup.accept(a6);
    dialogShowing[0] = false;
    controller.onDialogHidden(ClientApp.LATER_BUTTON);
    assertNull(tracker.activeAlertId());
    assertEquals(4, acked.size(), "OS dismiss must never invoke triggerUserAck");

    PopupItem a7 = new PopupItem("ALT-7", 1, "CRITICAL", "SECURITY");
    showReusedPopup.accept(a7);
    assertTrue(controller.onAcknowledgeAction());
    assertEquals(List.of("ALT-1#1", "ALT-2#1", "ALT-3#1", "ALT-5#2", "ALT-7#1"), acked);
  }

  @Test
  void clientAppLayoutPreventsBottomBarSqueezingAndHeroInstructionClipping() throws Exception {
    java.nio.file.Path sourcePath = java.nio.file.Path.of("src/main/java/aegis/client/ClientApp.java");
    if (!java.nio.file.Files.exists(sourcePath)) {
      sourcePath = java.nio.file.Path.of("aegis-client/src/main/java/aegis/client/ClientApp.java");
    }
    String src = java.nio.file.Files.readString(sourcePath);

    // Reused popup direct ActionEvent filters + guarded result reset
    assertTrue(src.contains("addEventFilter(ActionEvent.ACTION"),
        "ClientApp must wire direct ActionEvent.ACTION filters on reused popup buttons");
    assertTrue(src.contains("popup.setResult(null)"),
        "ClientApp must explicitly reset popup result before showing");

    // Bottom bar controls must never squeeze into ellipses when SOS UUID is long
    assertTrue(src.contains("ackButton.setMinWidth(Region.USE_PREF_SIZE)"));
    assertTrue(src.contains("sosButton.setMinWidth(Region.USE_PREF_SIZE)"));
    assertTrue(src.contains("syncButton.setMinWidth(Region.USE_PREF_SIZE)"));
    assertTrue(src.contains("soundBox.setMinWidth(Region.USE_PREF_SIZE)"));
    assertFalse(src.contains("new HBox(10, ackButton, sosButton, syncButton, sosStatusLabel"),
        "sosStatusLabel must be placed on its own row, not inside the button HBox");
    assertTrue(src.contains("sosStatusLabel.setWrapText(true)"));

    // Multi-line hero evacuation instructions must never clip to 1 line
    assertTrue(src.contains("heroInstruction.setMinHeight(Region.USE_PREF_SIZE)"));
    assertTrue(src.contains("heroInstruction.setMaxWidth(Double.MAX_VALUE)"));
  }
}
