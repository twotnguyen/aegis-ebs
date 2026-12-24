package aegis.networklab;

/**
 * Advisory multicast hint (Bài 8): "alert {@code alertId} may have a new revision".
 * NOT a trusted command — carries no content, and the subscriber must fetch the authoritative
 * alert over authenticated TLS before display. {@code revision} is monotonic per alert.
 *
 * <p>{@code issuedAtMillis}/{@code signature} are optional: the production server signs every
 * hint with Ed25519 ({@link HintSigner}) so clients can drop forged datagrams before they cost a
 * SYNC; lab tools still send unsigned hints (both null / 0).
 *
 * <p>{@code floorNumber}/{@code zoneCode} are optional scope hints so out-of-scope devices skip
 * {@code SYNC_REQUEST} (avoiding building-wide thundering herd). Both {@code null} (or
 * {@code floorNumber <= 0} / blank {@code zoneCode}) denote a building-wide hint.
 */
public record AlertHint(String alertId, long revision, String serverId, long issuedAtMillis,
                        String signature, Integer floorNumber, String zoneCode) {
  public static final String TYPE = "ALERT_HINT";

  /** Unsigned, building-wide hint (lab tools, tests). */
  public AlertHint(String alertId, long revision, String serverId) {
    this(alertId, revision, serverId, 0L, null, null, null);
  }

  /** Backward-compatible 5-arg constructor (building-wide hint, no floor/zone scope). */
  public AlertHint(String alertId, long revision, String serverId, long issuedAtMillis,
                   String signature) {
    this(alertId, revision, serverId, issuedAtMillis, signature, null, null);
  }

  public boolean signed() { return signature != null; }

  /**
   * True if this hint applies to a device at {@code (deviceFloor, deviceZone)}.
   * Unscoped hints always match; when a scope field is present and the device knows its own
   * floor/zone, mismatches return {@code false}. Unknown device location fails open ({@code true})
   * for life safety.
   */
  public boolean matchesScope(Integer deviceFloor, String deviceZone) {
    if (floorNumber != null && floorNumber > 0) {
      if (deviceFloor != null && deviceFloor > 0 && !floorNumber.equals(deviceFloor)) {
        return false;
      }
    }
    if (zoneCode != null && !zoneCode.isBlank()) {
      if (deviceZone != null && !deviceZone.isBlank() && !zoneCode.equals(deviceZone)) {
        return false;
      }
    }
    return true;
  }
}
