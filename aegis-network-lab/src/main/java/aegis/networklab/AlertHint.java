package aegis.networklab;

/**
 * Advisory multicast hint (Bài 8): "alert {@code alertId} may have a new revision".
 * NOT a trusted command — carries no content, and the subscriber must fetch the authoritative
 * alert over authenticated TLS before display. {@code revision} is monotonic per alert.
 *
 * <p>{@code issuedAtMillis}/{@code signature} are optional: the production server signs every
 * hint with Ed25519 ({@link HintSigner}) so clients can drop forged datagrams before they cost a
 * SYNC; lab tools still send unsigned hints (both null / 0).
 */
public record AlertHint(String alertId, long revision, String serverId, long issuedAtMillis,
                        String signature) {
  public static final String TYPE = "ALERT_HINT";

  /** Unsigned hint (lab tools, tests). */
  public AlertHint(String alertId, long revision, String serverId) {
    this(alertId, revision, serverId, 0L, null);
  }

  public boolean signed() { return signature != null; }
}
