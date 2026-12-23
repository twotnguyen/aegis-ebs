package aegis.server;

import aegis.persistence.AlertRepo;
import aegis.persistence.AlertState;
import aegis.persistence.Db;
import aegis.persistence.Delivery;
import aegis.persistence.DeliveryRepo;
import aegis.persistence.DeliveryState;
import aegis.protocol.Envelope;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Command replay, incident validation, SYNC, expiry and late-ACK behaviour. */
class ReviewFixesTest {

  private static AegisServer server;
  private static DeliveryRepo deliveries;
  private static AlertRepo alerts;
  private static TestTlsClient operator;

  @BeforeAll
  static void startServer() throws Exception {
    Path tmp = Files.createTempDirectory("aegis-fixes");
    ServerConfig config = ServerConfig.builder(tmp.resolve("fixes.db"),
            TestSupport.generateKeystore(tmp), "changeit")
        .tlsPort(0).wsPort(0)
        .devicesPerZone(1)
        .retry(1000, 3)
        .argon2(1, 4096, 1)
        .build();
    server = new AegisServer(config);
    server.start();
    Db db = new Db(config.dbFile());
    deliveries = new DeliveryRepo(db);
    alerts = new AlertRepo(db);
    operator = new TestTlsClient(server.tlsPort(), true, true);
    assertTrue(operator.request("AUTH_OPERATOR",
        Json.obj().put("username", "admin").put("password", "admin-demo-secret"), 10000)
        .payload().get("ok").asBoolean());
  }

  @AfterAll
  static void stopServer() throws Exception {
    if (operator != null) operator.close();
    if (server != null) server.close();
  }

  private static ObjectNode alert(String requestId, int floor) {
    return Json.obj().put("requestId", requestId).put("floorNumber", floor).put("zoneCode", "A")
        .put("category", "FIRE").put("priority", "CRITICAL").put("title", requestId)
        .put("instruction", "SIMULATION").put("simulation", true);
  }

  private static JsonNode command(String type, ObjectNode payload) {
    return operator.request(type, payload, 15000).payload();
  }

  private static String publish(String requestId, int floor) {
    JsonNode r = command("ALERT_PUBLISH", alert(requestId, floor));
    assertTrue(r.get("ok").asBoolean(), r.toString());
    return r.get("alertId").asText();
  }

  private static AuthedDevice device(int floor) throws Exception {
    TestTlsClient c = new TestTlsClient(server.tlsPort(), true, true);
    JsonNode auth = c.request("AUTH_DEVICE", Json.obj()
        .put("deviceCode", String.format("DEV-A-F%02d-A-01", floor))
        .put("credential", "device-demo-secret"), 10000).payload();
    assertTrue(auth.get("ok").asBoolean(), auth.toString());
    return new AuthedDevice(c, auth.get("deviceId").asText());
  }

  private record AuthedDevice(TestTlsClient client, String id) {}

  private static Delivery delivery(String alertId) {
    try {
      return deliveries.findByAlert(alertId).get(0);
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  @Test
  void replayedRequestIdOfAnotherCommandIsAConflict() throws Exception {
    String first = publish("fix-replay-1", 1);
    String second = publish("fix-replay-2", 1);

    for (String type : new String[] {"ALERT_CANCEL", "ALERT_UPDATE"}) {
      JsonNode r = command(type,
          Json.obj().put("requestId", "fix-replay-1").put("alertId", second));
      assertEquals("CONFLICT", r.path("code").asText(), type + " " + r);
    }
    assertEquals(AlertState.ACTIVE, alerts.findById(second).orElseThrow().state());

    assertTrue(command("ALERT_UPDATE", Json.obj().put("requestId", "fix-upd")
        .put("alertId", first).put("title", "v2")).get("ok").asBoolean());
    JsonNode replay = command("ALERT_UPDATE", Json.obj().put("requestId", "fix-upd")
        .put("alertId", first).put("title", "v2"));
    assertTrue(replay.get("duplicate").asBoolean(), replay.toString());
    JsonNode changed = command("ALERT_UPDATE", Json.obj().put("requestId", "fix-upd")
        .put("alertId", first).put("title", "v3"));
    assertEquals("CONFLICT", changed.path("code").asText(), changed.toString());
  }

  @Test
  void unknownIncidentIsRejectedBeforeAnythingIsSent() throws Exception {
    JsonNode r = command("ALERT_PUBLISH",
        alert("fix-incident", 2).put("incidentId", "does-not-exist"));
    assertEquals("NOT_FOUND", r.path("code").asText(), r.toString());
    // nothing committed: the same requestId is still free for a valid publish
    assertEquals(1, command("ALERT_PUBLISH", alert("fix-incident", 2)).get("deliveryCount").asInt());
  }

  @Test
  void syncDoesNotSpendRetryAttempts() throws Exception {
    AuthedDevice d = device(3);
    String alertId = publish("fix-sync", 3);
    d.client().await("ALERT_PUSH", 3000);
    for (int i = 0; i < 3; i++) {
      d.client().request("SYNC_REQUEST", Json.obj().put("deviceId", d.id()), 5000);
    }
    TestSupport.sleep(200); // a wrongly queued resend is dispatched at once
    assertEquals(1, delivery(alertId).attemptCount());
    d.client().close();
  }

  @Test
  void expiryIsPushedToOnlineDevices() throws Exception {
    AuthedDevice d = device(4);
    JsonNode r = command("ALERT_PUBLISH",
        alert("fix-expiry", 4).put("expiresAt", Json.ts(Instant.now().plusSeconds(2))));
    String alertId = r.get("alertId").asText();
    Envelope cancel = d.client().await("CANCEL_PUSH", 6000);
    assertEquals(alertId, cancel.payload().get("alertId").asText());
    assertEquals(1, cancel.payload().get("revision").asInt());
    assertEquals("expired", cancel.payload().get("reason").asText());
    d.client().close();
  }

  @Test
  void lateAckRecoversAFailedDelivery() throws Exception {
    String alertId = publish("fix-late-ack", 5); // device offline
    TestSupport.until("delivery FAILED",
        () -> delivery(alertId).state() == DeliveryState.FAILED, 15000);
    assertEquals(1, failedOnFloor(5));

    AuthedDevice d = device(5);
    Delivery failed = delivery(alertId);
    d.client().request("ACK_RECEIVED", Json.obj().put("alertId", alertId)
        .put("deliveryId", failed.id()).put("revision", 1).put("deviceId", d.id()), 5000);
    assertEquals(DeliveryState.RECEIVED, delivery(alertId).state());
    assertEquals(0, failedOnFloor(5));
    d.client().close();
  }

  private static int failedOnFloor(int floor) {
    JsonNode snapshot = operator.request("STATUS_SUBSCRIBE", Json.obj(), 8000).payload();
    for (JsonNode f : snapshot.get("floors")) {
      if (f.get("floorNumber").asInt() != floor) continue;
      int failed = 0;
      for (JsonNode z : f.get("zones")) failed += z.get("failed").asInt();
      return failed;
    }
    throw new IllegalStateException("no floor " + floor);
  }
}
