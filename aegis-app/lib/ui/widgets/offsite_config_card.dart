import 'package:flutter/material.dart';
import 'package:intl/intl.dart';

import '../../core/models/offsite_models.dart';
import '../../core/services/operator_engine.dart';
import '../theme/aegis_theme.dart';

/// SYSTEM_ADMIN Off-LAN Hybrid Notification Configuration & Live Channel Tester card.
/// Covers Layer 1 (Encrypted Remote Relay `aegis-relay/1`) and Layer 2 (Telegram Bot API,
/// Email SMTP/TLS, Generic Webhook HMAC-SHA256) plus recent dispatch audit log.
class OffsiteConfigCard extends StatefulWidget {
  const OffsiteConfigCard({
    super.key,
    required this.engine,
  });

  final OperatorEngine engine;

  @override
  State<OffsiteConfigCard> createState() => _OffsiteConfigCardState();
}

class _OffsiteConfigCardState extends State<OffsiteConfigCard> {
  String _hydratedSig = '';
  bool _dirty = false;

  // Master + policy
  bool _enabled = false;
  String _minPriority = 'INFO';
  bool _includeSos = true;
  bool _includeFacility = true;
  bool _includeCancelAndAllClear = true;
  bool _allowInDrill = true;
  final _wanPublicUrlCtrl = TextEditingController();

  // Layer 1: Encrypted Remote Relay
  bool _relayEnabled = false;
  final _relayBaseUrlCtrl = TextEditingController(text: 'https://ntfy.sh');
  final _relayTopicCtrl = TextEditingController();
  String _relayAudience = 'ALL';

  // Layer 2a: Telegram Bot
  bool _telegramEnabled = false;
  final _telegramTokenCtrl = TextEditingController();
  final _telegramChatIdsCtrl = TextEditingController();
  bool _obscureTgToken = true;
  bool _clearTelegramToken = false;

  // Layer 2b: Email SMTP/TLS
  bool _smtpEnabled = false;
  final _smtpHostCtrl = TextEditingController();
  final _smtpPortCtrl = TextEditingController(text: '587');
  bool _smtpStartTls = true;
  final _smtpUserCtrl = TextEditingController();
  final _smtpPassCtrl = TextEditingController();
  bool _obscureSmtpPass = true;
  bool _clearSmtpPass = false;
  final _smtpFromCtrl = TextEditingController();
  final _smtpRecipientsCtrl = TextEditingController();

  // Layer 2c: Generic Webhook
  bool _webhookEnabled = false;
  final _webhookUrlCtrl = TextEditingController();
  final _webhookSecretCtrl = TextEditingController();
  bool _obscureWebhookSecret = true;
  bool _clearWebhookSecret = false;

  String _testChannel = 'ALL';

  @override
  void initState() {
    super.initState();
    _hydrateFromConfig(widget.engine.offsiteConfig, force: true);
  }

  @override
  void dispose() {
    _wanPublicUrlCtrl.dispose();
    _relayBaseUrlCtrl.dispose();
    _relayTopicCtrl.dispose();
    _telegramTokenCtrl.dispose();
    _telegramChatIdsCtrl.dispose();
    _smtpHostCtrl.dispose();
    _smtpPortCtrl.dispose();
    _smtpUserCtrl.dispose();
    _smtpPassCtrl.dispose();
    _smtpFromCtrl.dispose();
    _smtpRecipientsCtrl.dispose();
    _webhookUrlCtrl.dispose();
    _webhookSecretCtrl.dispose();
    super.dispose();
  }

  String _configSignature(OffsiteChannelConfig c) => [
        c.enabled,
        c.minPriority,
        c.includeSos,
        c.includeFacility,
        c.includeCancelAndAllClear,
        c.allowInDrill,
        c.wanPublicUrl,
        c.relay.enabled,
        c.relay.baseUrl,
        c.relay.topic,
        c.relay.audience,
        c.relay.keyConfigured,
        c.relay.keyPreview,
        c.telegram.enabled,
        c.telegram.botTokenConfigured,
        c.telegram.chatIds.join(','),
        c.smtp.enabled,
        c.smtp.host,
        c.smtp.port,
        c.smtp.startTls,
        c.smtp.username,
        c.smtp.passwordConfigured,
        c.smtp.from,
        c.smtp.recipients.join(','),
        c.webhook.enabled,
        c.webhook.url,
        c.webhook.secretConfigured,
      ].join('|');

  void _hydrateFromConfig(OffsiteChannelConfig c, {bool force = false}) {
    final sig = _configSignature(c);
    if (!force && (_dirty || sig == _hydratedSig)) return;
    _hydratedSig = sig;
    _dirty = false;

    _enabled = c.enabled;
    _minPriority = const ['INFO', 'WARNING', 'EMERGENCY', 'CRITICAL'].contains(c.minPriority)
        ? c.minPriority
        : 'INFO';
    _includeSos = c.includeSos;
    _includeFacility = c.includeFacility;
    _includeCancelAndAllClear = c.includeCancelAndAllClear;
    _allowInDrill = c.allowInDrill;
    _wanPublicUrlCtrl.text = c.wanPublicUrl;

    _relayEnabled = c.relay.enabled;
    _relayBaseUrlCtrl.text = c.relay.baseUrl.isEmpty ? 'https://ntfy.sh' : c.relay.baseUrl;
    _relayTopicCtrl.text = c.relay.topic;
    _relayAudience = c.relay.audience == 'ADMIN_OPERATOR_ONLY' ? 'ADMIN_OPERATOR_ONLY' : 'ALL';

    _telegramEnabled = c.telegram.enabled;
    _telegramTokenCtrl.clear();
    _clearTelegramToken = false;
    _telegramChatIdsCtrl.text = c.telegram.chatIds.join(', ');

    _smtpEnabled = c.smtp.enabled;
    _smtpHostCtrl.text = c.smtp.host;
    _smtpPortCtrl.text = '${c.smtp.port}';
    _smtpStartTls = c.smtp.startTls;
    _smtpUserCtrl.text = c.smtp.username;
    _smtpPassCtrl.clear();
    _clearSmtpPass = false;
    _smtpFromCtrl.text = c.smtp.from;
    _smtpRecipientsCtrl.text = c.smtp.recipients.join(', ');

    _webhookEnabled = c.webhook.enabled;
    _webhookUrlCtrl.text = c.webhook.url;
    _webhookSecretCtrl.clear();
    _clearWebhookSecret = false;
  }

  List<String> _splitList(String raw) => raw
      .split(RegExp(r'[,;\n]+'))
      .map((e) => e.trim())
      .where((e) => e.isNotEmpty)
      .toList();

  Map<String, dynamic> _buildPayload({bool rotateRelayKey = false}) {
    final port = int.tryParse(_smtpPortCtrl.text.trim()) ?? 587;
    return OffsiteChannelConfig.buildSetPayload(
      enabled: _enabled,
      minPriority: _minPriority,
      includeSos: _includeSos,
      includeFacility: _includeFacility,
      includeCancelAndAllClear: _includeCancelAndAllClear,
      allowInDrill: _allowInDrill,
      wanPublicUrl: _wanPublicUrlCtrl.text,
      relayEnabled: _relayEnabled,
      relayBaseUrl: _relayBaseUrlCtrl.text,
      relayTopic: _relayTopicCtrl.text,
      relayAudience: _relayAudience,
      rotateRelayKey: rotateRelayKey,
      telegramEnabled: _telegramEnabled,
      telegramBotToken: _clearTelegramToken ? null : _telegramTokenCtrl.text,
      clearTelegramToken: _clearTelegramToken,
      telegramChatIds: _splitList(_telegramChatIdsCtrl.text),
      smtpEnabled: _smtpEnabled,
      smtpHost: _smtpHostCtrl.text,
      smtpPort: port,
      smtpStartTls: _smtpStartTls,
      smtpUsername: _smtpUserCtrl.text,
      smtpPassword: _clearSmtpPass ? null : _smtpPassCtrl.text,
      clearSmtpPassword: _clearSmtpPass,
      smtpFrom: _smtpFromCtrl.text,
      smtpRecipients: _splitList(_smtpRecipientsCtrl.text),
      webhookEnabled: _webhookEnabled,
      webhookUrl: _webhookUrlCtrl.text,
      webhookSecret: _clearWebhookSecret ? null : _webhookSecretCtrl.text,
      clearWebhookSecret: _clearWebhookSecret,
    );
  }

  Future<void> _save({bool rotateRelayKey = false}) async {
    final messenger = ScaffoldMessenger.of(context);
    final res = await widget.engine.updateOffsiteConfig(
      _buildPayload(rotateRelayKey: rotateRelayKey),
    );
    if (!mounted) return;
    if (res['ok'] == true) {
      setState(() {
        _dirty = false;
        _hydrateFromConfig(widget.engine.offsiteConfig, force: true);
      });
      messenger.showSnackBar(
        SnackBar(
          content: Text(
            rotateRelayKey
                ? 'Đã xoay khóa AES-256-GCM Remote Relay và đồng bộ phiên hiện tại.'
                : 'Đã lưu cấu hình Thông báo ngoài LAN thành công.',
          ),
        ),
      );
    } else {
      messenger.showSnackBar(
        SnackBar(
          backgroundColor: AegisColors.critical,
          content: Text('Lưu cấu hình thất bại: ${res['message'] ?? res['code'] ?? 'ERROR'}'),
        ),
      );
    }
  }

  Future<void> _runTest() async {
    final messenger = ScaffoldMessenger.of(context);
    final res = await widget.engine.testOffsiteChannels(channel: _testChannel);
    if (!mounted) return;
    messenger.showSnackBar(
      SnackBar(
        backgroundColor: res.overall == 'OK'
            ? AegisColors.ok
            : (res.overall == 'PARTIAL' ? AegisColors.warning : AegisColors.critical),
        content: Text(
          res.ok
              ? 'Kết quả gửi thử ($_testChannel): ${res.overall} (${res.results.length} kênh).'
              : 'Gửi thử thất bại: ${res.errorMessage ?? res.overall}',
        ),
      ),
    );
  }

  String _fmtTs(dynamic raw) {
    final s = (raw ?? '').toString();
    if (s.isEmpty) return '—';
    final dt = DateTime.tryParse(s)?.toLocal();
    return dt == null ? s : DateFormat('HH:mm:ss dd/MM').format(dt);
  }

  @override
  Widget build(BuildContext context) {
    return AnimatedBuilder(
      animation: widget.engine,
      builder: (context, _) => _buildContent(context),
    );
  }

  Widget _buildContent(BuildContext context) {
    final p = AegisPalette.of(context);
    final eng = widget.engine;
    final cfg = eng.offsiteConfig;
    _hydrateFromConfig(cfg);
    final testRes = eng.lastOffsiteTestResult;

    return Card(
      key: const ValueKey('offsite_config_card'),
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            // Header + master toggle
            SizedBox(
              width: double.infinity,
              child: Wrap(
                spacing: 10,
                runSpacing: 8,
                crossAxisAlignment: WrapCrossAlignment.center,
                alignment: WrapAlignment.spaceBetween,
                children: [
                  Row(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      Icon(Icons.cloud_sync_outlined, color: p.semanticText(AegisColors.remoteRelay), size: 21),
                      const SizedBox(width: 8),
                      Flexible(
                        child: Text(
                          'Thông báo ngoài LAN (Hybrid 2 lớp — Off-LAN)',
                          style: TextStyle(fontWeight: FontWeight.w800, fontSize: 15, color: p.text),
                        ),
                      ),
                    ],
                  ),
                  Wrap(
                    spacing: 8,
                    runSpacing: 6,
                    crossAxisAlignment: WrapCrossAlignment.center,
                    children: [
                      AegisStatusBadge(
                        label: _enabled
                            ? 'BẬT · ${(_relayEnabled ? 1 : 0) + (_telegramEnabled ? 1 : 0) + (_smtpEnabled ? 1 : 0) + (_webhookEnabled ? 1 : 0)}/4 kênh'
                            : 'ĐANG TẮT',
                        color: _enabled ? AegisColors.remoteRelay : p.muted,
                        compact: true,
                      ),
                      IconButton(
                        tooltip: 'Tải lại cấu hình ngoài LAN',
                        visualDensity: VisualDensity.compact,
                        onPressed: eng.offsiteLoading
                            ? null
                            : () async {
                                _dirty = false;
                                await eng.refreshOffsiteConfig();
                                if (mounted) {
                                  setState(() => _hydrateFromConfig(eng.offsiteConfig, force: true));
                                }
                              },
                        icon: Icon(Icons.refresh_rounded, size: 18, color: p.muted),
                      ),
                    ],
                  ),
                ],
              ),
            ),
            const SizedBox(height: 6),
            Text(
              'Gửi bất đồng bộ (không bao giờ chặn LAN) tới App ngoài LAN qua Remote Relay AES-256-GCM và kênh đánh thức Out-of-Band (Telegram, Email SMTP/TLS, Webhook HMAC).',
              style: TextStyle(fontSize: 12.5, color: p.muted, height: 1.38),
            ),
            const SizedBox(height: 10),

            // Master switch + policy row
            Container(
              padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 10),
              decoration: BoxDecoration(
                color: p.surfaceHigh,
                borderRadius: BorderRadius.circular(11),
                border: Border.all(color: p.border),
              ),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  SwitchListTile(
                    key: const ValueKey('offsite_master_switch'),
                    dense: true,
                    contentPadding: EdgeInsets.zero,
                    title: Text(
                      'Kích hoạt thông báo ngoài LAN 24/7',
                      style: TextStyle(fontWeight: FontWeight.w700, fontSize: 13.5, color: p.text),
                    ),
                    subtitle: Text(
                      'Tự động gửi ngay sau khi sự cố được ghi vào DB (nối chuỗi Audit SHA-256).',
                      style: TextStyle(fontSize: 11.5, color: p.muted),
                    ),
                    value: _enabled,
                    onChanged: (v) => setState(() {
                      _enabled = v;
                      _dirty = true;
                    }),
                  ),
                  const SizedBox(height: 8),
                  LayoutBuilder(
                    builder: (_, c) {
                      final narrow = c.maxWidth < 520;
                      final minPrioField = DropdownButtonFormField<String>(
                        isExpanded: true,
                        initialValue: _minPriority,
                        decoration: const InputDecoration(isDense: true, labelText: 'Mức tối thiểu gửi đi'),
                        items: const [
                          DropdownMenuItem(value: 'INFO', child: Text('INFO (Tất cả mức)')),
                          DropdownMenuItem(value: 'WARNING', child: Text('WARNING trở lên')),
                          DropdownMenuItem(value: 'EMERGENCY', child: Text('EMERGENCY trở lên')),
                          DropdownMenuItem(value: 'CRITICAL', child: Text('Chỉ CRITICAL')),
                        ],
                        onChanged: (v) => setState(() {
                          _minPriority = v ?? 'INFO';
                          _dirty = true;
                        }),
                      );
                      final wanField = TextField(
                        controller: _wanPublicUrlCtrl,
                        decoration: const InputDecoration(
                          isDense: true,
                          labelText: 'WAN Public URL (tùy chọn, đính kèm tin Telegram/Email)',
                          hintText: 'https://aegis.example.com',
                        ),
                        onChanged: (_) => _dirty = true,
                      );
                      if (narrow) {
                        return Column(
                          children: [minPrioField, const SizedBox(height: 8), wanField],
                        );
                      }
                      return Row(
                        children: [
                          Expanded(flex: 2, child: minPrioField),
                          const SizedBox(width: 10),
                          Expanded(flex: 3, child: wanField),
                        ],
                      );
                    },
                  ),
                  const SizedBox(height: 8),
                  Wrap(
                    spacing: 8,
                    runSpacing: 4,
                    children: [
                      FilterChip(
                        label: const Text('Gửi SOS', style: TextStyle(fontSize: 12)),
                        selected: _includeSos,
                        visualDensity: VisualDensity.compact,
                        onSelected: (v) => setState(() {
                          _includeSos = v;
                          _dirty = true;
                        }),
                      ),
                      FilterChip(
                        label: const Text('Gửi Sự cố hạ tầng', style: TextStyle(fontSize: 12)),
                        selected: _includeFacility,
                        visualDensity: VisualDensity.compact,
                        onSelected: (v) => setState(() {
                          _includeFacility = v;
                          _dirty = true;
                        }),
                      ),
                      FilterChip(
                        label: const Text('Gửi Hủy / All-Clear', style: TextStyle(fontSize: 12)),
                        selected: _includeCancelAndAllClear,
                        visualDensity: VisualDensity.compact,
                        onSelected: (v) => setState(() {
                          _includeCancelAndAllClear = v;
                          _dirty = true;
                        }),
                      ),
                      FilterChip(
                        label: const Text('Gửi cả khi Diễn tập (DRILL)', style: TextStyle(fontSize: 12)),
                        selected: _allowInDrill,
                        visualDensity: VisualDensity.compact,
                        onSelected: (v) => setState(() {
                          _allowInDrill = v;
                          _dirty = true;
                        }),
                      ),
                    ],
                  ),
                ],
              ),
            ),
            const SizedBox(height: 12),

            // Channel 1: Encrypted Remote Relay
            _channelPanel(
              p,
              title: 'Lớp 1 · Encrypted Remote Relay (AES-256-GCM → App Desktop & Mobile)',
              icon: Icons.enhanced_encryption_outlined,
              accent: AegisColors.remoteRelay,
              enabled: _relayEnabled,
              switchKey: const ValueKey('offsite_relay_switch'),
              onToggle: (v) => setState(() {
                _relayEnabled = v;
                _dirty = true;
              }),
              badgeText: cfg.relay.keyConfigured
                  ? 'Key E2EE: ${cfg.relay.keyPreview.isNotEmpty ? cfg.relay.keyPreview : 'Đã cấu hình'}'
                  : 'Chưa sinh khóa',
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  LayoutBuilder(
                    builder: (_, c) {
                      final narrow = c.maxWidth < 540;
                      final baseField = TextField(
                        controller: _relayBaseUrlCtrl,
                        decoration: const InputDecoration(
                          isDense: true,
                          labelText: 'Relay Base URL (HTTPS)',
                          hintText: 'https://ntfy.sh',
                        ),
                        onChanged: (_) => _dirty = true,
                      );
                      final topicField = TextField(
                        controller: _relayTopicCtrl,
                        decoration: const InputDecoration(
                          isDense: true,
                          labelText: 'Topic bí mật (để trống để tự sinh)',
                          hintText: 'aegis-bld-a-...',
                        ),
                        onChanged: (_) => _dirty = true,
                      );
                      final audienceField = DropdownButtonFormField<String>(
                        key: const ValueKey('offsite_relay_audience'),
                        isExpanded: true,
                        initialValue: _relayAudience,
                        decoration: const InputDecoration(
                          isDense: true,
                          labelText: 'Đối tượng nhận App Relay',
                        ),
                        items: const [
                          DropdownMenuItem(value: 'ALL', child: Text('Mọi thiết bị (ALL)')),
                          DropdownMenuItem(
                            value: 'ADMIN_OPERATOR_ONLY',
                            child: Text('Chỉ Admin & Operator'),
                          ),
                        ],
                        onChanged: (v) => setState(() {
                          _relayAudience = v ?? 'ALL';
                          _dirty = true;
                        }),
                      );
                      if (narrow) {
                        return Column(
                          children: [
                            baseField,
                            const SizedBox(height: 8),
                            topicField,
                            const SizedBox(height: 8),
                            audienceField,
                          ],
                        );
                      }
                      return Row(
                        children: [
                          Expanded(flex: 3, child: baseField),
                          const SizedBox(width: 8),
                          Expanded(flex: 3, child: topicField),
                          const SizedBox(width: 8),
                          Expanded(flex: 3, child: audienceField),
                        ],
                      );
                    },
                  ),
                  const SizedBox(height: 8),
                  Wrap(
                    spacing: 8,
                    runSpacing: 6,
                    children: [
                      OutlinedButton.icon(
                        key: const ValueKey('offsite_rotate_key_btn'),
                        style: OutlinedButton.styleFrom(visualDensity: VisualDensity.compact),
                        onPressed: eng.offsiteLoading ? null : () => _save(rotateRelayKey: true),
                        icon: const Icon(Icons.key_rounded, size: 15),
                        label: const Text('Xoay khóa E2EE mới'),
                      ),
                      OutlinedButton.icon(
                        style: OutlinedButton.styleFrom(visualDensity: VisualDensity.compact),
                        onPressed: () async {
                          final messenger = ScaffoldMessenger.of(context);
                          final bs = await eng.syncOffsiteRelayBootstrap();
                          if (!mounted) return;
                          messenger.showSnackBar(
                            SnackBar(
                              content: Text(
                                bs != null && bs.isUsable
                                    ? 'Đã đồng bộ khóa E2EE xuống máy này (secrets/remote_relay.json 0600).'
                                    : 'Relay chưa bật hoặc không có khóa hợp lệ để đồng bộ.',
                              ),
                            ),
                          );
                        },
                        icon: const Icon(Icons.sync_lock_outlined, size: 15),
                        label: const Text('Đồng bộ khóa xuống máy này'),
                      ),
                    ],
                  ),
                ],
              ),
            ),
            const SizedBox(height: 10),

            // Channel 2a: Telegram Bot API
            _channelPanel(
              p,
              title: 'Lớp 2a · Telegram Bot API (Đánh thức iOS / Android / Desktop 100%)',
              icon: Icons.send_outlined,
              accent: AegisColors.info,
              enabled: _telegramEnabled,
              switchKey: const ValueKey('offsite_telegram_switch'),
              onToggle: (v) => setState(() {
                _telegramEnabled = v;
                _dirty = true;
              }),
              badgeText: cfg.telegram.botTokenConfigured
                  ? 'Token: ${cfg.telegram.botTokenPreview.isNotEmpty ? cfg.telegram.botTokenPreview : 'Đã lưu'}'
                  : 'Chưa có token',
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  LayoutBuilder(
                    builder: (_, c) {
                      final narrow = c.maxWidth < 540;
                      final tokenField = TextField(
                        controller: _telegramTokenCtrl,
                        obscureText: _obscureTgToken,
                        decoration: InputDecoration(
                          isDense: true,
                          labelText: cfg.telegram.botTokenConfigured
                              ? 'Bot Token mới (để trống giữ nguyên)'
                              : 'Telegram Bot Token',
                          hintText: '123456:ABC-DEF...',
                          suffixIcon: IconButton(
                            icon: Icon(
                              _obscureTgToken
                                  ? Icons.visibility_outlined
                                  : Icons.visibility_off_outlined,
                              size: 18,
                            ),
                            onPressed: () => setState(() => _obscureTgToken = !_obscureTgToken),
                          ),
                        ),
                        onChanged: (_) => _dirty = true,
                      );
                      final chatField = TextField(
                        controller: _telegramChatIdsCtrl,
                        decoration: const InputDecoration(
                          isDense: true,
                          labelText: 'Chat IDs (cách nhau dấu phẩy)',
                          hintText: '123456789, -100987654321',
                        ),
                        onChanged: (_) => _dirty = true,
                      );
                      if (narrow) {
                        return Column(children: [tokenField, const SizedBox(height: 8), chatField]);
                      }
                      return Row(
                        children: [
                          Expanded(child: tokenField),
                          const SizedBox(width: 8),
                          Expanded(child: chatField),
                        ],
                      );
                    },
                  ),
                  if (cfg.telegram.botTokenConfigured)
                    CheckboxListTile(
                      dense: true,
                      contentPadding: EdgeInsets.zero,
                      controlAffinity: ListTileControlAffinity.leading,
                      title: Text('Xóa Bot Token đã lưu', style: TextStyle(fontSize: 12, color: p.muted)),
                      value: _clearTelegramToken,
                      onChanged: (v) => setState(() {
                        _clearTelegramToken = v ?? false;
                        _dirty = true;
                      }),
                    ),
                ],
              ),
            ),
            const SizedBox(height: 10),

            // Channel 2b: Email SMTP/TLS
            _channelPanel(
              p,
              title: 'Lớp 2b · Email SMTP / TLS (Thuần Java Socket :587 STARTTLS / :465 TLS)',
              icon: Icons.email_outlined,
              accent: AegisColors.warning,
              enabled: _smtpEnabled,
              switchKey: const ValueKey('offsite_smtp_switch'),
              onToggle: (v) => setState(() {
                _smtpEnabled = v;
                _dirty = true;
              }),
              badgeText: cfg.smtp.passwordConfigured ? 'Mật khẩu SMTP: Đã lưu' : 'Chưa có mật khẩu',
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  LayoutBuilder(
                    builder: (_, c) {
                      final narrow = c.maxWidth < 540;
                      final hostField = TextField(
                        controller: _smtpHostCtrl,
                        decoration: const InputDecoration(
                          isDense: true,
                          labelText: 'SMTP Host',
                          hintText: 'smtp.gmail.com',
                        ),
                        onChanged: (_) => _dirty = true,
                      );
                      final portField = TextField(
                        controller: _smtpPortCtrl,
                        keyboardType: TextInputType.number,
                        decoration: const InputDecoration(isDense: true, labelText: 'Port'),
                        onChanged: (_) => _dirty = true,
                      );
                      final userField = TextField(
                        controller: _smtpUserCtrl,
                        decoration: const InputDecoration(
                          isDense: true,
                          labelText: 'Username',
                          hintText: 'aegis@company.com',
                        ),
                        onChanged: (_) => _dirty = true,
                      );
                      final passField = TextField(
                        controller: _smtpPassCtrl,
                        obscureText: _obscureSmtpPass,
                        decoration: InputDecoration(
                          isDense: true,
                          labelText: cfg.smtp.passwordConfigured
                              ? 'App Password mới (trống = giữ nguyên)'
                              : 'App Password / SMTP Password',
                          suffixIcon: IconButton(
                            icon: Icon(
                              _obscureSmtpPass
                                  ? Icons.visibility_outlined
                                  : Icons.visibility_off_outlined,
                              size: 18,
                            ),
                            onPressed: () => setState(() => _obscureSmtpPass = !_obscureSmtpPass),
                          ),
                        ),
                        onChanged: (_) => _dirty = true,
                      );
                      final fromField = TextField(
                        controller: _smtpFromCtrl,
                        decoration: const InputDecoration(
                          isDense: true,
                          labelText: 'Email gửi (From)',
                          hintText: 'aegis-alert@company.com',
                        ),
                        onChanged: (_) => _dirty = true,
                      );
                      final recipField = TextField(
                        controller: _smtpRecipientsCtrl,
                        decoration: const InputDecoration(
                          isDense: true,
                          labelText: 'Người nhận (cách nhau dấu phẩy)',
                          hintText: 'boss@company.com, admin@company.com',
                        ),
                        onChanged: (_) => _dirty = true,
                      );

                      if (narrow) {
                        return Column(
                          children: [
                            Row(
                              children: [
                                Expanded(child: hostField),
                                const SizedBox(width: 8),
                                SizedBox(width: 86, child: portField),
                              ],
                            ),
                            const SizedBox(height: 8),
                            userField,
                            const SizedBox(height: 8),
                            passField,
                            const SizedBox(height: 8),
                            fromField,
                            const SizedBox(height: 8),
                            recipField,
                          ],
                        );
                      }
                      return Column(
                        children: [
                          Row(
                            children: [
                              Expanded(flex: 3, child: hostField),
                              const SizedBox(width: 8),
                              SizedBox(width: 90, child: portField),
                              const SizedBox(width: 8),
                              Expanded(flex: 3, child: userField),
                              const SizedBox(width: 8),
                              Expanded(flex: 3, child: passField),
                            ],
                          ),
                          const SizedBox(height: 8),
                          Row(
                            children: [
                              Expanded(flex: 2, child: fromField),
                              const SizedBox(width: 8),
                              Expanded(flex: 3, child: recipField),
                            ],
                          ),
                        ],
                      );
                    },
                  ),
                  const SizedBox(height: 4),
                  Wrap(
                    spacing: 12,
                    crossAxisAlignment: WrapCrossAlignment.center,
                    children: [
                      FilterChip(
                        label: const Text('Dùng STARTTLS (:587)', style: TextStyle(fontSize: 12)),
                        selected: _smtpStartTls,
                        visualDensity: VisualDensity.compact,
                        onSelected: (v) => setState(() {
                          _smtpStartTls = v;
                          _dirty = true;
                        }),
                      ),
                      if (cfg.smtp.passwordConfigured)
                        FilterChip(
                          label: const Text('Xóa mật khẩu SMTP', style: TextStyle(fontSize: 12)),
                          selected: _clearSmtpPass,
                          visualDensity: VisualDensity.compact,
                          onSelected: (v) => setState(() {
                            _clearSmtpPass = v;
                            _dirty = true;
                          }),
                        ),
                    ],
                  ),
                ],
              ),
            ),
            const SizedBox(height: 10),

            // Channel 2c: Generic Webhook
            _channelPanel(
              p,
              title: 'Lớp 2c · Generic Webhook (HTTPS POST + chữ ký X-AEGIS-Signature HMAC-SHA256)',
              icon: Icons.webhook_outlined,
              accent: AegisColors.ok,
              enabled: _webhookEnabled,
              switchKey: const ValueKey('offsite_webhook_switch'),
              onToggle: (v) => setState(() {
                _webhookEnabled = v;
                _dirty = true;
              }),
              badgeText: cfg.webhook.secretConfigured ? 'Secret HMAC: Đã lưu' : 'Không ký HMAC',
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  LayoutBuilder(
                    builder: (_, c) {
                      final narrow = c.maxWidth < 540;
                      final urlField = TextField(
                        controller: _webhookUrlCtrl,
                        decoration: const InputDecoration(
                          isDense: true,
                          labelText: 'Webhook URL (HTTPS)',
                          hintText: 'https://hooks.slack.com/services/...',
                        ),
                        onChanged: (_) => _dirty = true,
                      );
                      final secField = TextField(
                        controller: _webhookSecretCtrl,
                        obscureText: _obscureWebhookSecret,
                        decoration: InputDecoration(
                          isDense: true,
                          labelText: cfg.webhook.secretConfigured
                              ? 'HMAC Secret mới (trống = giữ nguyên)'
                              : 'HMAC Secret (tùy chọn)',
                          suffixIcon: IconButton(
                            icon: Icon(
                              _obscureWebhookSecret
                                  ? Icons.visibility_outlined
                                  : Icons.visibility_off_outlined,
                              size: 18,
                            ),
                            onPressed: () =>
                                setState(() => _obscureWebhookSecret = !_obscureWebhookSecret),
                          ),
                        ),
                        onChanged: (_) => _dirty = true,
                      );
                      if (narrow) {
                        return Column(children: [urlField, const SizedBox(height: 8), secField]);
                      }
                      return Row(
                        children: [
                          Expanded(flex: 3, child: urlField),
                          const SizedBox(width: 8),
                          Expanded(flex: 2, child: secField),
                        ],
                      );
                    },
                  ),
                  if (cfg.webhook.secretConfigured)
                    CheckboxListTile(
                      dense: true,
                      contentPadding: EdgeInsets.zero,
                      controlAffinity: ListTileControlAffinity.leading,
                      title: Text('Xóa HMAC Secret đã lưu', style: TextStyle(fontSize: 12, color: p.muted)),
                      value: _clearWebhookSecret,
                      onChanged: (v) => setState(() {
                        _clearWebhookSecret = v ?? false;
                        _dirty = true;
                      }),
                    ),
                ],
              ),
            ),
            const SizedBox(height: 14),

            // Save & Live Test bar
            Wrap(
              spacing: 10,
              runSpacing: 8,
              crossAxisAlignment: WrapCrossAlignment.center,
              children: [
                FilledButton.icon(
                  key: const ValueKey('offsite_save_btn'),
                  onPressed: eng.offsiteLoading ? null : () => _save(),
                  icon: eng.offsiteLoading
                      ? const SizedBox(
                          width: 14,
                          height: 14,
                          child: CircularProgressIndicator(strokeWidth: 2, color: Colors.white),
                        )
                      : const Icon(Icons.save_outlined, size: 17),
                  label: const Text('Lưu cấu hình ngoài LAN'),
                ),
                SizedBox(
                  width: 155,
                  child: DropdownButtonFormField<String>(
                    isExpanded: true,
                    initialValue: _testChannel,
                    decoration: const InputDecoration(isDense: true, labelText: 'Kênh gửi thử'),
                    items: const [
                      DropdownMenuItem(value: 'ALL', child: Text('Tất cả kênh')),
                      DropdownMenuItem(value: 'RELAY', child: Text('Remote Relay')),
                      DropdownMenuItem(value: 'TELEGRAM', child: Text('Telegram')),
                      DropdownMenuItem(value: 'EMAIL', child: Text('Email SMTP')),
                      DropdownMenuItem(value: 'WEBHOOK', child: Text('Webhook')),
                    ],
                    onChanged: (v) => setState(() => _testChannel = v ?? 'ALL'),
                  ),
                ),
                FilledButton.tonalIcon(
                  key: const ValueKey('offsite_test_btn'),
                  onPressed: eng.offsiteTesting ? null : _runTest,
                  icon: eng.offsiteTesting
                      ? const SizedBox(
                          width: 14,
                          height: 14,
                          child: CircularProgressIndicator(strokeWidth: 2),
                        )
                      : const Icon(Icons.bolt_rounded, size: 17),
                  label: Text(eng.offsiteTesting ? 'Đang gửi thử...' : 'Gửi thử nghiệm (Test)'),
                ),
              ],
            ),

            // Live Test Results per channel
            if (testRes != null) ...[
              const SizedBox(height: 12),
              Container(
                width: double.infinity,
                padding: const EdgeInsets.all(10),
                decoration: BoxDecoration(
                  color: p.surfaceHigh,
                  borderRadius: BorderRadius.circular(10),
                  border: Border.all(color: p.border),
                ),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Row(
                      children: [
                        Text(
                          'Kết quả kiểm thử gần nhất:',
                          style: TextStyle(fontSize: 12.5, fontWeight: FontWeight.w700, color: p.text),
                        ),
                        const SizedBox(width: 8),
                        AegisStatusBadge(
                          label: testRes.overall,
                          color: testRes.overall == 'OK'
                              ? AegisColors.ok
                              : (testRes.overall == 'PARTIAL'
                                  ? AegisColors.warning
                                  : AegisColors.critical),
                          compact: true,
                        ),
                      ],
                    ),
                    if (testRes.results.isNotEmpty) ...[
                      const SizedBox(height: 8),
                      Wrap(
                        spacing: 8,
                        runSpacing: 6,
                        children: testRes.results.map((r) {
                          final c = r.isOk
                              ? AegisColors.ok
                              : (r.isFailed ? AegisColors.critical : p.muted);
                          return AegisStatusBadge(
                            label: '${r.channel}: ${r.status} (${r.latencyMs}ms)'
                                '${r.detail.isNotEmpty ? ' · ${r.detail}' : ''}',
                            color: c,
                            compact: true,
                          );
                        }).toList(),
                      ),
                    ] else if (testRes.errorMessage != null && testRes.errorMessage!.isNotEmpty) ...[
                      const SizedBox(height: 4),
                      Text(
                        testRes.errorMessage!,
                        style: TextStyle(fontSize: 12, color: p.semanticText(AegisColors.critical)),
                      ),
                    ],
                  ],
                ),
              ),
            ],

            // Recent Dispatch History
            if (eng.offsiteRecentDispatches.isNotEmpty) ...[
              const SizedBox(height: 12),
              Text(
                'Lịch sử gửi ngoài LAN gần nhất (${eng.offsiteRecentDispatches.length})',
                style: TextStyle(fontSize: 12.5, fontWeight: FontWeight.w700, color: p.textSecondary),
              ),
              const SizedBox(height: 6),
              Container(
                constraints: const BoxConstraints(maxHeight: 170),
                decoration: BoxDecoration(
                  color: p.surfaceHigh,
                  borderRadius: BorderRadius.circular(10),
                  border: Border.all(color: p.border),
                ),
                child: ListView.separated(
                  shrinkWrap: true,
                  itemCount: eng.offsiteRecentDispatches.length.clamp(0, 15),
                  separatorBuilder: (_, _) => Divider(height: 1, color: p.border),
                  itemBuilder: (_, i) {
                    final d = eng.offsiteRecentDispatches[i];
                    final outcome = (d['outcome'] ?? d['overall'] ?? 'OK').toString().toUpperCase();
                    final c = outcome == 'OK'
                        ? AegisColors.ok
                        : (outcome == 'PARTIAL' ? AegisColors.warning : AegisColors.critical);
                    final kind = (d['eventKind'] ?? d['kind'] ?? 'EVENT').toString();
                    final title = (d['title'] ?? d['summary'] ?? d['category'] ?? '').toString();
                    final lat = d['latencyMs'];
                    final latStr = lat != null ? ' · ${lat}ms' : '';
                    final ts = _fmtTs(d['at'] ?? d['ts'] ?? d['occurredAt']);
                    return Padding(
                      padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 7),
                      child: Row(
                        children: [
                          Text(
                            ts,
                            style: TextStyle(
                              fontSize: 11,
                              fontFamily: 'monospace',
                              color: p.muted,
                              fontFeatures: const [FontFeature.tabularFigures()],
                            ),
                          ),
                          const SizedBox(width: 8),
                          AegisStatusBadge(label: outcome, color: c, compact: true),
                          const SizedBox(width: 8),
                          Expanded(
                            child: Text(
                              '$kind${title.isNotEmpty ? ' · $title' : ''}$latStr',
                              maxLines: 1,
                              overflow: TextOverflow.ellipsis,
                              style: TextStyle(fontSize: 12, color: p.text),
                            ),
                          ),
                        ],
                      ),
                    );
                  },
                ),
              ),
            ],
          ],
        ),
      ),
    );
  }

  Widget _channelPanel(
    AegisPalette p, {
    required String title,
    required IconData icon,
    required Color accent,
    required bool enabled,
    required Key switchKey,
    required ValueChanged<bool> onToggle,
    required String badgeText,
    required Widget child,
  }) {
    return Container(
      padding: const EdgeInsets.all(12),
      decoration: BoxDecoration(
        color: enabled ? accent.withValues(alpha: p.isDark ? 0.08 : 0.04) : p.bg,
        borderRadius: BorderRadius.circular(11),
        border: Border.all(
          color: enabled ? accent.withValues(alpha: 0.45) : p.border,
        ),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Icon(icon, size: 17, color: p.semanticText(accent)),
              const SizedBox(width: 7),
              Expanded(
                child: Text(
                  title,
                  style: TextStyle(fontSize: 13, fontWeight: FontWeight.w700, color: p.text),
                ),
              ),
              AegisStatusBadge(
                label: badgeText,
                color: enabled ? accent : p.muted,
                compact: true,
              ),
              const SizedBox(width: 6),
              Switch(
                key: switchKey,
                value: enabled,
                onChanged: onToggle,
              ),
            ],
          ),
          const SizedBox(height: 8),
          child,
        ],
      ),
    );
  }
}
