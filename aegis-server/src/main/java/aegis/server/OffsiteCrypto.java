package aegis.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Objects;

/**
 * Cryptographic primitives for Off-LAN hybrid notifications ({@code aegis-relay/1}):
 * <ul>
 *   <li>AES-256-GCM end-to-end encryption for Remote Relay payloads (32-byte key, 12-byte random IV,
 *       16-byte authentication tag appended to ciphertext, AAD = {@code "aegis-relay/1|<buildingId>|<topic>"}).</li>
 *   <li>HMAC-SHA256 signing ({@code X-AEGIS-Signature: sha256=<lowercase-hex>}) for Generic Webhooks.</li>
 *   <li>Secret preview masking for sanitized Admin UI/API payloads.</li>
 * </ul>
 */
public final class OffsiteCrypto {
  public static final int PROTOCOL_VERSION = 1;
  public static final String AAD_PREFIX = "aegis-relay/1";
  public static final int KEY_BYTES = 32;
  public static final int IV_BYTES = 12;
  public static final int TAG_BITS = 128;
  public static final int TAG_BYTES = 16;

  private static final SecureRandom RANDOM = new SecureRandom();
  private static final HexFormat HEX = HexFormat.of();

  private OffsiteCrypto() {}

  /** Builds the canonical UTF-8 AAD string: {@code "aegis-relay/1|" + buildingId + "|" + topic}. */
  public static String buildAad(String buildingId, String topic) {
    if (buildingId == null || buildingId.isBlank()) {
      throw new IllegalArgumentException("buildingId must not be blank");
    }
    if (topic == null || topic.isBlank()) {
      throw new IllegalArgumentException("topic must not be blank");
    }
    return AAD_PREFIX + "|" + buildingId.trim() + "|" + topic.trim();
  }

  /** Generates a random 256-bit AES key encoded as standard Base64. */
  public static String generateKeyBase64() {
    byte[] raw = new byte[KEY_BYTES];
    RANDOM.nextBytes(raw);
    return Base64.getEncoder().encodeToString(raw);
  }

  /** Generates a high-entropy topic slug: {@code aegis-<building-slug>-<16-lowercase-hex>}. */
  public static String generateTopic(String buildingId) {
    String raw = buildingId == null ? "" : buildingId.toLowerCase(Locale.ROOT);
    String slug = raw.replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
    if (slug.startsWith("aegis-")) {
      slug = slug.substring("aegis-".length());
    }
    if (slug.isEmpty()) slug = "bld";
    if (slug.length() > 24) slug = slug.substring(0, 24).replaceAll("-+$", "");
    if (slug.isEmpty()) slug = "bld";
    byte[] rand = new byte[8];
    RANDOM.nextBytes(rand);
    return "aegis-" + slug + "-" + HEX.formatHex(rand);
  }

  /** Returns true iff {@code keyB64} decodes via standard Base64 to exactly 32 bytes. */
  public static boolean isValidKeyBase64(String keyB64) {
    if (keyB64 == null || keyB64.isBlank()) return false;
    try {
      return Base64.getDecoder().decode(keyB64.trim()).length == KEY_BYTES;
    } catch (IllegalArgumentException e) {
      return false;
    }
  }

  /**
   * Encrypts {@code plaintextJson} using AES-256-GCM with a fresh random 12-byte IV and
   * returns the wire JSON envelope {@code {"v":1,"iv":"<b64>","ct":"<b64>"}}.
   */
  public static String encrypt(String plaintextJson, String keyB64, String aad)
      throws GeneralSecurityException {
    byte[] iv = new byte[IV_BYTES];
    RANDOM.nextBytes(iv);
    return encryptWithIv(plaintextJson, keyB64, aad, iv);
  }

  /** Deterministic package-private overload for cross-language test vector verification. */
  static String encryptWithIv(String plaintextJson, String keyB64, String aad, byte[] iv)
      throws GeneralSecurityException {
    Objects.requireNonNull(plaintextJson, "plaintextJson");
    byte[] key = decodeKey(keyB64);
    if (iv == null || iv.length != IV_BYTES) {
      throw new IllegalArgumentException("IV must be exactly " + IV_BYTES + " bytes");
    }
    Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
    cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG_BITS, iv));
    if (aad != null && !aad.isEmpty()) {
      cipher.updateAAD(aad.getBytes(StandardCharsets.UTF_8));
    }
    byte[] ctAndTag = cipher.doFinal(plaintextJson.getBytes(StandardCharsets.UTF_8));
    ObjectNode env = Json.obj()
        .put("v", PROTOCOL_VERSION)
        .put("iv", Base64.getEncoder().encodeToString(iv))
        .put("ct", Base64.getEncoder().encodeToString(ctAndTag));
    return Json.write(env);
  }

  /**
   * Decrypts an {@code aegis-relay/1} envelope JSON string and verifies the 128-bit GCM auth tag
   * and AAD. Throws {@link GeneralSecurityException} on tampered ciphertext, tag, IV, key, or AAD.
   */
  public static String decrypt(String envelopeJson, String keyB64, String aad)
      throws GeneralSecurityException {
    if (envelopeJson == null || envelopeJson.isBlank()) {
      throw new IllegalArgumentException("envelopeJson must not be blank");
    }
    byte[] key = decodeKey(keyB64);
    JsonNode node;
    try {
      node = Json.MAPPER.readTree(envelopeJson);
    } catch (Exception e) {
      throw new IllegalArgumentException("invalid relay envelope JSON", e);
    }
    if (node == null || !node.isObject() || node.path("v").asInt(-1) != PROTOCOL_VERSION) {
      throw new IllegalArgumentException("unsupported relay envelope version");
    }
    String ivB64 = node.path("iv").asText("");
    String ctB64 = node.path("ct").asText("");
    byte[] iv;
    byte[] ctAndTag;
    try {
      iv = Base64.getDecoder().decode(ivB64);
      ctAndTag = Base64.getDecoder().decode(ctB64);
    } catch (IllegalArgumentException e) {
      throw new IllegalArgumentException("invalid Base64 in relay envelope", e);
    }
    if (iv.length != IV_BYTES) {
      throw new IllegalArgumentException("invalid IV length: " + iv.length);
    }
    if (ctAndTag.length < TAG_BYTES) {
      throw new IllegalArgumentException("ciphertext shorter than GCM tag");
    }
    Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
    cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG_BITS, iv));
    if (aad != null && !aad.isEmpty()) {
      cipher.updateAAD(aad.getBytes(StandardCharsets.UTF_8));
    }
    byte[] plain = cipher.doFinal(ctAndTag);
    return new String(plain, StandardCharsets.UTF_8);
  }

  /** Computes lowercase hex HMAC-SHA256 for webhook payload signing. */
  public static String hmacSha256Hex(String secret, String payload) {
    if (secret == null || secret.isEmpty()) {
      throw new IllegalArgumentException("webhook secret must not be empty");
    }
    Objects.requireNonNull(payload, "payload");
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
      return HEX.formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("HmacSHA256 unavailable", e);
    }
  }

  /** Formats the {@code X-AEGIS-Signature} header value: {@code sha256=<lowercase-hex>}. */
  public static String webhookSignatureHeader(String secret, String payload) {
    return "sha256=" + hmacSha256Hex(secret, payload);
  }

  /** Returns a safe masked preview (never exposes full secret); empty string when unconfigured. */
  public static String maskSecret(String secret) {
    if (secret == null || secret.isBlank()) return "";
    String s = secret.trim();
    if (s.length() <= 4) return "****";
    return "***" + s.substring(s.length() - 4);
  }

  private static byte[] decodeKey(String keyB64) {
    if (keyB64 == null || keyB64.isBlank()) {
      throw new IllegalArgumentException("keyB64 must not be blank");
    }
    byte[] key = Base64.getDecoder().decode(keyB64.trim());
    if (key.length != KEY_BYTES) {
      throw new IllegalArgumentException("AES-256 key must be 32 bytes, got " + key.length);
    }
    return key;
  }
}
