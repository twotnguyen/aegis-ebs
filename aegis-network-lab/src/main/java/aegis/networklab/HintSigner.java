package aegis.networklab;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

/**
 * Ed25519 (RFC 8032) signatures for multicast hints — the same idea as the digital signature in
 * OASIS CAP 1.2 alerts: anyone on the LAN can SEND a datagram, only the server can SIGN one.
 * The public key reaches devices inside AUTH_RESULT over pinned TLS, never over UDP.
 */
public final class HintSigner {

  /** Accept hints issued at most this far in the past/future (replay + clock-skew window). */
  public static final long MAX_SKEW_MILLIS = 30_000;

  private final KeyPair keys;

  public HintSigner() {
    try {
      this.keys = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("Ed25519 unavailable", e); // part of every JDK 15+
    }
  }

  /** X.509 SubjectPublicKeyInfo, Base64 — what the server hands out in AUTH_RESULT. */
  public String publicKeyBase64() {
    return Base64.getEncoder().encodeToString(keys.getPublic().getEncoded());
  }

  public AlertHint sign(String alertId, long revision, String serverId, long issuedAtMillis) {
    return sign(alertId, revision, serverId, issuedAtMillis, null, null);
  }

  public AlertHint sign(String alertId, long revision, String serverId, long issuedAtMillis,
                        Integer floorNumber, String zoneCode) {
    if (issuedAtMillis <= 0) {
      throw new IllegalArgumentException("issuedAtMillis must be > 0: " + issuedAtMillis);
    }
    validateCanonicalField(alertId, "alertId", true);
    validateCanonicalField(serverId, "serverId", true);
    Integer normFloor = (floorNumber != null && floorNumber > 0) ? floorNumber : null;
    String normZone = (zoneCode != null && !zoneCode.isBlank()) ? zoneCode : null;
    validateCanonicalField(normZone, "zoneCode", false);
    try {
      Signature s = Signature.getInstance("Ed25519");
      s.initSign(keys.getPrivate());
      s.update(canonical(alertId, revision, serverId, issuedAtMillis, normFloor, normZone));
      return new AlertHint(alertId, revision, serverId, issuedAtMillis,
          Base64.getEncoder().encodeToString(s.sign()), normFloor, normZone);
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("sign failed", e);
    }
  }

  public static PublicKey decodePublicKey(String base64) throws GeneralSecurityException {
    try {
      return KeyFactory.getInstance("Ed25519").generatePublic(
          new X509EncodedKeySpec(Base64.getDecoder().decode(base64)));
    } catch (IllegalArgumentException e) {
      throw new GeneralSecurityException("bad key encoding", e);
    }
  }

  /** True only for a valid signature by {@code key} on a hint issued within the skew window. */
  public static boolean verify(AlertHint h, PublicKey key, long nowMillis) {
    if (h == null || key == null || !h.signed()) return false;
    long issuedAt = h.issuedAtMillis();
    if (issuedAt <= 0) return false;
    long minAllowed = nowMillis < Long.MIN_VALUE + MAX_SKEW_MILLIS
        ? Long.MIN_VALUE : nowMillis - MAX_SKEW_MILLIS;
    long maxAllowed = nowMillis > Long.MAX_VALUE - MAX_SKEW_MILLIS
        ? Long.MAX_VALUE : nowMillis + MAX_SKEW_MILLIS;
    if (issuedAt < minAllowed || issuedAt > maxAllowed) return false;
    if (hasInvalidCanonicalField(h.alertId(), true)
        || hasInvalidCanonicalField(h.serverId(), true)
        || hasInvalidCanonicalField(h.zoneCode(), false)) {
      return false;
    }
    try {
      Signature s = Signature.getInstance("Ed25519");
      s.initVerify(key);
      s.update(canonical(h.alertId(), h.revision(), h.serverId(), issuedAt,
          h.floorNumber(), h.zoneCode()));
      return s.verify(Base64.getDecoder().decode(h.signature()));
    } catch (GeneralSecurityException | IllegalArgumentException e) {
      return false; // malformed signature = forged
    }
  }

  /**
   * Canonical signing payload — MUST stay byte-for-byte identical to
   * {@code firmware/zone-beacon/src/hint_listener.cpp}.
   * Unambiguous: ids and zoneCode cannot contain '|'.
   */
  static byte[] canonical(String alertId, long revision, String serverId, long issuedAt,
                          Integer floorNumber, String zoneCode) {
    validateCanonicalField(alertId, "alertId", true);
    validateCanonicalField(serverId, "serverId", true);
    boolean blankZone = zoneCode == null || zoneCode.isBlank();
    if (!blankZone) {
      validateCanonicalField(zoneCode, "zoneCode", false);
    }
    String base = AlertHint.TYPE + "|" + alertId + "|" + revision + "|" + serverId + "|" + issuedAt;
    if ((floorNumber == null || floorNumber <= 0) && blankZone) {
      return base.getBytes(StandardCharsets.UTF_8);
    }
    int f = floorNumber == null ? 0 : floorNumber;
    String z = blankZone ? "" : zoneCode;
    return (base + "|" + f + "|" + z).getBytes(StandardCharsets.UTF_8);
  }

  private static boolean hasInvalidCanonicalField(String value, boolean required) {
    if (value == null) return required;
    if (required && value.isBlank()) return true;
    return value.indexOf('|') >= 0;
  }

  private static void validateCanonicalField(String value, String name, boolean required) {
    if (value == null) {
      if (required) throw new IllegalArgumentException(name + " must not be null");
      return;
    }
    if (required && value.isBlank()) {
      throw new IllegalArgumentException(name + " must not be blank");
    }
    if (value.indexOf('|') >= 0) {
      throw new IllegalArgumentException(name + " must not contain '|'");
    }
  }
}
