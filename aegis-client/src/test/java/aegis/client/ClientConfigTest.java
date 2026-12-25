package aegis.client;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class ClientConfigTest {

  @Test void defaultsTargetLocalTlsServer() {
    ClientConfig d = ClientConfig.defaults();
    assertEquals("localhost", d.host());
    assertEquals(9443, d.port());
    assertEquals(4, d.retryMaxAttempts());
    assertEquals(3000, d.retryBaseDelayMs());
    assertEquals(10_000, d.heartbeatTimeoutMs());
    assertFalse(d.soundEnabled());
  }

  @Test void parsesAllFlags() {
    ClientConfig c = ClientConfig.fromArgs(new String[]{
        "--host", "127.0.0.1", "--port", "19443", "--device-id", "DEV-B01-F05-01",
        "--user-id", "USER-9", "--device-secret", "s3cret",
        "--truststore", "/tmp/ts.p12", "--truststore-password", "pw",
        "--inbox", "/tmp/inbox.db", "--sound", "--retry-max", "7",
        "--retry-base-ms", "50", "--heartbeat-timeout-ms", "500"});
    assertEquals("127.0.0.1", c.host());
    assertEquals(19443, c.port());
    assertEquals("DEV-B01-F05-01", c.deviceId());
    assertEquals("USER-9", c.userId());
    assertEquals("s3cret", c.deviceSecret());
    assertEquals(Path.of("/tmp/ts.p12"), c.truststore());
    assertEquals("pw", c.truststorePassword());
    assertEquals(Path.of("/tmp/inbox.db"), c.inboxDb());
    assertTrue(c.soundEnabled());
    assertEquals(7, c.retryMaxAttempts());
    assertEquals(50, c.retryBaseDelayMs());
    assertEquals(500, c.heartbeatTimeoutMs());
    assertFalse(ClientConfig.fromArgs(new String[]{"--no-sound"}).soundEnabled());
  }

  @Test void unknownFlagAndMissingValueRejected() {
    assertThrows(IllegalArgumentException.class, () -> ClientConfig.fromArgs(new String[]{"--bogus"}));
    assertThrows(IllegalArgumentException.class, () -> ClientConfig.fromArgs(new String[]{"--host"}));
    assertThrows(IllegalArgumentException.class,
        () -> ClientConfig.fromArgs(new String[]{"--port", "99999"}));
    assertThrows(IllegalArgumentException.class,
        () -> ClientConfig.fromArgs(new String[]{"--retry-max", "0"}));
  }

  @Test
  void multicastAndDiscoveryFlags() {
    ClientConfig d = ClientConfig.fromArgs(new String[0]);
    assertTrue(d.multicastEnabled());
    assertEquals("239.10.10.10", d.multicastGroup());
    assertFalse(d.autoDiscover());

    ClientConfig c = ClientConfig.fromArgs(new String[]{"--host", "auto", "--multicast-group", "239.1.2.3",
        "--multicast-port", "7000", "--multicast-if", "en0", "--discovery-port", "7001"});
    assertTrue(c.autoDiscover());
    assertEquals("239.1.2.3", c.multicastGroup());
    assertEquals(7000, c.multicastPort());
    assertEquals("en0", c.multicastInterface());
    assertEquals(7001, c.discoveryPort());

    ClientConfig moved = c.withEndpoint("192.168.1.10", 9443);
    assertEquals("192.168.1.10", moved.host());
    assertEquals("239.1.2.3", moved.multicastGroup());
    assertTrue(moved.autoDiscover(), "autoDiscover flag must remain true after resolving endpoint");

    assertFalse(ClientConfig.fromArgs(new String[]{"--no-multicast"}).multicastEnabled());
  }

  @Test
  void mtlsFlagsAndEnvironmentVariables() {
    ClientConfig envCfg = ClientConfig.fromArgs(
        new String[]{"--host", "auto", "--truststore-password", "ts-pw"},
        java.util.Map.of(
            "AEGIS_CLIENT_KEYSTORE", "/tmp/env-client.p12",
            "AEGIS_CLIENT_KEYPASS", "env-keypass"));
    assertEquals(Path.of("/tmp/env-client.p12"), envCfg.clientKeystore());
    assertEquals("env-keypass", envCfg.clientKeystorePassword());
    assertTrue(envCfg.mtlsEnabled());
    assertTrue(envCfg.autoDiscover());

    // CLI overrides env
    ClientConfig cliCfg = ClientConfig.fromArgs(
        new String[]{"--client-keystore", "/tmp/cli-client.p12", "--client-keypass", "cli-keypass"},
        java.util.Map.of(
            "AEGIS_CLIENT_KEYSTORE", "/tmp/env-client.p12",
            "AEGIS_CLIENT_KEYPASS", "env-keypass"));
    assertEquals(Path.of("/tmp/cli-client.p12"), cliCfg.clientKeystore());
    assertEquals("cli-keypass", cliCfg.clientKeystorePassword());
    assertTrue(cliCfg.mtlsEnabled());
    assertFalse(cliCfg.autoDiscover());

    // withEndpoint preserves mTLS config and autoDiscover
    ClientConfig moved = envCfg.withEndpoint("10.0.0.5", 9443);
    assertEquals(Path.of("/tmp/env-client.p12"), moved.clientKeystore());
    assertEquals("env-keypass", moved.clientKeystorePassword());
    assertTrue(moved.autoDiscover());

    // 16-arg legacy constructor stays backward-compatible
    ClientConfig legacy16 = new ClientConfig("127.0.0.1", 9443, "DEV-1", "", "sec",
        Path.of("ts.p12"), "pw", Path.of("in.db"), false, 4, 3000L, 10_000L,
        "239.10.10.10", 9998, null, 9999);
    assertNull(legacy16.clientKeystore());
    assertNull(legacy16.clientKeystorePassword());
    assertFalse(legacy16.mtlsEnabled());
    assertFalse(legacy16.autoDiscover());
  }
}
