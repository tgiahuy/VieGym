import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../core/network/api_error_handler.dart';
import '../../auth/application/auth_controller.dart';
import '../../workout/application/workout_session_controller.dart';
import '../../workout/data/exercise_catalog.dart';
import '../data/ai_repository.dart';
import '../domain/ai_models.dart';
import '../domain/ai_plan_models.dart';

final mealCaloriesAddedProvider = NotifierProvider<MealCaloriesController, int>(
  MealCaloriesController.new,
);

class MealCaloriesController extends Notifier<int> {
  @override
  int build() => 0;

  void add(int calories) => state += calories;
}

final aiCoachProvider = NotifierProvider<AiCoachController, AiCoachState>(
  AiCoachController.new,
);

class AiCoachController extends Notifier<AiCoachState> {
  int? _conversationId;
  String? _accountId;
  int _accountEpoch = 0;

  @override
  AiCoachState build() {
    final accountId = ref.watch(
      authProvider.select(
        (auth) => auth.isAuthenticated ? auth.user?.id : null,
      ),
    );
    if (_accountId != accountId) {
      _accountId = accountId;
      _conversationId = null;
      _accountEpoch++;
    }
    if (accountId != null) Future<void>.microtask(refreshRecommendations);
    return const AiCoachState(
      messages: [
        AiChatMessage(
          id: 'welcome',
          sender: AiMessageSender.assistant,
          text:
              'Chào bạn! Mình là AI Coach của VieGym. Mình liên tục phân tích dữ liệu tập luyện, phục hồi và dinh dưỡng để đưa ra các đề xuất tối ưu hóa thể hình cho bạn.',
        ),
      ],
    );
  }

  Future<void> refreshRecommendations() async {
    final accountId = _accountId;
    final accountEpoch = _accountEpoch;
    state = state.copyWith(isLoadingRecommendations: true, clearError: true);
    try {
      final recommendations = await ref
          .read(aiRepositoryProvider)
          .getDailyRecommendations();
      if (!_isAccountCurrent(accountId, accountEpoch)) return;
      state = state.copyWith(
        recommendations: recommendations,
        isLoadingRecommendations: false,
      );
    } catch (_) {
      if (!_isAccountCurrent(accountId, accountEpoch)) return;
      state = state.copyWith(
        recommendations: const [],
        isLoadingRecommendations: false,
        errorMessage: 'Không thể tải đề xuất AI lúc này.',
      );
    }
  }

  Future<void> generateRecommendations() async {
    final accountId = _accountId;
    final accountEpoch = _accountEpoch;
    state = state.copyWith(isLoadingRecommendations: true, clearError: true);
    try {
      final recommendations = await ref
          .read(aiRepositoryProvider)
          .generateDailyRecommendations();
      if (!_isAccountCurrent(accountId, accountEpoch)) return;
      state = state.copyWith(
        recommendations: recommendations,
        isLoadingRecommendations: false,
      );
    } catch (error) {
      if (!_isAccountCurrent(accountId, accountEpoch)) return;
      final apiError = ApiErrorHandler.parse(error);
      final message = switch (apiError.code) {
        'AI_CONSENT_REQUIRED' =>
          'Hãy bật quyền cá nhân hóa AI trước khi tạo đề xuất.',
        'DAILY_GENERATION_LIMIT_REACHED' =>
          'Bạn đã dùng hết lượt tạo đề xuất hôm nay. Có thể tăng giới hạn trong cấu hình môi trường kiểm thử.',
        _ => 'Không thể tạo đề xuất: ${apiError.message}',
      };
      state = state.copyWith(
        isLoadingRecommendations: false,
        errorMessage: message,
      );
    }
  }

  Future<void> applyRecommendation(String id) async {
    final recommendation = state.recommendations
        .where((item) => item.id == id)
        .firstOrNull;
    if (recommendation == null ||
        recommendation.status != ProposalStatus.pending) {
      return;
    }
    final accountId = _accountId;
    final accountEpoch = _accountEpoch;
    try {
      await ref.read(aiRepositoryProvider).apply(recommendation);
    } catch (_) {
      if (!_isAccountCurrent(accountId, accountEpoch)) return;
      state = state.copyWith(errorMessage: 'Áp dụng đề xuất thất bại.');
      return;
    }
    if (!_isAccountCurrent(accountId, accountEpoch)) return;
    final updated = state.recommendations.map((r) {
      if (r.id != id) return r;
      return r.copyWith(status: ProposalStatus.applied);
    }).toList();
    state = state.copyWith(recommendations: updated);
  }

  Future<void> dismissRecommendation(
    String id, {
    String? reason,
    String? feedback,
  }) async {
    final recommendation = state.recommendations
        .where((item) => item.id == id)
        .firstOrNull;
    if (recommendation == null ||
        recommendation.status != ProposalStatus.pending) {
      return;
    }
    final accountId = _accountId;
    final accountEpoch = _accountEpoch;
    try {
      final repository = ref.read(aiRepositoryProvider);
      if (reason == null) {
        await repository.dismiss(recommendation, feedback: feedback);
      } else {
        await repository.dismissWithReason(
          recommendation,
          reason: reason,
          feedback: feedback,
        );
      }
    } catch (_) {
      if (!_isAccountCurrent(accountId, accountEpoch)) return;
      state = state.copyWith(errorMessage: 'Bỏ qua đề xuất thất bại.');
      return;
    }
    if (!_isAccountCurrent(accountId, accountEpoch)) return;
    final updated = state.recommendations.map((r) {
      if (r.id != id) return r;
      return r.copyWith(status: ProposalStatus.dismissed);
    }).toList();
    state = state.copyWith(recommendations: updated);
  }

  Future<void> send(String rawText) async {
    final text = rawText.trim();
    if (text.isEmpty || state.isGenerating) return;
    final accountId = _accountId;
    final accountEpoch = _accountEpoch;

    final userMessage = AiChatMessage(
      id: 'user_${DateTime.now().microsecondsSinceEpoch}',
      sender: AiMessageSender.user,
      text: text,
    );
    state = state.copyWith(
      messages: [...state.messages, userMessage],
      isGenerating: true,
      clearRetry: true,
    );

    try {
      if (_conversationId == null) {
        final conversation = await ref
            .read(aiRepositoryProvider)
            .createConversation(title: text, personalized: true);
        if (!_isAccountCurrent(accountId, accountEpoch)) return;
        _conversationId = conversation.id;
      }
      final exchange = await ref
          .read(aiRepositoryProvider)
          .sendMessage(_conversationId!, text);
      if (!_isAccountCurrent(accountId, accountEpoch)) return;
      var assistant = exchange.assistant;
      String? proposalError;
      try {
        final workoutRequested =
            _proposalIntent(_normalize(text)) == _ProposalIntent.workout;
        final medicalRiskDisclosed = state.messages.any(
          (message) =>
              message.sender == AiMessageSender.user &&
              _containsAny(_normalize(message.text), [
                'dau nguc',
                'kho tho',
                'ngat',
                'bat tinh',
              ]),
        );
        final proposal =
            assistant.safetyLevel == 'NORMAL' &&
                assistant.assistantPayload?.safetyLevel != 'CAUTION' &&
                assistant.assistantPayload?.safetyLevel != 'BLOCKED' &&
                !(workoutRequested && medicalRiskDisclosed)
            ? await _generateChatProposal(text)
            : null;
        if (!_isAccountCurrent(accountId, accountEpoch)) return;
        if (proposal != null) {
          assistant = assistant.copyWith(proposal: proposal);
          final recommendationId = switch (proposal) {
            MealProposal() => proposal.recommendationId,
            WorkoutProposal() => proposal.recommendationId,
            AlternativeExerciseProposal() => 0,
          };
          if (recommendationId > 0) {
            await ref
                .read(aiRepositoryProvider)
                .linkMessageRecommendation(
                  conversationId: _conversationId!,
                  messageId: assistant.id,
                  recommendationId: recommendationId,
                );
            if (!_isAccountCurrent(accountId, accountEpoch)) return;
          }
        }
      } catch (error) {
        final apiError = ApiErrorHandler.parse(error);
        proposalError =
            'AI đã trả lời nhưng chưa tạo được thẻ áp dụng: ${apiError.message}';
      }
      if (!_isAccountCurrent(accountId, accountEpoch)) return;
      state = state.copyWith(
        messages: [...state.messages, assistant],
        isGenerating: false,
        effectiveMode: exchange.mode,
        errorMessage: proposalError,
        clearError: proposalError == null,
      );
    } catch (_) {
      if (!_isAccountCurrent(accountId, accountEpoch)) return;
      // Offline we only answer what can be handled safely on-device (pain
      // safety guidance and catalog-based exercise swaps); anything else gets an
      // honest error with a retry instead of a canned "AI" answer.
      final local = _offlineResponse(text);
      final now = DateTime.now().microsecondsSinceEpoch;
      state = state.copyWith(
        messages: [
          ...state.messages,
          local ??
              AiChatMessage(
                id: 'assistant_offline_$now',
                sender: AiMessageSender.assistant,
                text:
                    'Mình chưa kết nối được AI Coach nên chưa trả lời được câu này. Hãy kiểm tra mạng rồi bấm "Thử lại".',
              ),
        ],
        isGenerating: false,
        errorMessage: 'Chưa kết nối được AI Coach.',
        retryText: local == null ? text : null,
      );
    }
  }

  bool _isAccountCurrent(String? accountId, int accountEpoch) {
    if (!ref.mounted || _accountEpoch != accountEpoch) return false;
    final auth = ref.read(authProvider);
    final currentId = auth.isAuthenticated ? auth.user?.id : null;
    return currentId == accountId;
  }

  Future<AiProposal?> _generateChatProposal(String rawText) async {
    final text = _normalize(rawText);
    final intent = _proposalIntent(text);
    if (intent == _ProposalIntent.meal) {
      final plan = await ref
          .read(aiRepositoryProvider)
          .generateMeals(
            targetDate: DateTime.now(),
            mealTypes: [_mealType(text)],
            maxPrepTimeMinutes: _prepTime(text),
            customPrompt: rawText,
          );
      if (plan.meals.isEmpty) return null;
      return _mealProposal(plan.meals.first, plan.rationale);
    }
    if (intent == _ProposalIntent.workout) {
      final plan = await ref
          .read(aiRepositoryProvider)
          .generateWorkout(
            targetDate: DateTime.now(),
            muscleCodes: _muscleCodes(text),
            equipmentCodes: const [],
            durationMinutes: _workoutDuration(text),
            intensity: _intensity(text),
          );
      return _workoutProposal(plan);
    }
    return null;
  }

  static _ProposalIntent? _proposalIntent(String text) {
    if (_containsAny(text, [
      'bua an',
      'bua sang',
      'bua trua',
      'bua toi',
      'bua phu',
      'thuc don',
      'an gi',
      'mon an',
      'dinh duong',
    ])) {
      return _ProposalIntent.meal;
    }
    if (_containsAny(text, [
      'buoi tap',
      'bai tap',
      'lich tap',
      'giao an',
      'tap gi',
      'workout',
      'full body',
      'push day',
      'pull day',
      'leg day',
    ])) {
      return _ProposalIntent.workout;
    }
    return null;
  }

  static String _mealType(String text) {
    if (_containsAny(text, ['bua sang', 'an sang'])) return 'BREAKFAST';
    if (_containsAny(text, ['bua trua', 'an trua'])) return 'LUNCH';
    if (_containsAny(text, ['bua toi', 'an toi'])) return 'DINNER';
    if (_containsAny(text, ['bua phu', 'an vat', 'snack'])) return 'SNACK';
    final hour = DateTime.now().hour;
    if (hour < 10) return 'BREAKFAST';
    if (hour < 14) return 'LUNCH';
    if (hour < 19) return 'DINNER';
    return 'SNACK';
  }

  static int? _prepTime(String text) {
    if (!_containsAny(text, ['nhanh', 'chuan bi', 'nau'])) return null;
    final minutes = _minutes(text);
    return (minutes ?? 20).clamp(5, 180);
  }

  static int _workoutDuration(String text) =>
      (_minutes(text) ?? 45).clamp(15, 120);

  static int? _minutes(String text) {
    final match = RegExp(r'(\d{1,3})\s*(?:phut|minute|min)').firstMatch(text);
    return int.tryParse(match?.group(1) ?? '');
  }

  static String _intensity(String text) {
    if (_containsAny(text, ['nhe', 'hoi phuc', 'de'])) return 'LIGHT';
    if (_containsAny(text, ['nang', 'cuong do cao', 'hard'])) return 'HARD';
    return 'MODERATE';
  }

  static List<String> _muscleCodes(String text) {
    final codes = <String>[];
    void add(String code, List<String> terms) {
      if (_containsAny(text, terms)) codes.add(code);
    }

    add('CHEST', ['nguc', 'push day']);
    add('SHOULDERS', ['vai', 'push day']);
    add('TRICEPS', ['tay sau', 'push day']);
    add('BICEPS', ['tay truoc', 'pull day']);
    add('LATS', ['lung xo', 'xo', 'pull day']);
    add('UPPER_BACK', ['lung tren']);
    add('LOWER_BACK', ['lung duoi']);
    if (text.contains('lung') &&
        !codes.any((code) => code == 'LATS' || code.endsWith('BACK'))) {
      codes.addAll(['LATS', 'UPPER_BACK']);
    }
    add('QUADRICEPS', ['dui truoc', 'chan', 'leg day']);
    add('HAMSTRINGS', ['dui sau', 'chan', 'leg day']);
    add('GLUTES', ['mong', 'chan', 'leg day']);
    add('CALVES', ['bap chan']);
    add('ABS', ['bung', 'core']);
    return codes.toSet().toList();
  }

  static MealProposal _mealProposal(AiPlannedMeal meal, String rationale) {
    final items = meal.items.isEmpty
        ? [
            MealProposalItem(
              name: meal.dishName,
              serving: '1 phần',
              calories: meal.calories.round(),
              protein: meal.protein,
            ),
          ]
        : meal.items
              .map(
                (item) => MealProposalItem(
                  name: item.name,
                  serving: item.portion,
                  calories: item.calories.round(),
                  protein: item.protein,
                ),
              )
              .toList();
    return MealProposal(
      id: 'meal_${meal.recommendationId}',
      status: ProposalStatus.pending,
      recommendationId: meal.recommendationId,
      version: meal.version,
      mealName: meal.dishName,
      items: items,
      reason: meal.coachingReason.trim().isNotEmpty
          ? meal.coachingReason
          : rationale,
    );
  }

  static WorkoutProposal _workoutProposal(AiWorkoutPlan plan) {
    final focus = plan.exercises
        .map((exercise) => _muscleLabel(exercise.primaryMuscleCode))
        .toSet()
        .join(' • ');
    return WorkoutProposal(
      id: 'workout_${plan.recommendationId}',
      status: ProposalStatus.pending,
      recommendationId: plan.recommendationId,
      version: plan.version,
      workoutTitle: plan.planTitle,
      focusArea: focus.isEmpty ? 'Toàn thân' : focus,
      durationMinutes: plan.estimatedDurationMinutes,
      items: plan.exercises
          .map(
            (exercise) => WorkoutProposalItem(
              name: exercise.name,
              targetMuscle: _muscleLabel(exercise.primaryMuscleCode),
              setsReps:
                  '${exercise.targetSets} × ${exercise.targetRepsMin}-${exercise.targetRepsMax}',
              restSeconds: exercise.restSeconds,
            ),
          )
          .toList(),
      reason: plan.rationale,
    );
  }

  static String _muscleLabel(String code) => switch (code) {
    'CHEST' => 'Ngực',
    'SHOULDERS' => 'Vai',
    'TRICEPS' => 'Tay sau',
    'BICEPS' => 'Tay trước',
    'LATS' => 'Lưng xô',
    'UPPER_BACK' => 'Lưng trên',
    'LOWER_BACK' => 'Lưng dưới',
    'QUADRICEPS' => 'Đùi trước',
    'HAMSTRINGS' => 'Đùi sau',
    'GLUTES' => 'Mông',
    'CALVES' => 'Bắp chân',
    'ABS' => 'Bụng',
    _ => code,
  };

  /// Re-sends the last message that failed because the AI Coach was unreachable.
  Future<void> retry() async {
    final text = state.retryText;
    if (text == null || state.isGenerating) return;
    final messages = [...state.messages];
    if (messages.isNotEmpty &&
        messages.last.id.startsWith('assistant_offline_')) {
      messages.removeLast();
    }
    if (messages.isNotEmpty &&
        messages.last.sender == AiMessageSender.user &&
        messages.last.text == text) {
      messages.removeLast();
    }
    state = state.copyWith(
      messages: messages,
      clearRetry: true,
      clearError: true,
    );
    await send(text);
  }

  AiChatMessage? _offlineResponse(String rawText) {
    final text = _normalize(rawText);
    final now = DateTime.now().microsecondsSinceEpoch;
    final hasPain = _containsAny(text, [
      'dau',
      'kho chiu',
      'nhuc',
      'khong thoai mai',
    ]);
    final isSevere = _containsAny(text, [
      'dau du doi',
      'sung',
      'te ',
      'yeu ro ret',
      'mat kha nang van dong',
      'khong cu dong',
      'dau keo dai',
      'dau tang dan',
    ]);

    if (hasPain && isSevere) {
      return AiChatMessage(
        id: 'assistant_safety_$now',
        sender: AiMessageSender.assistant,
        text:
            'Bạn nên dừng bài đang gây đau và nghỉ vùng liên quan. Những dấu hiệu này cần được ưu tiên đánh giá bởi bác sĩ hoặc chuyên gia y tế phù hợp. Mình sẽ không đề xuất tiếp tục tập bằng một bài thay thế trong tình huống này.',
      );
    }

    final wantsReplacement = _containsAny(text, [
      'thay ',
      'thay the',
      'doi bai',
      'bai nao khac',
      'bai khac',
    ]);
    if (hasPain && wantsReplacement) {
      return _buildReplacementMessage(text, now);
    }

    if (hasPain) {
      return AiChatMessage(
        id: 'assistant_pain_$now',
        sender: AiMessageSender.assistant,
        text:
            'Bạn không nên cố tập qua cơn đau. Hãy dừng bài đang gây khó chịu và cho mình biết tên bài nếu bạn muốn xem lựa chọn thay thế theo thiết bị hiện có.',
      );
    }

    return null;
  }

  AiChatMessage _buildReplacementMessage(String normalizedText, int now) {
    final session = ref.read(workoutSessionProvider);
    var original = session.currentExercise;
    if (normalizedText.contains('bench press')) {
      original = session.exercises.firstWhere(
        (item) => item.exerciseId == 'ex1',
        orElse: () => session.currentExercise,
      );
    }

    final equipment = ref.read(equipmentPreferencesProvider);
    final candidates = replacementCandidates(
      originalExerciseId: original.exerciseId,
      availableEquipment: equipment,
    );
    if (candidates.isEmpty) {
      return AiChatMessage(
        id: 'assistant_no_alternative_$now',
        sender: AiMessageSender.assistant,
        text:
            'Mình chưa tìm thấy bài thay thế phù hợp với thiết bị bạn đã chọn. Hãy dừng bài nếu còn đau và không cố tập qua cơn đau.',
      );
    }

    final originalDefinition = findExercise(original.exerciseId);
    final proposal = AlternativeExerciseProposal(
      id: 'replace_$now',
      status: ProposalStatus.pending,
      originalExerciseId: original.exerciseId,
      originalExerciseName: original.name,
      targetMuscles: [
        original.primaryMuscle,
        ...?originalDefinition?.secondaryMuscles,
      ],
      alternatives: candidates.map((candidate) {
        return AlternativeExerciseItem(
          exerciseId: candidate.id,
          name: candidate.name,
          targetMuscles: [candidate.primaryMuscle],
          equipment: candidate.equipment.label,
          equipmentMatch: true,
          reason: _replacementReason(candidate.id, candidate.primaryMuscle),
        );
      }).toList(),
      warning:
          'Đây là gợi ý điều chỉnh bài tập, không phải chẩn đoán y khoa. Dừng lại nếu cơn đau tăng hoặc động tác vẫn gây khó chịu.',
    );

    return AiChatMessage(
      id: 'assistant_replace_$now',
      sender: AiMessageSender.assistant,
      text:
          'Mình đã tìm các bài vẫn tập trung vào ${original.primaryMuscle.toLowerCase()} và phù hợp thiết bị hiện có. Workout chỉ thay ${original.name} sau khi bạn chọn và xác nhận.',
      proposal: proposal,
    );
  }

  void applyReplacement(String proposalId, String alternativeId) {
    final messages = [...state.messages];
    final index = messages.indexWhere(
      (message) => message.proposal?.id == proposalId,
    );
    if (index == -1) return;
    final proposal = messages[index].proposal;
    if (proposal is! AlternativeExerciseProposal ||
        proposal.status != ProposalStatus.pending) {
      return;
    }

    final alternative = proposal.alternatives
        .where(
          (item) => item.exerciseId == alternativeId && item.equipmentMatch,
        )
        .firstOrNull;
    if (alternative == null) return;

    ref
        .read(workoutSessionProvider.notifier)
        .replaceExercise(
          originalExerciseId: proposal.originalExerciseId,
          replacementExerciseId: alternative.exerciseId,
        );
    messages[index] = messages[index].copyWith(
      proposal: proposal.copyWith(
        status: ProposalStatus.applied,
        selectedExerciseId: alternative.exerciseId,
      ),
    );
    messages.add(
      AiChatMessage(
        id: 'assistant_applied_${DateTime.now().microsecondsSinceEpoch}',
        sender: AiMessageSender.assistant,
        text:
            'Đã thay ${proposal.originalExerciseName} bằng ${alternative.name}. Các bài tập khác và tiến độ của chúng được giữ nguyên.',
      ),
    );
    state = state.copyWith(messages: messages);
  }

  Future<bool> applyMeal(String proposalId) async {
    final proposal = _proposalById(proposalId);
    if (proposal is! MealProposal ||
        proposal.status != ProposalStatus.pending) {
      return false;
    }
    return _applyGeneratedProposal(proposal);
  }

  Future<bool> applyWorkout(String proposalId) async {
    final proposal = _proposalById(proposalId);
    if (proposal is! WorkoutProposal ||
        proposal.status != ProposalStatus.pending) {
      return false;
    }
    return _applyGeneratedProposal(proposal);
  }

  Future<bool> applyMealWithServingMultiplier(
    String proposalId,
    double servingMultiplier,
  ) async {
    final proposal = _proposalById(proposalId);
    if (proposal is! MealProposal ||
        proposal.status != ProposalStatus.pending) {
      return false;
    }
    return _applyGeneratedProposal(
      proposal,
      editSummary: {'servingMultiplier': servingMultiplier},
    );
  }

  Future<bool> applyWorkoutWithSets(String proposalId, int sets) async {
    final proposal = _proposalById(proposalId);
    if (proposal is! WorkoutProposal ||
        proposal.status != ProposalStatus.pending) {
      return false;
    }
    return _applyGeneratedProposal(
      proposal,
      editSummary: {'setsPerExercise': sets},
    );
  }

  AiProposal? _proposalById(String proposalId) => state.messages
      .map((message) => message.proposal)
      .where((proposal) => proposal?.id == proposalId)
      .firstOrNull;

  Future<bool> _applyGeneratedProposal(
    AiProposal proposal, {
    Map<String, dynamic> editSummary = const {},
  }) async {
    if (state.applyingProposalId != null) return false;
    final (recommendationId, version) = switch (proposal) {
      MealProposal() => (proposal.recommendationId, proposal.version),
      WorkoutProposal() => (proposal.recommendationId, proposal.version),
      AlternativeExerciseProposal() => (0, 0),
    };
    if (recommendationId <= 0) return false;
    final accountId = _accountId;
    final accountEpoch = _accountEpoch;
    state = state.copyWith(applyingProposalId: proposal.id, clearError: true);
    try {
      if (editSummary.isNotEmpty) {
        await ref
            .read(aiRepositoryProvider)
            .applyEditedPlan(
              recommendationId: recommendationId,
              version: version,
              editSummary: editSummary,
            );
      } else {
        await ref
            .read(aiRepositoryProvider)
            .applyPlan(recommendationId: recommendationId, version: version);
      }
    } catch (error) {
      if (!_isAccountCurrent(accountId, accountEpoch)) return false;
      final apiError = ApiErrorHandler.parse(error);
      state = state.copyWith(
        clearApplyingProposal: true,
        errorMessage: 'Không thể áp dụng đề xuất: ${apiError.message}',
      );
      return false;
    }
    if (!_isAccountCurrent(accountId, accountEpoch)) return false;
    _updateProposal(proposal.id, (current) {
      return switch (current) {
        MealProposal() => current.copyWith(status: ProposalStatus.applied),
        WorkoutProposal() => current.copyWith(status: ProposalStatus.applied),
        AlternativeExerciseProposal() => current,
      };
    });
    state = state.copyWith(clearApplyingProposal: true, clearError: true);
    return true;
  }

  Future<bool> dismissProposal(String proposalId) async {
    final current = _proposalById(proposalId);
    if (current == null || current.status != ProposalStatus.pending) {
      return false;
    }
    final accountId = _accountId;
    final accountEpoch = _accountEpoch;
    final (recommendationId, version) = switch (current) {
      MealProposal() => (current.recommendationId, current.version),
      WorkoutProposal() => (current.recommendationId, current.version),
      AlternativeExerciseProposal() => (0, 0),
    };
    if (recommendationId > 0) {
      try {
        await ref
            .read(aiRepositoryProvider)
            .dismissPlan(
              recommendationId: recommendationId,
              version: version,
              reason: 'NOT_RELEVANT',
            );
      } catch (error) {
        if (!_isAccountCurrent(accountId, accountEpoch)) return false;
        state = state.copyWith(
          errorMessage:
              'Không thể bỏ qua đề xuất: ${ApiErrorHandler.parse(error).message}',
        );
        return false;
      }
    }
    if (!_isAccountCurrent(accountId, accountEpoch)) return false;
    _updateProposal(proposalId, (proposal) {
      return switch (proposal) {
        AlternativeExerciseProposal() => proposal.copyWith(
          status: ProposalStatus.dismissed,
        ),
        MealProposal() => proposal.copyWith(status: ProposalStatus.dismissed),
        WorkoutProposal() => proposal.copyWith(
          status: ProposalStatus.dismissed,
        ),
      };
    });
    state = state.copyWith(clearError: true);
    return true;
  }

  void _updateProposal(String id, AiProposal Function(AiProposal) update) {
    final messages = state.messages.map((message) {
      final proposal = message.proposal;
      if (proposal == null || proposal.id != id) return message;
      return message.copyWith(proposal: update(proposal));
    }).toList();
    state = state.copyWith(messages: messages);
  }

  static bool _containsAny(String text, List<String> terms) {
    return terms.any(text.contains);
  }

  static String _replacementReason(String id, String muscle) {
    return switch (id) {
      'ex_neutral_db_press' =>
        'Vẫn tập trung vào ngực và dùng tay cầm trung tính, có thể giảm yêu cầu ở vị trí cổ tay so với barbell press.',
      'ex_chest_press_machine' =>
        'Quỹ đạo máy ổn định hơn; hãy chọn tay cầm không làm tăng khó chịu.',
      'ex_pec_deck_fly' =>
        'Vẫn cô lập cơ ngực nhưng không cần đỡ thanh đòn; dừng nếu cơn đau tăng.',
      _ => 'Tập trung vào ${muscle.toLowerCase()} và phù hợp thiết bị hiện có.',
    };
  }

  static String _normalize(String input) {
    const source =
        'àáạảãâầấậẩẫăằắặẳẵèéẹẻẽêềếệểễìíịỉĩòóọỏõôồốộổỗơờớợởỡùúụủũưừứựửữỳýỵỷỹđ';
    const target =
        'aaaaaaaaaaaaaaaaaeeeeeeeeeeeiiiiiooooooooooooooooouuuuuuuuuuuyyyyyd';
    var output = input.toLowerCase();
    for (var i = 0; i < source.length; i++) {
      output = output.replaceAll(source[i], target[i]);
    }
    return output;
  }
}

enum _ProposalIntent { meal, workout }
