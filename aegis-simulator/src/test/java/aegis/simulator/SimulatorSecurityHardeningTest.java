package aegis.simulator;

import aegis.protocol.Envelope;
import aegis.protocol.FrameCodec;
import aegis.protocol.FrameCodecImpl;
import aegis.protocol.Protocol;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * TDD security hardening tests for aegis-simulator (CLI-02, CLI-07, CLI-11).
 */
@Timeout(60)
class SimulatorSecurityHardeningTest {

  @TempDir Path tmp;

  @Test
  void cli02SimAgentRejectsServerCertWithMismatchedSan() throws Exception {
    // Generate a valid self-signed cert whose SAN ONLY matches wrong-host.local (NOT 127.0.0.1)
    Path dir = tmp.resolve("bad-san");
    Files.createDirectories(dir);
    String keytool = Path.of(System.getProperty("java.home"), "bin", "keytool").toString();
    Path ks = dir.resolve("server.p12");
    Path ts = dir.resolve("truststore.p12");
    Path cert = dir.resolve("server.crt");
    runKeytool(keytool, "-genkeypair", "-alias", "bad-san", "-keyalg", "RSA", "-keysize", "2048",
        "-validity", "1", "-keystore", ks.toString(), "-storetype", "PKCS12",
        "-storepass", "changeit", "-dname", "CN=wrong-host.local",
        "-ext", "SAN=dns:wrong-host.local,ip:192.0.2.99");
    runKeytool(keytool, "-exportcert", "-rfc", "-alias", "bad-san", "-keystore", ks.toString(),
        "-storepass", "changeit", "-file", cert.toString());
    runKeytool(keytool, "-importcert", "-noprompt", "-alias", "bad-san", "-file", cert.toString(),
        "-keystore", ts.toString(), "-storetype", "PKCS12", "-storepass", "changeit");

    SSLContext serverCtx = TlsSupport.serverContext(ks, "changeit");
    try (LoopbackEbspServer server = new LoopbackEbspServer(serverCtx, 1)) {
      SimulatorConfig cfg = new SimulatorConfig("127.0.0.1", server.port(), 2, 1L, "clean",
          FaultProfile.preset("clean"), ts, "changeit", "SIM-SAN", "simulation-secret", 2, 1L);
      SimStats.Snapshot snap = SimulatorMain.run(cfg);
      assertEquals(0, snap.connectSuccess(),
          "SimAgent MUST enforce HTTPS SAN verification and reject SAN mismatch");
      assertTrue(snap.connectFailures() >= 2,
          "failed SAN verification should increment connectFailures: " + snap.connectFailures());
    }
  }

  @Test
  void cli11SimAgentFailsClosedWhenAuthResultOmitsOk() throws Exception {
    SimTestUtil.TlsPair tls = SimTestUtil.generateTls(tmp.resolve("auth-no-ok"));
    SSLContext serverCtx = TlsSupport.serverContext(tls.keystore(), tls.password());
    ObjectMapper mapper = new ObjectMapper();
    FrameCodec codec = new FrameCodecImpl(mapper);

    try (SSLServerSocket ss = (SSLServerSocket) serverCtx.getServerSocketFactory()
        .createServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))) {
      Thread t = new Thread(() -> {
        while (!ss.isClosed()) {
          try (SSLSocket s = (SSLSocket) ss.accept()) {
            s.setSoTimeout(3000);
            Envelope hello = codec.readFrame(s.getInputStream());
            ObjectNode sh = mapper.createObjectNode().put("serverId", "SIM-SRV");
            sh.putArray("supportedVersions").add(Protocol.VERSION);
            codec.writeFrame(s.getOutputStream(), new Envelope(Protocol.VERSION, "SERVER_HELLO",
                "sh-" + UUID.randomUUID(), hello.messageId(), Instant.now().toString(), sh));
            Envelope auth = codec.readFrame(s.getInputStream());
            // Malformed AUTH_RESULT omitting boolean "ok"
            codec.writeFrame(s.getOutputStream(), new Envelope(Protocol.VERSION, "AUTH_RESULT",
                "ar-" + UUID.randomUUID(), auth.messageId(), Instant.now().toString(),
                mapper.createObjectNode().put("message", "missing ok")));
          } catch (Exception ignored) { }
        }
      });
      t.setDaemon(true);
      t.start();

      SimulatorConfig cfg = new SimulatorConfig("127.0.0.1", ss.getLocalPort(), 2, 1L, "clean",
          FaultProfile.preset("clean"), tls.truststore(), tls.password(), "SIM-NOOK", "secret", 3, 1L);
      SimStats.Snapshot snap = SimulatorMain.run(cfg);
      assertEquals(0, snap.connectSuccess(), "missing ok in AUTH_RESULT must fail closed");
      assertEquals(2, snap.authRejections(), "both agents must fail fast as authRejections");
    }
  }

  @Test
  void cli07SimulatorConfigReadsSecretsFromEnvWithCliOverride() {
    SimulatorConfig fromEnv = SimulatorConfig.parse(new String[0], Map.of(
        "AEGIS_DEVICE_SECRET", "env-sim-secret",
        "AEGIS_TRUSTSTORE_PASSWORD", "env-sim-ts"));
    assertEquals("env-sim-secret", fromEnv.deviceSecret());
    assertEquals("env-sim-ts", fromEnv.truststorePassword());

    SimulatorConfig cliWins = SimulatorConfig.parse(
        new String[]{"--device-secret", "cli-sec", "--truststore-password", "cli-ts"},
        Map.of("AEGIS_DEVICE_SECRET", "env-sim-secret", "AEGIS_TRUSTSTORE_PASSWORD", "env-sim-ts"));
    assertEquals("cli-sec", cliWins.deviceSecret());
    assertEquals("cli-ts", cliWins.truststorePassword());
  }

  private static void runKeytool(String... cmd) throws Exception {
    Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
    String out = new String(p.getInputStream().readAllBytes());
    if (!p.waitFor(60, TimeUnit.SECONDS)) { p.destroyForcibly(); throw new IllegalStateException("keytool timed out"); }
    assertEquals(0, p.exitValue(), "keytool failed: " + out);
  }
}
