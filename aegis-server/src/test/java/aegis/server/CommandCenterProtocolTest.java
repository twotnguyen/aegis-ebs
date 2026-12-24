package aegis.server;

import aegis.protocol.Envelope;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * TDD suite for Step 1.1: real-world templates/zone labels, TLS-only ADMIN_QUERY,
 * per-device enrollment (one-time secret), instant user/device toggle, SOS note in
 * status feed, and live topology refresh without restart.
 */
class CommandCenterProtocolTest {

  private Path tmp;
  private AegisServer server;

  @BeforeEach
  void start() throws Exception {
    tmp = Files.createTempDirectory("aegis-cc-proto");
    server = new AegisServer(ServerConfig.builder(tmp.resolve("aegis.db"),
            TestSupport.generateKeystore(tmp), "changeit")
        .tlsPort(0).wsPort(0).devicesPerZone(1).argon2(1, 4096, 1).build());
    server.start();
  }

  @AfterEach
  void stop() {
    if (server != null) server.close();
  }

  private TestTlsClient loginOp(String user, String pass) throws Exception {
    TestTlsClient c = new TestTlsClient(server.tlsPort(), true, true);
    c.request("HELLO", Json.obj().put("clientType", "OPERATOR"), 5000);
    Envelope auth = c.request("AUTH_OPERATOR", Json.obj().put("username", user).put("password", pass), 10000);
    assertTrue(auth.payload().path("ok").asBoolean(), auth.payload().toString());
    return c;
  }

  private TestTlsClient loginDevice(String code, String secret) throws Exception {
    TestTlsClient c = new TestTlsClient(server.tlsPort(), true, true);
    c.request("HELLO", Json.obj().put("clientType", "DEVICE").put("deviceId", code), 5000);
    Envelope auth = c.request("AUTH_DEVICE", Json.obj().put("deviceCode", code).put("credential", secret), 10000);
    assertTrue(auth.payload().path("ok").asBoolean(), auth.payload().toString());
    return c;
  }

  @Test
  void templateListReturnsRealWorldSopsAndZoneLabels() throws Exception {
    try (TestTlsClient op = loginOp("secops", "secops-demo-secret")) {
      Envelope reply = op.request("TEMPLATE_LIST", Json.obj(), 10000);
      assertEquals("COMMAND_RESULT", reply.type(), reply.payload().toString());
      assertTrue(reply.payload().path("ok").asBoolean());
      JsonNode templates = reply.payload().path("templates");
      assertTrue(templates.isArray() && templates.size() >= 8, "expected >=8 templates: " + templates);
      Set<String> codes = new HashSet<>();
      for (JsonNode t : templates) codes.add(t.path("code").asText());
      assertTrue(codes.contains("FIRE_EVAC"), "fire template");
      assertTrue(codes.contains("POWER_OUTAGE"), "power outage template");
      assertTrue(codes.contains("NET_OUTAGE"), "network outage template");
      assertTrue(codes.contains("WATER_LEAK"), "water leak template");

      JsonNode zones = reply.payload().path("zones");
      assertTrue(zones.isArray() && zones.size() == 40, "expected 40 zones");
      String f05aLabel = null;
      for (JsonNode z : zones) {
        if ("F05-A".equals(z.path("zoneCode").asText())) f05aLabel = z.path("label").asText();
      }
      assertNotNull(f05aLabel);
      assertNotEquals("Zone F05-A", f05aLabel, "zones must carry realistic office labels");

      JsonNode floors = reply.payload().path("floors");
      assertTrue(floors.isArray() && floors.size() == 10, "expected 10 floors: " + floors);
      assertEquals(1, floors.get(0).path("floorNumber").asInt());
      assertFalse(floors.get(0).path("floorId").asText().isBlank());
    }
  }

  @Test
  void adminQueryRequiresSystemAdminAndRedactsSecrets() throws Exception {
    try (TestTlsClient secops = loginOp("secops", "secops-demo-secret");
         TestTlsClient admin = loginOp("admin", "admin-demo-secret")) {
      Envelope denied = secops.request("ADMIN_QUERY", Json.obj().put("kind", "USERS"), 10000);
      assertFalse(denied.payload().path("ok").asBoolean());
      assertEquals("FORBIDDEN", denied.payload().path("code").asText());

      Envelope ov = admin.request("ADMIN_QUERY", Json.obj().put("kind", "OVERVIEW"), 10000);
      assertTrue(ov.payload().path("ok").asBoolean(), ov.payload().toString());
      assertTrue(ov.payload().path("users").asInt() >= 4);
      assertTrue(ov.payload().path("devicesTotal").asInt() >= 40);

      Envelope users = admin.request("ADMIN_QUERY", Json.obj().put("kind", "USERS"), 10000);
      assertTrue(users.payload().path("ok").asBoolean());
      assertFalse(users.payload().toString().contains("password_hash"));
      assertFalse(users.payload().toString().contains("argon2"));

      Envelope devices = admin.request("ADMIN_QUERY", Json.obj().put("kind", "DEVICES"), 10000);
      assertTrue(devices.payload().path("ok").asBoolean());
      assertFalse(devices.payload().toString().contains("credential_hash"));
      assertFalse(devices.payload().toString().contains("argon2"));

      Envelope audit = admin.request("ADMIN_QUERY",
          Json.obj().put("kind", "AUDIT").put("limit", 20).put("outcome", "OK"), 10000);
      assertTrue(audit.payload().path("ok").asBoolean());
      assertTrue(audit.payload().path("audit").isArray());
    }
  }

  @Test
  void enrollDeviceIssuesPerDeviceSecretAndBecomesLiveTargetImmediately() throws Exception {
    try (TestTlsClient admin = loginOp("admin", "admin-demo-secret");
         TestTlsClient secops = loginOp("secops", "secops-demo-secret")) {
      Envelope denied = secops.request("ADMIN_DEVICE_ENROLL",
          Json.obj().put("deviceCode", "DEV-A-F05-A-99").put("floorNumber", 5).put("zoneCode", "A"), 10000);
      assertEquals("FORBIDDEN", denied.payload().path("code").asText());

      Envelope enrolled = admin.request("ADMIN_DEVICE_ENROLL",
          Json.obj().put("deviceCode", "DEV-A-F05-A-99").put("floorNumber", 5).put("zoneCode", "A"), 10000);
      assertTrue(enrolled.payload().path("ok").asBoolean(), enrolled.payload().toString());
      String secret = enrolled.payload().path("oneTimeSecret").asText();
      assertTrue(secret.length() >= 16, "one-time secret must be strong");
      assertNotEquals("device-demo-secret", secret);

      // Wrong (shared demo) secret must fail for the enrolled device
      try (TestTlsClient bad = new TestTlsClient(server.tlsPort(), true, true)) {
        bad.request("HELLO", Json.obj().put("clientType", "DEVICE").put("deviceId", "DEV-A-F05-A-99"), 5000);
        Envelope badAuth = bad.request("AUTH_DEVICE",
            Json.obj().put("deviceCode", "DEV-A-F05-A-99").put("credential", "device-demo-secret"), 10000);
        assertFalse(badAuth.payload().path("ok").asBoolean());
      }

      // Per-device secret works AND alert published right now reaches it without server restart
      try (TestTlsClient dev = loginDevice("DEV-A-F05-A-99", secret)) {
        Envelope pub = admin.request("ALERT_PUBLISH", Json.obj()
            .put("requestId", "req-enroll-live")
            .put("floorNumber", 5).put("zoneCode", "A")
            .put("category", "POWER_OUTAGE").put("priority", "WARNING")
            .put("title", "Cup dien tang 5").put("instruction", "Luu du lieu"), 10000);
        assertTrue(pub.payload().path("ok").asBoolean(), pub.payload().toString());
        assertEquals(2, pub.payload().path("deliveryCount").asInt(),
            "both seeded DEV-A-F05-A-01 and newly enrolled DEV-A-F05-A-99 must be targeted");
        Envelope push = dev.await("ALERT_PUSH", 5000);
        assertNotNull(push, "newly enrolled device must receive ALERT_PUSH immediately");
        assertEquals(pub.payload().path("alertId").asText(), push.payload().path("alertId").asText());

        // ALERT_STATUS includes realistic zoneLabel
        Envelope st = admin.request("ALERT_STATUS",
            Json.obj().put("alertId", pub.payload().path("alertId").asText()), 10000);
        assertTrue(st.payload().path("ok").asBoolean());
        JsonNode firstUnconfirmed = st.payload().path("unconfirmed").get(0);
        assertTrue(firstUnconfirmed.hasNonNull("zoneLabel"));
        assertNotEquals("Zone F05-A", firstUnconfirmed.path("zoneLabel").asText());
      }
    }
  }

  @Test
  void toggleDeviceAndUserTakeEffectImmediately() throws Exception {
    try (TestTlsClient admin = loginOp("admin", "admin-demo-secret");
         TestTlsClient secops = loginOp("secops", "secops-demo-secret");
         TestTlsClient dev = loginDevice("DEV-A-F05-B-01", "device-demo-secret")) {
      // Admin cannot disable self
      Envelope selfLock = admin.request("ADMIN_USER_TOGGLE",
          Json.obj().put("username", "admin").put("enabled", false), 10000);
      assertFalse(selfLock.payload().path("ok").asBoolean());
      assertEquals("BAD_REQUEST", selfLock.payload().path("code").asText());

      // Disable secops mid-session -> immediate socket disconnection (Top 4 #4)
      Envelope lockSecops = admin.request("ADMIN_USER_TOGGLE",
          Json.obj().put("username", "secops").put("enabled", false), 10000);
      assertTrue(lockSecops.payload().path("ok").asBoolean(), lockSecops.payload().toString());
      secops.awaitClosed(5000);
      assertTrue(secops.isClosed(), "locked operator socket must be closed immediately");

      // Re-enable secops -> fresh login + publish works again
      assertTrue(admin.request("ADMIN_USER_TOGGLE",
          Json.obj().put("username", "secops").put("enabled", true), 10000).payload().path("ok").asBoolean());

      try (TestTlsClient secopsRe = loginOp("secops", "secops-demo-secret")) {
        // Disable device -> removed from targets & session closed
        Envelope disableDev = admin.request("ADMIN_DEVICE_TOGGLE",
            Json.obj().put("deviceCode", "DEV-A-F05-B-01").put("enabled", false), 10000);
        assertTrue(disableDev.payload().path("ok").asBoolean(), disableDev.payload().toString());
        Envelope noTargets = secopsRe.request("ALERT_PUBLISH", Json.obj()
            .put("requestId", "req-no-targets-f05b").put("floorNumber", 5).put("zoneCode", "B")
            .put("category", "FIRE").put("priority", "INFO").put("title", "x").put("instruction", "y"), 10000);
        assertEquals("NO_TARGETS", noTargets.payload().path("code").asText());

        // Re-enable device -> can target again
        assertTrue(admin.request("ADMIN_DEVICE_TOGGLE",
            Json.obj().put("deviceCode", "DEV-A-F05-B-01").put("enabled", true), 10000).payload().path("ok").asBoolean());
        Envelope okAgain = secopsRe.request("ALERT_PUBLISH", Json.obj()
            .put("requestId", "req-ok-f05b").put("floorNumber", 5).put("zoneCode", "B")
            .put("category", "FIRE").put("priority", "INFO").put("title", "x").put("instruction", "y"), 10000);
        assertTrue(okAgain.payload().path("ok").asBoolean(), okAgain.payload().toString());
      }
    }
  }

  @Test
  void deviceSosNoteIsExposedInStatusSnapshot() throws Exception {
    try (TestTlsClient admin = loginOp("admin", "admin-demo-secret")) {
      // Grab canonical deviceId from AUTH_RESULT
      TestTlsClient probe = new TestTlsClient(server.tlsPort(), true, true);
      probe.request("HELLO", Json.obj().put("clientType", "DEVICE").put("deviceId", "DEV-A-F05-A-01"), 5000);
      Envelope auth = probe.request("AUTH_DEVICE",
          Json.obj().put("deviceCode", "DEV-A-F05-A-01").put("credential", "device-demo-secret"), 10000);
      assertTrue(auth.payload().path("ok").asBoolean());
      String devId = auth.payload().path("deviceId").asText();
      try (probe) {
        Envelope sos = probe.request("DEVICE_SOS",
            Json.obj().put("deviceId", devId).put("note", "Phat hien khoi o hanh lang A"), 10000);
        assertTrue(sos.payload().path("ok").asBoolean(), sos.payload().toString());

        Envelope snap = admin.request("STATUS_SUBSCRIBE", Json.obj(), 10000);
        assertEquals("STATUS_SNAPSHOT", snap.type());
        JsonNode reports = snap.payload().path("sosReports");
        assertEquals(1, reports.size());
        assertEquals("Phat hien khoi o hanh lang A", reports.get(0).path("note").asText());
        assertNotEquals("Zone F05-A", reports.get(0).path("zoneLabel").asText());
      }
    }
  }
}
