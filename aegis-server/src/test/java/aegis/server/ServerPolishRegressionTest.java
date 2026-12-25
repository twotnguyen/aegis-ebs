package aegis.server;

import aegis.protocol.Envelope;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.Appender;
import ch.qos.logback.core.ConsoleAppender;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * TDD regression tests for server polish findings:
 * 1) logback.xml routes logs to System.err and suppresses HikariCP DEBUG/INFO spam;
 * 2) ADMIN_QUERY(DEVICES) TRUE DB totalCount, query/floorNumber search, disabled-after-online ordering,
 *    and WebBridgeServer /api/admin/devices?query=...&floor=... forwarding;
 * 3) Concise CLI error output (no stack trace) in RmiStatsMain and AlertArchiveMain on mTLS rejection.
 */
class ServerPolishRegressionTest {

  @Test
  void logbackConfigRoutesToStderrAndSuppressesHikariInfoSpam() {
    assertNotNull(ServerPolishRegressionTest.class.getResource("/logback.xml"),
        "aegis-server must provide /logback.xml on classpath");

    LoggerContext ctx = (LoggerContext) LoggerFactory.getILoggerFactory();
    Logger root = ctx.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
    assertEquals(Level.INFO, root.getEffectiveLevel(), "root logger level must be INFO");

    boolean foundStderrConsole = false;
    Iterator<Appender<ILoggingEvent>> it = root.iteratorForAppenders();
    while (it.hasNext()) {
      Appender<ILoggingEvent> appender = it.next();
      if (appender instanceof ConsoleAppender<ILoggingEvent> console) {
        assertEquals("System.err", console.getTarget(),
            "ConsoleAppender must target System.err so --json stdout stays clean");
        foundStderrConsole = true;
      }
    }
    assertTrue(foundStderrConsole, "root logger must attach a ConsoleAppender targeting System.err");

    Logger hikari = ctx.getLogger("com.zaxxer.hikari");
    assertEquals(Level.WARN, hikari.getEffectiveLevel(),
        "com.zaxxer.hikari logger must be WARN to prevent DEBUG/INFO spam");
  }

  @Test
  void adminQueryDevicesReportsTrueDbTotalSupportsSearchFloorFilterBridgeAndDisabledOrdering()
      throws Exception {
    Path tmp = Files.createTempDirectory("aegis-dev-query-polish");
    try (AegisServer server = new AegisServer(ServerConfig.builder(tmp.resolve("aegis.db"),
            TestSupport.generateKeystore(tmp), "changeit")
        .tlsPort(0).wsPort(0).bridge(0).devicesPerZone(12).argon2(1, 4096, 1).build())) {
      server.start();
      HttpClient http = HttpClient.newHttpClient();
      String base = "http://127.0.0.1:" + server.bridgePort();

      try (TestTlsClient admin = new TestTlsClient(server.tlsPort(), true, true)) {
        admin.request("HELLO", Json.obj().put("clientType", "OPERATOR"), 5000);
        Envelope auth = admin.request("AUTH_OPERATOR",
            Json.obj().put("username", "admin").put("password", "admin-demo-secret"), 10000);
        assertTrue(auth.payload().path("ok").asBoolean(), auth.payload().toString());

        // (a) ADMIN_QUERY(DEVICES, limit=150) on 480-device seed reports TRUE DB totalCount=480
        Envelope dev150 = admin.request("ADMIN_QUERY",
            Json.obj().put("kind", "DEVICES").put("onlyEnabled", false).put("limit", 150), 10000);
        assertTrue(dev150.payload().path("ok").asBoolean(), dev150.payload().toString());
        assertEquals(480, dev150.payload().path("totalCount").asInt(), dev150.payload().toString());
        assertEquals(150, dev150.payload().path("returnedCount").asInt(), dev150.payload().toString());
        assertTrue(dev150.payload().path("truncated").asBoolean(), dev150.payload().toString());
        assertEquals(150, dev150.payload().path("devices").size());

        // (b) Enroll Floor 5 device DEV-WIN-QA-01 and search by query / floorNumber
        Envelope enrolled = admin.request("ADMIN_DEVICE_ENROLL", Json.obj()
            .put("deviceCode", "DEV-WIN-QA-01")
            .put("floorNumber", 5)
            .put("zoneCode", "F05-A"), 10000);
        assertTrue(enrolled.payload().path("ok").asBoolean(), enrolled.payload().toString());

        Envelope byQuery = admin.request("ADMIN_QUERY",
            Json.obj().put("kind", "DEVICES").put("query", "WIN-QA").put("limit", 150), 10000);
        assertTrue(byQuery.payload().path("ok").asBoolean(), byQuery.payload().toString());
        assertEquals(1, byQuery.payload().path("totalCount").asInt(), byQuery.payload().toString());
        assertEquals(1, byQuery.payload().path("returnedCount").asInt(), byQuery.payload().toString());
        assertFalse(byQuery.payload().path("truncated").asBoolean(), byQuery.payload().toString());
        assertEquals("DEV-WIN-QA-01", byQuery.payload().path("devices").get(0).path("deviceCode").asText());

        // Case-insensitive query match
        Envelope byLowerQuery = admin.request("ADMIN_QUERY",
            Json.obj().put("kind", "DEVICES").put("query", "win-qa").put("limit", 150), 10000);
        assertEquals(1, byLowerQuery.payload().path("totalCount").asInt(), byLowerQuery.payload().toString());
        assertEquals("DEV-WIN-QA-01", byLowerQuery.payload().path("devices").get(0).path("deviceCode").asText());

        // LIKE wildcards must be escaped literally (never match all devices)
        Envelope wildcard = admin.request("ADMIN_QUERY",
            Json.obj().put("kind", "DEVICES").put("query", "%").put("limit", 150), 10000);
        assertEquals(0, wildcard.payload().path("totalCount").asInt(), wildcard.payload().toString());
        assertEquals(0, wildcard.payload().path("returnedCount").asInt());

        // Zone label Vietnamese case-insensitive match ("Phòng Đào tạo nội bộ" on F08-C)
        Envelope byLabel = admin.request("ADMIN_QUERY",
            Json.obj().put("kind", "DEVICES").put("query", "đào tạo").put("limit", 150), 10000);
        assertEquals(12, byLabel.payload().path("totalCount").asInt(), byLabel.payload().toString());
        assertEquals(12, byLabel.payload().path("returnedCount").asInt());

        // Floor filter returns ONLY Floor 5 devices (48 seeded + 1 enrolled = 49)
        Envelope floor5 = admin.request("ADMIN_QUERY",
            Json.obj().put("kind", "DEVICES").put("floorNumber", 5).put("limit", 150), 10000);
        assertTrue(floor5.payload().path("ok").asBoolean(), floor5.payload().toString());
        assertEquals(49, floor5.payload().path("totalCount").asInt(), floor5.payload().toString());
        assertEquals(49, floor5.payload().path("returnedCount").asInt(), floor5.payload().toString());
        assertFalse(floor5.payload().path("truncated").asBoolean());
        boolean sawWinQa = false;
        for (JsonNode d : floor5.payload().path("devices")) {
          assertEquals(5, d.path("floorNumber").asInt(), "floorNumber=5 must only return Floor 5 devices");
          if ("DEV-WIN-QA-01".equals(d.path("deviceCode").asText())) sawWinQa = true;
        }
        assertTrue(sawWinQa, "Floor 5 filter must include DEV-WIN-QA-01");

        // (c) WebBridgeServer GET /api/admin/devices?query=WIN-QA&floor=5 end-to-end
        HttpResponse<String> login = http.send(HttpRequest.newBuilder(URI.create(base + "/api/admin/login"))
            .header("Content-Type", "application/json")
            .header("Origin", "http://localhost:5173")
            .POST(HttpRequest.BodyPublishers.ofString(
                Json.write(Json.obj().put("username", "admin").put("password", "admin-demo-secret"))))
            .build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, login.statusCode(), login.body());
        String token = Json.MAPPER.readTree(login.body()).path("token").asText();

        HttpResponse<String> bridgeSearch = http.send(
            HttpRequest.newBuilder(URI.create(base + "/api/admin/devices?query=WIN-QA&floor=5"))
                .header("Authorization", "Bearer " + token).GET().build(),
            HttpResponse.BodyHandlers.ofString());
        assertEquals(200, bridgeSearch.statusCode(), bridgeSearch.body());
        JsonNode bsJson = Json.MAPPER.readTree(bridgeSearch.body());
        assertTrue(bsJson.path("ok").asBoolean(), bridgeSearch.body());
        assertEquals(1, bsJson.path("totalCount").asInt(), bridgeSearch.body());
        assertEquals(1, bsJson.path("returnedCount").asInt(), bridgeSearch.body());
        assertFalse(bsJson.path("truncated").asBoolean(), bridgeSearch.body());
        assertEquals("DEV-WIN-QA-01", bsJson.path("devices").get(0).path("deviceCode").asText());

        // Also accept floorNumber alias and verify limit=150 reports true DB total (481)
        HttpResponse<String> bridgeAlias = http.send(
            HttpRequest.newBuilder(URI.create(base + "/api/admin/devices?query=WIN-QA&floorNumber=5"))
                .header("Authorization", "Bearer " + token).GET().build(),
            HttpResponse.BodyHandlers.ofString());
        assertEquals(200, bridgeAlias.statusCode(), bridgeAlias.body());
        assertEquals(1, Json.MAPPER.readTree(bridgeAlias.body()).path("returnedCount").asInt());

        HttpResponse<String> bridge150 = http.send(
            HttpRequest.newBuilder(URI.create(base + "/api/admin/devices?limit=150"))
                .header("Authorization", "Bearer " + token).GET().build(),
            HttpResponse.BodyHandlers.ofString());
        assertEquals(200, bridge150.statusCode(), bridge150.body());
        JsonNode b150 = Json.MAPPER.readTree(bridge150.body());
        assertEquals(481, b150.path("totalCount").asInt(), bridge150.body());
        assertEquals(150, b150.path("returnedCount").asInt(), bridge150.body());
        assertTrue(b150.path("truncated").asBoolean(), bridge150.body());

        // (d) Disabled device on Floor 8 is immediately reachable right after online devices when onlyEnabled=false
        Envelope toggleOff = admin.request("ADMIN_DEVICE_TOGGLE",
            Json.obj().put("deviceCode", "DEV-A-F08-D-12").put("enabled", false), 10000);
        assertTrue(toggleOff.payload().path("ok").asBoolean(), toggleOff.payload().toString());

        try (TestTlsClient onlineDev = new TestTlsClient(server.tlsPort(), true, true)) {
          onlineDev.request("HELLO", Json.obj().put("clientType", "DEVICE").put("deviceId", "DEV-A-F10-D-12"), 5000);
          Envelope devAuth = onlineDev.request("AUTH_DEVICE",
              Json.obj().put("deviceCode", "DEV-A-F10-D-12").put("credential", "device-demo-secret"), 10000);
          assertTrue(devAuth.payload().path("ok").asBoolean(), devAuth.payload().toString());

          Envelope all150 = admin.request("ADMIN_QUERY",
              Json.obj().put("kind", "DEVICES").put("onlyEnabled", false).put("limit", 150), 10000);
          assertTrue(all150.payload().path("ok").asBoolean(), all150.payload().toString());
          assertEquals(481, all150.payload().path("totalCount").asInt());
          assertEquals(150, all150.payload().path("returnedCount").asInt());
          assertTrue(all150.payload().path("truncated").asBoolean());
          JsonNode devs = all150.payload().path("devices");
          assertEquals("DEV-A-F10-D-12", devs.get(0).path("deviceCode").asText(),
              "online device must remain first");
          assertTrue(devs.get(0).path("online").asBoolean());
          assertEquals("DEV-A-F08-D-12", devs.get(1).path("deviceCode").asText(),
              "disabled device must appear immediately after online devices when onlyEnabled=false");
          assertFalse(devs.get(1).path("enabled").asBoolean());

          // When onlyEnabled=true, disabled device is excluded and totalCount=480
          Envelope enabled150 = admin.request("ADMIN_QUERY",
              Json.obj().put("kind", "DEVICES").put("onlyEnabled", true).put("limit", 150), 10000);
          assertEquals(480, enabled150.payload().path("totalCount").asInt());
          assertEquals(150, enabled150.payload().path("returnedCount").asInt());
          assertEquals("DEV-A-F10-D-12", enabled150.payload().path("devices").get(0).path("deviceCode").asText());
          assertTrue(enabled150.payload().path("devices").get(1).path("enabled").asBoolean());
        }
      }
    }
  }

  @Test
  void rmiAndArchiveMainsPrintConciseErrorWithoutStackTraceOnMtlsRejection() throws Exception {
    Path tmp = Files.createTempDirectory("aegis-cli-mtls-err");
    Path serverKs = TestSupport.generateKeystore(tmp);
    ServerConfig cfg = ServerConfig.builder(tmp.resolve("aegis.db"), serverKs, "changeit")
        .tlsPort(0).tlsBindHost("127.0.0.1").wsPort(0)
        .rmi(0).archive(0)
        .requireMtls(true).truststore(serverKs, "changeit")
        .devicesPerZone(1).argon2(1, 4096, 1).build();

    try (AegisServer server = new AegisServer(cfg)) {
      server.start();
      String javaBin = Path.of(System.getProperty("java.home"), "bin", "java").toString();

      // 1) RmiStatsMain subprocess without client cert -> exit 1, concise "error: ..." on stderr, NO stack trace
      Process rmiProc = new ProcessBuilder(javaBin, "-cp", System.getProperty("java.class.path"),
          "aegis.server.RmiStatsMain",
          "--port", Integer.toString(server.rmiPort()),
          "--truststore", serverKs.toString(),
          "--trustpass", "changeit").start();
      String rmiOut = new String(rmiProc.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
      String rmiErr = new String(rmiProc.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);
      assertEquals(1, rmiProc.waitFor(), "stdout=" + rmiOut + " stderr=" + rmiErr);
      assertEquals("", rmiOut.trim(), "stdout must stay empty on CLI failure");
      assertTrue(rmiErr.contains("error: "), "expected concise error line on stderr, got: " + rmiErr);
      assertFalse(rmiErr.contains("\tat "), "stderr must not dump stack trace, got: " + rmiErr);
      assertFalse(rmiErr.contains("Exception in thread"), "stderr must not dump uncaught exception, got: " + rmiErr);

      // 2) AlertArchiveMain subprocess without client cert -> exit 1, concise "error: ..." on stderr, NO stack trace
      Process archProc = new ProcessBuilder(javaBin, "-cp", System.getProperty("java.class.path"),
          "aegis.server.AlertArchiveMain",
          "--host", "127.0.0.1",
          "--port", Integer.toString(server.archivePort()),
          "--truststore", serverKs.toString(),
          "--trustpass", "changeit").start();
      String archOut = new String(archProc.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
      String archErr = new String(archProc.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);
      assertEquals(1, archProc.waitFor(), "stdout=" + archOut + " stderr=" + archErr);
      assertEquals("", archOut.trim(), "stdout must stay empty on CLI failure");
      assertTrue(archErr.contains("error: "), "expected concise error line on stderr, got: " + archErr);
      assertFalse(archErr.contains("\tat "), "stderr must not dump stack trace, got: " + archErr);
      assertFalse(archErr.contains("Exception in thread"), "stderr must not dump uncaught exception, got: " + archErr);

      // 3) Helper run() methods still throw normally for programmatic callers/tests
      PrintStream sink = new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8);
      assertThrows(Exception.class, () -> AlertArchiveMain.run(new String[] {
          "--host", "127.0.0.1",
          "--port", Integer.toString(server.archivePort()),
          "--truststore", serverKs.toString(),
          "--trustpass", "changeit"
      }, sink, sink));
    }
  }
}
