package aegis.server;

import aegis.core.DeviceLocation;
import aegis.core.Grants;
import aegis.persistence.Alert;
import aegis.persistence.AlertRepo;
import aegis.persistence.AckKind;
import aegis.persistence.Delivery;
import aegis.persistence.DeliveryRepo;
import aegis.persistence.Device;
import aegis.persistence.User;
import aegis.persistence.UserRepo;
import aegis.protocol.Envelope;
import aegis.protocol.MessageType;
import aegis.protocol.Priority;
import aegis.protocol.Protocol;
import aegis.protocol.Role;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.SQLException;
import java.time.Clock;
import java.util.Objects;
import java.util.Optional;

/**
 * Inbound EBSP/2.0 command router. Enforces the auth gate (only HELLO/AUTH_*
 * before authentication), the device/operator message split, and ScopedRBAC
 * on EVERY publish-class command. Replies are CRITICAL so control frames are
 * never starved by alert floods in the bounded writer queue.
 */
public final class MessageRouter {
  private static final Logger LOG = LoggerFactory.getLogger(MessageRouter.class);
  /**
   * Conservative UTF-8 byte ceiling for array-bearing command replies, well below
   * {@link Protocol#MAX_FRAME_BYTES} (65,536 B) so the full encoded EBSP/2.0 frame
   * (including 4-byte length prefix, envelope headers, correlationId, and metadata)
   * never triggers {@code FrameException} and drops the client TLS socket.
   */
  static final int MAX_REPLY_ARRAY_BYTES = 50_000;
  static final int MAX_REPLY_PAYLOAD_BYTES = 56_000;
  private static final int ENVELOPE_BASE_OVERHEAD_BYTES = 256;
  private static final int REPLY_METADATA_RESERVE_BYTES = 160;

  private final ServerConfig config;
  private final AuthService auth;
  private final RbacService rbac;
  private final AlertService alertService;
  private final IncidentService incidents;
  private final SyncService sync;
  private final FanoutEngine engine;
  private final SessionRegistry sessions;
  private final ServerStore store;
  private final AlertRepo alertRepo;
  private final DeliveryRepo deliveries;
  private final UserRepo users;
  private final AuditService audit;
  private final StatusFeedService status;
  private final Clock clock;
  private final AdminService admin;
  private final AuthRateLimiter authLimiter;
  private final String hintPublicKey;
  private volatile Runnable stateChangeHook = () -> { };

  public MessageRouter(ServerConfig config, AuthService auth, RbacService rbac,
                       AlertService alertService, IncidentService incidents, SyncService sync,
                       FanoutEngine engine, SessionRegistry sessions, ServerStore store,
                       AlertRepo alertRepo, DeliveryRepo deliveries, UserRepo users,
                       AuditService audit, StatusFeedService status, Clock clock, AdminService admin,
                       AuthRateLimiter authLimiter, String hintPublicKey) {
    this.config = Objects.requireNonNull(config);
    this.auth = Objects.requireNonNull(auth);
    this.rbac = Objects.requireNonNull(rbac);
    this.alertService = Objects.requireNonNull(alertService);
    this.incidents = Objects.requireNonNull(incidents);
    this.sync = Objects.requireNonNull(sync);
    this.engine = Objects.requireNonNull(engine);
    this.sessions = Objects.requireNonNull(sessions);
    this.store = Objects.requireNonNull(store);
    this.alertRepo = Objects.requireNonNull(alertRepo);
    this.deliveries = Objects.requireNonNull(deliveries);
    this.users = Objects.requireNonNull(users);
    this.audit = Objects.requireNonNull(audit);
    this.status = Objects.requireNonNull(status);
    this.clock = Objects.requireNonNull(clock);
    this.admin = Objects.requireNonNull(admin);
    this.authLimiter = Objects.requireNonNull(authLimiter);
    this.hintPublicKey = Objects.requireNonNull(hintPublicKey);
  }

  void setStateChangeHook(Runnable hook) {
    this.stateChangeHook = hook == null ? () -> { } : hook;
  }

  private void notifyStateChanged() {
    try {
      stateChangeHook.run();
    } catch (RuntimeException e) {
      LOG.debug("state change hook error: {}", e.toString());
    }
  }

  public void route(ClientSession session, Envelope env) {
    MessageType type;
    try {
      type = MessageType.valueOf(env.type());
    } catch (IllegalArgumentException e) {
      replyError(session, env, "UNKNOWN_TYPE", "unknown message type: " + env.type());
      return;
    }
    try {
      switch (type) {
        case HELLO -> hello(session, env);
        case AUTH_OPERATOR -> authOperator(session, env);
        case AUTH_DEVICE -> authDevice(session, env);
        case HEARTBEAT -> heartbeat(session, env);
        case HEARTBEAT_ACK -> session.touchHeartbeat(); // client answering our heartbeat
        case LOGOUT -> {
          audit.append(actor(session), "LOGOUT", null, "OK", env.messageId());
          session.close();
        }
        default -> {
          if (!session.isAuthenticated()) {
            replyError(session, env, "NOT_AUTHENTICATED", "authenticate before " + type);
            return;
          }
          if (revoked(session, env, type)) return;
          switch (type) {
            case ACK_RECEIVED -> ack(session, env, AckKind.RECEIVED);
            case ACK_USER -> ack(session, env, AckKind.USER);
            case ACK_CANCEL -> ack(session, env, AckKind.CANCEL);
            case SYNC_REQUEST -> syncRequest(session, env);
            case INCIDENT_CREATE -> incidentCreate(session, env);
            case INCIDENT_TRANSITION -> incidentTransition(session, env);
            case ALERT_PUBLISH -> alertPublish(session, env);
            case ALERT_UPDATE -> alertUpdate(session, env);
            case ALERT_CANCEL -> alertCancel(session, env);
            case ALERT_STATUS -> alertStatus(session, env);
            case TEMPLATE_LIST -> templateList(session, env);
            case STATUS_SUBSCRIBE -> statusSubscribe(session, env);
            case ADMIN_GRANT_APPROVE -> adminGrant(session, env, true);
            case ADMIN_GRANT_REVOKE -> adminGrant(session, env, false);
            case ADMIN_QUERY -> adminQuery(session, env);
            case ADMIN_DEVICE_ENROLL -> adminDeviceEnroll(session, env);
            case ADMIN_DEVICE_TOGGLE -> adminDeviceToggle(session, env);
            case ADMIN_USER_TOGGLE -> adminUserToggle(session, env);
            case DEVICE_SOS -> deviceSos(session, env);
            default -> replyError(session, env, "UNSUPPORTED", "server does not accept " + type);
          }
        }
      }
    } catch (Json.BadPayload e) {
      replyError(session, env, "BAD_PAYLOAD", e.getMessage());
    } catch (SecurityException e) {
      // device/operator split denial: command-level FORBIDDEN, not INTERNAL (S-18)
      replyError(session, env, "FORBIDDEN", String.valueOf(e.getMessage()));
    } catch (SQLException e) {
      LOG.warn("command {} failed", type, e);
      // NFR-017 (S-04): storage/SQL details stay in the server log; the wire
      // gets a generic message correlated via requestMessageId.
      replyError(session, env, "INTERNAL", "internal server error");
    } catch (RuntimeException e) {
      LOG.warn("command {} failed", type, e);
      replyError(session, env, "INTERNAL", "internal server error");
    }
  }

  /**
   * Re-reads the account on every command, so disabling or demoting it applies to sessions that are
   * already open, not only to the next login.
   */
  private boolean revoked(ClientSession session, Envelope env, MessageType type) throws SQLException {
    boolean enabled;
    if (session.kind() == ClientSession.Kind.DEVICE) {
      enabled = store.deviceEnabled(session.deviceId());
    } else {
      Optional<User> user = users.findById(session.userId());
      enabled = user.isPresent() && user.get().enabled();
      if (enabled) session.refreshRole(user.get().role());
    }
    if (enabled) return false;
    audit.append(actor(session), type.name(), null, "FORBIDDEN", env.messageId());
    reply(session, "COMMAND_RESULT", env.messageId(),
        Json.obj().put("ok", false).put("code", "FORBIDDEN").put("message", "account disabled"));
    return true;
  }

  // ---- pre-auth -------------------------------------------------------------

  private void hello(ClientSession session, Envelope env) {
    ObjectNode payload = Json.obj();
    payload.put("version", Protocol.VERSION);
    payload.put("serverId", config.buildingId());
    if (env.payload() != null && env.payload().hasNonNull("nonce") && env.payload().get("nonce").isTextual()) {
      String nonce = env.payload().get("nonce").asText();
      if (!nonce.isBlank() && nonce.length() <= 128) {
        payload.put("nonce", nonce);
      }
    }
    payload.put("sessionId", session.sessionId());
    payload.put("heartbeatIntervalMs", config.heartbeatIntervalMs());
    payload.put("maxMissedHeartbeats", config.heartbeatMaxMissed());
    payload.put("serverTime", Json.ts(clock.instant()));
    payload.put("statusFeed", (config.wsTls() ? "wss" : "ws") + "://localhost:" + config.wsPort());
    reply(session, "SERVER_HELLO", env.messageId(), payload);
  }

  private void authOperator(ClientSession session, Envelope env) throws SQLException {
    if (session.isAuthenticated()) {
      // H3: a session may authenticate exactly once. Re-authenticating an already
      // bound session could swap its identity while the registry's byDeviceId /
      // byOperator index still routes the old identity's traffic here. Force a
      // LOGOUT + fresh connection to change identity instead.
      audit.append(actor(session), "AUTH_OPERATOR_REJECTED", "already-authenticated", "DENIED", env.messageId());
      reply(session, "AUTH_RESULT", env.messageId(),
          Json.obj().put("ok", false).put("code", "ALREADY_AUTHENTICATED"));
      return;
    }
    String username = Json.text(env.payload(), "username");
    String password = Json.text(env.payload(), "password");
    if (rateLimited(session, env, "AUTH_OPERATOR_THROTTLED", username)) return;
    Optional<User> user = auth.authenticateOperator(username, password);
    if (user.isEmpty()) {
      authLimiter.recordFailure(remote(session));
      audit.append(null, "AUTH_OPERATOR_FAILURE", username, "DENIED", env.messageId());
      ObjectNode payload = Json.obj().put("ok", false).put("code", "AUTH_FAILED");
      reply(session, "AUTH_RESULT", env.messageId(), payload);
      return;
    }
    User u = user.get();
    Grants grants = rbac.grantsFor(u.id());
    audit.append(u.id(), "AUTH_OPERATOR_SUCCESS", u.role().name(), "OK", env.messageId());
    ObjectNode payload = Json.obj();
    payload.put("ok", true);
    payload.put("userId", u.id());
    payload.put("role", u.role().name());
    payload.put("sessionId", session.sessionId());
    payload.put("heartbeatIntervalMs", config.heartbeatIntervalMs());
    // Queue AUTH_RESULT BEFORE binding operator online so HEARTBEAT/INCIDENT_EVENT
    // can never overtake AUTH_RESULT on the wire (P2-F).
    reply(session, "AUTH_RESULT", env.messageId(), payload);
    if (!session.isClosed()) {
      session.bindOperator(u.id(), u.role(), grants);
      sessions.operatorOnline(session);
    }
  }

  private void authDevice(ClientSession session, Envelope env) throws SQLException {
    if (session.isAuthenticated()) {
      // H3: authenticate exactly once per session. Re-binding a different device
      // on a live session leaves the registry's stale byDeviceId entry routing the
      // previous device's ALERT_PUSH here (cross-device leak, trivial with the
      // shared demo credential). Require LOGOUT + reconnect to change device.
      audit.append(actor(session), "AUTH_DEVICE_REJECTED", "already-authenticated", "DENIED", env.messageId());
      reply(session, "AUTH_RESULT", env.messageId(),
          Json.obj().put("ok", false).put("code", "ALREADY_AUTHENTICATED"));
      return;
    }
    String deviceCode = Json.text(env.payload(), "deviceCode");
    String credential = Json.text(env.payload(), "credential");
    if (rateLimited(session, env, "AUTH_DEVICE_THROTTLED", deviceCode)) return;
    Optional<Device> device = auth.authenticateDevice(deviceCode, credential);
    if (device.isEmpty()) {
      authLimiter.recordFailure(remote(session));
      audit.append(null, "AUTH_DEVICE_FAILURE", deviceCode, "DENIED", env.messageId());
      ObjectNode payload = Json.obj().put("ok", false).put("code", "AUTH_FAILED");
      reply(session, "AUTH_RESULT", env.messageId(), payload);
      return;
    }
    Device d = device.get();
    ServerStore.DeviceInfo info = store.deviceInfo(d.id())
        .orElseThrow(() -> new IllegalStateException("device has no floor: " + d.id()));
    String zoneLabel = info.zoneCode() == null ? ""
        : store.zoneLabels(info.buildingId()).getOrDefault(info.zoneCode(), info.zoneCode());
    ObjectNode payload = Json.obj();
    payload.put("ok", true);
    payload.put("deviceId", d.id());
    payload.put("deviceCode", d.deviceCode());
    payload.put("buildingId", info.buildingId());
    payload.put("floorId", info.floorId());
    payload.put("floorNumber", info.floorNumber());
    payload.put("zoneCode", info.zoneCode() == null ? "" : info.zoneCode());
    payload.put("zoneLabel", zoneLabel);
    // Ed25519 key for multicast ALERT_HINT signatures — delivered only over this pinned TLS session
    payload.put("hintPublicKey", hintPublicKey);
    payload.put("sessionId", session.sessionId());
    payload.put("heartbeatIntervalMs", config.heartbeatIntervalMs());
    audit.append(d.id(), "AUTH_DEVICE_SUCCESS", info.zoneCode(), "OK", env.messageId());
    // Queue AUTH_RESULT BEFORE binding/registering online & resuming pending pushes
    // so AUTH_RESULT is guaranteed to be the first frame on the wire (V-P1-3, P2-F).
    reply(session, "AUTH_RESULT", env.messageId(), payload);
    if (!session.isClosed()) {
      session.bindDevice(d.id(),
          new DeviceLocation(d.id(), info.buildingId(), info.floorId(), info.zoneCode()),
          info.floorNumber(), info.zoneCode());
      sessions.deviceOnline(session);
      if (!session.isClosed()) {
        engine.resumeDevice(d.id());
      }
      status.connectivityChanged();
    }
  }

  /** Checked BEFORE the (deliberately slow) Argon2id verify, so guessing also cannot burn CPU. */
  private boolean rateLimited(ClientSession session, Envelope env, String action, String principal) {
    java.net.InetAddress ip = remote(session);
    if (authLimiter.allowed(ip)) return false;
    audit.append(null, action, principal, "DENIED", env.messageId());
    reply(session, "AUTH_RESULT", env.messageId(), Json.obj().put("ok", false).put("code", "RATE_LIMITED")
        .put("retryAfterSeconds", authLimiter.retryAfterSeconds(ip)));
    return true;
  }

  private static java.net.InetAddress remote(ClientSession session) {
    return session.socket() == null ? null : session.socket().getInetAddress();
  }

  private void heartbeat(ClientSession session, Envelope env) {
    session.touchHeartbeat();
    reply(session, "HEARTBEAT_ACK", env.messageId(),
        Json.obj().put("serverTime", Json.ts(clock.instant()))
            .put("intervalMs", config.heartbeatIntervalMs()));
  }

  // ---- device commands ---------------------------------------------------------

  private void requireDevice(ClientSession session, Envelope env) {
    if (session.kind() != ClientSession.Kind.DEVICE) {
      throw new SecurityException("device session required");
    }
  }

  /** Same device pressing SOS again within this window is one report (button bounce / retries). */
  static final java.time.Duration SOS_DEDUP_WINDOW = java.time.Duration.ofSeconds(30);
  private final java.util.Map<String, java.time.Instant> lastSosAt = new java.util.concurrent.ConcurrentHashMap<>();
  private final java.util.Map<String, String> lastSosId = new java.util.concurrent.ConcurrentHashMap<>();

  /**
   * DEVICE_SOS {deviceId, note?}: a person on the floor asks for help from a physical beacon.
   * Devices may only REPORT; broadcasting stays an operator command (RBAC). Location comes from
   * the authenticated session, never from the payload, so a device cannot claim another zone.
   */
  private void deviceSos(ClientSession session, Envelope env) {
    requireDevice(session, env);
    JsonNode p = env.payload();
    String deviceId = Json.text(p, "deviceId");
    if (!deviceId.equals(session.deviceId())) {
      replyError(session, env, "FORBIDDEN", "SOS for another device");
      return;
    }
    java.time.Instant now = clock.instant();
    java.time.Instant prev = lastSosAt.get(deviceId);
    boolean duplicate = prev != null && prev.plus(SOS_DEDUP_WINDOW).isAfter(now);
    String sosId = duplicate ? lastSosId.get(deviceId) : Json.uuid();
    String kind = Json.optText(p, "kind", "SOS").trim();
    if (kind.isEmpty()) kind = "SOS";
    if (kind.length() > 64) kind = kind.substring(0, 64);
    String note = Json.optText(p, "note", "");
    if (note.length() > 200) note = note.substring(0, 200);
    ObjectNode detail;
    if (!duplicate) {
      lastSosAt.put(deviceId, now);
      lastSosId.put(deviceId, sosId);
      detail = status.recordSos(sosId, deviceId, session.floorNumber(), session.zoneCode(),
          kind, note, now);
      LOG.warn("SOS from device {} floor {} zone {} kind={} note={}", deviceId,
          session.floorNumber(), session.zoneCode(), kind, note);
    } else {
      detail = status.formatSos(sosId, deviceId, session.floorNumber(), session.zoneCode(),
          kind, note, now);
    }
    // Always store full structured fields in audit_events (no secrets) so restarts recover SOS intact
    if (!detail.has("zoneCode")) detail.put("zoneCode", session.zoneCode() == null ? "" : session.zoneCode());
    if (!detail.has("zoneLabel")) detail.put("zoneLabel", "");
    if (!detail.has("note")) detail.put("note", note);
    audit.append(deviceId, "DEVICE_SOS", session.zoneCode(), duplicate ? "DUPLICATE" : "OK",
        env.messageId(), detail);
    if (!duplicate) notifyStateChanged();
    ObjectNode payload = Json.obj();
    payload.put("ok", true);
    payload.put("duplicate", duplicate);
    payload.put("sosId", sosId);
    reply(session, "COMMAND_RESULT", env.messageId(), payload);
  }

  private void ack(ClientSession session, Envelope env, AckKind kind) throws SQLException {
    requireDevice(session, env);
    JsonNode p = env.payload();
    String alertId = Json.text(p, "alertId");
    String deliveryId = kind == AckKind.CANCEL
        ? Json.optText(p, "deliveryId", null)
        : Json.text(p, "deliveryId");
    int revision = Json.optInt(p, "revision", -1);
    String deviceId = Json.text(p, "deviceId");
    if (!deviceId.equals(session.deviceId())) {
      replyError(session, env, "FORBIDDEN", "ack for another device");
      return;
    }
    if (kind == AckKind.CANCEL) {
      Optional<Alert> alertOpt = alertRepo.findById(alertId);
      if (alertOpt.isEmpty()) {
        replyError(session, env, "NOT_FOUND", "unknown alert: " + alertId);
        return;
      }
      aegis.persistence.AlertState state = alertOpt.get().state();
      if (state != aegis.persistence.AlertState.CANCELLED
          && state != aegis.persistence.AlertState.EXPIRED) {
        replyError(session, env, "CONFLICT", "cannot ACK_CANCEL alert in state " + state);
        return;
      }
    }
    Optional<Delivery> deliveryOpt;
    if (deliveryId != null && !deliveryId.isBlank()) {
      deliveryOpt = deliveries.findById(deliveryId);
    } else if (kind == AckKind.CANCEL) {
      deliveryOpt = store.deliveryFor(alertId, revision, deviceId);
      if (deliveryOpt.isPresent()) {
        deliveryId = deliveryOpt.get().id();
      }
    } else {
      deliveryOpt = Optional.empty();
    }
    if (deliveryOpt.isEmpty()
        || !deliveryOpt.get().alertId().equals(alertId)
        || deliveryOpt.get().revision() != revision
        || !deliveryOpt.get().deviceId().equals(deviceId)) {
      replyError(session, env, "NOT_FOUND", "unknown delivery for alert/revision/device");
      return;
    }
    // S-01: recordAck returns the inserted flag (ON CONFLICT DO NOTHING means a
    // duplicate no longer throws UNIQUE) — duplicate = ack kind already recorded.
    // Any userId in the payload is ignored: a device cannot prove who pressed its button.
    boolean inserted = deliveries.recordAck(deviceId, alertId, revision, deliveryId, kind, null);
    boolean duplicate = !inserted;
    engine.onAck(alertId, deliveryId, revision, deviceId, kind, clock.instant());
    audit.append(deviceId, "ACK_" + kind.name(), alertId, duplicate ? "DUPLICATE" : "OK",
        env.correlationId() == null ? env.messageId() : env.correlationId(),
        Json.obj().put("deliveryId", deliveryId).put("revision", revision));
    if (inserted) notifyStateChanged();
    DeliveryStateView state = new DeliveryStateView(deliveries.findById(deliveryId).orElseThrow());
    ObjectNode payload = Json.obj();
    payload.put("ok", true);
    payload.put("duplicate", duplicate);
    payload.put("alertId", alertId);
    payload.put("deliveryId", deliveryId);
    payload.put("state", state.name());
    reply(session, "COMMAND_RESULT", env.messageId(), payload);
  }

  /** Small helper to read the post-ack state without leaking the record type. */
  private record DeliveryStateView(Delivery delivery) {
    String name() { return delivery.state().name(); }
  }

  private void syncRequest(ClientSession session, Envelope env) throws SQLException {
    requireDevice(session, env);
    java.util.Map<String, Integer> known = new java.util.HashMap<>();
    JsonNode kr = env.payload().path("knownRevisions");
    if (kr.isObject()) {
      kr.fields().forEachRemaining(e ->
          known.put(e.getKey(), e.getValue().isIntegralNumber() ? e.getValue().asInt() : 0));
    }
    java.util.List<ObjectNode> frames = sync.syncResult(session.deviceId(), known);
    audit.append(session.deviceId(), "SYNC", null, "OK", env.messageId());
    for (ObjectNode payload : frames) reply(session, "SYNC_RESULT", env.messageId(), payload);
  }

  /** Grants are re-read from the DB on every privileged command so revocation is immediate. */
  private Grants freshGrants(ClientSession session) throws SQLException {
    return rbac.grantsFor(session.userId());
  }

  private void requireOperator(ClientSession session) {
    if (session.kind() != ClientSession.Kind.OPERATOR) {
      throw new SecurityException("operator session required");
    }
  }

  private void incidentCreate(ClientSession session, Envelope env) throws SQLException {
    requireOperator(session);
    JsonNode p = env.payload();
    String buildingId = Json.optText(p, "buildingId", config.buildingId());
    String kind = Json.text(p, "kind");
    String summary = Json.text(p, "summary");
    boolean simulation = Json.optBool(p, "simulation", true);
    if (!rbac.canPublish(session.role(), freshGrants(session), buildingId, null)) {
      forbidden(session, env, buildingId, "INCIDENT_CREATE");
      return;
    }
    IncidentService.Outcome outcome = incidents.create(session.userId(), buildingId, kind, summary,
        simulation, env.messageId());
    if (outcome.ok()) notifyStateChanged();
    replyOutcome(session, env, outcome.ok(), outcome.code(), outcome.message(),
        Json.obj().put("incidentId", outcome.incidentId() == null ? "" : outcome.incidentId())
            .put("state", outcome.state() == null ? "" : outcome.state()));
  }

  private void incidentTransition(ClientSession session, Envelope env) throws SQLException {
    requireOperator(session);
    JsonNode p = env.payload();
    String incidentId = Json.text(p, "incidentId");
    String state = Json.text(p, "state");
    Optional<ServerStore.IncidentRow> row = store.findIncident(incidentId);
    if (row.isEmpty()) {
      replyError(session, env, "NOT_FOUND", "unknown incident: " + incidentId);
      return;
    }
    if (!rbac.canPublish(session.role(), freshGrants(session), row.get().buildingId(), null)) {
      forbidden(session, env, row.get().buildingId(), "INCIDENT_TRANSITION");
      return;
    }
    IncidentService.Outcome outcome = incidents.transition(session.userId(), incidentId, state,
        env.messageId());
    if (outcome.ok()) notifyStateChanged();
    replyOutcome(session, env, outcome.ok(), outcome.code(), outcome.message(),
        Json.obj().put("incidentId", incidentId).put("state", outcome.state() == null ? "" : outcome.state()));
  }

  private void alertPublish(ClientSession session, Envelope env) throws SQLException {
    requireOperator(session);
    JsonNode p = env.payload();
    String requestId = Json.text(p, "requestId");
    String buildingId = Json.optText(p, "buildingId", config.buildingId());
    Integer floorNumber = p.hasNonNull("floorNumber") ? Json.optInt(p, "floorNumber", 0) : null;
    String zoneCode = Json.optText(p, "zoneCode", null);
    String category = Json.text(p, "category");
    Priority priority = parsePriority(Json.text(p, "priority"));
    String title = Json.text(p, "title");
    String instruction = Json.text(p, "instruction");
    boolean simulation = Json.optBool(p, "simulation", true);
    String urgency = Json.optText(p, "urgency", CapXml.defaultUrgency(category, priority));
    String severity = Json.optText(p, "severity", CapXml.defaultSeverity(category, priority));
    String certainty = Json.optText(p, "certainty", "Observed");
    String incidentId = Json.optText(p, "incidentId", null);
    java.time.Instant expiresAt = Json.optInstant(p, "expiresAt");

    AlertService.Scope scope = alertService.resolveScope(buildingId, floorNumber, zoneCode);
    if (!rbac.canPublish(session.role(), freshGrants(session), buildingId, scope.floorId())) {
      forbidden(session, env, buildingId, "ALERT_PUBLISH");
      return;
    }
    AlertService.CommandOutcome outcome = alertService.publish(requestId, session.userId(), incidentId,
        scope, category, priority, title, instruction, simulation, urgency, severity, certainty,
        expiresAt, env.messageId());
    ObjectNode extra = Json.obj();
    if (outcome.alertId() != null) {
      extra.put("alertId", outcome.alertId());
      extra.put("revision", outcome.revision());
      extra.put("deliveryCount", outcome.deliveryCount());
      extra.put("duplicate", outcome.duplicate());
    }
    replyOutcome(session, env, outcome.ok(), outcome.code(), outcome.message(), extra);
  }

  private void alertUpdate(ClientSession session, Envelope env) throws SQLException {
    requireOperator(session);
    JsonNode p = env.payload();
    String requestId = Json.text(p, "requestId");
    String alertId = Json.text(p, "alertId");
    Optional<Alert> alert = alertRepo.findById(alertId);
    if (alert.isEmpty()) {
      replyError(session, env, "NOT_FOUND", "unknown alert: " + alertId);
      return;
    }
    if (!rbacForAlert(session, env, alert.get(), "ALERT_UPDATE")) return;
    AlertService.CommandOutcome outcome = alertService.update(requestId, session.userId(), alertId,
        Json.optText(p, "title", null), Json.optText(p, "instruction", null), env.messageId());
    ObjectNode extra = Json.obj();
    if (outcome.alertId() != null) {
      extra.put("alertId", outcome.alertId());
      extra.put("revision", outcome.revision());
      extra.put("deliveryCount", outcome.deliveryCount());
      extra.put("duplicate", outcome.duplicate());
    }
    replyOutcome(session, env, outcome.ok(), outcome.code(), outcome.message(), extra);
  }

  private void alertCancel(ClientSession session, Envelope env) throws SQLException {
    requireOperator(session);
    JsonNode p = env.payload();
    String requestId = Json.text(p, "requestId");
    String alertId = Json.text(p, "alertId");
    Optional<Alert> alert = alertRepo.findById(alertId);
    if (alert.isEmpty()) {
      replyError(session, env, "NOT_FOUND", "unknown alert: " + alertId);
      return;
    }
    if (!rbacForAlert(session, env, alert.get(), "ALERT_CANCEL")) return;
    AlertService.CommandOutcome outcome = alertService.cancel(requestId, session.userId(), alertId,
        Json.optText(p, "reason", ""), env.messageId());
    ObjectNode extra = Json.obj();
    if (outcome.alertId() != null) {
      extra.put("alertId", outcome.alertId());
      extra.put("revision", outcome.revision());
      extra.put("duplicate", outcome.duplicate());
    }
    replyOutcome(session, env, outcome.ok(), outcome.code(), outcome.message(), extra);
  }

  /** Who has and has not confirmed an alert; scoped like cancelling it. */
  private void alertStatus(ClientSession session, Envelope env) throws SQLException {
    requireOperator(session);
    String alertId = Json.text(env.payload(), "alertId");
    Optional<Alert> alert = alertRepo.findById(alertId);
    if (alert.isEmpty()) {
      replyError(session, env, "NOT_FOUND", "unknown alert: " + alertId);
      return;
    }
    if (!rbacForAlert(session, env, alert.get(), "ALERT_STATUS")) return;
    replyOutcome(session, env, true, null, null, alertStatus(alert.get(), env));
  }

  private ObjectNode alertStatus(Alert alert, Envelope req) throws SQLException {
    int received = 0;
    int userAcked = 0;
    int failed = 0;
    ArrayNode allUnconfirmed = Json.MAPPER.createArrayNode();
    java.util.List<ServerStore.DeviceStatus> rows = store.deviceStatuses(alert.id(), alert.currentRevision());
    for (ServerStore.DeviceStatus row : rows) {
      if (row.received()) received++;
      if (row.userAcked()) userAcked++;
      if ("FAILED".equals(row.state())) failed++;
      if (row.userAcked()) continue;
      allUnconfirmed.addObject().put("deviceCode", row.deviceCode()).put("floorNumber", row.floorNumber())
          .put("zoneCode", row.zoneCode()).put("zoneLabel", row.zoneLabel())
          .put("state", row.state()).put("received", row.received())
          .put("attempts", row.attempts());
    }
    ObjectNode out = Json.obj();
    out.put("alertId", alert.id()).put("revision", alert.currentRevision()).put("state", alert.state().name())
        .put("targeted", rows.size()).put("received", received).put("userAcked", userAcked)
        .put("failed", failed);
    store.alertScope(alert.id()).ifPresent(sc -> {
      if (sc.floorNumber() != null) out.put("floorNumber", sc.floorNumber());
      if (sc.zoneCode() != null) out.put("zoneCode", sc.zoneCode());
    });
    fitArrayToFrameBudget(out, "unconfirmed", allUnconfirmed,
        remainingArrayBudget(req, out, MAX_REPLY_ARRAY_BYTES));
    return out;
  }

  /** RBAC for update/cancel/status: the alert's building + its published floor scope. */
  private boolean rbacForAlert(ClientSession session, Envelope env, Alert alert, String action)
      throws SQLException {
    String floorId = null;
    Optional<aegis.persistence.AlertRevision> revision =
        alertRepo.findRevision(alert.id(), alert.currentRevision());
    if (revision.isPresent()) {
      JsonNode meta;
      try {
        meta = Json.MAPPER.readTree(revision.get().metadataJson());
      } catch (Exception e) {
        meta = Json.obj();
      }
      JsonNode scope = meta.path("scope");
      if (scope.hasNonNull("floorNumber")) {
        floorId = store.floorId(alert.buildingId(), scope.get("floorNumber").asInt()).orElse(null);
      }
    }
    if (!rbac.canPublish(session.role(), freshGrants(session), alert.buildingId(), floorId)) {
      forbidden(session, env, alert.buildingId(), action);
      return false;
    }
    return true;
  }

  private void statusSubscribe(ClientSession session, Envelope env) throws SQLException {
    requireOperator(session);
    // S-05 (SECURITY.md §4.2): the read plane is role/scope-gated — EMPLOYEE has
    // no access; SECOPS reads a granted building; FLOOR_MANAGER only granted floors.
    Role role = session.role();
    String buildingId = config.buildingId();
    Grants grants = freshGrants(session);
    if (role == Role.EMPLOYEE || role == Role.DEVICE
        || (role != Role.SYSTEM_ADMIN && !RbacService.hasAnyGrantInBuilding(grants, buildingId))) {
      forbidden(session, env, buildingId, "STATUS_SUBSCRIBE");
      return;
    }
    ObjectNode snapshot = status.snapshot();
    if (role == Role.FLOOR_MANAGER) {
      scopeSnapshotToGrants(snapshot, session, buildingId, grants);
    }
    if (utf8Bytes(snapshot) > MAX_REPLY_PAYLOAD_BYTES
        && snapshot.get("activeAlerts") instanceof ArrayNode alerts) {
      snapshot.remove("activeAlerts");
      int budget = remainingArrayBudget(env, snapshot, MAX_REPLY_ARRAY_BYTES);
      ArrayNode fittedAlerts = fitArrayBytes(alerts, budget);
      snapshot.set("activeAlerts", fittedAlerts);
      if (fittedAlerts.size() < alerts.size()) {
        snapshot.put("truncated", true);
      }
    }
    reply(session, "STATUS_SNAPSHOT", env.messageId(), snapshot);
  }

  /** Filters floors + activeAlerts + sosReports down to the operator's granted floors (S-05). */
  private void scopeSnapshotToGrants(ObjectNode snapshot, ClientSession session, String buildingId,
                                     Grants grants) throws SQLException {
    java.util.Set<Integer> allowedFloors = new java.util.HashSet<>();
    ArrayNode keptFloors = Json.MAPPER.createArrayNode();
    for (JsonNode f : snapshot.get("floors")) {
      int floorNumber = f.get("floorNumber").asInt();
      String floorId = store.floorId(buildingId, floorNumber).orElse(null);
      if (floorId != null
          && rbac.canPublish(session.role(), grants, buildingId, floorId)) {
        keptFloors.add(f);
        allowedFloors.add(floorNumber);
      }
    }
    snapshot.set("floors", keptFloors);
    ArrayNode keptAlerts = Json.MAPPER.createArrayNode();
    for (JsonNode a : snapshot.get("activeAlerts")) {
      int scopeFloor = a.has("scopeFloorNumber")
          ? a.path("scopeFloorNumber").asInt(0)
          : a.path("floorNumber").asInt(0);
      // scopeFloorNumber 0 = building-wide alert: visible to every granted floor
      if (scopeFloor == 0 || allowedFloors.contains(scopeFloor)) keptAlerts.add(a);
    }
    snapshot.set("activeAlerts", keptAlerts);
    JsonNode sos = snapshot.get("sosReports");
    if (sos != null) {
      ArrayNode keptSos = Json.MAPPER.createArrayNode();
      for (JsonNode r : sos) {
        if (allowedFloors.contains(r.path("floorNumber").asInt(0))) keptSos.add(r);
      }
      snapshot.set("sosReports", keptSos);
    }
  }

  // ---- replies ---------------------------------------------------------------------

  private static Priority parsePriority(String raw) {
    try {
      return Priority.valueOf(raw);
    } catch (IllegalArgumentException e) {
      throw new Json.BadPayload("unknown priority: " + raw);
    }
  }

  /** SOP templates + realistic room/zone labels for operator UIs (any authenticated operator). */
  private void templateList(ClientSession session, Envelope env) throws SQLException {
    requireOperator(session);
    ObjectNode extra = Json.obj();
    extra.put("buildingId", config.buildingId());
    ArrayNode templates = store.listTemplates();
    ArrayNode floors = store.listFloors(config.buildingId());
    ArrayNode zones = store.listZones(config.buildingId());

    int rem = remainingArrayBudget(env, extra, MAX_REPLY_ARRAY_BYTES);
    int flrAndZoneBytes = utf8Bytes(floors) + utf8Bytes(zones) + 32;
    int tplBudget = Math.max(2, rem - Math.min(rem / 2, flrAndZoneBytes));
    ArrayNode fittedTemplates = fitArrayBytes(templates, tplBudget);
    extra.set("templates", fittedTemplates);

    rem = remainingArrayBudget(env, extra, MAX_REPLY_ARRAY_BYTES);
    int zoneBytes = utf8Bytes(zones) + 16;
    int flrBudget = Math.max(2, rem - Math.min(rem / 2, zoneBytes));
    ArrayNode fittedFloors = fitArrayBytes(floors, flrBudget);
    extra.set("floors", fittedFloors);

    rem = remainingArrayBudget(env, extra, MAX_REPLY_ARRAY_BYTES);
    ArrayNode fittedZones = fitArrayBytes(zones, rem);
    extra.set("zones", fittedZones);

    boolean truncated = fittedTemplates.size() < templates.size()
        || fittedFloors.size() < floors.size()
        || fittedZones.size() < zones.size();
    extra.put("truncated", truncated);
    replyOutcome(session, env, true, null, null, extra);
  }

  /** SYSTEM_ADMIN read surface over TLS (used by both JavaFX OperatorApp and WebBridgeServer). */
  private void adminQuery(ClientSession session, Envelope env) throws SQLException {
    requireOperator(session);
    if (session.role() != Role.SYSTEM_ADMIN) {
      forbidden(session, env, config.buildingId(), "ADMIN_QUERY");
      return;
    }
    JsonNode p = env.payload();
    String kind = Json.text(p, "kind").trim().toUpperCase();
    ObjectNode extra = Json.obj();
    extra.put("kind", kind);
    switch (kind) {
      case "OVERVIEW" -> {
        ObjectNode ov = store.overviewCounts(config.buildingId(), sessions.onlineDeviceCount());
        ov.fields().forEachRemaining(e -> extra.set(e.getKey(), e.getValue()));
      }
      case "USERS" -> fitArrayToFrameBudget(extra, "users", store.listUsers(),
          remainingArrayBudget(env, extra, MAX_REPLY_ARRAY_BYTES));
      case "GRANTS" -> fitArrayToFrameBudget(extra, "grants", store.listGrants(),
          remainingArrayBudget(env, extra, MAX_REPLY_ARRAY_BYTES));
      case "DEVICES" -> {
        java.util.Set<String> online = new java.util.HashSet<>();
        for (ClientSession s : sessions.deviceSessions()) {
          if (s.deviceId() != null) online.add(s.deviceId());
        }
        boolean onlyEnabled = Json.optBool(p, "onlyEnabled", false);
        int limit = Json.optInt(p, "limit", 200);
        String query = Json.optText(p, "query", null);
        Integer floorNumber = null;
        if (p.hasNonNull("floorNumber")) {
          JsonNode fn = p.get("floorNumber");
          if (fn.isIntegralNumber()) {
            int v = fn.asInt();
            if (v < 0) throw new Json.BadPayload("invalid floorNumber: " + v);
            if (v > 0) floorNumber = v;
          } else if (fn.isTextual()) {
            String s = fn.asText().trim();
            if (!s.isEmpty() && !"ALL".equalsIgnoreCase(s)) {
              try {
                int v = Integer.parseInt(s);
                if (v < 0) throw new Json.BadPayload("invalid floorNumber: " + s);
                if (v > 0) floorNumber = v;
              } catch (NumberFormatException e) {
                throw new Json.BadPayload("invalid floorNumber: " + s);
              }
            }
          } else {
            throw new Json.BadPayload("invalid floorNumber");
          }
        }
        int dbTotal = store.countDevices(config.buildingId(), onlyEnabled, query, floorNumber);
        ArrayNode devices = store.listDevices(config.buildingId(), online, onlyEnabled, limit,
            query, floorNumber);
        ArrayNode fitted = fitArrayToFrameBudget(extra, "devices", devices,
            remainingArrayBudget(env, extra, MAX_REPLY_ARRAY_BYTES));
        int returnedCount = fitted.size();
        int effectiveTotal = Math.max(dbTotal, returnedCount);
        extra.put("totalCount", effectiveTotal);
        extra.put("returnedCount", returnedCount);
        extra.put("truncated", returnedCount < effectiveTotal);
      }
      case "AUDIT" -> {
        int limit = Json.optInt(p, "limit", 100);
        String action = Json.optText(p, "action", null);
        String outcome = Json.optText(p, "outcome", null);
        ArrayNode auditRows = store.listAudit(limit, action, outcome);
        fitArrayToFrameBudget(extra, "audit", auditRows,
            remainingArrayBudget(env, extra, MAX_REPLY_ARRAY_BYTES));
      }
      default -> {
        replyOutcome(session, env, false, "BAD_REQUEST", "unknown ADMIN_QUERY kind: " + kind, null);
        return;
      }
    }
    replyOutcome(session, env, true, null, null, extra);
  }

  /** Exact UTF-8 JSON byte length matching Jackson / {@code FrameCodecImpl.encode}. */
  static int utf8Bytes(JsonNode node) {
    try {
      return Json.MAPPER.writeValueAsBytes(node).length;
    } catch (Exception e) {
      throw new IllegalStateException("cannot measure JSON bytes", e);
    }
  }

  /**
   * Remaining UTF-8 byte budget for an array placed inside {@code extra} for a reply
   * correlated to {@code req}, guaranteed to keep the full wire frame within
   * {@link Protocol#MAX_FRAME_BYTES}.
   */
  static int remainingArrayBudget(Envelope req, ObjectNode extra, int maxArrayBytes) {
    int corrBytes = (req == null || req.messageId() == null)
        ? 64
        : utf8Bytes(Json.MAPPER.getNodeFactory().textNode(req.messageId()));
    int envelopeOverhead = ENVELOPE_BASE_OVERHEAD_BYTES + corrBytes;
    int existingExtra = utf8Bytes(extra);
    int frameRemaining = Protocol.MAX_FRAME_BYTES - Protocol.PREFIX_BYTES
        - envelopeOverhead - existingExtra - REPLY_METADATA_RESERVE_BYTES;
    int payloadRemaining = MAX_REPLY_PAYLOAD_BYTES - existingExtra - REPLY_METADATA_RESERVE_BYTES;
    return Math.max(2, Math.min(maxArrayBytes, Math.min(frameRemaining, payloadRemaining)));
  }

  /** Copies the longest prefix of {@code source} whose UTF-8 JSON array fits within {@code maxArrayBytes}. */
  static ArrayNode fitArrayBytes(ArrayNode source, int maxArrayBytes) {
    int budget = Math.max(2, maxArrayBytes);
    ArrayNode fitted = Json.MAPPER.createArrayNode();
    int used = 2; // "[]"
    if (source != null) {
      for (JsonNode item : source) {
        int itemBytes = utf8Bytes(item);
        int delta = (fitted.isEmpty() ? 0 : 1) + itemBytes;
        if (used + delta > budget) {
          break;
        }
        fitted.add(item);
        used += delta;
      }
    }
    return fitted;
  }

  /**
   * Fits {@code source} into {@code extra[arrayField]} within {@code maxArrayBytes} UTF-8 bytes
   * and populates {@code totalCount}, {@code returnedCount}, and {@code truncated}.
   */
  static ArrayNode fitArrayToFrameBudget(ObjectNode extra, String arrayField,
                                         ArrayNode source, int maxArrayBytes) {
    int totalCount = source == null ? 0 : source.size();
    ArrayNode fitted = fitArrayBytes(source, maxArrayBytes);
    extra.set(arrayField, fitted);
    extra.put("totalCount", totalCount);
    extra.put("returnedCount", fitted.size());
    extra.put("truncated", fitted.size() < totalCount);
    return fitted;
  }

  private void adminDeviceEnroll(ClientSession session, Envelope env) throws SQLException {
    requireOperator(session);
    if (session.role() != Role.SYSTEM_ADMIN) {
      forbidden(session, env, config.buildingId(), "ADMIN_DEVICE_ENROLL");
      return;
    }
    JsonNode p = env.payload();
    String deviceCode = Json.text(p, "deviceCode").trim();
    String buildingId = Json.optText(p, "buildingId", config.buildingId());
    int floorNumber = Json.optInt(p, "floorNumber", 0);
    String zoneCode = Json.text(p, "zoneCode");
    AdminService.EnrollOutcome o = admin.enrollDevice(session.userId(), deviceCode, buildingId,
        floorNumber, zoneCode);
    if (o.ok()) {
      alertService.refreshTargets();
      status.refreshTopology();
      notifyStateChanged();
    }
    ObjectNode extra = Json.obj();
    if (o.device() != null) extra.set("device", o.device());
    if (o.oneTimeSecret() != null) extra.put("oneTimeSecret", o.oneTimeSecret());
    if (o.auditId() != null) extra.put("auditId", o.auditId());
    replyOutcome(session, env, o.ok(), o.code(), o.message(), extra);
  }

  private void adminDeviceToggle(ClientSession session, Envelope env) throws SQLException {
    requireOperator(session);
    if (session.role() != Role.SYSTEM_ADMIN) {
      forbidden(session, env, config.buildingId(), "ADMIN_DEVICE_TOGGLE");
      return;
    }
    JsonNode p = env.payload();
    String target = Json.optText(p, "deviceId", null);
    if (target == null || target.isBlank()) target = Json.text(p, "deviceCode");
    if (!p.has("enabled") || !p.get("enabled").isBoolean()) {
      throw new Json.BadPayload("missing boolean field: enabled");
    }
    boolean enabled = p.get("enabled").asBoolean();
    AdminService.ToggleOutcome o = admin.toggleDevice(session.userId(), target, enabled);
    if (o.ok()) {
      if (!enabled) sessions.closeDevice(o.targetId());
      alertService.refreshTargets();
      status.refreshTopology();
      status.connectivityChanged();
      notifyStateChanged();
    }
    ObjectNode extra = Json.obj();
    if (o.targetId() != null) {
      extra.put("deviceId", o.targetId()).put("deviceCode", o.targetLabel())
          .put("enabled", o.enabled()).put("auditId", o.auditId());
    }
    replyOutcome(session, env, o.ok(), o.code(), o.message(), extra);
  }

  private void adminUserToggle(ClientSession session, Envelope env) throws SQLException {
    requireOperator(session);
    if (session.role() != Role.SYSTEM_ADMIN) {
      forbidden(session, env, config.buildingId(), "ADMIN_USER_TOGGLE");
      return;
    }
    JsonNode p = env.payload();
    String target = Json.optText(p, "userId", null);
    if (target == null || target.isBlank()) target = Json.text(p, "username");
    if (!p.has("enabled") || !p.get("enabled").isBoolean()) {
      throw new Json.BadPayload("missing boolean field: enabled");
    }
    boolean enabled = p.get("enabled").asBoolean();
    AdminService.ToggleOutcome o = admin.toggleUser(session.userId(), target, enabled);
    if (o.ok()) {
      if (!enabled) sessions.closeUser(o.targetId());
      notifyStateChanged();
    }
    ObjectNode extra = Json.obj();
    if (o.targetId() != null) {
      extra.put("userId", o.targetId()).put("username", o.targetLabel())
          .put("enabled", o.enabled()).put("auditId", o.auditId());
    }
    replyOutcome(session, env, o.ok(), o.code(), o.message(), extra);
  }

  /** Only an authenticated SYSTEM_ADMIN operator may change PUBLISH grants; the actor is the session. */
  private void adminGrant(ClientSession session, Envelope env, boolean approve) throws SQLException {
    requireOperator(session);
    if (session.role() != Role.SYSTEM_ADMIN) {
      forbidden(session, env, config.buildingId(), env.type());
      return;
    }
    JsonNode p = env.payload();
    AdminService.Outcome o;
    if (approve) {
      String buildingId = Json.optText(p, "buildingId", config.buildingId());
      String floorId = Json.optText(p, "floorId", null);
      if (floorId != null && floorId.isBlank()) floorId = null;
      if (floorId == null && p.hasNonNull("floorNumber")) {
        int floorNumber = Json.optInt(p, "floorNumber", 0);
        if (floorNumber > 0) {
          Optional<String> resolved = store.floorId(buildingId, floorNumber);
          if (resolved.isEmpty()) {
            replyOutcome(session, env, false, "BAD_REQUEST",
                "unknown floorNumber " + floorNumber + " in " + buildingId, null);
            return;
          }
          floorId = resolved.get();
        } else if (floorNumber < 0) {
          replyOutcome(session, env, false, "BAD_REQUEST",
              "invalid floorNumber: " + floorNumber, null);
          return;
        }
      }
      o = admin.approve(session.userId(), Json.text(p, "username"),
          buildingId, floorId, Json.optText(p, "scope", null));
    } else {
      o = admin.revoke(session.userId(), Json.text(p, "grantId"));
    }
    if (o.ok() && !o.duplicate()) notifyStateChanged();
    ObjectNode extra = Json.obj();
    if (o.grant() != null) extra.set("grant", o.grant());
    extra.put("duplicate", o.duplicate());
    if (o.auditId() != null) extra.put("auditId", o.auditId());
    replyOutcome(session, env, o.ok(), o.code(), o.message(), extra);
  }

  private void forbidden(ClientSession session, Envelope env, String buildingId, String action) {
    audit.append(session.userId(), action, buildingId, "FORBIDDEN", env.messageId());
    // command-level denial: COMMAND_RESULT{ok:false} (ERROR is for protocol/auth-gate faults)
    ObjectNode payload = Json.obj();
    payload.put("ok", false);
    payload.put("code", "FORBIDDEN");
    payload.put("message", "role " + session.role() + " lacks scope for " + action);
    reply(session, "COMMAND_RESULT", env.messageId(), payload);
  }

  private void replyOutcome(ClientSession session, Envelope env, boolean ok, String code,
                            String message, ObjectNode extra) {
    ObjectNode payload = extra == null ? Json.obj() : extra;
    payload.put("ok", ok);
    if (!ok) {
      payload.put("code", code == null ? "INTERNAL" : code);
      payload.put("message", message == null ? "" : message);
    }
    reply(session, "COMMAND_RESULT", env.messageId(), payload);
  }

  private void replyError(ClientSession session, Envelope env, String code, String message) {
    ObjectNode payload = Json.obj();
    payload.put("code", code);
    payload.put("message", message == null ? "" : message);
    if (env != null && env.messageId() != null) payload.put("requestMessageId", env.messageId());
    reply(session, "ERROR", env == null ? null : env.messageId(), payload);
  }

  private void reply(ClientSession session, String type, String correlationId, JsonNode payload) {
    Envelope env = new Envelope(Protocol.VERSION, type, Json.uuid(), correlationId,
        Json.ts(clock.instant()), payload);
    session.send(Priority.CRITICAL, env);
  }

  private static String actor(ClientSession session) {
    return session.kind() == ClientSession.Kind.DEVICE ? session.deviceId() : session.userId();
  }
}
