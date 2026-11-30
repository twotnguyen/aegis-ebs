package aegis.server;

import aegis.protocol.Envelope;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.rmi.registry.LocateRegistry;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Bài 9: the read-only stats object is reachable through a real RMI registry lookup. */
class RmiStatsIntegrationTest {

  private static AegisServer server;

  @BeforeAll
  static void start() throws Exception {
    Path tmp = Files.createTempDirectory("aegis-rmi");
    server = new AegisServer(ServerConfig.builder(tmp.resolve("aegis.db"),
            TestSupport.generateKeystore(tmp), "changeit")
        .tlsPort(0).wsPort(0).devicesPerZone(1).argon2(1, 4096, 1).rmi(0).build());
    server.start();
  }

  @AfterAll
  static void stop() {
    if (server != null) server.close();
  }

  @Test
  void remoteStatsReflectAPublishedAlertAndAudit() throws Exception {
    String alertId;
    try (TestTlsClient op = new TestTlsClient(server.tlsPort(), true, true)) {
      op.request("HELLO", Json.obj().put("clientType", "OPERATOR"), 5000);
      op.request("AUTH_OPERATOR", Json.obj().put("username", "admin").put("password", "admin-demo-secret"), 10000);
      ObjectNode p = Json.obj();
      p.put("requestId", "req-rmi-1");
      p.put("floorNumber", 2);
      p.put("category", "FIRE");
      p.put("priority", "CRITICAL");
      p.put("title", "SIMULATION — rmi test");
      p.put("instruction", "SIMULATION — training only.");
      p.put("simulation", true);
      Envelope r = op.request("ALERT_PUBLISH", p, 15000);
      assertTrue(r.payload().get("ok").asBoolean(), r.payload().toString());
      alertId = r.payload().get("alertId").asText();
    }

    EbsStatsService stats = (EbsStatsService) LocateRegistry.getRegistry("127.0.0.1", server.rmiPort())
        .lookup(EbsStatsService.NAME);

    EbsStatsService.Overview o = stats.overview();
    assertEquals(server.config().buildingId(), o.buildingId());
    assertEquals(1, o.activeAlerts());

    List<EbsStatsService.AlertRow> alerts = stats.activeAlerts();
    assertEquals(alertId, alerts.get(0).alertId());
    assertEquals("CRITICAL", alerts.get(0).priority());
    assertTrue(alerts.get(0).states().values().stream().mapToInt(Integer::intValue).sum() > 0,
        "deliveries counted per state");

    List<EbsStatsService.AuditRow> audit = stats.recentAudit(500);
    assertTrue(audit.size() <= 200, "limit clamped");
    assertTrue(audit.stream().anyMatch(a -> a.action().contains("PUBLISH")), audit.toString());
  }

  @Test
  void cliWithItsDeserializationFilterPrintsStats() throws Exception {
    // separate JVM: the CLI installs a JVM-wide serial filter that must still accept the stub
    Process p = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
        "-cp", System.getProperty("java.class.path"), "aegis.server.RmiStatsMain",
        "--port", Integer.toString(server.rmiPort()), "--audit", "3")
        .redirectErrorStream(true).start();
    String out = new String(p.getInputStream().readAllBytes());
    assertEquals(0, p.waitFor(), out);
    assertTrue(out.contains("building " + server.config().buildingId()), out);
  }
}
