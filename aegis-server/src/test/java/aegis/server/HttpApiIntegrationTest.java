package aegis.server;

import aegis.protocol.Envelope;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** CAP 1.2 feed, Prometheus scrape and health check served by a real server. */
class HttpApiIntegrationTest {

  private static AegisServer server;
  private static final HttpClient HTTP = HttpClient.newHttpClient();

  @BeforeAll
  static void start() throws Exception {
    Path tmp = Files.createTempDirectory("aegis-http");
    server = new AegisServer(ServerConfig.builder(tmp.resolve("aegis.db"),
            TestSupport.generateKeystore(tmp), "changeit")
        .tlsPort(0).wsPort(0).devicesPerZone(1).argon2(1, 4096, 1).http(0).build());
    server.start();
  }

  @AfterAll
  static void stop() {
    if (server != null) server.close();
  }

  private static HttpResponse<String> get(String path) throws Exception {
    return HTTP.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.httpPort() + path)).build(),
        HttpResponse.BodyHandlers.ofString());
  }

  private static long metric(String body, String name) {
    Matcher m = Pattern.compile("(?m)^" + Pattern.quote(name) + " (\\d+)$").matcher(body);
    assertTrue(m.find(), name + " missing in:\n" + body);
    return Long.parseLong(m.group(1));
  }

  @Test
  void publishedAlertAppearsInTheCapFeedAndMetrics() throws Exception {
    String alertId;
    try (TestTlsClient op = new TestTlsClient(server.tlsPort(), true, true)) {
      op.request("HELLO", Json.obj().put("clientType", "OPERATOR"), 5000);
      op.request("AUTH_OPERATOR", Json.obj().put("username", "admin").put("password", "admin-demo-secret"), 10000);
      ObjectNode p = Json.obj();
      p.put("requestId", "req-http-1");
      p.put("floorNumber", 3);
      p.put("category", "FIRE_DRILL");
      p.put("priority", "CRITICAL");
      p.put("title", "SIMULATION — CAP test");
      p.put("instruction", "Evacuate via stair B & assemble at gate 2.");
      p.put("simulation", true);
      Envelope r = op.request("ALERT_PUBLISH", p, 15000);
      assertTrue(r.payload().get("ok").asBoolean(), r.payload().toString());
      alertId = r.payload().get("alertId").asText();

      HttpResponse<String> feed = get("/cap/active");
      assertEquals(200, feed.statusCode());
      assertTrue(feed.headers().firstValue("Content-Type").orElse("").startsWith("application/atom+xml"));
      Document atom = CapXmlTest.parse(feed.body());
      String href = ((Element) atom.getElementsByTagNameNS(CapXml.ATOM_NS, "link").item(0)).getAttribute("href");
      assertTrue(href.endsWith("/cap/" + alertId + ".xml"), href);

      HttpResponse<String> cap = get(URI.create(href).getPath());
      assertEquals(200, cap.statusCode());
      assertTrue(cap.headers().firstValue("Content-Type").orElse("").startsWith("application/cap+xml"));
      CapXmlTest.assertValidCap(cap.body());
      java.security.KeyStore serverKs = TlsGateway.loadKeyStore(server.config().keystore(), "changeit");
      java.security.PublicKey serverPub = serverKs.getCertificate("aegis").getPublicKey();
      assertTrue(CapXml.verifySignature(cap.body(), serverPub),
          "HTTP /cap/{alertId}.xml must carry valid RSA-SHA256 XML-DSig signature");
      Document d = CapXmlTest.parse(cap.body());
      assertEquals("Exercise", CapXmlTest.text(d, "status"));
      assertEquals("Alert", CapXmlTest.text(d, "msgType"));
      assertEquals("Evacuate via stair B & assemble at gate 2.", CapXmlTest.text(d, "instruction"));

      // ALERT_UPDATE -> the same URL now serves a CAP Update referencing revision 1
      Envelope u = op.request("ALERT_UPDATE", Json.obj().put("requestId", "req-http-2").put("alertId", alertId)
          .put("title", "SIMULATION — CAP test v2").put("instruction", "Use stair C."), 15000);
      assertTrue(u.payload().get("ok").asBoolean(), u.payload().toString());
      String updated = get("/cap/" + alertId + ".xml").body();
      CapXmlTest.assertValidCap(updated);
      Document d2 = CapXmlTest.parse(updated);
      assertEquals("Update", CapXmlTest.text(d2, "msgType"));
      assertTrue(CapXmlTest.text(d2, "references").contains(":" + alertId + ":1,"));
    }

    String metrics = get("/metrics").body();
    assertTrue(metrics.contains("# TYPE aegis_alerts_published_total counter"));
    assertTrue(metric(metrics, "aegis_alerts_published_total") >= 1);
    assertTrue(metrics.contains("aegis_delivery_latency_ms{quantile=\"0.95\"}"));
  }

  @Test
  void healthUnknownAlertBadPathAndWrongMethod() throws Exception {
    HttpResponse<String> h = get("/healthz");
    assertEquals(200, h.statusCode());
    assertTrue(h.body().contains("\"status\":\"UP\""));
    assertEquals(404, get("/cap/does-not-exist.xml").statusCode());
    assertEquals(404, get("/cap/../../etc/passwd").statusCode());
    HttpResponse<String> post = HTTP.send(HttpRequest.newBuilder(
            URI.create("http://127.0.0.1:" + server.httpPort() + "/metrics"))
        .POST(HttpRequest.BodyPublishers.ofString("x")).build(), HttpResponse.BodyHandlers.ofString());
    assertEquals(405, post.statusCode());
  }

  @Test
  void internalErrorReturnsHttp500InsteadOfResettingConnection() throws Exception {
    Path brokenTmp = Files.createTempDirectory("aegis-http-500");
    aegis.persistence.Db emptyDb = new aegis.persistence.Db(brokenTmp.resolve("empty.db"));
    // Intentionally unmigrated DB -> /cap/active throws SQLException -> must get HTTP 500 cleanly!
    ServerConfig cfg = ServerConfig.builder(brokenTmp.resolve("empty.db"),
            TestSupport.generateKeystore(brokenTmp), "changeit")
        .tlsPort(0).wsPort(0).http(0).seedDemo(false).build();
    java.time.Clock utc = java.time.Clock.systemUTC();
    aegis.persistence.AlertRepo ar = new aegis.persistence.AlertRepo(emptyDb, utc);
    aegis.persistence.DeliveryRepo dr = new aegis.persistence.DeliveryRepo(emptyDb, utc);
    ServerStore st = new ServerStore(emptyDb, utc, ar, dr);
    HttpApiServer brokenApi = new HttpApiServer(cfg, ar, st, new MetricsRegistry(),
        new SessionRegistry(), () -> 0L, utc);
    int port = brokenApi.start(0);
    try {
      HttpResponse<String> r = HTTP.send(
          HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/cap/active")).build(),
          HttpResponse.BodyHandlers.ofString());
      assertEquals(500, r.statusCode());
      assertTrue(r.body().contains("internal error"), r.body());
    } finally {
      brokenApi.stop();
    }
  }
}
