package aegis.server;

import aegis.persistence.AuditRepo;
import aegis.protocol.Envelope;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration tests for the unified portable Audit Log filter engine
 * ({@link ServerStore.AuditFilter}, {@code ADMIN_QUERY(AUDIT)},
 * {@code GET /api/admin/audit}, and {@code GET /api/admin/audit/export.csv}).
 */
class AuditFilterQueryTest {

  private Path tmp;
  private AegisServer server;
  private HttpClient http;

  @BeforeEach
  void start() throws Exception {
    tmp = Files.createTempDirectory("aegis-audit-filter");
    server = new AegisServer(ServerConfig.builder(tmp.resolve("aegis.db"),
            TestSupport.generateKeystore(tmp), "changeit")
        .tlsPort(0).tlsBindHost("127.0.0.1")
        .wsPort(0).bridge(0)
        .devicesPerZone(1)
        .argon2(1, 4096, 1)
        .build());
    server.start();
    http = HttpClient.newHttpClient();
  }

  @AfterEach
  void stop() {
    if (server != null) server.close();
  }

  private String bridgeBase() {
    return "http://127.0.0.1:" + server.bridgePort();
  }

  private String loginAdminBridge() throws Exception {
    HttpResponse<String> res = http.send(HttpRequest.newBuilder(URI.create(bridgeBase() + "/api/admin/login"))
        .header("Content-Type", "application/json")
        .header("Origin", "http://localhost:5173")
        .POST(HttpRequest.BodyPublishers.ofString(Json.write(
            Json.obj().put("username", "admin").put("password", "admin-demo-secret")))).build(),
        HttpResponse.BodyHandlers.ofString());
    assertEquals(200, res.statusCode(), res.body());
    return Json.MAPPER.readTree(res.body()).path("token").asText();
  }

  private HttpResponse<String> getBridge(String path, String token) throws Exception {
    HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(bridgeBase() + path)).GET();
    if (token != null) b.header("Authorization", "Bearer " + token);
    return http.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
  }

  @Test
  void filtersByTimeRangeIncidentTypeSeverityFloorQueryAndExportsSafeCsv() throws Exception {
    // Seed multi-day historical audit rows cleanly via AuditRepo with fixed Clocks so SHA-256 chain stays VALID!
    Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
    Instant daysAgo45 = now.minus(45, ChronoUnit.DAYS);
    Instant daysAgo20 = now.minus(20, ChronoUnit.DAYS);
    Instant daysAgo5 = now.minus(5, ChronoUnit.DAYS);

    new AuditRepo(server.db(), Clock.fixed(daysAgo45, ZoneOffset.UTC)).append(
        null, "PUBLISH", "AEGIS-BLD-A", "OK", "corr-45d",
        Json.write(Json.obj().put("category", "FIRE").put("priority", "CRITICAL")
            .put("title", "Old Fire 45d").put("floorNumber", 1).put("zoneCode", "F01-A")));

    new AuditRepo(server.db(), Clock.fixed(daysAgo20, ZoneOffset.UTC)).append(
        null, "PUBLISH", "AEGIS-BLD-A", "OK", "corr-20d",
        Json.write(Json.obj().put("category", "GAS_LEAK").put("priority", "EMERGENCY")
            .put("title", "Gas Floor 10 20d").put("floorNumber", 10).put("zoneCode", "F10-B")));

    new AuditRepo(server.db(), Clock.fixed(daysAgo5, ZoneOffset.UTC)).append(
        null, "PUBLISH", "AEGIS-BLD-A", "OK", "corr-5d",
        Json.write(Json.obj().put("category", "SECURITY").put("priority", "EMERGENCY")
            .put("title", "Security Floor 3 5d").put("floorNumber", 3).put("zoneCode", "F03-C")));

    new AuditRepo(server.db(), Clock.fixed(daysAgo5.plusSeconds(10), ZoneOffset.UTC)).append(
        null, "OFFSITE_DISPATCH", "F05-A", "PARTIAL", "corr-off-5d",
        Json.write(Json.obj().put("eventKind", "ALERT_PUBLISH").put("category", "FIRE")
            .put("priority", "INFO").put("floorNumber", 5).put("zoneCode", "F05-A")
            .put("note", "=CMD|' /C calc'!A0"))); // CSV formula injection probe!

    // Also generate live alerts/updates/cancels/SOS/Facility/RBAC denial today via TLS
    try (TestTlsClient admin = new TestTlsClient(server.tlsPort(), true, true);
         TestTlsClient secops = new TestTlsClient(server.tlsPort(), true, true);
         TestTlsClient dev = new TestTlsClient(server.tlsPort(), true, true)) {
      admin.request("HELLO", Json.obj().put("clientType", "OPERATOR"), 5000);
      assertTrue(admin.request("AUTH_OPERATOR",
          Json.obj().put("username", "admin").put("password", "admin-demo-secret"), 8000)
          .payload().path("ok").asBoolean());

      secops.request("HELLO", Json.obj().put("clientType", "OPERATOR"), 5000);
      assertTrue(secops.request("AUTH_OPERATOR",
          Json.obj().put("username", "secops").put("password", "secops-demo-secret"), 8000)
          .payload().path("ok").asBoolean());
      // Trigger FORBIDDEN audit row
      assertEquals("FORBIDDEN", secops.request("ADMIN_QUERY", Json.obj().put("kind", "USERS"), 5000)
          .payload().path("code").asText());

      dev.request("HELLO", Json.obj().put("clientType", "DEVICE").put("deviceId", "DEV-A-F05-A-01"), 5000);
      Envelope devAuth = dev.request("AUTH_DEVICE",
          Json.obj().put("deviceCode", "DEV-A-F05-A-01").put("credential", "device-demo-secret"), 8000);
      String devId = devAuth.payload().path("deviceId").asText();

      // Today: FIRE CRITICAL on Floor 5 -> UPDATE -> CANCEL
      Envelope firePub = admin.request("ALERT_PUBLISH", Json.obj()
          .put("requestId", "af-fire-5")
          .put("floorNumber", 5).put("zoneCode", "A")
          .put("category", "FIRE").put("priority", "CRITICAL")
          .put("title", "Cháy phòng máy tầng 5").put("instruction", "Sơ tán ngay")
          .put("simulation", true), 8000);
      assertTrue(firePub.payload().path("ok").asBoolean());
      String fireId = firePub.payload().path("alertId").asText();

      assertTrue(admin.request("ALERT_UPDATE", Json.obj()
          .put("requestId", "af-fire-5-upd").put("alertId", fireId)
          .put("title", "Cháy tầng 5 — Đang xử lý"), 8000).payload().path("ok").asBoolean());

      assertTrue(admin.request("ALERT_CANCEL", Json.obj()
          .put("requestId", "af-fire-5-cancel").put("alertId", fireId)
          .put("reason", "Đã an toàn"), 8000).payload().path("ok").asBoolean());

      // Today: POWER_OUTAGE WARNING on Floor 7
      assertTrue(admin.request("ALERT_PUBLISH", Json.obj()
          .put("requestId", "af-pwr-7")
          .put("floorNumber", 7).put("zoneCode", "B")
          .put("category", "POWER_OUTAGE").put("priority", "WARNING")
          .put("title", "Mất điện cục bộ tầng 7").put("instruction", "Chuyển sang UPS")
          .put("simulation", true), 8000).payload().path("ok").asBoolean());

      // Today: ALL_CLEAR INFO
      assertTrue(admin.request("ALERT_PUBLISH", Json.obj()
          .put("requestId", "af-ac")
          .put("category", "ALL_CLEAR").put("priority", "INFO")
          .put("title", "ĐÃ AN TOÀN").put("instruction", "Quay lại làm việc")
          .put("simulation", true), 8000).payload().path("ok").asBoolean());

      // Today: SOS + FACILITY from Floor 5
      assertTrue(dev.request("DEVICE_SOS", Json.obj()
          .put("deviceId", devId).put("reportType", "SOS").put("kind", "SOS")
          .put("note", "SOS tầng 5"), 8000).payload().path("ok").asBoolean());
      assertTrue(dev.request("DEVICE_SOS", Json.obj()
          .put("deviceId", devId).put("reportType", "FACILITY")
          .put("category", "NET_OUTAGE").put("note", "Mất mạng LAN phòng 5A"), 8000)
          .payload().path("ok").asBoolean());

      // Verify AlertService enriched PUBLISH/UPDATE/CANCEL audit payloads with category/priority/title/floorNumber/zoneCode
      try (Connection c = server.db().open();
           Statement s = c.createStatement();
           ResultSet rs = s.executeQuery(
               "SELECT action, payload_json FROM audit_events WHERE action IN ('PUBLISH','UPDATE','CANCEL') AND payload_json LIKE '%" + fireId + "%'")) {
        int found = 0;
        while (rs.next()) {
          JsonNode pj = Json.MAPPER.readTree(rs.getString(2));
          assertEquals("FIRE", pj.path("category").asText(), rs.getString(1));
          assertEquals("CRITICAL", pj.path("priority").asText(), rs.getString(1));
          assertFalse(pj.path("title").asText("").isBlank(), rs.getString(1));
          assertEquals(5, pj.path("floorNumber").asInt(), rs.getString(1));
          assertEquals("F05-A", pj.path("zoneCode").asText(), rs.getString(1));
          found++;
        }
        assertEquals(3, found, "expected enriched PUBLISH, UPDATE, CANCEL audit rows");
      }

      // 1. Time range filter: last 7 days must exclude 20d and 45d rows
      String from7d = now.minus(7, ChronoUnit.DAYS).toString();
      Envelope last7 = admin.request("ADMIN_QUERY", Json.obj()
          .put("kind", "AUDIT").put("from", from7d).put("limit", 100), 8000);
      assertTrue(last7.payload().path("ok").asBoolean(), last7.payload().toString());
      String last7Str = Json.write(last7.payload().path("audit"));
      assertFalse(last7Str.contains("Old Fire 45d"));
      assertFalse(last7Str.contains("Gas Floor 10 20d"));
      assertTrue(last7Str.contains("Security Floor 3 5d"));

      // Verify severityCounts sums to dbTotalCount even when limit truncates returned rows
      Envelope paged = admin.request("ADMIN_QUERY", Json.obj()
          .put("kind", "AUDIT").put("limit", 2), 8000);
      assertTrue(paged.payload().path("ok").asBoolean());
      JsonNode sc = paged.payload().path("severityCounts");
      int scSum = sc.path("CRITICAL").asInt() + sc.path("EMERGENCY").asInt()
          + sc.path("WARNING").asInt() + sc.path("INFO").asInt();
      assertEquals(paged.payload().path("dbTotalCount").asInt(), scSum,
          "severityCounts must cover FULL filtered DB set, not just current page");
      assertEquals(2, paged.payload().path("audit").size());
      for (JsonNode row : paged.payload().path("audit")) {
        assertFalse(row.path("severity").asText("").isBlank());
        assertFalse(row.path("incidentType").asText("").isBlank());
      }

      // 2. Floor 1 vs Floor 10 isolation (critical edge case: floorNumber=1 must NOT match floorNumber=10!)
      Envelope f1 = admin.request("ADMIN_QUERY", Json.obj()
          .put("kind", "AUDIT").put("floorNumber", 1).put("incidentType", "FIRE"), 8000);
      assertTrue(f1.payload().path("ok").asBoolean());
      assertEquals(1, f1.payload().path("dbTotalCount").asInt(), f1.payload().toString());
      assertTrue(Json.write(f1.payload()).contains("Old Fire 45d"));
      assertFalse(Json.write(f1.payload()).contains("Gas Floor 10 20d"));

      Envelope f10 = admin.request("ADMIN_QUERY", Json.obj()
          .put("kind", "AUDIT").put("floorNumber", 10), 8000);
      assertTrue(f10.payload().path("ok").asBoolean());
      assertEquals(1, f10.payload().path("dbTotalCount").asInt(), f10.payload().toString());
      assertTrue(Json.write(f10.payload()).contains("Gas Floor 10 20d"));
      assertEquals("GAS_LEAK", f10.payload().path("audit").get(0).path("incidentType").asText());
      assertEquals("EMERGENCY", f10.payload().path("audit").get(0).path("severity").asText());

      // 3. Test every incidentType filter
      for (String it : List.of("FIRE", "GAS_LEAK", "EVAC_SOS", "SECURITY",
          "INFRASTRUCTURE", "ALL_CLEAR", "OFFSITE", "ADMIN_SECURITY")) {
        Envelope res = admin.request("ADMIN_QUERY", Json.obj()
            .put("kind", "AUDIT").put("incidentType", it).put("limit", 100), 8000);
        assertTrue(res.payload().path("ok").asBoolean(), it + ": " + res.payload());
        assertTrue(res.payload().path("dbTotalCount").asInt() >= 1,
            "expected >= 1 row for incidentType=" + it);
        for (JsonNode row : res.payload().path("audit")) {
          assertEquals(it, row.path("incidentType").asText(), "row mismatch for " + it + ": " + row);
        }
      }

      // 4. Test every severity filter
      for (String sev : List.of("CRITICAL", "EMERGENCY", "WARNING", "INFO")) {
        Envelope res = admin.request("ADMIN_QUERY", Json.obj()
            .put("kind", "AUDIT").put("severity", sev).put("limit", 100), 8000);
        assertTrue(res.payload().path("ok").asBoolean(), sev + ": " + res.payload());
        assertTrue(res.payload().path("dbTotalCount").asInt() >= 1,
            "expected >= 1 row for severity=" + sev);
        for (JsonNode row : res.payload().path("audit")) {
          assertEquals(sev, row.path("severity").asText(), "row mismatch for " + sev + ": " + row);
        }
      }

      // 5. Invalid ISO-8601 `from` / `to`, invalid `incidentType`, invalid `severity` -> BAD_REQUEST
      Envelope badFrom = admin.request("ADMIN_QUERY", Json.obj()
          .put("kind", "AUDIT").put("from", "not-an-iso-timestamp"), 5000);
      assertFalse(badFrom.payload().path("ok").asBoolean());
      assertEquals("BAD_REQUEST", badFrom.payload().path("code").asText());

      Envelope badType = admin.request("ADMIN_QUERY", Json.obj()
          .put("kind", "AUDIT").put("incidentType", "ALIEN_INVASION"), 5000);
      assertFalse(badType.payload().path("ok").asBoolean());
      assertEquals("BAD_REQUEST", badType.payload().path("code").asText());

      Envelope badSev = admin.request("ADMIN_QUERY", Json.obj()
          .put("kind", "AUDIT").put("severity", "SUPER_DUPER"), 5000);
      assertFalse(badSev.payload().path("ok").asBoolean());
      assertEquals("BAD_REQUEST", badSev.payload().path("code").asText());
    }

    // 6. WebBridge REST GET /api/admin/audit & GET /api/admin/audit/export.csv
    String adminToken = loginAdminBridge();
    assertEquals(401, getBridge("/api/admin/audit/export.csv", null).statusCode());

    String encFrom = URLEncoder.encode(daysAgo5.minusSeconds(60).toString(), StandardCharsets.UTF_8);
    String encTo = URLEncoder.encode(now.plusSeconds(60).toString(), StandardCharsets.UTF_8);
    HttpResponse<String> restAudit = getBridge(
        "/api/admin/audit?incidentType=FIRE&severity=CRITICAL&floorNumber=5&from=" + encFrom + "&to=" + encTo,
        adminToken);
    assertEquals(200, restAudit.statusCode(), restAudit.body());
    JsonNode restJson = Json.MAPPER.readTree(restAudit.body());
    assertTrue(restJson.path("ok").asBoolean());
    assertTrue(restJson.path("dbTotalCount").asInt() >= 2, restAudit.body());
    assertTrue(restJson.path("severityCounts").path("CRITICAL").asInt() >= 2);
    for (JsonNode r : restJson.path("audit")) {
      assertEquals("FIRE", r.path("incidentType").asText());
      assertEquals("CRITICAL", r.path("severity").asText());
    }

    // Invalid from on REST returns 400
    assertEquals(400, getBridge("/api/admin/audit?from=bad-date", adminToken).statusCode());
    assertEquals(400, getBridge("/api/admin/audit/export.csv?from=bad-date", adminToken).statusCode());

    // CSV export with OFFSITE filter verifies exact header + formula-injection neutralization
    HttpResponse<String> csvRes = getBridge("/api/admin/audit/export.csv?incidentType=OFFSITE", adminToken);
    assertEquals(200, csvRes.statusCode(), csvRes.body());
    assertTrue(csvRes.headers().firstValue("Content-Type").orElse("").contains("text/csv"));
    assertEquals("nosniff", csvRes.headers().firstValue("X-Content-Type-Options").orElse(""));
    String[] lines = csvRes.body().split("\r?\n");
    assertTrue(lines.length >= 2, "expected header + >= 1 OFFSITE CSV row: " + csvRes.body());
    assertEquals("seq_no,occurred_at,severity,incident_type,outcome,action,actor,scope,detail,sha256_hash,prev_hash",
        lines[0]);
    // Formula payload `=CMD|...` appears inside detail cell (note=...) — check both raw formula & direct cell escaping
    assertTrue(lines[1].contains(",WARNING,OFFSITE,PARTIAL,OFFSITE_DISPATCH,"), lines[1]);
    // Direct formula-injection test when detail/scope itself starts with '='
    new AuditRepo(server.db()).append(null, "OFFSITE_DISPATCH", "=SUM(A1:A2)", "OK", "corr-csv-inj",
        Json.write(Json.obj().put("eventKind", "OFFSITE_TEST").put("priority", "INFO")));
    HttpResponse<String> csvInj = getBridge("/api/admin/audit/export.csv?incidentType=OFFSITE", adminToken);
    assertEquals(200, csvInj.statusCode());
    assertTrue(csvInj.body().contains("'=SUM(A1:A2)"), "formula-injection scope must be escaped with leading quote");
    assertFalse(csvInj.body().contains(",=SUM(A1:A2),"), "raw unescaped formula must never appear in CSV cell");

    // Verify 26 tables + valid SHA-256 chain
    try (Connection c = server.db().open();
         Statement s = c.createStatement();
         ResultSet rs = s.executeQuery(
             "SELECT COUNT(*) FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%'")) {
      assertTrue(rs.next());
      assertEquals(26, rs.getInt(1));
    }
    AuditRepo.ChainVerification chain = server.verifyAuditChain();
    assertTrue(chain.valid(), "audit chain must remain valid: " + chain.reason());
  }

  @Test
  void excludeDuplicatesAndRevokedAdminCsvExportDenied() throws Exception {
    String adminToken = loginAdminBridge();

    // Seed a DUPLICATE row and verify excludeDuplicates=true hides it from both audit[] and severityCounts
    new AuditRepo(server.db()).append(null, "DEVICE_SOS", "F05-A", "DUPLICATE", "corr-dup-1",
        Json.write(Json.obj().put("reportType", "SOS").put("note", "dup-marker-xyz")));

    HttpResponse<String> withDup = getBridge("/api/admin/audit?query=dup-marker-xyz", adminToken);
    assertEquals(200, withDup.statusCode(), withDup.body());
    assertEquals(1, Json.MAPPER.readTree(withDup.body()).path("dbTotalCount").asInt());

    HttpResponse<String> noDup = getBridge("/api/admin/audit?query=dup-marker-xyz&excludeDuplicates=true", adminToken);
    assertEquals(200, noDup.statusCode(), noDup.body());
    JsonNode noDupJson = Json.MAPPER.readTree(noDup.body());
    assertEquals(0, noDupJson.path("dbTotalCount").asInt());
    assertEquals(0, noDupJson.path("severityCounts").path("EMERGENCY").asInt());

    // Create a second admin, log in via bridge, then disable that admin -> export.csv MUST be rejected!
    HttpResponse<String> createRes = http.send(
        HttpRequest.newBuilder(URI.create(bridgeBase() + "/api/admin/users/create"))
            .header("Content-Type", "application/json")
            .header("Origin", "http://localhost:5173")
            .header("Authorization", "Bearer " + adminToken)
            .POST(HttpRequest.BodyPublishers.ofString(Json.write(
                Json.obj().put("username", "admin2").put("role", "SYSTEM_ADMIN")
                    .put("password", "admin2-secret-pass")))).build(),
        HttpResponse.BodyHandlers.ofString());
    assertEquals(200, createRes.statusCode(), createRes.body());

    HttpResponse<String> login2 = http.send(
        HttpRequest.newBuilder(URI.create(bridgeBase() + "/api/admin/login"))
            .header("Content-Type", "application/json")
            .header("Origin", "http://localhost:5173")
            .POST(HttpRequest.BodyPublishers.ofString(Json.write(
                Json.obj().put("username", "admin2").put("password", "admin2-secret-pass")))).build(),
        HttpResponse.BodyHandlers.ofString());
    assertEquals(200, login2.statusCode(), login2.body());
    String admin2Token = Json.MAPPER.readTree(login2.body()).path("token").asText();
    assertEquals(200, getBridge("/api/admin/audit/export.csv", admin2Token).statusCode());

    // Disable admin2 -> its Bearer session is immediately rejected on export.csv
    HttpResponse<String> disableRes = http.send(
        HttpRequest.newBuilder(URI.create(bridgeBase() + "/api/admin/users/toggle"))
            .header("Content-Type", "application/json")
            .header("Origin", "http://localhost:5173")
            .header("Authorization", "Bearer " + adminToken)
            .POST(HttpRequest.BodyPublishers.ofString(Json.write(
                Json.obj().put("username", "admin2").put("enabled", false)))).build(),
        HttpResponse.BodyHandlers.ofString());
    assertEquals(200, disableRes.statusCode(), disableRes.body());

    HttpResponse<String> revokedCsv = getBridge("/api/admin/audit/export.csv", admin2Token);
    assertTrue(revokedCsv.statusCode() == 401 || revokedCsv.statusCode() == 403,
        "revoked admin must be denied CSV export, got HTTP " + revokedCsv.statusCode());
  }
}
