import 'package:dio/dio.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../core/network/dio_provider.dart';
import '../domain/readiness_checkin.dart';

final readinessRepositoryProvider = Provider<ReadinessRepository>((ref) {
  return ReadinessRepository(ref.watch(dioProvider));
});

class ReadinessRepository {
  const ReadinessRepository(this._dio);
  final Dio _dio;

  Future<ReadinessCheckin?> getToday() async {
    final response = await _dio.get<Map<String, dynamic>>(
      '/api/v1/readiness-checkins/today',
    );
    final raw = response.data?['data'];
    if (raw is! Map<String, dynamic>) return null;
    return ReadinessCheckin.fromJson(raw);
  }

  Future<ReadinessCheckin> upsertToday(ReadinessDraft draft) async {
    final now = DateTime.now();
    final date =
        '${now.year.toString().padLeft(4, '0')}-'
        '${now.month.toString().padLeft(2, '0')}-'
        '${now.day.toString().padLeft(2, '0')}';
    final response = await _dio.put<Map<String, dynamic>>(
      '/api/v1/readiness-checkins/$date',
      data: draft.toJson(),
    );
    final wrapper = response.data?['data'] as Map<String, dynamic>? ?? const {};
    final raw = wrapper['checkin'] as Map<String, dynamic>? ?? const {};
    return ReadinessCheckin.fromJson(raw);
  }
}
