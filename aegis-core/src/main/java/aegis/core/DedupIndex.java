package aegis.core;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Bounded, idempotent delivery deduplication keyed by {@code (alertId, deviceId)}
 * with monotonic revisions and LRU eviction.
 *
 * <p>{@link #seen} returns {@code false} on first sight of a revision newer than anything
 * recorded for that alert+device (deliver it), and {@code true} for exact duplicates and
 * stale revisions (suppress them). Repeated calls never change state after the first —
 * the index is idempotent. Thread-safe: concurrent first sights of the same key resolve
 * to exactly one {@code false}.
 */
public final class DedupIndex {

    /** Default maximum cached (alertId, deviceId) entries before LRU eviction. */
    public static final int DEFAULT_MAX_ENTRIES = 100_000;

    private record Key(String alertId, String deviceId) {}

    private final int maxEntries;
    private final LinkedHashMap<Key, Long> highestRevision;

    public DedupIndex() {
        this(DEFAULT_MAX_ENTRIES);
    }

    public DedupIndex(int maxEntries) {
        if (maxEntries < 1) {
            throw new IllegalArgumentException("maxEntries must be >= 1: " + maxEntries);
        }
        this.maxEntries = maxEntries;
        this.highestRevision = new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Key, Long> eldest) {
                return size() > DedupIndex.this.maxEntries;
            }
        };
    }

    /** {@code true} = duplicate/stale, suppress; {@code false} = first sight, deliver. */
    public synchronized boolean seen(String alertId, long revision, String deviceId) {
        Objects.requireNonNull(alertId, "alertId");
        Objects.requireNonNull(deviceId, "deviceId");
        Key key = new Key(alertId, deviceId);
        Long max = highestRevision.get(key);
        if (max == null || revision > max) {
            highestRevision.put(key, revision);
            return false;
        }
        return true;
    }

    /** Removes a single {@code (alertId, deviceId)} entry if present. */
    public synchronized boolean remove(String alertId, String deviceId) {
        Objects.requireNonNull(alertId, "alertId");
        Objects.requireNonNull(deviceId, "deviceId");
        return highestRevision.remove(new Key(alertId, deviceId)) != null;
    }

    /** Removes all tracked entries for {@code alertId}, returning how many were removed. */
    public synchronized int removeAlert(String alertId) {
        Objects.requireNonNull(alertId, "alertId");
        int removed = 0;
        Iterator<Map.Entry<Key, Long>> it = highestRevision.entrySet().iterator();
        while (it.hasNext()) {
            if (it.next().getKey().alertId().equals(alertId)) {
                it.remove();
                removed++;
            }
        }
        return removed;
    }

    /** Current number of tracked entries. */
    public synchronized int size() {
        return highestRevision.size();
    }
}
