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
    try {
      Signature s = Signature.getInstance("Ed25519");
      s.initSign(keys.getPrivate());
      s.update(canonical(alertId, revision, serverId, issuedAtMillis));
      return new AlertHint(alertId, revision, serverId, issuedAtMillis,
          Base64.getEncoder().encodeToString(s.sign()));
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
      s.update(canonical(h.alertId(), h.revision(), h.serverId(), h.issuedAtMillis()));
      return s.verify(Base64.getDecoder().decode(h.signature()));
    } catch (GeneralSecurityException | IllegalArgumentException e) {
      return false; // malformed signature = forged
    }
  }

  /** Unambiguous: ids are restricted to [A-Za-z0-9._:-] by the codec, so '|' cannot appear. */
  private static byte[] canonical(String alertId, long revision, String serverId, long issuedAt) {
    return (AlertHint.TYPE + "|" + alertId + "|" + revision + "|" + serverId + "|" + issuedAt)
        .getBytes(StandardCharsets.UTF_8);
  }
}
