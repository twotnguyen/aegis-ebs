package aegis.networklab;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import aegis.protocol.Envelope;
import aegis.protocol.FrameCodec;
import aegis.protocol.FrameCodecImpl;
import aegis.protocol.MessageType;
import aegis.protocol.Protocol;

import javax.net.ssl.SSLContext;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.PublicKey;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

/**
 * TCP fanout vs real multicast vs unicast-UDP fallback vs honest end-to-end Scoped Multicast Hint
 * + Pinned TLS Pull (Bài 8.1.1: "tại mỗi thời điểm trên đường truyền multicast chỉ có một gói tin
 * được gởi đi" vs nhân bản tại nguồn).
 *
 * Measured per mode, same JVM/host (System.nanoTime is comparable):
 * - publisherPackets/Bytes: copies/frames crossing the source/server link,
 * - receivedCopies/Bytes: total deliveries across subscribers (network/kernel replication + pulls),
 * - latency: send→receive per message per subscriber (avg/p50/p95/max),
 * - fanoutWallMillis: wall time for the publisher/end-to-end delivery of all M messages.
 *
 * TCP mode ({@link #MODE_TCP}) carries FULL content (EBSP ALERT_PUSH frames) N times (building-wide);
 * when {@code targetRatio < 1.0}, {@link #MODE_TCP_SCOPED} also measures the apples-to-apples
 * same-scope TCP unicast baseline sending FULL content ONLY to the {@code inScope} subscribers;
 * multicast/unicast modes isolate the small advisory ALERT_HINT transport; {@link #MODE_MCAST_PULL}
 * measures the full end-to-end AEGIS architecture (Ed25519-signed scoped multicast hint + pinned TLS
 * SYNC_REQUEST/SYNC_RESULT only for in-scope subscribers), counting ALL hint and TLS SYNC frames
 * honestly.
 */
public final class FanoutBenchmark {

  public record Config(int subscribers, int messages, int payloadBytes, MulticastConfig mcast,
                       double targetRatio) {
    public Config {
      if (subscribers < 1 || subscribers > 256) throw new IllegalArgumentException("subscribers 1..256");
      if (messages < 1 || messages > 100_000) throw new IllegalArgumentException("messages 1..100000");
      if (payloadBytes < 64 || payloadBytes > 65_000) throw new IllegalArgumentException("payloadBytes 64..65000");
      if (mcast == null) throw new IllegalArgumentException("null mcast config");
      if (Double.isNaN(targetRatio) || targetRatio <= 0.0 || targetRatio > 1.0) {
        throw new IllegalArgumentException("targetRatio must be in (0.0, 1.0]: " + targetRatio);
      }
    }

    /** Backward-compatible 4-arg constructor: defaults targetRatio to 1.0 (building-wide). */
    public Config(int subscribers, int messages, int payloadBytes, MulticastConfig mcast) {
      this(subscribers, messages, payloadBytes, mcast, 1.0);
    }

    public static Config defaults() {
      return new Config(8, 100, 512, MulticastConfig.defaults(), 1.0);
    }

    public Config withTargetRatio(double ratio) {
      return new Config(subscribers, messages, payloadBytes, mcast, ratio);
    }
  }

  public record ModeResult(String mode, long publisherPackets, long publisherBytes,
                           long receivedCopies, long receivedBytes,
                           long latencyAvgNanos, long latencyP50Nanos, long latencyP95Nanos,
                           long latencyMaxNanos, long fanoutWallMillis, String note) {}

  public record Result(String generatedAt, String environment, Config config,
                       MulticastSupport.ProbeResult probe, List<ModeResult> modes) {}

  public static final String MODE_TCP = "TCP_FANOUT";
  public static final String MODE_TCP_SCOPED = "TCP_SCOPED_FANOUT";
  public static final String MODE_MCAST = "MULTICAST";
  public static final String MODE_UNICAST = "UNICAST_UDP_FALLBACK";
  public static final String MODE_MCAST_PULL = "MULTICAST_HINT_PLUS_TLS_SYNC";

  private final Config cfg;
  private final ObjectMapper mapper = new ObjectMapper();
  private final FrameCodec codec = new FrameCodecImpl(mapper);

  public FanoutBenchmark(Config cfg) { this.cfg = cfg; }

  static int inScopeCount(Config cfg) {
    return Math.min(cfg.subscribers(), Math.max(1, (int) Math.round(cfg.subscribers() * cfg.targetRatio())));
  }

  public Result run() throws Exception {
    MulticastSupport.ProbeResult probe = MulticastSupport.probe(cfg.mcast());
    List<ModeResult> modes = new ArrayList<>();
    modes.add(tcpFanout());
    if (cfg.targetRatio() < 1.0) modes.add(tcpScopedFanout());
    if (probe.available()) modes.add(multicast());
    modes.add(unicastFallback(probe));
    modes.add(multicastHintPlusTlsSync(probe));
    return new Result(Instant.now().toString(), environment(), cfg, probe, List.copyOf(modes));
  }

  /**
   * Honest end-to-end benchmark: Ed25519-signed scoped multicast (or unicast fallback) ALERT_HINT
   * followed by real pinned-TLS SYNC_REQUEST → SYNC_RESULT only by in-scope subscribers.
   */
  public ModeResult multicastHintPlusTlsSync() throws Exception {
    return multicastHintPlusTlsSync(MulticastSupport.probe(cfg.mcast()));
  }

  // ---- TCP fanout: N full-content copies over N TCP connections (full-building) ----
  private ModeResult tcpFanout() throws Exception {
    return runTcpFanout(cfg.subscribers(), MODE_TCP, "bench-tcp-sub-",
        "Publisher writes N full-content EBSP ALERT_PUSH copies over N TCP connections "
            + "(reliable, connection-oriented; TLS excluded from this transport-level bench).");
  }

  // ---- Same-scope TCP fanout: full-content copies ONLY to inScope subscribers ----
  private ModeResult tcpScopedFanout() throws Exception {
    int n = cfg.subscribers(), m = cfg.messages();
    int inScope = inScopeCount(cfg);
    int outOfScope = n - inScope;
    String note = String.format(Locale.ROOT,
        "Same-scope TCP unicast baseline (targetRatio=%.2f, inScope=%d/%d, outOfScope=%d/%d): "
            + "publisher writes full-content EBSP ALERT_PUSH ONLY to the %d in-scope %s "
            + "(exact %d deliveries matching %s; reliable, connection-oriented; "
            + "TLS excluded from this transport-level bench).",
        cfg.targetRatio(), inScope, n, outOfScope, n, inScope,
        inScope == 1 ? "subscriber" : "subscribers",
        (long) inScope * m, MODE_MCAST_PULL);
    return runTcpFanout(inScope, MODE_TCP_SCOPED, "bench-tcp-scoped-sub-", note);
  }

  private ModeResult runTcpFanout(int recipients, String modeName, String threadPrefix,
                                  String note) throws Exception {
    int m = cfg.messages();
    long[] sendNanos = new long[m + 1];
    long[][] recvNanos = new long[recipients][m + 1];
    long[] recvBytes = new long[recipients];
    int[] recvCount = new int[recipients];
    long publisherBytes = 0;
    long wall;
    try (ServerSocket ss = new ServerSocket()) {
      ss.setReuseAddress(true);
      ss.bind(new InetSocketAddress("127.0.0.1", 0), recipients + 1);
      int port = ss.getLocalPort();
      CountDownLatch connected = new CountDownLatch(recipients);
      CountDownLatch done = new CountDownLatch(recipients);
      for (int i = 0; i < recipients; i++) {
        final int idx = i;
        Thread t = new Thread(() -> {
          try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress("127.0.0.1", port), 5000);
            s.setTcpNoDelay(true);
            s.setSoTimeout(30_000);
            connected.countDown();
            CountingInputStream in = new CountingInputStream(s.getInputStream());
            for (int k = 0; k < m; k++) {
              Envelope e = codec.readFrame(in);
              int seq = e.payload().path("seq").asInt(-1);
              if (seq >= 1 && seq <= m && recvNanos[idx][seq] == 0) {
                recvNanos[idx][seq] = System.nanoTime();
                recvCount[idx]++;
              }
            }
            recvBytes[idx] = in.count;
          } catch (Exception ignore) {
            // delivery shortfall shows up in receivedCopies
          } finally {
            done.countDown();
          }
        }, threadPrefix + i);
        t.setDaemon(true);
        t.start();
      }
      List<Socket> accepted = new ArrayList<>(recipients);
      for (int i = 0; i < recipients; i++) accepted.add(ss.accept());
      if (!connected.await(10, TimeUnit.SECONDS)) throw new IOException("TCP subscribers did not connect");
      List<OutputStream> outs = new ArrayList<>(recipients);
      for (Socket s : accepted) { s.setTcpNoDelay(true); outs.add(s.getOutputStream()); }

      String baseBody = "";
      int baseLen = codec.encode(pushEnvelope(1, baseBody)).length;
      String padding = "x".repeat(Math.max(0, cfg.payloadBytes() - baseLen));
      long t0 = System.nanoTime();
      for (int seq = 1; seq <= m; seq++) {
        byte[] frame = codec.encode(pushEnvelope(seq, padding));
        sendNanos[seq] = System.nanoTime();
        for (OutputStream out : outs) { out.write(frame); out.flush(); }
        publisherBytes += (long) frame.length * recipients;
      }
      wall = (System.nanoTime() - t0) / 1_000_000;
      boolean finished = done.await(30, TimeUnit.SECONDS);
      for (Socket s : accepted) { try { s.close(); } catch (IOException ignore) { } }
      if (!finished) throw new IOException("TCP fanout did not complete within 30s");
    }
    long copies = 0, bytes = 0;
    for (int i = 0; i < recipients; i++) { copies += recvCount[i]; bytes += recvBytes[i]; }
    long[] stats = latencyStats(sendNanos, recvNanos, recipients, m);
    return new ModeResult(modeName, (long) recipients * m, publisherBytes, copies, bytes,
        stats[0], stats[1], stats[2], stats[3], wall, note);
  }

  private Envelope pushEnvelope(int seq, String body) {
    ObjectNode payload = mapper.createObjectNode();
    payload.put("alertId", "bench-alert");
    payload.put("revision", seq);
    payload.put("seq", seq);
    payload.put("body", body);
    return new Envelope(Protocol.VERSION, MessageType.ALERT_PUSH.name(), UUID.randomUUID().toString(),
        null, Instant.now().toString(), payload);
  }

  // ---- Real multicast: ONE hint datagram per message on the source link ----
  private ModeResult multicast() throws Exception {
    int n = cfg.subscribers(), m = cfg.messages();
    long[] sendNanos = new long[m + 1];
    long[][] recvNanos = new long[n][m + 1];
    LabDatagramCodec hintCodec = new LabDatagramCodec(mapper);
    AlertHint[] hints = new AlertHint[m + 1];
    int[] hintByteLengths = new int[m + 1];
    for (int seq = 1; seq <= m; seq++) {
      hints[seq] = new AlertHint("bench-alert", seq, LabDefaults.SERVER_ID);
      hintByteLengths[seq] = hintCodec.encode(hints[seq]).length;
    }
    AtomicInteger[] uniqueReceived = new AtomicInteger[n];
    AtomicLong[] uniqueBytes = new AtomicLong[n];
    for (int i = 0; i < n; i++) {
      uniqueReceived[i] = new AtomicInteger();
      uniqueBytes[i] = new AtomicLong();
    }
    List<MulticastHintSubscriber> subs = new ArrayList<>(n);
    MulticastHintPublisher pub = new MulticastHintPublisher(cfg.mcast());
    try {
      for (int i = 0; i < n; i++) {
        final int idx = i;
        subs.add(new MulticastHintSubscriber(cfg.mcast(), hint -> {
          if (!"bench-alert".equals(hint.alertId()) || !LabDefaults.SERVER_ID.equals(hint.serverId())) {
            return;
          }
          int seq = (int) hint.revision();
          if (seq >= 1 && seq <= m && recvNanos[idx][seq] == 0) {
            recvNanos[idx][seq] = System.nanoTime();
            uniqueReceived[idx].incrementAndGet();
            uniqueBytes[idx].addAndGet(hintByteLengths[seq]);
          }
        }));
      }
      Thread.sleep(150); // let IGMP joins settle before the first datagram
      long t0 = System.nanoTime();
      for (int seq = 1; seq <= m; seq++) {
        sendNanos[seq] = System.nanoTime();
        pub.publish(hints[seq]);
      }
      long wall = (System.nanoTime() - t0) / 1_000_000;
      awaitHints(() -> {
        for (int i = 0; i < n; i++) {
          if (uniqueReceived[i].get() < m) return false;
        }
        return true;
      }, 15_000);
      long copies = 0, bytes = 0;
      for (int i = 0; i < n; i++) {
        copies += uniqueReceived[i].get();
        bytes += uniqueBytes[i].get();
      }
      long[] stats = latencyStats(sendNanos, recvNanos, n, m);
      return new ModeResult(MODE_MCAST, pub.packetsSent(), pub.bytesSent(), copies, bytes,
          stats[0], stats[1], stats[2], stats[3], wall,
          "Real MulticastSocket " + cfg.mcast().group() + ":" + cfg.mcast().port()
              + " ttl=" + cfg.mcast().ttl() + " iface=" + (cfg.mcast().interfaceName() == null ? "default" : cfg.mcast().interfaceName())
              + ": 1 copy on the source link; replication in network/kernel (Bài 8, Hình 8.1). "
              + "Advisory ALERT_HINT only — authoritative content still fetched over TLS per subscriber (not counted here).");
    } finally {
      for (MulticastHintSubscriber s : subs) s.close();
      pub.close();
    }
  }

  // ---- Unicast UDP fallback: N hint copies, connectionless ----
  private ModeResult unicastFallback(MulticastSupport.ProbeResult probe) throws Exception {
    int n = cfg.subscribers(), m = cfg.messages();
    long[] sendNanos = new long[m + 1];
    long[][] recvNanos = new long[n][m + 1];
    List<UnicastHintSubscriber> subs = new ArrayList<>(n);
    UnicastHintPublisher pub = new UnicastHintPublisher();
    try {
      for (int i = 0; i < n; i++) {
        final int idx = i;
        UnicastHintSubscriber s = new UnicastHintSubscriber(hint -> {
          int seq = (int) hint.revision();
          if (seq >= 1 && seq <= m && recvNanos[idx][seq] == 0) recvNanos[idx][seq] = System.nanoTime();
        });
        subs.add(s);
        pub.addTarget(s.unicastEndpoint());
      }
      long t0 = System.nanoTime();
      for (int seq = 1; seq <= m; seq++) {
        sendNanos[seq] = System.nanoTime();
        pub.publish(new AlertHint("bench-alert", seq, LabDefaults.SERVER_ID));
      }
      long wall = (System.nanoTime() - t0) / 1_000_000;
      awaitHints(() -> { for (UnicastHintSubscriber s : subs) if (s.hintsReceived() < m) return false; return true; }, 15_000);
      long copies = 0, bytes = 0;
      for (UnicastHintSubscriber s : subs) { copies += s.hintsReceived(); bytes += s.bytesReceived(); }
      long[] stats = latencyStats(sendNanos, recvNanos, n, m);
      return new ModeResult(MODE_UNICAST, pub.packetsSent(), pub.bytesSent(), copies, bytes,
          stats[0], stats[1], stats[2], stats[3], wall,
          "Unicast UDP fallback — the mode FallbackHintBus uses when the multicast probe fails "
              + "(here also run for comparison; probe said: " + probe.detail() + "). N copies on the "
              + "source link like TCP fanout, but connectionless — no handshake/retransmission overhead.");
    } finally {
      for (UnicastHintSubscriber s : subs) s.close();
      pub.close();
    }
  }

  // ---- Honest end-to-end: Ed25519-signed scoped multicast hint + pinned TLS SYNC pull ----
  private ModeResult multicastHintPlusTlsSync(MulticastSupport.ProbeResult probe) throws Exception {
    int n = cfg.subscribers(), m = cfg.messages();
    int inScopeCount = inScopeCount(cfg);
    int outOfScopeCount = n - inScopeCount;
    boolean scoped = cfg.targetRatio() < 1.0;
    Integer targetFloor = scoped ? 5 : null;
    String targetZone = scoped ? "F05-A" : null;

    String issuedAt = Instant.now().toString();
    int baseSyncLen = estimateSyncResultLength("bench-sync-" + m, m, issuedAt);
    String padding = "x".repeat(Math.max(0, cfg.payloadBytes() - baseSyncLen));
    AlertDirectory directory = new AlertDirectory();
    for (int seq = 1; seq <= m; seq++) {
      directory.put(new AlertContent("bench-sync-" + seq, seq, "Bench alert " + seq,
          padding, "HIGH", issuedAt));
    }

    long[] sendNanos = new long[m + 1];
    long[][] recvNanos = new long[n][m + 1];
    AtomicLong[] perSubFetches = new AtomicLong[n];
    for (int i = 0; i < n; i++) perSubFetches[i] = new AtomicLong();
    AtomicLong outOfScopeIgnored = new AtomicLong();
    AtomicLong outOfScopeTlsFetches = new AtomicLong();
    AtomicLong lastDeliveryNanos = new AtomicLong();
    CountDownLatch deliveriesRemaining = new CountDownLatch(inScopeCount * m);

    HintSigner signer = new HintSigner();
    PublicKey hintPubKey = HintSigner.decodePublicKey(signer.publicKeyBase64());

    Path tempCertDir = Files.createTempDirectory("aegis-bench-tls-");
    long wall;
    long hintPacketsSent;
    long hintBytesSent;
    long totalHintBytesRecv = 0;
    long syncReqs;
    long syncResults;
    long syncReqBytes;
    long syncRespBytes;
    String hintTransport;

    try {
      LabKeytool.LabKeystores ks = LabKeytool.generate(tempCertDir, LabDefaults.SERVER_ID);
      SSLContext serverCtx = LabTlsContexts.server(ks.serverKeystore(), ks.password());
      SSLContext clientCtx = LabTlsContexts.client(ks.trustKeystore(), ks.password());

      try (LabTlsServer tlsServer = new LabTlsServer(serverCtx, LabDefaults.SERVER_ID, directory)) {
        int tlsPort = tlsServer.start(0);
        List<LabTlsClient> tlsClients = new ArrayList<>(n);
        List<BlockingQueue<AlertHint>> queues = new ArrayList<>(n);
        List<Thread> workers = new ArrayList<>(n);
        List<HintSubscriber> hintSubs = new ArrayList<>(n);
        HintPublisher pub = null;
        final AlertHint poison = new AlertHint("__stop__", 1, "__stop__");

        try {
          for (int i = 0; i < n; i++) {
            tlsClients.add(LabTlsClient.connect("127.0.0.1", tlsPort, clientCtx));
            queues.add(new LinkedBlockingQueue<>());
          }

          HintListener[] listeners = new HintListener[n];
          for (int i = 0; i < n; i++) {
            final int idx = i;
            final boolean isInScope = i < inScopeCount;
            final int myFloor = scoped
                ? (isInScope ? 5 : 6 + ((i - inScopeCount) % 10))
                : 5 + (i % 10);
            final String myZone = scoped
                ? (isInScope ? "F05-A" : String.format(Locale.ROOT, "F%02d-B", myFloor))
                : String.format(Locale.ROOT, "F%02d-A", myFloor);
            final LabTlsClient tlsClient = tlsClients.get(idx);
            final BlockingQueue<AlertHint> q = queues.get(idx);

            Thread worker = new Thread(() -> {
              while (true) {
                AlertHint h;
                try {
                  h = q.take();
                } catch (InterruptedException ex) {
                  Thread.currentThread().interrupt();
                  return;
                }
                if (h == poison) return;
                int seq = (int) h.revision();
                if (seq < 1 || seq > m || recvNanos[idx][seq] != 0) continue;
                try {
                  var fetched = tlsClient.fetchAlert(h.alertId());
                  if (fetched.isPresent()) {
                    long now = System.nanoTime();
                    recvNanos[idx][seq] = now;
                    lastDeliveryNanos.accumulateAndGet(now, Math::max);
                    perSubFetches[idx].incrementAndGet();
                    if (!isInScope) outOfScopeTlsFetches.incrementAndGet();
                    deliveriesRemaining.countDown();
                  }
                } catch (Exception ignore) {
                  // shortfall shows up in receivedCopies
                }
              }
            }, "bench-tls-pull-" + i);
            worker.setDaemon(true);
            worker.start();
            workers.add(worker);

            listeners[i] = hint -> {
              if (!HintSigner.verify(hint, hintPubKey, System.currentTimeMillis())) return;
              if (!hint.matchesScope(myFloor, myZone)) {
                outOfScopeIgnored.incrementAndGet();
                return;
              }
              q.offer(hint);
            };
          }

          if (probe.available()) {
            pub = new MulticastHintPublisher(cfg.mcast());
            hintTransport = "MULTICAST";
            for (int i = 0; i < n; i++) {
              hintSubs.add(new MulticastHintSubscriber(cfg.mcast(), listeners[i]));
            }
            Thread.sleep(150); // let IGMP joins settle before the first datagram
          } else {
            UnicastHintPublisher up = new UnicastHintPublisher();
            pub = up;
            hintTransport = "UNICAST_FALLBACK";
            for (int i = 0; i < n; i++) {
              UnicastHintSubscriber us = new UnicastHintSubscriber(listeners[i]);
              hintSubs.add(us);
              up.addTarget(us.unicastEndpoint());
            }
          }

          long t0 = System.nanoTime();
          for (int seq = 1; seq <= m; seq++) {
            AlertHint signedHint = signer.sign("bench-sync-" + seq, seq, LabDefaults.SERVER_ID,
                System.currentTimeMillis(), targetFloor, targetZone);
            sendNanos[seq] = System.nanoTime();
            pub.publish(signedHint);
          }
          boolean allDelivered = deliveriesRemaining.await(30, TimeUnit.SECONDS);
          long endNanos = allDelivered ? System.nanoTime() : Math.max(t0, lastDeliveryNanos.get());
          wall = (endNanos - t0) / 1_000_000;

          // Let out-of-scope subscribers finish receiving remaining UDP hints so receive counters are accurate
          awaitHints(() -> {
            for (HintSubscriber s : hintSubs) if (s.hintsReceived() < m) return false;
            return true;
          }, 2_000);
        } finally {
          for (HintSubscriber s : hintSubs) s.close();
          if (pub != null) pub.close();
          for (BlockingQueue<AlertHint> q : queues) q.offer(poison);
          for (Thread w : workers) {
            try { w.join(3000); } catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
          }
          for (LabTlsClient c : tlsClients) {
            try { c.close(); } catch (IOException ignore) { }
          }
        }

        hintPacketsSent = pub.packetsSent();
        hintBytesSent = pub.bytesSent();
        for (HintSubscriber s : hintSubs) totalHintBytesRecv += s.bytesReceived();
        syncReqs = tlsServer.syncRequests();
        syncResults = tlsServer.syncResults();
        syncReqBytes = tlsServer.syncRequestBytes();
        syncRespBytes = tlsServer.syncResultBytes();
      }
    } finally {
      deleteRecursive(tempCertDir);
    }

    long totalDeliveries = 0;
    for (AtomicLong c : perSubFetches) totalDeliveries += c.get();
    long totalPubPackets = hintPacketsSent + syncReqs + syncResults;
    long totalPubBytes = hintBytesSent + syncReqBytes + syncRespBytes;
    long totalRecvBytes = totalHintBytesRecv + syncRespBytes;
    long[] stats = latencyStats(sendNanos, recvNanos, n, m);

    String note = String.format(Locale.ROOT,
        "End-to-end Ed25519-signed scoped hint + pinned TLS SYNC (targetRatio=%.2f, inScope=%d/%d, "
            + "outOfScope=%d/%d, hintTransport=%s): hintsSent=%d (%d B), tlsSyncRequests=%d (%d B), "
            + "tlsSyncResults=%d (%d B), outOfScopeHintsIgnored=%d, outOfScopeTlsFetches=%d, "
            + "fullContentDeliveries=%d. Publisher totals count ALL server-link application frames "
            + "(hints + TLS SYNC_REQUEST + TLS SYNC_RESULT; excludes TLS handshake/record framing).",
        cfg.targetRatio(), inScopeCount, n, outOfScopeCount, n, hintTransport,
        hintPacketsSent, hintBytesSent, syncReqs, syncReqBytes, syncResults, syncRespBytes,
        outOfScopeIgnored.get(), outOfScopeTlsFetches.get(), totalDeliveries);

    return new ModeResult(MODE_MCAST_PULL, totalPubPackets, totalPubBytes,
        totalDeliveries, totalRecvBytes, stats[0], stats[1], stats[2], stats[3], wall, note);
  }

  private int estimateSyncResultLength(String alertId, long revision, String issuedAt) throws Exception {
    ObjectNode alert = mapper.createObjectNode();
    alert.put("alertId", alertId);
    alert.put("revision", revision);
    alert.put("title", "Bench alert " + revision);
    alert.put("body", "");
    alert.put("priority", "HIGH");
    alert.put("issuedAt", issuedAt);
    ObjectNode payload = mapper.createObjectNode();
    payload.put("alertId", alertId);
    payload.put("found", true);
    payload.set("alert", alert);
    Envelope env = new Envelope(Protocol.VERSION, MessageType.SYNC_RESULT.name(),
        UUID.randomUUID().toString(), UUID.randomUUID().toString(), issuedAt, payload);
    return codec.encode(env).length;
  }

  private static void deleteRecursive(Path dir) {
    if (dir == null || !Files.exists(dir)) return;
    try (Stream<Path> walk = Files.walk(dir)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> {
        try { Files.deleteIfExists(p); } catch (IOException ignore) { }
      });
    } catch (IOException ignore) { }
  }

  // ---- helpers ----
  private interface BoolSupplier { boolean get(); }

  private static void awaitHints(BoolSupplier cond, long timeoutMs) throws InterruptedException {
    long deadline = System.currentTimeMillis() + timeoutMs;
    while (!cond.get() && System.currentTimeMillis() < deadline) Thread.sleep(20);
  }

  private static long[] latencyStats(long[] sendNanos, long[][] recvNanos, int n, int m) {
    long[] samples = new long[n * m];
    int count = 0;
    for (int i = 0; i < n; i++)
      for (int seq = 1; seq <= m; seq++)
        if (recvNanos[i][seq] != 0 && sendNanos[seq] != 0)
          samples[count++] = recvNanos[i][seq] - sendNanos[seq];
    if (count == 0) return new long[]{0, 0, 0, 0};
    long[] s = Arrays.copyOf(samples, count);
    Arrays.sort(s);
    long sum = 0;
    for (long v : s) sum += v;
    return new long[]{sum / count, percentile(s, 50), percentile(s, 95), s[count - 1]};
  }

  private static long percentile(long[] sorted, int p) {
    int idx = (int) Math.ceil(p / 100.0 * sorted.length) - 1;
    return sorted[Math.max(0, Math.min(idx, sorted.length - 1))];
  }

  private static String environment() {
    String host;
    try { host = InetAddress.getLocalHost().getHostName(); } catch (IOException ex) { host = "unknown"; }
    return System.getProperty("os.name") + " " + System.getProperty("os.version")
        + " (" + System.getProperty("os.arch") + "), Java " + System.getProperty("java.version")
        + ", host " + host;
  }

  private static final class CountingInputStream extends FilterInputStream {
    long count;
    CountingInputStream(InputStream in) { super(in); }
    @Override public int read() throws IOException {
      int r = super.read();
      if (r >= 0) count++;
      return r;
    }
    @Override public int read(byte[] b, int off, int len) throws IOException {
      int r = super.read(b, off, len);
      if (r > 0) count += r;
      return r;
    }
  }
}
