import 'package:dio/dio.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:viegym/features/ai/data/ai_repository.dart';
import 'package:viegym/features/ai/presentation/ai_personalized_schedule_screen.dart';
import 'package:viegym/features/onboarding/data/health_profile_repository.dart';
import 'package:viegym/features/onboarding/domain/user_profile_models.dart';
import 'package:viegym/features/workout/data/workout_schedule_planning_repository.dart';

void main() {
  testWidgets(
    'personalized schedule loads and saves the authoritative onboarding profile',
    (tester) async {
      tester.view.physicalSize = const Size(1080, 2400);
      tester.view.devicePixelRatio = 1;
      addTearDown(() {
        tester.view.resetPhysicalSize();
        tester.view.resetDevicePixelRatio();
      });

      final repository = _RecordingHealthProfileRepository();
      final planningRepository = _RecordingPlanningRepository();
      await tester.pumpWidget(
        ProviderScope(
          overrides: [
            healthProfileRepositoryProvider.overrideWithValue(repository),
            aiRepositoryProvider.overrideWithValue(_NoConsentAiRepository()),
            workoutSchedulePlanningRepositoryProvider.overrideWithValue(
              planningRepository,
            ),
          ],
          child: const MaterialApp(home: AiPersonalizedScheduleScreen()),
        ),
      );
      await tester.pump();
      await tester.pump();

      final nicknameField = tester.widget<TextField>(
        find.byKey(const ValueKey('personalization-nickname')),
      );
      final targetField = tester.widget<TextField>(
        find.byKey(const ValueKey('personalization-target-weight')),
      );
      expect(nicknameField.controller?.text, 'Minh');
      expect(targetField.controller?.text, '62');
      expect(find.text('75 phút'), findsOneWidget);
      expect(find.text('12 tuần'), findsOneWidget);

      await tester.enterText(
        find.byKey(const ValueKey('personalization-nickname')),
        'Minh mới',
      );
      await tester.enterText(
        find.byKey(const ValueKey('personalization-target-weight')),
        '60',
      );
      final saveButton = find.byKey(
        const ValueKey('save-personalization-profile'),
      );
      await tester.ensureVisible(saveButton);
      await tester.tap(saveButton);
      await tester.pump();
      await tester.pump();

      expect(repository.saved?.nickname, 'Minh mới');
      expect(repository.saved?.targetWeightKg, 60);
      expect(repository.saved?.workoutDaysPerWeek, 3);
      expect(repository.saved?.sessionDurationMinutes, 75);
      expect(repository.saved?.roadmapWeeks, 12);
      expect(
        find.textContaining('Đã lưu thông tin cá nhân hoá'),
        findsOneWidget,
      );
    },
  );

  testWidgets('applies every session in a 12-week roadmap to the server', (
    tester,
  ) async {
    tester.view.physicalSize = const Size(1080, 2400);
    tester.view.devicePixelRatio = 1;
    addTearDown(() {
      tester.view.resetPhysicalSize();
      tester.view.resetDevicePixelRatio();
    });

    final healthRepository = _RecordingHealthProfileRepository();
    final planningRepository = _RecordingPlanningRepository();
    await tester.pumpWidget(
      ProviderScope(
        overrides: [
          healthProfileRepositoryProvider.overrideWithValue(healthRepository),
          aiRepositoryProvider.overrideWithValue(_NoConsentAiRepository()),
          workoutSchedulePlanningRepositoryProvider.overrideWithValue(
            planningRepository,
          ),
        ],
        child: const MaterialApp(home: AiPersonalizedScheduleScreen()),
      ),
    );
    await tester.pumpAndSettle();

    final generateButton = find.text('AI Tạo lịch trình cá nhân hoá');
    await tester.ensureVisible(generateButton);
    await tester.tap(generateButton);
    await tester.pumpAndSettle();

    expect(healthRepository.saved, isNotNull);
    expect(find.textContaining('LỘ TRÌNH ĐỀ XUẤT'), findsOneWidget);

    final applyButton = find.text('Áp dụng lịch trình này vào Lịch tập');
    await tester.scrollUntilVisible(
      applyButton,
      1200,
      scrollable: find.byType(Scrollable).first,
    );
    await tester.tap(applyButton);
    await tester.pumpAndSettle();

    expect(planningRepository.submittedDays, hasLength(36));
    expect(planningRepository.applyCalled, isTrue);
    expect(planningRepository.createReplacedExisting, isTrue);
    expect(planningRepository.applyReplacedExisting, isTrue);
    expect(
      find.textContaining('Đã lưu và áp dụng 36 buổi tập'),
      findsOneWidget,
    );
  });
}

class _RecordingHealthProfileRepository implements HealthProfileRepository {
  static const profile = HealthProfile(
    nickname: 'Minh',
    gender: BiologicalGender.male,
    age: 28,
    heightCm: 172,
    weightKg: 70,
    targetWeightKg: 62,
    goal: FitnessGoal.loseFat,
    activityLevel: ActivityLevel.active,
    experience: TrainingExperience.beginner,
    workoutDaysPerWeek: 3,
    sessionDurationMinutes: 75,
    roadmapWeeks: 12,
    isCompleted: true,
  );

  HealthProfile? saved;

  @override
  Future<HealthProfile?> getProfile() async => profile;

  @override
  Future<HealthProfile> updateProfile(HealthProfile profile) async {
    saved = profile;
    return profile;
  }

  @override
  Future<HealthProfile> createProfile(HealthProfile profile) async => profile;

  @override
  Future<void> saveEquipmentPreferences(Set<String> selectedLocalIds) async {}
}

class _NoConsentAiRepository extends AiRepository {
  _NoConsentAiRepository() : super(Dio());

  @override
  Future<bool> getConsent() async => false;
}

class _RecordingPlanningRepository extends WorkoutSchedulePlanningRepository {
  _RecordingPlanningRepository() : super(Dio());

  List<ScheduleDraftDay> submittedDays = const [];
  bool applyCalled = false;
  bool createReplacedExisting = false;
  bool applyReplacedExisting = false;

  @override
  Future<ScheduleProposalView> createDirectProposal({
    required String sourceType,
    required List<ScheduleDraftDay> days,
    bool replaceExisting = false,
  }) async {
    submittedDays = days;
    createReplacedExisting = replaceExisting;
    return ScheduleProposalView(
      id: 99,
      sourceType: sourceType,
      scope: 'ROADMAP',
      expiresAt: DateTime.now().add(const Duration(minutes: 30)),
      items: const [],
    );
  }

  @override
  Future<List<AppliedWorkoutSchedule>> applyProposal(
    int proposalId, {
    bool replaceExisting = false,
  }) async {
    applyCalled = true;
    applyReplacedExisting = replaceExisting;
    return submittedDays.indexed.map((entry) {
      final day = entry.$2;
      return AppliedWorkoutSchedule(
        id: 1000 + entry.$1,
        date: day.date,
        time: day.time,
        title: day.title,
      );
    }).toList();
  }
}
