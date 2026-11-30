package aegis.server;

import aegis.protocol.Envelope;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Online password guessing is throttled per source IP, before the Argon2id verify runs. */
class AuthRateLimitIntegrationTest {

  private static AegisServer server;

  @BeforeAll
  static void start() throws Exception {
    Path tmp = Files.createTempDirectory("aegis-ratelimit");
    server = new AegisServer(ServerConfig.builder(tmp.resolve("aegis.db"),
            TestSupport.generateKeystore(tmp), "changeit")
        .tlsPort(0).wsPort(0).devicesPerZone(1).argon2(1, 4096, 1).build());
    server.start();
  }

  @AfterAll
  static void stop() {
    if (server != null) server.close();
  }

  @Test
  void eleventhBadGuessIsRateLimitedEvenWithTheRightPassword() throws Exception {
    try (TestTlsClient c = new TestTlsClient(server.tlsPort(), true, true)) {
      c.request("HELLO", Json.obj().put("clientType", "OPERATOR"), 5000);
      for (int i = 0; i < 10; i++) {
        Envelope r = c.request("AUTH_OPERATOR",
            Json.obj().put("username", "admin").put("password", "wrong-" + i), 10000);
        assertEquals("AUTH_FAILED", r.payload().get("code").asText(), "attempt " + i);
      }
      Envelope limited = c.request("AUTH_OPERATOR",
          Json.obj().put("username", "admin").put("password", "admin-demo-secret"), 10000);
      assertEquals("RATE_LIMITED", limited.payload().get("code").asText());
      assertTrue(limited.payload().get("retryAfterSeconds").asLong() >= 1);
    }
  }
}
