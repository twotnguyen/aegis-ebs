/// Priority tiers defined by EBSP/2.0 (`aegis.protocol.Priority`).
enum AlertPriority {
  critical('CRITICAL', 4),
  emergency('EMERGENCY', 3),
  warning('WARNING', 2),
  info('INFO', 1);

  const AlertPriority(this.wire, this.rank);
  final String wire;
  final int rank;

  static AlertPriority parse(String? raw) {
    switch ((raw ?? '').trim().toUpperCase()) {
      case 'CRITICAL':
        return AlertPriority.critical;
      case 'EMERGENCY':
        return AlertPriority.emergency;
      case 'WARNING':
        return AlertPriority.warning;
      default:
        return AlertPriority.info;
    }
  }
}

/// 4-tier visual presentation mode agreed for Desktop & Mobile clients.
enum AlertPresentationMode {
  /// Full-screen locked red overlay + looping siren + Mute 30s until ACK_USER or ALL_CLEAR/CANCEL.
  fullscreenCritical,
  /// Center always-on-top orange-red modal + repeating alert tone + ACK_USER.
  centerEmergency,
  /// Floating amber corner card with ACK_USER button + gentle chime.
  cornerWarning,
  /// Compact corner notification / OS toast (green banner for ALL_CLEAR).
  cornerInfo,
}

class AlertItem {
  const AlertItem({
    required this.alertId,
    required this.revision,
    required this.deliveryId,
    required this.messageId,
    required this.priority,
    required this.category,
    required this.title,
    required this.instruction,
    required this.simulation,
    required this.receivedAt,
    this.sentAt,
    this.expiresAt,
    this.cancelled = false,
    this.cancelReason,
    this.ackReceivedSentAt,
    this.ackUserAt,
    this.ackUserSentAt,
    this.ackUserBy,
  });

  final String alertId;
  final int revision;
  final String deliveryId;
  final String messageId;
  final AlertPriority priority;
  final String category;
  final String title;
  final String instruction;
  final bool simulation;
  final String receivedAt;
  final String? sentAt;
  final String? expiresAt;
  final bool cancelled;
  final String? cancelReason;
  final String? ackReceivedSentAt;
  final String? ackUserAt;
  final String? ackUserSentAt;
  final String? ackUserBy;

  bool get isAllClear => category.toUpperCase() == 'ALL_CLEAR';
  bool get isUserAcked => ackUserAt != null && ackUserAt!.isNotEmpty;
  bool get isExpired {
    if (expiresAt == null || expiresAt!.isEmpty) return false;
    final exp = DateTime.tryParse(expiresAt!);
    return exp != null && DateTime.now().toUtc().isAfter(exp.toUtc());
  }

  bool get isActive => !cancelled && !isExpired;

  AlertPresentationMode get presentationMode {
    if (isAllClear) return AlertPresentationMode.cornerInfo;
    switch (priority) {
      case AlertPriority.critical:
        return AlertPresentationMode.fullscreenCritical;
      case AlertPriority.emergency:
        return AlertPresentationMode.centerEmergency;
      case AlertPriority.warning:
        return AlertPresentationMode.cornerWarning;
      case AlertPriority.info:
        return AlertPresentationMode.cornerInfo;
    }
  }

  AlertItem copyWith({
    int? revision,
    String? deliveryId,
    String? messageId,
    AlertPriority? priority,
    String? category,
    String? title,
    String? instruction,
    bool? simulation,
    String? receivedAt,
    String? sentAt,
    String? expiresAt,
    bool? cancelled,
    String? cancelReason,
    String? ackReceivedSentAt,
    String? ackUserAt,
    String? ackUserSentAt,
    String? ackUserBy,
  }) {
    return AlertItem(
      alertId: alertId,
      revision: revision ?? this.revision,
      deliveryId: deliveryId ?? this.deliveryId,
      messageId: messageId ?? this.messageId,
      priority: priority ?? this.priority,
      category: category ?? this.category,
      title: title ?? this.title,
      instruction: instruction ?? this.instruction,
      simulation: simulation ?? this.simulation,
      receivedAt: receivedAt ?? this.receivedAt,
      sentAt: sentAt ?? this.sentAt,
      expiresAt: expiresAt ?? this.expiresAt,
      cancelled: cancelled ?? this.cancelled,
      cancelReason: cancelReason ?? this.cancelReason,
      ackReceivedSentAt: ackReceivedSentAt ?? this.ackReceivedSentAt,
      ackUserAt: ackUserAt ?? this.ackUserAt,
      ackUserSentAt: ackUserSentAt ?? this.ackUserSentAt,
      ackUserBy: ackUserBy ?? this.ackUserBy,
    );
  }

  factory AlertItem.fromPushPayload(
    Map<String, dynamic> p, {
    required String messageId,
    required String sentAt,
    required String receivedAt,
  }) {
    final alertId = (p['alertId'] ?? '').toString().trim();
    if (alertId.isEmpty) {
      throw const FormatException('Missing alertId in ALERT_PUSH/SYNC');
    }
    final revRaw = p['revision'];
    final rev = revRaw is num ? revRaw.toInt() : int.tryParse('$revRaw') ?? 1;
    final deliveryId = (p['deliveryId'] ?? messageId).toString();
    return AlertItem(
      alertId: alertId,
      revision: rev < 1 ? 1 : rev,
      deliveryId: deliveryId,
      messageId: messageId,
      priority: AlertPriority.parse(p['priority']?.toString()),
      category: (p['category'] ?? 'GENERAL').toString(),
      title: (p['title'] ?? 'Thông báo khẩn cấp').toString(),
      instruction: (p['instruction'] ?? p['body'] ?? '').toString(),
      simulation: p['simulation'] is bool ? p['simulation'] as bool : true,
      receivedAt: receivedAt,
      sentAt: (p['sentAt'] ?? sentAt).toString(),
      expiresAt: p['expiresAt']?.toString(),
    );
  }

  Map<String, Object?> toDbRow() => {
        'alert_id': alertId,
        'revision': revision,
        'delivery_id': deliveryId,
        'message_id': messageId,
        'priority': priority.wire,
        'category': category,
        'title': title,
        'instruction': instruction,
        'simulation': simulation ? 1 : 0,
        'received_at': receivedAt,
        'sent_at': sentAt,
        'expires_at': expiresAt,
        'cancelled': cancelled ? 1 : 0,
        'cancel_reason': cancelReason,
        'ack_received_sent_at': ackReceivedSentAt,
        'ack_user_at': ackUserAt,
        'ack_user_sent_at': ackUserSentAt,
        'ack_user_by': ackUserBy,
      };

  factory AlertItem.fromDbRow(Map<String, Object?> row) {
    return AlertItem(
      alertId: (row['alert_id'] ?? '').toString(),
      revision: (row['revision'] as num?)?.toInt() ?? 1,
      deliveryId: (row['delivery_id'] ?? '').toString(),
      messageId: (row['message_id'] ?? '').toString(),
      priority: AlertPriority.parse(row['priority']?.toString()),
      category: (row['category'] ?? 'GENERAL').toString(),
      title: (row['title'] ?? '').toString(),
      instruction: (row['instruction'] ?? '').toString(),
      simulation: ((row['simulation'] as num?)?.toInt() ?? 1) == 1,
      receivedAt: (row['received_at'] ?? '').toString(),
      sentAt: row['sent_at']?.toString(),
      expiresAt: row['expires_at']?.toString(),
      cancelled: ((row['cancelled'] as num?)?.toInt() ?? 0) == 1,
      cancelReason: row['cancel_reason']?.toString(),
      ackReceivedSentAt: row['ack_received_sent_at']?.toString(),
      ackUserAt: row['ack_user_at']?.toString(),
      ackUserSentAt: row['ack_user_sent_at']?.toString(),
      ackUserBy: row['ack_user_by']?.toString(),
    );
  }
}
