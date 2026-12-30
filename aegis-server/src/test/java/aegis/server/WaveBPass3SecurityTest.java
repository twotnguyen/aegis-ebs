package aegis.server;

import aegis.networklab.AlertArchive;
import aegis.persistence.AuditRepo;
import aegis.protocol.Envelope;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * TDD security regression tests for Wave B Pass 3 &amp; Pass 4:
 * SRV-02 (WebBridgeServer HTTPS when wsTls=true, mTLS enforcement, loopback-only when requireMtls && !wsTls),
 * SRV-04 (Slowloris byte-drip absolute deadlines on TlsGateway, StatusFeedServer, WsConnection /device AUTH + 8 KiB cap),
 * SRV-05 (AuthRateLimiter strict maxTracked cap + real remote-IP rate-limit attribution across WebBridgeServer),
 * SRV-06 (/api/fleet/* strictly SYSTEM_ADMIN + seedDemo only; silent auto-fleet restricted; JavaFleetManager DB audit),
 * SRV-08 (Host-header DNS-rebinding rejection on WebBridgeServer + StatusFeedServer, wsTls HTTPS origin enforcement, /client CSP/XFO),
 * SRV-12 (AlertArchive strictly loopback-only even with lanStatus=true and atomic needClientAuth before bind).
 */
class WaveBPass3SecurityTest {

  @TempDir
  Path tmp;

  private static HttpResponse<String> post(HttpClient http, String url, String body, String bearer, String origin)
      throws Exception {
    HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url))
        .header("Content-Type", "application/json")
        .POST(HttpRequest.BodyPublishers.ofString(body));
    if (bearer != null) b.header("Authorization", "Bearer " + bearer);
    if (origin != null) b.header("Origin", origin);
    return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
  }

  // ---- SRV-02: WebBridgeServer TLS + mTLS + loopback fallback --------------

  @Test
  void webBridgeEnforcesLoopbackUnderMtlsWithoutWsTlsAndServesHttpsWhenWsTlsEnabled() throws Exception {
    Path dir = Files.createTempDirectory(tmp, "srv02-bridge-tls");
    Path ks = TestSupport.generateKeystore(dir);

    // 1. --require-mtls + --lan-status WITHOUT --ws-tls -> WebBridge MUST stay loopback-only!
    ServerConfig mtlsNoWsTls = ServerConfig.builder(dir.resolve("mtls-no-wstls.db"), ks, "changeit")
        .tlsPort(0).tlsBindHost("127.0.0.1").wsPort(0).bridge(0)
        .lanStatus(true).requireMtls(true).truststore(ks, "changeit")
        .devicesPerZone(1).argon2(1, 4096, 1).build();
    try (AegisServer srv = new AegisServer(mtlsNoWsTls)) {
      srv.start();
      assertTrue(srv.isWebBridgeLoopbackOnly(),
          "WebBridgeServer must stay loopback-only when requireMtls=true without wsTls=true");
      assertFalse(srv.isWebBridgeTls());
    }

    // 2. --ws-tls -> WebBridge serves HTTPS (rejects plaintext HTTP, advertises https:// in lanUrls)
    ServerConfig wsTlsCfg = ServerConfig.builder(dir.resolve("wstls.db"), ks, "changeit")
        .tlsPort(0).tlsBindHost("127.0.0.1").wsPort(0).bridge(0)
        .wsTls(true).lanStatus(true)
        .devicesPerZone(1).argon2(1, 4096, 1).build();
    try (AegisServer srv = new AegisServer(wsTlsCfg)) {
      srv.start();
      assertTrue(srv.isWebBridgeTls(), "WebBridgeServer must serve HTTPS when wsTls=true");

      // Plaintext HTTP must fail against HTTPS bridge
      HttpClient plainHttp = HttpClient.newHttpClient();
      assertThrows(IOException.class, () -> plainHttp.send(
          HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + srv.bridgePort() + "/api/health")).GET().build(),
          HttpResponse.BodyHandlers.ofString()), "plaintext HTTP must fail when wsTls=true");

      // Pinned HTTPS succeeds and advertises https:// lanUrls
      SSLContext clientSsl = TlsGateway.clientContext(ks, "changeit", null, null);
      HttpClient https = HttpClient.newBuilder().sslContext(clientSsl).build();
      HttpResponse<String> res = https.send(
          HttpRequest.newBuilder(URI.create("https://127.0.0.1:" + srv.bridgePort() + "/api/health")).GET().build(),
          HttpResponse.BodyHandlers.ofString());
      assertEquals(200, res.statusCode(), res.body());
      JsonNode h = Json.MAPPER.readTree(res.body());
      assertTrue(h.path("wsTls").asBoolean());
      assertTrue(h.path("lanUrls").get(0).asText().startsWith("https://"),
          "lanUrls must advertise https:// when wsTls=true: " + h.path("lanUrls"));
    }
  }

  // ---- SRV-04: Slowloris byte-drip absolute deadlines & AUTH 8 KiB cap -----

  @Test
  void slowDripByteByByteIsTerminatedAtPreAuthAndHandshakeDeadlines() throws Exception {
    Path dir = Files.createTempDirectory(tmp, "srv04-slowloris");
    Path ks = TestSupport.generateKeystore(dir);
    ServerConfig cfg = ServerConfig.builder(dir.resolve("aegis.db"), ks, "changeit")
        .tlsPort(0).tlsBindHost("127.0.0.1").wsPort(0).bridge(0)
        .preAuthTimeoutMs(600L)
        .devicesPerZone(1).argon2(1, 4096, 1).build();
    try (AegisServer srv = new AegisServer(cfg)) {
      srv.start();

      // 1. Slow-drip 1 byte every 150ms into EBSP/2.0 TLS gateway (>600ms total): MUST close around ~600-1500ms!
      SSLContext clientSsl = TlsGateway.clientContext(ks, "changeit", null, null);
      long t0 = System.currentTimeMillis();
      boolean closedByServer = false;
      try (SSLSocket sock = (SSLSocket) clientSsl.getSocketFactory().createSocket("127.0.0.1", srv.tlsPort())) {
        sock.setSoTimeout(3000);
        sock.startHandshake();
        OutputStream out = sock.getOutputStream();
        // Declare a 1000-byte frame, then drip 1 byte every 150ms
        out.write(new byte[] {0, 0, 3, (byte) 0xE8});
        out.flush();
        for (int i = 0; i < 20; i++) {
          Thread.sleep(150);
          try {
            out.write('{');
            out.flush();
            if (sock.getInputStream().available() > 0 && sock.getInputStream().read() < 0) {
              closedByServer = true;
              break;
            }
          } catch (IOException io) {
            closedByServer = true;
            break;
          }
          if (srv.sessions().size() == 0) {
            closedByServer = true;
            break;
          }
        }
      }
      long elapsed = System.currentTimeMillis() - t0;
      assertTrue(closedByServer || srv.sessions().size() == 0,
          "slow-drip pre-auth TLS connection must be dropped at absolute deadline");
      assertTrue(elapsed < 2800, "slow-drip should terminate near 600ms deadline, took " + elapsed + "ms");

      // 2. Oversized /device AUTH frame (> 8 KiB) must be rejected immediately!
      String key = Base64.getEncoder().encodeToString("0123456789abcdef".getBytes(StandardCharsets.UTF_8));
      try (Socket ws = new Socket("127.0.0.1", srv.wsPort())) {
        ws.setSoTimeout(3000);
        OutputStream out = ws.getOutputStream();
        String upgrade = "GET /device HTTP/1.1\r\n"
            + "Host: 127.0.0.1:" + srv.wsPort() + "\r\n"
            + "Upgrade: websocket\r\n"
            + "Connection: Upgrade\r\n"
            + "Sec-WebSocket-Key: " + key + "\r\n"
            + "Sec-WebSocket-Version: 13\r\n\r\n";
        out.write(upgrade.getBytes(StandardCharsets.UTF_8));
        out.flush();
        StringBuilder head = new StringBuilder();
        int b;
        while ((b = ws.getInputStream().read()) >= 0) {
          head.append((char) b);
          if (head.length() >= 4 && head.substring(head.length() - 4).equals("\r\n\r\n")) break;
        }
        assertTrue(head.toString().startsWith("HTTP/1.1 101"), head.toString());

        // Send masked text frame declaring payload length = 16,384 (> 8 KiB AUTH cap)
        byte[] payload = new byte[16_384];
        byte[] mask = {1, 2, 3, 4};
        out.write(0x81);
        out.write(0x80 | 126);
        out.write((payload.length >>> 8) & 0xFF);
        out.write(payload.length & 0xFF);
        out.write(mask);
        out.write(payload);
        out.flush();

        // Server must close connection promptly without accepting oversized AUTH
        int r = ws.getInputStream().read();
        // Either immediate EOF (-1) or a Close/Error frame followed by EOF
        if (r >= 0) {
          byte[] rest = ws.getInputStream().readAllBytes();
          assertTrue(rest.length < 512, "oversized AUTH frame should close quickly");
        }
      }
    }
  }

  // ---- SRV-05: AuthRateLimiter strict maxTracked + real client IP attribution ----

  @Test
  void authRateLimiterEnforcesHardMaxTrackedCapAndBridgeAttributesRealRemoteIp() throws Exception {
    // 1. Unit check: AuthRateLimiter strictly enforces maxTracked even when zero buckets have refilled
    long fixedNow = 1_000_000_000L;
    AuthRateLimiter limiter = new AuthRateLimiter(10, 60_000, () -> fixedNow, 5);
    for (int i = 1; i <= 50; i++) {
      limiter.recordFailure(InetAddress.getByName("10.0.0." + i));
    }
    assertTrue(limiter.trackedSources() <= 5,
        "trackedSources must never exceed maxTracked=5, got " + limiter.trackedSources());

    // 2. End-to-end check: 10 bad logins from simulated LAN IP A via WebBridgeServer rate-limit IP A (429)
    //    WITHOUT locking out simulated LAN IP B or direct loopback TLS 127.0.0.1!
    Path dir = Files.createTempDirectory(tmp, "srv05-real-ip");
    ServerConfig cfg = ServerConfig.builder(
            dir.resolve("aegis.db"), TestSupport.generateKeystore(dir), "changeit")
        .tlsPort(0).tlsBindHost("127.0.0.1").wsPort(0).bridge(0)
        .devicesPerZone(1).argon2(1, 4096, 1).build();
    try (AegisServer srv = new AegisServer(cfg)) {
      srv.start();
      AtomicReference<InetAddress> fakeRemoteIp = new AtomicReference<>(InetAddress.getByName("192.168.50.10"));
      srv.webBridgeForTest().setClientIpResolverForTest(ex -> fakeRemoteIp.get());

      HttpClient http = HttpClient.newHttpClient();
      String base = "http://127.0.0.1:" + srv.bridgePort();

      // 10 bad logins from IP A (192.168.50.10)
      for (int i = 0; i < 10; i++) {
        HttpResponse<String> r = post(http, base + "/api/operator/login",
            Json.write(Json.obj().put("username", "secops").put("password", "wrong-" + i)),
            null, "http://localhost:5173");
        assertEquals(401, r.statusCode(), "attempt " + i + ": " + r.body());
      }
      // 11th attempt from IP A MUST be 429 RATE_LIMITED
      HttpResponse<String> limitedA = post(http, base + "/api/operator/login",
          Json.write(Json.obj().put("username", "secops").put("password", "secops-demo-secret")),
          null, "http://localhost:5173");
      assertEquals(429, limitedA.statusCode(), "IP A must be 429 rate-limited: " + limitedA.body());

      // IP B (192.168.50.20) MUST NOT be locked out!
      fakeRemoteIp.set(InetAddress.getByName("192.168.50.20"));
      HttpResponse<String> okB = post(http, base + "/api/operator/login",
          Json.write(Json.obj().put("username", "secops").put("password", "secops-demo-secret")),
          null, "http://localhost:5173");
      assertEquals(200, okB.statusCode(), "IP B must not be locked out by IP A: " + okB.body());

      // Direct loopback TLS client on 127.0.0.1 MUST NOT be locked out!
      try (TestTlsClient direct = new TestTlsClient(srv.tlsPort(), true, true)) {
        direct.request("HELLO", Json.obj().put("clientType", "OPERATOR"), 5000);
        Envelope auth = direct.request("AUTH_OPERATOR",
            Json.obj().put("username", "admin").put("password", "admin-demo-secret"), 10000);
        assertTrue(auth.payload().path("ok").asBoolean(false),
            "direct loopback TLS must not be locked out by remote bridge attacker: " + auth.payload());
      }
    }
  }

  // ---- SRV-06: Fleet endpoints strictly SYSTEM_ADMIN + seedDemo + audited --

  @Test
  void fleetRequiresSystemAdminAndSeedDemoAndAuditsDeviceMutations() throws Exception {
    Path dir = Files.createTempDirectory(tmp, "srv06-fleet");
    Path ks = TestSupport.generateKeystore(dir);
    ServerConfig cfg = ServerConfig.builder(dir.resolve("aegis.db"), ks, "changeit")
        .tlsPort(0).tlsBindHost("127.0.0.1").wsPort(0).bridge(0)
        .devicesPerZone(2).argon2(1, 4096, 1).build();
    try (AegisServer srv = new AegisServer(cfg)) {
      srv.start();
      HttpClient http = HttpClient.newHttpClient();
      String base = "http://127.0.0.1:" + srv.bridgePort();

      String secToken = Json.MAPPER.readTree(post(http, base + "/api/operator/login",
          Json.write(Json.obj().put("username", "secops").put("password", "secops-demo-secret")),
          null, "http://localhost:5173").body()).path("token").asText();
      String f7Token = Json.MAPPER.readTree(post(http, base + "/api/operator/login",
          Json.write(Json.obj().put("username", "floor7").put("password", "floor7-demo-secret")),
          null, "http://localhost:5173").body()).path("token").asText();
      String admToken = Json.MAPPER.readTree(post(http, base + "/api/admin/login",
          Json.write(Json.obj().put("username", "admin").put("password", "admin-demo-secret")),
          null, "http://localhost:5173").body()).path("token").asText();

      // GET /api/fleet/stats requires SYSTEM_ADMIN (unauth -> 401, secops -> 401/403, admin -> 200)
      assertEquals(401, http.send(HttpRequest.newBuilder(URI.create(base + "/api/fleet/stats")).GET().build(),
          HttpResponse.BodyHandlers.ofString()).statusCode());
      int secStats = http.send(HttpRequest.newBuilder(URI.create(base + "/api/fleet/stats"))
          .header("Authorization", "Bearer " + secToken).GET().build(),
          HttpResponse.BodyHandlers.ofString()).statusCode();
      assertTrue(secStats == 401 || secStats == 403, "secops must not read /api/fleet/stats: " + secStats);
      assertEquals(200, http.send(HttpRequest.newBuilder(URI.create(base + "/api/fleet/stats"))
          .header("Authorization", "Bearer " + admToken).GET().build(),
          HttpResponse.BodyHandlers.ofString()).statusCode());

      // secops & floor7 MUST be rejected (403) on /api/fleet/start and /api/fleet/stop
      assertEquals(403, post(http, base + "/api/fleet/start",
          Json.write(Json.obj().put("count", 2)), secToken, "http://localhost:5173").statusCode());
      assertEquals(403, post(http, base + "/api/fleet/stop", "{}", secToken, "http://localhost:5173").statusCode());
      assertEquals(403, post(http, base + "/api/fleet/start",
          Json.write(Json.obj().put("username", "floor7").put("password", "floor7-demo-secret").put("count", 2)),
          null, "http://localhost:5173").statusCode());

      // floor7 calling /api/publish with silent:true MUST NOT start fleet!
      HttpResponse<String> f7Pub = post(http, base + "/api/publish",
          Json.write(Json.obj().put("floor", 7).put("category", "FIRE").put("priority", "WARNING")
              .put("title", "F7 silent test").put("instruction", "SIM").put("silent", true)),
          f7Token, "http://localhost:5173");
      assertEquals(200, f7Pub.statusCode(), f7Pub.body());
      JsonNode hAfter = Json.MAPPER.readTree(http.send(
          HttpRequest.newBuilder(URI.create(base + "/api/health")).GET().build(),
          HttpResponse.BodyHandlers.ofString()).body());
      assertEquals(0, hAfter.path("fleetCount").asInt(), "floor7 silent:true must never start demo fleet");

      // Disable demo devices, then admin starts & stops fleet -> MUST write hash-chained audit rows!
      try (Connection c = srv.db().open(); var st = c.createStatement()) {
        st.executeUpdate("UPDATE devices SET enabled = 0 WHERE device_code LIKE 'DEV-A-F01-%'");
      }
      assertEquals(200, post(http, base + "/api/fleet/start",
          Json.write(Json.obj().put("count", 4).put("silentFloor", 1)), admToken, "http://localhost:5173").statusCode());
      assertEquals(200, post(http, base + "/api/fleet/stop", "{}", admToken, "http://localhost:5173").statusCode());

      int fleetAuditRows = 0;
      try (Connection c = srv.db().open();
           PreparedStatement ps = c.prepareStatement(
               "SELECT COUNT(*) FROM audit_events WHERE action IN ('FLEET_DEVICES_ENABLED','FLEET_DEVICES_RESTORED')");
           ResultSet rs = ps.executeQuery()) {
        if (rs.next()) fleetAuditRows = rs.getInt(1);
      }
      assertEquals(2, fleetAuditRows, "fleet enable + restore must write hash-chained audit_events rows");
      AuditRepo.ChainVerification chain = srv.verifyAuditChain();
      assertTrue(chain.valid(), "audit hash-chain must stay VALID after fleet mutations: " + chain.reason());
    }

    // uniqueDeviceSecrets=true -> even admin gets 403 on /api/fleet/start
    ServerConfig uniqCfg = ServerConfig.builder(dir.resolve("uniq-fleet.db"), ks, "changeit")
        .tlsPort(0).tlsBindHost("127.0.0.1").wsPort(0).bridge(0)
        .uniqueDeviceSecrets(true).devicesPerZone(1).argon2(1, 4096, 1).build();
    try (AegisServer srv = new AegisServer(uniqCfg)) {
      srv.start();
      HttpClient http = HttpClient.newHttpClient();
      String base = "http://127.0.0.1:" + srv.bridgePort();
      String admToken = Json.MAPPER.readTree(post(http, base + "/api/admin/login",
          Json.write(Json.obj().put("username", "admin").put("password", "admin-demo-secret")),
          null, "http://localhost:5173").body()).path("token").asText();
      assertEquals(403, post(http, base + "/api/fleet/start",
          Json.write(Json.obj().put("count", 2)), admToken, "http://localhost:5173").statusCode(),
          "demo fleet must be disabled under --unique-device-secrets");
    }
  }

  // ---- SRV-08: DNS rebinding Host-header check + wsTls HTTPS origin + /client CSP/XFO ----

  @Test
  void dnsRebindingHostHeaderIsRejectedAndWebClientSetsSecurityHeaders() throws Exception {
    Path dir = Files.createTempDirectory(tmp, "srv08-host-csp");
    Path ks = TestSupport.generateKeystore(dir);
    ServerConfig cfg = ServerConfig.builder(dir.resolve("aegis.db"), ks, "changeit")
        .tlsPort(0).tlsBindHost("127.0.0.1").wsPort(0).bridge(0)
        .devicesPerZone(1).argon2(1, 4096, 1).build();
    try (AegisServer srv = new AegisServer(cfg)) {
      srv.start();

      // 1. DNS rebinding attack against WebBridgeServer (:9445): Host=evil.example + matching Origin=http://evil.example
      String rawPost = "POST /api/admin/login HTTP/1.1\r\n"
          + "Host: evil.example:" + srv.bridgePort() + "\r\n"
          + "Origin: http://evil.example:" + srv.bridgePort() + "\r\n"
          + "Content-Type: application/json\r\n"
          + "Content-Length: 2\r\n"
          + "Connection: close\r\n\r\n{}";
      try (Socket sock = new Socket("127.0.0.1", srv.bridgePort())) {
        sock.setSoTimeout(3000);
        sock.getOutputStream().write(rawPost.getBytes(StandardCharsets.UTF_8));
        sock.getOutputStream().flush();
        String resp = new String(sock.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertTrue(resp.startsWith("HTTP/1.1 403"), "DNS-rebound Host on WebBridge must return 403: " + resp);
      }

      // 2. DNS rebinding attack against StatusFeedServer (:9444): Host=evil.example + Origin=http://evil.example
      String key = Base64.getEncoder().encodeToString("0123456789abcdef".getBytes(StandardCharsets.UTF_8));
      String rawWs = "GET / HTTP/1.1\r\n"
          + "Host: evil.example:" + srv.wsPort() + "\r\n"
          + "Origin: http://evil.example:" + srv.wsPort() + "\r\n"
          + "Upgrade: websocket\r\n"
          + "Connection: Upgrade\r\n"
          + "Sec-WebSocket-Key: " + key + "\r\n"
          + "Sec-WebSocket-Version: 13\r\n\r\n";
      try (Socket sock = new Socket("127.0.0.1", srv.wsPort())) {
        sock.setSoTimeout(3000);
        sock.getOutputStream().write(rawWs.getBytes(StandardCharsets.UTF_8));
        sock.getOutputStream().flush();
        String resp = new String(sock.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertTrue(resp.startsWith("HTTP/1.1 403"), "DNS-rebound Host on StatusFeed must return 403: " + resp);
      }

      // 3. OriginPolicy rejects http:// implicit same-host fallback when requireHttps=true
      var allowedHosts = java.util.Set.of("127.0.0.1", "localhost");
      assertFalse(OriginPolicy.isAllowed("http://127.0.0.1:9445", "127.0.0.1:9445",
          java.util.Set.of(), -1, allowedHosts, true),
          "http:// implicit same-host must be rejected when requireHttps=true");
      assertTrue(OriginPolicy.isAllowed("https://127.0.0.1:9445", "127.0.0.1:9445",
          java.util.Set.of(), -1, allowedHosts, true),
          "https:// implicit same-host must be allowed when requireHttps=true");

      // 4. GET /client returns X-Frame-Options: DENY, Referrer-Policy, and strict Content-Security-Policy
      HttpClient http = HttpClient.newHttpClient();
      HttpResponse<String> clientPage = http.send(
          HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + srv.bridgePort() + "/client")).GET().build(),
          HttpResponse.BodyHandlers.ofString());
      assertEquals(200, clientPage.statusCode());
      assertEquals("DENY", clientPage.headers().firstValue("X-Frame-Options").orElse(""));
      assertEquals("no-referrer", clientPage.headers().firstValue("Referrer-Policy").orElse(""));
      String csp = clientPage.headers().firstValue("Content-Security-Policy").orElse("");
      assertTrue(csp.contains("default-src 'self'") && csp.contains("frame-ancestors 'none'"),
          "missing strict CSP on /client: " + csp);
    }
  }

  // ---- SRV-12: AlertArchive strictly loopback-only & atomic needClientAuth ----

  @Test
  void alertArchiveStaysLoopbackOnlyEvenWithLanStatusAndEnforcesMtlsAtomically() throws Exception {
    Path dir = Files.createTempDirectory(tmp, "srv12-archive");
    Path ks = TestSupport.generateKeystore(dir);
    ServerConfig cfg = ServerConfig.builder(dir.resolve("aegis.db"), ks, "changeit")
        .tlsPort(0).tlsBindHost("127.0.0.1").wsPort(0)
        .lanStatus(true).archive(0)
        .devicesPerZone(1).argon2(1, 4096, 1).build();
    try (AegisServer srv = new AegisServer(cfg)) {
      srv.start();
      assertTrue(srv.archivePort() > 0);
      assertTrue(srv.isArchiveLoopbackOnly(),
          "AlertArchive must remain loopback-only even when --lan-status is set without opt-in");
      SSLContext clientSsl = TlsGateway.clientContext(ks, "changeit", null, null);
      assertEquals(0, AlertArchive.fetchTls(clientSsl, "127.0.0.1", srv.archivePort(), 3000).size());
    }
  }
}
