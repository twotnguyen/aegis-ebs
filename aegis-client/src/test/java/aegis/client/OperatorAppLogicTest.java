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

  @Test
  void adminAccountLifecycleHelpersAuditChoicesAndUiWiringAreValid() throws Exception {
    assertEquals(List.of("SYSTEM_ADMIN", "SECURITY_OPERATOR", "FLOOR_MANAGER", "EMPLOYEE"),
        OperatorApp.userRoleChoices());

    List<String> auditChoices = OperatorApp.auditActionChoices();
    assertTrue(auditChoices.contains("ALL"));
    assertTrue(auditChoices.contains("USER_CREATED"));
    assertTrue(auditChoices.contains("USER_ROLE_UPDATED"));
    assertTrue(auditChoices.contains("USER_PASSWORD_RESET"));
    assertTrue(auditChoices.contains("DEVICE_SECRET_ROTATED"));
    assertTrue(auditChoices.contains("DEVICE_ENROLLED"));

    assertFalse(OperatorApp.roleSupportsAutoGrant("SYSTEM_ADMIN"));
    assertTrue(OperatorApp.roleSupportsAutoGrant("SECURITY_OPERATOR"));
    assertTrue(OperatorApp.roleSupportsAutoGrant("FLOOR_MANAGER"));
    assertFalse(OperatorApp.roleSupportsAutoGrant("EMPLOYEE"));
    assertTrue(OperatorApp.roleRequiresFloorForAutoGrant("FLOOR_MANAGER"));
    assertFalse(OperatorApp.roleRequiresFloorForAutoGrant("SECURITY_OPERATOR"));

    // User validation
    assertTrue(OperatorApp.validateNewUserInput("fm.floor4", "FLOOR_MANAGER", "", true, 4).isEmpty());
    assertTrue(OperatorApp.validateNewUserInput("secops2", "SECURITY_OPERATOR", "StrongPass!9", true, null).isEmpty());
    assertTrue(OperatorApp.validateNewUserInput("emp_01", "EMPLOYEE", null, false, null).isEmpty());
    assertTrue(OperatorApp.validateNewUserInput("ab", "EMPLOYEE", null, false, null).isPresent());
    assertTrue(OperatorApp.validateNewUserInput("bad user!", "EMPLOYEE", null, false, null).isPresent());
    assertTrue(OperatorApp.validateNewUserInput("valid_u", "DEVICE", null, false, null).isPresent());
    assertTrue(OperatorApp.validateNewUserInput("valid_u", "EMPLOYEE", "short77", false, null).isPresent());
    assertTrue(OperatorApp.validateNewUserInput("valid_u", "FLOOR_MANAGER", null, true, null).isPresent());
    assertTrue(OperatorApp.validateNewUserInput("valid_u", "FLOOR_MANAGER", null, true, 11).isPresent());

    // Optional secret validation
    assertTrue(OperatorApp.validateOptionalSecret(null, "Secret").isEmpty());
    assertTrue(OperatorApp.validateOptionalSecret("   ", "Secret").isEmpty());
    assertTrue(OperatorApp.validateOptionalSecret("12345678", "Secret").isEmpty());
    assertTrue(OperatorApp.validateOptionalSecret("1234567", "Secret").isPresent());
    assertTrue(OperatorApp.validateOptionalSecret("x".repeat(129), "Secret").isPresent());

    // Device enrollment validation
    assertTrue(OperatorApp.validateDeviceEnrollInput("DEV-A-F05-A-15", 5, "A", null).isEmpty());
    assertTrue(OperatorApp.validateDeviceEnrollInput("DEV-A-F05-A-15", 5, "A", "MySecret!123").isEmpty());
    assertTrue(OperatorApp.validateDeviceEnrollInput("ab", 5, "A", null).isPresent());
    assertTrue(OperatorApp.validateDeviceEnrollInput("DEV-A-F05-A-15", 0, "A", null).isPresent());
    assertTrue(OperatorApp.validateDeviceEnrollInput("DEV-A-F05-A-15", 5, "", null).isPresent());
    assertTrue(OperatorApp.validateDeviceEnrollInput("DEV-A-F05-A-15", 5, "A", "short").isPresent());

    // Effective secret resolution for Magic Link after enroll/rotate
    ObjectNode genReply = MAPPER.createObjectNode()
        .put("ok", true).put("generated", true).put("oneTimeSecret", "GenSecret12345678901234");
    assertEquals("GenSecret12345678901234", OperatorApp.resolveEffectiveSecret(genReply, ""));
    ObjectNode customReply = MAPPER.createObjectNode().put("ok", true).put("generated", false);
    assertEquals("AdminChosenSecret!1", OperatorApp.resolveEffectiveSecret(customReply, "AdminChosenSecret!1"));
    assertEquals("", OperatorApp.resolveEffectiveSecret(customReply, null));

    // Source checks for Admin tab UI wiring (non-blocking dialogs + magic link + audit actions)
    java.nio.file.Path sourcePath = java.nio.file.Path.of("src/main/java/aegis/client/OperatorApp.java");
    if (!java.nio.file.Files.exists(sourcePath)) {
      sourcePath = java.nio.file.Path.of("aegis-client/src/main/java/aegis/client/OperatorApp.java");
    }
    String src = java.nio.file.Files.readString(sourcePath);
    assertTrue(src.contains("+ Tạo tài khoản (User)"), "Admin tab must include + Tạo tài khoản (User) button");
    assertTrue(src.contains("Đổi quyền"), "Admin tab must include Đổi quyền button");
    assertTrue(src.contains("Đặt lại mật khẩu"), "Admin tab must include Đặt lại mật khẩu button");
    assertTrue(src.contains("Xoay secret"), "Admin tab must include Xoay secret button");
    assertTrue(src.contains("OperatorSession.buildWebClientMagicLink("),
        "OperatorApp must build copyable Web Client Magic Link via OperatorSession.buildWebClientMagicLink");
    assertTrue(src.contains("auditActionChoices()"), "auditActionBox must use auditActionChoices()");
  }

  @Test
  void phase2DbResetAndHwTestHelpersAuditChoicesAndUiWiringAreValid() throws Exception {
    List<String> auditChoices = OperatorApp.auditActionChoices();
    assertTrue(auditChoices.contains("DB_RESET"), "auditActionBox must include DB_RESET");
    assertTrue(auditChoices.contains("DEVICE_HW_TEST"), "auditActionBox must include DEVICE_HW_TEST");

    assertEquals(13, OperatorSession.HW_TEST_COMPONENTS.size());
    assertTrue(OperatorSession.HW_TEST_COMPONENTS.containsAll(List.of(
        "ALL", "LED_RED", "LED_YELLOW", "LED_GREEN", "LED_ALL", "RGB",
        "BUZZER", "TFT", "TOUCH", "BUTTONS", "SENSORS", "FLASH", "EXIT")));

    // Exact RESET confirmation guard
    assertTrue(OperatorApp.isResetConfirmationValid("RESET"));
    assertFalse(OperatorApp.isResetConfirmationValid(null));
    assertFalse(OperatorApp.isResetConfirmationValid(""));
    assertFalse(OperatorApp.isResetConfirmationValid("reset"));
    assertFalse(OperatorApp.isResetConfirmationValid(" RESET "));
    assertFalse(OperatorApp.isResetConfirmationValid("YES"));

    // HW Test outcome classification
    assertEquals("PASS", OperatorApp.classifyHwTestOutcome(
        MAPPER.createObjectNode().put("ok", true).put("passed", true)));
    assertEquals("FAIL", OperatorApp.classifyHwTestOutcome(
        MAPPER.createObjectNode().put("ok", true).put("passed", false)));
    assertEquals("OFFLINE", OperatorApp.classifyHwTestOutcome(
        MAPPER.createObjectNode().put("ok", false).put("code", "DEVICE_OFFLINE")));
    assertEquals("TIMEOUT", OperatorApp.classifyHwTestOutcome(
        MAPPER.createObjectNode().put("ok", false).put("code", "TIMEOUT")));
    assertEquals("BLOCKED", OperatorApp.classifyHwTestOutcome(
        MAPPER.createObjectNode().put("ok", false).put("code", "HW_TEST_BLOCKED")));
    assertEquals("ERROR", OperatorApp.classifyHwTestOutcome(null));

    // Telemetry + checklist report formatting
    ObjectNode details = MAPPER.createObjectNode()
        .put("ky026Do", 1)
        .put("ky026AoMv", 3134)
        .put("mq2AoMv", 420)
        .put("mq2BaselineMv", 390)
        .put("mq2DeltaMv", 30)
        .put("mq2Available", true)
        .put("flashOk", true)
        .put("flashUsedBytes", 12288)
        .put("flashTotalBytes", 3538944)
        .put("inboxCount", 3)
        .put("rssiDbm", -47)
        .put("freeHeap", 245784)
        .put("freePsram", 8371384)
        .put("touchCalibrated", true)
        .put("btnAck", 1)
        .put("btnSos", 1)
        .put("btnBoot", 1);
    ArrayNode items = details.putArray("items");
    items.addObject().put("component", "LED_ALL").put("passed", true).put("summary", "3 LEDs OK");
    items.addObject().put("component", "SENSORS").put("passed", true).put("summary", "KY-026 & MQ-2 OK");

    ObjectNode hwReply = MAPPER.createObjectNode()
        .put("ok", true)
        .put("passed", true)
        .put("deviceCode", "DEV-A-F05-A-01")
        .put("component", "ALL")
        .put("summary", "Auto-Test 7/7 PASS")
        .put("durationMs", 2841);
    hwReply.set("details", details);

    List<String> telemetry = OperatorApp.formatHwTelemetryLines(details);
    String joinedTelemetry = String.join("\n", telemetry);
    assertTrue(joinedTelemetry.contains("3134"), joinedTelemetry);
    assertTrue(joinedTelemetry.contains("420"), joinedTelemetry);
    assertTrue(joinedTelemetry.contains("-47"), joinedTelemetry);
    assertTrue(joinedTelemetry.contains("245784"), joinedTelemetry);

    String report = OperatorApp.formatHwTestReport(hwReply);
    assertTrue(report.contains("PASS"), report);
    assertTrue(report.contains("Auto-Test 7/7 PASS"), report);
    assertTrue(report.contains("LED_ALL"), report);
    assertTrue(report.contains("3134"), report);

    // Real ESP32-S3 firmware telemetry types (#40): string ky026Do ("LOW"|"HIGH") and boolean btnAck/btnSos/btnBoot (true=PRESSED, false=UP)
    ObjectNode espFlamePressed = MAPPER.createObjectNode()
        .put("ky026Do", "LOW")
        .put("ky026AoMv", 420)
        .put("btnAck", false)
        .put("btnSos", true)
        .put("btnBoot", false);
    String espFlameOut = String.join("\n", OperatorApp.formatHwTelemetryLines(espFlamePressed));
    assertTrue(espFlameOut.contains("DO=LOW (FLAME)"), "string ky026Do=\"LOW\" must render LOW (FLAME): " + espFlameOut);
    assertTrue(espFlameOut.contains("ACK=UP SOS=PRESSED BOOT=UP"),
        "boolean btnAck=false,btnSos=true,btnBoot=false must render ACK=UP SOS=PRESSED BOOT=UP: " + espFlameOut);

    ObjectNode espNormalIdle = MAPPER.createObjectNode()
        .put("ky026Do", "HIGH")
        .put("ky026AoMv", 3134)
        .put("btnAck", false)
        .put("btnSos", false)
        .put("btnBoot", true);
    String espNormalOut = String.join("\n", OperatorApp.formatHwTelemetryLines(espNormalIdle));
    assertTrue(espNormalOut.contains("DO=HIGH (OK)"), "string ky026Do=\"HIGH\" must render HIGH (OK): " + espNormalOut);
    assertTrue(espNormalOut.contains("ACK=UP SOS=UP BOOT=PRESSED"),
        "boolean btnBoot=true must render BOOT=PRESSED and false=UP: " + espNormalOut);

    // Also handle lowercase string, boolean ky026Do, textual buttons, and numeric active-low fallback
    ObjectNode mixedCompat = MAPPER.createObjectNode()
        .put("ky026Do", false)
        .put("btnAck", "PRESSED")
        .put("btnSos", "LOW")
        .put("btnBoot", 1);
    String mixedOut = String.join("\n", OperatorApp.formatHwTelemetryLines(mixedCompat));
    assertTrue(mixedOut.contains("DO=LOW (FLAME)"), mixedOut);
    assertTrue(mixedOut.contains("ACK=PRESSED SOS=PRESSED BOOT=UP"), mixedOut);

    ObjectNode kyBoolTrue = MAPPER.createObjectNode().put("ky026Do", true).put("ky026AoMv", 3100);
    assertTrue(String.join("\n", OperatorApp.formatHwTelemetryLines(kyBoolTrue)).contains("DO=HIGH (OK)"));

    // Source checks for Phase 2 UI wiring & non-blocking/factory invariants
    java.nio.file.Path sourcePath = java.nio.file.Path.of("src/main/java/aegis/client/OperatorApp.java");
    if (!java.nio.file.Files.exists(sourcePath)) {
      sourcePath = java.nio.file.Path.of("aegis-client/src/main/java/aegis/client/OperatorApp.java");
    }
    String src = java.nio.file.Files.readString(sourcePath);
    assertTrue(src.contains("Xóa sạch DB (Demo lại)"), "Admin tab must include Xóa sạch DB (Demo lại) button");
    assertTrue(src.contains("Test mạch Board"), "Admin tab must include Test mạch Board button");
    assertTrue(src.contains("Chạy Auto-Test All"), "HW test modal must include Chạy Auto-Test All button");
    assertTrue(src.contains("s.resetDatabase("), "OperatorApp must call OperatorSession.resetDatabase(...)");
    assertTrue(src.contains("s.runDeviceHwTest("), "OperatorApp must call OperatorSession.runDeviceHwTest(...)");
    assertEquals(1, countOccurrences(src, "new Button("), "all Buttons must still go through accentBtn()");
    assertEquals(1, countOccurrences(src, "new CheckBox("), "all CheckBoxes must still go through noMnemonicCheckBox()");
    assertFalse(src.contains(".showAndWait("), "OperatorApp must never call showAndWait()");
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
