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

  /** Probe remote interface to verify SERVER_FILTER rejects arbitrary deserialized classes over RMI. */
  public interface FilterProbe extends java.rmi.Remote {
    String ping(Object payload) throws java.rmi.RemoteException;
  }

  static final class ForeignGadget implements java.io.Serializable {
    private static final long serialVersionUID = 1L;
    final String note = "unexpected-gadget";
  }

  @Test
  void serverSerialFilterRejectsForeignClassWhileStatsStillWork() throws Exception {
    // 1. Direct ObjectInputStream check: allowed types pass, foreign class rejected
    java.io.ByteArrayOutputStream okBuf = new java.io.ByteArrayOutputStream();
    try (java.io.ObjectOutputStream oos = new java.io.ObjectOutputStream(okBuf)) {
      oos.writeObject("allowed-string");
    }
    try (java.io.ObjectInputStream ois = new java.io.ObjectInputStream(
        new java.io.ByteArrayInputStream(okBuf.toByteArray()))) {
      ois.setObjectInputFilter(EbsStatsServer.SERVER_FILTER);
      assertEquals("allowed-string", ois.readObject());
    }

    java.io.ByteArrayOutputStream badBuf = new java.io.ByteArrayOutputStream();
    try (java.io.ObjectOutputStream oos = new java.io.ObjectOutputStream(badBuf)) {
      oos.writeObject(new ForeignGadget());
    }
    try (java.io.ObjectInputStream ois = new java.io.ObjectInputStream(
        new java.io.ByteArrayInputStream(badBuf.toByteArray()))) {
      ois.setObjectInputFilter(EbsStatsServer.SERVER_FILTER);
      org.junit.jupiter.api.Assertions.assertThrows(java.io.InvalidClassException.class, ois::readObject);
    }

    // 2. Live RMI export using EbsStatsServer.SERVER_FILTER rejects foreign Serializable payload on the wire
    FilterProbe impl = payload -> String.valueOf(payload);
    FilterProbe stub = (FilterProbe) java.rmi.server.UnicastRemoteObject.exportObject(
        impl, 0, null, null, EbsStatsServer.SERVER_FILTER);
    try {
      assertEquals("hello", stub.ping("hello"));
      java.rmi.RemoteException ex = org.junit.jupiter.api.Assertions.assertThrows(
          java.rmi.RemoteException.class, () -> stub.ping(new ForeignGadget()));
      assertTrue(ex.toString().contains("InvalidClassException") || ex.toString().contains("REJECTED"),
          "RMI server filter must reject foreign class, got: " + ex);
    } finally {
      java.rmi.server.UnicastRemoteObject.unexportObject(impl, true);
    }

    // 3. Real EbsStatsService calls on the filtered server still work end-to-end
    EbsStatsService stats = (EbsStatsService) LocateRegistry.getRegistry("127.0.0.1", server.rmiPort())
        .lookup(EbsStatsService.NAME);
    assertEquals(server.config().buildingId(), stats.overview().buildingId());
    assertTrue(stats.recentAudit(5).size() <= 5);
  }
}
