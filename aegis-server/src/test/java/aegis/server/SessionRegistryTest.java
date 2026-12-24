package aegis.server;

import aegis.core.DeviceLocation;
import aegis.core.Grants;
import aegis.protocol.FrameCodecImpl;
import aegis.protocol.Role;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SessionRegistryTest {

  /** Mutable clock so heartbeat accounting can be advanced deterministically. */
  private static final class MutableClock extends Clock {
    private Instant now = Instant.parse("2026-11-21T00:00:00Z");
    void advance(long ms) { now = now.plusMillis(ms); }
    @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
    @Override public Clock withZone(java.time.ZoneId zone) { return this; }
    @Override public Instant instant() { return now; }
  }

  private ClientSession session(SessionRegistry registry, MutableClock clock,
                                TestSupport.SocketPair pair, String deviceId) throws Exception {
    ClientSession s = new ClientSession(Json.uuid(), pair.sessionSide(), new FrameCodecImpl(),
        256, clock, Executors.newVirtualThreadPerTaskExecutor(),
        registry::unregister, x -> x.close());
    registry.register(s);
    s.bindDevice(deviceId, new DeviceLocation(deviceId, "AEGIS-BLD-A", "floor-1", "F01-A"), 1, "F01-A");
    registry.deviceOnline(s);
    return s;
  }

  @Test
  void suspectOnlyAfterThreeMissedIntervals() throws Exception {
    SessionRegistry registry = new SessionRegistry();
    MutableClock clock = new MutableClock();
    try (TestSupport.SocketPair pair = TestSupport.socketPair();
         var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      ClientSession s = session(registry, clock, pair, "dev-1");
      // 29s elapsed at 10s intervals = 2 missed -> not suspect yet
      clock.advance(29_000);
      assertTrue(registry.sweep(clock, 10_000, 3).isEmpty());
      // 30s = 3 missed -> suspect
      clock.advance(1_000);
      List<ClientSession> suspects = registry.sweep(clock, 10_000, 3);
      assertEquals(1, suspects.size());
      assertTrue(s.isSuspect());
      s.close();
    }
  }

  @Test
  void heartbeatTouchResetsMissCount() throws Exception {
    SessionRegistry registry = new SessionRegistry();
    MutableClock clock = new MutableClock();
    try (TestSupport.SocketPair pair = TestSupport.socketPair()) {
      ClientSession s = session(registry, clock, pair, "dev-2");
      clock.advance(25_000);
      s.touchHeartbeat(); // HEARTBEAT received
      clock.advance(25_000);
      assertTrue(registry.sweep(clock, 10_000, 3).isEmpty(), "touch must reset the window");
      clock.advance(5_000);
      assertEquals(1, registry.sweep(clock, 10_000, 3).size());
      s.close();
    }
  }

  @Test
  void unauthenticatedSessionsAreNotSwept() throws Exception {
    SessionRegistry registry = new SessionRegistry();
    MutableClock clock = new MutableClock();
    try (TestSupport.SocketPair pair = TestSupport.socketPair()) {
      ClientSession s = new ClientSession(Json.uuid(), pair.sessionSide(), new FrameCodecImpl(),
          256, clock, Executors.newVirtualThreadPerTaskExecutor(), registry::unregister, x -> x.close());
      registry.register(s);
      clock.advance(60_000);
      assertTrue(registry.sweep(clock, 10_000, 3).isEmpty());
      s.close();
    }
  }

  @Test
  void reconnectReplacesStaleDeviceSession() throws Exception {
    SessionRegistry registry = new SessionRegistry();
    MutableClock clock = new MutableClock();
    try (TestSupport.SocketPair oldPair = TestSupport.socketPair();
         TestSupport.SocketPair newPair = TestSupport.socketPair()) {
      ClientSession old = session(registry, clock, oldPair, "dev-3");
      ClientSession fresh = session(registry, clock, newPair, "dev-3");
      assertTrue(old.isClosed(), "stale connection must be closed on reconnect");
      assertEquals(fresh, registry.deviceSession("dev-3"));
      assertEquals(1, registry.onlineDeviceCount());
      fresh.close();
      assertEquals(0, registry.onlineDeviceCount());
    }
  }

  @Test
  void operatorBindingCarriesRoleAndGrants() throws Exception {
    SessionRegistry registry = new SessionRegistry();
    MutableClock clock = new MutableClock();
    try (TestSupport.SocketPair pair = TestSupport.socketPair()) {
      ClientSession s = new ClientSession(Json.uuid(), pair.sessionSide(), new FrameCodecImpl(),
          256, clock, Executors.newVirtualThreadPerTaskExecutor(), registry::unregister, x -> x.close());
      registry.register(s);
      assertFalse(s.isAuthenticated());
      Grants grants = Grants.of(List.of("AEGIS-BLD-A"), java.util.Map.of());
      s.bindOperator("user-1", Role.SECURITY_OPERATOR, grants);
      assertTrue(s.isAuthenticated());
      assertEquals(Role.SECURITY_OPERATOR, s.role());
      assertTrue(s.grants().coversBuilding("AEGIS-BLD-A"));
      s.close();
    }
  }

  @Test
  void closeUserDisconnectsAllOpenSessionsForTargetUserOnly() throws Exception {
    SessionRegistry registry = new SessionRegistry();
    MutableClock clock = new MutableClock();
    try (TestSupport.SocketPair p1 = TestSupport.socketPair();
         TestSupport.SocketPair p2 = TestSupport.socketPair();
         TestSupport.SocketPair p3 = TestSupport.socketPair()) {
      var exec = Executors.newVirtualThreadPerTaskExecutor();
      ClientSession op1 = new ClientSession(Json.uuid(), p1.sessionSide(), new FrameCodecImpl(),
          256, clock, exec, registry::unregister, x -> x.close());
      ClientSession op2 = new ClientSession(Json.uuid(), p2.sessionSide(), new FrameCodecImpl(),
          256, clock, exec, registry::unregister, x -> x.close());
      ClientSession other = new ClientSession(Json.uuid(), p3.sessionSide(), new FrameCodecImpl(),
          256, clock, exec, registry::unregister, x -> x.close());
      registry.register(op1);
      registry.register(op2);
      registry.register(other);
      op1.bindOperator("user-lock", Role.SECURITY_OPERATOR, Grants.none());
      op2.bindOperator("user-lock", Role.SECURITY_OPERATOR, Grants.none());
      other.bindOperator("user-keep", Role.SYSTEM_ADMIN, Grants.none());

      int closed = registry.closeUser("user-lock");
      assertEquals(2, closed);
      assertTrue(op1.isClosed());
      assertTrue(op2.isClosed());
      assertFalse(other.isClosed());
      other.close();
    }
  }

  @Test
  void closedSessionIsNeverReinsertedByOperatorOnlineOrDeviceOnline() throws Exception {
    SessionRegistry registry = new SessionRegistry();
    MutableClock clock = new MutableClock();
    var exec = Executors.newVirtualThreadPerTaskExecutor();
    try (TestSupport.SocketPair opPair = TestSupport.socketPair();
         TestSupport.SocketPair devPair = TestSupport.socketPair()) {
      ClientSession op = new ClientSession(Json.uuid(), opPair.sessionSide(), new FrameCodecImpl(),
          256, clock, exec, registry::unregister, ClientSession::close);
      registry.register(op);
      op.bindOperator("user-closed", Role.SYSTEM_ADMIN, Grants.none());
      op.close(); // simulates writerLoop IOException closing session before operatorOnline runs
      assertEquals(0, registry.size());

      registry.operatorOnline(op);
      assertEquals(0, registry.size(), "closed operator session must never be re-inserted into byId");
      assertEquals(null, registry.byId(op.sessionId()));

      ClientSession dev = new ClientSession(Json.uuid(), devPair.sessionSide(), new FrameCodecImpl(),
          256, clock, exec, registry::unregister, ClientSession::close);
      registry.register(dev);
      dev.bindDevice("dev-closed", new DeviceLocation("dev-closed", "AEGIS-BLD-A", "floor-1", "F01-A"),
          1, "F01-A");
      dev.close();
      assertEquals(0, registry.size());

      registry.deviceOnline(dev);
      assertEquals(0, registry.onlineDeviceCount(), "closed device session must never enter byDeviceId");
      assertEquals(null, registry.deviceSession("dev-closed"));
    } finally {
      exec.shutdownNow();
    }
  }
}
