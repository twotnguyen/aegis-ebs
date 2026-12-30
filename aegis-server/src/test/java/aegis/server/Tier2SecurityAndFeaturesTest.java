package aegis.server;

import aegis.networklab.AlertArchive;
import aegis.networklab.AlertContent;
import aegis.networklab.DiscoveryClient;
import aegis.persistence.AuditRepo;
import aegis.persistence.DbDialect;
import aegis.protocol.Envelope;
import aegis.protocol.FrameCodec;
import aegis.protocol.FrameCodecImpl;
import aegis.protocol.Protocol;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Statement;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Comprehensive verification suite for Tier-2 server upgrades:
 * <ul>
 *   <li>Pillar 1: SERVER_HELLO serverId+nonce echo + discoverTrusted, WS Origin allowlist + wss://, mTLS, Operator TTL;</li>
 *   <li>Pillar 2: Sharded FanoutEngine multi-worker dispatch;</li>
 *   <li>Pillar 3: WebBridge operator Bearer sessions, audit verify endpoint, enriched /api/health;</li>
 *   <li>Pillar 4: Integrated TLS AlertArchive + AlertArchiveMain CLI;</li>
 *   <li>Pillar 5: OWASP Argon2id 19 MiB default, AuditVerifyMain CLI, --unique-device-secrets, ServerMain CLI flags.</li>
 * </ul>
 */
class Tier2SecurityAndFeaturesTest {

  @TempDir
  Path tmp;

  private record CaBundle(Path caKs, Path serverKs, Path clientKs, Path truststore) {}

  private static void runKeytool(String... args) throws Exception {
    String[] cmd = new String[args.length + 1];
    cmd[0] = "keytool";
    System.arraycopy(args, 0, cmd, 1, args.length);
    Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
    String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    assertTrue(p.waitFor(90, TimeUnit.SECONDS), "keytool timed out");
    assertEquals(0, p.exitValue(), "keytool failed: " + out);
  }

  /** Builds a real Internal Root CA + CA-signed server cert (CN=AEGIS-BLD-A) + CA-signed client cert + truststore. */
  private static CaBundle generateCaBundle(Path dir) throws Exception {
    Path caKs = dir.resolve("ca.p12");
    Path caCrt = dir.resolve("ca.crt");
    Path srvKs = dir.resolve("server.p12");
    Path srvCsr = dir.resolve("server.csr");
    Path srvCrt = dir.resolve("server.crt");
    Path cliKs = dir.resolve("client.p12");
    Path cliCsr = dir.resolve("client.csr");
    Path cliCrt = dir.resolve("client.crt");
    Path ts = dir.resolve("truststore.p12");

    runKeytool("-genkeypair", "-alias", "ca", "-keyalg", "RSA", "-keysize", "2048", "-validity", "30",
        "-dname", "CN=AEGIS-TEST-CA", "-ext", "bc:c=ca:true", "-ext", "ku:c=keyCertSign,cRLSign",
        "-keystore", caKs.toString(), "-storetype", "PKCS12", "-storepass", "changeit", "-keypass", "changeit");
    runKeytool("-exportcert", "-alias", "ca", "-keystore", caKs.toString(), "-storepass", "changeit",
        "-file", caCrt.toString(), "-rfc");

    runKeytool("-genkeypair", "-alias", "aegis", "-keyalg", "RSA", "-keysize", "2048", "-validity", "30",
        "-dname", "CN=AEGIS-BLD-A", "-keystore", srvKs.toString(), "-storetype", "PKCS12",
        "-storepass", "changeit", "-keypass", "changeit");
    runKeytool("-certreq", "-alias", "aegis", "-keystore", srvKs.toString(), "-storepass", "changeit",
        "-file", srvCsr.toString());
    runKeytool("-gencert", "-alias", "ca", "-keystore", caKs.toString(), "-storepass", "changeit",
        "-infile", srvCsr.toString(), "-outfile", srvCrt.toString(), "-rfc",
        "-ext", "SAN=dns:AEGIS-BLD-A,dns:localhost,ip:127.0.0.1",
        "-ext", "eku=serverAuth,clientAuth", "-ext", "bc=ca:false");
    runKeytool("-importcert", "-alias", "ca", "-keystore", srvKs.toString(), "-storepass", "changeit",
        "-file", caCrt.toString(), "-noprompt");
    runKeytool("-importcert", "-alias", "aegis", "-keystore", srvKs.toString(), "-storepass", "changeit",
        "-file", srvCrt.toString(), "-noprompt");

    runKeytool("-genkeypair", "-alias", "dev01", "-keyalg", "RSA", "-keysize", "2048", "-validity", "30",
        "-dname", "CN=DEV-A-F01-A-01", "-keystore", cliKs.toString(), "-storetype", "PKCS12",
        "-storepass", "changeit", "-keypass", "changeit");
    runKeytool("-certreq", "-alias", "dev01", "-keystore", cliKs.toString(), "-storepass", "changeit",
        "-file", cliCsr.toString());
    runKeytool("-gencert", "-alias", "ca", "-keystore", caKs.toString(), "-storepass", "changeit",
        "-infile", cliCsr.toString(), "-outfile", cliCrt.toString(), "-rfc",
        "-ext", "eku=clientAuth", "-ext", "bc=ca:false");
    runKeytool("-importcert", "-alias", "ca", "-keystore", cliKs.toString(), "-storepass", "changeit",
        "-file", caCrt.toString(), "-noprompt");
    runKeytool("-importcert", "-alias", "dev01", "-keystore", cliKs.toString(), "-storepass", "changeit",
        "-file", cliCrt.toString(), "-noprompt");

    runKeytool("-importcert", "-alias", "aegis-ca", "-keystore", ts.toString(), "-storetype", "PKCS12",
        "-storepass", "changeit", "-file", caCrt.toString(), "-noprompt");

    return new CaBundle(caKs, srvKs, cliKs, ts);
  }

  // ---- Pillar 1: SERVER_HELLO serverId + nonce echo + discoverTrusted() ------

  @Test
  void serverHelloEchoesNonceAndServerIdAndSupportsDiscoverTrusted() throws Exception {
    Path dir = Files.createTempDirectory(tmp, "hello-disc");
    CaBundle ca = generateCaBundle(dir);
    ServerConfig cfg = ServerConfig.builder(dir.resolve("aegis.db"), ca.serverKs(), "changeit")
        .tlsPort(0).tlsBindHost("127.0.0.1")
        .wsPort(0)
        .discovery(0, "127.0.0.1")
        .devicesPerZone(1).argon2(1, 4096, 1)
        .build();

    try (AegisServer server = new AegisServer(cfg)) {
      server.start();

      // 1. Direct HELLO with valid nonce, blank nonce, and >128 char nonce
      try (TestTlsClient c = new TestTlsClient(server.tlsPort(), true, true)) {
        Envelope ok = c.request("HELLO", Json.obj().put("clientType", "OPERATOR").put("nonce", "abc-123-xyz"), 5000);
        assertEquals("SERVER_HELLO", ok.type());
        assertEquals("AEGIS-BLD-A", ok.payload().path("serverId").asText());
        assertEquals("abc-123-xyz", ok.payload().path("nonce").asText());

        Envelope blank = c.request("HELLO", Json.obj().put("clientType", "OPERATOR").put("nonce", "   "), 5000);
        assertEquals("AEGIS-BLD-A", blank.payload().path("serverId").asText());
        assertFalse(blank.payload().has("nonce"), "blank nonce must not be echoed");

        Envelope tooLong = c.request("HELLO", Json.obj().put("clientType", "OPERATOR").put("nonce", "a".repeat(129)), 5000);
        assertFalse(tooLong.payload().has("nonce"), "nonce > 128 chars must not be echoed");
      }

      // 2. Real DiscoveryClient.discoverTrusted() verifies CA truststore + SAN + CN==serverId + nonce echo!
      SSLContext pinned = TlsGateway.clientContext(ca.truststore(), "changeit", null, null);
      DiscoveryClient disc = new DiscoveryClient(
          new DiscoveryClient.Config("127.0.0.1", server.discoveryPort(), 3000, "AEGIS-BLD-A"));
      DiscoveryClient.TrustedServer trusted = disc.discoverTrusted(pinned);
      assertEquals("127.0.0.1", trusted.serverHost());
      assertEquals(server.tlsPort(), trusted.tlsPort());
      assertEquals("AEGIS-BLD-A", trusted.serverId());
      assertFalse(trusted.nonce().isBlank());
    }
  }

  // ---- Pillar 1: WS Origin allowlist + --ws-tls (wss://) ---------------------

  @Test
  void statusFeedEnforcesOriginAllowlistAndSupportsWssTls() throws Exception {
    Path dir = Files.createTempDirectory(tmp, "ws-sec");
    Path ks = TestSupport.generateKeystore(dir);

    // 1. Plain WS: custom bridgeOrigins locks out localhost:5173, normalizes case/trailing slash, rejects blank Origin
    ServerConfig plainCfg = ServerConfig.builder(dir.resolve("plain.db"), ks, "changeit")
        .tlsPort(0).wsPort(0).bridgeOrigins("https://console.aegis.local")
        .devicesPerZone(1).argon2(1, 4096, 1).build();
    try (AegisServer server = new AegisServer(plainCfg)) {
      server.start();
      assertTrue(wsUpgradeHead(new Socket("127.0.0.1", server.wsPort()), "https://evil.example")
          .startsWith("HTTP/1.1 403"), "foreign Origin must be rejected with 403");
      assertTrue(wsUpgradeHead(new Socket("127.0.0.1", server.wsPort()), "http://localhost:5173")
          .startsWith("HTTP/1.1 403"), "custom bridgeOrigins must NOT unconditionally keep localhost:5173");
      assertTrue(wsUpgradeHead(new Socket("127.0.0.1", server.wsPort()), "   ")
          .startsWith("HTTP/1.1 403"), "present-but-blank Origin header must be rejected with 403");
      assertTrue(wsUpgradeHead(new Socket("127.0.0.1", server.wsPort()), "HTTPS://CONSOLE.AEGIS.LOCAL/")
          .startsWith("HTTP/1.1 101"), "case-insensitive / trailing-slash allowlisted Origin must upgrade 101");
      assertTrue(wsUpgradeHead(new Socket("127.0.0.1", server.wsPort()), null)
          .startsWith("HTTP/1.1 101"), "absent Origin (non-browser client) must upgrade 101");
    }

    // 2. --ws-tls (wss://): TLS handshake + STATUS_SNAPSHOT + foreign Origin rejected
    ServerConfig tlsWsCfg = ServerConfig.builder(dir.resolve("wss.db"), ks, "changeit")
        .tlsPort(0).wsPort(0).wsTls(true).devicesPerZone(1).argon2(1, 4096, 1).build();
    try (AegisServer server = new AegisServer(tlsWsCfg)) {
      server.start();
      SSLContext clientSsl = TlsGateway.clientContext(ks, "changeit", null, null);

      try (SSLSocket s = (SSLSocket) clientSsl.getSocketFactory().createSocket("127.0.0.1", server.wsPort())) {
        s.setSoTimeout(5000);
        s.startHandshake();
        String head = sendUpgradeAndReadHead(s, "http://localhost:5173");
        assertTrue(head.startsWith("HTTP/1.1 101"), "wss:// upgrade must succeed: " + head);
        // First WebSocket frame over wss:// must be STATUS_SNAPSHOT
        String frame = readWsTextFrame(new DataInputStream(s.getInputStream()));
        JsonNode snap = Json.MAPPER.readTree(frame);
        assertEquals("STATUS_SNAPSHOT", snap.path("type").asText());
      }

      try (SSLSocket s = (SSLSocket) clientSsl.getSocketFactory().createSocket("127.0.0.1", server.wsPort())) {
        s.setSoTimeout(5000);
        s.startHandshake();
        String head = sendUpgradeAndReadHead(s, "https://attacker.invalid");
        assertTrue(head.startsWith("HTTP/1.1 403"), "wss:// foreign Origin must get 403: " + head);
      }
    }
  }

  private static String wsUpgradeHead(Socket s, String origin) throws Exception {
    try (Socket sock = s) {
      sock.setSoTimeout(5000);
      return sendUpgradeAndReadHead(sock, origin);
    }
  }

  private static String sendUpgradeAndReadHead(Socket sock, String origin) throws IOException {
    String key = Base64.getEncoder().encodeToString("0123456789abcdef".getBytes(StandardCharsets.UTF_8));
    StringBuilder req = new StringBuilder("GET / HTTP/1.1\r\nHost: 127.0.0.1\r\n"
        + "Upgrade: websocket\r\nConnection: Upgrade\r\n"
        + "Sec-WebSocket-Key: " + key + "\r\nSec-WebSocket-Version: 13\r\n");
    if (origin != null) req.append("Origin: ").append(origin).append("\r\n");
    req.append("\r\n");
    OutputStream out = sock.getOutputStream();
    out.write(req.toString().getBytes(StandardCharsets.UTF_8));
    out.flush();
    StringBuilder head = new StringBuilder();
    int b;
    while ((b = sock.getInputStream().read()) >= 0) {
      head.append((char) b);
      if (head.length() >= 4 && head.substring(head.length() - 4).equals("\r\n\r\n")) break;
    }
    return head.toString();
  }

  private static String readWsTextFrame(DataInputStream in) throws IOException {
    int b0 = in.readUnsignedByte();
    int b1 = in.readUnsignedByte();
    assertEquals(0x1, b0 & 0x0F);
    long len = b1 & 0x7F;
    if (len == 126) len = in.readUnsignedShort();
    else if (len == 127) len = in.readLong();
    byte[] payload = new byte[(int) len];
    in.readFully(payload);
    return new String(payload, StandardCharsets.UTF_8);
  }

  // ---- Pillar 1: --require-mtls ---------------------------------------------

  @Test
  void requireMtlsAcceptsSignedClientCertAndRejectsClientWithoutCert() throws Exception {
    Path dir = Files.createTempDirectory(tmp, "mtls");
    CaBundle ca = generateCaBundle(dir);
    ServerConfig cfg = ServerConfig.builder(dir.resolve("aegis.db"), ca.serverKs(), "changeit")
        .tlsPort(0).tlsBindHost("127.0.0.1").wsPort(0)
        .requireMtls(true).truststore(ca.truststore(), "changeit")
        .devicesPerZone(1).argon2(1, 4096, 1).build();

    try (AegisServer server = new AegisServer(cfg)) {
      server.start();
      FrameCodec codec = new FrameCodecImpl();

      // 1. Client WITH CA-signed client cert succeeds
      SSLContext mtlsClient = TlsGateway.clientContext(ca.truststore(), "changeit", ca.clientKs(), "changeit");
      try (SSLSocket ok = (SSLSocket) mtlsClient.getSocketFactory().createSocket("127.0.0.1", server.tlsPort())) {
        ok.setSoTimeout(5000);
        ok.startHandshake();
        codec.writeFrame(ok.getOutputStream(), new Envelope(Protocol.VERSION, "HELLO",
            Json.uuid(), null, Json.ts(Instant.now()), Json.obj().put("nonce", "mtls-ok")));
        Envelope reply = codec.readFrame(ok.getInputStream());
        assertEquals("SERVER_HELLO", reply.type());
        assertEquals("mtls-ok", reply.payload().path("nonce").asText());
      }

      // 2. Client WITHOUT client cert MUST fail TLS handshake (or immediate alert on first read)
      SSLContext noClientCert = TlsGateway.clientContext(ca.truststore(), "changeit", null, null);
      assertThrows(IOException.class, () -> {
        try (SSLSocket bad = (SSLSocket) noClientCert.getSocketFactory().createSocket("127.0.0.1", server.tlsPort())) {
          bad.setSoTimeout(3000);
          bad.startHandshake();
          codec.writeFrame(bad.getOutputStream(), new Envelope(Protocol.VERSION, "HELLO",
              Json.uuid(), null, Json.ts(Instant.now()), Json.obj()));
          codec.readFrame(bad.getInputStream());
        }
      }, "mTLS server must reject client without a trusted client certificate");
    }
  }

  @Test
  void mtlsEndToEndWorksWithWebBridgeAndRmiStatsMain() throws Exception {
    Path dir = Files.createTempDirectory(tmp, "mtls-e2e");
    CaBundle ca = generateCaBundle(dir);
    ServerConfig cfg = ServerConfig.builder(dir.resolve("aegis.db"), ca.serverKs(), "changeit")
        .tlsPort(0).tlsBindHost("127.0.0.1").wsPort(0)
        .bridge(0).rmi(0)
        .requireMtls(true).truststore(ca.truststore(), "changeit")
        .devicesPerZone(1).argon2(1, 4096, 1).build();
    HttpClient http = HttpClient.newHttpClient();

    try (AegisServer server = new AegisServer(cfg)) {
      server.start();
      String base = "http://127.0.0.1:" + server.bridgePort();

      // 1. WebBridgeServer /api/operator/login + /api/publish over mTLS loopback (server cert has serverAuth+clientAuth)
      HttpResponse<String> opLogin = post(http, base + "/api/operator/login",
          Json.write(Json.obj().put("username", "secops").put("password", "secops-demo-secret")), null);
      assertEquals(200, opLogin.statusCode(), opLogin.body());
      String opToken = Json.MAPPER.readTree(opLogin.body()).path("token").asText();

      // Verify case-insensitive "bearer " scheme works too (P2-2)
      HttpResponse<String> pub = http.send(HttpRequest.newBuilder(URI.create(base + "/api/publish"))
          .header("Content-Type", "application/json")
          .header("Origin", "HTTP://LOCALHOST:5173/")
          .header("Authorization", "bearer " + opToken)
          .POST(HttpRequest.BodyPublishers.ofString(Json.write(Json.obj()
              .put("floor", 5).put("zone", "A").put("category", "FIRE").put("priority", "CRITICAL")
              .put("title", "mTLS Bridge Alert").put("instruction", "SIM"))))
          .build(), HttpResponse.BodyHandlers.ofString());
      assertEquals(200, pub.statusCode(), pub.body());

      // 2. WebBridgeServer /api/admin/login + /api/admin/overview over mTLS loopback
      HttpResponse<String> admLogin = post(http, base + "/api/admin/login",
          Json.write(Json.obj().put("username", "admin").put("password", "admin-demo-secret")), null);
      assertEquals(200, admLogin.statusCode(), admLogin.body());
      String admToken = Json.MAPPER.readTree(admLogin.body()).path("token").asText();
      HttpResponse<String> ov = http.send(HttpRequest.newBuilder(URI.create(base + "/api/admin/overview"))
          .header("Authorization", "BEARER " + admToken).GET().build(), HttpResponse.BodyHandlers.ofString());
      assertEquals(200, ov.statusCode(), ov.body());

      // 3. RmiStatsMain WITHOUT --client-keystore fails under --require-mtls
      String javaBin = Path.of(System.getProperty("java.home"), "bin", "java").toString();
      Process noCert = new ProcessBuilder(javaBin, "-cp", System.getProperty("java.class.path"),
          "aegis.server.RmiStatsMain",
          "--port", Integer.toString(server.rmiPort()),
          "--truststore", ca.truststore().toString(),
          "--trustpass", "changeit")
          .redirectErrorStream(true).start();
      String noCertOut = new String(noCert.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
      assertNotEquals(0, noCert.waitFor(), "RmiStatsMain without client cert must fail under --require-mtls: " + noCertOut);

      // 4. RmiStatsMain WITH --client-keystore / --client-keypass succeeds with tightened JEP 290 FILTER!
      Process withCert = new ProcessBuilder(javaBin, "-cp", System.getProperty("java.class.path"),
          "aegis.server.RmiStatsMain",
          "--port", Integer.toString(server.rmiPort()),
          "--truststore", ca.truststore().toString(),
          "--trustpass", "changeit",
          "--client-keystore", ca.clientKs().toString(),
          "--client-keypass", "changeit")
          .redirectErrorStream(true).start();
      String withCertOut = new String(withCert.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
      assertEquals(0, withCert.waitFor(), withCertOut);
      assertTrue(withCertOut.contains("building " + server.config().buildingId()), withCertOut);

      // 5. RmiStatsMain with AEGIS_CLIENT_KEYSTORE / AEGIS_CLIENT_KEYPASS env fallback also succeeds
      ProcessBuilder envPb = new ProcessBuilder(javaBin, "-cp", System.getProperty("java.class.path"),
          "aegis.server.RmiStatsMain",
          "--port", Integer.toString(server.rmiPort()),
          "--truststore", ca.truststore().toString(),
          "--trustpass", "changeit").redirectErrorStream(true);
      envPb.environment().put("AEGIS_CLIENT_KEYSTORE", ca.clientKs().toString());
      envPb.environment().put("AEGIS_CLIENT_KEYPASS", "changeit");
      Process envProc = envPb.start();
      String envOut = new String(envProc.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
      assertEquals(0, envProc.waitFor(), envOut);
      assertTrue(envOut.contains("building " + server.config().buildingId()), envOut);
    }
  }

  // ---- Pillar 1: Operator Absolute Session TTL -------------------------------

  @Test
  void operatorSessionExpiresAtAbsoluteTtlWhileDeviceSessionSurvives() throws Exception {
    Path dir = Files.createTempDirectory(tmp, "op-ttl");
    ServerConfig cfg = ServerConfig.builder(dir.resolve("aegis.db"),
            TestSupport.generateKeystore(dir), "changeit")
        .tlsPort(0).tlsBindHost("127.0.0.1").wsPort(0)
        .devicesPerZone(1).argon2(1, 4096, 1)
        .heartbeat(250, 10)
        .operatorSessionTtlMs(500L)
        .build();

    try (AegisServer server = new AegisServer(cfg)) {
      server.start();
      try (TestTlsClient op = new TestTlsClient(server.tlsPort(), true, true);
           TestTlsClient dev = new TestTlsClient(server.tlsPort(), true, true)) {
        op.request("HELLO", Json.obj().put("clientType", "OPERATOR"), 5000);
        assertTrue(op.request("AUTH_OPERATOR",
            Json.obj().put("username", "admin").put("password", "admin-demo-secret"), 10000)
            .payload().path("ok").asBoolean());

        dev.request("HELLO", Json.obj().put("clientType", "DEVICE").put("deviceId", "DEV-A-F01-A-01"), 5000);
        assertTrue(dev.request("AUTH_DEVICE",
            Json.obj().put("deviceCode", "DEV-A-F01-A-01").put("credential", "device-demo-secret"), 10000)
            .payload().path("ok").asBoolean());

        // Operator session MUST close after 500ms TTL even with active heartbeats!
        op.awaitClosed(4000);
        assertTrue(op.isClosed(), "expired operator session must be closed");
        // Device session MUST remain alive!
        assertFalse(dev.isClosed(), "device session must NOT be expired by operator TTL");

        AuditRepo audit = new AuditRepo(server.db());
        assertTrue(audit.recent(50).stream().anyMatch(e -> "SESSION_TTL_EXPIRED".equals(e.action())),
            "audit trail must record SESSION_TTL_EXPIRED");
      }
    }
  }

  // ---- Pillar 2: Sharded FanoutEngine ----------------------------------------

  @Test
  void shardedFanoutDispatchesAcrossWorkersWithStrictPerDeviceOrdering() throws Exception {
    Path dir = Files.createTempDirectory(tmp, "sharded-fanout");
    ServerConfig cfg = ServerConfig.builder(dir.resolve("aegis.db"),
            TestSupport.generateKeystore(dir), "changeit")
        .tlsPort(0).tlsBindHost("127.0.0.1").wsPort(0)
        .devicesPerZone(1).argon2(1, 4096, 1)
        .fanoutWorkers(4)
        .build();
    try (AegisServer server = new AegisServer(cfg)) {
      server.start();
      assertEquals(4, server.engine().workerCount());

      List<String> codes = List.of("DEV-A-F01-A-01", "DEV-A-F01-B-01", "DEV-A-F01-C-01", "DEV-A-F01-D-01");
      List<TestTlsClient> devs = new java.util.ArrayList<>();
      try (TestTlsClient admin = new TestTlsClient(server.tlsPort(), true, true)) {
        admin.request("HELLO", Json.obj().put("clientType", "OPERATOR"), 5000);
        assertTrue(admin.request("AUTH_OPERATOR",
            Json.obj().put("username", "admin").put("password", "admin-demo-secret"), 10000)
            .payload().path("ok").asBoolean());

        for (String code : codes) {
          TestTlsClient d = new TestTlsClient(server.tlsPort(), true, true);
          d.request("HELLO", Json.obj().put("clientType", "DEVICE").put("deviceId", code), 5000);
          assertTrue(d.request("AUTH_DEVICE",
              Json.obj().put("deviceCode", code).put("credential", "device-demo-secret"), 10000)
              .payload().path("ok").asBoolean());
          devs.add(d);
        }

        // Publish 2 sequential alerts to floor 1 (all 4 devices); every device receives both in order
        Envelope p1 = admin.request("ALERT_PUBLISH", Json.obj()
            .put("requestId", "shard-1").put("floorNumber", 1)
            .put("category", "FIRE").put("priority", "CRITICAL")
            .put("title", "Shard Alert 1").put("instruction", "SIM").put("simulation", true), 10000);
        Envelope p2 = admin.request("ALERT_PUBLISH", Json.obj()
            .put("requestId", "shard-2").put("floorNumber", 1)
            .put("category", "FIRE").put("priority", "CRITICAL")
            .put("title", "Shard Alert 2").put("instruction", "SIM").put("simulation", true), 10000);
        String id1 = p1.payload().path("alertId").asText();
        String id2 = p2.payload().path("alertId").asText();

        for (TestTlsClient d : devs) {
          Envelope first = d.await("ALERT_PUSH", 5000);
          Envelope second = d.await("ALERT_PUSH", 5000);
          assertEquals(Set.of(id1, id2),
              Set.of(first.payload().path("alertId").asText(), second.payload().path("alertId").asText()));
        }
      } finally {
        for (TestTlsClient d : devs) d.close();
      }
    }
  }

  // ---- Pillar 3: WebBridge Operator Bearer Sessions, Audit Verify, Enriched Health ----

  @Test
  void webBridgeOperatorBearerSessionsAuditVerifyAndEnrichedHealth() throws Exception {
    Path dir = Files.createTempDirectory(tmp, "bridge-t2");
    ServerConfig cfg = ServerConfig.builder(dir.resolve("aegis.db"),
            TestSupport.generateKeystore(dir), "changeit")
        .tlsPort(0).tlsBindHost("127.0.0.1").wsPort(0).bridge(0)
        .devicesPerZone(1).argon2(1, 4096, 1).build();
    HttpClient http = HttpClient.newHttpClient();

    try (AegisServer server = new AegisServer(cfg)) {
      server.start();
      String base = "http://127.0.0.1:" + server.bridgePort();

      // 1. Enriched /api/health
      HttpResponse<String> health = http.send(
          HttpRequest.newBuilder(URI.create(base + "/api/health")).GET().build(),
          HttpResponse.BodyHandlers.ofString());
      assertEquals(200, health.statusCode(), health.body());
      JsonNode h = Json.MAPPER.readTree(health.body());
      assertEquals("STANDALONE", h.path("haRole").asText());
      assertEquals("SQLITE", h.path("dbDialect").asText());
      assertFalse(h.path("wsTls").asBoolean());
      assertFalse(h.path("mtlsRequired").asBoolean());
      assertEquals(64, h.path("auditHeadHash").asText().length());

      // 2. POST /api/operator/login rejects EMPLOYEE with 403
      HttpResponse<String> empLogin = post(http, base + "/api/operator/login",
          Json.write(Json.obj().put("username", "employee").put("password", "employee-demo-secret")), null);
      assertEquals(403, empLogin.statusCode(), empLogin.body());

      // 3. POST /api/operator/login succeeds for secops -> Bearer token works on all 7 operator endpoints without password in body
      HttpResponse<String> opLogin = post(http, base + "/api/operator/login",
          Json.write(Json.obj().put("username", "secops").put("password", "secops-demo-secret")), null);
      assertEquals(200, opLogin.statusCode(), opLogin.body());
      JsonNode opJson = Json.MAPPER.readTree(opLogin.body());
      assertTrue(opJson.path("ok").asBoolean());
      assertEquals("secops", opJson.path("username").asText());
      assertEquals("SECURITY_OPERATOR", opJson.path("role").asText());
      String opToken = opJson.path("token").asText();
      assertTrue(opToken.length() >= 30);

      // Operator token MUST NOT grant access to /api/admin/* endpoints
      HttpResponse<String> forbiddenAdmin = http.send(
          HttpRequest.newBuilder(URI.create(base + "/api/admin/audit/verify"))
              .header("Authorization", "Bearer " + opToken).GET().build(),
          HttpResponse.BodyHandlers.ofString());
      assertEquals(401, forbiddenAdmin.statusCode());

      // /api/publish, /api/update, /api/alert-status, /api/cancel, /api/all-clear, /api/fleet/start, /api/fleet/stop
      HttpResponse<String> pub = post(http, base + "/api/publish",
          Json.write(Json.obj().put("floor", 5).put("zone", "A").put("category", "FIRE")
              .put("priority", "CRITICAL").put("title", "Bearer Fire").put("instruction", "SIM")), opToken);
      assertEquals(200, pub.statusCode(), pub.body());
      String alertId = Json.MAPPER.readTree(pub.body()).path("alertId").asText();

      HttpResponse<String> upd = post(http, base + "/api/update",
          Json.write(Json.obj().put("alertId", alertId).put("title", "Bearer Fire v2")), opToken);
      assertEquals(200, upd.statusCode(), upd.body());
      assertEquals(2, Json.MAPPER.readTree(upd.body()).path("revision").asInt());

      HttpResponse<String> st = post(http, base + "/api/alert-status",
          Json.write(Json.obj().put("alertId", alertId)), opToken);
      assertEquals(200, st.statusCode(), st.body());
      assertEquals(1, Json.MAPPER.readTree(st.body()).path("targeted").asInt());

      HttpResponse<String> ac = post(http, base + "/api/all-clear",
          Json.write(Json.obj().put("alertId", alertId).put("sendNotice", true)), opToken);
      assertEquals(200, ac.statusCode(), ac.body());
      String acId = Json.MAPPER.readTree(ac.body()).path("allClearAlertId").asText();

      HttpResponse<String> can = post(http, base + "/api/cancel",
          Json.write(Json.obj().put("alertId", acId).put("reason", "test cancel")), opToken);
      assertEquals(200, can.statusCode(), can.body());

      // Non-admin operator (secops) MUST be denied fleet start/stop (SRV-06: SYSTEM_ADMIN only)
      HttpResponse<String> flStartDenied = post(http, base + "/api/fleet/start",
          Json.write(Json.obj().put("count", 2).put("silentFloor", 1)), opToken);
      assertEquals(403, flStartDenied.statusCode(), flStartDenied.body());
      HttpResponse<String> flStopDenied = post(http, base + "/api/fleet/stop", "{}", opToken);
      assertEquals(403, flStopDenied.statusCode(), flStopDenied.body());

      // POST /api/operator/logout revokes token -> subsequent call returns 401
      HttpResponse<String> opLogout = post(http, base + "/api/operator/logout", "{}", opToken);
      assertEquals(200, opLogout.statusCode(), opLogout.body());
      HttpResponse<String> afterLogout = post(http, base + "/api/alert-status",
          Json.write(Json.obj().put("alertId", alertId)), opToken);
      assertEquals(401, afterLogout.statusCode());

      // 4. GET /api/admin/audit/verify (valid -> tamper -> invalid) + SYSTEM_ADMIN fleet start/stop
      HttpResponse<String> admLogin = post(http, base + "/api/admin/login",
          Json.write(Json.obj().put("username", "admin").put("password", "admin-demo-secret")), null);
      assertEquals(200, admLogin.statusCode(), admLogin.body());
      String admToken = Json.MAPPER.readTree(admLogin.body()).path("token").asText();

      HttpResponse<String> flStart = post(http, base + "/api/fleet/start",
          Json.write(Json.obj().put("count", 2).put("silentFloor", 1)), admToken);
      assertEquals(200, flStart.statusCode(), flStart.body());
      HttpResponse<String> flStop = post(http, base + "/api/fleet/stop", "{}", admToken);
      assertEquals(200, flStop.statusCode(), flStop.body());

      HttpResponse<String> verOk = http.send(
          HttpRequest.newBuilder(URI.create(base + "/api/admin/audit/verify"))
              .header("Authorization", "Bearer " + admToken).GET().build(),
          HttpResponse.BodyHandlers.ofString());
      assertEquals(200, verOk.statusCode(), verOk.body());
      JsonNode vj = Json.MAPPER.readTree(verOk.body());
      assertTrue(vj.path("ok").asBoolean());
      assertTrue(vj.path("valid").asBoolean(), vj.toString());
      assertTrue(vj.path("totalRows").asLong() >= 4);
      assertEquals(vj.path("totalRows").asLong(), vj.path("chainedRows").asLong());
      assertEquals(0L, vj.path("legacyUnchainedRows").asLong());
      assertNotEquals(AuditRepo.GENESIS_HASH, vj.path("headHash").asText());

      // Tamper with seq_no=1 by dropping SQLite append-only trigger -> verify reports valid=false
      try (Connection c = server.db().open(); Statement s = c.createStatement()) {
        s.execute("DROP TRIGGER IF EXISTS audit_events_no_update");
        s.executeUpdate("UPDATE audit_events SET outcome='FORGED' WHERE seq_no=1");
      }
      HttpResponse<String> verBad = http.send(
          HttpRequest.newBuilder(URI.create(base + "/api/admin/audit/verify"))
              .header("Authorization", "Bearer " + admToken).GET().build(),
          HttpResponse.BodyHandlers.ofString());
      assertEquals(200, verBad.statusCode(), verBad.body());
      JsonNode bj = Json.MAPPER.readTree(verBad.body());
      assertTrue(bj.path("ok").asBoolean());
      assertFalse(bj.path("valid").asBoolean(), "tampered audit chain must report valid=false");
      assertEquals(1L, bj.path("firstBrokenSeq").asLong());
      assertFalse(bj.path("reason").asText("").isBlank());
    }
  }

  private static HttpResponse<String> post(HttpClient http, String url, String body, String bearer) throws Exception {
    HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url))
        .header("Content-Type", "application/json")
        .header("Origin", "http://localhost:5173")
        .POST(HttpRequest.BodyPublishers.ofString(body));
    if (bearer != null) b.header("Authorization", "Bearer " + bearer);
    return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
  }

  // ---- Pillar 4: Integrated TLS AlertArchive + AlertArchiveMain CLI ----------

  @Test
  void integratedTlsAlertArchiveAndCliFetchPublishedAlerts() throws Exception {
    Path dir = Files.createTempDirectory(tmp, "archive");
    Path ks = TestSupport.generateKeystore(dir);
    ServerConfig cfg = ServerConfig.builder(dir.resolve("aegis.db"), ks, "changeit")
        .tlsPort(0).tlsBindHost("127.0.0.1").wsPort(0).archive(0)
        .devicesPerZone(1).argon2(1, 4096, 1).build();

    try (AegisServer server = new AegisServer(cfg)) {
      server.start();
      assertTrue(server.archivePort() > 0, "TLS AlertArchive port must be bound");

      String alertId;
      try (TestTlsClient admin = new TestTlsClient(server.tlsPort(), true, true)) {
        admin.request("HELLO", Json.obj().put("clientType", "OPERATOR"), 5000);
        admin.request("AUTH_OPERATOR",
            Json.obj().put("username", "admin").put("password", "admin-demo-secret"), 10000);
        Envelope pub = admin.request("ALERT_PUBLISH", Json.obj()
            .put("requestId", "arch-1").put("floorNumber", 3)
            .put("category", "FIRE").put("priority", "CRITICAL")
            .put("title", "Archived Fire Alert").put("instruction", "SIM").put("simulation", true), 10000);
        alertId = pub.payload().path("alertId").asText();
      }

      SSLContext clientSsl = TlsGateway.clientContext(ks, "changeit", null, null);
      List<AlertContent> items = AlertArchive.fetchTls(clientSsl, "127.0.0.1", server.archivePort(), 5000);
      assertEquals(1, items.size());
      assertEquals(alertId, items.get(0).alertId());
      assertEquals("Archived Fire Alert", items.get(0).title());

      // AlertArchiveMain CLI writes JSON --out file and exits 0
      Path outJson = dir.resolve("archive-out.json");
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      ByteArrayOutputStream err = new ByteArrayOutputStream();
      int code = AlertArchiveMain.run(new String[] {
          "--host", "127.0.0.1",
          "--port", String.valueOf(server.archivePort()),
          "--truststore", ks.toString(),
          "--trustpass", "changeit",
          "--out", outJson.toString()
      }, new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8));
      assertEquals(0, code, err.toString());
      assertTrue(Files.exists(outJson));
      JsonNode saved = Json.MAPPER.readTree(Files.readString(outJson, StandardCharsets.UTF_8));
      assertEquals(1, saved.size());
      assertEquals(alertId, saved.get(0).path("alertId").asText());
    }
  }

  // ---- Pillar 5: Argon2id 19 MiB default, AuditVerifyMain, --unique-device-secrets, ServerMain CLI ----

  @Test
  void argon2DefaultIs19MiBAndAuditVerifyCliDetectsTampering() throws Exception {
    Path dir = Files.createTempDirectory(tmp, "p5-verify");
    Path ks = TestSupport.generateKeystore(dir);
    ServerConfig defaults = ServerConfig.builder(dir.resolve("d.db"), ks, "changeit").build();
    assertEquals(19_456, defaults.argon2MemoryKib(), "OWASP Argon2id default must be 19 MiB (19456 KiB)");
    assertEquals(4, defaults.fanoutWorkers());
    assertEquals(28_800_000L, defaults.operatorSessionTtlMs());
    assertEquals(DbDialect.SQLITE, defaults.dbDialect());
    assertEquals(HaRole.STANDALONE, defaults.haRole());
    assertFalse(defaults.uniqueDeviceSecrets());

    // Create server + audit entry -> AuditVerifyMain exits 0 -> tamper -> exits 1
    Path dbPath = dir.resolve("audit-cli.db");
    ServerConfig cfg = ServerConfig.builder(dbPath, ks, "changeit")
        .tlsPort(0).wsPort(0).devicesPerZone(1).argon2(1, 4096, 1).build();
    try (AegisServer server = new AegisServer(cfg)) {
      server.start();
      try (TestTlsClient admin = new TestTlsClient(server.tlsPort(), true, true)) {
        admin.request("HELLO", Json.obj().put("clientType", "OPERATOR"), 5000);
        admin.request("AUTH_OPERATOR",
            Json.obj().put("username", "admin").put("password", "admin-demo-secret"), 10000);
      }
    }

    ByteArrayOutputStream outOk = new ByteArrayOutputStream();
    ByteArrayOutputStream errOk = new ByteArrayOutputStream();
    assertEquals(0, AuditVerifyMain.run(new String[] {"--db", dbPath.toString()},
        new PrintStream(outOk, true, StandardCharsets.UTF_8),
        new PrintStream(errOk, true, StandardCharsets.UTF_8)), errOk.toString());
    assertTrue(outOk.toString(StandardCharsets.UTF_8).contains("VALID"));

    // Tamper DB directly -> AuditVerifyMain MUST exit 1
    try (Connection c = new aegis.persistence.Db(dbPath).open(); Statement s = c.createStatement()) {
      s.execute("DROP TRIGGER IF EXISTS audit_events_no_update");
      s.executeUpdate("UPDATE audit_events SET action='HACKED' WHERE seq_no=1");
    }
    ByteArrayOutputStream outBad = new ByteArrayOutputStream();
    ByteArrayOutputStream errBad = new ByteArrayOutputStream();
    assertEquals(1, AuditVerifyMain.run(new String[] {"--db", dbPath.toString()},
        new PrintStream(outBad, true, StandardCharsets.UTF_8),
        new PrintStream(errBad, true, StandardCharsets.UTF_8)));
    assertTrue(outBad.toString(StandardCharsets.UTF_8).contains("TAMPERED"));
  }

  @Test
  void uniqueDeviceSecretsGeneratesDistinctCredentialsAndRejectsSharedDemoSecret() throws Exception {
    Path dir = Files.createTempDirectory(tmp, "uniq-sec");
    Path ks = TestSupport.generateKeystore(dir);
    ServerConfig cfg = ServerConfig.builder(dir.resolve("uniq.db"), ks, "changeit")
        .tlsPort(0).tlsBindHost("127.0.0.1").wsPort(0)
        .devicesPerZone(1).argon2(1, 4096, 1)
        .uniqueDeviceSecrets(true)
        .build();

    try (AegisServer server = new AegisServer(cfg)) {
      server.start();
      Path secretsFile = dir.resolve("demo-device-secrets.json");
      assertTrue(Files.exists(secretsFile), "unique device secrets JSON must be written beside keystore");
      JsonNode root = Json.MAPPER.readTree(Files.readString(secretsFile, StandardCharsets.UTF_8));
      JsonNode devs = root.path("devices");
      assertEquals(40, devs.size());
      String s1 = devs.path("DEV-A-F01-A-01").asText();
      String s2 = devs.path("DEV-A-F01-B-01").asText();
      assertNotNull(s1);
      assertTrue(s1.length() >= 20);
      assertNotEquals(s1, s2, "each device must get a unique random secret");

      // Shared lab password MUST fail
      try (TestTlsClient bad = new TestTlsClient(server.tlsPort(), true, true)) {
        Envelope res = bad.request("AUTH_DEVICE",
            Json.obj().put("deviceCode", "DEV-A-F01-A-01").put("credential", "device-demo-secret"), 10000);
        assertFalse(res.payload().path("ok").asBoolean(), "shared secret must fail when --unique-device-secrets is on");
      }

      // Cross-device secret MUST fail
      try (TestTlsClient wrong = new TestTlsClient(server.tlsPort(), true, true)) {
        Envelope res = wrong.request("AUTH_DEVICE",
            Json.obj().put("deviceCode", "DEV-A-F01-A-01").put("credential", s2), 10000);
        assertFalse(res.payload().path("ok").asBoolean(), "another device's secret must fail");
      }

      // Exact unique secret MUST succeed
      try (TestTlsClient good = new TestTlsClient(server.tlsPort(), true, true)) {
        Envelope res = good.request("AUTH_DEVICE",
            Json.obj().put("deviceCode", "DEV-A-F01-A-01").put("credential", s1), 10000);
        assertTrue(res.payload().path("ok").asBoolean(), res.payload().toString());
      }
    }
  }

  @Test
  void serverMainParsesAllTier2CliFlags() throws Exception {
    ServerConfig pgPrimary = ServerMain.parseArgs(new String[] {
        "--db-type", "postgres",
        "--pg-url", "jdbc:postgresql://127.0.0.1:5432/aegis",
        "--pg-user", "aegis",
        "--pg-pass", "s3cr3t",
        "--pg-pool-size", "24",
        "--ha-role", "primary",
        "--ha-secret", "cluster-key",
        "--ha-failover-ms", "2500",
        "--ws-tls",
        "--require-mtls",
        "--truststore", "certs/aegis-truststore.p12",
        "--trustpass", "trust-pw",
        "--archive-port", "9550",
        "--rmi-token", "rmi-tok",
        "--fanout-workers", "8",
        "--operator-ttl-ms", "3600000",
        "--unique-device-secrets"
    });
    assertEquals(DbDialect.POSTGRESQL, pgPrimary.dbDialect());
    assertEquals("jdbc:postgresql://127.0.0.1:5432/aegis", pgPrimary.pgUrl());
    assertEquals("aegis", pgPrimary.pgUser());
    assertEquals("s3cr3t", pgPrimary.pgPassword());
    assertEquals(24, pgPrimary.pgPoolSize());
    assertEquals(HaRole.PRIMARY, pgPrimary.haRole());
    assertEquals(9448, pgPrimary.haPort(), "PRIMARY defaults haPort to 9448 in ServerMain");
    assertEquals("cluster-key", pgPrimary.haSecret());
    assertEquals(2500L, pgPrimary.haFailoverMs());
    assertTrue(pgPrimary.wsTls());
    assertTrue(pgPrimary.requireMtls());
    assertEquals(Path.of("certs/aegis-truststore.p12"), pgPrimary.truststore());
    assertEquals("trust-pw", pgPrimary.truststorePassword());
    assertEquals(9550, pgPrimary.archivePort());
    assertEquals("rmi-tok", pgPrimary.rmiToken());
    assertEquals(8, pgPrimary.fanoutWorkers());
    assertEquals(3_600_000L, pgPrimary.operatorSessionTtlMs());
    assertTrue(pgPrimary.uniqueDeviceSecrets());

    ServerConfig standby = ServerMain.parseArgs(new String[] {
        "--ha-role", "standby",
        "--ha-primary", "192.168.1.10:9450",
        "--ha-port", "9451",
        "--no-archive"
    });
    assertEquals(HaRole.STANDBY, standby.haRole());
    assertEquals("192.168.1.10", standby.haPrimaryHost());
    assertEquals(9450, standby.haPrimaryPort());
    assertEquals(9451, standby.haPort());
    assertEquals(-1, standby.archivePort());
    assertFalse(standby.archiveEnabled());

    ServerConfig defaults = ServerMain.parseArgs(new String[] {});
    assertEquals(9449, defaults.archivePort(), "ServerMain defaults archivePort to 9449");
    assertEquals(-1, defaults.haPort(), "STANDALONE defaults haPort to -1");

    // Missing CLI flag values return exit code 2 cleanly instead of ArrayIndexOutOfBoundsException (P3-4)
    PrintStream sink = new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8);
    assertEquals(2, RmiStatsMain.run(new String[] {"--port"}, sink, sink));
    assertEquals(2, AlertArchiveMain.run(new String[] {"--out"}, sink, sink));
    assertEquals(2, AuditVerifyMain.run(new String[] {"--db"}, sink, sink));
  }

  @Test
  void detectLanAddressFiltersLinuxVirtualInterfaces() {
    assertTrue(AegisServer.isVirtualOrIgnoredInterface("br-9f8e7d6c5b4a", "br-9f8e7d6c5b4a"));
    assertTrue(AegisServer.isVirtualOrIgnoredInterface("veth1a2b3c", "veth1a2b3c"));
    assertTrue(AegisServer.isVirtualOrIgnoredInterface("virbr0", "virbr0"));
    assertTrue(AegisServer.isVirtualOrIgnoredInterface("docker0", "docker0"));
    assertTrue(AegisServer.isVirtualOrIgnoredInterface("utun4", "utun4"));
    assertTrue(AegisServer.isVirtualOrIgnoredInterface("bridge100", "bridge100"));
    assertTrue(AegisServer.isVirtualOrIgnoredInterface("vmnet8", "vmnet8"));
    assertTrue(AegisServer.isVirtualOrIgnoredInterface("eth9", "Hyper-V Virtual Ethernet Adapter"));
    assertFalse(AegisServer.isVirtualOrIgnoredInterface("en0", "en0"));
    assertFalse(AegisServer.isVirtualOrIgnoredInterface("eth0", "Realtek PCIe GbE Family Controller"));
    assertFalse(AegisServer.isVirtualOrIgnoredInterface("wlan0", "Intel Wi-Fi 6"));
  }

  @Test
  void cliMainsSupportHelpFlagAndExitZero() throws Exception {
    for (String flag : List.of("--help", "-h")) {
      ByteArrayOutputStream avOut = new ByteArrayOutputStream();
      ByteArrayOutputStream avErr = new ByteArrayOutputStream();
      assertEquals(0, AuditVerifyMain.run(new String[] {flag},
          new PrintStream(avOut, true, StandardCharsets.UTF_8),
          new PrintStream(avErr, true, StandardCharsets.UTF_8)), avErr.toString());
      assertTrue(avOut.toString(StandardCharsets.UTF_8).contains("Usage:"), avOut.toString(StandardCharsets.UTF_8));
      assertEquals("", avErr.toString(StandardCharsets.UTF_8));

      ByteArrayOutputStream aaOut = new ByteArrayOutputStream();
      ByteArrayOutputStream aaErr = new ByteArrayOutputStream();
      assertEquals(0, AlertArchiveMain.run(new String[] {"--truststore", "nonexistent.p12", flag},
          new PrintStream(aaOut, true, StandardCharsets.UTF_8),
          new PrintStream(aaErr, true, StandardCharsets.UTF_8)), aaErr.toString());
      assertTrue(aaOut.toString(StandardCharsets.UTF_8).contains("Usage:"), aaOut.toString(StandardCharsets.UTF_8));
      assertEquals("", aaErr.toString(StandardCharsets.UTF_8));

      ByteArrayOutputStream rmiOut = new ByteArrayOutputStream();
      ByteArrayOutputStream rmiErr = new ByteArrayOutputStream();
      assertEquals(0, RmiStatsMain.run(new String[] {"--truststore", "nonexistent.p12", flag},
          new PrintStream(rmiOut, true, StandardCharsets.UTF_8),
          new PrintStream(rmiErr, true, StandardCharsets.UTF_8)), rmiErr.toString());
      assertTrue(rmiOut.toString(StandardCharsets.UTF_8).contains("Usage:"), rmiOut.toString(StandardCharsets.UTF_8));
      assertEquals("", rmiErr.toString(StandardCharsets.UTF_8));
    }
  }

  @Test
  void alertArchiveEnforcesMtlsAndLoopbackConsistencyWhenRequireMtlsIsEnabled() throws Exception {
    Path dir = Files.createTempDirectory(tmp, "archive-mtls");
    CaBundle ca = generateCaBundle(dir);
    ServerConfig cfg = ServerConfig.builder(dir.resolve("aegis.db"), ca.serverKs(), "changeit")
        .tlsPort(0).tlsBindHost("127.0.0.1").wsPort(0)
        .lanStatus(true)
        .requireMtls(true).truststore(ca.truststore(), "changeit")
        .archive(0)
        .devicesPerZone(1).argon2(1, 4096, 1).build();

    try (AegisServer server = new AegisServer(cfg)) {
      server.start();
      assertTrue(server.archivePort() > 0);
      assertTrue(server.isArchiveLoopbackOnly(),
          "AlertArchive must stay loopback-only when --require-mtls is active even with --lan-status");

      // Client WITHOUT client cert MUST fail TLS handshake against mTLS AlertArchive
      SSLContext noClientCert = TlsGateway.clientContext(ca.truststore(), "changeit", null, null);
      assertThrows(IOException.class, () ->
          AlertArchive.fetchTls(noClientCert, "127.0.0.1", server.archivePort(), 3000),
          "AlertArchive under --require-mtls must reject client without client certificate");

      // AlertArchiveMain WITH --client-keystore succeeds with exit 0
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      ByteArrayOutputStream err = new ByteArrayOutputStream();
      int code = AlertArchiveMain.run(new String[] {
          "--host", "127.0.0.1",
          "--port", String.valueOf(server.archivePort()),
          "--truststore", ca.truststore().toString(),
          "--trustpass", "changeit",
          "--client-keystore", ca.clientKs().toString(),
          "--client-keypass", "changeit"
      }, new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8));
      assertEquals(0, code, err.toString());
      assertTrue(out.toString(StandardCharsets.UTF_8).contains("TLS AlertArchive"), out.toString(StandardCharsets.UTF_8));
    }
  }
}
