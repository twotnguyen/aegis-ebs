package aegis.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Immutable configuration for Off-LAN hybrid notifications (Encrypted Remote Relay,
 * Telegram Bot, Email SMTP/TLS, Generic Webhook). Persisted atomically to
 * {@code aegis-offsite.json} with strict POSIX {@code 0600} permissions (zero DB schema changes),
 * supports {@code AEGIS_OFFSITE_*} environment overrides, never exposes raw secrets in
 * {@link #toSanitizedJson()}, and enforces SSRF validation on external URLs.
 */
public record OffsiteConfig(
    boolean enabled,
    String minPriority,
    boolean includeSos,
    boolean includeFacility,
    boolean includeCancelAndAllClear,
    boolean allowInDrill,
    String wanPublicUrl,
    boolean relayEnabled,
    String relayBaseUrl,
    String relayTopic,
    String relayKeyB64,
    String relayAudience,
    boolean telegramEnabled,
    String telegramBotToken,
    List<String> telegramChatIds,
    String telegramApiBaseUrl,
    boolean smtpEnabled,
    String smtpHost,
    int smtpPort,
    boolean smtpStartTls,
    String smtpUsername,
    String smtpPassword,
    String smtpFrom,
    List<String> smtpRecipients,
    boolean webhookEnabled,
    String webhookUrl,
    String webhookSecret) {

  private static final Logger LOG = LoggerFactory.getLogger(OffsiteConfig.class);

  public static final String DEFAULT_RELAY_BASE_URL = "https://ntfy.sh";
  public static final String DEFAULT_TELEGRAM_API_BASE_URL = "https://api.telegram.org";
  public static final String AUDIENCE_ALL = "ALL";
  public static final String AUDIENCE_ADMIN_OPERATOR_ONLY = "ADMIN_OPERATOR_ONLY";

  private static final Set<String> VALID_PRIORITIES = Set.of("INFO", "WARNING", "EMERGENCY", "CRITICAL");
  private static final Set<String> VALID_AUDIENCES = Set.of(AUDIENCE_ALL, AUDIENCE_ADMIN_OPERATOR_ONLY);
  private static final Pattern SAFE_TOPIC_RE = Pattern.compile("^[A-Za-z0-9._-]{4,64}$");
  private static final Pattern SAFE_CHAT_ID_RE = Pattern.compile("^[A-Za-z0-9_@.-]{1,64}$");
  private static final Set<String> BLOCKED_METADATA_HOSTS = Set.of(
      "metadata.google.internal", "metadata.goog", "metadata", "instance-data", "169.254.169.254");
  private static final int MAX_LIST_ITEMS = 20;

  public OffsiteConfig {
    minPriority = normalizePriority(minPriority, "INFO");
    wanPublicUrl = cleanOptionalText(wanPublicUrl, 256);
    relayBaseUrl = stripTrailingSlashes(relayBaseUrl == null || relayBaseUrl.isBlank()
        ? DEFAULT_RELAY_BASE_URL : relayBaseUrl.trim());
    relayTopic = relayTopic == null ? "" : relayTopic.trim();
    relayKeyB64 = relayKeyB64 == null ? "" : relayKeyB64.trim();
    relayAudience = normalizeAudience(relayAudience, AUDIENCE_ALL);
    telegramBotToken = telegramBotToken == null ? "" : telegramBotToken.trim();
    telegramChatIds = telegramChatIds == null ? List.of() : List.copyOf(telegramChatIds);
    telegramApiBaseUrl = stripTrailingSlashes(telegramApiBaseUrl == null || telegramApiBaseUrl.isBlank()
        ? DEFAULT_TELEGRAM_API_BASE_URL : telegramApiBaseUrl.trim());
    smtpHost = cleanOptionalText(smtpHost, 255);
    if (smtpPort < 1 || smtpPort > 65535) smtpPort = 587;
    smtpUsername = cleanOptionalText(smtpUsername, 255);
    smtpPassword = smtpPassword == null ? "" : smtpPassword;
    smtpFrom = cleanOptionalText(smtpFrom, 255);
    smtpRecipients = smtpRecipients == null ? List.of() : List.copyOf(smtpRecipients);
    webhookUrl = webhookUrl == null ? "" : stripTrailingSlashes(webhookUrl.trim());
    webhookSecret = webhookSecret == null ? "" : webhookSecret;
  }

  /** Safe default configuration (disabled until enabled by admin or env), ready for instant activation. */
  public static OffsiteConfig defaults(String buildingId) {
    return new OffsiteConfig(
        false,
        "INFO",
        true,
        true,
        true,
        true,
        "",
        false,
        DEFAULT_RELAY_BASE_URL,
        OffsiteCrypto.generateTopic(buildingId),
        OffsiteCrypto.generateKeyBase64(),
        AUDIENCE_ALL,
        false,
        "",
        List.of(),
        DEFAULT_TELEGRAM_API_BASE_URL,
        false,
        "",
        587,
        true,
        "",
        "",
        "",
        List.of(),
        false,
        "",
        "");
  }

  /** Resolves default {@code aegis-offsite.json} path beside {@code dbFile}. */
  public static Path resolveConfigPath(ServerConfig serverConfig) {
    if (serverConfig.offsiteConfigFile() != null) {
      return serverConfig.offsiteConfigFile().toAbsolutePath();
    }
    if (serverConfig.dbFile() != null) {
      Path parent = serverConfig.dbFile().toAbsolutePath().getParent();
      if (parent != null) {
        return parent.resolve("aegis-offsite.json");
      }
    }
    return Path.of("aegis-offsite.json").toAbsolutePath();
  }

  public boolean hasAnyEnabledChannel() {
    return relayEnabled || telegramEnabled || smtpEnabled || webhookEnabled;
  }

  public int enabledChannelCount() {
    int n = 0;
    if (relayEnabled) n++;
    if (telegramEnabled) n++;
    if (smtpEnabled) n++;
    if (webhookEnabled) n++;
    return n;
  }

  public boolean isRelayReady() {
    return enabled && relayEnabled
        && !relayBaseUrl.isBlank()
        && !relayTopic.isBlank()
        && OffsiteCrypto.isValidKeyBase64(relayKeyB64);
  }

  /**
   * Loads config from {@code file} if present (falling back to {@link #defaults(String)}),
   * then overlays any {@code AEGIS_OFFSITE_*} environment variables.
   */
  public static OffsiteConfig load(Path file, String buildingId) {
    return load(file, buildingId, System.getenv());
  }

  public static OffsiteConfig load(Path file, String buildingId, Map<String, String> env) {
    OffsiteConfig base = defaults(buildingId);
    if (file != null && Files.exists(file)) {
      try {
        String raw = Files.readString(file, StandardCharsets.UTF_8);
        JsonNode root = Json.MAPPER.readTree(raw);
        if (root != null && root.isObject()) {
          base = fromStoredJson(root, base, buildingId);
        }
      } catch (Exception e) {
        LOG.warn("failed reading offsite config {}: {}", file, e.toString());
      }
    }
    if (env != null && !env.isEmpty()) {
      base = applyEnvOverrides(base, env, buildingId);
    }
    return base;
  }

  private static OffsiteConfig fromStoredJson(JsonNode root, OffsiteConfig fallback, String buildingId) {
    JsonNode relay = root.path("relay");
    JsonNode tg = root.path("telegram");
    JsonNode smtp = root.path("smtp");
    JsonNode wh = root.path("webhook");

    String topic = textOr(relay, "topic", fallback.relayTopic());
    if (topic.isBlank()) topic = OffsiteCrypto.generateTopic(buildingId);
    String keyB64 = textOr(relay, "keyB64", fallback.relayKeyB64());
    if (!OffsiteCrypto.isValidKeyBase64(keyB64)) keyB64 = OffsiteCrypto.generateKeyBase64();

    return new OffsiteConfig(
        boolOr(root, "enabled", fallback.enabled()),
        normalizePriority(textOr(root, "minPriority", fallback.minPriority()), fallback.minPriority()),
        boolOr(root, "includeSos", fallback.includeSos()),
        boolOr(root, "includeFacility", fallback.includeFacility()),
        boolOr(root, "includeCancelAndAllClear", fallback.includeCancelAndAllClear()),
        boolOr(root, "allowInDrill", fallback.allowInDrill()),
        textOr(root, "wanPublicUrl", fallback.wanPublicUrl()),
        boolOr(relay, "enabled", fallback.relayEnabled()),
        textOr(relay, "baseUrl", fallback.relayBaseUrl()),
        topic,
        keyB64,
        normalizeAudience(textOr(relay, "audience", fallback.relayAudience()), fallback.relayAudience()),
        boolOr(tg, "enabled", fallback.telegramEnabled()),
        textOr(tg, "botToken", fallback.telegramBotToken()),
        stringListOr(tg, "chatIds", fallback.telegramChatIds()),
        textOr(tg, "apiBaseUrl", fallback.telegramApiBaseUrl()),
        boolOr(smtp, "enabled", fallback.smtpEnabled()),
        textOr(smtp, "host", fallback.smtpHost()),
        intOr(smtp, "port", fallback.smtpPort()),
        boolOr(smtp, "startTls", fallback.smtpStartTls()),
        textOr(smtp, "username", fallback.smtpUsername()),
        textOr(smtp, "password", fallback.smtpPassword()),
        textOr(smtp, "from", fallback.smtpFrom()),
        stringListOr(smtp, "recipients", fallback.smtpRecipients()),
        boolOr(wh, "enabled", fallback.webhookEnabled()),
        textOr(wh, "url", fallback.webhookUrl()),
        textOr(wh, "secret", fallback.webhookSecret()));
  }

  private static OffsiteConfig applyEnvOverrides(OffsiteConfig c, Map<String, String> env, String buildingId) {
    boolean enabled = envBool(env, "AEGIS_OFFSITE_ENABLED", c.enabled());
    String minPriority = normalizePriority(envStr(env, "AEGIS_OFFSITE_MIN_PRIORITY", c.minPriority()), c.minPriority());
    boolean includeSos = envBool(env, "AEGIS_OFFSITE_INCLUDE_SOS", c.includeSos());
    boolean includeFacility = envBool(env, "AEGIS_OFFSITE_INCLUDE_FACILITY", c.includeFacility());
    boolean includeCancel = env.containsKey("AEGIS_OFFSITE_INCLUDE_CANCEL_AND_ALL_CLEAR")
        ? envBool(env, "AEGIS_OFFSITE_INCLUDE_CANCEL_AND_ALL_CLEAR", c.includeCancelAndAllClear())
        : envBool(env, "AEGIS_OFFSITE_INCLUDE_CANCEL", c.includeCancelAndAllClear());
    boolean allowInDrill = envBool(env, "AEGIS_OFFSITE_ALLOW_IN_DRILL", c.allowInDrill());
    String wanPublicUrl = envStr(env, "AEGIS_OFFSITE_WAN_PUBLIC_URL", c.wanPublicUrl());

    boolean relayEnabled = envBool(env, "AEGIS_OFFSITE_RELAY_ENABLED", c.relayEnabled());
    String relayBaseUrl = envStr(env, "AEGIS_OFFSITE_RELAY_BASE_URL", c.relayBaseUrl());
    String relayTopic = envStr(env, "AEGIS_OFFSITE_RELAY_TOPIC", c.relayTopic());
    if (relayTopic.isBlank()) relayTopic = OffsiteCrypto.generateTopic(buildingId);
    String relayKeyB64 = envStr(env, "AEGIS_OFFSITE_RELAY_KEY_B64", c.relayKeyB64());
    if (!OffsiteCrypto.isValidKeyBase64(relayKeyB64)) relayKeyB64 = c.relayKeyB64();
    String relayAudience = normalizeAudience(envStr(env, "AEGIS_OFFSITE_RELAY_AUDIENCE", c.relayAudience()), c.relayAudience());

    boolean tgEnabled = envBool(env, "AEGIS_OFFSITE_TELEGRAM_ENABLED", c.telegramEnabled());
    String tgToken = envStr(env, "AEGIS_OFFSITE_TELEGRAM_BOT_TOKEN", c.telegramBotToken());
    List<String> tgChats = env.containsKey("AEGIS_OFFSITE_TELEGRAM_CHAT_IDS")
        ? parseCsvList(env.get("AEGIS_OFFSITE_TELEGRAM_CHAT_IDS"))
        : c.telegramChatIds();
    String tgApi = envStr(env, "AEGIS_OFFSITE_TELEGRAM_API_BASE_URL", c.telegramApiBaseUrl());

    boolean smtpEnabled = envBool(env, "AEGIS_OFFSITE_SMTP_ENABLED", c.smtpEnabled());
    String smtpHost = envStr(env, "AEGIS_OFFSITE_SMTP_HOST", c.smtpHost());
    int smtpPort = envInt(env, "AEGIS_OFFSITE_SMTP_PORT", c.smtpPort());
    boolean smtpStartTls = envBool(env, "AEGIS_OFFSITE_SMTP_STARTTLS", c.smtpStartTls());
    String smtpUser = envStr(env, "AEGIS_OFFSITE_SMTP_USERNAME", c.smtpUsername());
    String smtpPass = envStr(env, "AEGIS_OFFSITE_SMTP_PASSWORD", c.smtpPassword());
    String smtpFrom = envStr(env, "AEGIS_OFFSITE_SMTP_FROM", c.smtpFrom());
    List<String> smtpRecipients = env.containsKey("AEGIS_OFFSITE_SMTP_RECIPIENTS")
        ? parseCsvList(env.get("AEGIS_OFFSITE_SMTP_RECIPIENTS"))
        : c.smtpRecipients();

    boolean whEnabled = envBool(env, "AEGIS_OFFSITE_WEBHOOK_ENABLED", c.webhookEnabled());
    String whUrl = envStr(env, "AEGIS_OFFSITE_WEBHOOK_URL", c.webhookUrl());
    String whSecret = envStr(env, "AEGIS_OFFSITE_WEBHOOK_SECRET", c.webhookSecret());

    return new OffsiteConfig(enabled, minPriority, includeSos, includeFacility, includeCancel,
        allowInDrill, wanPublicUrl, relayEnabled, relayBaseUrl, relayTopic, relayKeyB64, relayAudience,
        tgEnabled, tgToken, tgChats, tgApi, smtpEnabled, smtpHost, smtpPort, smtpStartTls,
        smtpUser, smtpPass, smtpFrom, smtpRecipients, whEnabled, whUrl, whSecret);
  }

  /**
   * Validates and merges an Admin {@code OFFSITE_CONFIG_SET} JSON patch onto this config.
   * Blank or omitted secret fields preserve existing secrets unless explicit clear flags are set.
   * Throws {@link IllegalArgumentException} on SSRF violations or invalid fields.
   */
  public OffsiteConfig applyPatch(JsonNode patch, String buildingId, boolean allowLoopbackHttpForTests) {
    if (patch == null || !patch.isObject()) {
      throw new IllegalArgumentException("config patch must be a JSON object");
    }
    boolean nextEnabled = optBoolField(patch, "enabled", enabled);
    String nextMinPriority = minPriority;
    if (patch.hasNonNull("minPriority")) {
      String raw = patch.get("minPriority").asText("").trim().toUpperCase(Locale.ROOT);
      if (!VALID_PRIORITIES.contains(raw)) {
        throw new IllegalArgumentException("invalid minPriority: " + raw);
      }
      nextMinPriority = raw;
    }
    boolean nextIncludeSos = optBoolField(patch, "includeSos", includeSos);
    boolean nextIncludeFacility = optBoolField(patch, "includeFacility", includeFacility);
    boolean nextIncludeCancel = optBoolField(patch, "includeCancelAndAllClear", includeCancelAndAllClear);
    boolean nextAllowInDrill = optBoolField(patch, "allowInDrill", allowInDrill);
    String nextWanUrl = wanPublicUrl;
    if (patch.has("wanPublicUrl")) {
      nextWanUrl = validateOptionalWanUrl(patch.get("wanPublicUrl").isNull() ? "" : patch.get("wanPublicUrl").asText(""),
          allowLoopbackHttpForTests);
    }

    // Relay
    JsonNode r = patch.path("relay");
    boolean nextRelayEnabled = relayEnabled;
    String nextRelayBaseUrl = relayBaseUrl;
    String nextRelayTopic = relayTopic;
    String nextRelayKeyB64 = relayKeyB64;
    String nextRelayAudience = relayAudience;
    boolean rotateKey = optBoolField(patch, "rotateRelayKey", false)
        || (r.isObject() && optBoolField(r, "rotateRelayKey", false));
    if (r.isObject()) {
      nextRelayEnabled = optBoolField(r, "enabled", nextRelayEnabled);
      if (r.has("baseUrl")) {
        String raw = r.get("baseUrl").isNull() ? "" : r.get("baseUrl").asText("").trim();
        nextRelayBaseUrl = raw.isEmpty() ? DEFAULT_RELAY_BASE_URL
            : validateExternalUrl(raw, allowLoopbackHttpForTests);
      }
      if (r.has("topic")) {
        String raw = r.get("topic").isNull() ? "" : r.get("topic").asText("").trim();
        if (raw.isEmpty()) {
          nextRelayTopic = OffsiteCrypto.generateTopic(buildingId);
        } else {
          if (!SAFE_TOPIC_RE.matcher(raw).matches()) {
            throw new IllegalArgumentException("relay.topic must match [A-Za-z0-9._-]{4,64}");
          }
          nextRelayTopic = raw;
        }
      }
      if (r.hasNonNull("audience")) {
        String raw = r.get("audience").asText("").trim().toUpperCase(Locale.ROOT);
        if (!VALID_AUDIENCES.contains(raw)) {
          throw new IllegalArgumentException("invalid relay.audience: " + raw);
        }
        nextRelayAudience = raw;
      }
      if (r.hasNonNull("keyB64")) {
        String raw = r.get("keyB64").asText("").trim();
        if (!raw.isEmpty()) {
          if (!OffsiteCrypto.isValidKeyBase64(raw)) {
            throw new IllegalArgumentException("relay.keyB64 must be 32-byte standard Base64");
          }
          nextRelayKeyB64 = raw;
        }
      }
    }
    if (rotateKey || !OffsiteCrypto.isValidKeyBase64(nextRelayKeyB64)) {
      nextRelayKeyB64 = OffsiteCrypto.generateKeyBase64();
    }
    if (nextRelayTopic.isBlank()) {
      nextRelayTopic = OffsiteCrypto.generateTopic(buildingId);
    }
    if (nextRelayEnabled) {
      nextRelayBaseUrl = validateExternalUrl(nextRelayBaseUrl, allowLoopbackHttpForTests);
    }

    // Telegram
    JsonNode tg = patch.path("telegram");
    boolean nextTgEnabled = telegramEnabled;
    String nextTgToken = telegramBotToken;
    List<String> nextTgChats = telegramChatIds;
    String nextTgApi = telegramApiBaseUrl;
    boolean clearTgToken = optBoolField(patch, "clearTelegramToken", false)
        || (tg.isObject() && optBoolField(tg, "clearTelegramToken", false));
    if (clearTgToken) {
      nextTgToken = "";
    }
    if (tg.isObject()) {
      nextTgEnabled = optBoolField(tg, "enabled", nextTgEnabled);
      if (tg.hasNonNull("botToken")) {
        String raw = tg.get("botToken").asText("").trim();
        if (!raw.isEmpty()) {
          rejectControlChars(raw, "telegram.botToken");
          nextTgToken = raw;
        }
      }
      if (tg.has("chatIds")) {
        nextTgChats = parseJsonStringList(tg.get("chatIds"), "telegram.chatIds", true);
      }
      if (tg.has("apiBaseUrl")) {
        String raw = tg.get("apiBaseUrl").isNull() ? "" : tg.get("apiBaseUrl").asText("").trim();
        nextTgApi = raw.isEmpty() ? DEFAULT_TELEGRAM_API_BASE_URL
            : validateExternalUrl(raw, allowLoopbackHttpForTests);
      }
    }
    if (nextTgEnabled) {
      nextTgApi = validateExternalUrl(nextTgApi, allowLoopbackHttpForTests);
    }

    // SMTP
    JsonNode smtp = patch.path("smtp");
    boolean nextSmtpEnabled = smtpEnabled;
    String nextSmtpHost = smtpHost;
    int nextSmtpPort = smtpPort;
    boolean nextSmtpStartTls = smtpStartTls;
    String nextSmtpUser = smtpUsername;
    String nextSmtpPass = smtpPassword;
    String nextSmtpFrom = smtpFrom;
    List<String> nextSmtpRecipients = smtpRecipients;
    boolean clearSmtpPass = optBoolField(patch, "clearSmtpPassword", false)
        || (smtp.isObject() && optBoolField(smtp, "clearSmtpPassword", false));
    if (clearSmtpPass) {
      nextSmtpPass = "";
    }
    if (smtp.isObject()) {
      nextSmtpEnabled = optBoolField(smtp, "enabled", nextSmtpEnabled);
      if (smtp.has("host")) {
        String raw = smtp.get("host").isNull() ? "" : smtp.get("host").asText("").trim();
        rejectControlChars(raw, "smtp.host");
        if (raw.length() > 255) throw new IllegalArgumentException("smtp.host too long");
        nextSmtpHost = raw;
      }
      if (smtp.hasNonNull("port")) {
        int portVal = smtp.get("port").isIntegralNumber()
            ? smtp.get("port").asInt()
            : parsePortString(smtp.get("port").asText(""));
        if (portVal < 1 || portVal > 65535) {
          throw new IllegalArgumentException("smtp.port must be 1..65535");
        }
        nextSmtpPort = portVal;
      }
      nextSmtpStartTls = optBoolField(smtp, "startTls", nextSmtpStartTls);
      if (smtp.has("username")) {
        String raw = smtp.get("username").isNull() ? "" : smtp.get("username").asText("").trim();
        rejectControlChars(raw, "smtp.username");
        nextSmtpUser = raw;
      }
      if (smtp.hasNonNull("password")) {
        String raw = smtp.get("password").asText("");
        if (!raw.isBlank()) {
          rejectControlChars(raw, "smtp.password");
          nextSmtpPass = raw;
        }
      }
      if (smtp.has("from")) {
        String raw = smtp.get("from").isNull() ? "" : smtp.get("from").asText("").trim();
        if (!raw.isEmpty()) {
          nextSmtpFrom = SmtpTlsClient.sanitizeAddress(raw);
        } else {
          nextSmtpFrom = "";
        }
      }
      if (smtp.has("recipients")) {
        List<String> rawList = parseJsonStringList(smtp.get("recipients"), "smtp.recipients", false);
        List<String> validated = new ArrayList<>(rawList.size());
        for (String addr : rawList) {
          validated.add(SmtpTlsClient.sanitizeAddress(addr));
        }
        nextSmtpRecipients = List.copyOf(validated);
      }
    }

    // Webhook
    JsonNode wh = patch.path("webhook");
    boolean nextWhEnabled = webhookEnabled;
    String nextWhUrl = webhookUrl;
    String nextWhSecret = webhookSecret;
    boolean clearWhSecret = optBoolField(patch, "clearWebhookSecret", false)
        || (wh.isObject() && optBoolField(wh, "clearWebhookSecret", false));
    if (clearWhSecret) {
      nextWhSecret = "";
    }
    if (wh.isObject()) {
      nextWhEnabled = optBoolField(wh, "enabled", nextWhEnabled);
      if (wh.has("url")) {
        String raw = wh.get("url").isNull() ? "" : wh.get("url").asText("").trim();
        nextWhUrl = raw.isEmpty() ? "" : validateExternalUrl(raw, allowLoopbackHttpForTests);
      }
      if (wh.hasNonNull("secret")) {
        String raw = wh.get("secret").asText("");
        if (!raw.isBlank()) {
          rejectControlChars(raw, "webhook.secret");
          nextWhSecret = raw;
        }
      }
    }
    if (nextWhEnabled) {
      if (nextWhUrl.isBlank()) {
        throw new IllegalArgumentException("webhook.url is required when webhook is enabled");
      }
      nextWhUrl = validateExternalUrl(nextWhUrl, allowLoopbackHttpForTests);
    }

    return new OffsiteConfig(
        nextEnabled, nextMinPriority, nextIncludeSos, nextIncludeFacility,
        nextIncludeCancel, nextAllowInDrill, nextWanUrl,
        nextRelayEnabled, nextRelayBaseUrl, nextRelayTopic, nextRelayKeyB64, nextRelayAudience,
        nextTgEnabled, nextTgToken, nextTgChats, nextTgApi,
        nextSmtpEnabled, nextSmtpHost, nextSmtpPort, nextSmtpStartTls,
        nextSmtpUser, nextSmtpPass, nextSmtpFrom, nextSmtpRecipients,
        nextWhEnabled, nextWhUrl, nextWhSecret);
  }

  /**
   * SSRF validator for Relay, Telegram API, and Webhook URLs.
   * Requires {@code https://}, rejects userinfo/fragments/control chars, blocks link-local
   * ({@code 169.254.0.0/16}, {@code fe80::/10}), metadata hostnames, unspecified/multicast, and
   * loopback ({@code 127.0.0.0/8}, {@code ::1}, {@code localhost}) unless
   * {@code allowLoopbackHttpForTests == true}.
   */
  public static String validateExternalUrl(String rawUrl, boolean allowLoopbackHttpForTests) {
    if (rawUrl == null || rawUrl.isBlank()) {
      throw new IllegalArgumentException("external URL must not be blank");
    }
    String trimmed = rawUrl.trim();
    if (trimmed.length() > 512) {
      throw new IllegalArgumentException("external URL too long");
    }
    rejectControlChars(trimmed, "url");
    URI uri;
    try {
      uri = URI.create(trimmed);
    } catch (IllegalArgumentException e) {
      throw new IllegalArgumentException("malformed external URL");
    }
    if (uri.getRawUserInfo() != null) {
      throw new IllegalArgumentException("URL must not include embedded credentials");
    }
    if (uri.getFragment() != null) {
      throw new IllegalArgumentException("URL must not include fragment");
    }
    String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
    boolean isHttps = "https".equals(scheme);
    boolean isHttp = "http".equals(scheme);
    if (!isHttps && !(allowLoopbackHttpForTests && isHttp)) {
      throw new IllegalArgumentException("only https:// URLs are allowed");
    }
    String host = uri.getHost();
    if (host == null || host.isBlank()) {
      throw new IllegalArgumentException("URL must include a valid host");
    }
    String hostLower = host.toLowerCase(Locale.ROOT);
    if (hostLower.startsWith("[") && hostLower.endsWith("]")) {
      hostLower = hostLower.substring(1, hostLower.length() - 1);
    }
    if (BLOCKED_METADATA_HOSTS.contains(hostLower)
        || hostLower.endsWith(".internal")
        || hostLower.startsWith("169.254.")
        || hostLower.startsWith("fe80:")
        || hostLower.equals("0.0.0.0")
        || hostLower.equals("::")) {
      throw new IllegalArgumentException("URL host blocked by SSRF policy: " + host);
    }
    boolean literalLoopback = "localhost".equals(hostLower)
        || hostLower.endsWith(".localhost")
        || hostLower.equals("127.0.0.1")
        || hostLower.startsWith("127.")
        || hostLower.equals("::1")
        || hostLower.equals("0:0:0:0:0:0:0:1");
    if (literalLoopback && !allowLoopbackHttpForTests) {
      throw new IllegalArgumentException("loopback URL blocked by SSRF policy");
    }
    if (isHttp && !literalLoopback) {
      throw new IllegalArgumentException("http:// is only allowed for loopback in tests");
    }

    try {
      InetAddress[] resolved = InetAddress.getAllByName(hostLower);
      for (InetAddress addr : resolved) {
        if (addr.isLinkLocalAddress() || addr.isAnyLocalAddress() || addr.isMulticastAddress()) {
          throw new IllegalArgumentException("URL resolves to link-local/unspecified/multicast address");
        }
        if (addr.isLoopbackAddress() && !allowLoopbackHttpForTests) {
          throw new IllegalArgumentException("URL resolves to loopback address");
        }
        if (isHttp && !addr.isLoopbackAddress()) {
          throw new IllegalArgumentException("http:// must resolve strictly to loopback");
        }
      }
    } catch (UnknownHostException offline) {
      // Offline LAN: allow valid-looking https:// public hostnames at save time;
      // dispatch time re-validates after DNS resolves. Still reject http:// if unresolved.
      if (isHttp) {
        throw new IllegalArgumentException("http:// loopback host did not resolve");
      }
    }
    return stripTrailingSlashes(trimmed);
  }

  private static String validateOptionalWanUrl(String raw, boolean allowLoopbackHttpForTests) {
    if (raw == null || raw.isBlank()) return "";
    String s = raw.trim();
    if (s.length() > 256) throw new IllegalArgumentException("wanPublicUrl too long");
    rejectControlChars(s, "wanPublicUrl");
    String lower = s.toLowerCase(Locale.ROOT);
    if (lower.startsWith("javascript:") || lower.startsWith("data:") || lower.startsWith("file:")) {
      throw new IllegalArgumentException("unsupported wanPublicUrl scheme");
    }
    if (lower.startsWith("http://") || lower.startsWith("https://")) {
      return validateExternalUrl(s, allowLoopbackHttpForTests);
    }
    return s;
  }

  /** Persists full config (including secrets) atomically with POSIX {@code 0600} permissions. */
  public void saveAtomic(Path targetPath) throws IOException {
    Path abs = targetPath.toAbsolutePath();
    if (abs.getParent() != null) {
      Files.createDirectories(abs.getParent());
    }
    byte[] bytes = (Json.MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(toStoredJson()) + "\n")
        .getBytes(StandardCharsets.UTF_8);
    Path tmp = abs.resolveSibling("." + abs.getFileName() + "." + UUID.randomUUID() + ".tmp");
    Set<OpenOption> createOpts = Set.of(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
    boolean posix = true;
    try {
      try {
        FileAttribute<Set<PosixFilePermission>> attrs =
            PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"));
        try (SeekableByteChannel ch = Files.newByteChannel(tmp, createOpts, attrs)) {
          ByteBuffer buf = ByteBuffer.wrap(bytes);
          while (buf.hasRemaining()) ch.write(buf);
        }
        Files.setPosixFilePermissions(tmp, PosixFilePermissions.fromString("rw-------"));
      } catch (UnsupportedOperationException nonPosix) {
        posix = false;
        Files.write(tmp, bytes, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
      }
      try {
        Files.move(tmp, abs, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
      } catch (AtomicMoveNotSupportedException e) {
        Files.move(tmp, abs, StandardCopyOption.REPLACE_EXISTING);
      }
      if (posix) {
        try {
          Files.setPosixFilePermissions(abs, PosixFilePermissions.fromString("rw-------"));
        } catch (UnsupportedOperationException ignored) { }
      }
    } catch (IOException | RuntimeException e) {
      try { Files.deleteIfExists(tmp); } catch (IOException ignored) { }
      throw e;
    }
  }

  /** Full JSON for local 0600 disk persistence only — NEVER returned over any API or logged. */
  ObjectNode toStoredJson() {
    ObjectNode root = Json.obj()
        .put("enabled", enabled)
        .put("minPriority", minPriority)
        .put("includeSos", includeSos)
        .put("includeFacility", includeFacility)
        .put("includeCancelAndAllClear", includeCancelAndAllClear)
        .put("allowInDrill", allowInDrill)
        .put("wanPublicUrl", wanPublicUrl);
    root.putObject("relay")
        .put("enabled", relayEnabled)
        .put("baseUrl", relayBaseUrl)
        .put("topic", relayTopic)
        .put("keyB64", relayKeyB64)
        .put("audience", relayAudience);
    ObjectNode tg = root.putObject("telegram")
        .put("enabled", telegramEnabled)
        .put("botToken", telegramBotToken)
        .put("apiBaseUrl", telegramApiBaseUrl);
    ArrayNode tgChats = tg.putArray("chatIds");
    for (String id : telegramChatIds) tgChats.add(id);
    ObjectNode smtp = root.putObject("smtp")
        .put("enabled", smtpEnabled)
        .put("host", smtpHost)
        .put("port", smtpPort)
        .put("startTls", smtpStartTls)
        .put("username", smtpUsername)
        .put("password", smtpPassword)
        .put("from", smtpFrom);
    ArrayNode recips = smtp.putArray("recipients");
    for (String r : smtpRecipients) recips.add(r);
    root.putObject("webhook")
        .put("enabled", webhookEnabled)
        .put("url", webhookUrl)
        .put("secret", webhookSecret);
    return root;
  }

  /**
   * Sanitized config JSON for Admin API / UI ({@code OFFSITE_CONFIG_GET} / {@code SET}).
   * Strictly omits all raw secrets ({@code keyB64}, {@code botToken}, {@code password}, {@code secret}).
   */
  public ObjectNode toSanitizedJson() {
    ObjectNode root = Json.obj()
        .put("enabled", enabled)
        .put("minPriority", minPriority)
        .put("includeSos", includeSos)
        .put("includeFacility", includeFacility)
        .put("includeCancelAndAllClear", includeCancelAndAllClear)
        .put("allowInDrill", allowInDrill)
        .put("wanPublicUrl", wanPublicUrl);
    boolean keyConfigured = OffsiteCrypto.isValidKeyBase64(relayKeyB64);
    root.putObject("relay")
        .put("enabled", relayEnabled)
        .put("baseUrl", relayBaseUrl)
        .put("topic", relayTopic)
        .put("audience", relayAudience)
        .put("keyConfigured", keyConfigured)
        .put("keyPreview", keyConfigured ? OffsiteCrypto.maskSecret(relayKeyB64) : "");
    boolean tgConfigured = !telegramBotToken.isBlank();
    ObjectNode tg = root.putObject("telegram")
        .put("enabled", telegramEnabled)
        .put("botTokenConfigured", tgConfigured)
        .put("botTokenPreview", tgConfigured ? OffsiteCrypto.maskSecret(telegramBotToken) : "");
    ArrayNode tgChats = tg.putArray("chatIds");
    for (String id : telegramChatIds) tgChats.add(id);
    ObjectNode smtp = root.putObject("smtp")
        .put("enabled", smtpEnabled)
        .put("host", smtpHost)
        .put("port", smtpPort)
        .put("startTls", smtpStartTls)
        .put("username", smtpUsername)
        .put("passwordConfigured", !smtpPassword.isBlank())
        .put("from", smtpFrom);
    ArrayNode recips = smtp.putArray("recipients");
    for (String r : smtpRecipients) recips.add(r);
    root.putObject("webhook")
        .put("enabled", webhookEnabled)
        .put("url", webhookUrl)
        .put("secretConfigured", !webhookSecret.isBlank());
    return root;
  }

  /**
   * Relay client bootstrap JSON delivered ONLY inside authenticated EBSP/2.0 TLS sessions
   * ({@code AUTH_RESULT.offsiteRelay} and {@code OFFSITE_RELAY_BOOTSTRAP}).
   */
  public ObjectNode relayBootstrapJson(String buildingId) {
    if (!isRelayReady()) {
      return Json.obj()
          .put("enabled", false)
          .put("buildingId", buildingId)
          .put("audience", relayAudience);
    }
    return Json.obj()
        .put("enabled", true)
        .put("relayBaseUrl", relayBaseUrl)
        .put("topic", relayTopic)
        .put("keyB64", relayKeyB64)
        .put("buildingId", buildingId)
        .put("audience", relayAudience);
  }

  /** Secret-free health summary for {@code GET /api/health}. */
  public ObjectNode healthSummaryJson(int recentDispatchCount) {
    ObjectNode out = Json.obj()
        .put("enabled", enabled)
        .put("minPriority", minPriority)
        .put("activeChannels", enabled ? enabledChannelCount() : 0)
        .put("relayAudience", relayAudience)
        .put("recentDispatchCount", Math.max(0, recentDispatchCount));
    out.putObject("channels")
        .put("relay", enabled && relayEnabled)
        .put("telegram", enabled && telegramEnabled)
        .put("email", enabled && smtpEnabled)
        .put("webhook", enabled && webhookEnabled);
    return out;
  }

  // ---- helpers --------------------------------------------------------------

  private static String normalizePriority(String raw, String fallback) {
    if (raw == null || raw.isBlank()) return fallback;
    String u = raw.trim().toUpperCase(Locale.ROOT);
    return VALID_PRIORITIES.contains(u) ? u : fallback;
  }

  private static String normalizeAudience(String raw, String fallback) {
    if (raw == null || raw.isBlank()) return fallback;
    String u = raw.trim().toUpperCase(Locale.ROOT);
    return VALID_AUDIENCES.contains(u) ? u : fallback;
  }

  private static String stripTrailingSlashes(String url) {
    if (url == null) return "";
    String s = url;
    while (s.endsWith("/") && s.length() > 1) {
      s = s.substring(0, s.length() - 1);
    }
    return s;
  }

  private static String cleanOptionalText(String raw, int maxLen) {
    if (raw == null) return "";
    String s = raw.replace('\r', ' ').replace('\n', ' ').replace('\0', ' ').trim();
    return s.length() > maxLen ? s.substring(0, maxLen) : s;
  }

  private static void rejectControlChars(String value, String field) {
    for (int i = 0; i < value.length(); i++) {
      char c = value.charAt(i);
      if (c == '\r' || c == '\n' || c == '\0') {
        throw new IllegalArgumentException(field + " contains forbidden control characters");
      }
    }
  }

  private static int parsePortString(String raw) {
    try {
      return Integer.parseInt(raw.trim());
    } catch (NumberFormatException e) {
      throw new IllegalArgumentException("smtp.port must be an integer");
    }
  }

  private static boolean optBoolField(JsonNode node, String field, boolean fallback) {
    if (node == null || !node.hasNonNull(field)) return fallback;
    JsonNode v = node.get(field);
    if (v.isBoolean()) return v.asBoolean();
    if (v.isTextual()) return Boolean.parseBoolean(v.asText().trim());
    return fallback;
  }

  private static List<String> parseJsonStringList(JsonNode node, String field, boolean validateChatId) {
    if (node == null || node.isNull()) return List.of();
    Set<String> out = new LinkedHashSet<>();
    if (node.isArray()) {
      for (JsonNode item : node) {
        if (item == null || item.isNull()) continue;
        String s = item.asText("").trim();
        if (s.isEmpty()) continue;
        rejectControlChars(s, field);
        if (validateChatId && !SAFE_CHAT_ID_RE.matcher(s).matches()) {
          throw new IllegalArgumentException("invalid entry in " + field);
        }
        out.add(s);
        if (out.size() >= MAX_LIST_ITEMS) break;
      }
    } else if (node.isTextual()) {
      for (String s : parseCsvList(node.asText())) {
        rejectControlChars(s, field);
        if (validateChatId && !SAFE_CHAT_ID_RE.matcher(s).matches()) {
          throw new IllegalArgumentException("invalid entry in " + field);
        }
        out.add(s);
        if (out.size() >= MAX_LIST_ITEMS) break;
      }
    } else {
      throw new IllegalArgumentException(field + " must be an array or comma-separated string");
    }
    return List.copyOf(out);
  }

  private static List<String> parseCsvList(String raw) {
    if (raw == null || raw.isBlank()) return List.of();
    Set<String> out = new LinkedHashSet<>();
    for (String part : raw.split("[,;\\s]+")) {
      String s = part.trim();
      if (!s.isEmpty()) {
        out.add(s);
        if (out.size() >= MAX_LIST_ITEMS) break;
      }
    }
    return List.copyOf(out);
  }

  private static boolean boolOr(JsonNode n, String field, boolean fallback) {
    return (n != null && n.hasNonNull(field) && n.get(field).isBoolean())
        ? n.get(field).asBoolean() : fallback;
  }

  private static int intOr(JsonNode n, String field, int fallback) {
    return (n != null && n.hasNonNull(field) && n.get(field).isIntegralNumber())
        ? n.get(field).asInt() : fallback;
  }

  private static String textOr(JsonNode n, String field, String fallback) {
    return (n != null && n.hasNonNull(field) && n.get(field).isTextual())
        ? n.get(field).asText() : fallback;
  }

  private static List<String> stringListOr(JsonNode n, String field, List<String> fallback) {
    if (n == null || !n.hasNonNull(field) || !n.get(field).isArray()) return fallback;
    List<String> out = new ArrayList<>();
    for (JsonNode item : n.get(field)) {
      String s = item.asText("").trim();
      if (!s.isEmpty()) {
        out.add(s);
        if (out.size() >= MAX_LIST_ITEMS) break;
      }
    }
    return List.copyOf(out);
  }

  private static String envStr(Map<String, String> env, String key, String fallback) {
    String v = env.get(key);
    return (v == null || v.isBlank()) ? fallback : v.trim();
  }

  private static boolean envBool(Map<String, String> env, String key, boolean fallback) {
    String v = env.get(key);
    if (v == null || v.isBlank()) return fallback;
    String s = v.trim().toLowerCase(Locale.ROOT);
    if ("true".equals(s) || "1".equals(s) || "yes".equals(s)) return true;
    if ("false".equals(s) || "0".equals(s) || "no".equals(s)) return false;
    return fallback;
  }

  private static int envInt(Map<String, String> env, String key, int fallback) {
    String v = env.get(key);
    if (v == null || v.isBlank()) return fallback;
    try {
      return Integer.parseInt(v.trim());
    } catch (NumberFormatException e) {
      return fallback;
    }
  }
}
