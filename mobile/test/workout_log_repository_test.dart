import 'dart:convert';
import 'dart:typed_data';

import 'package:dio/dio.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:viegym/features/profile/data/weight_log_repository.dart';

void main() {
  test(
    'workout log summaries retain exercises, muscles, and completed sets',
    () async {
      final dio = Dio()..httpClientAdapter = _WorkoutLogAdapter();
      final logs = await WeightLogRepository(dio).getWorkoutLogs();

      expect(logs, hasLength(1));
      expect(logs.single.workoutDate, DateTime(2026, 12, 21));
      expect(logs.single.exercises, hasLength(1));
      expect(logs.single.exercises.single.primaryMuscle, 'Cơ ngực');
      expect(logs.single.exercises.single.sets, hasLength(2));
      expect(logs.single.exercises.single.volumeKg, 980);
    },
  );
}

class _WorkoutLogAdapter implements HttpClientAdapter {
  @override
  Future<ResponseBody> fetch(
    RequestOptions options,
    Stream<Uint8List>? requestStream,
    Future<void>? cancelFuture,
  ) async {
    return ResponseBody.fromString(
      jsonEncode({
        'data': {
          'content': [
            {
              'id': 12,
              'title': 'Ngực hôm qua',
              'completedAt': '2026-12-22T12:00:00Z',
              'workoutDate': '2026-12-21',
              'durationSeconds': 1800,
              'totalVolumeKg': 980,
              'totalExercises': 1,
              'prCount': 0,
              'exercises': [
                {
                  'exerciseId': 101,
                  'exerciseName': 'Bench press',
                  'primaryMuscle': 'Cơ ngực',
                  'completed': true,
                  'sets': [
                    {
                      'setNumber': 1,
                      'weightKg': 50,
                      'reps': 10,
                      'completed': true,
                    },
                    {
                      'setNumber': 2,
                      'weightKg': 60,
                      'reps': 8,
                      'completed': true,
                    },
                    {
                      'setNumber': 3,
                      'weightKg': 60,
                      'reps': 8,
                      'completed': false,
                    },
                  ],
                },
              ],
            },
          ],
        },
      }),
      200,
      headers: {
        Headers.contentTypeHeader: [Headers.jsonContentType],
      },
    );
  }

  @override
  void close({bool force = false}) {}
}
