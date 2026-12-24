package aegis.server;

import aegis.core.DeviceLocation;
import aegis.core.RetryPolicy;
import aegis.persistence.AlertRepo;
import aegis.persistence.AuditRepo;
import aegis.persistence.Db;
import aegis.persistence.Delivery;
import aegis.persistence.DeliveryRepo;
import aegis.persistence.DeliveryState;
import aegis.persistence.MigrationRunner;
import aegis.persistence.RecoveryScanner;
import aegis.persistence.TransactionalPublisher;
import aegis.persistence.UserRepo;
import aegis.protocol.Envelope;
import aegis.protocol.FrameCodecImpl;
import aegis.protocol.Priority;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.DataInputStream;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.random.RandomGenerator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Engine-level tests on real SQLite + loopback socket sessions (no TLS):
 * publish -> dispatch -> ACK stops retries -> silent device retries 3x then
 * FAILED, idempotent enqueue, superseded revisions, offline resume, recovery.
 */
class FanoutEngineTest {

  /** Zero jitter so retry windows are exactly 150/300/450ms in tests. */
  private static final RandomGenerator ZERO_JITTER = new RandomGenerator() {
    @Override public int nextInt() { return 0; }
    @Override public long nextLong() { return 0; }
    @Override public long nextLong(long bound) { return 0; }
    @Override public int nextInt(int bound) { return 0; }
  };

  @TempDir
  Path tmp;

  private Db db;
  private AlertRepo alerts;
  private DeliveryRepo deliveries;
  private ServerStore store;
  private SessionRegistry sessions;
  private MetricsRegistry metrics;
  private ScheduledExecutorService timers;
  private java.util.concurrent.ExecutorService io;
  private FanoutEngine engine;
  private TransactionalPublisher publisher;
  private String adminId;
  private final List<String> failedDevices = new ArrayList<>();
  private final List<String> pushedDevices = new ArrayList<>();
  private final List<String> userAckDevices = new ArrayList<>();
  private final List<TestSupport.SocketPair> pairs = new ArrayList<>();

  @BeforeEach
  void setup() throws Exception {
    db = new Db(tmp.resolve("engine.db"));
    new MigrationRunner(db).migrate();
    Clock clock = Clock.systemUTC();
    alerts = new AlertRepo(db, clock);
    deliveries = new DeliveryRepo(db, clock);
    store = new ServerStore(db, clock, alerts, deliveries);
    store.seedWorld("AEGIS-BLD-A", 1, new Argon2idHasher(1, 4096, 1));
    adminId = new UserRepo(db).findByUsername("admin").orElseThrow().id();
    sessions = new SessionRegistry();
    metrics = new MetricsRegistry();
    timers = Executors.newScheduledThreadPool(2);
    io = Executors.newVirtualThreadPerTaskExecutor();
    engine = newEngine();
    engine.start(io);
    publisher = new TransactionalPublisher(db, clock, engine);
  }

  private FanoutEngine newEngine() {
    StatusNotifier recorder = new StatusNotifier() {
      @Override public void pushWritten(String deviceId) { pushedDevices.add(deviceId); }
      @Override public void ackReceived(String deviceId) { }
      @Override public void ackUser(String deviceId) { userAckDevices.add(deviceId); }
      @Override public void deliveryFailed(String deviceId) { failedDevices.add(deviceId); }
      @Override public void alertsChanged() { }
      @Override public void connectivityChanged() { }
    };
    return new FanoutEngine(alerts, deliveries, sessions,
        new RetryPolicy(3, 150, ZERO_JITTER), timers, Clock.systemUTC(), metrics,
        new AuditService(new AuditRepo(db)), recorder);
  }

  @AfterEach
  void teardown() {
    engine.shutdown();
    sessions.closeAll();
    for (TestSupport.SocketPair p : pairs) p.close();
    io.shutdown();
    try {
      io.awaitTermination(2, java.util.concurrent.TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
    timers.shutdownNow();
  }

  private record Dev(String deviceId, ClientSession session, Socket peer) {}

  private Dev connectDevice(String code) throws Exception {
    var device = new aegis.persistence.DeviceRepo(db).findByCode(code).orElseThrow();
    ServerStore.DeviceInfo info = store.deviceInfo(device.id()).orElseThrow();
    TestSupport.SocketPair pair = TestSupport.socketPair();
    pairs.add(pair);
    ClientSession session = new ClientSession(Json.uuid(), pair.sessionSide(), new FrameCodecImpl(),
        256, Clock.systemUTC(), io, sessions::unregister, ClientSession::close);
    sessions.register(session);
    session.bindDevice(device.id(),
        new DeviceLocation(device.id(), info.buildingId(), info.floorId(), info.zoneCode()),
        info.floorNumber(), info.zoneCode());
    sessions.deviceOnline(session);
    return new Dev(device.id(), session, pair.peerSide());
  }

  private TransactionalPublisher.Result publish(String requestId, List<String> deviceIds)
      throws Exception {
    return publisher.publish(new TransactionalPublisher.Request(requestId, "AEGIS-BLD-A", adminId,
        "FIRE", Priority.CRITICAL, "SIMULATION — Fire Drill", "Training only.", "{}", null, deviceIds));
  }

  private static Envelope readFrame(Socket peer, int timeoutMs) throws Exception {
    peer.setSoTimeout(timeoutMs);
    try {
      return new FrameCodecImpl().readFrame(new DataInputStream(peer.getInputStream()));
    } catch (SocketTimeoutException e) {
      return null;
    }
  }

  /** SQLException-safe state probe for polling awaits. */
  private boolean stateIs(String deliveryId, DeliveryState expected) {
    try {
      return deliveries.findById(deliveryId).map(d -> d.state() == expected).orElse(false);
    } catch (Exception e) {
      return false;
    }
  }

  private boolean stateActive(String deliveryId) {
    try {
      return deliveries.findById(deliveryId).map(d -> d.state().isActive()).orElse(false);
    } catch (Exception e) {
      return false;
    }
  }

  @Test
  void publishDispatchesPushAndMarksSent() throws Exception {
    Dev dev = connectDevice("DEV-A-F01-A-01");
    var result = publish("req-push-1", List.of(dev.deviceId()));
    Envelope push = readFrame(dev.peer(), 3000);
    assertNotNull(push, "device must receive ALERT_PUSH");
    assertEquals("ALERT_PUSH", push.type());
    assertEquals(result.alert().id(), push.payload().get("alertId").asText());
    assertEquals(1, push.payload().get("revision").asInt());
    assertEquals(result.deliveries().get(0).id(), push.payload().get("deliveryId").asText());
    assertEquals("CRITICAL", push.payload().get("priority").asText());
    Delivery d0 = result.deliveries().get(0);
    // the frame hits the socket before the dispatcher commits SENT: poll briefly
    TestSupport.until("delivery marked SENT", () -> stateIs(d0.id(), DeliveryState.SENT), 3000);
    Delivery d = deliveries.findById(d0.id()).orElseThrow();
    assertEquals(DeliveryState.SENT, d.state());
    assertEquals(1, d.attemptCount());
    assertTrue(pushedDevices.contains(dev.deviceId()));
  }

  @Test
  void ackReceivedStopsRetryCycle() throws Exception {
    Dev dev = connectDevice("DEV-A-F01-A-01");
    var result = publish("req-ack-1", List.of(dev.deviceId()));
    Delivery d0 = result.deliveries().get(0);
    assertNotNull(readFrame(dev.peer(), 3000));
    deliveries.recordAck(dev.deviceId(), d0.alertId(), 1, d0.id(), aegis.persistence.AckKind.RECEIVED, null);
    engine.onAck(d0.alertId(), d0.id(), dev.deviceId(), aegis.persistence.AckKind.RECEIVED,
        java.time.Instant.now());
    assertEquals(DeliveryState.RECEIVED, deliveries.findById(d0.id()).orElseThrow().state());
    // well past the 150ms + 300ms retry windows: nothing more may arrive
    assertNull(readFrame(dev.peer(), 900), "acked delivery must not be retried");
    assertEquals(1, deliveries.findById(d0.id()).orElseThrow().attemptCount());
  }

  @Test
  void userAckIsReportedSeparatelyFromReceipt() throws Exception {
    Dev dev = connectDevice("DEV-A-F01-B-01");
    var result = publish("req-user-ack-1", List.of(dev.deviceId()));
    Delivery d0 = result.deliveries().get(0);
    assertNotNull(readFrame(dev.peer(), 3000));
    deliveries.recordAck(dev.deviceId(), d0.alertId(), 1, d0.id(),
        aegis.persistence.AckKind.RECEIVED, null);
    engine.onAck(d0.alertId(), d0.id(), dev.deviceId(), aegis.persistence.AckKind.RECEIVED,
        java.time.Instant.now());
    assertTrue(userAckDevices.isEmpty(), "receipt ACK must not advance the human-ACK counter");
    deliveries.recordAck(dev.deviceId(), d0.alertId(), 1, d0.id(),
        aegis.persistence.AckKind.USER, adminId);
    engine.onAck(d0.alertId(), d0.id(), dev.deviceId(), aegis.persistence.AckKind.USER,
        java.time.Instant.now());
    assertTrue(userAckDevices.contains(dev.deviceId()),
        "ACK_USER must be visible on the status feed");
  }

  @Test
  void silentDeviceGetsThreeRetriesThenFailed() throws Exception {
    Dev dev = connectDevice("DEV-A-F01-B-01");
    var result = publish("req-retry-1", List.of(dev.deviceId()));
    Delivery d0 = result.deliveries().get(0);
    List<String> messageIds = new ArrayList<>();
    Envelope first = readFrame(dev.peer(), 3000);
    assertNotNull(first);
    messageIds.add(first.messageId());
    for (int i = 0; i < 3; i++) {
      Envelope retry = readFrame(dev.peer(), 4000);
      assertNotNull(retry, "retry " + (i + 1) + " must arrive");
      assertEquals("ALERT_PUSH", retry.type());
      messageIds.add(retry.messageId());
    }
    assertEquals(4, messageIds.stream().distinct().count(), "each attempt uses a fresh messageId");
    TestSupport.until("delivery FAILED after max retries",
        () -> stateIs(d0.id(), DeliveryState.FAILED), 6000);
    Delivery failed = deliveries.findById(d0.id()).orElseThrow();
    assertEquals(4, failed.attemptCount(), "initial send + 3 retries");
    assertTrue(metrics.retryCount() >= 3);
    assertTrue(failedDevices.contains(dev.deviceId()));
    // no further pushes after FAILED
    assertNull(readFrame(dev.peer(), 700));
  }

  @Test
  void doubleEnqueueBeforeDispatchDeliversOnce() throws Exception {
    // engine NOT started yet: enqueue twice, then start -> exactly one push
    FanoutEngine idle = newEngine();
    TransactionalPublisher pub = new TransactionalPublisher(db, idle);
    Dev dev = connectDevice("DEV-A-F01-C-01");
    var result = pub.publish(new TransactionalPublisher.Request("req-dup-1", "AEGIS-BLD-A", adminId,
        "FIRE", Priority.CRITICAL, "t", "b", "{}", null, List.of(dev.deviceId())));
    idle.enqueue(result.deliveries()); // duplicate enqueue (e.g. recovery race)
    idle.start(io);
    assertNotNull(readFrame(dev.peer(), 3000));
    // ack so retries cannot masquerade as duplicates
    Delivery d0 = result.deliveries().get(0);
    deliveries.recordAck(dev.deviceId(), d0.alertId(), 1, d0.id(), aegis.persistence.AckKind.RECEIVED, null);
    idle.onAck(d0.alertId(), d0.id(), dev.deviceId(), aegis.persistence.AckKind.RECEIVED,
        java.time.Instant.now());
    assertNull(readFrame(dev.peer(), 600), "duplicate enqueue must not produce a second push");
    idle.shutdown();
  }

  @Test
  void supersededRevisionCancelsStaleDelivery() throws Exception {
    Dev dev = connectDevice("DEV-A-F01-D-01");
    var result = publish("req-sup-1", List.of(dev.deviceId()));
    Delivery d0 = result.deliveries().get(0);
    assertNotNull(readFrame(dev.peer(), 3000)); // rev1 sent, retry window 150ms
    alerts.addRevision(result.alert().id(), 2, "updated", "new body", "{}", adminId);
    alerts.setCurrentRevision(result.alert().id(), 2);
    TestSupport.until("stale rev1 delivery cancelled",
        () -> stateIs(d0.id(), DeliveryState.CANCELLED), 4000);
    Delivery cancelled = deliveries.findById(d0.id()).orElseThrow();
    assertTrue(cancelled.attemptCount() >= 1 && cancelled.attemptCount() <= 3,
        "stale delivery must be cancelled before exhausting retries, attempts=" + cancelled.attemptCount());
    // Drain any rev1 retries that entered the TCP buffer before setCurrentRevision(2) committed
    // (e.g. when SQLite synchronous=FULL fsyncs exceed the 150ms retry window on CI disks).
    int preCancelRetries = cancelled.attemptCount() - 1;
    int drained = 0;
    Envelope stale;
    while (drained < preCancelRetries && (stale = readFrame(dev.peer(), 50)) != null) {
      assertEquals("ALERT_PUSH", stale.type());
      assertEquals(1, stale.payload().get("revision").asInt());
      drained++;
    }
    assertNull(readFrame(dev.peer(), 500),
        "superseded revision must not be retried after cancellation");
  }

  @Test
  void offlineDeviceSchedulesRetryAndResumesOnReconnect() throws Exception {
    var device = new aegis.persistence.DeviceRepo(db).findByCode("DEV-A-F02-A-01").orElseThrow();
    var result = publish("req-off-1", List.of(device.id()));
    Delivery d0 = result.deliveries().get(0);
    TestSupport.until("offline delivery RETRY_SCHEDULED",
        () -> stateIs(d0.id(), DeliveryState.RETRY_SCHEDULED), 3000);
    Dev dev = connectDevice("DEV-A-F02-A-01");
    engine.resumeDevice(dev.deviceId());
    Envelope push = readFrame(dev.peer(), 3000);
    assertNotNull(push, "reconnected device must receive the pending alert");
    assertEquals(d0.alertId(), push.payload().get("alertId").asText());
  }

  /** One enqueue batch spanning two alerts: the per-batch alert/revision cache must not mix them up. */
  @Test
  void mixedAlertBatchPushesEachDeliveryWithItsOwnAlert() throws Exception {
    engine.shutdown(); // deliveries stay PENDING until the batch below is enqueued
    var repo = new aegis.persistence.DeviceRepo(db);
    List<String> ids = List.of(repo.findByCode("DEV-A-F01-A-01").orElseThrow().id(),
        repo.findByCode("DEV-A-F01-B-01").orElseThrow().id());
    List<Delivery> batch = new ArrayList<>(publish("req-mix-a", ids).deliveries());
    batch.addAll(publish("req-mix-b", ids).deliveries());
    FanoutEngine reborn = newEngine();
    reborn.start(io);
    Dev d1 = connectDevice("DEV-A-F01-A-01");
    Dev d2 = connectDevice("DEV-A-F01-B-01");
    reborn.recoverEnqueue(batch);
    java.util.Set<String> expected = new java.util.HashSet<>();
    for (Delivery d : batch) expected.add(d.alertId() + "/" + d.id());
    java.util.Set<String> got = new java.util.HashSet<>();
    for (Dev dev : List.of(d1, d2)) {
      for (int i = 0; i < 2; i++) {
        Envelope push = readFrame(dev.peer(), 3000);
        assertNotNull(push, "each device gets both alerts");
        got.add(push.payload().get("alertId").asText() + "/" + push.payload().get("deliveryId").asText());
      }
    }
    assertEquals(expected, got);
    reborn.shutdown();
  }

  @Test
  void recoveryScannerRebuildsEngineAfterCrash() throws Exception {
    var device = new aegis.persistence.DeviceRepo(db).findByCode("DEV-A-F02-B-01").orElseThrow();
    var result = publish("req-rec-1", List.of(device.id()));
    Delivery d0 = result.deliveries().get(0);
    // park in RETRY_SCHEDULED (not FAILED): recovery redelivers scheduler-owned
    // deliveries that still have retry budget left (S-10)
    TestSupport.until("delivery scheduled while offline",
        () -> stateIs(d0.id(), DeliveryState.RETRY_SCHEDULED), 3000);
    engine.shutdown(); // simulate crash: in-memory queue lost
    FanoutEngine reborn = newEngine();
    int recovered = new RecoveryScanner(db).recover(reborn::recoverEnqueue);
    assertTrue(recovered >= 1);
    reborn.start(io);
    Dev dev = connectDevice("DEV-A-F02-B-01");
    reborn.resumeDevice(dev.deviceId());
    Envelope push = readFrame(dev.peer(), 3000);
    assertNotNull(push, "recovered delivery must reach the reconnecting device");
    assertEquals(d0.alertId(), push.payload().get("alertId").asText());
    reborn.shutdown();
  }

  /** S-10: a FAILED delivery recovered after restart must not spend new attempts. */
  @Test
  void recoveredFailedDeliveryGetsNoNewAttempts() throws Exception {
    var device = new aegis.persistence.DeviceRepo(db).findByCode("DEV-A-F02-C-01").orElseThrow();
    var result = publish("req-rec-failed-1", List.of(device.id()));
    Delivery d0 = result.deliveries().get(0);
    TestSupport.until("offline delivery FAILED after the retry budget",
        () -> stateIs(d0.id(), DeliveryState.FAILED), 6000);
    assertEquals(4, deliveries.findById(d0.id()).orElseThrow().attemptCount());
    engine.shutdown(); // crash
    FanoutEngine reborn = newEngine();
    new RecoveryScanner(db).recover(reborn::recoverEnqueue); // spec: FAILED is recovered too
    reborn.start(io);
    Dev dev = connectDevice("DEV-A-F02-C-01");
    reborn.resumeDevice(dev.deviceId());
    assertNull(readFrame(dev.peer(), 700),
        "FAILED delivery must not generate new attempts after recovery");
    assertEquals(4, deliveries.findById(d0.id()).orElseThrow().attemptCount(),
        "recovery must not exceed the retry budget (maxAttempts)");
    reborn.shutdown();
  }
  /** Recovery honours persisted retry deadline until the device explicitly reconnects (P2-E). */
  @Test
  void recoveredRetryWaitsForPersistedDeadline() throws Exception {
    var device = new aegis.persistence.DeviceRepo(db).findByCode("DEV-A-F02-D-01").orElseThrow();
    var result = publish("req-rec-deadline", List.of(device.id()));
    Delivery d0 = result.deliveries().get(0);
    TestSupport.until("offline delivery scheduled",
        () -> stateIs(d0.id(), DeliveryState.RETRY_SCHEDULED), 3000);
    deliveries.updateState(d0.id(), DeliveryState.RETRY_SCHEDULED,
        java.time.Instant.now().plusSeconds(5), d0.attemptCount());
    engine.shutdown();
    FanoutEngine reborn = newEngine();
    Dev dev = connectDevice("DEV-A-F02-D-01");
    new RecoveryScanner(db).recover(reborn::recoverEnqueue);
    reborn.start(io);
    assertNull(readFrame(dev.peer(), 800),
        "recovery must honour next_retry_at instead of dispatching immediately");
    assertEquals(DeliveryState.RETRY_SCHEDULED,
        deliveries.findById(d0.id()).orElseThrow().state());
    // Explicit reconnect (resumeDevice) bypasses the remaining backoff and dispatches now
    reborn.resumeDevice(dev.deviceId());
    Envelope resumed = readFrame(dev.peer(), 1500);
    assertNotNull(resumed, "resumeDevice must immediately dispatch RETRY_SCHEDULED delivery");
    assertEquals(d0.alertId(), resumed.payload().get("alertId").asText());
    reborn.shutdown();
  }

  /** P2-E: trackedByDevice cleans up after ACK/cancel and resumeDevice targets only that device. */
  @Test
  void trackedByDeviceIndexCleansUpOnAckAndCancel() throws Exception {
    var repo = new aegis.persistence.DeviceRepo(db);
    String d1Id = repo.findByCode("DEV-A-F03-A-01").orElseThrow().id();
    String d2Id = repo.findByCode("DEV-A-F03-B-01").orElseThrow().id();
    var res = publish("req-idx-1", List.of(d1Id, d2Id));
    Delivery del1 = res.deliveries().stream().filter(d -> d.deviceId().equals(d1Id)).findFirst().orElseThrow();
    Delivery del2 = res.deliveries().stream().filter(d -> d.deviceId().equals(d2Id)).findFirst().orElseThrow();
    TestSupport.until("both offline deliveries tracked",
        () -> stateIs(del1.id(), DeliveryState.RETRY_SCHEDULED)
            && stateIs(del2.id(), DeliveryState.RETRY_SCHEDULED), 3000);
    assertEquals(2, engine.trackedDeviceCount());

    // Reconnect only d1 -> d1 gets push; ACK cleans d1 from trackedByDevice while d2 stays tracked
    Dev dev1 = connectDevice("DEV-A-F03-A-01");
    engine.resumeDevice(d1Id);
    assertNotNull(readFrame(dev1.peer(), 2000));
    deliveries.recordAck(d1Id, del1.alertId(), 1, del1.id(), aegis.persistence.AckKind.RECEIVED, null);
    engine.onAck(del1.alertId(), del1.id(), 1, d1Id, aegis.persistence.AckKind.RECEIVED, java.time.Instant.now());
    assertEquals(1, engine.trackedDeviceCount());

    // Cancel clears remaining d2 from trackedByDevice
    engine.cancelAlert(res.alert().id());
    assertEquals(0, engine.trackedDeviceCount());
  }

  /** Must-Fix #2 (P2-E): concurrent track vs cancelAlert/onAck never leaks orphan trackedByDevice entries. */
  @Test
  void concurrentTrackAndCancelNeverLeaksTrackedByDevice() throws Exception {
    engine.shutdown(); // keep dispatcher quiet so we directly stress track() vs cancelAlert()/onAck()
    FanoutEngine idle = newEngine();
    var repo = new aegis.persistence.DeviceRepo(db);
    List<String> devIds = List.of(
        repo.findByCode("DEV-A-F04-A-01").orElseThrow().id(),
        repo.findByCode("DEV-A-F04-B-01").orElseThrow().id(),
        repo.findByCode("DEV-A-F04-C-01").orElseThrow().id(),
        repo.findByCode("DEV-A-F04-D-01").orElseThrow().id());
    var pool = Executors.newFixedThreadPool(2);
    try {
      for (int i = 0; i < 40; i++) {
        var pub = new TransactionalPublisher(db, Clock.systemUTC(), batch -> { })
            .publish(new TransactionalPublisher.Request("req-race-idx-" + i, "AEGIS-BLD-A", adminId,
                "FIRE", Priority.CRITICAL, "race " + i, "body", "{}", null, devIds));
        var startLatch = new java.util.concurrent.CountDownLatch(1);
        var f1 = pool.submit(() -> {
          try { startLatch.await(); } catch (InterruptedException ignored) { }
          idle.enqueue(pub.deliveries());
        });
        var f2 = pool.submit(() -> {
          try { startLatch.await(); } catch (InterruptedException ignored) { }
          for (int k = 0; k < 5; k++) {
            idle.cancelAlert(pub.alert().id());
            Thread.yield();
          }
        });
        startLatch.countDown();
        f1.get();
        f2.get();
        // Final cancel clears anything enrolled after the racing cancels
        idle.cancelAlert(pub.alert().id());
        assertEquals(0, idle.trackedCount(), "tracked must be empty after final cancel (iter " + i + ")");
        assertEquals(0, idle.trackedDeviceCount(),
            "trackedByDevice must never retain orphan deliveryIds after track/untrack race (iter " + i + ")");
      }
    } finally {
      pool.shutdownNow();
      idle.shutdown();
    }
  }

  /** SENT with the last attempt already persisted must fail, not spend attempt 5. */
  @Test
  void recoveredDeliveryAtFinalAttemptGetsNoExtraAttempt() throws Exception {
    var device = new aegis.persistence.DeviceRepo(db).findByCode("DEV-A-F02-A-01").orElseThrow();
    var result = publish("req-rec-final-attempt", List.of(device.id()));
    Delivery d0 = result.deliveries().get(0);
    TestSupport.until("offline delivery scheduled",
        () -> stateIs(d0.id(), DeliveryState.RETRY_SCHEDULED), 3000);
    deliveries.updateDispatchState(d0.id(), DeliveryState.SENT, null, 4);
    engine.shutdown();
    FanoutEngine reborn = newEngine();
    new RecoveryScanner(db).recover(reborn::recoverEnqueue);
    reborn.start(io);
    Dev dev = connectDevice("DEV-A-F02-A-01");
    reborn.resumeDevice(dev.deviceId());
    assertNull(readFrame(dev.peer(), 800),
        "a persisted final attempt must not be re-sent after recovery");
    assertEquals(4, deliveries.findById(d0.id()).orElseThrow().attemptCount());
    reborn.shutdown();
  }

}
