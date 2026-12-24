package aegis.server;

import aegis.persistence.Alert;
import aegis.persistence.AlertRepo;
import aegis.persistence.AlertState;
import aegis.persistence.Db;
import aegis.persistence.Delivery;
import aegis.persistence.DeliveryRepo;
import aegis.persistence.DeliveryState;
import aegis.persistence.DeviceRepo;
import aegis.persistence.MigrationRunner;
import aegis.protocol.Envelope;
import aegis.protocol.FrameCodec;
import aegis.protocol.FrameCodecImpl;
import aegis.protocol.Priority;
import aegis.protocol.Protocol;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * TDD regression suite for defense-hardening fixes:
 * V-P1-1 (ACK_CANCEL state guard + deliveryId fallback),
 * V-P1-2 (WS handshake timeout + acceptLoop resilience),
 * V-P1-3 (AUTH_RESULT sent before resume + floorNumber/zoneCode),
 * V-P1-4 (zoneCode-only scope inference / BadPayload),
 * V-P1-5 (activeAlerts scopeFloorNumber/scopeZoneCode/stats + FLOOR_MANAGER visibility),
 * V-P1-6 (INCIDENT_EVENT RBAC broadcast filtering),
 * P2 (activeAlertStats current_revision + transactional expireOverdue deliveries),
 * Top 4 #3 (SyncService knownRevisions map skips up-to-date alerts).
 */
class DefenseHardeningTest {

  private Path tmp;
  private AegisServer server;
  private Db db;
  private AlertRepo alerts;
  private DeliveryRepo deliveries;
  private DeviceRepo devices;

  @BeforeEach
  void setUp() throws Exception {
    tmp = Files.createTempDirectory("aegis-hardening");
    server = new AegisServer(ServerConfig.builder(tmp.resolve("aegis.db"),
            TestSupport.generateKeystore(tmp), "changeit")
        .tlsPort(0).wsPort(0)
        .devicesPerZone(1)
        .retry(500, 3)
        .statusBatchMs(100)
        .argon2(1, 4096, 1)
        .build());
    server.start();
    db = new Db(server.config().dbFile());
    alerts = new AlertRepo(db);
    deliveries = new DeliveryRepo(db);
    devices = new DeviceRepo(db);
  }

  @AfterEach
  void tearDown() {
    if (server != null) server.close();
  }

  private TestTlsClient loginOp(String user, String pass) throws Exception {
    TestTlsClient c = new TestTlsClient(server.tlsPort(), true, true);
    c.request("HELLO", Json.obj().put("clientType", "OPERATOR"), 5000);
    Envelope auth = c.request("AUTH_OPERATOR", Json.obj().put("username", user).put("password", pass), 10000);
    assertTrue(auth.payload().path("ok").asBoolean(), auth.payload().toString());
    return c;
  }

  private TestTlsClient loginDevice(String code) throws Exception {
    TestTlsClient c = new TestTlsClient(server.tlsPort(), true, true);
    c.request("HELLO", Json.obj().put("clientType", "DEVICE").put("deviceId", code), 5000);
    Envelope auth = c.request("AUTH_DEVICE",
        Json.obj().put("deviceCode", code).put("credential", "device-demo-secret"), 10000);
    assertTrue(auth.payload().path("ok").asBoolean(), auth.payload().toString());
    return c;
  }

  private static ObjectNode publishPayload(String reqId, Integer floor, String zone,
                                           String priority, String title) {
    ObjectNode p = Json.obj()
        .put("requestId", reqId)
        .put("category", "FIRE")
        .put("priority", priority)
        .put("title", title)
        .put("instruction", "SIMULATION")
        .put("simulation", true);
    if (floor != null) p.put("floorNumber", floor);
    if (zone != null) p.put("zoneCode", zone);
    return p;
  }

  // ---- V-P1-1: ACK_CANCEL guard + deliveryId fallback ----------------------

  @Test
  void ackCancelRejectedWhenActiveAndResolvesMissingDeliveryIdWhenCancelled() throws Exception {
    String d1Code = "DEV-A-F01-A-01";
    String d1Id = devices.findByCode(d1Code).orElseThrow().id();
    try (TestTlsClient admin = loginOp("admin", "admin-demo-secret");
         TestTlsClient dev = loginDevice(d1Code)) {
      Envelope pub = admin.request("ALERT_PUBLISH",
          publishPayload("req-vp1-1", 1, "A", "CRITICAL", "Active alert"), 10000);
      assertTrue(pub.payload().path("ok").asBoolean());
      String alertId = pub.payload().path("alertId").asText();
      Envelope push = dev.await("ALERT_PUSH", 5000);
      String deliveryId = push.payload().path("deliveryId").asText();

      // Rogue ACK_CANCEL while alert is ACTIVE -> rejected with CONFLICT
      dev.send("ACK_CANCEL", Json.obj()
          .put("alertId", alertId).put("deliveryId", deliveryId)
          .put("revision", 1).put("deviceId", d1Id), null);
      Envelope conflict = dev.await("ERROR", 5000);
      assertEquals("CONFLICT", conflict.payload().path("code").asText(), conflict.payload().toString());
      assertFalse(deliveries.findById(deliveryId).orElseThrow().state() == DeliveryState.CANCELLED,
          "delivery must NOT be cancelled while alert is ACTIVE");

      // Cancel alert officially -> ACK_CANCEL WITHOUT deliveryId succeeds via (alertId, revision, deviceId) lookup
      Envelope cancel = admin.request("ALERT_CANCEL", Json.obj()
          .put("requestId", "req-vp1-1-cancel").put("alertId", alertId).put("reason", "done"), 10000);
      assertTrue(cancel.payload().path("ok").asBoolean());
      dev.await("CANCEL_PUSH", 5000);

      Envelope ackCancel = dev.request("ACK_CANCEL", Json.obj()
          .put("alertId", alertId).put("revision", 1).put("deviceId", d1Id), 5000);
      assertTrue(ackCancel.payload().path("ok").asBoolean(), ackCancel.payload().toString());
      assertEquals(deliveryId, ackCancel.payload().path("deliveryId").asText());
      assertEquals("CANCELLED", ackCancel.payload().path("state").asText());
    }
  }

  // ---- V-P1-2: WS handshake timeout + acceptLoop keeps running -------------

  @Test
  void wsHandshakeTimeoutClosesSilentSocketAndServerStaysHealthy() throws Exception {
    var exec = Executors.newVirtualThreadPerTaskExecutor();
    StatusFeedServer feedServer = new StatusFeedServer(0, false, server.statusFeed(), exec, 300);
    feedServer.start();
    try {
      // Silent Slowloris client opens TCP socket and never sends HTTP upgrade
      try (Socket silent = new Socket("127.0.0.1", feedServer.port())) {
        silent.setSoTimeout(2500);
        int b = silent.getInputStream().read();
        assertEquals(-1, b, "server must close silent pre-handshake WS socket after timeout");
      }
      // Subsequent legitimate WS client still gets STATUS_SNAPSHOT
      try (TestWsClient ws = new TestWsClient(feedServer.port())) {
        JsonNode snap = ws.await("STATUS_SNAPSHOT", 5000);
        assertEquals(1, snap.path("version").asInt());
      }
    } finally {
      feedServer.stop();
      exec.shutdownNow();
    }
  }

  // ---- V-P1-3: AUTH_RESULT arrives BEFORE resumed ALERT_PUSH + floor/zone --

  @Test
  void authDeviceDeliversAuthResultBeforeResumedAlertPushAndIncludesFloorAndZone() throws Exception {
    try (TestTlsClient admin = loginOp("admin", "admin-demo-secret")) {
      // Publish while DEV-A-F05-A-01 is offline so delivery is queued for resume
      Envelope pub = admin.request("ALERT_PUBLISH",
          publishPayload("req-vp1-3", 5, "A", "CRITICAL", "Waiting push"), 10000);
      assertTrue(pub.payload().path("ok").asBoolean());
      String alertId = pub.payload().path("alertId").asText();

      // Connect manually (reading raw frames in exact wire arrival order)
      try (TestTlsClient raw = new TestTlsClient(server.tlsPort(), false, false)) {
        FrameCodec codec = new FrameCodecImpl();
        String msgId = Json.uuid();
        codec.writeFrame(raw.socket().getOutputStream(), new Envelope(
            Protocol.VERSION, "AUTH_DEVICE", msgId, null, Json.ts(Instant.now()),
            Json.obj().put("deviceCode", "DEV-A-F05-A-01").put("credential", "device-demo-secret")));

        raw.socket().setSoTimeout(5000);
        Envelope first = codec.readFrame(raw.socket().getInputStream());
        assertEquals("AUTH_RESULT", first.type(),
            "AUTH_RESULT MUST be the first frame on the wire before any resumed ALERT_PUSH");
        assertTrue(first.payload().path("ok").asBoolean());
        assertEquals(5, first.payload().path("floorNumber").asInt());
        assertEquals("F05-A", first.payload().path("zoneCode").asText());
        assertFalse(first.payload().path("zoneLabel").asText().isBlank());

        // Resumed ALERT_PUSH arrives AFTER AUTH_RESULT
        Envelope second = codec.readFrame(raw.socket().getInputStream());
        while ("HEARTBEAT".equals(second.type())) {
          second = codec.readFrame(raw.socket().getInputStream());
        }
        assertEquals("ALERT_PUSH", second.type());
        assertEquals(alertId, second.payload().path("alertId").asText());
      }
    }
  }

  // ---- V-P1-4: zoneCode without floorNumber infers floor or fails closed ---

  @Test
  void zoneCodeWithoutFloorNumberInfersFloorOrRejectsWithBadPayload() throws Exception {
    try (TestTlsClient admin = loginOp("admin", "admin-demo-secret")) {
      // Full zoneCode "F05-A" without floorNumber -> infers floor 5, targets ONLY 1 device (not 40!)
      Envelope inferred = admin.request("ALERT_PUBLISH",
          publishPayload("req-vp1-4-ok", null, "F05-A", "WARNING", "Zone inferred"), 10000);
      assertTrue(inferred.payload().path("ok").asBoolean(), inferred.payload().toString());
      assertEquals(1, inferred.payload().path("deliveryCount").asInt(),
          "F05-A without floorNumber must target only F05-A, not the whole building");

      // Bare zoneCode "A" without floorNumber -> BAD_PAYLOAD (must NOT fall back to resolveBuilding!)
      admin.send("ALERT_PUBLISH",
          publishPayload("req-vp1-4-bad", null, "A", "WARNING", "Ambiguous bare zone"), null);
      Envelope err = admin.await("ERROR", 5000);
      assertEquals("BAD_PAYLOAD", err.payload().path("code").asText(), err.payload().toString());
    }
  }

  // ---- V-P1-5 + P2: activeAlerts scope/stats + FLOOR_MANAGER + current_revision

  @Test
  void activeAlertsCarryScopeAndLiveStatsAndFloorManagerSeesBuildingWideAlerts() throws Exception {
    String f7DevCode = "DEV-A-F07-A-01";
    String f7DevId = devices.findByCode(f7DevCode).orElseThrow().id();
    try (TestTlsClient admin = loginOp("admin", "admin-demo-secret");
         TestTlsClient floor7 = loginOp("floor7", "floor7-demo-secret");
         TestTlsClient f7Dev = loginDevice(f7DevCode)) {
      // 1. Building-wide CRITICAL alert
      Envelope wide = admin.request("ALERT_PUBLISH",
          publishPayload("req-vp1-5-wide", null, null, "CRITICAL", "Whole building"), 10000);
      String wideId = wide.payload().path("alertId").asText();
      // 2. Floor 5 WARNING alert
      Envelope f5 = admin.request("ALERT_PUBLISH",
          publishPayload("req-vp1-5-f5", 5, null, "WARNING", "Floor 5 only"), 10000);
      String f5Id = f5.payload().path("alertId").asText();
      // 3. Floor 7 zone A INFO alert, then updated to rev 2
      Envelope f7 = admin.request("ALERT_PUBLISH",
          publishPayload("req-vp1-5-f7", 7, "A", "INFO", "Floor 7 zone A"), 10000);
      String f7Id = f7.payload().path("alertId").asText();
      Envelope f7Upd = admin.request("ALERT_UPDATE", Json.obj()
          .put("requestId", "req-vp1-5-f7-upd").put("alertId", f7Id)
          .put("title", "Floor 7 zone A v2"), 10000);
      assertTrue(f7Upd.payload().path("ok").asBoolean());

      // Admin full snapshot checks all new activeAlerts[] fields
      JsonNode adminSnap = admin.request("STATUS_SUBSCRIBE", Json.obj(), 8000).payload();
      JsonNode wideNode = findAlert(adminSnap.get("activeAlerts"), wideId);
      assertNotNull(wideNode);
      assertEquals(0, wideNode.path("scopeFloorNumber").asInt(-1));
      assertEquals("", wideNode.path("scopeZoneCode").asText("X"));
      assertEquals("CRITICAL", wideNode.path("priority").asText());
      assertEquals("FIRE", wideNode.path("category").asText());
      assertEquals(40, wideNode.path("targeted").asInt());
      assertEquals(0, wideNode.path("userAcknowledged").asInt());
      assertTrue(wideNode.has("failed") && wideNode.has("unacked"));

      JsonNode f5Node = findAlert(adminSnap.get("activeAlerts"), f5Id);
      assertNotNull(f5Node);
      assertEquals(5, f5Node.path("scopeFloorNumber").asInt(-1));
      assertEquals("", f5Node.path("scopeZoneCode").asText("X"));

      JsonNode f7Node = findAlert(adminSnap.get("activeAlerts"), f7Id);
      assertNotNull(f7Node);
      assertEquals(7, f7Node.path("scopeFloorNumber").asInt(-1));
      assertEquals("F07-A", f7Node.path("scopeZoneCode").asText());
      // P2: activeAlertStats must count ONLY current_revision (1 device, NOT 2 across rev1+rev2!)
      assertEquals(1, f7Node.path("targeted").asInt(),
          "targeted must count only current_revision deliveries: " + f7Node);

      // Device sends ACK_USER on rev 2 -> userAcknowledged updates to 1
      Delivery rev2Del = server.store().deliveryFor(f7Id, 2, f7DevId).orElseThrow();
      Envelope ackU = f7Dev.request("ACK_USER", Json.obj()
          .put("alertId", f7Id).put("deliveryId", rev2Del.id())
          .put("revision", 2).put("deviceId", f7DevId), 5000);
      assertTrue(ackU.payload().path("ok").asBoolean());

      JsonNode afterAck = admin.request("STATUS_SUBSCRIBE", Json.obj(), 8000).payload();
      JsonNode f7After = findAlert(afterAck.get("activeAlerts"), f7Id);
      assertEquals(1, f7After.path("userAcknowledged").asInt(),
          "userAcknowledged must reflect live ACK_USER: " + f7After);

      // V-P1-5: FLOOR_MANAGER (floor7) sees building-wide (scopeFloorNumber=0) AND floor 7, NOT floor 5!
      JsonNode f7Snap = floor7.request("STATUS_SUBSCRIBE", Json.obj(), 8000).payload();
      assertNotNull(findAlert(f7Snap.get("activeAlerts"), wideId),
          "FLOOR_MANAGER must see building-wide alert (scopeFloorNumber==0)");
      assertNotNull(findAlert(f7Snap.get("activeAlerts"), f7Id),
          "FLOOR_MANAGER must see own floor alert");
      assertEquals(null, findAlert(f7Snap.get("activeAlerts"), f5Id),
          "FLOOR_MANAGER must NOT see another floor's alert");
    }
  }

  private static JsonNode findAlert(JsonNode arr, String alertId) {
    if (arr == null) return null;
    for (JsonNode n : arr) {
      if (alertId.equals(n.path("alertId").asText())) return n;
    }
    return null;
  }

  // ---- V-P1-6: INCIDENT_EVENT only to authorized non-EMPLOYEE operators ----

  @Test
  void incidentEventsOnlySentToAuthorizedNonEmployeeOperators() throws Exception {
    try (TestTlsClient admin = loginOp("admin", "admin-demo-secret");
         TestTlsClient secops = loginOp("secops", "secops-demo-secret");
         TestTlsClient employee = loginOp("employee", "employee-demo-secret")) {
      Envelope created = admin.request("INCIDENT_CREATE", Json.obj()
          .put("kind", "FIRE").put("summary", "RBAC broadcast check").put("simulation", true), 10000);
      assertTrue(created.payload().path("ok").asBoolean());
      String incId = created.payload().path("incidentId").asText();

      // admin and secops MUST receive INCIDENT_EVENT
      Envelope adminEv = admin.await("INCIDENT_EVENT", 5000);
      assertEquals(incId, adminEv.payload().path("incidentId").asText());
      Envelope secopsEv = secops.await("INCIDENT_EVENT", 5000);
      assertEquals(incId, secopsEv.payload().path("incidentId").asText());

      // employee MUST NOT receive INCIDENT_EVENT
      TestSupport.sleep(250);
      assertEquals(0, employee.queued("INCIDENT_EVENT"),
          "EMPLOYEE must never receive INCIDENT_EVENT broadcasts");

      // Revoke secops building grant -> secops must NOT receive subsequent INCIDENT_EVENT
      try (Connection c = db.open(); Statement s = c.createStatement()) {
        s.executeUpdate("DELETE FROM role_grants WHERE user_id=(SELECT id FROM users WHERE username='secops')");
      }
      Envelope tr = admin.request("INCIDENT_TRANSITION", Json.obj()
          .put("incidentId", incId).put("state", "INVESTIGATING"), 10000);
      assertTrue(tr.payload().path("ok").asBoolean());
      admin.await("INCIDENT_EVENT", 5000);
      TestSupport.sleep(250);
      assertEquals(0, secops.queued("INCIDENT_EVENT"),
          "operator without building grant must not receive INCIDENT_EVENT");
    }
  }

  // ---- P2: expireOverdue updates active deliveries atomically --------------

  @Test
  void expireOverdueMarksActiveDeliveriesExpiredInSameTransaction() throws Exception {
    Db xdb = new Db(tmp.resolve("exp-tx.db"));
    new MigrationRunner(xdb).migrate();
    Clock t0 = Clock.fixed(Instant.parse("2026-12-01T00:00:00Z"), ZoneOffset.UTC);
    AlertRepo ar = new AlertRepo(xdb, t0);
    DeliveryRepo dr = new DeliveryRepo(xdb, t0);
    ServerStore st = new ServerStore(xdb, t0, ar, dr);
    st.seedWorld("BLD-EXP", 1, new Argon2idHasher(1, 4096, 1));

    String adminId;
    try (Connection c = xdb.open(); Statement s = c.createStatement();
         var rs = s.executeQuery("SELECT id FROM users WHERE username='admin'")) {
      assertTrue(rs.next());
      adminId = rs.getString(1);
    }
    String d1 = st.deviceIdByCode("DEV-A-F01-A-01").orElseThrow();
    String d2 = st.deviceIdByCode("DEV-A-F01-B-01").orElseThrow();

    Alert a = ar.createDraft("BLD-EXP", adminId, "FIRE", Priority.WARNING,
        Instant.parse("2026-12-01T00:01:00Z"));
    ar.updateState(a.id(), AlertState.ACTIVE);
    Delivery pending = dr.create(a.id(), 1, d1);
    Delivery received = dr.create(a.id(), 1, d2);
    dr.updateState(received.id(), DeliveryState.RECEIVED, null, 1);

    Clock tLate = Clock.fixed(Instant.parse("2026-12-01T00:02:00Z"), ZoneOffset.UTC);
    ServerStore lateStore = new ServerStore(xdb, tLate, new AlertRepo(xdb, tLate), new DeliveryRepo(xdb, tLate));

    // Trigger failure on deliveries UPDATE must roll back alerts UPDATE too (same transaction!)
    try (Connection c = xdb.open(); Statement s = c.createStatement()) {
      s.execute("CREATE TRIGGER fail_exp_del BEFORE UPDATE ON deliveries BEGIN SELECT RAISE(ABORT,'boom'); END");
    }
    try {
      org.junit.jupiter.api.Assertions.assertThrows(SQLException.class, lateStore::expireOverdue);
      assertEquals(AlertState.ACTIVE, ar.findById(a.id()).orElseThrow().state(),
          "alert state must roll back when delivery expiry fails");
    } finally {
      try (Connection c = xdb.open(); Statement s = c.createStatement()) {
        s.execute("DROP TRIGGER fail_exp_del");
      }
    }

    // Normal run: alert EXPIRED, active delivery EXPIRED, already RECEIVED delivery preserved
    assertEquals(List.of(a.id()), lateStore.expireOverdue());
    assertEquals(AlertState.EXPIRED, ar.findById(a.id()).orElseThrow().state());
    assertEquals(DeliveryState.EXPIRED, dr.findById(pending.id()).orElseThrow().state());
    assertEquals(DeliveryState.RECEIVED, dr.findById(received.id()).orElseThrow().state());
  }

  // ---- Top 4 #3: SyncService respects knownRevisions map -------------------

  @Test
  void syncSkipsAlertsAtOrAboveKnownRevisionAndSendsNewerRevisions() throws Exception {
    try (TestTlsClient admin = loginOp("admin", "admin-demo-secret");
         TestTlsClient dev = loginDevice("DEV-A-F06-A-01")) {
      String idA = admin.request("ALERT_PUBLISH",
          publishPayload("req-sync-a", 6, "A", "WARNING", "Alert A"), 10000)
          .payload().path("alertId").asText();
      String idB = admin.request("ALERT_PUBLISH",
          publishPayload("req-sync-b", 6, "A", "CRITICAL", "Alert B v1"), 10000)
          .payload().path("alertId").asText();
      // Update B to rev 2
      assertTrue(admin.request("ALERT_UPDATE", Json.obj()
          .put("requestId", "req-sync-b-v2").put("alertId", idB).put("title", "Alert B v2"), 10000)
          .payload().path("ok").asBoolean());

      // Device knows A@1 and B@1 -> SYNC must skip A and return ONLY B@2
      Envelope sync1 = dev.request("SYNC_REQUEST", Json.obj().set("knownRevisions",
          Json.obj().put(idA, 1).put(idB, 1)), 10000);
      JsonNode list1 = sync1.payload().path("alerts");
      assertEquals(1, list1.size(), "SYNC must skip alert A (known rev 1 >= 1): " + list1);
      assertEquals(idB, list1.get(0).path("alertId").asText());
      assertEquals(2, list1.get(0).path("revision").asInt());

      // Device now knows A@1 and B@2 -> SYNC must return 0 alerts
      Envelope sync2 = dev.request("SYNC_REQUEST", Json.obj().set("knownRevisions",
          Json.obj().put(idA, 1).put(idB, 2)), 10000);
      assertEquals(0, sync2.payload().path("alerts").size(),
          "SYNC must skip all alerts already at latest revision: " + sync2.payload());
    }
  }
}
