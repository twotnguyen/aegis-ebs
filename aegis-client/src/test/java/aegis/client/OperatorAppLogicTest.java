package aegis.client;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Headless unit tests for OperatorApp state/logic helpers:
 * selection preservation across 2.5s pollLive refreshes, All-Clear target scope resolution,
 * and Roll-Call rendering when an alert is CANCELLED.
 */
class OperatorAppLogicTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Test
  void zoneChoiceRendersNullAsExplicitWholeFloorLabelInsteadOfBlankRow() {
    assertEquals("— Toàn tầng —", OperatorApp.ZONE_ALL_LABEL);
    assertEquals("— Toàn tầng —", OperatorApp.formatZoneChoice(null),
        "null zone (whole floor) must never render as an empty row in the ComboBox");
    OperatorApp.ZoneItem z = new OperatorApp.ZoneItem(5, "floor-5", "F05-A", "Khu A — Sảnh");
    assertEquals("F05-A · Khu A — Sảnh", OperatorApp.formatZoneChoice(z));
    assertFalse(OperatorApp.formatZoneChoice(null).isBlank());
  }

  @Test
  void selectionIndexIsPreservedAcrossPollRefreshById() {
    List<String> refreshed = List.of("sos-new", "sos-1", "sos-2");
    assertEquals(2, OperatorApp.findIndexById(refreshed, s -> s, "sos-2"),
        "must restore previously selected SOS row instead of falling back to row 0");
    assertEquals(-1, OperatorApp.findIndexById(refreshed, s -> s, "sos-gone"));
    assertEquals(-1, OperatorApp.findIndexById(refreshed, s -> s, null));
  }

  @Test
  void allClearScopeComesFromTargetAlertOrAlertStatusNotBlindFormFloorBox() {
    OperatorApp.AlertSummaryRow floor5ZoneA = new OperatorApp.AlertSummaryRow(
        "ALT-F5A", "critical", 5, "F05-A", 5, "F05-A", "Fire on F05-A", "2026-12-24T00:00:00Z");
    OperatorApp.AlertSummaryRow buildingWide = new OperatorApp.AlertSummaryRow(
        "ALT-BLD", "critical", 5, "F05-A", null, null, "Building-wide evac", "2026-12-24T00:00:00Z");

    // 1. Target alert in activeAlerts overrides unrelated form floorBox (floor=7, zone="C")
    OperatorSession.AlertScope s1 = OperatorApp.resolveAllClearScope(
        "ALT-F5A", List.of(floor5ZoneA, buildingWide), Map.of(), null, 7, "C");
    assertEquals(Integer.valueOf(5), s1.floorNumber());
    assertEquals("F05-A", s1.zoneCode());

    // 2. Building-wide target alert keeps building-wide scope (null, null) even if form has floor=7
    OperatorSession.AlertScope s2 = OperatorApp.resolveAllClearScope(
        "ALT-BLD", List.of(floor5ZoneA, buildingWide), Map.of(), null, 7, "C");
    assertNull(s2.floorNumber());
    assertNull(s2.zoneCode());

    // 3. Target alert missing from activeAlerts -> derive from ALERT_STATUS unconfirmed devices
    ObjectNode statusSingleZone = MAPPER.createObjectNode().put("ok", true).put("state", "ACTIVE");
    ArrayNode unconf1 = statusSingleZone.putArray("unconfirmed");
    unconf1.addObject().put("deviceCode", "DEV-A-F03-B-01").put("floorNumber", 3).put("zoneCode", "F03-B").put("state", "SENT");
    unconf1.addObject().put("deviceCode", "DEV-A-F03-B-02").put("floorNumber", 3).put("zoneCode", "F03-B").put("state", "SENT");
    OperatorSession.AlertScope s3 = OperatorApp.resolveAllClearScope(
        "ALT-F3B", List.of(), Map.of(), statusSingleZone, 9, "D");
    assertEquals(Integer.valueOf(3), s3.floorNumber());
    assertEquals("F03-B", s3.zoneCode());

    // 4. ALERT_STATUS spanning multiple zones on the same floor -> whole floor (floor=3, zone=null)
    ObjectNode statusWholeFloor = MAPPER.createObjectNode().put("ok", true).put("state", "ACTIVE");
    ArrayNode unconf2 = statusWholeFloor.putArray("unconfirmed");
    unconf2.addObject().put("deviceCode", "DEV-A-F03-A-01").put("floorNumber", 3).put("zoneCode", "F03-A").put("state", "SENT");
    unconf2.addObject().put("deviceCode", "DEV-A-F03-B-01").put("floorNumber", 3).put("zoneCode", "F03-B").put("state", "SENT");
    OperatorSession.AlertScope s4 = OperatorApp.resolveAllClearScope(
        "ALT-F3", List.of(), Map.of(), statusWholeFloor, 9, "D");
    assertEquals(Integer.valueOf(3), s4.floorNumber());
    assertNull(s4.zoneCode());

    // 5. ALERT_STATUS spanning multiple floors -> building-wide (null, null)
    ObjectNode statusMultiFloor = MAPPER.createObjectNode().put("ok", true).put("state", "ACTIVE");
    ArrayNode unconf3 = statusMultiFloor.putArray("unconfirmed");
    unconf3.addObject().put("deviceCode", "DEV-A-F03-A-01").put("floorNumber", 3).put("zoneCode", "F03-A").put("state", "SENT");
    unconf3.addObject().put("deviceCode", "DEV-A-F08-A-01").put("floorNumber", 8).put("zoneCode", "F08-A").put("state", "SENT");
    OperatorSession.AlertScope s5 = OperatorApp.resolveAllClearScope(
        "ALT-ALL", List.of(), Map.of(), statusMultiFloor, 9, "D");
    assertNull(s5.floorNumber());
    assertNull(s5.zoneCode());

    // 6. Standalone All-Clear (no alertId) uses form floor/zone
    OperatorSession.AlertScope standalone = OperatorApp.resolveAllClearScope(
        "", List.of(floor5ZoneA), Map.of(), null, 7, "C");
    assertEquals(Integer.valueOf(7), standalone.floorNumber());
    assertEquals("C", standalone.zoneCode());
  }

  @Test
  void rollCallDoesNotListCancelledDevicesUnderUnconfirmedHeading() {
    ObjectNode cancelled = MAPPER.createObjectNode()
        .put("ok", true)
        .put("alertId", "ALT-C1")
        .put("state", "CANCELLED")
        .put("targeted", 2)
        .put("received", 2)
        .put("userAcked", 0)
        .put("failed", 0);
    ArrayNode unconf = cancelled.putArray("unconfirmed");
    unconf.addObject()
        .put("deviceCode", "DEV-A-F05-A-01").put("floorNumber", 5)
        .put("zoneCode", "F05-A").put("zoneLabel", "P.501")
        .put("state", "CANCELLED").put("received", true).put("attempts", 1);
    unconf.addObject()
        .put("deviceCode", "DEV-A-F05-B-01").put("floorNumber", 5)
        .put("zoneCode", "F05-B").put("zoneLabel", "P.502")
        .put("state", "CANCELLED").put("received", true).put("attempts", 1);

    List<OperatorApp.UnconfirmedRow> rows = OperatorApp.extractRollCallRows(cancelled);
    assertTrue(rows.isEmpty(), "CANCELLED devices must not be listed as unconfirmed");
    String heading = OperatorApp.rollCallHeading("CANCELLED");
    assertFalse(heading.toLowerCase().contains("chưa bấm"),
        "CANCELLED alert heading must not say unconfirmed: " + heading);
    assertTrue(heading.contains("CANCELLED") || heading.toUpperCase().contains("HỦY"), heading);

    // Active alert still lists unconfirmed devices normally
    ObjectNode active = MAPPER.createObjectNode()
        .put("ok", true).put("alertId", "ALT-A1").put("state", "ACTIVE");
    active.putArray("unconfirmed").addObject()
        .put("deviceCode", "DEV-A-F05-A-01").put("floorNumber", 5)
        .put("zoneCode", "F05-A").put("zoneLabel", "P.501")
        .put("state", "ACK_RECEIVED").put("received", true).put("attempts", 1);
    assertEquals(1, OperatorApp.extractRollCallRows(active).size());
    assertTrue(OperatorApp.rollCallHeading("ACTIVE").contains("CHƯA"));
  }

  @Test
  void scopeFromAlertStatusParsesTopLevelFieldsWhenPresent() {
    ObjectNode st = MAPPER.createObjectNode()
        .put("ok", true)
        .put("scopeFloorNumber", 6)
        .put("scopeZoneCode", "F06-C");
    Optional<OperatorSession.AlertScope> parsed = OperatorSession.scopeFromAlertStatus(st);
    assertTrue(parsed.isPresent());
    assertEquals(Integer.valueOf(6), parsed.get().floorNumber());
    assertEquals("F06-C", parsed.get().zoneCode());
  }

  @Test
  void operatorAppParsesOptionalMtlsFlagsAndEnvFallback() {
    OperatorApp.LaunchArgs fromEnv = OperatorApp.parseLaunchArgs(
        List.of("--host", "auto", "--port", "9443", "--user", "admin"),
        Map.of(
            "AEGIS_CLIENT_KEYSTORE", "/tmp/op-env.p12",
            "AEGIS_CLIENT_KEYPASS", "env-pass"));
    assertEquals("auto", fromEnv.host());
    assertEquals(java.nio.file.Path.of("/tmp/op-env.p12"), fromEnv.clientKeystore());
    assertEquals("env-pass", fromEnv.clientKeystorePassword());

    OperatorApp.LaunchArgs cliOverride = OperatorApp.parseLaunchArgs(
        List.of("--client-keystore", "/tmp/op-cli.p12", "--client-keypass", "cli-pass"),
        Map.of(
            "AEGIS_CLIENT_KEYSTORE", "/tmp/op-env.p12",
            "AEGIS_CLIENT_KEYPASS", "env-pass"));
    assertEquals(java.nio.file.Path.of("/tmp/op-cli.p12"), cliOverride.clientKeystore());
    assertEquals("cli-pass", cliOverride.clientKeystorePassword());
  }

  @Test
  void devicesStatusHintReportsTruncationAndTotalCountClearly() {
    ObjectNode truncated = MAPPER.createObjectNode()
        .put("ok", true)
        .put("truncated", true)
        .put("totalCount", 480)
        .put("returnedCount", 150);
    truncated.putArray("devices");
    String hint = OperatorApp.formatDevicesStatusHint(truncated);
    assertTrue(hint.contains("150"), "hint must include displayed count: " + hint);
    assertTrue(hint.contains("480"), "hint must include totalCount: " + hint);
    assertTrue(hint.contains("64 KiB"), "hint must explain EBSP 64 KiB frame limit: " + hint);

    ObjectNode full = MAPPER.createObjectNode()
        .put("ok", true)
        .put("truncated", false)
        .put("totalCount", 40)
        .put("returnedCount", 40);
    full.putArray("devices");
    String fullHint = OperatorApp.formatDevicesStatusHint(full);
    assertTrue(fullHint.contains("40"), fullHint);
    assertFalse(fullHint.contains("64 KiB"), fullHint);
  }

  @Test
  void operatorAppControlsDisableMnemonicParsingAndStatCardsPreventVerticalClipping() throws Exception {
    ClientApp.ControlSpec btnSpec = OperatorApp.literalControlSpec("Xác nhận (ACK_USER / ALL_CLEAR)");
    assertFalse(btnSpec.mnemonicParsing(), "OperatorApp buttons must disable mnemonic parsing so '_' is preserved");
    assertEquals("Xác nhận (ACK_USER / ALL_CLEAR)", btnSpec.renderedText());

    OperatorApp.StatCardLayout layout = OperatorApp.statCardLayout();
    assertFalse(layout.mnemonicParsing());
    assertEquals(javafx.scene.layout.Region.USE_PREF_SIZE, layout.minHeight(),
        "Roll-Call stat card must use Region.USE_PREF_SIZE minHeight so digits never clip at 125% DPI");
    assertTrue(layout.vPadding() >= 10.0, "stat card vertical padding must be generous: " + layout.vPadding());
    assertTrue(layout.minWidth() >= 100.0, "stat card minWidth must fit Vietnamese labels: " + layout.minWidth());
    String css = layout.cssStyle("#334155");
    assertTrue(css.contains("-fx-padding:10 14"), css);
    assertTrue(css.contains("-fx-line-spacing:3"), css);

    // Verify all Button/CheckBox factories in OperatorApp.java disable mnemonic parsing and avoid showAndWait()
    java.nio.file.Path sourcePath = java.nio.file.Path.of("src/main/java/aegis/client/OperatorApp.java");
    if (!java.nio.file.Files.exists(sourcePath)) {
      sourcePath = java.nio.file.Path.of("aegis-client/src/main/java/aegis/client/OperatorApp.java");
    }
    String src = java.nio.file.Files.readString(sourcePath);
    assertEquals(1, countOccurrences(src, "new Button("),
        "all Buttons in OperatorApp must go through accentBtn()");
    assertEquals(1, countOccurrences(src, "new CheckBox("),
        "all CheckBoxes in OperatorApp must go through noMnemonicCheckBox()");
    assertFalse(src.contains(".showAndWait("),
        "OperatorApp must not block FX/UIA with Dialog.showAndWait()");
    assertTrue(src.contains("statsBar.setMinHeight(Region.USE_PREF_SIZE)"));
    assertTrue(src.contains("ovBar.setMinHeight(Region.USE_PREF_SIZE)"));
  }

  @Test
  void adminDevicesSearchAndFloorFilterHelpersWorkCleanly() throws Exception {
    assertEquals("Tất cả tầng", OperatorApp.DEVICE_FLOOR_ALL_LABEL);
    List<String> choices = OperatorApp.deviceFloorFilterChoices();
    assertEquals(11, choices.size());
    assertEquals("Tất cả tầng", choices.get(0));
    assertEquals("Tầng 1", choices.get(1));
    assertEquals("Tầng 5", choices.get(5));
    assertEquals("Tầng 10", choices.get(10));

    assertNull(OperatorApp.parseDeviceFloorFilter(null));
    assertNull(OperatorApp.parseDeviceFloorFilter(""));
    assertNull(OperatorApp.parseDeviceFloorFilter("Tất cả tầng"));
    assertEquals(Integer.valueOf(1), OperatorApp.parseDeviceFloorFilter("Tầng 1"));
    assertEquals(Integer.valueOf(5), OperatorApp.parseDeviceFloorFilter("Tầng 5"));
    assertEquals(Integer.valueOf(10), OperatorApp.parseDeviceFloorFilter("Tầng 10"));
    assertEquals(Integer.valueOf(7), OperatorApp.parseDeviceFloorFilter("7"));
    assertNull(OperatorApp.parseDeviceFloorFilter("invalid"));

    assertNull(OperatorApp.normalizeDeviceSearchQuery(null));
    assertNull(OperatorApp.normalizeDeviceSearchQuery("   "));
    assertEquals("DEV-WIN-QA-01", OperatorApp.normalizeDeviceSearchQuery("  DEV-WIN-QA-01  "));

    java.nio.file.Path sourcePath = java.nio.file.Path.of("src/main/java/aegis/client/OperatorApp.java");
    if (!java.nio.file.Files.exists(sourcePath)) {
      sourcePath = java.nio.file.Path.of("aegis-client/src/main/java/aegis/client/OperatorApp.java");
    }
    String src = java.nio.file.Files.readString(sourcePath);
    assertTrue(src.contains("Tìm mã thiết bị / khu..."),
        "OperatorApp Admin Devices panel must include search TextField prompt");
    assertTrue(src.contains("s.adminDevices(onlyEnabled, OperatorSession.DEFAULT_ADMIN_DEVICES_LIMIT, query, floor)"),
        "OperatorApp must pass search query and floor filter to OperatorSession.adminDevices(...)");
  }

  private static int countOccurrences(String haystack, String needle) {
    int count = 0, idx = 0;
    while ((idx = haystack.indexOf(needle, idx)) >= 0) {
      count++;
      idx += needle.length();
    }
    return count;
  }
}
