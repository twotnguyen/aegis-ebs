package aegis.server;

import aegis.persistence.DbDialect;
import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;

/**
 * Active-Standby 2-node HA Standby replication agent.
 *
 * <p>Dials Primary over pinned TLS, authenticates via {@code HA_AUTH}, receives
 * {@code HA_HEARTBEAT} and {@code HA_SNAPSHOT} frames, verifies snapshot SHA-256,
 * and atomically replaces {@code config.dbFile()} while cleaning stale SQLite
 * {@code -wal}/{@code -shm} sidecars. If the Primary link drops or stays silent
 * beyond {@code config.haFailoverMs()}, triggers auto-promotion exactly once.
 */
final class HaStandbyAgent {
  private static final Logger LOG = LoggerFactory.getLogger(HaStandbyAgent.class);

  private final ServerConfig config;
  private final Clock clock;
  private final BooleanSupplier onPromote;
  private final AtomicBoolean running = new AtomicBoolean(false);
  private final AtomicBoolean promoted = new AtomicBoolean(false);
  private final AtomicLong snapshotsReceived = new AtomicLong();
  private final AtomicLong highestSeenEpoch = new AtomicLong(0L);
  private final AtomicLong staleEpochRejections = new AtomicLong(0L);

  private volatile SSLSocket activeSocket;
  private volatile Instant lastSyncAt;
  private volatile Instant lastHeartbeatAt;
  private volatile String lastAuditHeadHash;
  private volatile boolean authRejected;
  private volatile boolean tlsError;
  private volatile boolean staleEpochRejected;
  private volatile boolean everAuthenticated;
  private volatile Thread workerThread;

  private static final class StaleEpochException extends IOException {
    StaleEpochException(String message) { super(message); }
  }

  HaStandbyAgent(ServerConfig config, Clock clock, BooleanSupplier onPromote) {
    this.config = Objects.requireNonNull(config);
    this.clock = Objects.requireNonNull(clock);
    this.onPromote = Objects.requireNonNull(onPromote);
    long persisted = loadPersistedEpochIfPresent();
    if (persisted > 0L) {
      this.highestSeenEpoch.set(persisted);
    }
  }

  private long loadPersistedEpochIfPresent() {
    if (config.dbDialect() != DbDialect.SQLITE || config.dbFile() == null || !Files.exists(config.dbFile())) {
      return 0L;
    }
    try {
      if (Files.size(config.dbFile()) == 0L) return 0L;
    } catch (IOException e) {
      return 0L;
    }
    Properties props = new Properties();
    props.setProperty("open_mode", "1"); // SQLITE_OPEN_READONLY
    long count = 0L;
    long maxPayloadEpoch = 0L;
    try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + config.dbFile().toAbsolutePath(), props);
         PreparedStatement ps = c.prepareStatement(
             "SELECT payload_json FROM audit_events WHERE action = 'HA_PROMOTED' AND scope = ?")) {
      ps.setString(1, config.buildingId());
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
      if (count == 0L && maxPayloadEpoch == 0L) return 0L;
      long epoch = Math.max(1L + count, maxPayloadEpoch);
      LOG.info("HA standby reloaded persisted epoch={} from {}", epoch, config.dbFile());
      return epoch;
    } catch (SQLException e) {
      LOG.debug("HA standby could not read persisted epoch from {} (treating as 0): {}",
          config.dbFile(), e.toString());
      return 0L;
    }
  }

  void start(Executor executor) {
    if (!running.compareAndSet(false, true)) return;
    executor.execute(this::runLoop);
  }

  Instant lastSyncAt() { return lastSyncAt; }
  Instant lastHeartbeatAt() { return lastHeartbeatAt; }
  String lastAuditHeadHash() { return lastAuditHeadHash; }
  long snapshotsReceived() { return snapshotsReceived.get(); }
  long highestSeenEpoch() { return highestSeenEpoch.get(); }
  long staleEpochRejections() { return staleEpochRejections.get(); }
  boolean isAuthRejected() { return authRejected; }
  boolean isTlsError() { return tlsError; }
  boolean isStaleEpochRejected() { return staleEpochRejected; }
  boolean everAuthenticated() { return everAuthenticated; }

  private void acceptEpochOrReject(long epoch, String frameKind, String primaryHost, int primaryPort)
      throws StaleEpochException {
    long prev = highestSeenEpoch.get();
    if (epoch < 1L || epoch < prev) {
      staleEpochRejected = true;
      staleEpochRejections.incrementAndGet();
      LOG.warn("HA standby rejected stale {} from {}:{} with epoch={} < highestSeenEpoch={} "
          + "(stale-leader hijack prevented)", frameKind, primaryHost, primaryPort, epoch, prev);
      throw new StaleEpochException("stale HA epoch " + epoch + " < " + prev + " in " + frameKind);
    }
    highestSeenEpoch.accumulateAndGet(epoch, Math::max);
    staleEpochRejected = false;
  }

  private SSLContext buildClientContext() throws Exception {
    Path trustPath = config.truststore() != null ? config.truststore() : config.keystore();
    String trustPass = (config.truststore() != null && config.truststorePassword() != null)
        ? config.truststorePassword() : config.keystorePassword();
    Path clientKs = Files.exists(config.keystore()) ? config.keystore() : null;
    return TlsGateway.clientContext(trustPath, trustPass, clientKs, config.keystorePassword());
  }

  private void runLoop() {
    workerThread = Thread.currentThread();
    SSLContext ssl;
    try {
      ssl = buildClientContext();
    } catch (Exception e) {
      LOG.error("HA standby TLS context init failed: {}", e.toString());
      return;
    }

    String primaryHost = config.haPrimaryHost();
    int primaryPort = config.haPrimaryPort();
    long failoverMs = config.haFailoverMs();
    long lastContactMs = clock.millis();

    while (running.get() && !promoted.get()) {
      boolean rejectedThisAttempt = false;
      boolean tlsErrorThisAttempt = false;
      try {
        SSLSocket sock = (SSLSocket) ssl.getSocketFactory().createSocket();
        this.activeSocket = sock;
        try {
          int connectTimeout = (int) Math.min(Math.max(500L, failoverMs), 5_000L);
          sock.connect(new InetSocketAddress(primaryHost, primaryPort), connectTimeout);
          sock.setTcpNoDelay(true);
          sock.setSoTimeout((int) Math.min(Math.max(500L, failoverMs), Integer.MAX_VALUE));
          SSLParameters params = sock.getSSLParameters();
          params.setEndpointIdentificationAlgorithm("HTTPS");
          sock.setSSLParameters(params);
          sock.startHandshake();

          DataOutputStream out = new DataOutputStream(new BufferedOutputStream(sock.getOutputStream()));
          DataInputStream in = new DataInputStream(new BufferedInputStream(sock.getInputStream(), 32_768));

          byte[] authJson = Json.write(Json.obj()
              .put("secret", config.haSecret() == null ? "" : config.haSecret()))
              .getBytes(StandardCharsets.UTF_8);
          out.writeByte(HaReplicationServer.FRAME_AUTH);
          out.writeInt(authJson.length);
          out.write(authJson);
          out.writeLong(0L);
          out.flush();

          byte respType = in.readByte();
          int respHeaderLen = in.readInt();
          if (respHeaderLen < 0 || respHeaderLen > HaReplicationServer.MAX_HEADER_BYTES) {
            throw new IOException("invalid HA auth header length: " + respHeaderLen);
          }
          byte[] respHeaderBytes = new byte[respHeaderLen];
          in.readFully(respHeaderBytes);
          long respBodyLen = in.readLong();
          if (respBodyLen != 0L) {
            throw new IOException("unexpected HA auth body length: " + respBodyLen);
          }
          if (respType != HaReplicationServer.FRAME_AUTH_OK) {
            authRejected = true;
            rejectedThisAttempt = true;
            LOG.error("HA standby authentication rejected by primary {}:{} (will NOT promote on auth failure)",
                primaryHost, primaryPort);
            return; // misconfigured secret: do NOT split-brain promote
          }

          JsonNode authHeader = Json.MAPPER.readTree(respHeaderBytes);
          acceptEpochOrReject(authHeader.path("epoch").asLong(0L), "HA_AUTH_OK", primaryHost, primaryPort);

          authRejected = false;
          tlsError = false;
          everAuthenticated = true;
          lastContactMs = clock.millis();
          LOG.info("HA standby connected to primary {}:{} (epoch={})",
              primaryHost, primaryPort, highestSeenEpoch.get());

          while (running.get() && !promoted.get()) {
            byte type = in.readByte();
            int headerLen = in.readInt();
            if (headerLen < 0 || headerLen > HaReplicationServer.MAX_HEADER_BYTES) {
              throw new IOException("invalid HA header length: " + headerLen);
            }
            byte[] headerBytes = new byte[headerLen];
            in.readFully(headerBytes);
            long bodyLen = in.readLong();
            if (bodyLen < 0 || bodyLen > HaReplicationServer.MAX_BODY_BYTES) {
              throw new IOException("invalid HA body length: " + bodyLen);
            }
            JsonNode header = Json.MAPPER.readTree(headerBytes);

            if (type == HaReplicationServer.FRAME_HEARTBEAT) {
              acceptEpochOrReject(header.path("epoch").asLong(0L), "HA_HEARTBEAT", primaryHost, primaryPort);
              lastContactMs = clock.millis();
              lastHeartbeatAt = clock.instant();
              String head = header.path("auditHeadHash").asText(null);
              if (head != null && !head.isBlank()) lastAuditHeadHash = head;
              skipExact(in, bodyLen);
            } else if (type == HaReplicationServer.FRAME_SNAPSHOT) {
              acceptEpochOrReject(header.path("epoch").asLong(0L), "HA_SNAPSHOT", primaryHost, primaryPort);
              receiveSnapshot(in, header, bodyLen);
              lastContactMs = clock.millis();
            } else {
              throw new IOException("unexpected HA frame type: " + (type & 0xFF));
            }
          }
        } finally {
          this.activeSocket = null;
          try { sock.close(); } catch (IOException ignored) { }
        }
      } catch (StaleEpochException e) {
        if (!running.get() || promoted.get()) return;
        // Do NOT reset lastContactMs on a stale returning Primary; close socket and retry.
      } catch (SSLException e) {
        if (!running.get() || promoted.get()) return;
        tlsError = true;
        tlsErrorThisAttempt = true;
        // TLS trust/SAN/EKU misconfiguration is NOT a Primary crash: never advance failover
        // promotion or split-brain alongside a live Primary (P1-1).
        LOG.error("HA standby TLS verification failed against {}:{} — will NOT split-brain promote: {}",
            primaryHost, primaryPort, e.toString());
        lastContactMs = clock.millis();
      } catch (Exception e) {
        if (!running.get() || promoted.get() || rejectedThisAttempt) return;
        LOG.debug("HA primary link interrupted ({}:{}): {}", primaryHost, primaryPort, e.toString());
      }

      if (!running.get() || promoted.get()) return;

      // Never auto-promote if we have never authenticated to Primary or on TLS failure,
      // and on SQLite require at least one applied snapshot or an existing replicated DB file (P1-1).
      if (tlsErrorThisAttempt || !everAuthenticated) {
        lastContactMs = clock.millis();
        long backoffMs = tlsErrorThisAttempt ? Math.min(1_000L, failoverMs) : 250L;
        try {
          Thread.sleep(backoffMs);
        } catch (InterruptedException ie) {
          Thread.currentThread().interrupt();
          return;
        }
        continue;
      }

      boolean hasSqliteState = config.dbDialect() != DbDialect.SQLITE
          || snapshotsReceived.get() > 0
          || (config.dbFile() != null && Files.exists(config.dbFile()));
      long silentMs = clock.millis() - lastContactMs;
      if (hasSqliteState && silentMs >= failoverMs) {
        if (triggerPromotion(silentMs)) {
          return;
        }
        // Promotion was fenced (e.g. active leader still holds PostgreSQL advisory lock):
        // stay in STANDBY, back off briefly, and either reconnect to Primary or retry once lock frees.
        long fenceBackoffMs = Math.min(200L, Math.max(50L, failoverMs / 3));
        try {
          Thread.sleep(fenceBackoffMs);
        } catch (InterruptedException ie) {
          Thread.currentThread().interrupt();
          return;
        }
        continue;
      }
      long sleepMs = Math.min(200L, Math.max(25L, failoverMs - silentMs));
      try {
        Thread.sleep(sleepMs);
      } catch (InterruptedException ie) {
        Thread.currentThread().interrupt();
        return;
      }
    }
  }

  private void receiveSnapshot(DataInputStream in, JsonNode header, long bodyLen) throws Exception {
    String expectedSha = header.path("sha256").asText("");
    Path target = config.dbFile().toAbsolutePath();
    Path parent = target.getParent() != null ? target.getParent() : Path.of(".");
    Files.createDirectories(parent);
    Path tmpFile = parent.resolve(target.getFileName() + ".ha-recv-" + UUID.randomUUID() + ".tmp");

    MessageDigest md = MessageDigest.getInstance("SHA-256");
    byte[] buf = new byte[32_768];
    try {
      try (OutputStream out = new BufferedOutputStream(Files.newOutputStream(tmpFile), 32_768)) {
        long remaining = bodyLen;
        while (remaining > 0) {
          int n = in.read(buf, 0, (int) Math.min(buf.length, remaining));
          if (n < 0) throw new IOException("truncated HA snapshot stream");
          md.update(buf, 0, n);
          out.write(buf, 0, n);
          remaining -= n;
        }
        out.flush();
      }
      try {
        Files.setPosixFilePermissions(tmpFile, PosixFilePermissions.fromString("rw-------"));
      } catch (UnsupportedOperationException ignored) {
        // non-POSIX filesystem
      }

      String actualSha = HexFormat.of().formatHex(md.digest());
      if (!expectedSha.equalsIgnoreCase(actualSha)) {
        LOG.error("HA snapshot SHA-256 mismatch: expected={} actual={}", expectedSha, actualSha);
        Files.deleteIfExists(tmpFile);
        return;
      }

      deleteSidecars(target);
      try {
        Files.move(tmpFile, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
      } catch (AtomicMoveNotSupportedException e) {
        Files.move(tmpFile, target, StandardCopyOption.REPLACE_EXISTING);
      }
      deleteSidecars(target);

      lastSyncAt = clock.instant();
      String head = header.path("auditHeadHash").asText(null);
      if (head != null && !head.isBlank()) lastAuditHeadHash = head;
      long count = snapshotsReceived.incrementAndGet();
      LOG.info("HA standby applied snapshot #{} ({} bytes, sha256={}..., head={}...)",
          count, bodyLen, actualSha.substring(0, 12),
          lastAuditHeadHash == null ? "-" : lastAuditHeadHash.substring(0, Math.min(12, lastAuditHeadHash.length())));
    } catch (Exception e) {
      try { Files.deleteIfExists(tmpFile); } catch (IOException ignored) { }
      throw e;
    }
  }

  private static void deleteSidecars(Path dbFile) {
    try { Files.deleteIfExists(Path.of(dbFile.toString() + "-wal")); } catch (IOException ignored) { }
    try { Files.deleteIfExists(Path.of(dbFile.toString() + "-shm")); } catch (IOException ignored) { }
  }

  private static void skipExact(DataInputStream in, long bytes) throws IOException {
    byte[] discard = new byte[4096];
    long rem = bytes;
    while (rem > 0) {
      int n = in.read(discard, 0, (int) Math.min(discard.length, rem));
      if (n < 0) throw new IOException("unexpected EOF skipping HA frame body");
      rem -= n;
    }
  }

  private boolean triggerPromotion(long silentMs) {
    if (!running.get() || promoted.get()) return false;
    LOG.warn("HA primary silent/unreachable for {}ms (>= {}ms) — initiating STANDBY -> PROMOTED failover",
        silentMs, config.haFailoverMs());
    if (onPromote.getAsBoolean()) {
      promoted.set(true);
      running.set(false);
      return true;
    }
    return false;
  }

  void stop() {
    running.set(false);
    SSLSocket s = activeSocket;
    if (s != null) {
      try { s.close(); } catch (IOException ignored) { }
    }
    Thread t = workerThread;
    if (t != null) t.interrupt();
  }
}
