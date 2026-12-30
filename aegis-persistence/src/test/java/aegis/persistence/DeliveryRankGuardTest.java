package aegis.persistence;

import aegis.protocol.Priority;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Regression tests for the backend-depth-audit HIGH findings H1/H2
 * (docs/reviews/backend-depth-audit.md): the dispatcher's retry/fail paths must
 * honour ACK-only-advances. {@code scheduleRetry} and {@code markFailed} are
 * guarded to the pre-ack states (PENDING/SENT/RETRY_SCHEDULED) so a late offline
 * retry or retry-budget failure can never regress a concurrent ACK
 * (RECEIVED/ACKNOWLEDGED) nor shrink the durable attempt_count.
 */
class DeliveryRankGuardTest {
  @TempDir Path dir;
  Db db;
  Fixtures.Base base;
  AlertRepo alerts;
  DeliveryRepo repo;
  Alert alert;
  String dev;

  @BeforeEach
  void setup() throws Exception {
    db = TestDb.fresh(dir);
    base = Fixtures.base(db, 2);
    alerts = new AlertRepo(db, Fixtures.CLOCK);
    alert = alerts.createDraft(base.buildingId(), base.operatorId(), "FIRE",
        Priority.EMERGENCY, null);
    alerts.updateState(alert.id(), AlertState.ACTIVE);
    repo = new DeliveryRepo(db, Fixtures.CLOCK);
    dev = base.deviceIds().get(0);
  }

  private Delivery fresh() throws Exception {
    return repo.create(alert.id(), 1, dev);
  }

  private Delivery reload(String id) throws Exception {
    return repo.findById(id).orElseThrow();
  }

  // ---- H1: scheduleRetry guarded to pre-ack states --------------------------

  @Test
  void scheduleRetryAdvancesPendingAndIncrementsAttempt() throws Exception {
    Delivery d = fresh();
    Instant at = Fixtures.NOW.plusSeconds(3);
    assertTrue(repo.scheduleRetry(d.id(), at));
    Delivery after = reload(d.id());
    assertEquals(DeliveryState.RETRY_SCHEDULED, after.state());
    assertEquals(d.attemptCount() + 1, after.attemptCount());
  }

  @Test
  void scheduleRetryCannotRegressReceived() throws Exception {
    Delivery d = fresh();
    repo.scheduleRetry(d.id(), Fixtures.NOW.plusSeconds(3)); // attempt_count -> 1
    repo.recordAck(dev, alert.id(), 1, d.id(), AckKind.RECEIVED, null);
    Delivery received = reload(d.id());
    assertEquals(DeliveryState.RECEIVED, received.state());
    int attemptsBefore = received.attemptCount();

    // Late offline retry races the ACK: must be a benign no-op.
    assertFalse(repo.scheduleRetry(d.id(), Fixtures.NOW.plusSeconds(6)));
    Delivery after = reload(d.id());
    assertEquals(DeliveryState.RECEIVED, after.state(), "RECEIVED must not regress to RETRY_SCHEDULED");
    assertEquals(attemptsBefore, after.attemptCount(), "attempt_count must not inflate on an acked delivery");
  }

  @Test
  void scheduleRetryCannotRegressAcknowledged() throws Exception {
    Delivery d = fresh();
    repo.recordAck(dev, alert.id(), 1, d.id(), AckKind.RECEIVED, null);
    repo.recordAck(dev, alert.id(), 1, d.id(), AckKind.USER, "user-1");
    assertEquals(DeliveryState.ACKNOWLEDGED, reload(d.id()).state());
    assertFalse(repo.scheduleRetry(d.id(), Fixtures.NOW.plusSeconds(6)));
    assertEquals(DeliveryState.ACKNOWLEDGED, reload(d.id()).state());
  }

  // ---- H2: markFailed guarded to pre-ack states -----------------------------

  @Test
  void markFailedFailsPendingDelivery() throws Exception {
    Delivery d = fresh();
    assertTrue(repo.markFailed(d.id()));
    assertEquals(DeliveryState.FAILED, reload(d.id()).state());
  }

  @Test
  void markFailedCannotRegressReceived() throws Exception {
    Delivery d = fresh();
    repo.recordAck(dev, alert.id(), 1, d.id(), AckKind.RECEIVED, null);
    int attemptsBefore = reload(d.id()).attemptCount();
    // Late retry-budget check races the ACK: must NOT fail an acked delivery.
    assertFalse(repo.markFailed(d.id()));
    Delivery after = reload(d.id());
    assertEquals(DeliveryState.RECEIVED, after.state(), "RECEIVED must not regress to FAILED");
    assertEquals(attemptsBefore, after.attemptCount(), "attempt_count must not shrink");
  }

  @Test
  void markFailedCannotRegressAcknowledged() throws Exception {
    Delivery d = fresh();
    repo.recordAck(dev, alert.id(), 1, d.id(), AckKind.RECEIVED, null);
    repo.recordAck(dev, alert.id(), 1, d.id(), AckKind.USER, "user-1");
    assertFalse(repo.markFailed(d.id()));
    assertEquals(DeliveryState.ACKNOWLEDGED, reload(d.id()).state());
  }

  @Test
  void markFailedCannotOverrideCancelled() throws Exception {
    Delivery d = fresh();
    repo.updateState(d.id(), DeliveryState.CANCELLED, null, d.attemptCount());
    assertFalse(repo.markFailed(d.id()));
    assertEquals(DeliveryState.CANCELLED, reload(d.id()).state());
  }

  // ---- Atomic recordAttemptAndMarkSent -------------------------------------

  @Test
  void recordAttemptAndMarkSentAtomicallyInsertsAttemptAndAdvancesPending() throws Exception {
    Delivery d = fresh();
    repo.scheduleRetry(d.id(), Fixtures.NOW.plusSeconds(30)); // state=RETRY_SCHEDULED, next_retry_at set, attempt=1

    assertTrue(repo.recordAttemptAndMarkSent(d.id(), "msg-atomic-1", 2));

    Delivery after = reload(d.id());
    assertEquals(DeliveryState.SENT, after.state());
    assertEquals(2, after.attemptCount());
    assertEquals(null, after.nextRetryAt(), "SENT must clear next_retry_at");
    try (var c = db.open();
         var ps = c.prepareStatement(
             "SELECT message_id, outcome FROM delivery_attempts WHERE delivery_id=?")) {
      ps.setString(1, d.id());
      try (var rs = ps.executeQuery()) {
        assertTrue(rs.next(), "delivery_attempts row must be inserted");
        assertEquals("msg-atomic-1", rs.getString(1));
        assertEquals("SENT", rs.getString(2));
      }
    }
  }

  @Test
  void recordAttemptAndMarkSentNeverRegressesReceivedOrAcknowledged() throws Exception {
    Delivery d0 = fresh();
    repo.recordAck(dev, alert.id(), 1, d0.id(), AckKind.RECEIVED, null);
    assertFalse(repo.recordAttemptAndMarkSent(d0.id(), "msg-late-recv", 1));
    Delivery afterRecv = reload(d0.id());
    assertEquals(DeliveryState.RECEIVED, afterRecv.state(), "RECEIVED must never regress to SENT");
    assertEquals(0, afterRecv.attemptCount(), "attempt_count must not be overwritten when guard rejects");

    Delivery d1 = repo.create(alert.id(), 1, base.deviceIds().get(1));
    repo.recordAck(base.deviceIds().get(1), alert.id(), 1, d1.id(), AckKind.USER, base.operatorId());
    assertFalse(repo.recordAttemptAndMarkSent(d1.id(), "msg-late-ack", 1));
    Delivery afterAck = reload(d1.id());
    assertEquals(DeliveryState.ACKNOWLEDGED, afterAck.state(),
        "ACKNOWLEDGED must never regress to SENT");
    assertEquals(0, afterAck.attemptCount());

    // Terminal states (FAILED / CANCELLED) also never regress to SENT
    DeviceRepo devices = new DeviceRepo(db, Fixtures.CLOCK);
    String dev2 = devices.enroll(base.floorId(), "DEV-TERM-F", "h").id();
    String dev3 = devices.enroll(base.floorId(), "DEV-TERM-C", "h").id();
    Delivery df = repo.create(alert.id(), 1, dev2);
    repo.markFailed(df.id());
    assertFalse(repo.recordAttemptAndMarkSent(df.id(), "msg-late-fail", 4));
    assertEquals(DeliveryState.FAILED, reload(df.id()).state());

    Delivery dc = repo.create(alert.id(), 1, dev3);
    repo.updateState(dc.id(), DeliveryState.CANCELLED, null, 1);
    assertFalse(repo.recordAttemptAndMarkSent(dc.id(), "msg-late-cancel", 2));
    assertEquals(DeliveryState.CANCELLED, reload(dc.id()).state());
  }

  @Test
  void recordAttemptAndMarkSentRollsBackAttemptOnInvalidAttemptCount() throws Exception {
    Delivery d = fresh();
    // CHECK(attempt_count>=0) violation on deliveries UPDATE must roll back delivery_attempts INSERT too.
    org.junit.jupiter.api.Assertions.assertThrows(java.sql.SQLException.class,
        () -> repo.recordAttemptAndMarkSent(d.id(), "msg-neg", -1));
    assertEquals(DeliveryState.PENDING, reload(d.id()).state());
    try (var c = db.open();
         var ps = c.prepareStatement("SELECT count(*) FROM delivery_attempts WHERE delivery_id=?")) {
      ps.setString(1, d.id());
      try (var rs = ps.executeQuery()) {
        assertTrue(rs.next());
        assertEquals(0, rs.getInt(1), "attempt insert must roll back with failed delivery update");
      }
    }
  }

  @Test
  void recordAckRejectsReceivedAndUserOnCancelledOrExpiredDeliveries() throws Exception {
    Delivery cancelled = fresh();
    assertTrue(repo.cancelIfActive(cancelled.id()));
    assertEquals(DeliveryState.CANCELLED, reload(cancelled.id()).state());

    assertFalse(repo.recordAck(dev, alert.id(), 1, cancelled.id(), AckKind.RECEIVED, null));
    assertFalse(repo.recordAck(dev, alert.id(), 1, cancelled.id(), AckKind.USER, base.operatorId()));
    assertEquals(DeliveryState.CANCELLED, reload(cancelled.id()).state());

    Delivery expired = repo.create(alert.id(), 1, base.deviceIds().get(1));
    repo.updateState(expired.id(), DeliveryState.EXPIRED, null, 2);
    assertFalse(repo.recordAck(base.deviceIds().get(1), alert.id(), 1, expired.id(), AckKind.RECEIVED, null));
    assertFalse(repo.recordAck(base.deviceIds().get(1), alert.id(), 1, expired.id(), AckKind.USER, base.operatorId()));
    assertEquals(DeliveryState.EXPIRED, reload(expired.id()).state());

    try (var c = db.open();
         var ps = c.prepareStatement("SELECT count(*) FROM device_acks")) {
      try (var rs = ps.executeQuery()) {
        assertTrue(rs.next());
        assertEquals(0, rs.getInt(1), "no RECEIVED/USER ack rows may be inserted for terminal deliveries");
      }
    }
  }

  @Test
  void recordAckClearsNextRetryAtAndCancelIfActiveRespectsTerminalStates() throws Exception {
    Delivery d = fresh();
    assertTrue(repo.scheduleRetry(d.id(), Fixtures.NOW.plusSeconds(30)));
    assertEquals(Fixtures.NOW.plusSeconds(30), reload(d.id()).nextRetryAt());

    assertTrue(repo.recordAck(dev, alert.id(), 1, d.id(), AckKind.RECEIVED, null));
    Delivery afterAck = reload(d.id());
    assertEquals(DeliveryState.RECEIVED, afterAck.state());
    assertEquals(null, afterAck.nextRetryAt(), "ACK advancing state must clear next_retry_at");

    Delivery dExp = repo.create(alert.id(), 1, base.deviceIds().get(1));
    repo.updateState(dExp.id(), DeliveryState.EXPIRED, null, 3);
    assertFalse(repo.cancelIfActive(dExp.id()), "cancelIfActive must not overwrite EXPIRED");
    assertEquals(DeliveryState.EXPIRED, reload(dExp.id()).state());
    assertEquals(3, reload(dExp.id()).attemptCount());

    assertTrue(repo.cancelIfActive(d.id()));
    assertEquals(DeliveryState.CANCELLED, reload(d.id()).state());
    assertEquals(1, reload(d.id()).attemptCount(), "cancelIfActive must preserve attempt_count");
    assertFalse(repo.cancelIfActive(d.id()), "second cancelIfActive is a no-op");
  }
}
