package aegis.server;

import aegis.persistence.Alert;
import aegis.persistence.AlertRevision;
import aegis.persistence.Delivery;
import aegis.protocol.Priority;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Reconnect SYNC: the device receives the latest revision of every ACTIVE
 * alert it targets plus tombstones for cancelled/expired alerts (never
 * redisplayed). Retries stay with the fanout engine: SYNC spends no attempt.
 */
public final class SyncService {

  private final ServerStore store;
  private final Clock clock;

  public SyncService(ServerStore store, Clock clock) {
    this.store = Objects.requireNonNull(store);
    this.clock = Objects.requireNonNull(clock);
  }

  /** Well under the 64 KiB frame limit, leaving room for the envelope. */
  private static final int MAX_PAYLOAD_BYTES = 48 * 1024;
  /** serverTime, deviceId, array names and "more" around the items. */
  private static final int OVERHEAD_BYTES = 256;

  /**
   * Backward-compatible overload when caller passes only alert IDs (revision treated as 0, so
   * active alerts are returned while tombstones are filtered to {@code knownAlertIds}).
   */
  public List<ObjectNode> syncResult(String deviceId, Set<String> knownAlertIds) throws SQLException {
    Map<String, Integer> map = new HashMap<>();
    if (knownAlertIds != null) {
      for (String id : knownAlertIds) map.put(id, 0);
    }
    return syncResult(deviceId, map);
  }

  /**
   * SYNC_RESULT payloads for an authenticated device, highest priority first. Every payload but the
   * last carries {@code more=true}. Active alerts already known at {@code revision >= currentRevision}
   * are skipped; tombstones are limited to alerts the device says it knows.
   */
  // shortcut: the writer queue holds 256 frames (about 3000 live alerts); page the request beyond that
  public List<ObjectNode> syncResult(String deviceId, Map<String, Integer> knownRevisions) throws SQLException {
    Map<String, Integer> known = knownRevisions == null ? Map.of() : knownRevisions;
    List<ObjectNode> alertNodes = new ArrayList<>();
    List<ServerStore.DeviceAlert> active = new ArrayList<>(store.activeAlertsForDevice(deviceId));
    active.sort(Comparator
        .<ServerStore.DeviceAlert, Priority>comparing(da -> da.alert().priority()).reversed()
        .thenComparing(da -> da.alert().createdAt()));
    Set<String> activeIds = new HashSet<>(active.size());
    for (ServerStore.DeviceAlert da : active) {
      Alert alert = da.alert();
      activeIds.add(alert.id());
      AlertRevision revision = da.revision();
      Integer knownRev = known.get(alert.id());
      if (knownRev != null && knownRev >= revision.revision()) {
        continue;
      }
      Delivery delivery = da.delivery();
      ObjectNode a = Json.obj();
      alertNodes.add(a);
      a.put("alertId", alert.id());
      a.put("revision", revision.revision());
      a.put("deliveryId", delivery.id());
      a.put("deliveryState", delivery.state().name());
      a.put("buildingId", alert.buildingId());
      a.put("category", alert.category());
      a.put("priority", alert.priority().name());
      a.put("title", revision.title());
      a.put("instruction", revision.body());
      JsonNode meta = parseMeta(revision.metadataJson());
      a.put("simulation", meta.path("simulation").asBoolean(true));
      if (meta.hasNonNull("incidentId")) a.put("incidentId", meta.get("incidentId").asText());
      JsonNode scope = meta.path("scope");
      if (scope.hasNonNull("floorNumber")) a.put("floorNumber", scope.get("floorNumber").asInt());
      if (scope.hasNonNull("zoneCode")) a.put("zoneCode", scope.get("zoneCode").asText());
      if (alert.expiresAt() != null) a.put("expiresAt", Json.ts(alert.expiresAt()));
      a.put("createdAt", Json.ts(alert.createdAt()));
    }

    Frames frames = new Frames(deviceId);
    for (ObjectNode a : alertNodes) frames.add("alerts", a);
    List<ServerStore.Tombstone> dbTombstones = store.tombstonesForDevice(deviceId);
    Set<String> dbTombstoneIds = new HashSet<>(dbTombstones.size());
    for (ServerStore.Tombstone t : dbTombstones) {
      dbTombstoneIds.add(t.alertId());
      if (!known.containsKey(t.alertId())) continue;
      ObjectNode node = Json.obj();
      node.put("alertId", t.alertId());
      node.put("revision", t.revision());
      node.put("state", t.state().name());
      frames.add("tombstones", node);
    }
    // Reconcile orphaned client alerts that no longer exist in the server DB (e.g. after DB reset)
    for (Map.Entry<String, Integer> entry : known.entrySet()) {
      String id = entry.getKey();
      if (id == null || id.isBlank() || activeIds.contains(id) || dbTombstoneIds.contains(id)) {
        continue;
      }
      int knownRev = entry.getValue() == null ? 1 : Math.max(1, entry.getValue());
      ObjectNode node = Json.obj();
      node.put("alertId", id);
      node.put("revision", knownRev);
      node.put("state", "PURGED");
      node.put("reason", "server_reset");
      frames.add("tombstones", node);
    }
    List<ObjectNode> result = frames.done();
    if (activeIds.isEmpty() && dbTombstoneIds.isEmpty() && !result.isEmpty()) {
      result.get(result.size() - 1).put("fullReset", true);
    }
    return result;
  }

  /** Packs items into payloads no larger than {@link #MAX_PAYLOAD_BYTES}. */
  private final class Frames {
    private final String deviceId;
    private final List<ObjectNode> all = new ArrayList<>();
    private int bytes;

    Frames(String deviceId) {
      this.deviceId = deviceId;
      next();
    }

    private void next() {
      ObjectNode payload = Json.obj();
      payload.put("serverTime", Json.ts(clock.instant()));
      payload.put("deviceId", deviceId);
      payload.putArray("alerts");
      payload.putArray("tombstones");
      payload.put("more", false);
      all.add(payload);
      bytes = OVERHEAD_BYTES;
    }

    void add(String array, ObjectNode item) {
      int size = Json.write(item).getBytes(StandardCharsets.UTF_8).length + 1;
      if (bytes + size > MAX_PAYLOAD_BYTES && bytes > OVERHEAD_BYTES) {
        all.get(all.size() - 1).put("more", true);
        next();
      }
      ((ArrayNode) all.get(all.size() - 1).get(array)).add(item);
      bytes += size;
    }

    List<ObjectNode> done() {
      return all;
    }
  }

  private static JsonNode parseMeta(String metadataJson) {
    try {
      JsonNode n = Json.MAPPER.readTree(metadataJson == null ? "{}" : metadataJson);
      return n.isObject() ? n : Json.obj();
    } catch (Exception e) {
      return Json.obj();
    }
  }
}
