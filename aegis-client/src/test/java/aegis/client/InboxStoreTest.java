package aegis.client;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Durable inbox: write-before-ACK, monotonic revisions, tombstones, restart survival. */
class InboxStoreTest {

  @TempDir Path tmp;
  private InboxStore inbox;
  private final String now = Instant.now().toString();

  @BeforeEach void setUp() { inbox = new InboxStore(tmp.resolve("inbox.db"), "DEV-TEST-01"); }

  private AlertRecord alert(String id, long rev) {
    return new AlertRecord(id, rev, "DLV-" + id + "-" + rev, "INC-1", "B01", "FIRE", "CRITICAL",
        "SIMULATION — Fire Drill rev" + rev, "Training only.", true,
        "Immediate", "Severe", "Observed", Instant.now().plusSeconds(3600).toString(),
        "push-" + id + "-" + rev, null, now, now);
  }

  @Test void storeIsDurableBeforeAckAndPendingUntilMarked() {
    assertEquals(InboxStore.StoreResult.STORED, inbox.store(alert("ALT-1", 1)));
    List<InboxStore.PendingAck> pending = inbox.pendingReceivedAcks();
    assertEquals(1, pending.size(), "committed row must owe ACK_RECEIVED until confirmed sent");
    assertEquals("ALT-1", pending.get(0).alertId());
    assertEquals("push-ALT-1-1", pending.get(0).messageId());
    assertNull(pending.get(0).userId());
    inbox.markAckReceivedSent("ALT-1", 1, Instant.now().toString());
    assertTrue(inbox.pendingReceivedAcks().isEmpty());
  }

  @Test void duplicateAndStaleRevisionsSuppressed() {
    assertEquals(InboxStore.StoreResult.STORED, inbox.store(alert("ALT-1", 2)));
    assertEquals(InboxStore.StoreResult.DUPLICATE, inbox.store(alert("ALT-1", 2)));
    assertEquals(InboxStore.StoreResult.STALE, inbox.store(alert("ALT-1", 1)));
    assertEquals(1, inbox.count());
    assertEquals(2, inbox.find("ALT-1").orElseThrow().revision());
  }

  @Test void newerRevisionResetsAckState() {
    inbox.store(alert("ALT-1", 1));
    inbox.markAckReceivedSent("ALT-1", 1, Instant.now().toString());
    assertTrue(inbox.markUserAck("ALT-1", 1, "USER-1", Instant.now().toString()));
    inbox.markUserAckSent("ALT-1", 1, Instant.now().toString());

    assertEquals(InboxStore.StoreResult.STORED, inbox.store(alert("ALT-1", 2)));
    assertEquals(1, inbox.pendingReceivedAcks().size(), "new revision must be re-ACKed");
    assertEquals(2, inbox.pendingReceivedAcks().get(0).revision());
    assertTrue(inbox.pendingUserAcks().isEmpty());
    assertTrue(inbox.markUserAck("ALT-1", 2, "USER-1", Instant.now().toString()),
        "new revision requires a fresh human acknowledgement");
  }

  @Test void userAckOnlyAdvancesForCurrentNonCancelledRevision() {
    inbox.store(alert("ALT-1", 1));
    assertFalse(inbox.markUserAck("ALT-1", 99, "USER-1", Instant.now().toString()), "wrong revision");
    assertTrue(inbox.markUserAck("ALT-1", 1, "USER-1", Instant.now().toString()));
    assertFalse(inbox.markUserAck("ALT-1", 1, "USER-1", Instant.now().toString()), "already acked");
    inbox.applyCancel("ALT-1", 2, "DEV-TEST-01", "exercise ended", Instant.now().toString());
    inbox.store(alert("ALT-2", 1));
    inbox.applyCancel("ALT-2", 2, "DEV-TEST-01", "exercise ended", Instant.now().toString());
    assertFalse(inbox.markUserAck("ALT-2", 1, "USER-1", Instant.now().toString()), "cancelled alert");
  }

  @Test void cancelTombstonePreventsRedisplayAndStaleCancelIgnored() {
    inbox.store(alert("ALT-1", 1));
    assertTrue(inbox.applyCancel("ALT-1", 2, "DEV-TEST-01", "exercise ended", Instant.now().toString()));
    assertTrue(inbox.isCancelled("ALT-1"));
    assertTrue(inbox.find("ALT-1").isEmpty(), "cancelled alerts are not redisplayed");
    assertTrue(inbox.activeAlerts().isEmpty());
    assertFalse(inbox.applyCancel("ALT-1", 1, "DEV-TEST-01", "stale", Instant.now().toString()));
    assertFalse(inbox.applyCancel("ALT-1", 2, "DEV-TEST-01", "same rev", Instant.now().toString()));
    // A genuinely newer alert revision re-activates (cancel is not permanent).
    assertEquals(InboxStore.StoreResult.STORED, inbox.store(alert("ALT-1", 3)));
    assertFalse(inbox.isCancelled("ALT-1"));
    assertEquals(1, inbox.activeAlerts().size());
  }

  @Test void cancelOfUnknownAlertBlocksLaterStalePush() {
    assertTrue(inbox.applyCancel("ALT-GHOST", 5, "DEV-TEST-01", "pre-emptive", Instant.now().toString()));
    assertEquals(InboxStore.StoreResult.STALE, inbox.store(alert("ALT-GHOST", 1)));
    assertTrue(inbox.activeAlerts().isEmpty());
    assertEquals(Map.of("ALT-GHOST", 5L), inbox.knownRevisions());
  }

  @Test void tombstoneOnlyRowCanBeLookedUpAgain() {
    // SYNC_RESULT repeats every tombstone, so the client looks up rows that never had a payload.
    assertTrue(inbox.applyCancel("ALT-GHOST", 1, "DEV-TEST-01", "ended", Instant.now().toString()));
    assertTrue(inbox.find("ALT-GHOST").isEmpty());
  }

  @Test void pendingUserAckSurvivesUntilSent() {
    inbox.store(alert("ALT-1", 1));
    assertTrue(inbox.markUserAck("ALT-1", 1, "USER-1", Instant.now().toString()));
    List<InboxStore.PendingAck> pending = inbox.pendingUserAcks();
    assertEquals(1, pending.size());
    assertEquals("USER-1", pending.get(0).userId());
    inbox.markUserAckSent("ALT-1", 1, Instant.now().toString());
    assertTrue(inbox.pendingUserAcks().isEmpty());
  }

  @Test void stateSurvivesRestart() {
    inbox.store(alert("ALT-1", 1));
    inbox.store(alert("ALT-2", 3));
    inbox.markAckReceivedSent("ALT-2", 3, Instant.now().toString());
    inbox.applyCancel("ALT-3", 2, "DEV-TEST-01", "ended", Instant.now().toString());
    inbox.close();

    InboxStore reopened = new InboxStore(tmp.resolve("inbox.db"), "DEV-TEST-01");
    assertEquals(3, reopened.count());
    assertEquals(2, reopened.activeAlerts().size(), "ALT-1 + ALT-2 active; cancelled ALT-3 hidden");
    assertTrue(reopened.activeAlerts().stream().noneMatch(a -> a.alertId().equals("ALT-3")));
    assertEquals(1, reopened.pendingReceivedAcks().size(), "un-ACKed durable row still owed");
    assertEquals("ALT-1", reopened.pendingReceivedAcks().get(0).alertId());
    assertEquals(Map.of("ALT-1", 1L, "ALT-2", 3L, "ALT-3", 2L), reopened.knownRevisions());
    reopened.close();
  }

  @Test void walModeAndPragmasApplied() throws Exception {
    inbox.store(alert("ALT-1", 1));
    try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + tmp.resolve("inbox.db"));
         Statement s = c.createStatement()) {
      try (ResultSet rs = s.executeQuery("PRAGMA journal_mode")) {
        assertTrue(rs.next());
        assertEquals("wal", rs.getString(1).toLowerCase(), "WAL must persist on the database");
      }
    }
  }

  @Test void concurrentStoresOfSameAlertYieldExactlyOneStored() throws Exception {
    int n = 12;
    ExecutorService pool = Executors.newFixedThreadPool(n);
    CountDownLatch gate = new CountDownLatch(1);
    AtomicInteger stored = new AtomicInteger();
    List<Future<?>> futures = new ArrayList<>();
    for (int i = 0; i < n; i++) {
      futures.add(pool.submit(() -> {
        try {
          gate.await();
          if (inbox.store(alert("ALT-RACE", 1)) == InboxStore.StoreResult.STORED) stored.incrementAndGet();
        } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
      }));
    }
    gate.countDown();
    for (Future<?> f : futures) f.get();
    pool.shutdown();
    assertEquals(1, stored.get());
    assertEquals(1, inbox.count());
  }

  @Test void userAckStateIsExposedForRedisplayAfterRestart() {
    inbox.store(alert("ALT-ACKED", 1));
    inbox.store(alert("ALT-OPEN", 1));
    assertTrue(inbox.markUserAck("ALT-ACKED", 1, "USER-1", Instant.now().toString()));
    inbox.markUserAckSent("ALT-ACKED", 1, Instant.now().toString());
    inbox.applyCancel("ALT-CANCELLED", 2, "DEV-TEST-01", "ended", Instant.now().toString());
    inbox.close();

    // L2: redisplay after restart must preserve the durable user ack, not reset it.
    InboxStore reopened = new InboxStore(tmp.resolve("inbox.db"), "DEV-TEST-01");
    List<InboxStore.ActiveAlert> active = reopened.activeAlertsWithAck();
    assertEquals(2, active.size(), "cancelled alert stays hidden");
    InboxStore.ActiveAlert acked = active.stream()
        .filter(a -> a.alert().alertId().equals("ALT-ACKED")).findFirst().orElseThrow();
    assertTrue(acked.userAcked(), "durable ACK_USER must survive restart for the UI column");
    assertEquals("USER-1", acked.userId());
    assertNotNull(acked.ackUserAt());
    InboxStore.ActiveAlert open = active.stream()
        .filter(a -> a.alert().alertId().equals("ALT-OPEN")).findFirst().orElseThrow();
    assertFalse(open.userAcked());
    assertNull(open.userId());
    assertNull(open.ackUserAt());

    // A newer revision resets the durable ack — redisplay must show un-acked again.
    assertEquals(InboxStore.StoreResult.STORED, reopened.store(alert("ALT-ACKED", 2)));
    InboxStore.ActiveAlert refreshed = reopened.activeAlertsWithAck().stream()
        .filter(a -> a.alert().alertId().equals("ALT-ACKED")).findFirst().orElseThrow();
    assertEquals(2, refreshed.alert().revision());
    assertFalse(refreshed.userAcked(), "new content requires a fresh human acknowledgement");
    reopened.close();
  }

  @Test void activeAlertsNewestFirst() {
    inbox.store(alert("ALT-OLD", 1));
    inbox.store(new AlertRecord("ALT-NEW", 1, "DLV-NEW", null, null, null, "INFO",
        "SIMULATION — newer", null, true, null, null, null, null,
        "push-new", null, now, Instant.now().plusSeconds(5).toString()));
    List<AlertRecord> active = inbox.activeAlerts();
    assertEquals(List.of("ALT-NEW", "ALT-OLD"), active.stream().map(AlertRecord::alertId).toList());
  }

  @Test void expiredAlertsAreFilteredOutOnOfflineReopenWhileKeepingKnownRevisions() {
    String pastExpiry = Instant.now().minusSeconds(600).toString();
    String futureExpiry = Instant.now().plusSeconds(3600).toString();
    inbox.store(new AlertRecord("ALT-EXP", 2, "DLV-EXP", "INC-1", "B01", "FIRE", "CRITICAL",
        "SIMULATION — expired", "Old.", true, "Immediate", "Severe", "Observed", pastExpiry,
        "push-exp", null, now, now));
    inbox.store(new AlertRecord("ALT-LIVE", 1, "DLV-LIVE", "INC-1", "B01", "FIRE", "CRITICAL",
        "SIMULATION — live", "Active.", true, "Immediate", "Severe", "Observed", futureExpiry,
        "push-live", null, now, now));
    inbox.store(new AlertRecord("ALT-NOEXP", 1, "DLV-NOEXP", "INC-1", "B01", "INFO", "INFO",
        "SIMULATION — no expiry", "Info.", true, null, null, null, null,
        "push-noexp", null, now, now));
    inbox.close();

    InboxStore reopened = new InboxStore(tmp.resolve("inbox.db"), "DEV-TEST-01");
    try {
      List<String> ids = reopened.activeAlerts().stream().map(AlertRecord::alertId).toList();
      assertFalse(ids.contains("ALT-EXP"), "expired alert must be hidden on offline reopen");
      assertTrue(ids.contains("ALT-LIVE"));
      assertTrue(ids.contains("ALT-NOEXP"));

      List<String> idsWithAck = reopened.activeAlertsWithAck().stream()
          .map(a -> a.alert().alertId()).toList();
      assertFalse(idsWithAck.contains("ALT-EXP"), "expired alert must be hidden in activeAlertsWithAck");
      assertTrue(idsWithAck.contains("ALT-LIVE"));
      assertTrue(idsWithAck.contains("ALT-NOEXP"));

      // Dedup history still preserves expired alert's revision
      assertEquals(2L, reopened.knownRevisions().get("ALT-EXP"));
    } finally {
      reopened.close();
    }
  }
}
