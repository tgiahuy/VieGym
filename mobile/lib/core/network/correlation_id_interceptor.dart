import 'dart:math';

import 'package:dio/dio.dart';

/// Adds a safe request correlation ID and preserves it when Dio retries a request.
class CorrelationIdInterceptor extends Interceptor {
  CorrelationIdInterceptor({Random? random})
    : _random = random ?? Random.secure();

  static const headerName = 'X-Correlation-Id';
  final Random _random;

  @override
  void onRequest(RequestOptions options, RequestInterceptorHandler handler) {
    final existing = options.headers[headerName]?.toString();
    if (existing == null || !_uuidPattern.hasMatch(existing)) {
      options.headers[headerName] = _uuidV4();
    }
    handler.next(options);
  }

  String _uuidV4() {
    final bytes = List<int>.generate(16, (_) => _random.nextInt(256));
    bytes[6] = (bytes[6] & 0x0f) | 0x40;
    bytes[8] = (bytes[8] & 0x3f) | 0x80;
    final hex = bytes
        .map((value) => value.toRadixString(16).padLeft(2, '0'))
        .join();
    return '${hex.substring(0, 8)}-${hex.substring(8, 12)}-'
        '${hex.substring(12, 16)}-${hex.substring(16, 20)}-${hex.substring(20)}';
  }

  static final _uuidPattern = RegExp(
    r'^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[1-5][0-9a-fA-F]{3}-[89abAB][0-9a-fA-F]{3}-[0-9a-fA-F]{12}$',
  );
}
