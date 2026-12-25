package aegis.networklab;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Benchmark correctness: copy/packet counters must match the transport semantics
 * (TCP fanout N×M source copies; multicast M source copies but N×M deliveries;
 * unicast fallback N×M), latencies recorded, report files written and parseable.
 */
class FanoutBenchmarkTest {

  @TempDir
  Path reportDir;

  @Test
  void countersMatchTransportSemanticsAndReportIsWritten() throws Exception {
    int n = 4, m = 30;
    FanoutBenchmark.Config cfg = new FanoutBenchmark.Config(n, m, 256, MulticastConfig.defaults());
    FanoutBenchmark.Result result = new FanoutBenchmark(cfg).run();

    FanoutBenchmark.ModeResult tcp = find(result, FanoutBenchmark.MODE_TCP);
    assertNotNull(tcp);
    assertEquals((long) n * m, tcp.publisherPackets(), "TCP fanout writes N copies per message");
    assertEquals((long) n * m, tcp.receivedCopies(), "TCP is reliable: all copies delivered on loopback");
    assertTrue(tcp.publisherBytes() >= (long) n * m * 200, "full-content frames, not tiny hints");
    assertTrue(tcp.latencyAvgNanos() > 0);
    assertTrue(tcp.latencyMaxNanos() < 30_000_000_000L);

    FanoutBenchmark.ModeResult uc = find(result, FanoutBenchmark.MODE_UNICAST);
    assertNotNull(uc);
    assertEquals((long) n * m, uc.publisherPackets(), "unicast fallback = N copies per message");
    assertEquals((long) n * m, uc.receivedCopies());
    assertTrue(uc.publisherBytes() < tcp.publisherBytes(), "hints are much smaller than full content");

    FanoutBenchmark.ModeResult mc = find(result, FanoutBenchmark.MODE_MCAST);
    if (result.probe().available()) {
      assertNotNull(mc, "multicast mode must run when the probe verifies real delivery");
      assertEquals(m, mc.publisherPackets(), "multicast puts ONE copy per message on the source link");
      assertEquals((long) n * m, mc.receivedCopies(), "network/kernel replicates to all N subscribers");
      assertTrue(mc.latencyAvgNanos() > 0);
      System.out.println("[FanoutBenchmarkTest] real multicast measured: " + result.probe().detail());
    } else {
      assertNull(mc);
      System.out.println("[FanoutBenchmarkTest] multicast UNSUPPORTED here (" + result.probe().detail()
          + ") — unicast fallback measured instead");
    }

    BenchmarkReport.ReportPaths paths = BenchmarkReport.write(result, reportDir);
    assertTrue(Files.exists(paths.json()));
    assertTrue(Files.exists(paths.markdown()));
    JsonNode root = new ObjectMapper().readTree(paths.json().toFile());
    assertEquals(result.modes().size(), root.get("modes").size());
    assertEquals(n, root.get("config").get("subscribers").asInt());
    assertTrue(root.get("probe").has("available"));
    String md = Files.readString(paths.markdown());
    assertTrue(md.contains("TCP_FANOUT"));
    assertTrue(md.contains("UNICAST_UDP_FALLBACK"));
    assertTrue(md.contains("Caveats"));
    if (mc != null) assertTrue(md.contains("MULTICAST"));
  }

  @Test
  void configTargetRatioBackwardCompatAndValidation() {
    FanoutBenchmark.Config legacy = new FanoutBenchmark.Config(8, 10, 512, MulticastConfig.defaults());
    assertEquals(1.0, legacy.targetRatio(), 1e-9);
    FanoutBenchmark.Config scoped = legacy.withTargetRatio(0.1);
    assertEquals(0.1, scoped.targetRatio(), 1e-9);
    assertEquals(8, scoped.subscribers());
    assertThrows(IllegalArgumentException.class,
        () -> new FanoutBenchmark.Config(8, 10, 512, MulticastConfig.defaults(), 0.0));
    assertThrows(IllegalArgumentException.class,
        () -> new FanoutBenchmark.Config(8, 10, 512, MulticastConfig.defaults(), -0.25));
    assertThrows(IllegalArgumentException.class,
        () -> new FanoutBenchmark.Config(8, 10, 512, MulticastConfig.defaults(), 1.01));
    assertThrows(IllegalArgumentException.class,
        () -> new FanoutBenchmark.Config(8, 10, 512, MulticastConfig.defaults(), Double.NaN));
  }

  @Test
  void multicastHintPlusTlsSyncBuildingWideCountsAllBytesHonestly() throws Exception {
    int n = 4, m = 15;
    FanoutBenchmark.Config cfg = new FanoutBenchmark.Config(n, m, 512, MulticastConfig.defaults(), 1.0);
    FanoutBenchmark.Result result = new FanoutBenchmark(cfg).run();

    FanoutBenchmark.ModeResult tcp = find(result, FanoutBenchmark.MODE_TCP);
    FanoutBenchmark.ModeResult mp = find(result, FanoutBenchmark.MODE_MCAST_PULL);
    assertNotNull(tcp);
    assertNotNull(mp, "MULTICAST_HINT_PLUS_TLS_SYNC must always be included");

    long expectedHintPkts = result.probe().available() ? m : (long) n * m;
    assertEquals((long) n * m, mp.receivedCopies(),
        "building-wide targetRatio=1.0 delivers full TLS content to all N subscribers");
    assertEquals(expectedHintPkts + 2L * n * m, mp.publisherPackets(),
        "honest total counts hint datagrams + TLS SYNC_REQUEST + TLS SYNC_RESULT frames");
    assertTrue(mp.publisherBytes() > tcp.publisherBytes(),
        "at targetRatio=1.0, hint + TLS SYNC_REQUEST + SYNC_RESULT honestly costs MORE bytes than plain TCP fanout");
    assertTrue(mp.receivedBytes() > tcp.receivedBytes(),
        "subscribers receive both advisory hint datagrams and full TLS SYNC_RESULT content");
    assertTrue(mp.latencyAvgNanos() > 0);
    assertTrue(mp.latencyP95Nanos() >= mp.latencyP50Nanos());
    assertTrue(mp.note().contains("targetRatio=1.00"), mp.note());
    assertTrue(mp.note().contains("inScope=4/4"), mp.note());
    assertTrue(mp.note().contains("outOfScopeTlsFetches=0"), mp.note());
  }

  @Test
  void multicastHintPlusTlsSyncScopedRatioZeroTlsForOutOfScope() throws Exception {
    int n = 8, m = 15;
    FanoutBenchmark.Config cfg = new FanoutBenchmark.Config(n, m, 512, MulticastConfig.defaults(), 0.25);
    FanoutBenchmark.Result result = new FanoutBenchmark(cfg).run();

    FanoutBenchmark.ModeResult tcp = find(result, FanoutBenchmark.MODE_TCP);
    FanoutBenchmark.ModeResult mp = find(result, FanoutBenchmark.MODE_MCAST_PULL);
    assertNotNull(tcp);
    assertNotNull(mp);

    int expectedInScope = 2; // 25% of 8 subscribers
    long expectedHintPkts = result.probe().available() ? m : (long) n * m;
    assertEquals((long) expectedInScope * m, mp.receivedCopies(),
        "only the 2 in-scope subscribers fetch full TLS content; 6 out-of-scope subscribers trigger zero fetches");
    assertEquals(expectedHintPkts + 2L * expectedInScope * m, mp.publisherPackets(),
        "honest packet total = hints + 2 * (inScope * M) TLS SYNC frames");
    assertTrue(mp.note().contains("targetRatio=0.25"), mp.note());
    assertTrue(mp.note().contains("inScope=2/8"), mp.note());
    assertTrue(mp.note().contains("outOfScope=6/8"), mp.note());
    assertTrue(mp.note().contains("tlsSyncRequests=" + (expectedInScope * m)), mp.note());
    assertTrue(mp.note().contains("outOfScopeTlsFetches=0"), mp.note());
    assertTrue(mp.latencyAvgNanos() > 0);

    if (result.probe().available()) {
      assertTrue(mp.publisherPackets() < tcp.publisherPackets(),
          "scoped multicast hint + TLS pull uses fewer total server-link frames than full-building TCP fanout");
      assertTrue(mp.publisherBytes() < tcp.publisherBytes(),
          "scoped multicast hint + TLS pull saves real end-to-end server-link bytes vs full-building TCP fanout");
    }

    BenchmarkReport.ReportPaths paths = BenchmarkReport.write(result, reportDir.resolve("scoped"));
    JsonNode root = new ObjectMapper().readTree(paths.json().toFile());
    assertEquals(0.25, root.get("config").get("targetRatio").asDouble(), 1e-9);
    String md = Files.readString(paths.markdown());
    assertTrue(md.contains(FanoutBenchmark.MODE_MCAST_PULL), md);
    assertTrue(md.contains("targetRatio=0.25"), md);
  }

  @Test
  void labMainBenchAcceptsTargetRatioAndExportsJson() throws Exception {
    Path cliDir = reportDir.resolve("cli-bench");
    LabMain.main(new String[]{
        "bench", "--subscribers", "4", "--messages", "5", "--payload-bytes", "512",
        "--target-ratio", "0.25", "--report-dir", cliDir.toString()
    });
    Path json = cliDir.resolve("fanout-report.json");
    Path md = cliDir.resolve("fanout-report.md");
    assertTrue(Files.exists(json));
    assertTrue(Files.exists(md));
    JsonNode root = new ObjectMapper().readTree(json.toFile());
    assertEquals(0.25, root.get("config").get("targetRatio").asDouble(), 1e-9);
    boolean foundPullMode = false;
    for (JsonNode mode : root.get("modes")) {
      if (FanoutBenchmark.MODE_MCAST_PULL.equals(mode.get("mode").asText())) {
        foundPullMode = true;
        assertEquals(5L, mode.get("receivedCopies").asLong(), "1 of 4 subscribers x 5 messages");
      }
    }
    assertTrue(foundPullMode, "CLI bench JSON must include MULTICAST_HINT_PLUS_TLS_SYNC");
  }

  @Test
  void multicastHintPlusTlsSyncDirectCallSupportsOneFloorTenPercentScope() throws Exception {
    FanoutBenchmark.Config cfg = FanoutBenchmark.Config.defaults()
        .withTargetRatio(0.1); // 10% scope -> 1 of 8 default subscribers; override to 10 subs x 10 msgs
    FanoutBenchmark.Config tenFloorCfg = new FanoutBenchmark.Config(
        10, 10, 512, MulticastConfig.defaults(), 0.1);
    assertEquals(0.1, cfg.targetRatio(), 1e-9);
    FanoutBenchmark.ModeResult mp = new FanoutBenchmark(tenFloorCfg).multicastHintPlusTlsSync();
    assertEquals(FanoutBenchmark.MODE_MCAST_PULL, mp.mode());
    assertEquals(10L, mp.receivedCopies(), "1 in-scope subscriber x 10 messages");
    assertTrue(mp.note().contains("targetRatio=0.10"), mp.note());
    assertTrue(mp.note().contains("inScope=1/10"), mp.note());
    assertTrue(mp.note().contains("outOfScope=9/10"), mp.note());
    assertTrue(mp.note().contains("tlsSyncRequests=10"), mp.note());
    assertTrue(mp.note().contains("outOfScopeTlsFetches=0"), mp.note());
    assertTrue(mp.latencyAvgNanos() > 0);
  }

  @Test
  void labMainBenchJsonOptionSupportsFilePathAndBareStdout() throws Exception {
    var bareOpts = LabMain.parseOpts(new String[]{"bench", "--json", "--target-ratio", "0.25"});
    assertEquals("true", bareOpts.get("json"));
    assertEquals("0.25", bareOpts.get("target-ratio"));

    var pathOpts = LabMain.parseOpts(new String[]{"bench", "--json", "/tmp/out.json", "--target-ratio", "0.1"});
    assertEquals("/tmp/out.json", pathOpts.get("json"));
    assertEquals("0.1", pathOpts.get("target-ratio"));

    var eqOpts = LabMain.parseOpts(new String[]{"bench", "--json=/tmp/eq.json"});
    assertEquals("/tmp/eq.json", eqOpts.get("json"));

    // 1. --json <path> writes JSON directly to the specified path
    Path directJson = reportDir.resolve("nested/direct-bench.json");
    LabMain.main(new String[]{
        "bench", "--subscribers", "4", "--messages", "3", "--payload-bytes", "512",
        "--target-ratio", "0.25", "--json", directJson.toString()
    });
    assertTrue(Files.exists(directJson), "--json <path> must write JSON report directly to that path");
    JsonNode fileRoot = new ObjectMapper().readTree(directJson.toFile());
    assertEquals(0.25, fileRoot.get("config").get("targetRatio").asDouble(), 1e-9);
    assertTrue(hasMode(fileRoot, FanoutBenchmark.MODE_MCAST_PULL));

    // 2. bare --json remains backward-compatible and prints valid JSON to stdout
    java.io.PrintStream origOut = System.out;
    java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
    try {
      System.setOut(new java.io.PrintStream(baos, true, java.nio.charset.StandardCharsets.UTF_8));
      LabMain.main(new String[]{
          "bench", "--subscribers", "4", "--messages", "3", "--payload-bytes", "512",
          "--target-ratio", "0.25", "--json"
      });
    } finally {
      System.setOut(origOut);
    }
    JsonNode stdoutRoot = new ObjectMapper().readTree(baos.toString(java.nio.charset.StandardCharsets.UTF_8));
    assertEquals(0.25, stdoutRoot.get("config").get("targetRatio").asDouble(), 1e-9);
    assertTrue(hasMode(stdoutRoot, FanoutBenchmark.MODE_MCAST_PULL));
  }

  private static boolean hasMode(JsonNode root, String modeName) {
    for (JsonNode mode : root.get("modes")) {
      if (modeName.equals(mode.get("mode").asText())) return true;
    }
    return false;
  }

  private static FanoutBenchmark.ModeResult find(FanoutBenchmark.Result r, String mode) {
    return r.modes().stream().filter(x -> x.mode().equals(mode)).findFirst().orElse(null);
  }
}
