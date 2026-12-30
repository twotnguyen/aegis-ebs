package aegis.server;

import aegis.persistence.AuditEvent;
import aegis.persistence.AuditRepo;
import aegis.protocol.Envelope;
import aegis.protocol.FrameCodec;
import aegis.protocol.FrameCodecImpl;
import aegis.protocol.Protocol;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Pure-Java simulated device fleet for dashboard demos and real-fault testing
 * (Drop ACK -&gt; Retry 3s/6s/12s -&gt; FAILED). Each virtual device opens a real
 * loopback TLS EBSP/2.0 connection.
 *
 * <p>Unified-DB design: never collides with the 3 real Floor 5 demo devices
 * ({@code DEV-A-F05-A-01}, {@code DEV-A-F05-A-02}, {@code DEV-A-F05-B-01}).
 * If selected simulation devices are disabled (e.g. after {@code ./run demo reset}),
 * they are enabled while the fleet runs and cleanly disabled again on {@link #stop()}.
 */
final class JavaFleetManager {
  private static final Logger LOG = LoggerFactory.getLogger(JavaFleetManager.class);
  private static final String DEMO_DEVICE_SECRET = "device-demo-secret";
  private static final Set<String> RESERVED_REAL_DEVICES =
      Set.of("DEV-A-F05-A-01", "DEV-A-F05-A-02", "DEV-A-F05-B-01", "DEV-A-F05-C-01");

  private final SSLContext ssl;
  private final int tlsPort;
  private final ServerStore store;
  private final aegis.persistence.Db db;
  private final AlertService alertService;
  private final StatusFeedService status;
  private final ExecutorService executor;
  private final Clock clock;
  private final String buildingId;

  private final Object lock = new Object();
  private final Map<String, VirtualDevice> active = new LinkedHashMap<>();
  private final Set<String> temporarilyEnabledIds = new LinkedHashSet<>();
  private volatile String silentCode = null;
  private final AtomicLong pushesReceived = new AtomicLong();
  private final AtomicLong acksSent = new AtomicLong();

  JavaFleetManager(SSLContext ssl, int tlsPort, ServerStore store, aegis.persistence.Db db,
                   AlertService alertService, StatusFeedService status, ExecutorService executor) {
    this(ssl, tlsPort, store, db, alertService, status, executor, Clock.systemUTC(), "AEGIS-BLD-A");
  }

  JavaFleetManager(SSLContext ssl, int tlsPort, ServerStore store, aegis.persistence.Db db,
                   AlertService alertService, StatusFeedService status, ExecutorService executor,
                   Clock clock, String buildingId) {
    this.ssl = ssl;
    this.tlsPort = tlsPort;
    this.store = store;
    this.db = db;
    this.alertService = alertService;
    this.status = status;
    this.executor = executor;
    this.clock = clock == null ? Clock.systemUTC() : clock;
    this.buildingId = buildingId == null ? "AEGIS-BLD-A" : buildingId;
  }

  ObjectNode start(int requestedCount, int silentFloor) throws Exception {
    return start(requestedCount, silentFloor, null);
  }

  ObjectNode start(int requestedCount, int silentFloor, String actorUserId) throws Exception {
    int count = Math.max(1, Math.min(requestedCount, 200));
    synchronized (lock) {
      stopLocked(actorUserId);
      List<Candidate> candidates = pickCandidates(count, silentFloor);
      if (candidates.isEmpty()) {
        throw new IllegalStateException("no seeded simulation devices available");
      }
      List<String> toEnable = new ArrayList<>();
      for (Candidate c : candidates) {
        if (!c.enabled()) toEnable.add(c.id());
      }
      if (!toEnable.isEmpty()) {
        setEnabledBatch(toEnable, true, actorUserId);
        temporarilyEnabledIds.addAll(toEnable);
        alertService.refreshTargets();
        status.refreshTopology();
      }
      String chosenSilent = null;
      if (silentFloor >= 1 && silentFloor <= 10) {
        String preferred = String.format("DEV-A-F%02d-A-01", silentFloor);
        for (Candidate c : candidates) {
          if (c.code().equals(preferred)) { chosenSilent = c.code(); break; }
        }
        if (chosenSilent == null) {
          for (Candidate c : candidates) {
            if (c.floor() == silentFloor) { chosenSilent = c.code(); break; }
          }
        }
      }
      this.silentCode = chosenSilent;
      try {
        for (Candidate c : candidates) {
          boolean autoAck = !c.code().equals(chosenSilent);
          VirtualDevice dev = new VirtualDevice(c.code(), autoAck);
          dev.connectAndStart();
          active.put(c.code(), dev);
        }
      } catch (Exception e) {
        stopLocked(actorUserId);
        throw e;
      }
      status.connectivityChanged();
      return statsLocked();
    }
  }

  int stop() {
    return stop(null);
  }

  int stop(String actorUserId) {
    synchronized (lock) {
      return stopLocked(actorUserId);
    }
  }

  /** Stops virtual fleet devices without modifying device enabled flags (used after FACTORY DB reset). */
  void stopWithoutRestoringFlags() {
    synchronized (lock) {
      for (VirtualDevice d : active.values()) {
        d.close();
      }
      active.clear();
      silentCode = null;
      temporarilyEnabledIds.clear();
    }
  }

  String silentCode() { return silentCode; }

  int activeCount() {
    synchronized (lock) {
      return active.size();
    }
  }

  ObjectNode stats() {
    synchronized (lock) {
      return statsLocked();
    }
  }

  private ObjectNode statsLocked() {
    int online = 0;
    for (VirtualDevice d : active.values()) {
      if (d.isRunning()) online++;
    }
    ObjectNode o = Json.obj();
    o.put("ok", true);
    o.put("running", !active.isEmpty());
    o.put("deviceCount", active.size());
    o.put("online", online);
    if (silentCode == null) o.putNull("silentCode"); else o.put("silentCode", silentCode);
    o.put("silentCount", silentCode == null ? 0 : 1);
    o.put("pushesReceived", pushesReceived.get());
    o.put("acksSent", acksSent.get());
    return o;
  }

  private int stopLocked(String actorUserId) {
    int stopped = active.size();
    for (VirtualDevice d : active.values()) {
      d.close();
    }
    active.clear();
    silentCode = null;
    if (!temporarilyEnabledIds.isEmpty()) {
      try {
        setEnabledBatch(new ArrayList<>(temporarilyEnabledIds), false, actorUserId);
        alertService.refreshTargets();
        status.refreshTopology();
      } catch (SQLException e) {
        LOG.warn("failed restoring demo device enabled flags: {}", e.toString());
      }
      temporarilyEnabledIds.clear();
    }
    status.connectivityChanged();
    return stopped;
  }

  private record Candidate(String id, String code, int floor, boolean enabled) {}

  private List<Candidate> pickCandidates(int count, int silentFloor) throws SQLException {
    List<Candidate> all = new ArrayList<>();
    try (Connection c = db.open();
         PreparedStatement ps = c.prepareStatement(
             "SELECT d.id, d.device_code, f.floor_number, d.enabled "
                 + "FROM devices d JOIN floors f ON f.id=d.floor_id "
                 + "WHERE d.device_code LIKE 'DEV-A-F%' "
                 + "ORDER BY CASE WHEN f.floor_number=? THEN 0 WHEN f.floor_number=1 THEN 1 ELSE 2 END, "
                 + "f.floor_number, d.device_code")) {
      ps.setInt(1, silentFloor > 0 ? silentFloor : 1);
      try (ResultSet rs = ps.executeQuery()) {
        while (rs.next()) {
          String code = rs.getString(2);
          if (RESERVED_REAL_DEVICES.contains(code)) continue;
          all.add(new Candidate(rs.getString(1), code, rs.getInt(3), rs.getInt(4) == 1));
          if (all.size() >= count) break;
        }
      }
    }
    return all;
  }

  private void setEnabledBatch(List<String> ids, boolean enabled, String actorUserId) throws SQLException {
    try (Connection c = db.open()) {
      db.beginWrite(c);
      try (PreparedStatement ps = c.prepareStatement("UPDATE devices SET enabled=? WHERE id=?")) {
        for (String id : ids) {
          ps.setInt(1, enabled ? 1 : 0);
          ps.setString(2, id);
          ps.addBatch();
        }
        ps.executeBatch();
        AuditRepo.insertOn(c, new AuditEvent(
            UUID.randomUUID().toString(),
            clock.instant(),
            actorUserId,
            enabled ? "FLEET_DEVICES_ENABLED" : "FLEET_DEVICES_RESTORED",
            buildingId,
            "OK",
            null,
            Json.write(Json.obj().put("count", ids.size()).put("enabled", enabled))));
        try (var s = c.createStatement()) { s.execute("COMMIT"); }
      } catch (SQLException | RuntimeException e) {
        try (var s = c.createStatement()) { s.execute("ROLLBACK"); } catch (SQLException ignored) {}
        throw e;
      }
    }
  }

  private final class VirtualDevice {
    private final String code;
    private final boolean autoAck;
    private final FrameCodec codec = new FrameCodecImpl();
    private final Object writeLock = new Object();
    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile SSLSocket socket;
    private volatile String deviceId;

    VirtualDevice(String code, boolean autoAck) {
      this.code = code;
      this.autoAck = autoAck;
    }

    boolean isRunning() { return running.get(); }

    void connectAndStart() throws Exception {
      SSLSocket s = (SSLSocket) ssl.getSocketFactory().createSocket("127.0.0.1", tlsPort);
      try {
        s.setTcpNoDelay(true);
        s.setSoTimeout(15_000);
        s.startHandshake();
        InputStream in = s.getInputStream();
        OutputStream out = s.getOutputStream();

        write(out, "HELLO", null, Json.obj().put("clientType", "DEVICE").put("deviceId", code)
            .set("supportedVersions", Json.MAPPER.createArrayNode().add(Protocol.VERSION)));
        Envelope sh = codec.readFrame(in);
        if (!"SERVER_HELLO".equals(sh.type())) throw new IOException("expected SERVER_HELLO");

        write(out, "AUTH_DEVICE", null, Json.obj().put("deviceCode", code).put("credential", DEMO_DEVICE_SECRET));
        Envelope ar = codec.readFrame(in);
        if (!"AUTH_RESULT".equals(ar.type()) || !ar.payload().path("ok").asBoolean(false)) {
          throw new IOException("virtual fleet auth rejected for " + code + ": " + ar.payload().path("code").asText());
        }
        this.deviceId = ar.payload().path("deviceId").asText(code);
        this.socket = s;
        s.setSoTimeout(0);
        running.set(true);
        executor.execute(() -> readLoop(s, in, out));
      } catch (Throwable t) {
        running.set(false);
        this.socket = null;
        try { s.close(); } catch (IOException ignored) { }
        throw t;
      }
    }

    private void readLoop(SSLSocket s, InputStream in, OutputStream out) {
      try {
        while (running.get() && !s.isClosed()) {
          Envelope env = codec.readFrame(in);
          switch (env.type()) {
            case "HEARTBEAT" -> write(out, "HEARTBEAT_ACK", env.messageId(),
                Json.obj().put("deviceId", deviceId).put("receivedAt", Instant.now().toString()));
            case "ALERT_PUSH" -> {
              pushesReceived.incrementAndGet();
              if (autoAck) {
                JsonNode p = env.payload();
                write(out, "ACK_RECEIVED", env.messageId(), Json.obj()
                    .put("alertId", p.path("alertId").asText())
                    .put("deliveryId", p.path("deliveryId").asText())
                    .put("revision", p.path("revision").asInt())
                    .put("deviceId", deviceId)
                    .put("ackAt", Instant.now().toString()));
                acksSent.incrementAndGet();
              }
            }
            case "CANCEL_PUSH" -> {
              JsonNode p = env.payload();
              if (p.hasNonNull("deliveryId")) {
                write(out, "ACK_CANCEL", env.messageId(), Json.obj()
                    .put("alertId", p.path("alertId").asText())
                    .put("deliveryId", p.path("deliveryId").asText())
                    .put("revision", p.path("revision").asInt())
                    .put("deviceId", deviceId)
                    .put("ackAt", Instant.now().toString()));
              }
            }
            default -> { /* ignore COMMAND_RESULT / SYNC_RESULT etc */ }
          }
        }
      } catch (Exception ignored) {
        // stopped or server closed
      } finally {
        running.set(false);
        try { s.close(); } catch (IOException ignored) { }
      }
    }

    private void write(OutputStream out, String type, String corr, JsonNode payload) throws Exception {
      synchronized (writeLock) {
        codec.writeFrame(out, new Envelope(Protocol.VERSION, type, "vf-" + UUID.randomUUID(), corr,
            Instant.now().toString(), payload));
      }
    }

    void close() {
      running.set(false);
      SSLSocket s = socket;
      if (s != null) {
        try { s.close(); } catch (IOException ignored) {}
      }
    }
  }
}
