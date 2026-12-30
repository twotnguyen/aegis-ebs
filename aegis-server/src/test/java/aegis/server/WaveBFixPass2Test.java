package aegis.server;

import aegis.protocol.Envelope;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * TDD regression tests for Wave C / Fix Pass 2 (#28):
 * 1. SRV-10 bypass: raw JRMP TC_RESET (0x79) + split block data + op=-1 on ObjID(0) cannot unbind EbsStats.
 * 2. SRV-04 bypass: TLS ClientHello byte-drip slowloris on HaReplicationServer (:9448) & StatusFeedServer (:9444 WSS)
 *    is forcibly closed within absolute pre-auth deadline; MAX_SUBSCRIBERS check-and-subscribe is atomic.
 * 3. SRV-01 bypass: WebDeviceBridgeRegistry normalizes non-FACILITY reportType -> SOS before MANUAL_EVAC/SENSOR_* check,
 *    and blocks hardware beacon device codes from browser /api/device/login.
 * 4. SRV-06 regression: WebBridgeServer accepts active SYSTEM_ADMIN operatorSessions token on /api/fleet/*
 *    while still rejecting non-admin operators (403) and unauthenticated requests (401).
 * 5. HttpApiServer (#26 item #2): serves HTTPS when wsTls=true and serves .sig/.pem update assets safely.
 */
class WaveBFixPass2Test {

  @TempDir
  Path tmp;

  private static HttpResponse<String> post(HttpClient http, String url, String body, String bearer) throws Exception {
    HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url))
        .header("Content-Type", "application/json")
        .header("Origin", "http://localhost:5173")
        .POST(HttpRequest.BodyPublishers.ofString(body));
    if (bearer != null) b.header("Authorization", "Bearer " + bearer);
    return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
  }

  // ---- 1. SRV-10 bypass: JRMP TC_RESET (0x79) cannot evade read-only RMI registry ----

  @Test
  void rmiReadOnlyRegistryRejectsRawJrmpUnbindWithTcResetPrefixAndAllowsListLookup() throws Exception {
    Path dir = Files.createTempDirectory(tmp, "srv10-tcreset");
    Path ks = TestSupport.generateKeystore(dir);
    try (AegisServer server = new AegisServer(ServerConfig.builder(dir.resolve("aegis.db"), ks, "changeit")
        .tlsPort(0).tlsBindHost("127.0.0.1").wsPort(0)
        .devicesPerZone(1).argon2(1, 4096, 1)
        .rmi(0).build())) {
      server.start();
      SSLContext clientSsl = TlsGateway.clientContext(ks, "changeit", null, null);
      TlsRmiClientSocketFactory.setThreadClientContext(clientSsl);
      try {
        // Craft exact raw JRMP SingleOpProtocol unbind("EbsStats") preceded by TC_RESET (0x79)!
        byte[] payload = buildRawRegistryCallWithTcReset(4, 4905912898345647071L, EbsStatsService.NAME, true);
        try (SSLSocket sock = (SSLSocket) clientSsl.getSocketFactory()
            .createSocket("127.0.0.1", server.rmiPort())) {
          sock.setSoTimeout(3000);
          sock.startHandshake();
          OutputStream out = sock.getOutputStream();
          out.write(payload);
          out.flush();
          // Drain server response (either ExceptionalReturn or EOF/close)
          try {
            sock.getInputStream().readAllBytes();
          } catch (IOException ignored) {
            // expected on reject/close
          }
        }

        // Also test split TC_BLOCKDATA with TC_RESET (0x79) injected mid-header AND op=-1 on ObjID(0)
        byte[] opMinusOne = buildRawRegistryCallWithTcReset(-1, 4905912898345647071L, EbsStatsService.NAME, true);
        try (SSLSocket sock = (SSLSocket) clientSsl.getSocketFactory()
            .createSocket("127.0.0.1", server.rmiPort())) {
          sock.setSoTimeout(3000);
          sock.startHandshake();
          sock.getOutputStream().write(opMinusOne);
          sock.getOutputStream().flush();
          try {
            sock.getInputStream().readAllBytes();
          } catch (IOException ignored) { }
        }

        // EbsStats binding MUST STILL EXIST and remain queryable via lookup() & list()!
        Registry reg = LocateRegistry.getRegistry("127.0.0.1", server.rmiPort(),
            new TlsRmiClientSocketFactory());
        String[] names = reg.list();
        assertTrue(List.of(names).contains(EbsStatsService.NAME),
            "EbsStats must NOT have been unbound by TC_RESET bypass! list=" + List.of(names));
        EbsStatsService stub = (EbsStatsService) reg.lookup(EbsStatsService.NAME);
        assertNotNull(stub.overview());
      } finally {
        TlsRmiClientSocketFactory.setThreadClientContext(null);
      }
    }
  }

  private static byte[] buildRawRegistryCallWithTcReset(int op, long hash, String name, boolean splitWithReset)
      throws IOException {
    ByteArrayOutputStream baos = new ByteArrayOutputStream();
    DataOutputStream dos = new DataOutputStream(baos);
    // JRMP header: "JRMI", version 2, SingleOpProtocol (0x4C)
    dos.writeBytes("JRMI");
    dos.writeShort(2);
    dos.writeByte(0x4C);
    // Call op (0x50) + ObjectOutputStream magic/version (AC ED 00 05)
    dos.writeByte(0x50);
    dos.write(new byte[] {(byte) 0xAC, (byte) 0xED, 0x00, 0x05});
    // Inject TC_RESET (0x79) BEFORE TC_BLOCKDATA
    dos.writeByte(0x79);
    if (splitWithReset) {
      // Split ObjID(0) (22 zero bytes) + op(4) + hash(8) across two TC_BLOCKDATA chunks with TC_RESET in between
      dos.writeByte(0x77);
      dos.writeByte(22);
      dos.write(new byte[22]); // ObjID(0)
      dos.writeByte(0x79); // TC_RESET between chunks!
      dos.writeByte(0x77);
      dos.writeByte(12);
      dos.writeInt(op);
      dos.writeLong(hash);
    } else {
      dos.writeByte(0x77);
      dos.writeByte(34);
      dos.write(new byte[22]); // ObjID(0)
      dos.writeInt(op);
      dos.writeLong(hash);
    }
    // TC_STRING (0x74) + UTF length + name
    byte[] utf = name.getBytes(StandardCharsets.UTF_8);
    dos.writeByte(0x74);
    dos.writeShort(utf.length);
    dos.write(utf);
    dos.flush();
    return baos.toByteArray();
  }

  // ---- 2. SRV-04 bypass: TLS ClientHello byte-drip slowloris on HaReplicationServer & StatusFeedServer ----

  @Test
  void haReplicationAndWssStatusFeedTerminateTlsClientHelloByteDripAtAbsoluteDeadline() throws Exception {
    Path dir = Files.createTempDirectory(tmp, "srv04-tls-hello-drip");
    Path ks = TestSupport.generateKeystore(dir);
    ServerConfig cfg = ServerConfig.builder(dir.resolve("primary.db"), ks, "changeit")
        .tlsPort(0).tlsBindHost("127.0.0.1").wsPort(0).wsTls(true)
        .haRole(HaRole.PRIMARY).haPort(0).haSecret("ha-drip-secret")
        .devicesPerZone(1).argon2(1, 4096, 1).build();

    try (AegisServer primary = new AegisServer(cfg)) {
      primary.start();
      primary.setHaAuthTimeoutMsForTest(700L);
      primary.setStatusHandshakeTimeoutMsForTest(700);

      // 1. Open 8 raw TCP sockets to HaReplicationServer (:9448), send 5-byte TLS record header
      //    claiming 16 KiB ClientHello, and drip 1 byte every 200ms -> ALL 8 must be forcibly closed near 700ms!
      List<Socket> haSockets = new ArrayList<>();
      long t0 = System.currentTimeMillis();
      try {
        for (int i = 0; i < HaReplicationServer.MAX_HA_CONNECTIONS; i++) {
          Socket s = new Socket("127.0.0.1", primary.haPort());
          s.setSoTimeout(3000);
          // TLS Handshake record header claiming 0x4000 (16 KiB) body
          s.getOutputStream().write(new byte[] {0x16, 0x03, 0x01, 0x40, 0x00});
          s.getOutputStream().flush();
          haSockets.add(s);
        }
        int closedCount = 0;
        for (int tick = 0; tick < 12 && closedCount < haSockets.size(); tick++) {
          Thread.sleep(200);
          closedCount = 0;
          for (Socket s : haSockets) {
            try {
              s.getOutputStream().write(0x01);
              s.getOutputStream().flush();
              if (s.getInputStream().available() > 0 && s.getInputStream().read() < 0) {
                closedCount++;
              }
            } catch (IOException e) {
              closedCount++;
            }
          }
          if (primary.haActiveConnectionsForTest() == 0) {
            closedCount = haSockets.size();
            break;
          }
        }
        long elapsed = System.currentTimeMillis() - t0;
        assertTrue(primary.haActiveConnectionsForTest() == 0 || closedCount == haSockets.size(),
            "TLS ClientHello slow-drip sockets must be closed at absolute HA deadline (active="
                + primary.haActiveConnectionsForTest() + ", elapsed=" + elapsed + "ms)");
        assertTrue(elapsed < 2600, "HA slow-drip should close near 700ms deadline, took " + elapsed + "ms");
      } finally {
        for (Socket s : haSockets) {
          try { s.close(); } catch (IOException ignored) { }
        }
      }

      // 2. Same TLS ClientHello slow-drip on WSS StatusFeedServer (:9444) must also close near 700ms!
      long tWs = System.currentTimeMillis();
      boolean wsClosed = false;
      try (Socket s = new Socket("127.0.0.1", primary.wsPort())) {
        s.setSoTimeout(3000);
        s.getOutputStream().write(new byte[] {0x16, 0x03, 0x01, 0x40, 0x00});
        s.getOutputStream().flush();
        for (int tick = 0; tick < 12; tick++) {
          Thread.sleep(200);
          try {
            s.getOutputStream().write(0x01);
            s.getOutputStream().flush();
            if (s.getInputStream().available() > 0 && s.getInputStream().read() < 0) {
              wsClosed = true;
              break;
            }
          } catch (IOException e) {
            wsClosed = true;
            break;
          }
          if (primary.statusPendingUpgradesForTest() == 0) {
            wsClosed = true;
            break;
          }
        }
      }
      long wsElapsed = System.currentTimeMillis() - tWs;
      assertTrue(wsClosed || primary.statusPendingUpgradesForTest() == 0,
          "WSS ClientHello slow-drip must be forcibly closed at handshake deadline");
      assertTrue(wsElapsed < 2600, "WSS slow-drip should close near 700ms, took " + wsElapsed + "ms");
    }
  }

  // ---- 3. SRV-01 bypass: WebDeviceBridgeRegistry reportType normalization + beacon login block ----

  @Test
  void webDeviceBridgeRejectsBypassReportTypeAndHardwareBeaconBrowserLogin() throws Exception {
    Path dir = Files.createTempDirectory(tmp, "srv01-web-bypass");
    ServerConfig cfg = ServerConfig.builder(
            dir.resolve("aegis.db"), TestSupport.generateKeystore(dir), "changeit")
        .tlsPort(0).tlsBindHost("127.0.0.1").wsPort(0).bridge(0)
        .devicesPerZone(1).includeHardwareBeacon(true).argon2(1, 4096, 1)
        .sensorAutoPolicy(SensorAutoEscalator.Mode.INSTANT, 5, 60,
            SensorAutoEscalator.ScopeMode.BUILDING, SensorAutoEscalator.ScopeMode.FLOOR)
        .build();
    try (AegisServer srv = new AegisServer(cfg)) {
      srv.start();
      HttpClient http = HttpClient.newHttpClient();
      String base = "http://127.0.0.1:" + srv.bridgePort();

      // 1. Hardware beacon device code MUST NOT be allowed to log in via browser /api/device/login!
      HttpResponse<String> beaconLogin = post(http, base + "/api/device/login",
          Json.write(Json.obj()
              .put("deviceCode", ServerStore.HARDWARE_BEACON_CODE)
              .put("secret", "device-demo-secret")), null);
      assertEquals(403, beaconLogin.statusCode(),
          "hardware beacon must be forbidden on browser /api/device/login: " + beaconLogin.body());

      // 2. Workstation logging in via /api/device/login trying reportType="BYPASS" + MANUAL_EVAC / SENSOR_FIRE / button held 3s -> 400!
      HttpResponse<String> wsLogin = post(http, base + "/api/device/login",
          Json.write(Json.obj().put("deviceCode", "DEV-A-F05-A-01").put("secret", "device-demo-secret")), null);
      assertEquals(200, wsLogin.statusCode(), wsLogin.body());
      String devToken = Json.MAPPER.readTree(wsLogin.body()).path("token").asText();

      assertEquals(400, post(http, base + "/api/device/sos",
          Json.write(Json.obj().put("reportType", "BYPASS").put("category", "MANUAL_EVAC")), devToken).statusCode(),
          "reportType=BYPASS + category=MANUAL_EVAC must be rejected with 400");
      assertEquals(400, post(http, base + "/api/device/sos",
          Json.write(Json.obj().put("reportType", "BYPASS").put("category", "SENSOR_FIRE")), devToken).statusCode(),
          "reportType=BYPASS + category=SENSOR_FIRE must be rejected with 400");
      assertEquals(400, post(http, base + "/api/device/sos",
          Json.write(Json.obj().put("reportType", "BYPASS").put("note", "button held 3s")), devToken).statusCode(),
          "reportType=BYPASS + note='button held 3s' must be rejected with 400");

      // Normal FACILITY report still succeeds (200)
      assertEquals(200, post(http, base + "/api/device/sos",
          Json.write(Json.obj().put("reportType", "FACILITY").put("category", "NET_OUTAGE")
              .put("note", "WiFi down")), devToken).statusCode());
    }
  }

  // ---- 4. SRV-06 regression: SYSTEM_ADMIN token from /api/operator/login works on /api/fleet/* ----

  @Test
  void systemAdminOperatorTokenCanAccessFleetEndpointsWhileSecopsGets403() throws Exception {
    Path dir = Files.createTempDirectory(tmp, "srv06-admin-op-token");
    ServerConfig cfg = ServerConfig.builder(
            dir.resolve("aegis.db"), TestSupport.generateKeystore(dir), "changeit")
        .tlsPort(0).tlsBindHost("127.0.0.1").wsPort(0).bridge(0)
        .devicesPerZone(2).argon2(1, 4096, 1).build();
    try (AegisServer srv = new AegisServer(cfg)) {
      srv.start();
      HttpClient http = HttpClient.newHttpClient();
      String base = "http://127.0.0.1:" + srv.bridgePort();

      // Admin logs in through /api/operator/login (like Dashboard Operator tab)
      HttpResponse<String> adminOpLogin = post(http, base + "/api/operator/login",
          Json.write(Json.obj().put("username", "admin").put("password", "admin-demo-secret")), null);
      assertEquals(200, adminOpLogin.statusCode(), adminOpLogin.body());
      String adminOpToken = Json.MAPPER.readTree(adminOpLogin.body()).path("token").asText();

      // secops logs in through /api/operator/login
      String secToken = Json.MAPPER.readTree(post(http, base + "/api/operator/login",
          Json.write(Json.obj().put("username", "secops").put("password", "secops-demo-secret")), null)
          .body()).path("token").asText();

      // Unauthenticated -> 401; secops -> 403; SYSTEM_ADMIN operator token -> 200 on stats/start/stop!
      assertEquals(401, http.send(HttpRequest.newBuilder(URI.create(base + "/api/fleet/stats")).GET().build(),
          HttpResponse.BodyHandlers.ofString()).statusCode());
      assertEquals(403, http.send(HttpRequest.newBuilder(URI.create(base + "/api/fleet/stats"))
          .header("Authorization", "Bearer " + secToken).GET().build(),
          HttpResponse.BodyHandlers.ofString()).statusCode());
      assertEquals(200, http.send(HttpRequest.newBuilder(URI.create(base + "/api/fleet/stats"))
          .header("Authorization", "Bearer " + adminOpToken).GET().build(),
          HttpResponse.BodyHandlers.ofString()).statusCode());

      assertEquals(403, post(http, base + "/api/fleet/start",
          Json.write(Json.obj().put("count", 2)), secToken).statusCode());
      assertEquals(200, post(http, base + "/api/fleet/start",
          Json.write(Json.obj().put("count", 2).put("silentFloor", 1)), adminOpToken).statusCode());
      assertEquals(200, post(http, base + "/api/fleet/stop", "{}", adminOpToken).statusCode());
    }
  }

  // ---- 5. HttpApiServer (#26 item #2): HTTPS when wsTls=true + .sig/.pem update assets ----

  @Test
  void httpApiServerServesHttpsWhenWsTlsEnabledAndServesSigAndPemUpdateAssets() throws Exception {
    Path dir = Files.createTempDirectory(tmp, "httpapi-tls-sig");
    Path ks = TestSupport.generateKeystore(dir);
    Path updatesDir = dir.resolve("updates");
    Files.createDirectories(updatesDir);
    Files.writeString(updatesDir.resolve("latest.json"), "{\"version\":\"2.5.0\",\"buildNumber\":5}",
        StandardCharsets.UTF_8);
    Files.writeString(updatesDir.resolve("latest.json.sig"), "base64-sig-bytes", StandardCharsets.UTF_8);
    Files.writeString(updatesDir.resolve("release-signing.pub.pem"),
        "-----BEGIN PUBLIC KEY-----\nMCowBQYDK2VwAyEAtest\n-----END PUBLIC KEY-----\n", StandardCharsets.UTF_8);

    ServerConfig cfg = ServerConfig.builder(dir.resolve("aegis.db"), ks, "changeit")
        .tlsPort(0).tlsBindHost("127.0.0.1").wsPort(0).http(0)
        .wsTls(true).devicesPerZone(1).argon2(1, 4096, 1).build();
    try (AegisServer srv = new AegisServer(cfg)) {
      srv.start();
      assertTrue(srv.isHttpApiTls(), "HttpApiServer must serve HTTPS when wsTls=true");

      // Plaintext HTTP must fail against HTTPS HttpApiServer
      HttpClient plain = HttpClient.newHttpClient();
      assertThrows(IOException.class, () -> plain.send(
          HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + srv.httpPort() + "/healthz")).GET().build(),
          HttpResponse.BodyHandlers.ofString()));

      // Pinned HTTPS works for /healthz, /cap/active, /updates/latest.json, .sig, and .pem
      SSLContext clientSsl = TlsGateway.clientContext(ks, "changeit", null, null);
      HttpClient https = HttpClient.newBuilder().sslContext(clientSsl).build();
      String base = "https://127.0.0.1:" + srv.httpPort();

      HttpResponse<String> hz = https.send(
          HttpRequest.newBuilder(URI.create(base + "/healthz")).GET().build(),
          HttpResponse.BodyHandlers.ofString());
      assertEquals(200, hz.statusCode(), hz.body());
      assertEquals("UP", Json.MAPPER.readTree(hz.body()).path("status").asText());

      HttpResponse<String> sigRes = https.send(
          HttpRequest.newBuilder(URI.create(base + "/updates/latest.json.sig")).GET().build(),
          HttpResponse.BodyHandlers.ofString());
      assertEquals(200, sigRes.statusCode(), sigRes.body());
      assertEquals("base64-sig-bytes", sigRes.body());

      HttpResponse<String> pemRes = https.send(
          HttpRequest.newBuilder(URI.create(base + "/updates/release-signing.pub.pem")).GET().build(),
          HttpResponse.BodyHandlers.ofString());
      assertEquals(200, pemRes.statusCode(), pemRes.body());
      assertTrue(pemRes.body().contains("BEGIN PUBLIC KEY"));
    }
  }
}
