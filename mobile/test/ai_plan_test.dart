import 'dart:async';

import 'package:dio/dio.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:viegym/features/ai/application/ai_coach_controller.dart';
import 'package:viegym/features/ai/data/ai_repository.dart';
import 'package:viegym/features/ai/domain/ai_models.dart';
import 'package:viegym/features/ai/domain/ai_plan_models.dart';
import 'package:viegym/features/ai/presentation/ai_conversation_history_screen.dart';
import 'package:viegym/features/auth/application/auth_controller.dart';
import 'package:viegym/features/auth/domain/auth_state.dart';

void main() {
  group('AI plan models', () {
    test('workout plan parses backend response and formats prescriptions', () {
      final plan = AiWorkoutPlan.fromJson({
        'recommendationId': 16,
        'version': 0,
        'planTitle': 'Buổi tập Ngực và Tay sau',
        'rationale': 'Compound trước.',
        'estimatedDurationMinutes': 28,
        'generatedBy': 'gemini',
        'personalized': true,
        'exercises': [
          {
            'exerciseId': 118,
            'name': 'Incline Dumbbell Press',
            'primaryMuscle': 'CHEST',
            'equipmentCodes': ['BENCH', 'DUMBBELL'],
            'targetSets': 4,
            'targetRepsMin': 8,
            'targetRepsMax': 12,
            'restSeconds': 90,
            'targetWeightKg': 22.5,
            'coachingTip': 'Hạ tạ chậm.',
          },
          {
            'exerciseId': 7,
            'name': 'Push Up',
            'primaryMuscle': 'CHEST',
            'targetSets': 3,
            'targetRepsMin': 12,
            'targetRepsMax': 12,
            'restSeconds': 60,
            'targetWeightKg': null,
            'coachingTip': '  ',
          },
        ],
      });

      expect(plan.isAiGenerated, isTrue);
      expect(plan.exercises.first.equipmentCodes, ['BENCH', 'DUMBBELL']);
      expect(
        plan.exercises.first.prescription,
        '4 hiệp × 8-12 reps • nghỉ 90s • 22.5 kg',
      );
      expect(plan.exercises.last.prescription, '3 hiệp × 12 reps • nghỉ 60s');
      expect(plan.exercises.last.coachingTip, isNull);
    });

    test('heuristic plans are labelled as not AI generated', () {
      final plan = AiWorkoutPlan.fromJson({
        'generatedBy': 'heuristic',
        'exercises': <Object>[],
      });
      expect(plan.isAiGenerated, isFalse);
    });

    test('meal plan keeps backend-computed calories per item', () {
      final plan = AiMealPlan.fromJson({
        'generatedBy': 'mixed',
        'personalized': true,
        'rationale': 'Đủ đạm.',
        'summary': {'targetCalories': 1787, 'generatedCalories': 1799.7},
        'meals': [
          {
            'recommendationId': 20,
            'version': 0,
            'mealType': 'LUNCH',
            'dishName': 'Bún bò Huế + Rau muống luộc',
            'coachingReason': 'Món nước.',
            'targetCalories': 962,
            'calories': 841.5,
            'protein': 40,
            'carbs': 100,
            'fat': 20,
            'generatedBy': 'gemini',
            'items': [
              {
                'foodId': 3,
                'name': 'Bún bò Huế',
                'servingUnit': 'tô',
                'servingMultiplier': 1.5,
                'calories': 744.0,
                'protein': 30,
                'carbs': 90,
                'fat': 18,
              },
            ],
          },
        ],
      });

      final lunch = plan.meals.single;
      expect(plan.targetCalories, 1787);
      expect(lunch.isAiGenerated, isTrue);
      expect(lunch.items.single.portion, '1.5 tô');
      expect(lunch.items.single.calories, 744.0);
    });
  });

  group('AI Coach chat offline handling', () {
    test(
      'a general question offline shows an honest error and can be retried',
      () async {
        final repository = _FlakyAiRepository();
        final container = ProviderContainer(
          overrides: [aiRepositoryProvider.overrideWithValue(repository)],
        );
        addTearDown(container.dispose);
        final coach = container.read(aiCoachProvider.notifier);

        await coach.send('Hôm nay tôi nên ăn gì để tăng cơ?');
        var state = container.read(aiCoachProvider);
        expect(state.retryText, 'Hôm nay tôi nên ăn gì để tăng cơ?');
        expect(state.messages.last.text, contains('chưa kết nối được'));
        expect(state.messages.last.proposal, isNull);

        repository.online = true;
        await coach.retry();
        state = container.read(aiCoachProvider);
        expect(state.retryText, isNull);
        expect(state.messages.last.text, 'Bạn nên ăn thêm ức gà.');
        expect(
          state.messages.where((m) => m.id.startsWith('assistant_offline_')),
          isEmpty,
        );
        expect(
          state.messages.where(
            (m) => m.text == 'Hôm nay tôi nên ăn gì để tăng cơ?',
          ),
          hasLength(1),
        );
      },
    );
  });

  group('AI Coach actionable proposals', () {
    testWidgets('conversation history refreshes when account changes', (
      tester,
    ) async {
      final repository = _AccountHistoryAiRepository();
      final container = ProviderContainer(
        overrides: [
          authProvider.overrideWith(_SwitchableAuthController.new),
          aiRepositoryProvider.overrideWithValue(repository),
        ],
      );
      addTearDown(container.dispose);
      final auth =
          container.read(authProvider.notifier) as _SwitchableAuthController;
      repository.accountId = 'account-a';
      auth.become('account-a');

      await tester.pumpWidget(
        UncontrolledProviderScope(
          container: container,
          child: const MaterialApp(home: AiConversationHistoryScreen()),
        ),
      );
      await tester.pumpAndSettle();
      expect(find.text('Chat account-a'), findsOneWidget);

      repository.accountId = 'account-b';
      auth.become('account-b');
      await tester.pumpAndSettle();
      expect(find.text('Chat account-a'), findsNothing);
      expect(find.text('Chat account-b'), findsOneWidget);
    });

    test(
      'switching accounts clears chat and creates a new conversation',
      () async {
        final repository = _ProposalAiRepository();
        final container = ProviderContainer(
          overrides: [
            authProvider.overrideWith(_SwitchableAuthController.new),
            aiRepositoryProvider.overrideWithValue(repository),
          ],
        );
        addTearDown(container.dispose);

        final auth =
            container.read(authProvider.notifier) as _SwitchableAuthController;
        auth.become('account-a');
        await container.read(aiCoachProvider.notifier).send('Xin chào A');
        expect(
          container.read(aiCoachProvider).messages.last.text,
          contains('phương án'),
        );
        expect(repository.lastConversationId, 7);

        auth.become('account-b');
        expect(container.read(aiCoachProvider).messages, hasLength(1));
        await container.read(aiCoachProvider.notifier).send('Xin chào B');
        expect(repository.createdConversationCount, 2);
        expect(repository.lastConversationId, 8);
        expect(
          container
              .read(aiCoachProvider)
              .messages
              .map((message) => message.text),
          isNot(contains('Xin chào A')),
        );
      },
    );

    test('late chat response from previous account is discarded', () async {
      final repository = _DelayedChatAiRepository();
      final container = ProviderContainer(
        overrides: [
          authProvider.overrideWith(_SwitchableAuthController.new),
          aiRepositoryProvider.overrideWithValue(repository),
        ],
      );
      addTearDown(container.dispose);

      final auth =
          container.read(authProvider.notifier) as _SwitchableAuthController;
      auth.become('account-a');
      final pending = container
          .read(aiCoachProvider.notifier)
          .send('Tin của A');
      await repository.started.future;
      auth.become('account-b');
      repository.completeFirst();
      await pending;

      expect(container.read(aiCoachProvider).messages, hasLength(1));
      expect(repository.createdConversationCount, 1);
    });

    test(
      'does not create a workout proposal after chest pain warning',
      () async {
        final repository = _ProposalAiRepository()
          ..replySafetyLevel = 'CAUTION';
        final container = ProviderContainer(
          overrides: [aiRepositoryProvider.overrideWithValue(repository)],
        );
        addTearDown(container.dispose);

        await container
            .read(aiCoachProvider.notifier)
            .send('Tôi bị đau ngực, hãy cho tôi lịch tập');

        expect(repository.lastWorkoutMuscles, isNull);
        expect(container.read(aiCoachProvider).messages.last.proposal, isNull);
      },
    );

    test(
      'does not infer chest as workout target from pain disclosure',
      () async {
        final repository = _ProposalAiRepository();
        final container = ProviderContainer(
          overrides: [aiRepositoryProvider.overrideWithValue(repository)],
        );
        addTearDown(container.dispose);

        final coach = container.read(aiCoachProvider.notifier);
        await coach.send('Tôi bị đau ngực, hãy cho tôi lịch tập');
        await coach.send('Vậy hãy cho tôi buổi tập khác');

        expect(repository.lastWorkoutMuscles, isNull);
        expect(container.read(aiCoachProvider).messages.last.proposal, isNull);
      },
    );

    test('creates and applies a workout proposal from chat', () async {
      final repository = _ProposalAiRepository();
      final container = ProviderContainer(
        overrides: [aiRepositoryProvider.overrideWithValue(repository)],
      );
      addTearDown(container.dispose);

      final coach = container.read(aiCoachProvider.notifier);
      await coach.send('Gợi ý cho tôi buổi tập ngực 50 phút');

      final proposal =
          container.read(aiCoachProvider).messages.last.proposal
              as WorkoutProposal;
      expect(repository.lastWorkoutMuscles, ['CHEST']);
      expect(repository.lastWorkoutDuration, 50);
      expect(repository.linkedRecommendationId, 41);
      expect(proposal.recommendationId, 41);
      expect(proposal.status, ProposalStatus.pending);

      expect(await coach.applyWorkout(proposal.id), isTrue);
      expect(repository.appliedRecommendationId, 41);
      expect(
        (container.read(aiCoachProvider).messages.last.proposal
                as WorkoutProposal)
            .status,
        ProposalStatus.applied,
      );
    });

    test('creates and applies a meal proposal from chat', () async {
      final repository = _ProposalAiRepository();
      final container = ProviderContainer(
        overrides: [aiRepositoryProvider.overrideWithValue(repository)],
      );
      addTearDown(container.dispose);

      final coach = container.read(aiCoachProvider.notifier);
      await coach.send('Gợi ý bữa trưa giàu protein');

      final proposal =
          container.read(aiCoachProvider).messages.last.proposal
              as MealProposal;
      expect(repository.lastMealTypes, ['LUNCH']);
      expect(repository.linkedRecommendationId, 51);
      expect(proposal.recommendationId, 51);
      expect(proposal.totalCalories, 520);

      expect(await coach.applyMeal(proposal.id), isTrue);
      expect(repository.appliedRecommendationId, 51);
      expect(
        (container.read(aiCoachProvider).messages.last.proposal as MealProposal)
            .status,
        ProposalStatus.applied,
      );
    });

    test(
      'dismisses a chat proposal through backend before updating UI',
      () async {
        final repository = _ProposalAiRepository();
        final container = ProviderContainer(
          overrides: [aiRepositoryProvider.overrideWithValue(repository)],
        );
        addTearDown(container.dispose);

        final coach = container.read(aiCoachProvider.notifier);
        await coach.send('Gợi ý bữa trưa giàu protein');
        final proposal =
            container.read(aiCoachProvider).messages.last.proposal
                as MealProposal;

        expect(await coach.dismissProposal(proposal.id), isTrue);
        expect(repository.dismissedRecommendationId, 51);
        expect(
          (container.read(aiCoachProvider).messages.last.proposal
                  as MealProposal)
              .status,
          ProposalStatus.dismissed,
        );
      },
    );

    test('applies an edited meal serving through backend', () async {
      final repository = _ProposalAiRepository();
      final container = ProviderContainer(
        overrides: [aiRepositoryProvider.overrideWithValue(repository)],
      );
      addTearDown(container.dispose);

      final coach = container.read(aiCoachProvider.notifier);
      await coach.send('Gợi ý bữa trưa giàu protein');
      final proposal =
          container.read(aiCoachProvider).messages.last.proposal
              as MealProposal;

      expect(
        await coach.applyMealWithServingMultiplier(proposal.id, 1.5),
        isTrue,
      );
      expect(repository.lastEditSummary, {'servingMultiplier': 1.5});
      expect(repository.appliedRecommendationId, 51);
    });

    test('does not show applied when backend mutation fails', () async {
      final repository = _ProposalAiRepository()..failApply = true;
      final container = ProviderContainer(
        overrides: [aiRepositoryProvider.overrideWithValue(repository)],
      );
      addTearDown(container.dispose);

      final coach = container.read(aiCoachProvider.notifier);
      await coach.send('Gợi ý cho tôi buổi tập ngực 50 phút');
      final proposal =
          container.read(aiCoachProvider).messages.last.proposal
              as WorkoutProposal;

      expect(await coach.applyWorkout(proposal.id), isFalse);
      expect(
        (container.read(aiCoachProvider).messages.last.proposal
                as WorkoutProposal)
            .status,
        ProposalStatus.pending,
      );
      expect(container.read(aiCoachProvider).errorMessage, isNotNull);
    });
  });
}

class _ProposalAiRepository extends AiRepository {
  _ProposalAiRepository() : super(Dio());

  List<String>? lastWorkoutMuscles;
  int? lastWorkoutDuration;
  List<String>? lastMealTypes;
  int? appliedRecommendationId;
  int? linkedRecommendationId;
  int? dismissedRecommendationId;
  Map<String, dynamic>? lastEditSummary;
  bool failApply = false;
  String replySafetyLevel = 'NORMAL';
  int createdConversationCount = 0;
  int? lastConversationId;

  @override
  Future<List<AiRecommendation>> getDailyRecommendations() async => const [];

  @override
  Future<AiConversationSummary> createConversation({
    required String title,
    required bool personalized,
  }) async {
    final id = 7 + createdConversationCount++;
    return AiConversationSummary(
      id: id,
      title: title,
      requestedMode: 'PERSONALIZED',
    );
  }

  @override
  Future<AiMessageExchange> sendMessage(
    int conversationId,
    String content,
  ) async {
    lastConversationId = conversationId;
    return AiMessageExchange(
      mode: 'PERSONALIZED',
      user: AiChatMessage(
        id: 'user-server',
        sender: AiMessageSender.user,
        text: content,
      ),
      assistant: AiChatMessage(
        id: 'assistant-server',
        sender: AiMessageSender.assistant,
        text: 'Mình đã chuẩn bị một phương án phù hợp.',
        safetyLevel: replySafetyLevel,
      ),
    );
  }

  @override
  Future<void> linkMessageRecommendation({
    required int conversationId,
    required String messageId,
    required int recommendationId,
  }) async {
    linkedRecommendationId = recommendationId;
  }

  @override
  Future<AiWorkoutPlan> generateWorkout({
    DateTime? targetDate,
    required List<String> muscleCodes,
    required List<String> equipmentCodes,
    required int durationMinutes,
    required String intensity,
  }) async {
    lastWorkoutMuscles = muscleCodes;
    lastWorkoutDuration = durationMinutes;
    return AiWorkoutPlan.fromJson({
      'recommendationId': 41,
      'version': 2,
      'planTitle': 'Buổi tập ngực 50 phút',
      'rationale': 'Phù hợp mục tiêu và thời lượng yêu cầu.',
      'estimatedDurationMinutes': 50,
      'generatedBy': 'gemini',
      'personalized': true,
      'exercises': [
        {
          'exerciseId': 101,
          'name': 'Dumbbell Bench Press',
          'primaryMuscle': 'CHEST',
          'targetSets': 4,
          'targetRepsMin': 8,
          'targetRepsMax': 12,
          'restSeconds': 90,
        },
      ],
    });
  }

  @override
  Future<AiMealPlan> generateMeals({
    DateTime? targetDate,
    required List<String> mealTypes,
    int? maxPrepTimeMinutes,
    String? customPrompt,
  }) async {
    lastMealTypes = mealTypes;
    return AiMealPlan.fromJson({
      'generatedBy': 'gemini',
      'personalized': true,
      'rationale': 'Đủ đạm cho mục tiêu.',
      'summary': {'targetCalories': 520, 'generatedCalories': 520},
      'meals': [
        {
          'recommendationId': 51,
          'version': 3,
          'mealType': 'LUNCH',
          'dishName': 'Cơm gà giàu đạm',
          'coachingReason': 'Cân đối đạm và tinh bột.',
          'targetCalories': 520,
          'calories': 520,
          'protein': 42,
          'carbs': 58,
          'fat': 14,
          'generatedBy': 'gemini',
          'items': [
            {
              'foodId': 12,
              'name': 'Cơm gà',
              'servingUnit': 'phần',
              'servingMultiplier': 1,
              'calories': 520,
              'protein': 42,
              'carbs': 58,
              'fat': 14,
            },
          ],
        },
      ],
    });
  }

  @override
  Future<Map<String, dynamic>> applyPlan({
    required int recommendationId,
    required int version,
  }) async {
    if (failApply) {
      throw DioException(
        requestOptions: RequestOptions(path: '/recommendations/apply'),
        type: DioExceptionType.badResponse,
        response: Response<Map<String, dynamic>>(
          requestOptions: RequestOptions(path: '/recommendations/apply'),
          statusCode: 409,
          data: {
            'error': {'code': 'STALE_VERSION', 'message': 'Phiên bản đã cũ'},
          },
        ),
      );
    }
    appliedRecommendationId = recommendationId;
    return {'targetType': 'APPLIED'};
  }

  @override
  Future<Map<String, dynamic>> applyEditedPlan({
    required int recommendationId,
    required int version,
    Map<String, dynamic> editSummary = const {},
  }) async {
    appliedRecommendationId = recommendationId;
    lastEditSummary = editSummary;
    return {'targetType': 'APPLIED'};
  }

  @override
  Future<void> dismissPlan({
    required int recommendationId,
    required int version,
    String? reason,
  }) async {
    dismissedRecommendationId = recommendationId;
  }
}

class _SwitchableAuthController extends AuthController {
  void become(String id) {
    state = AuthState(
      status: AuthStatus.authenticated,
      user: AuthUser(id: id, email: '$id@example.test', displayName: id),
    );
  }
}

class _DelayedChatAiRepository extends _ProposalAiRepository {
  final started = Completer<void>();
  final _first = Completer<AiMessageExchange>();

  @override
  Future<AiMessageExchange> sendMessage(int conversationId, String content) {
    lastConversationId = conversationId;
    started.complete();
    return _first.future;
  }

  void completeFirst() {
    _first.complete(
      const AiMessageExchange(
        mode: 'PERSONALIZED',
        user: AiChatMessage(
          id: 'old-user',
          sender: AiMessageSender.user,
          text: 'Tin của A',
        ),
        assistant: AiChatMessage(
          id: 'old-assistant',
          sender: AiMessageSender.assistant,
          text: 'Phản hồi cho A',
        ),
      ),
    );
  }
}

class _AccountHistoryAiRepository extends _ProposalAiRepository {
  String accountId = '';

  @override
  Future<List<AiConversationSummary>> getConversations() async => [
    AiConversationSummary(
      id: 1,
      title: 'Chat $accountId',
      requestedMode: 'PERSONALIZED',
    ),
  ];
}

class _FlakyAiRepository extends AiRepository {
  _FlakyAiRepository() : super(Dio());

  bool online = false;

  @override
  Future<List<AiRecommendation>> getDailyRecommendations() async => const [];

  @override
  Future<AiConversationSummary> createConversation({
    required String title,
    required bool personalized,
  }) async {
    if (!online) {
      throw DioException(
        requestOptions: RequestOptions(path: '/api/v1/ai/conversations'),
        type: DioExceptionType.connectionError,
      );
    }
    return AiConversationSummary.fromJson({
      'id': 1,
      'title': title,
      'requestedMode': 'PERSONALIZED',
    });
  }

  @override
  Future<AiMessageExchange> sendMessage(
    int conversationId,
    String content,
  ) async {
    return AiMessageExchange(
      mode: 'PERSONALIZED',
      user: AiChatMessage(
        id: 'u1',
        sender: AiMessageSender.user,
        text: content,
      ),
      assistant: const AiChatMessage(
        id: 'a1',
        sender: AiMessageSender.assistant,
        text: 'Bạn nên ăn thêm ức gà.',
      ),
    );
  }
}
