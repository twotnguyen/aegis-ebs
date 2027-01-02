package aegis.server;

import aegis.core.TargetResolver;
import aegis.persistence.Alert;
import aegis.persistence.AlertRepo;
import aegis.persistence.AlertRevision;
import aegis.persistence.AlertState;
import aegis.persistence.AuditEvent;
import aegis.persistence.Delivery;
import aegis.persistence.DeliveryRepo;
import aegis.persistence.TransactionalPublisher;
import aegis.protocol.Envelope;
import aegis.protocol.Priority;
import aegis.protocol.Protocol;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import java.util.Optional;

/**
 * Alert lifecycle orchestration on top of the TransactionalPublisher:
 * publish (requestId-idempotent, target snapshot), update (new revision),
 * cancel (tombstone + CANCEL_PUSH). RBAC is enforced by the router BEFORE
 * these methods run; scope resolution uses the immutable TargetResolver.
 */
public final class AlertService {
  private static final Logger LOG = LoggerFactory.getLogger(AlertService.class);

  /** Outcome of a publish/update/cancel command for COMMAND_RESULT. */
  public record CommandOutcome(boolean ok, boolean duplicate, String alertId, int revision,
                               int deliveryCount, String code, String message) {
    static CommandOutcome ok(String alertId, int revision, int deliveryCount, boolean duplicate) {
      return new CommandOutcome(true, duplicate, alertId, revision, deliveryCount, null, null);
    }
    static CommandOutcome error(String code, String message) {
      return new CommandOutcome(false, false, null, 0, 0, code, message);
    }
  }

  public record Scope(String buildingId, Integer floorNumber, String floorId, String zoneCode) {}

  /** Wake-up hook carrying optional floor/zone scope for scoped Ed25519 ALERT_HINTs. */
  @FunctionalInterface
  public interface HintSink {
    void emit(String alertId, int revision, Integer floorNumber, String zoneCode);
  }

  private static final java.util.regex.Pattern ZONE_WITH_FLOOR =
      java.util.regex.Pattern.compile("(?i)^F(\\d{1,2})-([A-Z0-9]+)$");

  /** Keeps every alert far below one frame and readable on a small screen. */
  static final int MAX_TITLE = 120;
  static final int MAX_INSTRUCTION = 1000;
  /** category, urgency, severity, certainty: codes, not text. */
  static final int MAX_CODE = 64;

  private final AlertRepo alerts;
  private final DeliveryRepo deliveries;
  private final ServerStore store;
  private final TransactionalPublisher publisher;
  private final FanoutEngine engine;
  private volatile TargetResolver targets;
  private final AuditService audit;
  private final MetricsRegistry metrics;
  private final StatusNotifier status;
  private final Clock clock;
  /** Wake-up hook fired after a committed publish/update; never fails a command. */
  private volatile HintSink hintSink = (alertId, revision, floorNumber, zoneCode) -> { };
  /** HA replication state-change hook fired after committed publish/update/cancel. */
  private volatile Runnable stateChangeHook = () -> { };
  /** Optional live online-device supplier used when online-only targeting is active. */
  private volatile Supplier<Set<String>> onlineDeviceIdsSupplier;
  private volatile boolean targetOnlineOnlyDefault;
  /** Optional asynchronous Off-LAN notification dispatcher (called strictly after DB commit). */
  private volatile OffsiteNotificationService offsiteNotifier;

  public AlertService(AlertRepo alerts, DeliveryRepo deliveries, ServerStore store,
                      TransactionalPublisher publisher, FanoutEngine engine, TargetResolver targets,
                      AuditService audit, MetricsRegistry metrics, StatusNotifier status, Clock clock) {
    this.alerts = Objects.requireNonNull(alerts);
    this.deliveries = Objects.requireNonNull(deliveries);
    this.store = Objects.requireNonNull(store);
    this.publisher = Objects.requireNonNull(publisher);
    this.engine = Objects.requireNonNull(engine);
    this.targets = Objects.requireNonNull(targets);
    this.audit = Objects.requireNonNull(audit);
    this.metrics = Objects.requireNonNull(metrics);
    this.status = Objects.requireNonNull(status);
    this.clock = Objects.requireNonNull(clock);
  }

  public void setHintSink(BiConsumer<String, Integer> sink) {
    Objects.requireNonNull(sink);
    this.hintSink = (alertId, revision, floorNumber, zoneCode) -> sink.accept(alertId, revision);
  }

  public void setScopedHintSink(HintSink sink) {
    this.hintSink = Objects.requireNonNull(sink);
  }

  public void setStateChangeHook(Runnable hook) {
    this.stateChangeHook = hook == null ? () -> { } : hook;
  }

  public void setOnlineDeviceIdsSupplier(Supplier<Set<String>> supplier) {
    this.onlineDeviceIdsSupplier = supplier;
  }

  public void setTargetOnlineOnlyDefault(boolean onlineOnly) {
    this.targetOnlineOnlyDefault = onlineOnly;
  }

  public void setOffsiteNotifier(OffsiteNotificationService notifier) {
    this.offsiteNotifier = notifier;
  }

  private String resolveZoneLabel(String buildingId, String zoneCode) {
    if (zoneCode == null || zoneCode.isBlank()) return null;
    try {
      return store.zoneLabels(buildingId).getOrDefault(zoneCode, zoneCode);
    } catch (SQLException e) {
      return zoneCode;
    }
  }

  private String resolveActorName(String userId) {
    if (userId == null || userId.isBlank()) return null;
    try {
      return store.usernameById(userId).orElse(userId);
    } catch (SQLException e) {
      return userId;
    }
  }

  private void notifyStateChanged() {
    try {
      stateChangeHook.run();
    } catch (RuntimeException e) {
      LOG.debug("alert state change hook error: {}", e.toString());
    }
  }

  /** Rebuilds the in-memory target index from enabled devices in SQLite (live enroll/toggle). */
  public void refreshTargets() throws SQLException {
    this.targets = TargetResolver.of(store.deviceLocations());
  }

  private void fireHint(String alertId, int revision, Integer floorNumber, String zoneCode) {
    try {
      hintSink.emit(alertId, revision, floorNumber, zoneCode);
    } catch (RuntimeException e) {
      LOG.warn("hint sink failed alertId={}", alertId, e); // advisory channel: TLS push still delivers
    }
  }

  /** Resolves a publish scope to a floorId (RBAC) + device snapshot. */
  public Scope resolveScope(String buildingId, Integer floorNumber, String zoneCode)
      throws SQLException {
    String cleanZone = (zoneCode == null || zoneCode.isBlank()) ? null : zoneCode.trim().toUpperCase();
    Integer resolvedFloor = floorNumber;
    if (cleanZone != null && resolvedFloor == null) {
      var m = ZONE_WITH_FLOOR.matcher(cleanZone);
      if (m.matches()) {
        resolvedFloor = Integer.parseInt(m.group(1));
        cleanZone = String.format("F%02d-%s", resolvedFloor, m.group(2));
      } else {
        throw new Json.BadPayload("zoneCode requires floorNumber or Fxx-Y format: " + zoneCode);
      }
    }
    String floorId = null;
    if (resolvedFloor != null) {
      floorId = store.floorId(buildingId, resolvedFloor).orElse(null);
      if (floorId == null) {
        throw new Json.BadPayload("unknown floorNumber " + resolvedFloor + " in " + buildingId);
      }
    }
    // accept both the bare zone letter ("A") and the full zone_code ("F01-A")
    String normalizedZone = cleanZone;
    if (cleanZone != null && resolvedFloor != null && cleanZone.length() == 1) {
      normalizedZone = String.format("F%02d-%s", resolvedFloor, cleanZone);
    }
    return new Scope(buildingId, resolvedFloor, floorId, normalizedZone);
  }

  public List<String> resolveTargets(Scope scope) {
    TargetResolver current = targets;
    if (scope.floorId() != null && scope.zoneCode() != null) {
      return current.resolveZone(scope.buildingId(), scope.floorId(), scope.zoneCode());
    }
    if (scope.floorId() != null) {
      return current.resolveFloor(scope.buildingId(), scope.floorId());
    }
    if (scope.zoneCode() != null) {
      throw new Json.BadPayload("zoneCode requires floorNumber: " + scope.zoneCode());
    }
    return current.resolveBuilding(scope.buildingId());
  }

  private boolean sameSubmission(ServerStore.OperationRow op, String userId, String category,
                                 Priority priority, String title, String instruction,
                                 String metaJson, Instant expiresAt) throws SQLException {
    if (!"PUBLISH".equals(op.kind()) || !Objects.equals(op.requestedBy(), userId)) return false;
    var alert = alerts.findById(op.alertId());
    var revision = alerts.findRevision(op.alertId(), op.revision());
    if (alert.isEmpty() || revision.isEmpty()) return false;
    return Objects.equals(alert.get().category(), category)
        && alert.get().priority() == priority
        && Objects.equals(revision.get().title(), title)
        && Objects.equals(revision.get().body(), instruction)
        && Objects.equals(revision.get().metadataJson(), metaJson)
        && Objects.equals(alert.get().expiresAt(), expiresAt);
  }

  /**
   * Publishes an alert atomically. Duplicate requestId returns the ORIGINAL
   * alert (idempotent replay, no second fanout).
   */
  public CommandOutcome publish(String requestId, String userId, String incidentId, Scope scope,
                                String category, Priority priority, String title, String instruction,
                                boolean simulation, String urgency, String severity, String certainty,
                                Instant expiresAt, String correlationId) {
    return publish(requestId, userId, incidentId, scope, category, priority, title, instruction,
        simulation, urgency, severity, certainty, expiresAt, correlationId, null);
  }

  public CommandOutcome publish(String requestId, String userId, String incidentId, Scope scope,
                                String category, Priority priority, String title, String instruction,
                                boolean simulation, String urgency, String severity, String certainty,
                                Instant expiresAt, String correlationId, Boolean onlineOnlyOverride) {
    CommandOutcome tooLong = tooLong(title, instruction);
    if (tooLong != null) return tooLong;
    for (String code : new String[] {category, urgency, severity, certainty}) {
      if (code != null && code.length() > MAX_CODE) {
        return CommandOutcome.error("BAD_REQUEST",
            "category, urgency, severity and certainty are at most " + MAX_CODE + " characters");
      }
    }
    try {
      ObjectNode meta = Json.obj();
      ObjectNode scopeNode = meta.putObject("scope");
      scopeNode.put("buildingId", scope.buildingId());
      if (scope.floorNumber() != null) scopeNode.put("floorNumber", scope.floorNumber());
      if (scope.zoneCode() != null) scopeNode.put("zoneCode", scope.zoneCode());
      meta.put("simulation", simulation);
      meta.put("urgency", urgency);
      meta.put("severity", severity);
      meta.put("certainty", certainty);
      if (incidentId != null) meta.put("incidentId", incidentId);
      String metaJson = Json.write(meta);

      // Check replay BEFORE resolving targets: enrollment changes or an empty
      // current scope must not turn an identical command into CONFLICT/NO_TARGETS.
      Optional<ServerStore.OperationRow> existing = requestId == null
          ? Optional.empty() : store.findOperationByRequestId(requestId);
      if (existing.isPresent()) {
        ServerStore.OperationRow op = existing.get();
        if (!sameSubmission(op, userId, category, priority, title, instruction, metaJson, expiresAt)) {
          audit.append(userId, "PUBLISH_CONFLICT", scope.buildingId(), "CONFLICT", correlationId,
              Json.obj().put("requestId", requestId).put("alertId", op.alertId()));
          return CommandOutcome.error("CONFLICT", "requestId reused with a different payload");
        }
        audit.append(userId, "PUBLISH_DUPLICATE", scope.buildingId(), "DUPLICATE", correlationId,
            Json.obj().put("requestId", requestId).put("alertId", op.alertId()));
        return CommandOutcome.ok(op.alertId(), op.revision(), 0, true);
      }

      if (incidentId != null && store.findIncident(incidentId)
          .filter(i -> i.buildingId().equals(scope.buildingId())).isEmpty()) {
        return CommandOutcome.error("NOT_FOUND", "unknown incident: " + incidentId);
      }

      List<String> resolved = resolveTargets(scope);
      boolean onlineOnly = onlineOnlyOverride != null ? onlineOnlyOverride : targetOnlineOnlyDefault;
      final List<String> deviceIds = (onlineOnly && onlineDeviceIdsSupplier != null)
          ? resolved.stream().filter(onlineDeviceIdsSupplier.get()::contains).toList()
          : resolved;
      if (deviceIds.isEmpty()) {
        return CommandOutcome.error("NO_TARGETS",
            onlineOnly
                ? "Không có thiết bị nào đang trực tuyến trong phạm vi này"
                : "scope resolves to zero devices");
      }
      TransactionalPublisher.Request req = new TransactionalPublisher.Request(
          requestId, scope.buildingId(), userId, category, priority, title, instruction,
          metaJson, expiresAt, deviceIds);
      TransactionalPublisher.Result result;
      try {
        result = publisher.publish(req, alertId -> {
          ObjectNode auditPayload = Json.obj()
              .put("requestId", requestId)
              .put("alertId", alertId)
              .put("category", category)
              .put("priority", priority.name())
              .put("title", title)
              .put("targets", deviceIds.size());
          if (scope.floorNumber() != null) auditPayload.put("floorNumber", scope.floorNumber());
          if (scope.zoneCode() != null) auditPayload.put("zoneCode", scope.zoneCode());
          return new AuditEvent(Json.uuid(), clock.instant(), userId,
              "PUBLISH", scope.buildingId(), "OK", correlationId, Json.write(auditPayload));
        });
      } catch (SQLException duplicateRace) {
        Optional<ServerStore.OperationRow> winner = store.findOperationByRequestId(requestId);
        if (winner.isPresent()) {
          ServerStore.OperationRow op = winner.get();
          if (!sameSubmission(op, userId, category, priority, title, instruction, metaJson, expiresAt)) {
            return CommandOutcome.error("CONFLICT", "requestId reused with a different payload");
          }
          return CommandOutcome.ok(op.alertId(), op.revision(), 0, true);
        }
        throw duplicateRace;
      }
      if (incidentId != null) {
        store.linkIncidentAlert(incidentId, result.alert().id());
        store.insertIncidentEvent(incidentId, "ALERT_PUBLISHED", userId, correlationId,
            Json.write(Json.obj().put("alertId", result.alert().id())));
      }
      metrics.incPublished();
      status.alertsChanged();
      notifyStateChanged();
      fireHint(result.alert().id(), 1, scope.floorNumber(), scope.zoneCode());
      OffsiteNotificationService offsite = this.offsiteNotifier;
      if (offsite != null) {
        try {
          offsite.onAlertPublished(
              result.alert().id(), 1, priority, category, title, instruction,
              scope.floorNumber(), scope.zoneCode(),
              resolveZoneLabel(scope.buildingId(), scope.zoneCode()),
              userId, resolveActorName(userId), simulation, expiresAt);
        } catch (RuntimeException e) {
          LOG.warn("offsite publish hook failed alertId={}: {}", result.alert().id(), e.toString());
        }
      }
      return CommandOutcome.ok(result.alert().id(), 1, result.deliveries().size(), false);
    } catch (SQLException e) {
      LOG.warn("publish failed requestId={}", requestId, e);
      // NFR-017 (S-04): details stay in the log, never on the wire
      return CommandOutcome.error("INTERNAL", "publish failed");
    }
  }

  private static CommandOutcome tooLong(String title, String instruction) {
    if (title != null && title.codePointCount(0, title.length()) > MAX_TITLE) {
      return CommandOutcome.error("BAD_REQUEST", "title longer than " + MAX_TITLE + " characters");
    }
    if (instruction != null && instruction.codePointCount(0, instruction.length()) > MAX_INSTRUCTION) {
      return CommandOutcome.error("BAD_REQUEST",
          "instruction longer than " + MAX_INSTRUCTION + " characters");
    }
    return null;
  }

  /** New revision of an ACTIVE alert; stale deliveries are superseded. */
  public CommandOutcome update(String requestId, String userId, String alertId, String title,
                               String instruction, String correlationId) {
    CommandOutcome tooLong = tooLong(title, instruction);
    if (tooLong != null) return tooLong;
    try {
      Optional<ServerStore.OperationRow> existing = store.findOperationByRequestId(requestId);
      if (existing.isPresent()) {
        return replay(existing.get(), "UPDATE", alertId, title, instruction);
      }
      Optional<Alert> alertOpt = alerts.findById(alertId);
      if (alertOpt.isEmpty()) return CommandOutcome.error("NOT_FOUND", "unknown alert: " + alertId);
      Alert alert = alertOpt.get();
      if (alert.state() != AlertState.ACTIVE) {
        return CommandOutcome.error("CONFLICT", "alert not ACTIVE: " + alert.state());
      }
      int newRevision = alert.currentRevision() + 1;
      AlertRevision old = alerts.findRevision(alertId, alert.currentRevision()).orElseThrow();
      String newTitle = title == null ? old.title() : title;
      String newBody = instruction == null ? old.body() : instruction;
      // S-09: revision + current_revision + targets + deliveries + supersede +
      // operation commit as ONE transaction; enqueue only AFTER commit.
      List<Delivery> fresh = store.applyUpdate(alertId, newRevision, newTitle, newBody,
          old.metadataJson(), userId, requestId,
          sha256(alertId + "\n" + newRevision + "\n" + newTitle + "\n" + newBody));
      engine.recoverEnqueue(fresh); // continuation of an owned alert lifecycle
      Integer hintFloor = null;
      String hintZone = null;
      boolean sim = true;
      try {
        JsonNode oldMeta = Json.MAPPER.readTree(old.metadataJson() == null ? "{}" : old.metadataJson());
        JsonNode scopeNode = oldMeta.path("scope");
        if (scopeNode.hasNonNull("floorNumber")) hintFloor = scopeNode.get("floorNumber").asInt();
        if (scopeNode.hasNonNull("zoneCode")) hintZone = scopeNode.get("zoneCode").asText();
        sim = oldMeta.path("simulation").asBoolean(true);
      } catch (Exception ignored) { }
      ObjectNode updAudit = Json.obj()
          .put("requestId", requestId)
          .put("alertId", alertId)
          .put("revision", newRevision)
          .put("category", alert.category())
          .put("priority", alert.priority().name())
          .put("title", newTitle);
      if (hintFloor != null) updAudit.put("floorNumber", hintFloor);
      if (hintZone != null && !hintZone.isBlank()) updAudit.put("zoneCode", hintZone);
      audit.append(userId, "UPDATE", alert.buildingId(), "OK", correlationId, updAudit);
      status.alertsChanged();
      notifyStateChanged();
      fireHint(alertId, newRevision, hintFloor, hintZone);
      OffsiteNotificationService offsite = this.offsiteNotifier;
      if (offsite != null) {
        try {
          offsite.onAlertUpdated(
              alertId, newRevision, alert.priority(), alert.category(), newTitle, newBody,
              hintFloor, hintZone, resolveZoneLabel(alert.buildingId(), hintZone),
              userId, resolveActorName(userId), sim, alert.expiresAt());
        } catch (RuntimeException e) {
          LOG.warn("offsite update hook failed alertId={}: {}", alertId, e.toString());
        }
      }
      return CommandOutcome.ok(alertId, newRevision, fresh.size(), false);
    } catch (ServerStore.ConflictException e) {
      Optional<ServerStore.OperationRow> winner = operationWinner(requestId, e);
      if (winner.isPresent()) {
        try {
          return replay(winner.get(), "UPDATE", alertId, title, instruction);
        } catch (SQLException lookupFailed) {
          LOG.warn("replay check failed requestId={}", requestId, lookupFailed);
        }
      }
      return CommandOutcome.error("CONFLICT", e.getMessage());
    } catch (SQLException e) {
      LOG.warn("update failed alertId={}", alertId, e);
      Optional<ServerStore.OperationRow> winner = operationWinner(requestId, e);
      if (winner.isPresent()) {
        try {
          return replay(winner.get(), "UPDATE", alertId, title, instruction);
        } catch (SQLException lookupFailed) {
          LOG.warn("replay check failed requestId={}", requestId, lookupFailed);
        }
      }
      // NFR-017 (S-04): details stay in the log, never on the wire
      return CommandOutcome.error("INTERNAL", "update failed");
    }
  }

  /** Cancel tombstone: alert CANCELLED, deliveries CANCELLED, CANCEL_PUSH fanout. */
  public CommandOutcome cancel(String requestId, String userId, String alertId, String reason,
                               String correlationId) {
    if (reason != null && reason.codePointCount(0, reason.length()) > MAX_INSTRUCTION) {
      return CommandOutcome.error("BAD_REQUEST", "reason longer than " + MAX_INSTRUCTION + " characters");
    }
    try {
      Optional<ServerStore.OperationRow> existing = store.findOperationByRequestId(requestId);
      if (existing.isPresent()) {
        return replay(existing.get(), "CANCEL", alertId, null, null);
      }
      Optional<Alert> alertOpt = alerts.findById(alertId);
      if (alertOpt.isEmpty()) return CommandOutcome.error("NOT_FOUND", "unknown alert: " + alertId);
      Alert alert = alertOpt.get();
      if (alert.state() == AlertState.CANCELLED) {
        return CommandOutcome.ok(alertId, alert.currentRevision(), 0, true);
      }
      if (alert.state() != AlertState.ACTIVE) {
        return CommandOutcome.error("CONFLICT", "alert not ACTIVE: " + alert.state());
      }
      // S-09: tombstones + operation commit as ONE transaction; fanout after commit.
      ServerStore.CancelResult result = store.applyCancel(alertId, alert.currentRevision(), userId,
          requestId, sha256(alertId + "\nCANCEL\n" + reason));
      engine.cancelAlert(alertId);
      ObjectNode payload = Json.obj();
      payload.put("alertId", alertId);
      payload.put("revision", alert.currentRevision());
      payload.put("operationId", result.operation().id());
      payload.put("reason", reason == null ? "" : reason);
      payload.put("simulation", true);
      Envelope cancelPush = new Envelope(Protocol.VERSION, "CANCEL_PUSH", Json.uuid(), requestId,
          Json.ts(clock.instant()), payload);
      engine.fanoutControl(alert.priority(), cancelPush, result.deviceIds());
      Integer cancelFloor = null;
      String cancelZone = null;
      String cancelTitle = "";
      boolean cancelSim = true;
      Optional<AlertRevision> curRev = alerts.findRevision(alertId, alert.currentRevision());
      if (curRev.isPresent()) {
        cancelTitle = curRev.get().title();
        try {
          JsonNode meta = Json.MAPPER.readTree(
              curRev.get().metadataJson() == null ? "{}" : curRev.get().metadataJson());
          JsonNode scopeNode = meta.path("scope");
          if (scopeNode.hasNonNull("floorNumber")) cancelFloor = scopeNode.get("floorNumber").asInt();
          if (scopeNode.hasNonNull("zoneCode")) cancelZone = scopeNode.get("zoneCode").asText();
          cancelSim = meta.path("simulation").asBoolean(true);
        } catch (Exception ignored) { }
      }
      ObjectNode cancelAudit = Json.obj()
          .put("requestId", requestId)
          .put("alertId", alertId)
          .put("category", alert.category())
          .put("priority", alert.priority().name())
          .put("title", cancelTitle)
          .put("reason", reason == null ? "" : reason);
      if (cancelFloor != null) cancelAudit.put("floorNumber", cancelFloor);
      if (cancelZone != null && !cancelZone.isBlank()) cancelAudit.put("zoneCode", cancelZone);
      audit.append(userId, "CANCEL", alert.buildingId(), "OK", correlationId, cancelAudit);
      status.alertsChanged();
      notifyStateChanged();
      OffsiteNotificationService offsite = this.offsiteNotifier;
      if (offsite != null) {
        try {
          offsite.onAlertCancelled(
              alertId, alert.currentRevision(), alert.category(), cancelTitle, reason,
              cancelFloor, cancelZone, resolveZoneLabel(alert.buildingId(), cancelZone),
              userId, resolveActorName(userId), cancelSim);
        } catch (RuntimeException e) {
          LOG.warn("offsite cancel hook failed alertId={}: {}", alertId, e.toString());
        }
      }
      return CommandOutcome.ok(alertId, alert.currentRevision(), result.deviceIds().size(), false);
    } catch (ServerStore.ConflictException e) {
      Optional<ServerStore.OperationRow> winner = operationWinner(requestId, e);
      if (winner.isPresent()) {
        try {
          return replay(winner.get(), "CANCEL", alertId, null, null);
        } catch (SQLException lookupFailed) {
          LOG.warn("replay check failed requestId={}", requestId, lookupFailed);
        }
      }
      return CommandOutcome.error("CONFLICT", e.getMessage());
    } catch (SQLException e) {
      LOG.warn("cancel failed alertId={}", alertId, e);
      Optional<ServerStore.OperationRow> winner = operationWinner(requestId, e);
      if (winner.isPresent()) {
        try {
          return replay(winner.get(), "CANCEL", alertId, null, null);
        } catch (SQLException lookupFailed) {
          LOG.warn("replay check failed requestId={}", requestId, lookupFailed);
        }
      }
      return CommandOutcome.error("INTERNAL", "cancel failed");
    }
  }

  /** A reused requestId is a duplicate only for the same command; anything else did not happen. */
  private CommandOutcome replay(ServerStore.OperationRow op, String kind, String alertId,
                                String title, String instruction) throws SQLException {
    boolean same = kind.equals(op.kind()) && op.alertId().equals(alertId);
    if (same && (title != null || instruction != null)) {
      AlertRevision applied = alerts.findRevision(alertId, op.revision()).orElseThrow();
      same = (title == null || title.equals(applied.title()))
          && (instruction == null || instruction.equals(applied.body()));
    }
    return same ? CommandOutcome.ok(op.alertId(), op.revision(), 0, true)
        : CommandOutcome.error("CONFLICT", "requestId reused by a different command");
  }

  /** Concurrent requestId replay: the UNIQUE race winner's operation, if any. */
  private Optional<ServerStore.OperationRow> operationWinner(String requestId, SQLException cause) {
    try {
      return store.findOperationByRequestId(requestId);
    } catch (SQLException lookupFailed) {
      cause.addSuppressed(lookupFailed);
      return Optional.empty();
    }
  }

  private static String sha256(String canonical) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      return HexFormat.of().formatHex(digest.digest(canonical.getBytes(StandardCharsets.UTF_8)));
    } catch (Exception e) {
      throw new IllegalStateException("SHA-256 unavailable", e);
    }
  }
}
