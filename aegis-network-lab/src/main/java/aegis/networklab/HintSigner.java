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
    Integer normFloor = (floorNumber != null && floorNumber > 0) ? floorNumber : null;
    String normZone = (zoneCode != null && !zoneCode.isBlank()) ? zoneCode : null;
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
    if (Math.abs(nowMillis - h.issuedAtMillis()) > MAX_SKEW_MILLIS) return false;
    try {
      Signature s = Signature.getInstance("Ed25519");
      s.initVerify(key);
      s.update(canonical(h.alertId(), h.revision(), h.serverId(), h.issuedAtMillis(),
          h.floorNumber(), h.zoneCode()));
      return s.verify(Base64.getDecoder().decode(h.signature()));
    } catch (GeneralSecurityException | IllegalArgumentException e) {
      return false; // malformed signature = forged
    }
  }

  /**
   * Canonical signing payload — MUST stay byte-for-byte identical to
   * {@code firmware/zone-beacon/src/hint_listener.cpp}.
   * Unambiguous: ids and zoneCode are restricted to [A-Za-z0-9._:-] by the codec, so '|' cannot appear.
   */
  static byte[] canonical(String alertId, long revision, String serverId, long issuedAt,
                          Integer floorNumber, String zoneCode) {
    String base = AlertHint.TYPE + "|" + alertId + "|" + revision + "|" + serverId + "|" + issuedAt;
    if ((floorNumber == null || floorNumber <= 0) && (zoneCode == null || zoneCode.isEmpty())) {
      return base.getBytes(StandardCharsets.UTF_8);
    }
    int f = floorNumber == null ? 0 : floorNumber;
    String z = zoneCode == null ? "" : zoneCode;
    return (base + "|" + f + "|" + z).getBytes(StandardCharsets.UTF_8);
  }
}
