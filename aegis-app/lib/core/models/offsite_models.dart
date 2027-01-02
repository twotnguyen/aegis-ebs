import 'alert_item.dart';

/// Persisted bootstrap credentials for Encrypted Remote Relay (`aegis-relay/1`).
/// Synced over an authenticated LAN EBSP/2.0 TLS `:9443` session and stored in
/// `secrets/remote_relay.json` with POSIX `0600` permissions.
class RemoteRelayBootstrap {
  const RemoteRelayBootstrap({
    required this.enabled,
    required this.relayBaseUrl,
    required this.topic,
    required this.keyB64,
    required this.buildingId,
    this.audience = 'ALL',
    this.savedAt,
  });

  final bool enabled;
  final String relayBaseUrl;
  final String topic;
  final String keyB64;
  final String buildingId;
  final String audience; // 'ALL' | 'ADMIN_OPERATOR_ONLY'
  final String? savedAt;

  bool get isUsable =>
      enabled &&
      relayBaseUrl.trim().isNotEmpty &&
      topic.trim().isNotEmpty &&
      keyB64.trim().isNotEmpty;

  String get normalizedBaseUrl => relayBaseUrl.trim().replaceAll(RegExp(r'/+$'), '');
  String get normalizedTopic => topic.trim().replaceAll(RegExp(r'^/+|/+$'), '');

  /// Authenticated Additional Data (AAD) matching Java `OffsiteCrypto` verbatim.
  String get aad => 'aegis-relay/1|${buildingId.trim()}|$normalizedTopic';

  RemoteRelayBootstrap copyWith({
    bool? enabled,
    String? relayBaseUrl,
    String? topic,
    String? keyB64,
    String? buildingId,
    String? audience,
    String? savedAt,
  }) {
    return RemoteRelayBootstrap(
      enabled: enabled ?? this.enabled,
      relayBaseUrl: relayBaseUrl ?? this.relayBaseUrl,
      topic: topic ?? this.topic,
      keyB64: keyB64 ?? this.keyB64,
      buildingId: buildingId ?? this.buildingId,
      audience: audience ?? this.audience,
      savedAt: savedAt ?? this.savedAt,
    );
  }

  Map<String, dynamic> toJson() => {
        'enabled': enabled,
        'relayBaseUrl': normalizedBaseUrl,
        'topic': normalizedTopic,
        'keyB64': keyB64.trim(),
        'buildingId': buildingId.trim(),
        'audience': audience.trim().isEmpty ? 'ALL' : audience.trim().toUpperCase(),
        if (savedAt != null && savedAt!.isNotEmpty) 'savedAt': savedAt,
      };

  factory RemoteRelayBootstrap.fromJson(Map<String, dynamic> j) {
    final baseUrl = (j['relayBaseUrl'] ?? j['baseUrl'] ?? '').toString().trim();
    final topic = (j['topic'] ?? '').toString().trim();
    final keyB64 = (j['keyB64'] ?? '').toString().trim();
    final buildingId = (j['buildingId'] ?? 'AEGIS-BLD-A').toString().trim();
    final aud = (j['audience'] ?? 'ALL').toString().trim().toUpperCase();
    return RemoteRelayBootstrap(
      enabled: j['enabled'] == true,
      relayBaseUrl: baseUrl,
      topic: topic,
      keyB64: keyB64,
      buildingId: buildingId.isEmpty ? 'AEGIS-BLD-A' : buildingId,
      audience: aud == 'ADMIN_OPERATOR_ONLY' ? 'ADMIN_OPERATOR_ONLY' : 'ALL',
      savedAt: j['savedAt']?.toString(),
    );
  }
}

/// Decrypted plaintext event received over Encrypted Remote Relay (`aegis-relay/1`).
class RemoteAlertEvent {
  const RemoteAlertEvent({
    this.v = 1,
    required this.eventId,
    required this.kind,
    required this.buildingId,
    this.alertId,
    this.revision,
    required this.priority,
    required this.category,
    required this.title,
    required this.body,
    this.floorNumber,
    this.zoneCode,
    this.zoneLabel,
    this.actor,
    this.simulation = true,
    required this.sentAt,
    this.expiresAt,
  });

  final int v;
  final String eventId;
  final String kind; // ALERT_PUBLISH|ALERT_UPDATE|ALERT_CANCEL|DEVICE_SOS|FACILITY_REPORT|OFFSITE_TEST
  final String buildingId;
  final String? alertId;
  final int? revision;
  final AlertPriority priority;
  final String category;
  final String title;
  final String body;
  final int? floorNumber;
  final String? zoneCode;
  final String? zoneLabel;
  final String? actor;
  final bool simulation;
  final String sentAt;
  final String? expiresAt;

  String get normalizedKind => kind.trim().toUpperCase();
  bool get isAlertPublishOrUpdate =>
      normalizedKind == 'ALERT_PUBLISH' || normalizedKind == 'ALERT_UPDATE';
  bool get isAlertCancel => normalizedKind == 'ALERT_CANCEL';
  bool get isSos => normalizedKind == 'DEVICE_SOS';
  bool get isFacility => normalizedKind == 'FACILITY_REPORT';
  bool get isOffsiteTest => normalizedKind == 'OFFSITE_TEST';
  bool get isAllClear => category.trim().toUpperCase() == 'ALL_CLEAR';

  DateTime? get sentAtDateTime => DateTime.tryParse(sentAt)?.toUtc();
  DateTime? get expiresAtDateTime =>
      (expiresAt != null && expiresAt!.isNotEmpty) ? DateTime.tryParse(expiresAt!)?.toUtc() : null;

  bool isExpiredAt(DateTime nowUtc) {
    final exp = expiresAtDateTime;
    return exp != null && nowUtc.isAfter(exp);
  }

  String get locationSummary {
    final parts = <String>[];
    if (floorNumber != null && floorNumber! > 0) parts.add('Tầng $floorNumber');
    if (zoneLabel != null && zoneLabel!.trim().isNotEmpty) {
      parts.add(zoneLabel!.trim());
    } else if (zoneCode != null && zoneCode!.trim().isNotEmpty) {
      parts.add(zoneCode!.trim());
    }
    return parts.join(' · ');
  }

  AlertItem toAlertItem({String? receivedAtIso}) {
    final nowIso = receivedAtIso ?? DateTime.now().toUtc().toIso8601String();
    final id = (alertId != null && alertId!.trim().isNotEmpty) ? alertId!.trim() : eventId;
    final rev = (revision != null && revision! >= 1) ? revision! : 1;
    final loc = locationSummary;
    final fullInstruction = loc.isNotEmpty && !body.contains(loc)
        ? '[$loc · Remote Relay E2EE] $body'
        : body;
    return AlertItem(
      alertId: id,
      revision: rev,
      deliveryId: 'relay-$eventId',
      messageId: eventId,
      priority: priority,
      category: category.isEmpty ? 'GENERAL' : category,
      title: title.isEmpty ? 'Cảnh báo khẩn cấp (Ngoài LAN)' : title,
      instruction: fullInstruction,
      simulation: simulation,
      receivedAt: nowIso,
      sentAt: sentAt,
      expiresAt: expiresAt,
    );
  }

  Map<String, dynamic> toJson() => {
        'v': v,
        'eventId': eventId,
        'kind': normalizedKind,
        'buildingId': buildingId,
        if (alertId != null && alertId!.isNotEmpty) 'alertId': alertId,
        if (revision != null) 'revision': revision,
        'priority': priority.wire,
        'category': category,
        'title': title,
        'body': body,
        if (floorNumber != null) 'floorNumber': floorNumber,
        if (zoneCode != null && zoneCode!.isNotEmpty) 'zoneCode': zoneCode,
        if (zoneLabel != null && zoneLabel!.isNotEmpty) 'zoneLabel': zoneLabel,
        if (actor != null && actor!.isNotEmpty) 'actor': actor,
        'simulation': simulation,
        'sentAt': sentAt,
        if (expiresAt != null && expiresAt!.isNotEmpty) 'expiresAt': expiresAt,
      };

  factory RemoteAlertEvent.fromJson(Map<String, dynamic> j) {
    final eventId = (j['eventId'] ?? '').toString().trim();
    if (eventId.isEmpty) {
      throw const FormatException('Missing eventId in decrypted RemoteAlertEvent');
    }
    final kind = (j['kind'] ?? 'ALERT_PUBLISH').toString().trim().toUpperCase();
    final revRaw = j['revision'];
    final rev = revRaw is num ? revRaw.toInt() : int.tryParse('$revRaw');
    final floorRaw = j['floorNumber'];
    final floor = floorRaw is num ? floorRaw.toInt() : int.tryParse('$floorRaw');
    return RemoteAlertEvent(
      v: (j['v'] as num?)?.toInt() ?? 1,
      eventId: eventId,
      kind: kind,
      buildingId: (j['buildingId'] ?? '').toString().trim(),
      alertId: j['alertId']?.toString().trim(),
      revision: rev,
      priority: AlertPriority.parse(j['priority']?.toString()),
      category: (j['category'] ?? 'GENERAL').toString().trim(),
      title: (j['title'] ?? '').toString().trim(),
      body: (j['body'] ?? j['instruction'] ?? '').toString().trim(),
      floorNumber: floor,
      zoneCode: j['zoneCode']?.toString().trim(),
      zoneLabel: j['zoneLabel']?.toString().trim(),
      actor: j['actor']?.toString().trim(),
      simulation: j['simulation'] is bool ? j['simulation'] as bool : false,
      sentAt: (j['sentAt'] ?? DateTime.now().toUtc().toIso8601String()).toString().trim(),
      expiresAt: j['expiresAt']?.toString().trim(),
    );
  }
}

/// Sanitized server Off-LAN configuration returned by `ADMIN_QUERY(OFFSITE_CONFIG_GET)`.
class OffsiteRelayChannelConfig {
  const OffsiteRelayChannelConfig({
    this.enabled = false,
    this.baseUrl = 'https://ntfy.sh',
    this.topic = '',
    this.audience = 'ALL',
    this.keyConfigured = false,
    this.keyPreview = '',
  });

  final bool enabled;
  final String baseUrl;
  final String topic;
  final String audience; // ALL | ADMIN_OPERATOR_ONLY
  final bool keyConfigured;
  final String keyPreview;

  factory OffsiteRelayChannelConfig.fromJson(Map<String, dynamic> j) =>
      OffsiteRelayChannelConfig(
        enabled: j['enabled'] == true,
        baseUrl: (j['baseUrl'] ?? j['relayBaseUrl'] ?? 'https://ntfy.sh').toString(),
        topic: (j['topic'] ?? '').toString(),
        audience: (j['audience'] ?? 'ALL').toString().toUpperCase() == 'ADMIN_OPERATOR_ONLY'
            ? 'ADMIN_OPERATOR_ONLY'
            : 'ALL',
        keyConfigured: j['keyConfigured'] == true,
        keyPreview: (j['keyPreview'] ?? '').toString(),
      );
}

class OffsiteTelegramChannelConfig {
  const OffsiteTelegramChannelConfig({
    this.enabled = false,
    this.botTokenConfigured = false,
    this.botTokenPreview = '',
    this.chatIds = const [],
  });

  final bool enabled;
  final bool botTokenConfigured;
  final String botTokenPreview;
  final List<String> chatIds;

  factory OffsiteTelegramChannelConfig.fromJson(Map<String, dynamic> j) =>
      OffsiteTelegramChannelConfig(
        enabled: j['enabled'] == true,
        botTokenConfigured: j['botTokenConfigured'] == true,
        botTokenPreview: (j['botTokenPreview'] ?? '').toString(),
        chatIds: (j['chatIds'] as List? ?? const [])
            .map((e) => e.toString().trim())
            .where((e) => e.isNotEmpty)
            .toList(),
      );
}

class OffsiteSmtpChannelConfig {
  const OffsiteSmtpChannelConfig({
    this.enabled = false,
    this.host = '',
    this.port = 587,
    this.startTls = true,
    this.username = '',
    this.passwordConfigured = false,
    this.from = '',
    this.recipients = const [],
  });

  final bool enabled;
  final String host;
  final int port;
  final bool startTls;
  final String username;
  final bool passwordConfigured;
  final String from;
  final List<String> recipients;

  factory OffsiteSmtpChannelConfig.fromJson(Map<String, dynamic> j) =>
      OffsiteSmtpChannelConfig(
        enabled: j['enabled'] == true,
        host: (j['host'] ?? '').toString(),
        port: (j['port'] as num?)?.toInt() ?? 587,
        startTls: j['startTls'] != false,
        username: (j['username'] ?? '').toString(),
        passwordConfigured: j['passwordConfigured'] == true,
        from: (j['from'] ?? '').toString(),
        recipients: (j['recipients'] as List? ?? const [])
            .map((e) => e.toString().trim())
            .where((e) => e.isNotEmpty)
            .toList(),
      );
}

class OffsiteWebhookChannelConfig {
  const OffsiteWebhookChannelConfig({
    this.enabled = false,
    this.url = '',
    this.secretConfigured = false,
  });

  final bool enabled;
  final String url;
  final bool secretConfigured;

  factory OffsiteWebhookChannelConfig.fromJson(Map<String, dynamic> j) =>
      OffsiteWebhookChannelConfig(
        enabled: j['enabled'] == true,
        url: (j['url'] ?? '').toString(),
        secretConfigured: j['secretConfigured'] == true,
      );
}

class OffsiteChannelConfig {
  const OffsiteChannelConfig({
    this.enabled = false,
    this.minPriority = 'INFO',
    this.includeSos = true,
    this.includeFacility = true,
    this.includeCancelAndAllClear = true,
    this.allowInDrill = true,
    this.wanPublicUrl = '',
    this.relay = const OffsiteRelayChannelConfig(),
    this.telegram = const OffsiteTelegramChannelConfig(),
    this.smtp = const OffsiteSmtpChannelConfig(),
    this.webhook = const OffsiteWebhookChannelConfig(),
  });

  final bool enabled;
  final String minPriority;
  final bool includeSos;
  final bool includeFacility;
  final bool includeCancelAndAllClear;
  final bool allowInDrill;
  final String wanPublicUrl;
  final OffsiteRelayChannelConfig relay;
  final OffsiteTelegramChannelConfig telegram;
  final OffsiteSmtpChannelConfig smtp;
  final OffsiteWebhookChannelConfig webhook;

  int get activeChannelCount =>
      (relay.enabled ? 1 : 0) +
      (telegram.enabled ? 1 : 0) +
      (smtp.enabled ? 1 : 0) +
      (webhook.enabled ? 1 : 0);

  factory OffsiteChannelConfig.fromJson(Map<String, dynamic> j) {
    final relayMap = j['relay'] is Map ? Map<String, dynamic>.from(j['relay'] as Map) : const <String, dynamic>{};
    final tgMap = j['telegram'] is Map ? Map<String, dynamic>.from(j['telegram'] as Map) : const <String, dynamic>{};
    final smtpMap = j['smtp'] is Map ? Map<String, dynamic>.from(j['smtp'] as Map) : const <String, dynamic>{};
    final whMap = j['webhook'] is Map ? Map<String, dynamic>.from(j['webhook'] as Map) : const <String, dynamic>{};
    return OffsiteChannelConfig(
      enabled: j['enabled'] == true,
      minPriority: (j['minPriority'] ?? 'INFO').toString().toUpperCase(),
      includeSos: j['includeSos'] != false,
      includeFacility: j['includeFacility'] != false,
      includeCancelAndAllClear: j['includeCancelAndAllClear'] != false,
      allowInDrill: j['allowInDrill'] != false,
      wanPublicUrl: (j['wanPublicUrl'] ?? '').toString(),
      relay: OffsiteRelayChannelConfig.fromJson(relayMap),
      telegram: OffsiteTelegramChannelConfig.fromJson(tgMap),
      smtp: OffsiteSmtpChannelConfig.fromJson(smtpMap),
      webhook: OffsiteWebhookChannelConfig.fromJson(whMap),
    );
  }

  /// Builds the exact `ADMIN_QUERY {kind: "OFFSITE_CONFIG_SET", ...}` payload.
  /// Blank secret inputs are omitted so the server preserves existing stored secrets.
  static Map<String, dynamic> buildSetPayload({
    required bool enabled,
    String minPriority = 'INFO',
    bool includeSos = true,
    bool includeFacility = true,
    bool includeCancelAndAllClear = true,
    bool allowInDrill = true,
    String wanPublicUrl = '',
    required bool relayEnabled,
    required String relayBaseUrl,
    required String relayTopic,
    required String relayAudience,
    bool rotateRelayKey = false,
    required bool telegramEnabled,
    String? telegramBotToken,
    bool clearTelegramToken = false,
    required List<String> telegramChatIds,
    required bool smtpEnabled,
    required String smtpHost,
    required int smtpPort,
    required bool smtpStartTls,
    required String smtpUsername,
    String? smtpPassword,
    bool clearSmtpPassword = false,
    required String smtpFrom,
    required List<String> smtpRecipients,
    required bool webhookEnabled,
    required String webhookUrl,
    String? webhookSecret,
    bool clearWebhookSecret = false,
  }) {
    final tg = <String, dynamic>{
      'enabled': telegramEnabled,
      'chatIds': telegramChatIds.map((e) => e.trim()).where((e) => e.isNotEmpty).toList(),
    };
    if (telegramBotToken != null && telegramBotToken.trim().isNotEmpty) {
      tg['botToken'] = telegramBotToken.trim();
    }

    final smtp = <String, dynamic>{
      'enabled': smtpEnabled,
      'host': smtpHost.trim(),
      'port': smtpPort.clamp(1, 65535),
      'startTls': smtpStartTls,
      'username': smtpUsername.trim(),
      'from': smtpFrom.trim(),
      'recipients': smtpRecipients.map((e) => e.trim()).where((e) => e.isNotEmpty).toList(),
    };
    if (smtpPassword != null && smtpPassword.trim().isNotEmpty) {
      smtp['password'] = smtpPassword;
    }

    final wh = <String, dynamic>{
      'enabled': webhookEnabled,
      'url': webhookUrl.trim(),
    };
    if (webhookSecret != null && webhookSecret.trim().isNotEmpty) {
      wh['secret'] = webhookSecret.trim();
    }

    return <String, dynamic>{
      'kind': 'OFFSITE_CONFIG_SET',
      'enabled': enabled,
      'minPriority': minPriority.trim().toUpperCase(),
      'includeSos': includeSos,
      'includeFacility': includeFacility,
      'includeCancelAndAllClear': includeCancelAndAllClear,
      'allowInDrill': allowInDrill,
      'wanPublicUrl': wanPublicUrl.trim(),
      'relay': <String, dynamic>{
        'enabled': relayEnabled,
        'baseUrl': relayBaseUrl.trim(),
        'topic': relayTopic.trim(),
        'audience': relayAudience.trim().toUpperCase() == 'ADMIN_OPERATOR_ONLY'
            ? 'ADMIN_OPERATOR_ONLY'
            : 'ALL',
      },
      'telegram': tg,
      'smtp': smtp,
      'webhook': wh,
      if (rotateRelayKey) 'rotateRelayKey': true,
      if (clearTelegramToken) 'clearTelegramToken': true,
      if (clearSmtpPassword) 'clearSmtpPassword': true,
      if (clearWebhookSecret) 'clearWebhookSecret': true,
    };
  }
}

class OffsiteChannelTestItem {
  const OffsiteChannelTestItem({
    required this.channel,
    required this.status,
    required this.latencyMs,
    required this.detail,
  });

  final String channel; // RELAY | TELEGRAM | EMAIL | WEBHOOK
  final String status; // OK | FAILED | SKIPPED
  final int latencyMs;
  final String detail;

  bool get isOk => status.toUpperCase() == 'OK';
  bool get isFailed => status.toUpperCase() == 'FAILED';

  factory OffsiteChannelTestItem.fromJson(Map<String, dynamic> j) =>
      OffsiteChannelTestItem(
        channel: (j['channel'] ?? '').toString().toUpperCase(),
        status: (j['status'] ?? 'SKIPPED').toString().toUpperCase(),
        latencyMs: (j['latencyMs'] as num?)?.toInt() ?? 0,
        detail: (j['detail'] ?? '').toString(),
      );
}

class OffsiteTestResult {
  const OffsiteTestResult({
    required this.ok,
    required this.overall,
    required this.results,
    this.errorMessage,
  });

  final bool ok;
  final String overall; // OK | PARTIAL | FAILED | NO_CHANNELS
  final List<OffsiteChannelTestItem> results;
  final String? errorMessage;

  factory OffsiteTestResult.fromJson(Map<String, dynamic> j) {
    final raw = (j['results'] as List? ?? const [])
        .whereType<Map>()
        .map((m) => OffsiteChannelTestItem.fromJson(Map<String, dynamic>.from(m)))
        .toList();
    return OffsiteTestResult(
      ok: j['ok'] == true,
      overall: (j['overall'] ?? (j['ok'] == true ? 'OK' : 'FAILED')).toString().toUpperCase(),
      results: raw,
      errorMessage: j['message']?.toString(),
    );
  }
}

/// Time range presets shared by Audit Log & Incidents filter bars.
enum LogTimePreset {
  all('ALL', 'Tất cả'),
  today('TODAY', 'Hôm nay'),
  thisWeek('THIS_WEEK', 'Tuần này'),
  thisMonth('THIS_MONTH', 'Tháng này'),
  last7Days('LAST_7D', '7 ngày'),
  last30Days('LAST_30D', '30 ngày'),
  custom('CUSTOM', 'Chọn ngày...');

  const LogTimePreset(this.wire, this.labelVi);
  final String wire;
  final String labelVi;
}

class UtcDateBounds {
  const UtcDateBounds({this.fromUtc, this.toUtc});

  final DateTime? fromUtc;
  final DateTime? toUtc;

  String? get fromIso => fromUtc?.toUtc().toIso8601String();
  String? get toIso => toUtc?.toUtc().toIso8601String();
}

/// Computes local day/week/month boundaries converted to UTC ISO-8601 instants.
UtcDateBounds computeLogTimePresetBounds(
  LogTimePreset preset, {
  DateTime? nowLocal,
  DateTime? customStartLocal,
  DateTime? customEndLocal,
}) {
  final now = (nowLocal ?? DateTime.now()).toLocal();
  DateTime startOfDay(DateTime d) => DateTime(d.year, d.month, d.day);
  DateTime endOfDay(DateTime d) => DateTime(d.year, d.month, d.day, 23, 59, 59, 999);

  switch (preset) {
    case LogTimePreset.all:
      return const UtcDateBounds();
    case LogTimePreset.today:
      return UtcDateBounds(
        fromUtc: startOfDay(now).toUtc(),
        toUtc: endOfDay(now).toUtc(),
      );
    case LogTimePreset.thisWeek:
      final monday = startOfDay(now).subtract(Duration(days: now.weekday - DateTime.monday));
      return UtcDateBounds(
        fromUtc: monday.toUtc(),
        toUtc: endOfDay(now).toUtc(),
      );
    case LogTimePreset.thisMonth:
      final firstOfMonth = DateTime(now.year, now.month, 1);
      return UtcDateBounds(
        fromUtc: firstOfMonth.toUtc(),
        toUtc: endOfDay(now).toUtc(),
      );
    case LogTimePreset.last7Days:
      return UtcDateBounds(
        fromUtc: startOfDay(now.subtract(const Duration(days: 6))).toUtc(),
        toUtc: endOfDay(now).toUtc(),
      );
    case LogTimePreset.last30Days:
      return UtcDateBounds(
        fromUtc: startOfDay(now.subtract(const Duration(days: 29))).toUtc(),
        toUtc: endOfDay(now).toUtc(),
      );
    case LogTimePreset.custom:
      final from = customStartLocal != null ? startOfDay(customStartLocal).toUtc() : null;
      final to = customEndLocal != null ? endOfDay(customEndLocal).toUtc() : null;
      return UtcDateBounds(fromUtc: from, toUtc: to);
  }
}
