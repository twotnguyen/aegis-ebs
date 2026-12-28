package aegis.server;

import aegis.persistence.AckKind;
import aegis.persistence.AuditRepo;
import aegis.persistence.Delivery;
import aegis.persistence.DeliveryRepo;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * TDD suite for Post-Incident & Safety Roll-Call Report export
 * ({@code GET /api/reports/post-incident?alertId=<id>&format=html|csv}).
 */
class PostIncidentReportTest {

  private Path tmp;
  private AegisServer server;
  private HttpClient http;

  @BeforeEach
  void start() throws Exception {
    tmp = Files.createTempDirectory("aegis-post-incident");
    server = new AegisServer(ServerConfig.builder(tmp.resolve("aegis.db"),
            TestSupport.generateKeystore(tmp), "changeit")
        .tlsPort(0).wsPort(0).bridge(0).devicesPerZone(2).argon2(1, 4096, 1).build());
    server.start();
    http = HttpClient.newHttpClient();
  }

  @AfterEach
  void stop() {
    if (server != null) server.close();
  }

  private String base() {
    return "http://127.0.0.1:" + server.bridgePort();
  }

  private HttpResponse<byte[]> getBytes(String path, String bearer) throws Exception {
    HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base() + path)).GET();
    if (bearer != null) b.header("Authorization", "Bearer " + bearer);
    return http.send(b.build(), HttpResponse.BodyHandlers.ofByteArray());
  }

  private HttpResponse<String> get(String path, String bearer) throws Exception {
    HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base() + path)).GET();
    if (bearer != null) b.header("Authorization", "Bearer " + bearer);
    return http.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
  }

  private HttpResponse<String> post(String path, String json, String bearer) throws Exception {
    HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base() + path))
        .header("Content-Type", "application/json")
        .header("Origin", "http://localhost:5173")
        .POST(HttpRequest.BodyPublishers.ofString(json));
    if (bearer != null) b.header("Authorization", "Bearer " + bearer);
    return http.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
  }

  private String loginOperator(String username, String password) throws Exception {
    HttpResponse<String> res = post("/api/operator/login",
        Json.write(Json.obj().put("username", username).put("password", password)), null);
    assertEquals(200, res.statusCode(), res.body());
    return Json.MAPPER.readTree(res.body()).path("token").asText();
  }

  private String loginAdmin() throws Exception {
    HttpResponse<String> res = post("/api/admin/login",
        Json.write(Json.obj().put("username", "admin").put("password", "admin-demo-secret")), null);
    assertEquals(200, res.statusCode(), res.body());
    return Json.MAPPER.readTree(res.body()).path("token").asText();
  }

  @Test
  void unauthenticatedRequestsReturn401() throws Exception {
    HttpResponse<String> noAuthHtml = get("/api/reports/post-incident?alertId=any-id&format=html", null);
    assertEquals(401, noAuthHtml.statusCode(), noAuthHtml.body());
    assertFalse(Json.MAPPER.readTree(noAuthHtml.body()).path("ok").asBoolean());

    HttpResponse<String> badTokenCsv = get("/api/reports/post-incident?alertId=any-id&format=csv", "invalid-token");
    assertEquals(401, badTokenCsv.statusCode(), badTokenCsv.body());
  }

  @Test
  void unknownAlertIdReturns404AndInvalidParamsReturn400() throws Exception {
    String token = loginOperator("secops", "secops-demo-secret");

    HttpResponse<String> notFound = get("/api/reports/post-incident?alertId=00000000-0000-0000-0000-000000000000&format=html", token);
    assertEquals(404, notFound.statusCode(), notFound.body());
    assertEquals("NOT_FOUND", Json.MAPPER.readTree(notFound.body()).path("code").asText());

    HttpResponse<String> missingAlertId = get("/api/reports/post-incident?format=html", token);
    assertEquals(400, missingAlertId.statusCode(), missingAlertId.body());

    HttpResponse<String> badFormat = get("/api/reports/post-incident?alertId=abc&format=pdf", token);
    assertEquals(400, badFormat.statusCode(), badFormat.body());
  }

  @Test
  void floorManagerOutOfScopeReturns403() throws Exception {
    String adminToken = loginAdmin();
    HttpResponse<String> pub = post("/api/publish",
        Json.write(Json.obj()
            .put("floor", 5).put("zone", "A").put("category", "FIRE").put("priority", "CRITICAL")
            .put("title", "Floor 5 fire drill").put("instruction", "Evacuate floor 5")),
        adminToken);
    assertEquals(200, pub.statusCode(), pub.body());
    String alertId = Json.MAPPER.readTree(pub.body()).path("alertId").asText();

    String floor7Token = loginOperator("floor7", "floor7-demo-secret");
    HttpResponse<String> denied = get("/api/reports/post-incident?alertId=" + alertId + "&format=html", floor7Token);
    assertEquals(403, denied.statusCode(), denied.body());
    assertEquals("FORBIDDEN", Json.MAPPER.readTree(denied.body()).path("code").asText());
  }

  @Test
  void htmlAndCsvReportsIncludeRollCallReportsLatenciesAuditSealAndEscapeXss() throws Exception {
    String opToken = loginOperator("secops", "secops-demo-secret");
    String xssTitle = "Cháy tầng 5 <script>alert('xss')</script> & \"khẩn\", ngay";
    String xssInstruction = "<img src=x onerror=alert(1)> Di chuyển cầu thang bộ!";

    HttpResponse<String> pub = post("/api/publish",
        Json.write(Json.obj()
            .put("floor", 5).put("zone", "A").put("category", "FIRE").put("priority", "CRITICAL")
            .put("title", xssTitle).put("instruction", xssInstruction).put("simulation", true)),
        opToken);
    assertEquals(200, pub.statusCode(), pub.body());
    String alertId = Json.MAPPER.readTree(pub.body()).path("alertId").asText();
    assertFalse(alertId.isBlank());

    // Record real delivery attempt + ACK_RECEIVED + ACK_USER for the first device in F05-A
    DeliveryRepo deliveryRepo = new DeliveryRepo(server.db());
    List<Delivery> deliveries = deliveryRepo.findByAlert(alertId);
    assertEquals(2, deliveries.size());
    String dev1Id = server.store().deviceIdByCode("DEV-A-F05-A-01").orElseThrow();
    Delivery dev1Delivery = deliveries.stream()
        .filter(d -> d.deviceId().equals(dev1Id)).findFirst().orElseThrow();
    deliveryRepo.recordAttemptAndMarkSent(dev1Delivery.id(), "msg-test-1", 1);
    deliveryRepo.recordAck(dev1Id, alertId, 1, dev1Delivery.id(), AckKind.RECEIVED, null);
    deliveryRepo.recordAck(dev1Id, alertId, 1, dev1Delivery.id(), AckKind.USER, null);
    server.metrics().recordLatency(42);

    // Populate related SENSOR_FIRE SOS (with XSS payload in note) and Facility Report
    String dev2Id = server.store().deviceIdByCode("DEV-A-F05-A-02").orElseThrow();
    Instant now = Instant.now();
    server.statusFeed().recordFieldReport("sos-sensor-1", dev1Id, 5, "F05-A",
        "SOS", "SENSOR_FIRE", "SENSOR_FIRE", 5, "F05-A", null,
        "KY-026 phát hiện lửa <script>evil()</script>", now);
    server.statusFeed().updateReportStatus("sos-sensor-1", "ESCALATED", "secops",
        "Đã xác minh và phát CRITICAL", alertId, now.plusSeconds(2));
    server.statusFeed().recordFieldReport("fac-net-1", dev2Id, 5, "F05-A",
        "FACILITY", "NET_OUTAGE", "NET_OUTAGE", 5, "F05-A", "PC-05-02",
        "Mất kết nối LAN phòng kỹ thuật", now.plusSeconds(3));

    AuditRepo.ChainVerification chain = new AuditRepo(server.db()).verifyChain();
    assertTrue(chain.valid());

    // 1. HTML format (default and explicit format=html)
    HttpResponse<String> htmlRes = get("/api/reports/post-incident?alertId=" + alertId + "&format=html", opToken);
    assertEquals(200, htmlRes.statusCode(), htmlRes.body());
    assertTrue(htmlRes.headers().firstValue("Content-Type").orElse("").contains("text/html"));
    assertEquals("nosniff", htmlRes.headers().firstValue("X-Content-Type-Options").orElse(""));
    String html = htmlRes.body();
    assertTrue(html.contains("<!DOCTYPE html>"));
    assertTrue(html.contains("SIMULATION"));
    assertTrue(html.contains("window.print()"));
    assertTrue(html.contains(alertId));
    assertTrue(html.contains("CRITICAL"));
    assertTrue(html.contains("FIRE"));
    assertTrue(html.contains("DEV-A-F05-A-01"));
    assertTrue(html.contains("DEV-A-F05-A-02"));
    assertTrue(html.contains("F05-A"));
    assertTrue(html.contains("Phòng Kỹ thuật &amp; Hành lang A"));
    assertTrue(html.contains("ACKNOWLEDGED"));
    assertTrue(html.contains("p50") && html.contains("p95") && html.contains("p99"));
    assertTrue(html.contains("SENSOR_FIRE") || html.contains("KY-026"));
    assertTrue(html.contains("NET_OUTAGE"));
    assertTrue(html.contains("PC-05-02"));
    // Audit Hash-Chain Integrity Seal
    assertTrue(html.contains("VALID"));
    assertTrue(html.contains(chain.headHash()));
    assertTrue(html.contains(String.valueOf(chain.totalRows())));
    assertTrue(html.contains(String.valueOf(chain.chainedRows())));
    // Strict XSS escaping: no raw script/img tags anywhere in rendered HTML
    assertFalse(html.contains("<script>alert('xss')</script>"), "XSS title was not escaped!");
    assertFalse(html.contains("<img src=x onerror=alert(1)>"), "XSS instruction was not escaped!");
    assertFalse(html.contains("<script>evil()</script>"), "XSS SOS note was not escaped!");
    assertTrue(html.contains("&lt;script&gt;alert(&#39;xss&#39;)&lt;/script&gt;"));
    assertTrue(html.contains("&lt;img src=x onerror=alert(1)&gt;"));
    assertTrue(html.contains("&lt;script&gt;evil()&lt;/script&gt;"));

    // Default format without &format= returns HTML too
    HttpResponse<String> defaultRes = get("/api/reports/post-incident?alertId=" + alertId, opToken);
    assertEquals(200, defaultRes.statusCode());
    assertTrue(defaultRes.headers().firstValue("Content-Type").orElse("").contains("text/html"));

    // 2. CSV format (UTF-8 BOM + roll-call + reports + SHA-256 seal)
    String adminToken = loginAdmin();
    AuditRepo.ChainVerification csvChain = new AuditRepo(server.db()).verifyChain();
    assertTrue(csvChain.valid());
    HttpResponse<byte[]> csvRes = getBytes("/api/reports/post-incident?alertId=" + alertId + "&format=csv", adminToken);
    assertEquals(200, csvRes.statusCode());
    assertTrue(csvRes.headers().firstValue("Content-Type").orElse("").contains("text/csv"));
    assertTrue(csvRes.headers().firstValue("Content-Disposition").orElse("").contains(".csv"));
    byte[] raw = csvRes.body();
    assertTrue(raw.length >= 3, "CSV must contain UTF-8 BOM");
    assertEquals((byte) 0xEF, raw[0], "UTF-8 BOM byte 0");
    assertEquals((byte) 0xBB, raw[1], "UTF-8 BOM byte 1");
    assertEquals((byte) 0xBF, raw[2], "UTF-8 BOM byte 2");

    String csv = new String(raw, 3, raw.length - 3, StandardCharsets.UTF_8);
    assertTrue(csv.contains(alertId));
    assertTrue(csv.contains("CRITICAL"));
    assertTrue(csv.contains("deviceCode,floor,zone,zoneLabel,state,ackReceived,ackUser,attempts"));
    assertTrue(csv.contains("DEV-A-F05-A-01,5,F05-A,"));
    assertTrue(csv.contains("DEV-A-F05-A-02,5,F05-A,"));
    assertTrue(csv.contains("SENSOR_FIRE"));
    assertTrue(csv.contains("NET_OUTAGE"));
    assertTrue(csv.contains("VALID"));
    assertTrue(csv.contains(csvChain.headHash()));
    // RFC 4180 quoting of comma and double quotes in title
    assertTrue(csv.contains("\"\"khẩn\"\""), "CSV must escape double quotes per RFC 4180");
  }
}
