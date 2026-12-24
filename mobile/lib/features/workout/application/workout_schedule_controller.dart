import 'dart:async';

import 'package:flutter_riverpod/flutter_riverpod.dart';
import '../../auth/application/auth_controller.dart';
import '../../profile/data/weight_log_repository.dart';
import '../data/exercise_catalog.dart';
import '../data/workout_schedule_planning_repository.dart';
import '../domain/workout_models.dart';
import 'workout_session_controller.dart';

String _formatDate(DateTime d) {
  final year = d.year;
  final month = d.month.toString().padLeft(2, '0');
  final day = d.day.toString().padLeft(2, '0');
  return '$year-$month-$day';
}

class WorkoutScheduleState {
  const WorkoutScheduleState({
    required this.selectedDate,
    required this.schedules,
    required this.history,
  });

  final String selectedDate;
  final List<WorkoutScheduleItem> schedules;
  final List<WorkoutHistoryItem> history;

  List<WorkoutScheduleItem> get selectedDaySchedules =>
      schedules.where((s) => s.date == selectedDate).toList();

  bool get hasTodayWorkout {
    final todayStr = _formatDate(DateTime.now());
    return schedules.any(
      (s) => s.date == todayStr && s.status != ScheduleStatus.rest,
    );
  }

  WorkoutScheduleItem? get todayWorkout {
    final todayStr = _formatDate(DateTime.now());
    final todayItems = schedules.where(
      (s) => s.date == todayStr && s.status != ScheduleStatus.rest,
    );
    return todayItems
            .where((s) => s.status == ScheduleStatus.planned)
            .lastOrNull ??
        todayItems.lastOrNull;
  }

  bool get isTodayWorkoutCompleted {
    final todayStr = _formatDate(DateTime.now());
    final todayItems = schedules
        .where((s) => s.date == todayStr && s.status != ScheduleStatus.rest)
        .toList();
    if (todayItems.any((s) => s.status == ScheduleStatus.planned)) {
      return false;
    }
    if (todayItems.any((s) => s.status == ScheduleStatus.completed)) {
      return true;
    }
    return history.any((h) => h.date == todayStr);
  }

  WorkoutScheduleState copyWith({
    String? selectedDate,
    List<WorkoutScheduleItem>? schedules,
    List<WorkoutHistoryItem>? history,
  }) {
    return WorkoutScheduleState(
      selectedDate: selectedDate ?? this.selectedDate,
      schedules: schedules ?? this.schedules,
      history: history ?? this.history,
    );
  }
}

class WorkoutScheduleController extends Notifier<WorkoutScheduleState> {
  int? lastFinishedWorkoutLogId;
  Timer? _exerciseSyncDebounce;

  @override
  WorkoutScheduleState build() {
    ref.onDispose(() => _exerciseSyncDebounce?.cancel());
    final now = DateTime.now();
    final todayStr = _formatDate(now);

    final defaultSchedules = [
      WorkoutScheduleItem(
        id: 'sch_1',
        date: todayStr,
        time: '17:30',
        title: 'Pull Focus — Lưng & Tay trước',
        targetMuscles: 'Lưng • Xô • Tay trước',
        durationMinutes: 45,
        status: ScheduleStatus.planned,
        plannedExercises: const [
          PlannedExercisePreview(name: 'Lat Pulldown', setsReps: '4x10'),
          PlannedExercisePreview(name: 'Seated Cable Row', setsReps: '3x12'),
          PlannedExercisePreview(name: 'Face Pull', setsReps: '3x15'),
          PlannedExercisePreview(name: 'Bicep Barbell Curl', setsReps: '3x10'),
        ],
      ),
      WorkoutScheduleItem(
        id: 'sch_2',
        date: _formatDate(now.add(const Duration(days: 1))),
        time: '18:00',
        title: 'Lower Body & Core (Đùi, Mông, Bụng)',
        targetMuscles: 'Đùi trước • Mông • Bụng',
        durationMinutes: 50,
        status: ScheduleStatus.planned,
        plannedExercises: const [
          PlannedExercisePreview(name: 'Barbell Back Squat', setsReps: '4x8'),
          PlannedExercisePreview(name: 'Romanian Deadlift', setsReps: '3x10'),
          PlannedExercisePreview(
            name: 'Bulgarian Split Squat',
            setsReps: '3x12',
          ),
          PlannedExercisePreview(name: 'Hanging Leg Raise', setsReps: '3x15'),
        ],
      ),
      WorkoutScheduleItem(
        id: 'sch_3',
        date: _formatDate(now.add(const Duration(days: 2))),
        time: '17:30',
        title: 'Nghỉ ngơi phục hồi chủ động (Active Recovery)',
        targetMuscles: 'Toàn thân',
        durationMinutes: 30,
        status: ScheduleStatus.rest,
        plannedExercises: const [
          PlannedExercisePreview(
            name: 'Đi bộ nhẹ nhàng trên máy',
            setsReps: '20p',
          ),
          PlannedExercisePreview(
            name: 'Giãn cơ toàn thân & Foam Roll',
            setsReps: '10p',
          ),
        ],
      ),
      WorkoutScheduleItem(
        id: 'sch_4',
        date: _formatDate(now.add(const Duration(days: 3))),
        time: '18:00',
        title: 'Push Focus — Ngực, Vai & Tay sau',
        targetMuscles: 'Ngực • Vai • Tay sau',
        durationMinutes: 45,
        status: ScheduleStatus.planned,
        plannedExercises: const [
          PlannedExercisePreview(name: 'Barbell Bench Press', setsReps: '4x10'),
          PlannedExercisePreview(
            name: 'Incline Dumbbell Press',
            setsReps: '3x12',
          ),
          PlannedExercisePreview(
            name: 'Standing Dumbbell Lateral Raise',
            setsReps: '3x15',
          ),
          PlannedExercisePreview(
            name: 'Tricep Rope Pushdown',
            setsReps: '3x12',
          ),
        ],
      ),
    ];

    final currentYear = now.year;
    final currentMonth = now.month.toString().padLeft(2, '0');

    final defaultHistory = [
      WorkoutHistoryItem(
        id: 'hist_1',
        date: '$currentYear-$currentMonth-19',
        workoutName: 'Upper Body A — Ngực & Tay sau',
        durationMinutes: 52,
        totalVolumeKg: 4420,
        completedSetsCount: 14,
        prCount: 1,
        targetMuscles: const ['Ngực', 'Vai', 'Tay sau'],
        exercises: const [
          HistoryExerciseLog(
            exerciseId: 'ex_bench_press',
            exerciseName: 'Barbell Bench Press',
            primaryMuscle: 'Ngực',
            secondaryMuscles: ['Vai trước', 'Tay sau'],
            sets: [
              HistorySetLog(setNumber: 1, weightKg: 60, reps: 10),
              HistorySetLog(setNumber: 2, weightKg: 65, reps: 10, isPr: true),
              HistorySetLog(setNumber: 3, weightKg: 65, reps: 8),
              HistorySetLog(setNumber: 4, weightKg: 60, reps: 10),
            ],
          ),
          HistoryExerciseLog(
            exerciseId: 'ex_incline_db_press',
            exerciseName: 'Incline Dumbbell Press',
            primaryMuscle: 'Ngực',
            secondaryMuscles: ['Vai trước', 'Tay sau'],
            sets: [
              HistorySetLog(setNumber: 1, weightKg: 22, reps: 10),
              HistorySetLog(setNumber: 2, weightKg: 24, reps: 10),
              HistorySetLog(setNumber: 3, weightKg: 24, reps: 8),
            ],
          ),
          HistoryExerciseLog(
            exerciseId: 'ex_tricep_pushdown',
            exerciseName: 'Tricep Rope Pushdown',
            primaryMuscle: 'Tay sau',
            sets: [
              HistorySetLog(setNumber: 1, weightKg: 25, reps: 12),
              HistorySetLog(setNumber: 2, weightKg: 30, reps: 12),
              HistorySetLog(setNumber: 3, weightKg: 30, reps: 10),
              HistorySetLog(setNumber: 4, weightKg: 25, reps: 12),
            ],
          ),
          HistoryExerciseLog(
            exerciseId: 'ex_lat_raise',
            exerciseName: 'Standing Dumbbell Lateral Raise',
            primaryMuscle: 'Vai',
            sets: [
              HistorySetLog(setNumber: 1, weightKg: 10, reps: 15),
              HistorySetLog(setNumber: 2, weightKg: 10, reps: 15),
              HistorySetLog(setNumber: 3, weightKg: 12, reps: 12),
            ],
          ),
        ],
      ),
      WorkoutHistoryItem(
        id: 'hist_2',
        date: '$currentYear-$currentMonth-22',
        workoutName: 'Leg Day Power — Đùi & Mông',
        durationMinutes: 58,
        totalVolumeKg: 5120,
        completedSetsCount: 16,
        prCount: 2,
        targetMuscles: const ['Đùi trước', 'Mông', 'Bắp chân'],
        exercises: const [
          HistoryExerciseLog(
            exerciseId: 'ex_squat',
            exerciseName: 'Barbell Squat',
            primaryMuscle: 'Đùi trước',
            secondaryMuscles: ['Mông', 'Đùi sau'],
            sets: [
              HistorySetLog(setNumber: 1, weightKg: 80, reps: 8),
              HistorySetLog(setNumber: 2, weightKg: 90, reps: 8),
              HistorySetLog(setNumber: 3, weightKg: 100, reps: 6, isPr: true),
              HistorySetLog(setNumber: 4, weightKg: 90, reps: 8),
            ],
          ),
          HistoryExerciseLog(
            exerciseId: 'ex_rdl',
            exerciseName: 'Romanian Deadlift',
            primaryMuscle: 'Đùi sau',
            secondaryMuscles: ['Mông', 'Lưng dưới'],
            sets: [
              HistorySetLog(setNumber: 1, weightKg: 70, reps: 10),
              HistorySetLog(setNumber: 2, weightKg: 80, reps: 10),
              HistorySetLog(setNumber: 3, weightKg: 80, reps: 8, isPr: true),
              HistorySetLog(setNumber: 4, weightKg: 70, reps: 10),
            ],
          ),
          HistoryExerciseLog(
            exerciseId: 'ex_leg_ext',
            exerciseName: 'Leg Extension Machine',
            primaryMuscle: 'Đùi trước',
            sets: [
              HistorySetLog(setNumber: 1, weightKg: 45, reps: 12),
              HistorySetLog(setNumber: 2, weightKg: 50, reps: 12),
              HistorySetLog(setNumber: 3, weightKg: 55, reps: 10),
              HistorySetLog(setNumber: 4, weightKg: 50, reps: 12),
            ],
          ),
          HistoryExerciseLog(
            exerciseId: 'ex_calf_raise',
            exerciseName: 'Standing Calf Raise',
            primaryMuscle: 'Bắp chân',
            sets: [
              HistorySetLog(setNumber: 1, weightKg: 60, reps: 15),
              HistorySetLog(setNumber: 2, weightKg: 60, reps: 15),
              HistorySetLog(setNumber: 3, weightKg: 60, reps: 15),
              HistorySetLog(setNumber: 4, weightKg: 60, reps: 15),
            ],
          ),
        ],
      ),
      WorkoutHistoryItem(
        id: 'hist_3',
        date: '$currentYear-$currentMonth-24',
        workoutName: 'Pull Focus — Lưng Xô & Tay trước',
        durationMinutes: 46,
        totalVolumeKg: 3200,
        completedSetsCount: 12,
        prCount: 0,
        targetMuscles: const ['Lưng', 'Xô', 'Tay trước'],
        exercises: const [
          HistoryExerciseLog(
            exerciseId: 'ex_lat_pulldown',
            exerciseName: 'Lat Pulldown Wide Grip',
            primaryMuscle: 'Xô',
            secondaryMuscles: ['Tay trước', 'Lưng giữa'],
            sets: [
              HistorySetLog(setNumber: 1, weightKg: 50, reps: 10),
              HistorySetLog(setNumber: 2, weightKg: 55, reps: 10),
              HistorySetLog(setNumber: 3, weightKg: 60, reps: 8),
              HistorySetLog(setNumber: 4, weightKg: 55, reps: 10),
            ],
          ),
          HistoryExerciseLog(
            exerciseId: 'ex_cable_row',
            exerciseName: 'Seated Cable Row',
            primaryMuscle: 'Lưng',
            secondaryMuscles: ['Tay trước'],
            sets: [
              HistorySetLog(setNumber: 1, weightKg: 45, reps: 10),
              HistorySetLog(setNumber: 2, weightKg: 50, reps: 10),
              HistorySetLog(setNumber: 3, weightKg: 50, reps: 8),
              HistorySetLog(setNumber: 4, weightKg: 45, reps: 10),
            ],
          ),
          HistoryExerciseLog(
            exerciseId: 'ex_bicep_curl',
            exerciseName: 'Barbell Bicep Curl',
            primaryMuscle: 'Tay trước',
            sets: [
              HistorySetLog(setNumber: 1, weightKg: 25, reps: 10),
              HistorySetLog(setNumber: 2, weightKg: 30, reps: 10),
              HistorySetLog(setNumber: 3, weightKg: 30, reps: 8),
              HistorySetLog(setNumber: 4, weightKg: 25, reps: 10),
            ],
          ),
        ],
      ),
      WorkoutHistoryItem(
        id: 'hist_4',
        date: '$currentYear-$currentMonth-15',
        workoutName: 'Push Focus — Vai & Ngực trên',
        durationMinutes: 52,
        totalVolumeKg: 2560,
        completedSetsCount: 12,
        prCount: 1,
        targetMuscles: const ['Vai', 'Ngực', 'Tay sau'],
        exercises: const [
          HistoryExerciseLog(
            exerciseId: 'ex_overhead_press',
            exerciseName: 'Standing Overhead Barbell Press',
            primaryMuscle: 'Vai',
            secondaryMuscles: ['Tay sau', 'Ngực trên'],
            sets: [
              HistorySetLog(setNumber: 1, weightKg: 40, reps: 8),
              HistorySetLog(setNumber: 2, weightKg: 45, reps: 8),
              HistorySetLog(setNumber: 3, weightKg: 50, reps: 6, isPr: true),
              HistorySetLog(setNumber: 4, weightKg: 45, reps: 8),
            ],
          ),
          HistoryExerciseLog(
            exerciseId: 'ex_incline_fly',
            exerciseName: 'Incline Dumbbell Fly',
            primaryMuscle: 'Ngực',
            sets: [
              HistorySetLog(setNumber: 1, weightKg: 14, reps: 12),
              HistorySetLog(setNumber: 2, weightKg: 16, reps: 12),
              HistorySetLog(setNumber: 3, weightKg: 16, reps: 10),
              HistorySetLog(setNumber: 4, weightKg: 14, reps: 12),
            ],
          ),
          HistoryExerciseLog(
            exerciseId: 'ex_skull_crusher',
            exerciseName: 'EZ-Bar Skull Crusher',
            primaryMuscle: 'Tay sau',
            sets: [
              HistorySetLog(setNumber: 1, weightKg: 25, reps: 10),
              HistorySetLog(setNumber: 2, weightKg: 30, reps: 10),
              HistorySetLog(setNumber: 3, weightKg: 30, reps: 8),
              HistorySetLog(setNumber: 4, weightKg: 25, reps: 10),
            ],
          ),
        ],
      ),
    ];

    ref.listen(workoutSessionProvider, (previous, next) {
      if (previous != null &&
          _hasSameScheduledExercises(previous.exercises, next.exercises)) {
        return;
      }
      _syncTodayScheduleExercises(next);
    });

    ref.listen(authProvider, (previous, next) {
      if (next.isAuthenticated &&
          (previous == null ||
              !previous.isAuthenticated ||
              previous.user?.id != next.user?.id)) {
        state = state.copyWith(
          schedules: state.schedules
              .where((s) => !s.id.startsWith('sch_'))
              .toList(),
          history: state.history
              .where((h) => !h.id.startsWith('hist_'))
              .toList(),
        );
        syncCurrentPeriod();
      } else if (!next.isAuthenticated && previous?.isAuthenticated == true) {
        ref.read(workoutSessionProvider.notifier).clearSession();
        state = WorkoutScheduleState(
          selectedDate: todayStr,
          schedules: const [],
          history: const [],
        );
      }
    });

    final isAuthenticated = ref.read(authProvider).isAuthenticated;
    if (isAuthenticated) {
      Future.microtask(() => syncCurrentPeriod());
    }

    return WorkoutScheduleState(
      selectedDate: todayStr,
      schedules: defaultSchedules,
      history: defaultHistory,
    );
  }

  bool _hasSameScheduledExercises(
    List<SessionExercise> previous,
    List<SessionExercise> next,
  ) {
    if (previous.length != next.length) return false;
    for (var index = 0; index < previous.length; index++) {
      final before = previous[index];
      final after = next[index];
      if (before.exerciseId != after.exerciseId ||
          before.name != after.name ||
          before.primaryMuscle != after.primaryMuscle ||
          before.targetSets != after.targetSets ||
          before.targetReps != after.targetReps) {
        return false;
      }
    }
    return true;
  }

  void _syncTodayScheduleExercises(WorkoutSessionState session) {
    if (session.exercises.isEmpty) return;

    final now = DateTime.now();
    final today = _formatDate(now);
    final scheduleIndex = state.schedules.lastIndexWhere(
      (item) => item.date == today && item.status == ScheduleStatus.planned,
    );

    final previews = session.exercises
        .map(
          (exercise) => PlannedExercisePreview(
            name: exercise.name,
            setsReps: '${exercise.targetSets}x${exercise.targetReps}',
            primaryMuscle: exercise.primaryMuscle,
          ),
        )
        .toList();
    final targetMuscles = session.exercises
        .map((exercise) => exercise.primaryMuscle)
        .where((m) => m.isNotEmpty)
        .toSet()
        .join(' • ');

    if (scheduleIndex != -1) {
      final current = state.schedules[scheduleIndex];
      final updated = [...state.schedules];
      updated[scheduleIndex] = current.copyWith(
        plannedExercises: previews,
        targetMuscles: targetMuscles.isNotEmpty
            ? targetMuscles
            : current.targetMuscles,
      );
      state = state.copyWith(schedules: updated);
      _queuePersistScheduleExercises(current.id, previews);
    }
  }

  void _queuePersistScheduleExercises(
    String scheduleId,
    List<PlannedExercisePreview> exercises,
  ) {
    if (!ref.read(authProvider).isAuthenticated ||
        !scheduleId.startsWith('server_')) {
      return;
    }
    _exerciseSyncDebounce?.cancel();
    _exerciseSyncDebounce = Timer(const Duration(milliseconds: 350), () {
      unawaited(
        _persistScheduleExercises(scheduleId, exercises).catchError((_) {}),
      );
    });
  }

  Future<void> _persistScheduleExercises(
    String scheduleId,
    List<PlannedExercisePreview> exercises,
  ) async {
    final serverId = int.tryParse(scheduleId.substring('server_'.length));
    if (serverId == null || exercises.isEmpty) return;
    final saved = await ref
        .read(workoutSchedulePlanningRepositoryProvider)
        .replaceScheduleExercises(scheduleId: serverId, exercises: exercises);
    final index = state.schedules.indexWhere((item) => item.id == scheduleId);
    if (index == -1) return;
    final current = state.schedules[index];
    final updated = [...state.schedules];
    updated[index] = current.copyWith(
      plannedExercises: saved.plannedExercises.isNotEmpty
          ? saved.plannedExercises
          : exercises,
    );
    state = state.copyWith(schedules: updated);
  }

  Future<void> persistSessionExercises(WorkoutSessionState session) async {
    _exerciseSyncDebounce?.cancel();
    final today = _formatDate(DateTime.now());
    final exactSchedule = state.schedules
        .where((item) => item.id == session.id)
        .lastOrNull;
    final schedule =
        exactSchedule ??
        state.schedules
            .where(
              (item) =>
                  item.date == today && item.status == ScheduleStatus.planned,
            )
            .lastOrNull;
    if (schedule == null || !schedule.id.startsWith('server_')) return;
    final previews = session.exercises
        .map(
          (exercise) => PlannedExercisePreview(
            name: exercise.name,
            setsReps: '${exercise.targetSets}x${exercise.targetReps}',
            primaryMuscle: exercise.primaryMuscle,
          ),
        )
        .toList();
    await _persistScheduleExercises(schedule.id, previews);
  }

  Future<String?> persistCompletedSession(
    WorkoutSessionState session, {
    required int durationSeconds,
    String? workoutDate,
  }) async {
    lastFinishedWorkoutLogId = null;
    if (!ref.read(authProvider).isAuthenticated) return null;
    _exerciseSyncDebounce?.cancel();

    final now = DateTime.now();
    final targetDateText = workoutDate ?? _formatDate(now);
    final targetDate = DateTime.tryParse(targetDateText) ?? now;
    var schedule = state.schedules
        .where(
          (item) =>
              item.id == session.id &&
              item.id.startsWith('server_') &&
              item.status == ScheduleStatus.planned,
        )
        .lastOrNull;
    schedule ??= state.schedules
        .where(
          (item) =>
              item.date == targetDateText &&
              item.id.startsWith('server_') &&
              item.status == ScheduleStatus.planned,
        )
        .lastOrNull;

    final repository = ref.read(workoutSchedulePlanningRepositoryProvider);
    if (schedule == null) {
      final completedExercises = session.exercises.where((exercise) {
        final sets = session.logs[exercise.exerciseId] ?? const <SetLog>[];
        return sets.any((set) => set.completed);
      }).toList();
      final draftExercises = completedExercises.map((exercise) {
        final persistedExerciseId = exercise.serverExerciseId;
        final definition =
            findExerciseByName(exercise.name) ??
            (persistedExerciseId != null && persistedExerciseId > 0
                ? ExerciseDefinition(
                    id: 'ex_$persistedExerciseId',
                    name: exercise.name,
                    nameVi: exercise.name,
                    primaryMuscle: exercise.primaryMuscle,
                    primaryMuscleKey: 'other',
                    secondaryMuscles: const [],
                    equipment: exercise.equipment,
                    description: '',
                    instructions: const [],
                  )
                : null);
        if (definition == null) {
          throw WorkoutPlanningException(
            'Không tìm thấy bài tập "${exercise.name}" trong thư viện.',
          );
        }
        final completedSets =
            session.logs[exercise.exerciseId]?.where((set) => set.completed) ??
            const Iterable<SetLog>.empty();
        final reps = completedSets.isEmpty
            ? exercise.targetReps
            : completedSets.first.reps;
        return ScheduleDraftExercise(
          exercise: definition,
          targetSets: completedSets.length.clamp(1, 20),
          targetRepsMin: reps.clamp(1, 1000),
          targetRepsMax: reps.clamp(1, 1000),
          restSeconds: 60,
        );
      }).toList();
      if (draftExercises.isEmpty) return null;

      final proposal = await repository.createDirectProposal(
        sourceType: 'MANUAL',
        days: [
          ScheduleDraftDay(
            date: targetDate,
            time:
                '${now.hour.toString().padLeft(2, '0')}:${now.minute.toString().padLeft(2, '0')}',
            title: session.title.isEmpty ? 'Buổi tập bổ sung' : session.title,
            exercises: draftExercises,
          ),
        ],
      );
      final applied = await repository.applyProposal(proposal.id);
      if (applied.isEmpty) return null;
      mergeAppliedSchedules(
        applied.map(_workoutScheduleFromApplied).toList(),
        replaceMatchingDates: false,
        loadTodaySession: false,
      );
      schedule = state.schedules
          .where((item) => item.id == 'server_${applied.first.id}')
          .lastOrNull;
    }
    if (schedule == null) return null;

    final serverId = int.tryParse(schedule.id.replaceFirst('server_', ''));
    if (serverId == null) return null;
    await repository.finishWorkoutSession(
      scheduleId: serverId,
      session: session,
      durationSeconds: durationSeconds,
    );
    lastFinishedWorkoutLogId = repository.takeLastFinishedWorkoutLogId();
    final updatedSchedules = state.schedules.map((item) {
      return item.id == schedule!.id
          ? item.copyWith(status: ScheduleStatus.completed)
          : item;
    }).toList();
    state = state.copyWith(schedules: updatedSchedules);
    return schedule.id;
  }

  bool addExerciseToTodaySchedule(
    ExerciseDefinition exercise, {
    int targetSets = 3,
    int targetReps = 10,
    double weightKg = 20.0,
  }) {
    final now = DateTime.now();
    final todayStr = _formatDate(now);
    final preview = PlannedExercisePreview(
      name: exercise.name,
      setsReps: '${targetSets}x$targetReps',
      primaryMuscle: exercise.primaryMuscle,
    );

    final todayPlannedIndex = state.schedules.lastIndexWhere(
      (s) => s.date == todayStr && s.status == ScheduleStatus.planned,
    );

    if (todayPlannedIndex != -1) {
      final current = state.schedules[todayPlannedIndex];
      final currentMuscles = current.targetMuscles
          .split(RegExp(r'[•,]'))
          .map((m) => m.trim())
          .where((m) => m.isNotEmpty)
          .toSet();
      if (exercise.primaryMuscle.trim().isNotEmpty) {
        currentMuscles.add(exercise.primaryMuscle.trim());
      }
      final mergedMuscles = currentMuscles.join(' • ');

      final updatedSchedules = [...state.schedules];
      final updatedSchedule = current.copyWith(
        targetMuscles: mergedMuscles.isNotEmpty
            ? mergedMuscles
            : current.targetMuscles,
        durationMinutes: current.durationMinutes + 10,
        plannedExercises: [...current.plannedExercises, preview],
      );
      updatedSchedules[todayPlannedIndex] = updatedSchedule;
      state = state.copyWith(schedules: updatedSchedules);

      final session = ref.read(workoutSessionProvider);
      if (session.exercises.isEmpty &&
          current.plannedExercises.isNotEmpty &&
          !session.isFinalized) {
        ref.read(workoutSessionProvider.notifier).loadFromSchedule(current);
      }
    } else {
      final timeStr =
          '${now.hour.toString().padLeft(2, '0')}:${now.minute.toString().padLeft(2, '0')}';
      final newSchedule = WorkoutScheduleItem(
        id: 'manual_${now.millisecondsSinceEpoch}',
        date: todayStr,
        time: timeStr,
        title: 'Buổi tập hôm nay',
        targetMuscles: exercise.primaryMuscle.trim().isNotEmpty
            ? exercise.primaryMuscle.trim()
            : 'Toàn thân',
        durationMinutes: 45,
        status: ScheduleStatus.planned,
        plannedExercises: [preview],
      );

      final remaining = state.schedules
          .where(
            (s) => !(s.date == todayStr && s.status == ScheduleStatus.rest),
          )
          .toList();
      state = state.copyWith(schedules: [...remaining, newSchedule]);
    }

    final startedAddOn = ref
        .read(workoutSessionProvider.notifier)
        .addExercise(
          exercise,
          targetSets: targetSets,
          targetReps: targetReps,
          weightKg: weightKg,
        );

    return startedAddOn;
  }

  void selectDate(String date) {
    state = state.copyWith(selectedDate: date);
  }

  void addSchedule({
    required String title,
    required String targetMuscles,
    required int durationMinutes,
    required String date,
    required String time,
    List<PlannedExercisePreview> plannedExercises = const [],
  }) {
    final newItem = WorkoutScheduleItem(
      id: 'sch_${DateTime.now().millisecondsSinceEpoch}',
      date: date,
      time: time,
      title: title,
      targetMuscles: targetMuscles,
      durationMinutes: durationMinutes,
      status: ScheduleStatus.planned,
      plannedExercises: plannedExercises,
    );

    final todayStr = _formatDate(DateTime.now());
    if (date == todayStr && plannedExercises.isNotEmpty) {
      ref.read(workoutSessionProvider.notifier).loadFromSchedule(newItem);
    }

    state = state.copyWith(schedules: [...state.schedules, newItem]);
  }

  void mergeAppliedSchedules(
    List<WorkoutScheduleItem> applied, {
    bool replaceMatchingDates = true,
    bool loadTodaySession = true,
  }) {
    final appliedIds = applied.map((item) => item.id).toSet();
    final appliedDates = applied.map((item) => item.date).toSet();
    final retained = state.schedules.where((item) {
      if (appliedIds.contains(item.id)) return false;
      if (replaceMatchingDates &&
          appliedDates.contains(item.date) &&
          item.status == ScheduleStatus.planned) {
        return false;
      }
      return true;
    }).toList();

    final todayStr = _formatDate(DateTime.now());
    final todayApplied = applied
        .where((item) => item.date == todayStr)
        .firstOrNull;
    if (loadTodaySession &&
        todayApplied != null &&
        todayApplied.plannedExercises.isNotEmpty) {
      ref.read(workoutSessionProvider.notifier).loadFromSchedule(todayApplied);
    }

    state = state.copyWith(schedules: [...retained, ...applied]);
  }

  void replacePersonalizedSchedules(List<WorkoutScheduleItem> applied) {
    if (applied.isEmpty) return;
    final firstDate = applied
        .map((item) => item.date)
        .reduce((left, right) => left.compareTo(right) <= 0 ? left : right);
    state = state.copyWith(
      schedules: state.schedules.where((item) {
        final isReplaceableAiSchedule =
            item.sourceType == 'AI' &&
            item.status == ScheduleStatus.planned &&
            item.date.compareTo(firstDate) >= 0;
        return !isReplaceableAiSchedule;
      }).toList(),
    );
    mergeAppliedSchedules(applied, replaceMatchingDates: false);
  }

  WorkoutScheduleItem _workoutScheduleFromApplied(
    AppliedWorkoutSchedule applied,
  ) {
    final muscles = applied.plannedExercises
        .map((exercise) => exercise.primaryMuscle)
        .whereType<String>()
        .where((muscle) => muscle.isNotEmpty)
        .toSet()
        .join(' • ');
    return WorkoutScheduleItem(
      id: 'server_${applied.id}',
      date: _formatDate(applied.date),
      time: applied.time.length >= 5
          ? applied.time.substring(0, 5)
          : applied.time,
      title: applied.title,
      targetMuscles: muscles.isEmpty ? 'Theo lịch đã lưu' : muscles,
      durationMinutes: 45,
      status: applied.status == 'COMPLETED'
          ? ScheduleStatus.completed
          : ScheduleStatus.planned,
      plannedExercises: applied.plannedExercises,
      sourceType: applied.sourceType,
      proposalId: applied.proposalId,
      proposalScope: applied.proposalScope,
    );
  }

  Future<void> syncFromServer({
    required DateTime from,
    required DateTime to,
  }) async {
    try {
      final rows = await ref
          .read(workoutSchedulePlanningRepositoryProvider)
          .loadSchedules(from: from, to: to);
      final activeRows = rows
          .where((item) => item.status != 'CANCELLED')
          .toList();
      final today = _formatDate(DateTime.now());
      final activeSession = ref.read(workoutSessionProvider);
      final serverItems = activeRows.map((item) {
        final id = 'server_${item.id}';
        final date = _formatDate(item.date);
        final time = item.time.length >= 5
            ? item.time.substring(0, 5)
            : item.time;
        final cached =
            state.schedules
                .where((schedule) => schedule.id == id)
                .firstOrNull ??
            state.schedules
                .where(
                  (schedule) =>
                      schedule.date == date &&
                      schedule.time == time &&
                      schedule.title == item.title,
                )
                .lastOrNull;

        final plannedList = item.plannedExercises.isNotEmpty
            ? item.plannedExercises
            : (date == today &&
                      activeSession.exercises.isNotEmpty &&
                      activeSession.id == id
                  ? activeSession.exercises
                        .map(
                          (exercise) => PlannedExercisePreview(
                            name: exercise.name,
                            setsReps:
                                '${exercise.targetSets}x${exercise.targetReps}',
                            primaryMuscle: exercise.primaryMuscle,
                          ),
                        )
                        .toList()
                  : cached?.plannedExercises ?? const []);

        final serverMuscles = plannedList
            .map((exercise) => exercise.primaryMuscle)
            .whereType<String>()
            .where((muscle) => muscle.isNotEmpty)
            .toSet()
            .join(' • ');

        return WorkoutScheduleItem(
          id: id,
          date: date,
          time: time,
          title: item.title,
          targetMuscles: serverMuscles.isNotEmpty
              ? serverMuscles
              : (cached?.targetMuscles ?? 'Theo lịch đã lưu'),
          durationMinutes: cached?.durationMinutes ?? 45,
          status: item.status == 'COMPLETED'
              ? ScheduleStatus.completed
              : ScheduleStatus.planned,
          plannedExercises: plannedList,
          sourceType: item.sourceType,
          proposalId: item.proposalId,
          proposalScope: item.proposalScope,
        );
      }).toList();

      final fromStr = _formatDate(from);
      final toStr = _formatDate(to);
      // Clean up any server schedules in [from, to] that are no longer active
      // Also remove any mock/local planned schedules in this range
      final retained = state.schedules.where((item) {
        final inRange =
            item.date.compareTo(fromStr) >= 0 &&
            item.date.compareTo(toStr) <= 0;
        if (inRange) {
          if (item.id.startsWith('server_')) {
            return false;
          }
          if (item.id.startsWith('sch_') ||
              item.status == ScheduleStatus.planned) {
            return false;
          }
        }
        return true;
      }).toList();

      state = state.copyWith(schedules: [...retained, ...serverItems]);

      final todayStr = _formatDate(DateTime.now());
      final todayServerItem = serverItems
          .where(
            (item) =>
                item.date == todayStr && item.status != ScheduleStatus.rest,
          )
          .firstOrNull;

      if (todayServerItem != null &&
          todayServerItem.plannedExercises.isNotEmpty) {
        if (!activeSession.isFinalized) {
          ref
              .read(workoutSessionProvider.notifier)
              .loadFromSchedule(todayServerItem);
        }
      } else if (todayServerItem == null) {
        if (!activeSession.isFinalized && activeSession.completedSets == 0) {
          ref.read(workoutSessionProvider.notifier).clearSession();
        }
      }
    } catch (_) {
      // Keep the cached/local schedule when the backend is unavailable.
    }
  }

  Future<void> syncCurrentPeriod() async {
    if (!ref.read(authProvider).isAuthenticated) return;
    final now = DateTime.now();
    final baseMonday = DateTime(
      now.year,
      now.month,
      now.day,
    ).subtract(Duration(days: now.weekday - 1));
    await syncFromServer(
      from: baseMonday.subtract(const Duration(days: 28)),
      to: baseMonday.add(const Duration(days: 62)),
    );
    if (!ref.mounted) return;
    await syncWorkoutLogsFromServer();
  }

  Future<void> syncWorkoutLogsFromServer() async {
    if (!ref.read(authProvider).isAuthenticated) return;
    try {
      final serverLogs = await ref
          .read(weightLogRepositoryProvider)
          .getWorkoutLogs();
      if (!ref.mounted) return;
      final serverHistoryItems = serverLogs.map((log) {
        final dateStr = _formatDate(log.workoutDate ?? log.completedAt);
        final targetMuscles = log.exercises
            .map((exercise) => exercise.primaryMuscle)
            .where((muscle) => muscle != 'Không xác định')
            .toSet()
            .toList();
        final completedSets = log.exercises.fold<int>(
          0,
          (total, exercise) => total + exercise.sets.length,
        );
        return WorkoutHistoryItem(
          id: 'server_log_${log.id}',
          date: dateStr,
          workoutName: log.title,
          durationMinutes: log.durationMinutes,
          totalVolumeKg: log.totalVolumeKg,
          completedSetsCount: completedSets,
          prCount: log.prCount,
          targetMuscles: targetMuscles,
          exercises: log.exercises,
        );
      }).toList();

      final localRealItems = state.history
          .where(
            (h) =>
                (h.id.startsWith('local_') || h.id.startsWith('manual_')) &&
                !h.id.startsWith('hist_'),
          )
          .where(
            (h) => !serverHistoryItems.any(
              (s) => s.date == h.date && s.workoutName == h.workoutName,
            ),
          )
          .toList();

      state = state.copyWith(
        history: [...localRealItems, ...serverHistoryItems],
      );
    } catch (_) {}
  }

  bool extendLatestPlannedSchedule({
    required String date,
    required String targetMuscles,
    required int addedDurationMinutes,
    required List<PlannedExercisePreview> plannedExercises,
  }) {
    final index = state.schedules.lastIndexWhere(
      (item) => item.date == date && item.status == ScheduleStatus.planned,
    );
    if (index == -1) {
      return false;
    }

    final current = state.schedules[index];
    final mergedMuscles = {
      ...current.targetMuscles
          .split(RegExp(r'[•,]'))
          .map((item) => item.trim())
          .where((item) => item.isNotEmpty),
      ...targetMuscles
          .split(RegExp(r'[•,]'))
          .map((item) => item.trim())
          .where((item) => item.isNotEmpty),
    };
    final updated = [...state.schedules];
    updated[index] = current.copyWith(
      targetMuscles: mergedMuscles.join(' • '),
      durationMinutes: current.durationMinutes + addedDurationMinutes,
      plannedExercises: [...current.plannedExercises, ...plannedExercises],
    );
    state = state.copyWith(schedules: updated);
    return true;
  }

  bool replaceLatestPlannedSchedule({
    required String date,
    required String title,
    required String targetMuscles,
    required int durationMinutes,
    required String time,
    required List<PlannedExercisePreview> plannedExercises,
  }) {
    final index = state.schedules.lastIndexWhere(
      (item) => item.date == date && item.status == ScheduleStatus.planned,
    );
    if (index == -1) {
      return false;
    }

    final current = state.schedules[index];
    final updated = [...state.schedules];
    updated[index] = current.copyWith(
      title: title,
      targetMuscles: targetMuscles,
      durationMinutes: durationMinutes,
      time: time,
      status: ScheduleStatus.planned,
      plannedExercises: plannedExercises,
    );
    state = state.copyWith(schedules: updated);
    return true;
  }

  void reschedule(String scheduleId, String newDate, String newTime) {
    final updated = state.schedules.map((item) {
      if (item.id == scheduleId) {
        return item.copyWith(date: newDate, time: newTime);
      }
      return item;
    }).toList();

    state = state.copyWith(schedules: updated);
  }

  void markCompleted(String scheduleId) {
    final updated = state.schedules.map((item) {
      if (item.id == scheduleId) {
        return item.copyWith(status: ScheduleStatus.completed);
      }
      return item;
    }).toList();

    state = state.copyWith(schedules: updated);
  }

  bool swapWorkouts(String sourceId, String targetId) {
    final sourceIndex = state.schedules.indexWhere((s) => s.id == sourceId);
    final targetIndex = state.schedules.indexWhere((s) => s.id == targetId);

    if (sourceIndex == -1 || targetIndex == -1) return false;

    final source = state.schedules[sourceIndex];
    final target = state.schedules[targetIndex];

    if (source.status == ScheduleStatus.completed ||
        target.status == ScheduleStatus.completed) {
      return false;
    }

    final newSource = source.copyWith(date: target.date, time: target.time);
    final newTarget = target.copyWith(date: source.date, time: source.time);

    final updated = [...state.schedules];
    updated[sourceIndex] = newSource;
    updated[targetIndex] = newTarget;

    state = state.copyWith(schedules: updated);
    return true;
  }

  void deleteSchedule(String scheduleId) {
    final deleted = state.schedules
        .where((s) => s.id == scheduleId)
        .firstOrNull;
    state = state.copyWith(
      schedules: state.schedules.where((s) => s.id != scheduleId).toList(),
    );
    final todayStr = _formatDate(DateTime.now());
    if (deleted?.date == todayStr && !state.hasTodayWorkout) {
      ref.read(workoutSessionProvider.notifier).clearSession();
    }
  }

  void updateScheduleExercises({
    required String scheduleId,
    required List<PlannedExercisePreview> exercises,
    int? durationMinutes,
    String? targetMuscles,
  }) {
    final index = state.schedules.indexWhere((s) => s.id == scheduleId);
    if (index == -1) return;
    final current = state.schedules[index];

    final derivedTargetMuscles =
        (targetMuscles != null && targetMuscles.trim().isNotEmpty)
        ? targetMuscles
        : (exercises.any(
                (e) =>
                    e.primaryMuscle != null &&
                    e.primaryMuscle!.trim().isNotEmpty,
              )
              ? exercises
                    .map((e) => e.primaryMuscle)
                    .where((m) => m != null && m.trim().isNotEmpty)
                    .cast<String>()
                    .toSet()
                    .join(' • ')
              : current.targetMuscles);

    final updated = [...state.schedules];
    updated[index] = current.copyWith(
      plannedExercises: exercises,
      durationMinutes: durationMinutes ?? current.durationMinutes,
      targetMuscles: derivedTargetMuscles,
    );
    state = state.copyWith(schedules: updated);
    _queuePersistScheduleExercises(scheduleId, exercises);
  }

  void restoreSchedule(WorkoutScheduleItem item, {int? atIndex}) {
    if (state.schedules.any((s) => s.id == item.id)) return;
    final updated = [...state.schedules];
    if (atIndex != null && atIndex >= 0 && atIndex <= updated.length) {
      updated.insert(atIndex, item);
    } else {
      updated.add(item);
    }
    state = state.copyWith(schedules: updated);
  }

  void clearSchedulesForDate(String date) {
    state = state.copyWith(
      schedules: state.schedules.where((s) => s.date != date).toList(),
    );
  }

  bool moveWorkoutDate(String scheduleId, String newDate) {
    final existingOnTarget = state.schedules
        .where((s) => s.date == newDate)
        .toList();
    if (existingOnTarget.isNotEmpty) return false;

    final updated = state.schedules.map((item) {
      if (item.id == scheduleId) {
        return item.copyWith(date: newDate);
      }
      return item;
    }).toList();

    state = state.copyWith(schedules: updated, selectedDate: newDate);
    return true;
  }

  void recordWorkoutCompletion({
    required String workoutName,
    required int durationMinutes,
    required double totalVolumeKg,
    required int completedSets,
    required int prCount,
    String? date,
    List<String> targetMuscles = const [],
    List<HistoryExerciseLog> exercises = const [],
    String? scheduleId,
  }) {
    final targetDate = date ?? _formatDate(DateTime.now());
    final newHistoryItem = WorkoutHistoryItem(
      id: 'local_completed_${DateTime.now().millisecondsSinceEpoch}',
      date: targetDate,
      workoutName: workoutName,
      durationMinutes: durationMinutes,
      totalVolumeKg: totalVolumeKg,
      completedSetsCount: completedSets,
      prCount: prCount,
      targetMuscles: targetMuscles,
      exercises: exercises,
    );

    final activeSchedule =
        state.schedules.where((item) => item.id == scheduleId).lastOrNull ??
        state.schedules
            .where(
              (item) =>
                  item.date == targetDate && item.status != ScheduleStatus.rest,
            )
            .lastOrNull ??
        state.schedules.where((item) => item.date == targetDate).lastOrNull;

    final plannedFromExercises = exercises.isNotEmpty
        ? exercises.map((e) {
            final reps = e.sets.isNotEmpty ? e.sets.first.reps : 10;
            return PlannedExercisePreview(
              name: e.exerciseName,
              setsReps: '${e.sets.length}x$reps',
              primaryMuscle: e.primaryMuscle,
            );
          }).toList()
        : const <PlannedExercisePreview>[];

    List<WorkoutScheduleItem> updatedSchedules;
    if (activeSchedule != null) {
      updatedSchedules = state.schedules.map((item) {
        if (item.id == activeSchedule.id) {
          return item.copyWith(
            status: ScheduleStatus.completed,
            title: workoutName.isNotEmpty ? workoutName : item.title,
            plannedExercises: plannedFromExercises.isNotEmpty
                ? plannedFromExercises
                : item.plannedExercises,
          );
        }
        return item;
      }).toList();
    } else {
      updatedSchedules = [
        ...state.schedules,
        WorkoutScheduleItem(
          id: 'manual_${DateTime.now().millisecondsSinceEpoch}',
          date: targetDate,
          time: '18:00',
          title: workoutName,
          targetMuscles: targetMuscles.join(' • '),
          durationMinutes: durationMinutes,
          status: ScheduleStatus.completed,
          plannedExercises: plannedFromExercises,
        ),
      ];
    }

    state = state.copyWith(
      schedules: updatedSchedules,
      history: [newHistoryItem, ...state.history],
    );
  }
}

final workoutScheduleProvider =
    NotifierProvider<WorkoutScheduleController, WorkoutScheduleState>(
      WorkoutScheduleController.new,
    );

final isTodayWorkoutCompletedProvider = Provider<bool>((ref) {
  final session = ref.watch(workoutSessionProvider);
  final schedule = ref.watch(workoutScheduleProvider);
  if (session.exercises.isNotEmpty) {
    return session.isFinalized;
  }
  return schedule.isTodayWorkoutCompleted;
});
