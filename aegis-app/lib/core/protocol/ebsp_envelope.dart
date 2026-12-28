import 'dart:convert';
import 'dart:typed_data';

/// EBSP/2.0 wire constants matching `aegis.protocol.Protocol` and `FrameCodecImpl`.
class EbspProtocol {
  static const int version = 2;
  static const int maxFrameBytes = 65536;
  static const int prefixBytes = 4;
}

class EbspFrameException implements Exception {
  const EbspFrameException(this.message);
  final String message;
  @override
  String toString() => 'EbspFrameException: $message';
}

class EbspEnvelope {
  const EbspEnvelope({
    required this.version,
    required this.type,
    required this.messageId,
    required this.sentAt,
    required this.payload,
    this.correlationId,
  });

  final int version;
  final String type;
  final String messageId;
  final String? correlationId;
  final String sentAt;
  final Map<String, dynamic> payload;

  Map<String, dynamic> toJson() {
    final map = <String, dynamic>{
      'version': version,
      'type': type,
      'messageId': messageId,
      'sentAt': sentAt,
      'payload': payload,
    };
    if (correlationId != null && correlationId!.isNotEmpty) {
      map['correlationId'] = correlationId;
    }
    return map;
  }

  factory EbspEnvelope.fromJson(Map<String, dynamic> json) {
    final ver = json['version'];
    if (ver is! int || ver != EbspProtocol.version) {
      throw EbspFrameException('Unsupported EBSP version: $ver');
    }
    final type = json['type'];
    if (type is! String || type.trim().isEmpty) {
      throw const EbspFrameException('Missing message type');
    }
    final messageId = json['messageId'];
    if (messageId is! String || messageId.trim().isEmpty) {
      throw const EbspFrameException('Missing messageId');
    }
    final sentAt = json['sentAt'];
    if (sentAt is! String || sentAt.trim().isEmpty) {
      throw const EbspFrameException('Missing sentAt');
    }
    final rawPayload = json['payload'];
    if (rawPayload is! Map<String, dynamic>) {
      throw const EbspFrameException('Payload must be a JSON object');
    }
    return EbspEnvelope(
      version: ver,
      type: type,
      messageId: messageId,
      correlationId: json['correlationId']?.toString(),
      sentAt: sentAt,
      payload: rawPayload,
    );
  }
}

/// Binary length-prefixed UTF-8 JSON codec (`uint32 BE length L` + `L` bytes UTF-8 JSON).
/// Rejects frames `L < 1` or `L > 65536` BEFORE allocating payload buffers.
class EbspFrameCodec {
  static Uint8List encode(EbspEnvelope envelope) {
    if (envelope.version != EbspProtocol.version) {
      throw EbspFrameException('Invalid version: ${envelope.version}');
    }
    final body = utf8.encode(jsonEncode(envelope.toJson()));
    if (body.isEmpty || body.length > EbspProtocol.maxFrameBytes) {
      throw EbspFrameException('Frame size ${body.length} out of bounds (1..${EbspProtocol.maxFrameBytes})');
    }
    final out = Uint8List(EbspProtocol.prefixBytes + body.length);
    final header = ByteData.sublistView(out, 0, EbspProtocol.prefixBytes);
    header.setUint32(0, body.length, Endian.big);
    out.setRange(EbspProtocol.prefixBytes, out.length, body);
    return out;
  }

  static EbspEnvelope decodeBody(Uint8List bodyBytes) {
    if (bodyBytes.isEmpty || bodyBytes.length > EbspProtocol.maxFrameBytes) {
      throw EbspFrameException('Invalid body length: ${bodyBytes.length}');
    }
    final String text;
    try {
      text = utf8.decode(bodyBytes, allowMalformed: false);
    } on FormatException catch (e) {
      throw EbspFrameException('Invalid UTF-8 frame: ${e.message}');
    }
    final dynamic parsed;
    try {
      parsed = jsonDecode(text);
    } on FormatException catch (e) {
      throw EbspFrameException('Invalid JSON frame: ${e.message}');
    }
    if (parsed is! Map<String, dynamic>) {
      throw const EbspFrameException('EBSP frame root must be a JSON object');
    }
    return EbspEnvelope.fromJson(parsed);
  }
}

/// Incremental stream decoder handling TCP fragmentation (1-byte chunks) & coalesced frames.
class EbspStreamDecoder {
  final BytesBuilder _buffer = BytesBuilder(copy: false);

  List<EbspEnvelope> addChunk(Uint8List chunk) {
    if (chunk.isNotEmpty) {
      _buffer.add(chunk);
    }
    final frames = <EbspEnvelope>[];
    var bytes = _buffer.toBytes();
    var offset = 0;

    while (bytes.length - offset >= EbspProtocol.prefixBytes) {
      final header = ByteData.sublistView(bytes, offset, offset + EbspProtocol.prefixBytes);
      final length = header.getUint32(0, Endian.big);
      if (length < 1 || length > EbspProtocol.maxFrameBytes) {
        _buffer.clear();
        throw EbspFrameException('Oversized or zero frame length rejected before allocation: $length');
      }
      final frameEnd = offset + EbspProtocol.prefixBytes + length;
      if (bytes.length < frameEnd) {
        break; // wait for more TCP bytes
      }
      final body = Uint8List.sublistView(bytes, offset + EbspProtocol.prefixBytes, frameEnd);
      frames.add(EbspFrameCodec.decodeBody(body));
      offset = frameEnd;
    }

    if (offset > 0) {
      _buffer.clear();
      if (offset < bytes.length) {
        _buffer.add(Uint8List.sublistView(bytes, offset));
      }
    }
    return frames;
  }

  void clear() => _buffer.clear();
}
