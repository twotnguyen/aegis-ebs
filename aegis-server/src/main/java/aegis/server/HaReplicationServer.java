package aegis.server;

import aegis.persistence.AuditRepo;
import aegis.persistence.Db;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Active-Standby 2-node HA Primary replication server over a pure-Java TLS socket.
 *
 * <p>Wire framing (length-prefixed binary over TLS):
 * {@code byte type | int headerLen | byte[headerLen] utf8Json | long bodyLen | byte[bodyLen]}.
 * Authenticates standby peers with constant-time {@link MessageDigest#isEqual} on {@code haSecret},
 * emits {@code HA_HEARTBEAT} every 1s, and streams consistent SQLite snapshots created via
 * {@code VACUUM INTO <tmp>} + SHA-256 on standby connect and debounced (~300ms) after state commits.
 */
final class HaReplicationServer {
  private static final Logger LOG = LoggerFactory.getLogger(HaReplicationServer.class);

  static final byte FRAME_AUTH = 1;
  static final byte FRAME_AUTH_OK = 2;
  static final byte FRAME_AUTH_ERR = 3;
  static final byte FRAME_HEARTBEAT = 4;
  static final byte FRAME_SNAPSHOT = 5;
  static final int MAX_HEADER_BYTES = 64 * 1024;
  static final long MAX_BODY_BYTES = 256L * 1024 * 1024;
  static final long HEARTBEAT_MS = 1_000L;
  static final long SNAPSHOT_DEBOUNCE_MS = 300L;
  static final int MAX_HA_CONNECTIONS = 8;

  private final ServerConfig config;
  private final Db db;
  private final AuditRepo auditRepo;
  private final Executor ioExecutor;
  private final ScheduledExecutorService timers;
  private final Clock clock;
  private final long epoch;
  private final List<StandbyPeer> peers = new CopyOnWriteArrayList<>();
  private final Object snapshotLock = new Object();
  private final AuthRateLimiter authLimiter = AuthRateLimiter.defaults();
  private final AtomicInteger activeConnections = new AtomicInteger(0);
  private final AtomicBoolean running = new AtomicBoolean(false);
  private final AtomicBoolean snapshotDirty = new AtomicBoolean(false);
  private final AtomicBoolean snapshotScheduled = new AtomicBoolean(false);
  private final AtomicLong snapshotsSent = new AtomicLong();

  private volatile SSLServerSocket serverSocket;
  private volatile ScheduledFuture<?> heartbeatTask;
  private volatile long authTimeoutMs = 5_000L;

  private static final class StandbyPeer {
    final SSLSocket socket;
    final DataOutputStream out;
    final ReentrantLock writeLock = new ReentrantLock();
    final AtomicBoolean closed = new AtomicBoolean(false);

    StandbyPeer(SSLSocket socket) throws IOException {
      this.socket = socket;
      this.out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream(), 32_768));
    }

    void sendControl(byte type, ObjectNode header) throws IOException {
      byte[] json = Json.write(header).getBytes(StandardCharsets.UTF_8);
      writeLock.lock();
      try {
        out.writeByte(type);
        out.writeInt(json.length);
        out.write(json);
        out.writeLong(0L);
        out.flush();
      } finally {
        writeLock.unlock();
      }
    }

    /** Non-blocking heartbeat attempt: skips if a snapshot is currently streaming on this socket (P1-3). */
    boolean trySendHeartbeat(ObjectNode header) throws IOException {
      if (!writeLock.tryLock()) return false;
      try {
        byte[] json = Json.write(header).getBytes(StandardCharsets.UTF_8);
        out.writeByte(FRAME_HEARTBEAT);
        out.writeInt(json.length);
        out.write(json);
        out.writeLong(0L);
        out.flush();
        return true;
      } finally {
        writeLock.unlock();
      }
    }

    void sendSnapshot(ObjectNode header, Path file, long fileSize) throws IOException {
      byte[] json = Json.write(header).getBytes(StandardCharsets.UTF_8);
      byte[] buf = new byte[32_768];
      writeLock.lock();
      try {
        out.writeByte(FRAME_SNAPSHOT);
        out.writeInt(json.length);
        out.write(json);
        out.writeLong(fileSize);
        long remaining = fileSize;
        try (InputStream fis = new BufferedInputStream(Files.newInputStream(file), 32_768)) {
          while (remaining > 0) {
            int n = fis.read(buf, 0, (int) Math.min(buf.length, remaining));
            if (n < 0) throw new IOException("unexpected EOF reading HA snapshot file");
            out.write(buf, 0, n);
            remaining -= n;
          }
        }
        out.flush();
      } finally {
        writeLock.unlock();
      }
    }

    void close() {
      if (closed.compareAndSet(false, true)) {
        try { socket.close(); } catch (IOException ignored) { }
      }
    }
  }

  HaReplicationServer(ServerConfig config, Db db, AuditRepo auditRepo,
                      Executor ioExecutor, ScheduledExecutorService timers, Clock clock) {
    this(config, db, auditRepo, ioExecutor, timers, clock,
        loadPersistedHaEpochUnchecked(db, config.buildingId()));
  }

  HaReplicationServer(ServerConfig config, Db db, AuditRepo auditRepo,
                      Executor ioExecutor, ScheduledExecutorService timers, Clock clock,
                      long epoch) {
    this.config = Objects.requireNonNull(config);
    this.db = Objects.requireNonNull(db);
    this.auditRepo = Objects.requireNonNull(auditRepo);
    this.ioExecutor = Objects.requireNonNull(ioExecutor);
    this.timers = Objects.requireNonNull(timers);
    this.clock = Objects.requireNonNull(clock);
    if (epoch < 1L) throw new IllegalArgumentException("HA epoch must be >= 1, got: " + epoch);
    this.epoch = epoch;
  }

  /**
   * Computes the monotonic persisted HA epoch from durable {@code audit_events}:
   * {@code max(1 + count(HA_PROMOTED), max(payload.epoch))}. Starts at {@code 1} on a fresh DB
   * and advances monotonically across promotions and restarts.
   */
  static long loadPersistedHaEpoch(Db db, String buildingId) throws SQLException {
    long count = 0L;
    long maxPayloadEpoch = 0L;
    try (Connection c = db.open();
         PreparedStatement ps = c.prepareStatement(
             "SELECT payload_json FROM audit_events WHERE action = 'HA_PROMOTED' AND scope = ?")) {
      ps.setString(1, buildingId);
      try (ResultSet rs = ps.executeQuery()) {
        while (rs.next()) {
          count++;
          String raw = rs.getString(1);
          if (raw != null && !raw.isBlank()) {
            try {
              long ep = Json.MAPPER.readTree(raw).path("epoch").asLong(0L);
              if (ep > maxPayloadEpoch) maxPayloadEpoch = ep;
            } catch (Exception ignored) {
              // tolerate legacy HA_PROMOTED rows without numeric epoch
            }
          }
        }
      }
    }
    return Math.max(1L + count, maxPayloadEpoch);
  }

  private static long loadPersistedHaEpochUnchecked(Db db, String buildingId) {
    try {
      return loadPersistedHaEpoch(db, buildingId);
    } catch (SQLException e) {
      LOG.warn("Failed to read persisted HA epoch from audit_events (defaulting to 1): {}", e.toString());
      return 1L;
    }
  }

  long epoch() { return epoch; }

  int start() throws Exception {
    SSLContext ctx = TlsGateway.sslContext(config);
    InetAddress bindAddr = (config.tlsBindHost() == null || config.tlsBindHost().isBlank())
        ? null : InetAddress.getByName(config.tlsBindHost());
    SSLServerSocket ss = (SSLServerSocket) ctx.getServerSocketFactory()
        .createServerSocket(config.haPort(), 16, bindAddr);
    ss.setNeedClientAuth(config.requireMtls());
    this.serverSocket = ss;
    this.running.set(true);

    CountDownLatch ready = new CountDownLatch(1);
    ioExecutor.execute(() -> acceptLoop(ready));
    try {
      ready.await(5, TimeUnit.SECONDS);
    } catch (InterruptedException ie) {
      Thread.currentThread().interrupt();
    }
    this.heartbeatTask = timers.scheduleAtFixedRate(
        this::scheduleHeartbeatDispatch, HEARTBEAT_MS, HEARTBEAT_MS, TimeUnit.MILLISECONDS);
    LOG.info("HA primary replication listening on TLS {}:{} (epoch={})",
        bindAddr == null ? "*" : bindAddr.getHostAddress(), ss.getLocalPort(), epoch);
    return ss.getLocalPort();
  }

  private void scheduleHeartbeatDispatch() {
    if (!running.get() || peers.isEmpty()) return;
    try {
      ioExecutor.execute(this::sendHeartbeats);
    } catch (RejectedExecutionException ignored) {
      // shutting down
    }
  }

  int port() {
    SSLServerSocket ss = serverSocket;
    return ss == null ? -1 : ss.getLocalPort();
  }

  int connectedStandbys() { return peers.size(); }

  int activeConnections() { return activeConnections.get(); }

  void setAuthTimeoutMsForTest(long timeoutMs) {
    this.authTimeoutMs = Math.max(100L, timeoutMs);
  }

  long snapshotsSent() { return snapshotsSent.get(); }

  /** Schedules a debounced (~300ms) consistent snapshot stream to all connected standbys. */
  void notifyStateChanged() {
    if (!running.get() || !db.isSqlite() || peers.isEmpty()) return;
    snapshotDirty.set(true);
    scheduleDebouncedSnapshot();
  }

  private void scheduleDebouncedSnapshot() {
    if (!running.get()) return;
    if (snapshotScheduled.compareAndSet(false, true)) {
      try {
        timers.schedule(() -> ioExecutor.execute(this::runDebouncedSnapshot),
            SNAPSHOT_DEBOUNCE_MS, TimeUnit.MILLISECONDS);
      } catch (java.util.concurrent.RejectedExecutionException ignored) {
        snapshotScheduled.set(false);
      }
    }
  }

  private void runDebouncedSnapshot() {
    try {
      while (running.get() && snapshotDirty.compareAndSet(true, false)) {
        if (peers.isEmpty()) return;
        broadcastSnapshot(List.copyOf(peers));
      }
    } finally {
      snapshotScheduled.set(false);
      if (running.get() && snapshotDirty.get() && !peers.isEmpty()) {
        scheduleDebouncedSnapshot();
      }
    }
  }

  private void acceptLoop(CountDownLatch ready) {
    ready.countDown();
    while (running.get()) {
      SSLSocket socket = null;
      try {
        socket = (SSLSocket) serverSocket.accept();
        if (activeConnections.incrementAndGet() > MAX_HA_CONNECTIONS) {
          activeConnections.decrementAndGet();
          LOG.warn("HA connection cap {} reached; rejecting {}", MAX_HA_CONNECTIONS,
              socket.getRemoteSocketAddress());
          socket.close();
          continue;
        }
        SSLSocket accepted = socket;
        try {
          ioExecutor.execute(() -> handleStandby(accepted));
        } catch (RejectedExecutionException e) {
          activeConnections.decrementAndGet();
          accepted.close();
        }
      } catch (IOException e) {
        if (socket != null) {
          try { socket.close(); } catch (IOException ignored) { }
        }
        SSLServerSocket ss = serverSocket;
        if (!running.get() || ss == null || ss.isClosed()) return;
        LOG.warn("HA accept failed (continuing): {}", e.toString());
        try { Thread.sleep(50); } catch (InterruptedException ie) {
          Thread.currentThread().interrupt();
          return;
        }
      }
    }
  }

  private void handleStandby(SSLSocket socket) {
    StandbyPeer peer = null;
    long timeoutMs = this.authTimeoutMs;
    AtomicBoolean authDone = new AtomicBoolean(false);
    ScheduledFuture<?> authDeadline = null;
    try {
      authDeadline = timers.schedule(() -> {
        if (!authDone.get()) {
          LOG.warn("HA pre-auth/TLS handshake deadline ({}ms) exceeded for {}; closing socket",
              timeoutMs, socket.getRemoteSocketAddress());
          try { socket.close(); } catch (IOException ignored) { }
        }
      }, timeoutMs, TimeUnit.MILLISECONDS);
      socket.setUseClientMode(false);
      socket.setTcpNoDelay(true);
      socket.setSoTimeout((int) Math.min(timeoutMs, Integer.MAX_VALUE));
      socket.startHandshake();

      InputStream rawIn = socket.getInputStream();
      DataInputStream in = new DataInputStream(new BufferedInputStream(
          new DeadlineInputStream(socket, rawIn, timeoutMs)));
      byte frameType = in.readByte();
      int headerLen = in.readInt();
      if (frameType != FRAME_AUTH || headerLen < 0 || headerLen > MAX_HEADER_BYTES) {
        sendAuthErrorAndClose(socket, "BAD_FRAME");
        return;
      }
      byte[] headerBytes = new byte[headerLen];
      in.readFully(headerBytes);
      long bodyLen = in.readLong();
      if (bodyLen != 0L) {
        sendAuthErrorAndClose(socket, "BAD_FRAME");
        return;
      }
      InetAddress remoteIp = socket.getInetAddress();
      if (!authLimiter.allowed(remoteIp)) {
        LOG.warn("HA standby auth rate-limited from {}", socket.getRemoteSocketAddress());
        sendAuthErrorAndClose(socket, "RATE_LIMITED");
        return;
      }
      JsonNode authJson = Json.MAPPER.readTree(headerBytes);
      String providedSecret = authJson.path("secret").asText("");
      String expectedSecret = config.haSecret();
      boolean authed = expectedSecret != null && !expectedSecret.isBlank()
          && MessageDigest.isEqual(
              expectedSecret.getBytes(StandardCharsets.UTF_8),
              providedSecret.getBytes(StandardCharsets.UTF_8));
      if (!authed) {
        authLimiter.recordFailure(remoteIp);
        LOG.warn("HA standby auth rejected from {}", socket.getRemoteSocketAddress());
        sendAuthErrorAndClose(socket, "AUTH_FAILED");
        return;
      }

      authDone.set(true);
      if (authDeadline != null) authDeadline.cancel(false);

      peer = new StandbyPeer(socket);
      peer.sendControl(FRAME_AUTH_OK, Json.obj()
          .put("ok", true)
          .put("epoch", epoch)
          .put("buildingId", config.buildingId())
          .put("serverTime", Json.ts(clock.instant())));
      peers.add(peer);
      LOG.info("HA standby authenticated from {} (connected={})",
          socket.getRemoteSocketAddress(), peers.size());

      // Immediately push a consistent initial snapshot so the standby is warm right away
      if (db.isSqlite()) {
        broadcastSnapshot(List.of(peer));
      } else {
        peer.sendControl(FRAME_HEARTBEAT, heartbeatPayload());
      }

      // Park reading until EOF/disconnect (standby sends no frames after HA_AUTH; use raw stream without deadline)
      socket.setSoTimeout(0);
      while (running.get() && !peer.closed.get()) {
        if (rawIn.read() < 0) break;
      }
    } catch (Exception e) {
      LOG.debug("HA standby connection ended: {}", e.toString());
    } finally {
      authDone.set(true);
      if (authDeadline != null) authDeadline.cancel(false);
      activeConnections.decrementAndGet();
      if (peer != null) {
        peers.remove(peer);
        peer.close();
      } else {
        try { socket.close(); } catch (IOException ignored) { }
      }
    }
  }

  private void sendAuthErrorAndClose(SSLSocket socket, String code) {
    try {
      DataOutputStream out = new DataOutputStream(socket.getOutputStream());
      byte[] json = Json.write(Json.obj().put("ok", false).put("code", code))
          .getBytes(StandardCharsets.UTF_8);
      out.writeByte(FRAME_AUTH_ERR);
      out.writeInt(json.length);
      out.write(json);
      out.writeLong(0L);
      out.flush();
    } catch (IOException ignored) {
      // peer already gone
    } finally {
      try { socket.close(); } catch (IOException ignored) { }
    }
  }

  private void sendHeartbeats() {
    if (!running.get() || peers.isEmpty()) return;
    ObjectNode hb = heartbeatPayload();
    for (StandbyPeer p : peers) {
      try {
        p.trySendHeartbeat(hb);
      } catch (IOException e) {
        peers.remove(p);
        p.close();
      }
    }
  }

  private ObjectNode heartbeatPayload() {
    String head = AuditRepo.GENESIS_HASH;
    try {
      head = auditRepo.headHash();
    } catch (Exception e) {
      LOG.debug("HA audit headHash read failed: {}", e.toString());
    }
    return Json.obj()
        .put("epoch", epoch)
        .put("auditHeadHash", head)
        .put("serverTime", Json.ts(clock.instant()));
  }

  private void broadcastSnapshot(List<StandbyPeer> targets) {
    if (targets.isEmpty() || !db.isSqlite() || !running.get()) return;
    synchronized (snapshotLock) {
      if (!running.get()) return;
      Path dbPath = config.dbFile().toAbsolutePath();
      Path parent = dbPath.getParent() != null ? dbPath.getParent() : Path.of(".");
      Path tmpSnap = parent.resolve(dbPath.getFileName() + ".ha-snap-" + UUID.randomUUID() + ".db");
      try {
        Files.deleteIfExists(tmpSnap);
        String headHash = AuditRepo.GENESIS_HASH;
        try (Connection c = db.open(); Statement s = c.createStatement()) {
          String escaped = tmpSnap.toAbsolutePath().toString().replace("'", "''");
          s.execute("VACUUM INTO '" + escaped + "'");
        }
        try {
          Files.setPosixFilePermissions(tmpSnap, PosixFilePermissions.fromString("rw-------"));
        } catch (UnsupportedOperationException ignored) {
          // non-POSIX filesystem (e.g. Windows)
        }
        try {
          headHash = auditRepo.headHash();
        } catch (Exception ignored) { }

        long size = Files.size(tmpSnap);
        String sha256 = sha256File(tmpSnap);
        ObjectNode header = Json.obj()
            .put("epoch", epoch)
            .put("sha256", sha256)
            .put("size", size)
            .put("auditHeadHash", headHash)
            .put("serverTime", Json.ts(clock.instant()));

        for (StandbyPeer p : targets) {
          if (p.closed.get()) continue;
          try {
            p.sendSnapshot(header, tmpSnap, size);
            snapshotsSent.incrementAndGet();
          } catch (IOException e) {
            LOG.debug("HA snapshot send failed: {}", e.toString());
            peers.remove(p);
            p.close();
          }
        }
      } catch (Exception e) {
        if (running.get()) {
          LOG.warn("HA VACUUM INTO snapshot failed: {}", e.toString());
        }
      } finally {
        try { Files.deleteIfExists(tmpSnap); } catch (IOException ignored) { }
      }
    }
  }

  static String sha256File(Path path) throws Exception {
    MessageDigest md = MessageDigest.getInstance("SHA-256");
    byte[] buf = new byte[32_768];
    try (InputStream in = new BufferedInputStream(Files.newInputStream(path), 32_768)) {
      int n;
      while ((n = in.read(buf)) >= 0) {
        if (n > 0) md.update(buf, 0, n);
      }
    }
    return HexFormat.of().formatHex(md.digest());
  }

  void stop() {
    running.set(false);
    if (heartbeatTask != null) heartbeatTask.cancel(true);
    for (StandbyPeer p : peers) p.close();
    peers.clear();
    SSLServerSocket ss = serverSocket;
    if (ss != null) {
      try { ss.close(); } catch (IOException ignored) { }
    }
  }
}
