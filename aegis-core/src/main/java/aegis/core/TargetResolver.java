package aegis.core;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Immutable snapshot resolving target deviceIds by building, floor, or zone.
 *
 * <p>The device collection is copied and indexed once at construction; later mutation of
 * the source has no effect. Query results are sorted, deduplicated, unmodifiable lists;
 * unknown scopes yield an empty list. A deviceId registered twice with the same location
 * is collapsed; conflicting locations for one deviceId throw {@link IllegalArgumentException}.
 * Devices with a null zone appear in building/floor results but in no zone result.
 */
public final class TargetResolver {

    private record FloorKey(String buildingId, String floorId) {}

    private record ZoneKey(String buildingId, String floorId, String zoneId) {}

    private final Map<String, List<String>> byBuilding;
    private final Map<FloorKey, List<String>> byFloor;
    private final Map<ZoneKey, List<String>> byZone;
    private final int deviceCount;

    public TargetResolver(Collection<DeviceLocation> devices) {
        Objects.requireNonNull(devices, "devices");
        Map<String, DeviceLocation> registry = new LinkedHashMap<>();
        Map<String, Set<String>> zonesByDevice = new LinkedHashMap<>();
        for (DeviceLocation device : devices) {
            Objects.requireNonNull(device, "device");
            DeviceLocation previous = registry.putIfAbsent(device.deviceId(), device);
            if (previous != null && (!previous.buildingId().equals(device.buildingId())
                    || !previous.floorId().equals(device.floorId()))) {
                throw new IllegalArgumentException(
                        "conflicting locations for device " + device.deviceId() + ": " + previous + " vs " + device);
            }
            if (device.zoneId() != null) {
                zonesByDevice.computeIfAbsent(device.deviceId(), k -> new LinkedHashSet<>())
                        .add(device.zoneId());
            }
        }
        Map<String, List<String>> buildings = new HashMap<>();
        Map<FloorKey, List<String>> floors = new HashMap<>();
        Map<ZoneKey, List<String>> zones = new HashMap<>();
        for (DeviceLocation device : registry.values()) {
            buildings.computeIfAbsent(device.buildingId(), k -> new ArrayList<>()).add(device.deviceId());
            floors.computeIfAbsent(new FloorKey(device.buildingId(), device.floorId()), k -> new ArrayList<>())
                    .add(device.deviceId());
            for (String zoneId : zonesByDevice.getOrDefault(device.deviceId(), Set.of())) {
                zones.computeIfAbsent(new ZoneKey(device.buildingId(), device.floorId(), zoneId),
                        k -> new ArrayList<>()).add(device.deviceId());
            }
        }
        this.byBuilding = freeze(buildings);
        this.byFloor = freeze(floors);
        this.byZone = freeze(zones);
        this.deviceCount = registry.size();
    }

    public static TargetResolver of(Collection<DeviceLocation> devices) {
        return new TargetResolver(devices);
    }

    public List<String> resolveBuilding(String buildingId) {
        Objects.requireNonNull(buildingId, "buildingId");
        return byBuilding.getOrDefault(buildingId, List.of());
    }

    public List<String> resolveFloor(String buildingId, String floorId) {
        Objects.requireNonNull(buildingId, "buildingId");
        Objects.requireNonNull(floorId, "floorId");
        return byFloor.getOrDefault(new FloorKey(buildingId, floorId), List.of());
    }

    public List<String> resolveZone(String buildingId, String floorId, String zoneId) {
        Objects.requireNonNull(buildingId, "buildingId");
        Objects.requireNonNull(floorId, "floorId");
        Objects.requireNonNull(zoneId, "zoneId");
        return byZone.getOrDefault(new ZoneKey(buildingId, floorId, zoneId), List.of());
    }

    /** Number of distinct devices in the snapshot. */
    public int deviceCount() {
        return deviceCount;
    }

    private static <K> Map<K, List<String>> freeze(Map<K, List<String>> source) {
        Map<K, List<String>> frozen = new HashMap<>();
        source.forEach((key, ids) -> {
            Collections.sort(ids);
            frozen.put(key, List.copyOf(ids));
        });
        return Map.copyOf(frozen);
    }
}
