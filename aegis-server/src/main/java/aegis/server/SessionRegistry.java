package aegis.server;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Live session registry + heartbeat accounting. A session is suspect after
 * {@code maxMissed} consecutive missed heartbeat intervals (10s / 3 misses by
 * default, docs/design/PROTOCOL.md). The sweep is pure logic over an injected Clock so
 * tests can advance time deterministically; callers audit + close suspects.
 */
public final class SessionRegistry {

  private final Map<String, ClientSession> byId = new ConcurrentHashMap<>();
  private final Map<String, ClientSession> byDeviceId = new ConcurrentHashMap<>();

  public void register(ClientSession session) {
    if (session.isClosed()) return;
    byId.put(session.sessionId(), session);
    if (session.isClosed()) {
      byId.remove(session.sessionId(), session);
    }
  }

  public void unregister(ClientSession session) {
    byId.remove(session.sessionId());
    if (session.deviceId() != null) {
      byDeviceId.remove(session.deviceId(), session);
    }
  }

  /** Indexes an authenticated device session (replaces a stale connection). */
  public ClientSession deviceOnline(ClientSession session) {
    if (session.isClosed()) return null;
    ClientSession previous = byDeviceId.put(session.deviceId(), session);
    if (session.isClosed()) {
      byDeviceId.remove(session.deviceId(), session);
      if (previous != null && previous != session && !previous.isClosed()) {
        byDeviceId.putIfAbsent(session.deviceId(), previous);
      }
      return previous;
    }
    if (previous != null && previous != session) {
      previous.close();
    }
    return previous;
  }

  /**
   * Registers an authenticated operator session after AUTH_RESULT is queued (P2-F).
   * Operators may hold multiple concurrent sessions (e.g. OperatorApp + WebBridge),
   * so existing sessions for the same user are kept open. Guards against concurrent
   * close() so a closed session can never be re-inserted into {@code byId}.
   */
  public void operatorOnline(ClientSession session) {
    if (session.isClosed()) return;
    byId.put(session.sessionId(), session);
    if (session.isClosed()) {
      byId.remove(session.sessionId(), session);
      return;
    }
    session.touchHeartbeat();
  }

  public ClientSession deviceSession(String deviceId) {
    ClientSession s = byDeviceId.get(deviceId);
    return s != null && !s.isClosed() ? s : null;
  }

  /** Immediately disconnects an active device session (e.g. when disabled by SYSTEM_ADMIN). */
  public void closeDevice(String deviceId) {
    ClientSession s = byDeviceId.remove(deviceId);
    if (s != null) s.close();
  }

  /** Immediately disconnects all open operator sessions for {@code userId} (e.g. account disabled). */
  public int closeUser(String userId) {
    if (userId == null) return 0;
    int closed = 0;
    for (ClientSession s : List.copyOf(byId.values())) {
      if (s.kind() == ClientSession.Kind.OPERATOR && userId.equals(s.userId()) && !s.isClosed()) {
        s.close();
        closed++;
      }
    }
    return closed;
  }

  public ClientSession byId(String sessionId) { return byId.get(sessionId); }

  public List<ClientSession> all() { return List.copyOf(byId.values()); }

  public List<ClientSession> deviceSessions() {
    List<ClientSession> out = new ArrayList<>();
    for (ClientSession s : byDeviceId.values()) {
      if (!s.isClosed()) out.add(s);
    }
    return out;
  }

  public int onlineDeviceCount() { return deviceSessions().size(); }

  /** Total registered sessions incl. pre-auth ones (connection cap, S-07). */
  public int size() { return byId.size(); }

  /** Sessions that missed {@code maxMissed} heartbeat intervals as of {@code now}. */
  public List<ClientSession> sweep(Instant now, long intervalMs, int maxMissed) {
    List<ClientSession> suspects = new ArrayList<>();
    for (ClientSession s : byId.values()) {
      if (s.isClosed() || !s.isAuthenticated()) continue;
      long missed = Duration.between(s.lastHeartbeatAt(), now).toMillis() / intervalMs;
      if (missed >= maxMissed) {
        s.markSuspect();
        suspects.add(s);
      }
    }
    return suspects;
  }

  public List<ClientSession> sweep(Clock clock, long intervalMs, int maxMissed) {
    return sweep(clock.instant(), intervalMs, maxMissed);
  }

  /** Authenticated OPERATOR sessions whose absolute age has reached {@code operatorSessionTtlMs}. */
  public List<ClientSession> sweepExpiredOperators(Instant now, long operatorSessionTtlMs) {
    if (operatorSessionTtlMs <= 0) return List.of();
    List<ClientSession> expired = new ArrayList<>();
    for (ClientSession s : byId.values()) {
      if (s.isClosed() || s.kind() != ClientSession.Kind.OPERATOR) continue;
      Instant start = s.authenticatedAt() != null ? s.authenticatedAt() : s.createdAt();
      if (Duration.between(start, now).toMillis() >= operatorSessionTtlMs) {
        expired.add(s);
      }
    }
    return expired;
  }

  public List<ClientSession> sweepExpiredOperators(Clock clock, long operatorSessionTtlMs) {
    return sweepExpiredOperators(clock.instant(), operatorSessionTtlMs);
  }

  /** Unauthenticated sessions that exceeded {@code preAuthTimeoutMs} (catches slow TLS handshakes too). */
  public List<ClientSession> sweepExpiredPreAuth(Instant now, long preAuthTimeoutMs) {
    if (preAuthTimeoutMs <= 0) return List.of();
    List<ClientSession> expired = new ArrayList<>();
    for (ClientSession s : byId.values()) {
      if (s.isClosed() || s.isAuthenticated()) continue;
      if (Duration.between(s.createdAt(), now).toMillis() >= preAuthTimeoutMs) {
        expired.add(s);
      }
    }
    return expired;
  }

  public List<ClientSession> sweepExpiredPreAuth(Clock clock, long preAuthTimeoutMs) {
    return sweepExpiredPreAuth(clock.instant(), preAuthTimeoutMs);
  }

  public void closeAll() {
    for (ClientSession s : List.copyOf(byId.values())) {
      s.close();
    }
    byId.clear();
    byDeviceId.clear();
  }
}
