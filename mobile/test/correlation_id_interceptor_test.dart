import 'dart:math';

import 'package:dio/dio.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:viegym/core/network/correlation_id_interceptor.dart';

void main() {
  group('CorrelationIdInterceptor', () {
    test('adds a UUID v4 header to a request', () async {
      final dio = Dio()
        ..interceptors.add(CorrelationIdInterceptor(random: Random(7)));
      late RequestOptions captured;
      dio.httpClientAdapter = _CapturingAdapter(
        (options) => captured = options,
      );

      await dio.get<void>('https://example.test/resource');

      final value =
          captured.headers[CorrelationIdInterceptor.headerName] as String;
      expect(
        value,
        matches(
          RegExp(
            r'^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$',
          ),
        ),
      );
    });

    test('preserves a valid correlation id for retries', () async {
      const existing = '6f9619ff-8b86-4c29-a760-9b4b1fda7a31';
      final dio = Dio()
        ..interceptors.add(CorrelationIdInterceptor(random: Random(9)));
      late RequestOptions captured;
      dio.httpClientAdapter = _CapturingAdapter(
        (options) => captured = options,
      );

      await dio.get<void>(
        'https://example.test/resource',
        options: Options(
          headers: {CorrelationIdInterceptor.headerName: existing},
        ),
      );

      expect(captured.headers[CorrelationIdInterceptor.headerName], existing);
    });

    test('replaces an unsafe client supplied value', () async {
      final dio = Dio()
        ..interceptors.add(CorrelationIdInterceptor(random: Random(11)));
      late RequestOptions captured;
      dio.httpClientAdapter = _CapturingAdapter(
        (options) => captured = options,
      );

      await dio.get<void>(
        'https://example.test/resource',
        options: Options(
          headers: {CorrelationIdInterceptor.headerName: 'invalid\nheader'},
        ),
      );

      expect(
        captured.headers[CorrelationIdInterceptor.headerName],
        isNot('invalid\nheader'),
      );
    });
  });
}

class _CapturingAdapter implements HttpClientAdapter {
  _CapturingAdapter(this.capture);

  final void Function(RequestOptions options) capture;

  @override
  Future<ResponseBody> fetch(
    RequestOptions options,
    Stream<List<int>>? requestStream,
    Future<void>? cancelFuture,
  ) async {
    capture(options);
    return ResponseBody.fromString('', 204);
  }

  @override
  void close({bool force = false}) {}
}
