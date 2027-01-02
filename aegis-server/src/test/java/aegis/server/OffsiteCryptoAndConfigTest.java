package aegis.server;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.security.GeneralSecurityException;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for {@link OffsiteCrypto} (AES-256-GCM {@code aegis-relay/1}, HMAC-SHA256)
 * and {@link OffsiteConfig} (atomic POSIX 0600 storage, env overrides, secret masking, SSRF).
 */
class OffsiteCryptoAndConfigTest {

  @Test
  void aesGcmRoundTripAndDeterministicCrossLanguageVector() throws Exception {
    // Deterministic 32-byte key (0x00..0x1f) and 12-byte IV (0xa0..0xab) for Java <-> Dart interop
    byte[] keyBytes = new byte[32];
    for (int i = 0; i < 32; i++) keyBytes[i] = (byte) i;
    byte[] ivBytes = new byte[12];
    for (int i = 0; i < 12; i++) ivBytes[i] = (byte) (0xa0 + i);

    String keyB64 = Base64.getEncoder().encodeToString(keyBytes);
    String ivB64 = Base64.getEncoder().encodeToString(ivBytes);
    String buildingId = "AEGIS-BLD-A";
    String topic = "aegis-bld-a-0123456789abcdef";
    String aad = OffsiteCrypto.buildAad(buildingId, topic);
    assertEquals("aegis-relay/1|AEGIS-BLD-A|aegis-bld-a-0123456789abcdef", aad);

    String plaintext = "{\"v\":1,\"eventId\":\"evt-vec-001\",\"kind\":\"ALERT_PUBLISH\","
        + "\"buildingId\":\"AEGIS-BLD-A\",\"alertId\":\"al-001\",\"revision\":1,"
        + "\"priority\":\"CRITICAL\",\"category\":\"FIRE\","
        + "\"title\":\"Cảnh báo cháy tầng 5\",\"body\":\"Sơ tán ngay theo cầu thang bộ\","
        + "\"floorNumber\":5,\"zoneCode\":\"F05-A\",\"zoneLabel\":\"Phòng Kỹ thuật & Hành lang A\","
        + "\"actor\":\"admin\",\"simulation\":true,\"sentAt\":\"2027-01-02T05:00:00.000000000Z\"}";

    String envelopeJson = OffsiteCrypto.encryptWithIv(plaintext, keyB64, aad, ivBytes);
    JsonNode env = Json.MAPPER.readTree(envelopeJson);
    assertEquals(1, env.path("v").asInt());
    assertEquals(ivB64, env.path("iv").asText());
    byte[] ctAndTag = Base64.getDecoder().decode(env.path("ct").asText());
    assertEquals(plaintext.getBytes(StandardCharsets.UTF_8).length + 16, ctAndTag.length,
        "ct must be ciphertext || 16-byte GCM auth tag");

    String decrypted = OffsiteCrypto.decrypt(envelopeJson, keyB64, aad);
    assertEquals(plaintext, decrypted);

    // Emit deterministic vector to stdout for cross-language Dart verification
    System.out.println("AEGIS_RELAY_VECTOR_KEY_B64=" + keyB64);
    System.out.println("AEGIS_RELAY_VECTOR_BUILDING_ID=" + buildingId);
    System.out.println("AEGIS_RELAY_VECTOR_TOPIC=" + topic);
    System.out.println("AEGIS_RELAY_VECTOR_AAD=" + aad);
    System.out.println("AEGIS_RELAY_VECTOR_IV_B64=" + ivB64);
    System.out.println("AEGIS_RELAY_VECTOR_ENVELOPE=" + envelopeJson);
    System.out.println("AEGIS_RELAY_VECTOR_PLAINTEXT=" + plaintext);

    // Random IV encrypt produces distinct ciphertexts each call and round-trips cleanly
    String r1 = OffsiteCrypto.encrypt(plaintext, keyB64, aad);
    String r2 = OffsiteCrypto.encrypt(plaintext, keyB64, aad);
    assertNotEquals(r1, r2, "random IVs must produce distinct envelopes");
    assertEquals(plaintext, OffsiteCrypto.decrypt(r1, keyB64, aad));
    assertEquals(plaintext, OffsiteCrypto.decrypt(r2, keyB64, aad));
  }

  @Test
  void aesGcmRejectsTamperedCiphertextAadIvOrKey() throws Exception {
    String keyB64 = OffsiteCrypto.generateKeyBase64();
    String wrongKeyB64 = OffsiteCrypto.generateKeyBase64();
    String topic = OffsiteCrypto.generateTopic("AEGIS-BLD-A");
    assertTrue(topic.matches("^aegis-aegis-bld-a-[0-9a-f]{16}$") || topic.matches("^aegis-[a-z0-9-]+-[0-9a-f]{16}$"),
        "unexpected topic format: " + topic);
    assertTrue(OffsiteCrypto.isValidKeyBase64(keyB64));
    assertEquals(32, Base64.getDecoder().decode(keyB64).length);

    String aad = OffsiteCrypto.buildAad("AEGIS-BLD-A", topic);
    String envelopeJson = OffsiteCrypto.encrypt("{\"v\":1,\"title\":\"Fire\"}", keyB64, aad);
    JsonNode env = Json.MAPPER.readTree(envelopeJson);

    // 1. Flip 1 bit in ciphertext/tag
    byte[] ct = Base64.getDecoder().decode(env.path("ct").asText());
    ct[ct.length - 1] ^= 0x01;
    String tamperedCt = Json.write(Json.obj().put("v", 1)
        .put("iv", env.path("iv").asText())
        .put("ct", Base64.getEncoder().encodeToString(ct)));
    assertThrows(GeneralSecurityException.class, () -> OffsiteCrypto.decrypt(tamperedCt, keyB64, aad));

    // 2. Wrong AAD (topic or building mismatch)
    String wrongAad = OffsiteCrypto.buildAad("AEGIS-BLD-B", topic);
    assertThrows(GeneralSecurityException.class, () -> OffsiteCrypto.decrypt(envelopeJson, keyB64, wrongAad));

    // 3. Wrong key
    assertThrows(GeneralSecurityException.class, () -> OffsiteCrypto.decrypt(envelopeJson, wrongKeyB64, aad));

    // 4. Tampered IV
    byte[] iv = Base64.getDecoder().decode(env.path("iv").asText());
    iv[0] ^= 0x80;
    String tamperedIv = Json.write(Json.obj().put("v", 1)
        .put("iv", Base64.getEncoder().encodeToString(iv))
        .put("ct", env.path("ct").asText()));
    assertThrows(GeneralSecurityException.class, () -> OffsiteCrypto.decrypt(tamperedIv, keyB64, aad));
  }

  @Test
  void webhookHmacSha256MatchesStandardVector() {
    // Known HMAC-SHA256("secret", "hello") vector
    String hex = OffsiteCrypto.hmacSha256Hex("secret", "hello");
    assertEquals("88aab3ede8d3adf94d26ab90d3bafd4a2083070c3bcce9c014ee04a443847c0b", hex);
    assertEquals("sha256=88aab3ede8d3adf94d26ab90d3bafd4a2083070c3bcce9c014ee04a443847c0b",
        OffsiteCrypto.webhookSignatureHeader("secret", "hello"));
  }

  @Test
  void configPersistsWithPosix0600AppliesEnvOverridesAndNeverLeaksSecrets(@TempDir Path tmp) throws Exception {
    Path cfgPath = tmp.resolve("aegis-offsite.json");
    OffsiteConfig def = OffsiteConfig.defaults("AEGIS-BLD-A");
    assertFalse(def.enabled());
    assertEquals("INFO", def.minPriority());
    assertTrue(def.includeSos());
    assertTrue(def.includeFacility());
    assertTrue(def.includeCancelAndAllClear());
    assertTrue(def.allowInDrill());
    assertEquals("https://ntfy.sh", def.relayBaseUrl());
    assertEquals("ALL", def.relayAudience());

    // Apply patch with secrets
    String tgSecret = "123456789:AAH_SUPER_SECRET_BOT_TOKEN_XYZ";
    String smtpPass = "app-pass-ultra-secret-9988";
    String whSecret = "whsec_top_secret_signing_key_4433";
    var patch = Json.obj()
        .put("enabled", true)
        .put("minPriority", "WARNING")
        .put("wanPublicUrl", "https://aegis.example.com");
    patch.putObject("relay").put("enabled", true).put("audience", "ADMIN_OPERATOR_ONLY");
    var tg = patch.putObject("telegram").put("enabled", true).put("botToken", tgSecret);
    tg.putArray("chatIds").add("-100123456").add("987654321");
    var smtp = patch.putObject("smtp").put("enabled", true)
        .put("host", "smtp.gmail.com").put("port", 587).put("startTls", true)
        .put("username", "alerts@example.com").put("password", smtpPass)
        .put("from", "alerts@example.com");
    smtp.putArray("recipients").add("boss@example.com");
    patch.putObject("webhook").put("enabled", true)
        .put("url", "https://hooks.example.com/aegis").put("secret", whSecret);

    OffsiteConfig updated = def.applyPatch(patch, "AEGIS-BLD-A", false);
    updated.saveAtomic(cfgPath);

    // Check POSIX 0600 permissions
    Set<PosixFilePermission> perms = Files.getPosixFilePermissions(cfgPath);
    assertEquals(Set.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE), perms,
        "aegis-offsite.json must be strictly POSIX 0600 (rw-------)");

    // Sanitized JSON must NEVER contain any raw secrets
    String sanitized = Json.write(updated.toSanitizedJson());
    assertFalse(sanitized.contains(tgSecret), "sanitized JSON leaked Telegram token");
    assertFalse(sanitized.contains(smtpPass), "sanitized JSON leaked SMTP password");
    assertFalse(sanitized.contains(whSecret), "sanitized JSON leaked Webhook secret");
    assertFalse(sanitized.contains(updated.relayKeyB64()), "sanitized JSON leaked Relay keyB64");
    JsonNode sanNode = updated.toSanitizedJson();
    assertTrue(sanNode.path("relay").path("keyConfigured").asBoolean());
    assertTrue(sanNode.path("relay").path("keyPreview").asText().startsWith("***"));
    assertTrue(sanNode.path("telegram").path("botTokenConfigured").asBoolean());
    assertEquals("***_XYZ", sanNode.path("telegram").path("botTokenPreview").asText());
    assertTrue(sanNode.path("smtp").path("passwordConfigured").asBoolean());
    assertTrue(sanNode.path("webhook").path("secretConfigured").asBoolean());

    // Blank/omitted secrets in a subsequent patch must preserve existing secrets
    var keepSecretsPatch = Json.obj().put("minPriority", "INFO");
    keepSecretsPatch.putObject("telegram").put("botToken", "");
    keepSecretsPatch.putObject("smtp").put("password", "   ");
    keepSecretsPatch.putObject("webhook").put("secret", "");
    OffsiteConfig preserved = updated.applyPatch(keepSecretsPatch, "AEGIS-BLD-A", false);
    assertEquals(tgSecret, preserved.telegramBotToken());
    assertEquals(smtpPass, preserved.smtpPassword());
    assertEquals(whSecret, preserved.webhookSecret());
    assertEquals(updated.relayKeyB64(), preserved.relayKeyB64());

    // Rotate relay key & clear secrets explicitly
    var clearPatch = Json.obj()
        .put("rotateRelayKey", true)
        .put("clearTelegramToken", true)
        .put("clearSmtpPassword", true)
        .put("clearWebhookSecret", true);
    OffsiteConfig rotated = preserved.applyPatch(clearPatch, "AEGIS-BLD-A", false);
    assertNotEquals(preserved.relayKeyB64(), rotated.relayKeyB64());
    assertEquals("", rotated.telegramBotToken());
    assertEquals("", rotated.smtpPassword());
    assertEquals("", rotated.webhookSecret());

    // Reload from disk + env overrides
    OffsiteConfig reloaded = OffsiteConfig.load(cfgPath, "AEGIS-BLD-A", Map.of(
        "AEGIS_OFFSITE_MIN_PRIORITY", "CRITICAL",
        "AEGIS_OFFSITE_TELEGRAM_CHAT_IDS", "111,222",
        "AEGIS_OFFSITE_SMTP_RECIPIENTS", "a@example.com, b@example.com"));
    assertTrue(reloaded.enabled());
    assertEquals("CRITICAL", reloaded.minPriority());
    assertEquals(List.of("111", "222"), reloaded.telegramChatIds());
    assertEquals(List.of("a@example.com", "b@example.com"), reloaded.smtpRecipients());
    assertEquals(tgSecret, reloaded.telegramBotToken());
  }

  @Test
  void ssrfUrlValidatorRejectsMetadataLinkLocalNonHttpsAndLoopbackInProduction() {
    // Valid HTTPS URLs
    assertEquals("https://ntfy.sh", OffsiteConfig.validateExternalUrl("https://ntfy.sh/", false));
    assertEquals("https://hooks.example.com/aegis",
        OffsiteConfig.validateExternalUrl("https://hooks.example.com/aegis", false));

    // Blocked in production
    String[] blocked = {
        "http://ntfy.sh",
        "http://169.254.169.254/latest/meta-data/",
        "https://169.254.169.254/latest/meta-data/",
        "https://[fe80::1]/hook",
        "https://127.0.0.1:8443/hook",
        "http://127.0.0.1:8080/hook",
        "https://localhost/hook",
        "https://[::1]/hook",
        "https://0.0.0.0/hook",
        "https://metadata.google.internal/computeMetadata/v1/",
        "file:///etc/passwd",
        "ftp://example.com/file",
        "https://user:pass@example.com/hook"
    };
    for (String bad : blocked) {
      assertThrows(IllegalArgumentException.class,
          () -> OffsiteConfig.validateExternalUrl(bad, false),
          "expected SSRF validator to reject in prod: " + bad);
    }

    // In test mode, http://127.0.0.1 is allowed, but metadata/link-local/file/non-loopback-http remain blocked
    assertEquals("http://127.0.0.1:18080/relay",
        OffsiteConfig.validateExternalUrl("http://127.0.0.1:18080/relay/", true));
    assertThrows(IllegalArgumentException.class,
        () -> OffsiteConfig.validateExternalUrl("http://169.254.169.254/latest/meta-data/", true));
    assertThrows(IllegalArgumentException.class,
        () -> OffsiteConfig.validateExternalUrl("https://[fe80::1]/hook", true));
    assertThrows(IllegalArgumentException.class,
        () -> OffsiteConfig.validateExternalUrl("file:///etc/passwd", true));
    assertThrows(IllegalArgumentException.class,
        () -> OffsiteConfig.validateExternalUrl("http://example.com/hook", true));
  }
}
