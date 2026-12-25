package aegis.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import aegis.server.AegisServer;
import aegis.server.ServerConfig;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The Java operator client against the real server. */
class OperatorCliTest {

  @TempDir static Path tmp;
  private static TestUtil.TlsPair tls;
  private static AegisServer server;

  @BeforeAll
  static void start() throws Exception {
    tls = TestUtil.generateTls(tmp);
    server = new AegisServer(ServerConfig.builder(tmp.resolve("ops.db"), tls.keystore(), tls.password())
        .tlsPort(0).wsPort(0).devicesPerZone(1).argon2(1, 4096, 1).build());
    server.start();
  }

  @AfterAll
  static void stop() {
    if (server != null) server.close();
  }

  private record Result(int exit, String out) {}

  private static Result cli(String user, String password, String... args) {
    List<String> all = new ArrayList<>(List.of(args));
    all.addAll(List.of("--user", user, "--port", String.valueOf(server.tlsPort()),
        "--truststore", tls.truststore().toString(), "--truststore-password", tls.password()));
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    int exit = OperatorCli.run(all.toArray(String[]::new), Map.of("AEGIS_PASSWORD", password),
        new PrintStream(bytes, true, StandardCharsets.UTF_8));
    return new Result(exit, bytes.toString(StandardCharsets.UTF_8));
  }

  private static Result publish(String user, String password, String requestId) {
    return cli(user, password, "publish", "--floor", "5", "--zone", "A", "--priority", "CRITICAL",
        "--title", "Diễn tập cháy", "--text", "Mô phỏng", "--request-id", requestId);
  }

  @Test
  void publishThenCancel() {
    Result sent = publish("admin", "admin-demo-secret", "cli-1");
    assertEquals(0, sent.exit(), sent.out());
    Matcher id = Pattern.compile("alertId=(\\S+)").matcher(sent.out());
    assertTrue(id.find(), sent.out());
    assertTrue(sent.out().contains("deliveries=1"), sent.out());

    Result again = publish("admin", "admin-demo-secret", "cli-1");
    assertTrue(again.out().contains("duplicate=true"), again.out());

    Result cancelled = cli("admin", "admin-demo-secret", "cancel", id.group(1));
    assertEquals(0, cancelled.exit(), cancelled.out());
  }

  @Test
  void statusListsTheDevicesStillSilent() {
    Matcher id = Pattern.compile("alertId=(\\S+)").matcher(publish("admin", "admin-demo-secret", "cli-status").out());
    assertTrue(id.find());
    Result status = cli("admin", "admin-demo-secret", "status", id.group(1));
    assertEquals(0, status.exit(), status.out());
    assertTrue(status.out().contains("targeted 1 | received 0 | user-acked 0"), status.out());
    assertTrue(status.out().contains("not confirmed: DEV-A-F05-A-01"), status.out());

    Result unknown = cli("admin", "admin-demo-secret", "status", "no-such-alert");
    assertEquals(1, unknown.exit(), unknown.out());
    assertTrue(unknown.out().contains("NOT_FOUND"), unknown.out());
  }

  @Test
  void serverRefusalIsReportedAndExitsNonZero() {
    Result forbidden = publish("floor7", "floor7-demo-secret", "cli-2");
    assertEquals(1, forbidden.exit(), forbidden.out());
    assertTrue(forbidden.out().contains("FORBIDDEN"), forbidden.out());

    Result badLogin = publish("admin", "wrong", "cli-3");
    assertEquals(1, badLogin.exit(), badLogin.out());
    assertTrue(badLogin.out().contains("AUTH_FAILED"), badLogin.out());
  }

  @Test
  void missingArgumentIsAUsageError() {
    Result r = cli("admin", "admin-demo-secret", "publish", "--priority", "CRITICAL");
    assertEquals(2, r.exit(), r.out());
    assertTrue(r.out().contains("--title"), r.out());
  }

  @Test
  void helpFlagsExitZeroAndPrintUsageWithoutUserOrPassword() {
    String[][] helpInvocations = {
        {"--help"},
        {"-h"},
        {"help"},
        {"publish", "--help"},
        {"cancel", "-h"},
        {"status", "--help"}
    };
    for (String[] args : helpInvocations) {
      ByteArrayOutputStream bytes = new ByteArrayOutputStream();
      int exit = OperatorCli.run(args, Map.of(), new PrintStream(bytes, true, StandardCharsets.UTF_8));
      String out = bytes.toString(StandardCharsets.UTF_8);
      assertEquals(0, exit, "args=" + List.of(args) + " output=" + out);
      assertTrue(out.contains("usage:"), "args=" + List.of(args) + " output=" + out);
      assertTrue(!out.contains("error:"), "help output must not contain error: " + out);
    }
  }
}
