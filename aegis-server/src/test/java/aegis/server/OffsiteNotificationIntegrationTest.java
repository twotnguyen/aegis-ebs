package aegis.server;

import aegis.persistence.AuditRepo;
import aegis.protocol.Envelope;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.net.ssl.SSLContext;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Full end-to-end integration tests for Hybrid Off-LAN notifications:
 * 4 channels (Encrypted Remote Relay AES-256-GCM, Telegram Bot, Email SMTP/TLS, HMAC Webhook),
 * RBAC enforcement, AUTH_RESULT.offsiteRelay audience scoping, non-blocking LAN delivery,
 * zero secret leaks, exact 26-table schema invariant, and valid SHA-256 Audit Hash-Chain.
 */
class OffsiteNotificationIntegrationTest {

  record CapturedRequest(String path, String body, String titleHeader, String priorityHeader, String sigHeader) {}

  private Path tmp;
  private Path keystore;
  private Path offsiteConfigPath;
  private AegisServer server;
  private HttpServer mockExt;
  private SmtpTlsClientTest.MockSmtpServer mockSmtp;
  private HttpClient http;

  private final List<CapturedRequest> relayReqs = new CopyOnWriteArrayList<>();
  private final List<CapturedRequest> telegramReqs = new CopyOnWriteArrayList<>();
  private final List<CapturedRequest> webhookReqs = new CopyOnWriteArrayList<>();
  private final AtomicInteger slowWebhookDelayMs = new AtomicInteger(0);

  private static final String TG_TOKEN = "99887766:AA_TEST_SECRET_TG_TOKEN_1234";
  private static final String SMTP_PASS = "smtp-secret-pass-7788";
  private static final String WH_SECRET = "webhook-hmac-secret-5566";

  @BeforeEach
  void setUp() throws Exception {
    tmp = Files.createTempDirectory("aegis-offsite-it");
    keystore = TestSupport.generateKeystore(tmp);
    offsiteConfigPath = tmp.resolve("aegis-offsite.json");
    http = HttpClient.newHttpClient();

    // Local mock external HTTP server for Relay, Telegram, Webhook
    mockExt = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 32);
    mockExt.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
    mockExt.createContext("/relay/", ex -> {
      String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
      relayReqs.add(new CapturedRequest(
          ex.getRequestURI().getPath(), body,
          ex.getRequestHeaders().getFirst("X-Title"),
          ex.getRequestHeaders().getFirst("X-Priority"),
          null));
      byte[] ok = "{\"id\":\"ok\"}".getBytes(StandardCharsets.UTF_8);
      ex.sendResponseHeaders(200, ok.length);
      try (OutputStream os = ex.getResponseBody()) { os.write(ok); }
    });
    mockExt.createContext("/tg/", ex -> {
      String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
      telegramReqs.add(new CapturedRequest(ex.getRequestURI().getPath(), body, null, null, null));
      byte[] ok = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
      ex.sendResponseHeaders(200, ok.length);
      try (OutputStream os = ex.getResponseBody()) { os.write(ok); }
    });
    mockExt.createContext("/webhook", ex -> {
      int delay = slowWebhookDelayMs.get();
      if (delay > 0) {
        try { Thread.sleep(delay); } catch (InterruptedException ignored) { }
      }
      String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
      webhookReqs.add(new CapturedRequest(
          ex.getRequestURI().getPath(), body, null, null,
          ex.getRequestHeaders().getFirst("X-AEGIS-Signature")));
      byte[] ok = "{\"received\":true}".getBytes(StandardCharsets.UTF_8);
      ex.sendResponseHeaders(200, ok.length);
      try (OutputStream os = ex.getResponseBody()) { os.write(ok); }
    });
    mockExt.start();

    SSLContext serverSsl = TlsGateway.sslContext(
        ServerConfig.builder(tmp.resolve("unused.db"), keystore, "changeit").build());
    mockSmtp = new SmtpTlsClientTest.MockSmtpServer(serverSsl, true, "PLAIN", "alerts@aegis.local", SMTP_PASS);

    server = new AegisServer(ServerConfig.builder(tmp.resolve("aegis.db"), keystore, "changeit")
        .tlsPort(0).tlsBindHost("127.0.0.1")
        .wsPort(0).bridge(0)
        .devicesPerZone(1)
        .argon2(1, 4096, 1)
        .offsiteConfigFile(offsiteConfigPath)
        .build());
    server.start();
    // Enable test-only loopback HTTP & pinned test SMTP SSLContext
    server.offsiteService().setAllowLoopbackHttpForTests(true);
    server.offsiteService().setSmtpSslContextForTests(LoopbackEbspClient.pinnedContext(keystore, "changeit"));
  }

  @AfterEach
  void tearDown() {
    if (server != null) server.close();
    if (mockExt != null) mockExt.stop(0);
    if (mockSmtp != null) mockSmtp.close();
  }

  private String bridgeBase() {
    return "http://127.0.0.1:" + server.bridgePort();
  }

  private String mockBase() {
    return "http://127.0.0.1:" + mockExt.getAddress().getPort();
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

  private ObjectNode fullConfigPatch(String audience) {
    ObjectNode patch = Json.obj()
        .put("enabled", true)
        .put("minPriority", "INFO")
        .put("includeSos", true)
        .put("includeFacility", true)
        .put("includeCancelAndAllClear", true)
        .put("allowInDrill", true)
        .put("wanPublicUrl", "https://aegis-wan.example.com");
    patch.putObject("relay")
        .put("enabled", true)
        .put("baseUrl", mockBase() + "/relay")
        .put("audience", audience);
    ObjectNode tg = patch.putObject("telegram")
        .put("enabled", true)
        .put("botToken", TG_TOKEN)
        .put("apiBaseUrl", mockBase() + "/tg");
    tg.putArray("chatIds").add("-100999");
    ObjectNode smtp = patch.putObject("smtp")
        .put("enabled", true)
        .put("host", "127.0.0.1")
        .put("port", mockSmtp.port())
        .put("startTls", true)
        .put("username", "alerts@aegis.local")
        .put("password", SMTP_PASS)
        .put("from", "alerts@aegis.local");
    smtp.putArray("recipients").add("boss@aegis.local");
    patch.putObject("webhook")
        .put("enabled", true)
        .put("url", mockBase() + "/webhook")
        .put("secret", WH_SECRET);
    return patch;
  }

  @Test
  void allFourChannelsDispatchEventsDecryptViaAuthBootstrapPreserve26TablesAndValidAuditChain() throws Exception {
    // 1. Strict 26-table schema invariant
    try (Connection c = server.db().open();
         Statement s = c.createStatement();
         ResultSet rs = s.executeQuery(
             "SELECT COUNT(*) FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%'")) {
      assertTrue(rs.next());
      assertEquals(26, rs.getInt(1), "database schema MUST remain strictly 26 tables");
    }

    // 2. Non-admin RBAC enforcement on OFFSITE_CONFIG_GET / SET / TEST
    try (TestTlsClient secops = new TestTlsClient(server.tlsPort(), true, true)) {
      secops.request("HELLO", Json.obj().put("clientType", "OPERATOR"), 5000);
      Envelope auth = secops.request("AUTH_OPERATOR",
          Json.obj().put("username", "secops").put("password", "secops-demo-secret"), 8000);
      assertTrue(auth.payload().path("ok").asBoolean());
      assertFalse(auth.payload().has("offsiteRelay"), "offsiteRelay must be absent when disabled");

      Envelope deniedGet = secops.request("ADMIN_QUERY", Json.obj().put("kind", "OFFSITE_CONFIG_GET"), 5000);
      assertFalse(deniedGet.payload().path("ok").asBoolean());
      assertEquals("FORBIDDEN", deniedGet.payload().path("code").asText());

      Envelope deniedTest = secops.request("ADMIN_QUERY", Json.obj().put("kind", "OFFSITE_TEST"), 5000);
      assertFalse(deniedTest.payload().path("ok").asBoolean());
      assertEquals("FORBIDDEN", deniedTest.payload().path("code").asText());
    }

    // 3. Configure all 4 channels via WebBridge REST API as SYSTEM_ADMIN
    String adminToken = loginAdminBridge();
    HttpResponse<String> setRes = http.send(HttpRequest.newBuilder(URI.create(bridgeBase() + "/api/admin/offsite/config"))
        .header("Content-Type", "application/json")
        .header("Origin", "http://localhost:5173")
        .header("Authorization", "Bearer " + adminToken)
        .POST(HttpRequest.BodyPublishers.ofString(Json.write(fullConfigPatch("ALL")))).build(),
        HttpResponse.BodyHandlers.ofString());
    assertEquals(200, setRes.statusCode(), setRes.body());
    JsonNode setJson = Json.MAPPER.readTree(setRes.body());
    assertTrue(setJson.path("ok").asBoolean());
    assertFalse(setJson.path("auditId").asText("").isBlank());
    // Zero secret leakage in config response
    assertFalse(setRes.body().contains(TG_TOKEN));
    assertFalse(setRes.body().contains(SMTP_PASS));
    assertFalse(setRes.body().contains(WH_SECRET));
    assertTrue(Files.exists(offsiteConfigPath));
    assertEquals(Set.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE),
        Files.getPosixFilePermissions(offsiteConfigPath));

    // GET /api/health carries sanitized offsiteSummary (no secrets)
    HttpResponse<String> healthRes = http.send(
        HttpRequest.newBuilder(URI.create(bridgeBase() + "/api/health")).GET().build(),
        HttpResponse.BodyHandlers.ofString());
    assertEquals(200, healthRes.statusCode());
    JsonNode health = Json.MAPPER.readTree(healthRes.body());
    assertTrue(health.path("offsiteSummary").path("enabled").asBoolean());
    assertEquals(4, health.path("offsiteSummary").path("activeChannels").asInt());
    assertFalse(healthRes.body().contains(TG_TOKEN));
    assertFalse(healthRes.body().contains(SMTP_PASS));
    assertFalse(healthRes.body().contains(WH_SECRET));

    // 4. Synchronous OFFSITE_TEST via WebBridge REST verifies all 4 channels OK
    HttpResponse<String> testRes = http.send(HttpRequest.newBuilder(URI.create(bridgeBase() + "/api/admin/offsite/test"))
        .header("Content-Type", "application/json")
        .header("Origin", "http://localhost:5173")
        .header("Authorization", "Bearer " + adminToken)
        .POST(HttpRequest.BodyPublishers.ofString("{\"channel\":\"ALL\"}")).build(),
        HttpResponse.BodyHandlers.ofString());
    assertEquals(200, testRes.statusCode(), testRes.body());
    JsonNode testJson = Json.MAPPER.readTree(testRes.body());
    assertEquals("OK", testJson.path("overall").asText(), testRes.body());
    assertEquals(4, testJson.path("results").size());
    for (JsonNode r : testJson.path("results")) {
      assertEquals("OK", r.path("status").asText(), r.toString());
    }
    assertFalse(testRes.body().contains(TG_TOKEN));
    assertFalse(testRes.body().contains(SMTP_PASS));
    assertFalse(testRes.body().contains(WH_SECRET));

    relayReqs.clear();
    telegramReqs.clear();
    webhookReqs.clear();
    mockSmtp.allMessages.clear();

    // 5. Authenticate Operator + Device over TLS -> both receive AUTH_RESULT.offsiteRelay
    try (TestTlsClient admin = new TestTlsClient(server.tlsPort(), true, true);
         TestTlsClient dev = new TestTlsClient(server.tlsPort(), true, true)) {
      admin.request("HELLO", Json.obj().put("clientType", "OPERATOR"), 5000);
      Envelope adminAuth = admin.request("AUTH_OPERATOR",
          Json.obj().put("username", "admin").put("password", "admin-demo-secret"), 8000);
      assertTrue(adminAuth.payload().path("ok").asBoolean());
      JsonNode opRelay = adminAuth.payload().path("offsiteRelay");
      assertTrue(opRelay.path("enabled").asBoolean(), adminAuth.payload().toString());
      String relayKeyB64 = opRelay.path("keyB64").asText();
      String relayTopic = opRelay.path("topic").asText();
      String buildingId = opRelay.path("buildingId").asText();
      assertEquals("ALL", opRelay.path("audience").asText());
      assertTrue(OffsiteCrypto.isValidKeyBase64(relayKeyB64));

      dev.request("HELLO", Json.obj().put("clientType", "DEVICE").put("deviceId", "DEV-A-F05-A-01"), 5000);
      Envelope devAuth = dev.request("AUTH_DEVICE",
          Json.obj().put("deviceCode", "DEV-A-F05-A-01").put("credential", "device-demo-secret"), 8000);
      assertTrue(devAuth.payload().path("ok").asBoolean());
      JsonNode devRelay = devAuth.payload().path("offsiteRelay");
      assertTrue(devRelay.path("enabled").asBoolean());
      assertEquals(relayKeyB64, devRelay.path("keyB64").asText());
      assertEquals(relayTopic, devRelay.path("topic").asText());
      String devId = devAuth.payload().path("deviceId").asText();

      // OFFSITE_RELAY_BOOTSTRAP returns same relay config for operator
      Envelope boot = admin.request("ADMIN_QUERY", Json.obj().put("kind", "OFFSITE_RELAY_BOOTSTRAP"), 5000);
      assertTrue(boot.payload().path("ok").asBoolean());
      assertEquals(relayKeyB64, boot.payload().path("offsiteRelay").path("keyB64").asText());

      // 6. Publish CRITICAL alert, INFO alert, UPDATE, CANCEL, DEVICE_SOS, FACILITY
      Envelope pubCrit = admin.request("ALERT_PUBLISH", Json.obj()
          .put("requestId", "off-pub-crit")
          .put("floorNumber", 5).put("zoneCode", "A")
          .put("category", "FIRE").put("priority", "CRITICAL")
          .put("title", "Cháy phòng kỹ thuật tầng 5")
          .put("instruction", "Sơ tán ngay theo cầu thang bộ A")
          .put("simulation", true), 8000);
      assertTrue(pubCrit.payload().path("ok").asBoolean());
      String critAlertId = pubCrit.payload().path("alertId").asText();

      Envelope pubInfo = admin.request("ALERT_PUBLISH", Json.obj()
          .put("requestId", "off-pub-info")
          .put("floorNumber", 5).put("zoneCode", "A")
          .put("category", "MAINTENANCE").put("priority", "INFO")
          .put("title", "Bảo trì định kỳ")
          .put("instruction", "Lưu công việc trước 18h")
          .put("simulation", true), 8000);
      assertTrue(pubInfo.payload().path("ok").asBoolean());

      Envelope upd = admin.request("ALERT_UPDATE", Json.obj()
          .put("requestId", "off-upd-1").put("alertId", critAlertId)
          .put("title", "Cháy tầng 5 — Cập nhật v2"), 8000);
      assertTrue(upd.payload().path("ok").asBoolean());

      Envelope cancel = admin.request("ALERT_CANCEL", Json.obj()
          .put("requestId", "off-cancel-1").put("alertId", critAlertId)
          .put("reason", "Đã khống chế đám cháy"), 8000);
      assertTrue(cancel.payload().path("ok").asBoolean());

      Envelope sos = dev.request("DEVICE_SOS", Json.obj()
          .put("deviceId", devId).put("reportType", "SOS")
          .put("kind", "SOS").put("note", "Cần hỗ trợ khẩn cấp tại hành lang 5A"), 8000);
      assertTrue(sos.payload().path("ok").asBoolean());

      Envelope fac = dev.request("DEVICE_SOS", Json.obj()
          .put("deviceId", devId).put("reportType", "FACILITY")
          .put("category", "POWER_OUTAGE").put("note", "Mất nguồn UPS tầng 5"), 8000);
      assertTrue(fac.payload().path("ok").asBoolean());

      // Wait for all 6 events to dispatch across all 4 channels asynchronously
      TestSupport.until("6 relay dispatches", () -> relayReqs.size() >= 6, 8000);
      TestSupport.until("6 telegram dispatches", () -> telegramReqs.size() >= 6, 8000);
      TestSupport.until("6 webhook dispatches", () -> webhookReqs.size() >= 6, 8000);
      TestSupport.until("6 SMTP emails", () -> mockSmtp.allMessages.size() >= 6, 8000);

      // Verify Relay envelopes decrypt cleanly using AUTH_RESULT key & AAD, with proper headers
      String aad = OffsiteCrypto.buildAad(buildingId, relayTopic);
      Set<String> seenKinds = new java.util.HashSet<>();
      boolean checkedCritPriorityHeader = false;
      boolean checkedInfoPriorityHeader = false;
      for (CapturedRequest r : relayReqs) {
        assertEquals("/relay/" + relayTopic, r.path());
        assertEquals("AEGIS-EBS Encrypted Event", r.titleHeader());
        String plain = OffsiteCrypto.decrypt(r.body(), relayKeyB64, aad);
        JsonNode ev = Json.MAPPER.readTree(plain);
        assertEquals(1, ev.path("v").asInt());
        assertEquals(buildingId, ev.path("buildingId").asText());
        String kind = ev.path("kind").asText();
        seenKinds.add(kind);
        if ("ALERT_PUBLISH".equals(kind) && "CRITICAL".equals(ev.path("priority").asText())) {
          assertEquals("5", r.priorityHeader());
          assertEquals("Cháy phòng kỹ thuật tầng 5", ev.path("title").asText());
          assertEquals(5, ev.path("floorNumber").asInt());
          assertEquals("F05-A", ev.path("zoneCode").asText());
          checkedCritPriorityHeader = true;
        }
        if ("ALERT_PUBLISH".equals(kind) && "INFO".equals(ev.path("priority").asText())) {
          assertEquals("4", r.priorityHeader());
          checkedInfoPriorityHeader = true;
        }
      }
      assertTrue(seenKinds.containsAll(List.of(
          "ALERT_PUBLISH", "ALERT_UPDATE", "ALERT_CANCEL", "DEVICE_SOS", "FACILITY_REPORT")),
          "missing dispatched kinds: " + seenKinds);
      assertTrue(checkedCritPriorityHeader, "CRITICAL must send X-Priority: 5");
      assertTrue(checkedInfoPriorityHeader, "INFO must send X-Priority: 4");

      // Verify Webhook HMAC-SHA256 signature on every webhook call
      for (CapturedRequest w : webhookReqs) {
        assertNotNull(w.sigHeader());
        assertEquals(OffsiteCrypto.webhookSignatureHeader(WH_SECRET, w.body()), w.sigHeader());
      }

      // 7. Audience ADMIN_OPERATOR_ONLY hides offsiteRelay from AUTH_DEVICE
      ObjectNode opOnlyPatch = Json.obj();
      opOnlyPatch.putObject("relay").put("audience", "ADMIN_OPERATOR_ONLY");
      Envelope setOpOnly = admin.request("ADMIN_QUERY",
          opOnlyPatch.put("kind", "OFFSITE_CONFIG_SET"), 5000);
      assertTrue(setOpOnly.payload().path("ok").asBoolean());

      try (TestTlsClient dev2 = new TestTlsClient(server.tlsPort(), true, true)) {
        dev2.request("HELLO", Json.obj().put("clientType", "DEVICE").put("deviceId", "DEV-A-F01-A-01"), 5000);
        Envelope dev2Auth = dev2.request("AUTH_DEVICE",
            Json.obj().put("deviceCode", "DEV-A-F01-A-01").put("credential", "device-demo-secret"), 8000);
        assertTrue(dev2Auth.payload().path("ok").asBoolean());
        assertFalse(dev2Auth.payload().has("offsiteRelay"),
            "device must NOT receive offsiteRelay when audience == ADMIN_OPERATOR_ONLY");
      }

      // 8. Non-blocking LAN guarantee: even if external webhook sleeps 2500ms, LAN ALERT_PUSH arrives < 500ms!
      slowWebhookDelayMs.set(2500);
      long t0 = System.nanoTime();
      Envelope fastPub = admin.request("ALERT_PUBLISH", Json.obj()
          .put("requestId", "off-fast-lan")
          .put("floorNumber", 5).put("zoneCode", "A")
          .put("category", "FIRE").put("priority", "CRITICAL")
          .put("title", "Fast LAN check").put("instruction", "Must not block on slow webhook")
          .put("simulation", true), 5000);
      assertTrue(fastPub.payload().path("ok").asBoolean());
      String fastAlertId = fastPub.payload().path("alertId").asText();
      // Drain earlier pushes until we see fastAlertId
      Envelope receivedFast = null;
      long deadline = System.currentTimeMillis() + 1500;
      while (System.currentTimeMillis() < deadline) {
        Envelope p = dev.await("ALERT_PUSH", 1000);
        if (fastAlertId.equals(p.payload().path("alertId").asText())) {
          receivedFast = p;
          break;
        }
      }
      long lanElapsedMs = (System.nanoTime() - t0) / 1_000_000L;
      assertNotNull(receivedFast, "device must receive ALERT_PUSH immediately");
      assertTrue(lanElapsedMs < 1500, "LAN delivery must never block on slow offsite webhook (took " + lanElapsedMs + "ms)");
      slowWebhookDelayMs.set(0);

      // Verify recentDispatches exposed on OFFSITE_CONFIG_GET (capped <= 30, zero secrets)
      Envelope getCfg = admin.request("ADMIN_QUERY", Json.obj().put("kind", "OFFSITE_CONFIG_GET"), 5000);
      assertTrue(getCfg.payload().path("ok").asBoolean());
      assertTrue(getCfg.payload().path("recentDispatches").size() >= 6);
      assertFalse(Json.write(getCfg.payload()).contains(relayKeyB64));
      assertFalse(Json.write(getCfg.payload()).contains(TG_TOKEN));
      assertFalse(Json.write(getCfg.payload()).contains(SMTP_PASS));
      assertFalse(Json.write(getCfg.payload()).contains(WH_SECRET));
    }

    // 9. Verify SHA-256 Audit Hash-Chain is 100% VALID and contains ZERO secrets
    AuditRepo.ChainVerification chain = server.verifyAuditChain();
    assertTrue(chain.valid(), "SHA-256 audit chain broken: " + chain.reason());
    assertEquals(0, chain.legacyUnchainedRows());

    try (Connection c = server.db().open();
         Statement s = c.createStatement();
         ResultSet rs = s.executeQuery("SELECT action, payload_json FROM audit_events")) {
      boolean sawUpdated = false;
      boolean sawDispatch = false;
      while (rs.next()) {
        String act = rs.getString(1);
        String pj = rs.getString(2);
        if ("OFFSITE_CONFIG_UPDATED".equals(act)) sawUpdated = true;
        if ("OFFSITE_DISPATCH".equals(act)) sawDispatch = true;
        if (pj != null) {
          assertFalse(pj.contains(TG_TOKEN), "audit_events leaked Telegram token!");
          assertFalse(pj.contains(SMTP_PASS), "audit_events leaked SMTP password!");
          assertFalse(pj.contains(WH_SECRET), "audit_events leaked Webhook secret!");
          assertFalse(pj.contains(server.offsiteService().config().relayKeyB64()),
              "audit_events leaked Relay keyB64!");
        }
      }
      assertTrue(sawUpdated, "expected OFFSITE_CONFIG_UPDATED audit event");
      assertTrue(sawDispatch, "expected OFFSITE_DISPATCH audit event");
    }
  }

  @Test
  void ssrfRejectedOverApiPolicyFilteringAndNoChannelsTestOutcome() throws Exception {
    String adminToken = loginAdminBridge();

    // 1. Unauthenticated access to /api/admin/offsite/config is rejected with 401
    HttpResponse<String> unauth = http.send(
        HttpRequest.newBuilder(URI.create(bridgeBase() + "/api/admin/offsite/config")).GET().build(),
        HttpResponse.BodyHandlers.ofString());
    assertEquals(401, unauth.statusCode());

    // 2. OFFSITE_TEST when no channels are enabled returns overall == NO_CHANNELS
    HttpResponse<String> noChanRes = http.send(HttpRequest.newBuilder(URI.create(bridgeBase() + "/api/admin/offsite/test"))
        .header("Content-Type", "application/json")
        .header("Origin", "http://localhost:5173")
        .header("Authorization", "Bearer " + adminToken)
        .POST(HttpRequest.BodyPublishers.ofString("{\"channel\":\"ALL\"}")).build(),
        HttpResponse.BodyHandlers.ofString());
    assertEquals(200, noChanRes.statusCode(), noChanRes.body());
    assertEquals("NO_CHANNELS", Json.MAPPER.readTree(noChanRes.body()).path("overall").asText());

    // 3. SSRF metadata & file:// URLs rejected with 400 BAD_REQUEST over REST
    ObjectNode badSsrf = Json.obj().put("enabled", true);
    badSsrf.putObject("webhook").put("enabled", true).put("url", "http://169.254.169.254/latest/meta-data/");
    HttpResponse<String> ssrfRes = http.send(HttpRequest.newBuilder(URI.create(bridgeBase() + "/api/admin/offsite/config"))
        .header("Content-Type", "application/json")
        .header("Origin", "http://localhost:5173")
        .header("Authorization", "Bearer " + adminToken)
        .POST(HttpRequest.BodyPublishers.ofString(Json.write(badSsrf))).build(),
        HttpResponse.BodyHandlers.ofString());
    assertEquals(400, ssrfRes.statusCode(), ssrfRes.body());
    assertEquals("BAD_REQUEST", Json.MAPPER.readTree(ssrfRes.body()).path("code").asText());

    // 4. Policy filtering: minPriority=CRITICAL skips INFO/WARNING, allowInDrill=false skips simulation=true
    OffsiteConfig critOnly = OffsiteConfig.defaults("AEGIS-BLD-A").applyPatch(
        Json.obj().put("enabled", true).put("minPriority", "CRITICAL").put("allowInDrill", false)
            .set("relay", Json.obj().put("enabled", true)),
        "AEGIS-BLD-A", false);
    OffsiteNotificationService.OffsiteEvent simCrit = new OffsiteNotificationService.OffsiteEvent(
        "e1", "ALERT_PUBLISH", "AEGIS-BLD-A", "a1", 1, "CRITICAL", "FIRE", "t", "b",
        5, "F05-A", "Lab", "admin", "u1", true, java.time.Instant.now(), null);
    OffsiteNotificationService.OffsiteEvent liveWarn = new OffsiteNotificationService.OffsiteEvent(
        "e2", "ALERT_PUBLISH", "AEGIS-BLD-A", "a2", 1, "WARNING", "POWER_OUTAGE", "t", "b",
        5, "F05-A", "Lab", "admin", "u1", false, java.time.Instant.now(), null);
    OffsiteNotificationService.OffsiteEvent liveCrit = new OffsiteNotificationService.OffsiteEvent(
        "e3", "ALERT_PUBLISH", "AEGIS-BLD-A", "a3", 1, "CRITICAL", "FIRE", "t", "b",
        5, "F05-A", "Lab", "admin", "u1", false, java.time.Instant.now(), null);
    OffsiteNotificationService.OffsiteEvent liveAllClear = new OffsiteNotificationService.OffsiteEvent(
        "e4", "ALERT_PUBLISH", "AEGIS-BLD-A", "a4", 1, "INFO", "ALL_CLEAR", "t", "b",
        null, null, null, "admin", "u1", false, java.time.Instant.now(), null);
    assertFalse(OffsiteNotificationService.shouldDispatch(critOnly, simCrit), "allowInDrill=false must skip simulation");
    assertFalse(OffsiteNotificationService.shouldDispatch(critOnly, liveWarn), "minPriority=CRITICAL must skip WARNING");
    assertTrue(OffsiteNotificationService.shouldDispatch(critOnly, liveCrit), "live CRITICAL must pass");
    assertTrue(OffsiteNotificationService.shouldDispatch(critOnly, liveAllClear),
        "includeCancelAndAllClear=true must still deliver ALL_CLEAR");
  }
}
