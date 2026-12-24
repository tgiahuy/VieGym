import 'package:dio/dio.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../core/network/dio_provider.dart';
import '../../readiness/domain/readiness_checkin.dart';

final workoutFeedbackRepositoryProvider = Provider<WorkoutFeedbackRepository>((
  ref,
) {
  return WorkoutFeedbackRepository(ref.watch(dioProvider));
});

enum WorkoutDifficulty {
  tooEasy('TOO_EASY'),
  appropriate('APPROPRIATE'),
  tooHard('TOO_HARD');

  const WorkoutDifficulty(this.apiValue);
  final String apiValue;
}

class WorkoutFeedbackDraft {
  const WorkoutFeedbackDraft({
    required this.sessionRpe,
    required this.difficulty,
    required this.painDuringWorkout,
    required this.painAreas,
  });

  final int sessionRpe;
  final WorkoutDifficulty difficulty;
  final int painDuringWorkout;
  final Set<PainArea> painAreas;

  Map<String, dynamic> toJson() => {
    'sessionRpe': sessionRpe,
    'difficultyFeedback': difficulty.apiValue,
    'painDuringWorkout': painDuringWorkout,
    'painAreas': painAreas.map((area) => area.apiValue).toList(),
  };
}

class WorkoutFeedbackRepository {
  const WorkoutFeedbackRepository(this._dio);
  final Dio _dio;

  Future<void> save(int workoutLogId, WorkoutFeedbackDraft draft) async {
    await _dio.put<void>(
      '/api/v1/workout-logs/$workoutLogId/feedback',
      data: draft.toJson(),
    );
  }
}
