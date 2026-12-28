package aegis.server;

import aegis.persistence.AuditRepo;
import aegis.persistence.Db;
import aegis.protocol.Envelope;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Clock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * TDD suite for ADR-0005: two-tier SOS Report vs Facility Report over additive EBSP/2.0
 * (DEVICE_SOS + REPORT_LIST + REPORT_STATUS_UPDATE + REPORT_UPDATE), 26-table parity,
 * SHA-256 audit hash-chain persistence across restarts, ScopedRBAC, and WebBridgeServer.
 */
class FacilityReportProtocolTest {

  private Path tmp;
  private Path dbPath;
  private Path ksPath;
  private AegisServer server;

  @BeforeEach
  void start() throws Exception {
    tmp = Files.createTempDirectory("aegis-facility-report");
    dbPath = tmp.resolve("aegis.db");
    ksPath = TestSupport.generateKeystore(tmp);
    startServer();
  }

  private void startServer() throws Exception {
    server = new AegisServer(ServerConfig.builder(dbPath, ksPath, "changeit")
        .tlsPort(0).wsPort(0).bridge(0).devicesPerZone(1).argon2(1, 4096, 1).build());
    server.start();
  }

  @AfterEach
  void stop() {
    if (server != null) server.close();
  }

  private TestTlsClient loginOp(String user, String pass) throws Exception {
    TestTlsClient c = new TestTlsClient(server.tlsPort(), true, true);
    c.request("HELLO", Json.obj().put("clientType", "OPERATOR"), 5000);
    Envelope auth = c.request("AUTH_OPERATOR", Json.obj().put("username", user).put("password", pass), 10000);
    assertTrue(auth.payload().path("ok").asBoolean(), auth.payload().toString());
    return c;
  }

  private record DeviceConn(TestTlsClient client, String deviceId) {}

  private DeviceConn loginDevice(String code, String secret) throws Exception {
    TestTlsClient c = new TestTlsClient(server.tlsPort(), true, true);
    c.request("HELLO", Json.obj().put("clientType", "DEVICE").put("deviceId", code), 5000);
    Envelope auth = c.request("AUTH_DEVICE", Json.obj().put("deviceCode", code).put("credential", secret), 10000);
    assertTrue(auth.payload().path("ok").asBoolean(), auth.payload().toString());
    return new DeviceConn(c, auth.payload().path("deviceId").asText());
  }

  @Test
  void facilityReportSeparatesFromSosPreservesSenderLocationAndSmartDedup() throws Exception {
    DeviceConn dev = loginDevice("DEV-A-F05-B-01", "device-demo-secret");
    try (TestTlsClient ignored = dev.client();
         TestTlsClient op = loginOp("secops", "secops-demo-secret")) {
      // Report an operational network outage in Floor 6 Room A on behalf of offline PC-06-03
      Envelope r1 = dev.client().request("DEVICE_SOS", Json.obj()
          .put("deviceId", dev.deviceId())
          .put("reportType", "FACILITY")
          .put("category", "NET_OUTAGE")
          .put("affectedFloor", 6)
          .put("affectedZone", "F06-A")
          .put("affectedAsset", "PC-06-03")
          .put("note", "Máy PC-06-03 không vào được mạng LAN"), 10000);
      assertEquals("COMMAND_RESULT", r1.type(), r1.payload().toString());
      assertTrue(r1.payload().path("ok").asBoolean(), r1.payload().toString());
      assertFalse(r1.payload().path("duplicate").asBoolean());
      String rep1Id = r1.payload().path("reportId").asText();
      assertFalse(rep1Id.isBlank());
      assertEquals(rep1Id, r1.payload().path("sosId").asText());
      assertEquals("FACILITY", r1.payload().path("reportType").asText());
      assertEquals("OPEN", r1.payload().path("status").asText());

      // Exact same FACILITY report within 30s -> deduplicated
      Envelope r1Dup = dev.client().request("DEVICE_SOS", Json.obj()
          .put("deviceId", dev.deviceId())
          .put("reportType", "FACILITY")
          .put("category", "NET_OUTAGE")
          .put("affectedFloor", 6)
          .put("affectedZone", "F06-A")
          .put("affectedAsset", "PC-06-03")
          .put("note", "Máy PC-06-03 không vào được mạng LAN"), 10000);
      assertTrue(r1Dup.payload().path("duplicate").asBoolean());
      assertEquals(rep1Id, r1Dup.payload().path("reportId").asText());

      // Distinct FACILITY report back-to-back -> NOT deduplicated
      Envelope r2 = dev.client().request("DEVICE_SOS", Json.obj()
          .put("deviceId", dev.deviceId())
          .put("reportType", "FACILITY")
          .put("category", "WATER_LEAK")
          .put("affectedFloor", 7)
          .put("affectedZone", "F07-C")
          .put("affectedAsset", "Nhà vệ sinh khu C")
          .put("note", "Rò rỉ nước khu vực C tầng 7"), 10000);
      assertFalse(r2.payload().path("duplicate").asBoolean());
      assertNotEquals(rep1Id, r2.payload().path("reportId").asText());

      // Legacy ESP32 SOS without reportType still defaults to SOS
      Envelope legacySos = dev.client().request("DEVICE_SOS", Json.obj()
          .put("deviceId", dev.deviceId())
          .put("note", "ESP32 button held 3s"), 10000);
      assertTrue(legacySos.payload().path("ok").asBoolean());
      assertEquals("SOS", legacySos.payload().path("reportType").asText());

      // Snapshot separates sosReports[] and facilityReports[] cleanly
      Envelope snap = op.request("STATUS_SUBSCRIBE", Json.obj(), 10000);
      JsonNode sosArr = snap.payload().path("sosReports");
      JsonNode facArr = snap.payload().path("facilityReports");
      assertEquals(1, sosArr.size(), "SOS must not be polluted by FACILITY reports: " + sosArr);
      assertEquals(2, facArr.size(), "Expected 2 distinct FACILITY reports: " + facArr);

      JsonNode netRep = null;
      for (JsonNode n : facArr) {
        if (rep1Id.equals(n.path("reportId").asText())) netRep = n;
      }
      assertNotNull(netRep);
      // Sender location is strictly pinned to TLS session (Floor 5, F05-B)
      assertEquals(5, netRep.path("floorNumber").asInt());
      assertEquals("F05-B", netRep.path("zoneCode").asText());
      // Affected location carries the reported remote room/asset
      assertEquals(6, netRep.path("affectedFloor").asInt());
      assertEquals("F06-A", netRep.path("affectedZone").asText());
      assertEquals("PC-06-03", netRep.path("affectedAsset").asText());
      assertEquals("NET_OUTAGE", netRep.path("category").asText());
      assertEquals("OPEN", netRep.path("status").asText());
    }
  }

  @Test
  void reportStatusLifecyclePushesLiveUpdateAndSurvivesRestartWith26TablesAndValidAudit() throws Exception {
    DeviceConn dev = loginDevice("DEV-A-F05-B-01", "device-demo-secret");
    String reportId;
    try (TestTlsClient ignored = dev.client();
         TestTlsClient op = loginOp("secops", "secops-demo-secret")) {
      Envelope created = dev.client().request("DEVICE_SOS", Json.obj()
          .put("deviceId", dev.deviceId())
          .put("reportType", "FACILITY")
          .put("category", "POWER_OUTAGE")
          .put("affectedFloor", 5)
          .put("affectedZone", "F05-B")
          .put("affectedAsset", "Ổ điện dãy B")
          .put("note", "Máy Y dãy B mất điện"), 10000);
      reportId = created.payload().path("reportId").asText();

      // Operator transitions OPEN -> ACKNOWLEDGED -> IN_PROGRESS -> RESOLVED
      Envelope ack = op.request("REPORT_STATUS_UPDATE", Json.obj()
          .put("reportId", reportId)
          .put("status", "ACKNOWLEDGED")
          .put("operatorNote", "Đã tiếp nhận, kỹ thuật đang kiểm tra"), 10000);
      assertTrue(ack.payload().path("ok").asBoolean(), ack.payload().toString());
      assertEquals("ACKNOWLEDGED", ack.payload().path("report").path("status").asText());

      // Originating device receives live REPORT_UPDATE push over TLS
      Envelope push1 = dev.client().await("REPORT_UPDATE", 5000);
      assertNotNull(push1, "Device must receive live REPORT_UPDATE push");
      assertEquals("REPORT_UPDATE", push1.type());
      assertEquals(reportId, push1.payload().path("report").path("reportId").asText());
      assertEquals("ACKNOWLEDGED", push1.payload().path("report").path("status").asText());
      assertEquals("Đã tiếp nhận, kỹ thuật đang kiểm tra",
          push1.payload().path("report").path("operatorNote").asText());

      Envelope res = op.request("REPORT_STATUS_UPDATE", Json.obj()
          .put("reportId", reportId)
          .put("status", "RESOLVED")
          .put("operatorNote", "Đã đóng lại CB điện dãy B"), 10000);
      assertTrue(res.payload().path("ok").asBoolean(), res.payload().toString());
      assertEquals("RESOLVED", res.payload().path("report").path("status").asText());

      Envelope push2 = dev.client().await("REPORT_UPDATE", 5000);
      assertNotNull(push2);
      assertEquals("RESOLVED", push2.payload().path("report").path("status").asText());

      // Device queries its own reports + building topology (floors & zones)
      Envelope devList = dev.client().request("REPORT_LIST", Json.obj().put("includeZones", true), 10000);
      assertTrue(devList.payload().path("ok").asBoolean(), devList.payload().toString());
      assertEquals(1, devList.payload().path("reports").size());
      assertEquals("RESOLVED", devList.payload().path("reports").get(0).path("status").asText());
      assertEquals(10, devList.payload().path("floors").size());
      assertEquals(40, devList.payload().path("zones").size());
    }

    // Restart server on the same SQLite DB -> verify persistence, 26 tables, and SHA-256 chain
    server.close();
    startServer();

    try (TestTlsClient op = loginOp("secops", "secops-demo-secret")) {
      Envelope snap = op.request("STATUS_SUBSCRIBE", Json.obj(), 10000);
      JsonNode fac = snap.payload().path("facilityReports");
      assertEquals(1, fac.size(), "Facility report must survive restart: " + fac);
      assertEquals(reportId, fac.get(0).path("reportId").asText());
      assertEquals("RESOLVED", fac.get(0).path("status").asText());
      assertEquals("Đã đóng lại CB điện dãy B", fac.get(0).path("operatorNote").asText());

      Envelope list = op.request("REPORT_LIST", Json.obj().put("reportType", "FACILITY"), 10000);
      assertTrue(list.payload().path("ok").asBoolean());
      assertEquals(1, list.payload().path("reports").size());
      assertEquals("RESOLVED", list.payload().path("reports").get(0).path("status").asText());
    }

    Db db = new Db(dbPath);
    AuditRepo.ChainVerification v = new AuditRepo(db, Clock.systemUTC()).verifyChain();
    assertTrue(v.valid(), "Audit SHA-256 chain must stay valid: " + v.reason());
    try (Connection c = db.open();
         Statement st = c.createStatement();
         ResultSet rs = st.executeQuery(
             "SELECT COUNT(*) FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%'")) {
      assertTrue(rs.next());
      assertEquals(26, rs.getInt(1), "Schema must remain strictly 26 tables");
    }
  }

  @Test
  void scopedRbacEnforcesFloorManagerAndBlocksEmployeeAndDeviceMutation() throws Exception {
    DeviceConn devF5 = loginDevice("DEV-A-F05-B-01", "device-demo-secret");
    DeviceConn devF7 = loginDevice("DEV-A-F07-A-01", "device-demo-secret");
    try (TestTlsClient ignored1 = devF5.client();
         TestTlsClient ignored2 = devF7.client();
         TestTlsClient f7Mgr = loginOp("floor7", "floor7-demo-secret");
         TestTlsClient emp = loginOp("employee", "employee-demo-secret")) {
      // Floor 5 device reports issue on Floor 5 (out of scope for floor7)
      String repF5 = devF5.client().request("DEVICE_SOS", Json.obj()
          .put("deviceId", devF5.deviceId())
          .put("reportType", "FACILITY")
          .put("category", "NET_OUTAGE")
          .put("affectedFloor", 5)
          .put("affectedZone", "F05-B")
          .put("note", "F5 only"), 10000).payload().path("reportId").asText();

      // Floor 5 device reports issue affecting Floor 7 (IN scope for floor7!)
      String repAffectF7 = devF5.client().request("DEVICE_SOS", Json.obj()
          .put("deviceId", devF5.deviceId())
          .put("reportType", "FACILITY")
          .put("category", "WATER_LEAK")
          .put("affectedFloor", 7)
          .put("affectedZone", "F07-B")
          .put("note", "Reported from F5 about F7"), 10000).payload().path("reportId").asText();

      // Floor 7 device reports issue on Floor 7
      String repF7 = devF7.client().request("DEVICE_SOS", Json.obj()
          .put("deviceId", devF7.deviceId())
          .put("reportType", "FACILITY")
          .put("category", "HARDWARE")
          .put("affectedFloor", 7)
          .put("affectedZone", "F07-A")
          .put("note", "F7 printer down"), 10000).payload().path("reportId").asText();

      // floor7 only sees repAffectF7 & repF7, NEVER repF5
      Envelope f7List = f7Mgr.request("REPORT_LIST", Json.obj(), 10000);
      assertTrue(f7List.payload().path("ok").asBoolean());
      assertEquals(2, f7List.payload().path("reports").size(), f7List.payload().toString());
      for (JsonNode n : f7List.payload().path("reports")) {
        assertNotEquals(repF5, n.path("reportId").asText());
      }

      // floor7 CANNOT update Floor 5 report, CAN update Floor 7 report
      Envelope deniedF5 = f7Mgr.request("REPORT_STATUS_UPDATE", Json.obj()
          .put("reportId", repF5).put("status", "ACKNOWLEDGED"), 10000);
      assertFalse(deniedF5.payload().path("ok").asBoolean());
      assertEquals("FORBIDDEN", deniedF5.payload().path("code").asText());

      Envelope okF7 = f7Mgr.request("REPORT_STATUS_UPDATE", Json.obj()
          .put("reportId", repAffectF7).put("status", "ACKNOWLEDGED"), 10000);
      assertTrue(okF7.payload().path("ok").asBoolean(), okF7.payload().toString());

      // EMPLOYEE cannot list or update reports
      Envelope empDenied = emp.request("REPORT_LIST", Json.obj(), 10000);
      assertFalse(empDenied.payload().path("ok").asBoolean());
      assertEquals("FORBIDDEN", empDenied.payload().path("code").asText());

      // DEVICE cannot update report status and only sees its own reports
      devF7.client().send("REPORT_STATUS_UPDATE", Json.obj()
          .put("reportId", repF7).put("status", "RESOLVED"), null);
      Envelope devMutate = devF7.client().await("ERROR", 5000);
      assertEquals("ERROR", devMutate.type());
      assertEquals("FORBIDDEN", devMutate.payload().path("code").asText());

      Envelope devF7List = devF7.client().request("REPORT_LIST", Json.obj(), 10000);
      assertEquals(1, devF7List.payload().path("reports").size());
      assertEquals(repF7, devF7List.payload().path("reports").get(0).path("reportId").asText());
    }
  }

  @Test
  void webBridgeExposesFacilityReportsOverLoopbackTls() throws Exception {
    DeviceConn dev = loginDevice("DEV-A-F05-B-01", "device-demo-secret");
    try (TestTlsClient ignored = dev.client()) {
      String reportId = dev.client().request("DEVICE_SOS", Json.obj()
          .put("deviceId", dev.deviceId())
          .put("reportType", "FACILITY")
          .put("category", "NET_OUTAGE")
          .put("affectedFloor", 5)
          .put("affectedZone", "F05-A")
          .put("note", "Mất mạng phòng họp A"), 10000).payload().path("reportId").asText();

      HttpClient http = HttpClient.newHttpClient();
      String base = "http://127.0.0.1:" + server.bridgePort();

      // Unauthenticated -> 401
      HttpResponse<String> unauth = http.send(HttpRequest.newBuilder(URI.create(base + "/api/operator/reports"))
          .GET().build(), HttpResponse.BodyHandlers.ofString());
      assertEquals(401, unauth.statusCode());

      // Operator login
      HttpResponse<String> login = http.send(HttpRequest.newBuilder(URI.create(base + "/api/operator/login"))
          .header("Content-Type", "application/json")
          .POST(HttpRequest.BodyPublishers.ofString("{\"username\":\"secops\",\"password\":\"secops-demo-secret\"}"))
          .build(), HttpResponse.BodyHandlers.ofString());
      assertEquals(200, login.statusCode(), login.body());
      String token = Json.MAPPER.readTree(login.body()).path("token").asText();

      // GET /api/operator/reports
      HttpResponse<String> list = http.send(HttpRequest.newBuilder(URI.create(base + "/api/operator/reports?type=FACILITY"))
          .header("Authorization", "Bearer " + token).GET().build(), HttpResponse.BodyHandlers.ofString());
      assertEquals(200, list.statusCode(), list.body());
      JsonNode reports = Json.MAPPER.readTree(list.body()).path("reports");
      assertEquals(1, reports.size(), list.body());
      assertEquals(reportId, reports.get(0).path("reportId").asText());

      // POST /api/operator/reports/status
      HttpResponse<String> upd = http.send(HttpRequest.newBuilder(URI.create(base + "/api/operator/reports/status"))
          .header("Authorization", "Bearer " + token)
          .header("Content-Type", "application/json")
          .POST(HttpRequest.BodyPublishers.ofString(
              "{\"reportId\":\"" + reportId + "\",\"status\":\"IN_PROGRESS\",\"operatorNote\":\"Đang xử lý\"}"))
          .build(), HttpResponse.BodyHandlers.ofString());
      assertEquals(200, upd.statusCode(), upd.body());
      assertEquals("IN_PROGRESS", Json.MAPPER.readTree(upd.body()).path("report").path("status").asText());
    }
  }
}
