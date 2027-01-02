package aegis.client;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Headless unit tests for OperatorApp's unified Admin Audit Log filters:
 * date preset UTC conversion, filter choices & wire payload builder,
 * severity summary parsing (with legacy fallback), and OWASP-safe CSV export.
 */
class OperatorAuditFilterTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Test
  void datePresetUtcConversionHandlesAllPresetsAndLocalTimezoneBoundaries() {
    ZoneId ict = ZoneId.of("Asia/Ho_Chi_Minh"); // UTC+07:00
    LocalDate friday = LocalDate.of(2026, 12, 25);

    // ALL -> open range (null bounds)
    OperatorApp.AuditDateRange all = OperatorApp.computeAuditDateRange("ALL", null, null, friday, ict);
    assertNull(all.fromDate());
    assertNull(all.toDate());
    assertNull(all.fromIso());
    assertNull(all.toIso());

    // TODAY -> 2026-12-25 00:00:00.000+07 .. 23:59:59.999+07
    OperatorApp.AuditDateRange today = OperatorApp.computeAuditDateRange("TODAY", null, null, friday, ict);
    assertEquals(LocalDate.of(2026, 12, 25), today.fromDate());
    assertEquals(LocalDate.of(2026, 12, 25), today.toDate());
    assertEquals("2026-12-24T17:00:00Z", today.fromIso());
    assertEquals("2026-12-25T16:59:59.999Z", today.toIso());

    // THIS_WEEK -> Monday 2026-12-21 .. Friday 2026-12-25
    OperatorApp.AuditDateRange week = OperatorApp.computeAuditDateRange("THIS_WEEK", null, null, friday, ict);
    assertEquals(LocalDate.of(2026, 12, 21), week.fromDate());
    assertEquals(LocalDate.of(2026, 12, 25), week.toDate());
    assertEquals("2026-12-20T17:00:00Z", week.fromIso());
    assertEquals("2026-12-25T16:59:59.999Z", week.toIso());

    // THIS_WEEK on Sunday 2026-12-27 -> still Monday 2026-12-21 .. Sunday 2026-12-27
    OperatorApp.AuditDateRange sundayWeek = OperatorApp.computeAuditDateRange(
        "THIS_WEEK", null, null, LocalDate.of(2026, 12, 27), ZoneId.of("UTC"));
    assertEquals(LocalDate.of(2026, 12, 21), sundayWeek.fromDate());
    assertEquals(LocalDate.of(2026, 12, 27), sundayWeek.toDate());
    assertEquals("2026-12-21T00:00:00Z", sundayWeek.fromIso());
    assertEquals("2026-12-27T23:59:59.999Z", sundayWeek.toIso());

    // THIS_MONTH -> 2026-12-01 .. 2026-12-25
    OperatorApp.AuditDateRange month = OperatorApp.computeAuditDateRange("THIS_MONTH", null, null, friday, ict);
    assertEquals(LocalDate.of(2026, 12, 1), month.fromDate());
    assertEquals(LocalDate.of(2026, 12, 25), month.toDate());
    assertEquals("2026-11-30T17:00:00Z", month.fromIso());
    assertEquals("2026-12-25T16:59:59.999Z", month.toIso());

    // LAST_7D -> 7 inclusive calendar days: 2026-12-19 .. 2026-12-25
    OperatorApp.AuditDateRange last7 = OperatorApp.computeAuditDateRange("LAST_7D", null, null, friday, ict);
    assertEquals(LocalDate.of(2026, 12, 19), last7.fromDate());
    assertEquals(LocalDate.of(2026, 12, 25), last7.toDate());
    assertEquals("2026-12-18T17:00:00Z", last7.fromIso());
    assertEquals("2026-12-25T16:59:59.999Z", last7.toIso());

    // LAST_30D -> 30 inclusive calendar days: 2026-11-26 .. 2026-12-25
    OperatorApp.AuditDateRange last30 = OperatorApp.computeAuditDateRange("LAST_30D", null, null, friday, ict);
    assertEquals(LocalDate.of(2026, 11, 26), last30.fromDate());
    assertEquals(LocalDate.of(2026, 12, 25), last30.toDate());
    assertEquals("2026-11-25T17:00:00Z", last30.fromIso());
    assertEquals("2026-12-25T16:59:59.999Z", last30.toIso());

    // CUSTOM normal range in UTC
    OperatorApp.AuditDateRange custom = OperatorApp.computeAuditDateRange(
        "CUSTOM", LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 20), friday, ZoneId.of("UTC"));
    assertEquals(LocalDate.of(2026, 12, 10), custom.fromDate());
    assertEquals(LocalDate.of(2026, 12, 20), custom.toDate());
    assertEquals("2026-12-10T00:00:00Z", custom.fromIso());
    assertEquals("2026-12-20T23:59:59.999Z", custom.toIso());

    // CUSTOM inverted dates -> auto-swapped so from <= to
    OperatorApp.AuditDateRange inverted = OperatorApp.computeAuditDateRange(
        "CUSTOM", LocalDate.of(2026, 12, 20), LocalDate.of(2026, 12, 10), friday, ZoneId.of("UTC"));
    assertEquals(LocalDate.of(2026, 12, 10), inverted.fromDate());
    assertEquals(LocalDate.of(2026, 12, 20), inverted.toDate());
    assertEquals("2026-12-10T00:00:00Z", inverted.fromIso());
    assertEquals("2026-12-20T23:59:59.999Z", inverted.toIso());

    // CUSTOM half-open bounds
    OperatorApp.AuditDateRange fromOnly = OperatorApp.computeAuditDateRange(
        "CUSTOM", LocalDate.of(2026, 12, 15), null, friday, ZoneId.of("UTC"));
    assertEquals("2026-12-15T00:00:00Z", fromOnly.fromIso());
    assertNull(fromOnly.toIso());

    OperatorApp.AuditDateRange toOnly = OperatorApp.computeAuditDateRange(
        "CUSTOM", null, LocalDate.of(2026, 12, 15), friday, ZoneId.of("UTC"));
    assertNull(toOnly.fromIso());
    assertEquals("2026-12-15T23:59:59.999Z", toOnly.toIso());
  }

  @Test
  void auditFilterChoicesAndStateBuilderMatchUnifiedContract() {
    List<String> presetCodes = OperatorApp.auditTimePresetChoices().stream()
        .map(OperatorApp.FilterChoice::code).toList();
    assertEquals(List.of("ALL", "TODAY", "THIS_WEEK", "THIS_MONTH", "LAST_7D", "LAST_30D", "CUSTOM"),
        presetCodes);

    List<String> incidentCodes = OperatorApp.auditIncidentTypeChoices().stream()
        .map(OperatorApp.FilterChoice::code).toList();
    assertEquals(List.of("ALL", "FIRE", "GAS_LEAK", "EVAC_SOS", "SECURITY",
            "INFRASTRUCTURE", "ALL_CLEAR", "OFFSITE", "ADMIN_SECURITY"),
        incidentCodes);
    // Labels must be readable Vietnamese strings
    assertTrue(OperatorApp.auditIncidentTypeChoices().stream()
        .filter(c -> "FIRE".equals(c.code())).findFirst().orElseThrow().label().contains("Cháy"));

    List<String> severityCodes = OperatorApp.auditSeverityChoices().stream()
        .map(OperatorApp.FilterChoice::code).toList();
    assertEquals(List.of("ALL", "CRITICAL", "EMERGENCY", "WARNING", "INFO"), severityCodes);

    List<String> floorChoices = OperatorApp.auditFloorFilterChoices();
    assertEquals(11, floorChoices.size());
    assertEquals("Tất cả", floorChoices.get(0));
    assertEquals("Tầng 1", floorChoices.get(1));
    assertEquals("Tầng 10", floorChoices.get(10));
    assertNull(OperatorApp.parseAuditFloorFilter("Tất cả"));
    assertNull(OperatorApp.parseAuditFloorFilter(null));
    assertEquals(Integer.valueOf(5), OperatorApp.parseAuditFloorFilter("Tầng 5"));
    assertEquals(Integer.valueOf(10), OperatorApp.parseAuditFloorFilter("Tầng 10"));

    List<String> actions = OperatorApp.auditActionChoices();
    assertTrue(actions.containsAll(List.of(
        "ALL", "PUBLISH", "UPDATE", "CANCEL", "OFFSITE_DISPATCH", "OFFSITE_CONFIG_UPDATED",
        "SENSOR_AUTO_ESCALATED", "MANUAL_EVAC_BROADCAST", "REPORT_STATUS_UPDATE",
        "SYSTEM_MODE_UPDATE", "SENSOR_POLICY_UPDATE", "DB_RESET", "DEVICE_HW_TEST")));

    assertEquals(List.of("ALL", "OK", "FORBIDDEN", "DENIED", "FAILED", "PARTIAL", "TIMEOUT", "CONFLICT", "DUPLICATE"),
        OperatorApp.auditOutcomeChoices());

    // Build full filter state and verify wire payload
    OperatorApp.AuditFilterState state = OperatorApp.buildAuditFilterState(
        100, 20, "OFFSITE_DISPATCH", "PARTIAL", "  F05-A  ",
        "TODAY", null, null, LocalDate.of(2026, 12, 25), ZoneId.of("UTC"),
        "FIRE", "CRITICAL", "Tầng 5", true);
    ObjectNode payload = state.toWirePayload();
    assertEquals("AUDIT", payload.path("kind").asText());
    assertEquals(100, payload.path("limit").asInt());
    assertEquals(20, payload.path("offset").asInt());
    assertEquals("OFFSITE_DISPATCH", payload.path("action").asText());
    assertEquals("PARTIAL", payload.path("outcome").asText());
    assertEquals("F05-A", payload.path("query").asText());
    assertEquals("2026-12-25T00:00:00Z", payload.path("from").asText());
    assertEquals("2026-12-25T23:59:59.999Z", payload.path("to").asText());
    assertEquals("FIRE", payload.path("incidentType").asText());
    assertEquals("CRITICAL", payload.path("severity").asText());
    assertEquals(5, payload.path("floorNumber").asInt());
    assertTrue(payload.path("excludeDuplicates").asBoolean());
  }

  @Test
  void auditRowParsingAndSeveritySummarySupportServerCountsAndLegacyFallback() {
    // 1. Upgraded server reply with severityCounts, dbTotalCount, severity, incidentType, detail
    ObjectNode modern = MAPPER.createObjectNode()
        .put("ok", true)
        .put("dbTotalCount", 42)
        .put("offset", 0);
    modern.putObject("severityCounts")
        .put("CRITICAL", 7)
        .put("EMERGENCY", 4)
        .put("WARNING", 11)
        .put("INFO", 20);
    ArrayNode modernRows = modern.putArray("audit");
    modernRows.addObject()
        .put("seqNo", 101)
        .put("occurredAt", "2026-12-25T08:00:00Z")
        .put("severity", "CRITICAL")
        .put("incidentType", "FIRE")
        .put("actor", "admin")
        .put("action", "PUBLISH")
        .put("scope", "F05-A")
        .put("outcome", "OK")
        .put("detail", "Cháy phòng máy chủ tầng 5")
        .put("hash", "abcdef0123456789")
        .put("prevHash", "000011112222");

    List<OperatorApp.AuditRow> parsedModern = OperatorApp.parseAuditRows(modern);
    assertEquals(1, parsedModern.size());
    OperatorApp.AuditRow r0 = parsedModern.get(0);
    assertEquals("101", r0.seqNo());
    assertEquals("CRITICAL", r0.severity());
    assertEquals("FIRE", r0.incidentType());
    assertEquals("Cháy phòng máy chủ tầng 5", r0.detail());
    assertEquals("abcdef0123456789", r0.hash());

    OperatorApp.AuditSeveritySummary sumModern = OperatorApp.extractAuditSeveritySummary(modern, parsedModern);
    assertEquals(42, sumModern.totalMatched());
    assertEquals(1, sumModern.shownCount());
    assertEquals(7, sumModern.critical());
    assertEquals(4, sumModern.emergency());
    assertEquals(11, sumModern.warning());
    assertEquals(20, sumModern.info());

    // 2. Legacy server reply omitting severityCounts, dbTotalCount, severity, incidentType
    ObjectNode legacy = MAPPER.createObjectNode().put("ok", true);
    ArrayNode legacyRows = legacy.putArray("audit");
    legacyRows.addObject()
        .put("occurredAt", "2026-12-25T08:01:00Z")
        .put("actor", "floor7")
        .put("action", "PUBLISH")
        .put("scope", "F05-A")
        .put("outcome", "FORBIDDEN");
    legacyRows.addObject()
        .put("occurredAt", "2026-12-25T08:02:00Z")
        .put("actor", "DEV-A-F05-A-01")
        .put("action", "DEVICE_SOS")
        .put("scope", "F05-A")
        .put("outcome", "OK");
    legacyRows.addObject()
        .put("occurredAt", "2026-12-25T08:03:00Z")
        .put("actor", "system")
        .put("action", "OFFSITE_DISPATCH")
        .put("scope", "BLD-A")
        .put("outcome", "PARTIAL");
    legacyRows.addObject()
        .put("occurredAt", "2026-12-25T08:04:00Z")
        .put("actor", "admin")
        .put("action", "ACK_USER")
        .put("scope", "ALT-1")
        .put("outcome", "OK");

    List<OperatorApp.AuditRow> parsedLegacy = OperatorApp.parseAuditRows(legacy);
    assertEquals(4, parsedLegacy.size());
    assertEquals("CRITICAL", parsedLegacy.get(0).severity());
    assertEquals("EMERGENCY", parsedLegacy.get(1).severity());
    assertEquals("EVAC_SOS", parsedLegacy.get(1).incidentType());
    assertEquals("WARNING", parsedLegacy.get(2).severity());
    assertEquals("OFFSITE", parsedLegacy.get(2).incidentType());
    assertEquals("INFO", parsedLegacy.get(3).severity());

    OperatorApp.AuditSeveritySummary sumLegacy = OperatorApp.extractAuditSeveritySummary(legacy, parsedLegacy);
    assertEquals(4, sumLegacy.totalMatched());
    assertEquals(4, sumLegacy.shownCount());
    assertEquals(1, sumLegacy.critical());
    assertEquals(1, sumLegacy.emergency());
    assertEquals(1, sumLegacy.warning());
    assertEquals(1, sumLegacy.info());
  }

  @Test
  void csvEscapingPreventsFormulaInjectionAndFollowsRfc4180() {
    assertEquals("", OperatorApp.escapeCsvCell(null));
    assertEquals("", OperatorApp.escapeCsvCell(""));
    assertEquals("plain_text", OperatorApp.escapeCsvCell("plain_text"));
    assertEquals("\"hello, world\"", OperatorApp.escapeCsvCell("hello, world"));
    assertEquals("\"say \"\"khẩn\"\"\"", OperatorApp.escapeCsvCell("say \"khẩn\""));
    assertEquals("\"line1\nline2\"", OperatorApp.escapeCsvCell("line1\nline2"));

    // Direct formula triggers: =, +, -, @, \t, \r
    assertEquals("'=SUM(A1:A2)", OperatorApp.escapeCsvCell("=SUM(A1:A2)"));
    assertEquals("'+1+1", OperatorApp.escapeCsvCell("+1+1"));
    assertEquals("'-2+3", OperatorApp.escapeCsvCell("-2+3"));
    assertEquals("'@CMD|' /C calc'!A0", OperatorApp.escapeCsvCell("@CMD|' /C calc'!A0"));
    assertEquals("'\t=1+1", OperatorApp.escapeCsvCell("\t=1+1"));
    assertEquals("\"'\r=1+1\"", OperatorApp.escapeCsvCell("\r=1+1"));

    // Whitespace-prefixed formula injection (SRV-15)
    assertEquals("\"'  =HYPERLINK(\"\"http://evil\"\")\"",
        OperatorApp.escapeCsvCell("  =HYPERLINK(\"http://evil\")"));
    assertEquals("'  -1+1", OperatorApp.escapeCsvCell("  -1+1"));
    assertEquals("' +cmd", OperatorApp.escapeCsvCell(" +cmd"));
    assertEquals("' @SUM(1)", OperatorApp.escapeCsvCell(" @SUM(1)"));

    // Full CSV build with exact 11-column header and formula neutralization
    OperatorApp.AuditRow row = new OperatorApp.AuditRow(
        "12", "2026-12-25T08:00:00Z", "CRITICAL", "FIRE",
        "=evil_actor", "PUBLISH", "F05-A", "OK",
        "Cháy, \"tầng 5\" +cmd", "abcd1234", "0000aaaa");
    String csv = OperatorApp.buildAuditCsv(List.of(row));
    String[] lines = csv.split("\r\n");
    assertEquals(2, lines.length);
    assertEquals("seq_no,occurred_at,severity,incident_type,outcome,action,actor,scope,detail,sha256_hash,prev_hash",
        lines[0]);
    assertEquals(
        "12,2026-12-25T08:00:00Z,CRITICAL,FIRE,OK,PUBLISH,'=evil_actor,F05-A,\"Cháy, \"\"tầng 5\"\" +cmd\",abcd1234,0000aaaa",
        lines[1]);
  }

  @Test
  void operatorAppAuditUiWiringPreservesNonBlockingAndMnemonicInvariants() throws Exception {
    Path sourcePath = Path.of("src/main/java/aegis/client/OperatorApp.java");
    if (!Files.exists(sourcePath)) {
      sourcePath = Path.of("aegis-client/src/main/java/aegis/client/OperatorApp.java");
    }
    String src = Files.readString(sourcePath);

    // Search debounce 300ms + DatePickers + controls + columns
    assertTrue(src.contains("Duration.millis(300)"), "audit search must use 300ms PauseTransition debounce");
    assertTrue(src.contains("DatePicker"), "audit panel must include From/To DatePickers");
    assertTrue(src.contains("Ẩn tin trùng (DUPLICATE)"), "audit panel must include exclude-duplicates checkbox");
    assertTrue(src.contains("Đặt lại bộ lọc"), "audit panel must include Reset filters button");
    assertTrue(src.contains("Xuất CSV"), "audit panel must include Export CSV button");
    assertTrue(src.contains("FileChooser"), "CSV export must support FileChooser");
    assertTrue(src.contains("Mức độ"), "audit table must display Mức độ column");
    assertTrue(src.contains("Loại sự cố"), "audit table must display Loại sự cố column");
    assertTrue(src.contains("Chi tiết"), "audit table must display Chi tiết column");
    assertTrue(src.contains("s.adminAudit("), "OperatorApp must invoke OperatorSession.adminAudit(...)");
    assertFalse(src.contains(".showAndWait("), "OperatorApp must never use blocking showAndWait()");
  }
}
