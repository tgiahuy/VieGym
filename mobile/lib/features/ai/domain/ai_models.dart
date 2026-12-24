enum ProposalStatus { pending, applied, dismissed }

sealed class AiProposal {
  const AiProposal({required this.id, required this.status});

  final String id;
  final ProposalStatus status;
}

class AlternativeExerciseItem {
  const AlternativeExerciseItem({
    required this.exerciseId,
    required this.name,
    required this.targetMuscles,
    required this.equipment,
    required this.reason,
    required this.equipmentMatch,
  });

  final String exerciseId;
  final String name;
  final List<String> targetMuscles;
  final String equipment;
  final String reason;
  final bool equipmentMatch;
}

class AlternativeExerciseProposal extends AiProposal {
  const AlternativeExerciseProposal({
    required super.id,
    required super.status,
    required this.originalExerciseId,
    required this.originalExerciseName,
    required this.targetMuscles,
    required this.alternatives,
    required this.warning,
    this.selectedExerciseId,
  });

  final String originalExerciseId;
  final String originalExerciseName;
  final List<String> targetMuscles;
  final List<AlternativeExerciseItem> alternatives;
  final String warning;
  final String? selectedExerciseId;

  AlternativeExerciseProposal copyWith({
    ProposalStatus? status,
    String? selectedExerciseId,
  }) {
    return AlternativeExerciseProposal(
      id: id,
      status: status ?? this.status,
      originalExerciseId: originalExerciseId,
      originalExerciseName: originalExerciseName,
      targetMuscles: targetMuscles,
      alternatives: alternatives,
      warning: warning,
      selectedExerciseId: selectedExerciseId ?? this.selectedExerciseId,
    );
  }
}

class MealProposalItem {
  const MealProposalItem({
    required this.name,
    required this.serving,
    required this.calories,
    required this.protein,
  });

  final String name;
  final String serving;
  final int calories;
  final double protein;
}

class MealProposal extends AiProposal {
  const MealProposal({
    required super.id,
    required super.status,
    required this.recommendationId,
    required this.version,
    required this.mealName,
    required this.items,
    required this.reason,
  });

  final int recommendationId;
  final int version;
  final String mealName;
  final List<MealProposalItem> items;
  final String reason;

  int get totalCalories => items.fold(0, (sum, item) => sum + item.calories);
  double get totalProtein => items.fold(0, (sum, item) => sum + item.protein);

  MealProposal copyWith({ProposalStatus? status}) {
    return MealProposal(
      id: id,
      status: status ?? this.status,
      recommendationId: recommendationId,
      version: version,
      mealName: mealName,
      items: items,
      reason: reason,
    );
  }
}

class WorkoutProposalItem {
  const WorkoutProposalItem({
    required this.name,
    required this.targetMuscle,
    required this.setsReps,
    required this.restSeconds,
  });

  final String name;
  final String targetMuscle;
  final String setsReps;
  final int restSeconds;
}

class WorkoutProposal extends AiProposal {
  const WorkoutProposal({
    required super.id,
    required super.status,
    required this.recommendationId,
    required this.version,
    required this.workoutTitle,
    required this.focusArea,
    required this.durationMinutes,
    required this.items,
    required this.reason,
  });

  final int recommendationId;
  final int version;
  final String workoutTitle;
  final String focusArea;
  final int durationMinutes;
  final List<WorkoutProposalItem> items;
  final String reason;

  WorkoutProposal copyWith({ProposalStatus? status}) {
    return WorkoutProposal(
      id: id,
      status: status ?? this.status,
      recommendationId: recommendationId,
      version: version,
      workoutTitle: workoutTitle,
      focusArea: focusArea,
      durationMinutes: durationMinutes,
      items: items,
      reason: reason,
    );
  }
}

enum AiMessageSender { user, assistant }

class AiAssistantPayload {
  const AiAssistantPayload({
    required this.intent,
    required this.safetyLevel,
    required this.confidence,
    this.assumptions = const [],
    this.evidenceIds = const [],
    this.followUpQuestions = const [],
    this.proposal = const {},
  });

  factory AiAssistantPayload.fromJson(Map<String, dynamic> json) {
    List<String> strings(Object? value) => value is List
        ? value.whereType<Object>().map((item) => '$item').toList()
        : const [];

    return AiAssistantPayload(
      intent: '${json['intent'] ?? 'GENERAL'}',
      safetyLevel: '${json['safetyLevel'] ?? 'NORMAL'}',
      confidence: '${json['confidence'] ?? 'LOW'}',
      assumptions: strings(json['assumptions']),
      evidenceIds: strings(json['evidenceIds']),
      followUpQuestions: strings(json['followUpQuestions']).take(3).toList(),
      proposal: json['proposal'] is Map<String, dynamic>
          ? json['proposal'] as Map<String, dynamic>
          : const {},
    );
  }

  final String intent;
  final String safetyLevel;
  final String confidence;
  final List<String> assumptions;
  final List<String> evidenceIds;
  final List<String> followUpQuestions;
  final Map<String, dynamic> proposal;
}

class AiChatMessage {
  const AiChatMessage({
    required this.id,
    required this.sender,
    required this.text,
    this.proposal,
    this.assistantPayload,
    this.safetyLevel = 'NORMAL',
  });

  factory AiChatMessage.fromJson(Map<String, dynamic> json) {
    final rawPayload = json['assistantPayload'];
    final payload = rawPayload is Map<String, dynamic>
        ? AiAssistantPayload.fromJson(rawPayload)
        : null;
    return AiChatMessage(
      id: '${json['id']}',
      sender: json['role'] == 'USER'
          ? AiMessageSender.user
          : AiMessageSender.assistant,
      text: '${json['content'] ?? ''}',
      proposal: rawPayload is Map<String, dynamic>
          ? _proposalFromRecommendation(rawPayload['recommendation'])
          : null,
      assistantPayload: payload,
      safetyLevel: '${json['safetyLevel'] ?? 'NORMAL'}',
    );
  }

  final String id;
  final AiMessageSender sender;
  final String text;
  final AiProposal? proposal;
  final AiAssistantPayload? assistantPayload;
  final String safetyLevel;

  AiChatMessage copyWith({
    AiProposal? proposal,
    AiAssistantPayload? assistantPayload,
  }) {
    return AiChatMessage(
      id: id,
      sender: sender,
      text: text,
      proposal: proposal ?? this.proposal,
      assistantPayload: assistantPayload ?? this.assistantPayload,
      safetyLevel: safetyLevel,
    );
  }
}

AiProposal? _proposalFromRecommendation(Object? value) {
  if (value is! Map<String, dynamic>) return null;
  final id = _proposalInt(value['id']);
  if (id <= 0) return null;
  final version = _proposalInt(value['version']);
  final status = switch ('${value['status']}') {
    'APPLIED' => ProposalStatus.applied,
    'DISMISSED' || 'EXPIRED' => ProposalStatus.dismissed,
    _ => ProposalStatus.pending,
  };
  final preview = value['actionPreview'] is Map<String, dynamic>
      ? value['actionPreview'] as Map<String, dynamic>
      : const <String, dynamic>{};
  if ('${value['type']}' == 'NUTRITION') {
    final entries = _proposalMaps(preview['entries']);
    return MealProposal(
      id: 'meal_$id',
      status: status,
      recommendationId: id,
      version: version,
      mealName: '${preview['dishName'] ?? value['title'] ?? ''}',
      items: entries
          .map(
            (entry) => MealProposalItem(
              name: '${entry['name'] ?? ''}',
              serving:
                  '${entry['servingMultiplier'] ?? 1} ${entry['servingUnit'] ?? 'phần'}',
              calories: _proposalDouble(entry['calories']).round(),
              protein: _proposalDouble(entry['protein']),
            ),
          )
          .toList(),
      reason: '${value['content'] ?? value['reason'] ?? ''}',
    );
  }
  if ('${value['type']}' == 'WORKOUT') {
    final exercises = _proposalMaps(preview['exercises']);
    final focus = exercises
        .map((exercise) => '${exercise['primaryMuscle'] ?? ''}')
        .where((muscle) => muscle.isNotEmpty)
        .toSet()
        .join(' • ');
    return WorkoutProposal(
      id: 'workout_$id',
      status: status,
      recommendationId: id,
      version: version,
      workoutTitle: '${preview['title'] ?? value['title'] ?? ''}',
      focusArea: focus.isEmpty ? 'Toàn thân' : focus,
      durationMinutes: _proposalInt(preview['estimatedDurationMinutes']),
      items: exercises
          .map(
            (exercise) => WorkoutProposalItem(
              name: '${exercise['name'] ?? ''}',
              targetMuscle: '${exercise['primaryMuscle'] ?? ''}',
              setsReps:
                  '${_proposalInt(exercise['targetSets'])} × ${_proposalInt(exercise['targetRepsMin'])}-${_proposalInt(exercise['targetRepsMax'])}',
              restSeconds: _proposalInt(exercise['restSeconds']),
            ),
          )
          .toList(),
      reason: '${value['content'] ?? value['reason'] ?? ''}',
    );
  }
  return null;
}

int _proposalInt(Object? value) =>
    value is num ? value.toInt() : int.tryParse('$value') ?? 0;

double _proposalDouble(Object? value) =>
    value is num ? value.toDouble() : double.tryParse('$value') ?? 0;

List<Map<String, dynamic>> _proposalMaps(Object? value) =>
    value is List ? value.whereType<Map<String, dynamic>>().toList() : const [];

enum RecommendationType {
  workout,
  recovery,
  fatigueDeload,
  trainingBalance,
  schedule,
  nutrition,
}

enum RecommendationActionType {
  startWorkout,
  applySchedule,
  adjustNutrition,
  viewRecovery,
}

class AiRecommendation {
  const AiRecommendation({
    required this.id,
    required this.type,
    required this.title,
    required this.description,
    required this.reason,
    required this.actionType,
    this.status = ProposalStatus.pending,
    this.targetMuscles = const [],
    this.recoveryPercent,
    this.durationMinutes,
    this.createdAt,
    this.metadata,
    this.version = 0,
  });

  final String id;
  final RecommendationType type;
  final String title;
  final String description;
  final String reason;
  final RecommendationActionType actionType;
  final ProposalStatus status;
  final List<String> targetMuscles;
  final int? recoveryPercent;
  final int? durationMinutes;
  final DateTime? createdAt;
  final Map<String, dynamic>? metadata;
  final int version;

  AiRecommendation copyWith({
    ProposalStatus? status,
    String? title,
    String? description,
    String? reason,
  }) {
    return AiRecommendation(
      id: id,
      type: type,
      title: title ?? this.title,
      description: description ?? this.description,
      reason: reason ?? this.reason,
      actionType: actionType,
      status: status ?? this.status,
      targetMuscles: targetMuscles,
      recoveryPercent: recoveryPercent,
      durationMinutes: durationMinutes,
      createdAt: createdAt,
      metadata: metadata,
      version: version,
    );
  }
}

class AiConversationSummary {
  const AiConversationSummary({
    required this.id,
    required this.title,
    required this.requestedMode,
    this.preview,
    this.lastMessageAt,
  });

  factory AiConversationSummary.fromJson(Map<String, dynamic> json) {
    return AiConversationSummary(
      id: (json['id'] as num).toInt(),
      title: '${json['title'] ?? ''}',
      requestedMode: '${json['requestedMode'] ?? 'GENERAL_KNOWLEDGE'}',
      preview: json['preview'] as String?,
      lastMessageAt: DateTime.tryParse('${json['lastMessageAt'] ?? ''}'),
    );
  }

  final int id;
  final String title;
  final String requestedMode;
  final String? preview;
  final DateTime? lastMessageAt;
}

class AiConversationDetail {
  const AiConversationDetail({
    required this.id,
    required this.title,
    required this.requestedMode,
    required this.messages,
  });

  factory AiConversationDetail.fromJson(Map<String, dynamic> json) {
    final rawMessages = json['messages'];
    return AiConversationDetail(
      id: (json['id'] as num).toInt(),
      title: '${json['title'] ?? ''}',
      requestedMode: '${json['requestedMode'] ?? 'GENERAL_KNOWLEDGE'}',
      messages: rawMessages is List
          ? rawMessages
                .whereType<Map<String, dynamic>>()
                .map(AiChatMessage.fromJson)
                .toList()
          : const [],
    );
  }

  final int id;
  final String title;
  final String requestedMode;
  final List<AiChatMessage> messages;
}

class AiMessageExchange {
  const AiMessageExchange({
    required this.mode,
    required this.user,
    required this.assistant,
  });

  final String mode;
  final AiChatMessage user;
  final AiChatMessage assistant;
}

class AiCoachState {
  const AiCoachState({
    required this.messages,
    this.recommendations = const [],
    this.isGenerating = false,
    this.isLoadingRecommendations = false,
    this.effectiveMode = 'GENERAL_KNOWLEDGE',
    this.errorMessage,
    this.retryText,
    this.applyingProposalId,
  });

  final List<AiChatMessage> messages;
  final List<AiRecommendation> recommendations;
  final bool isGenerating;
  final bool isLoadingRecommendations;
  final String effectiveMode;
  final String? errorMessage;

  /// Last user message that failed to reach the AI Coach; enables "Thử lại".
  final String? retryText;
  final String? applyingProposalId;

  List<AiRecommendation> get activeRecommendations =>
      recommendations.where((r) => r.status == ProposalStatus.pending).toList();

  int get newRecommendationsCount => activeRecommendations.length;

  AiCoachState copyWith({
    List<AiChatMessage>? messages,
    List<AiRecommendation>? recommendations,
    bool? isGenerating,
    bool? isLoadingRecommendations,
    String? effectiveMode,
    String? errorMessage,
    bool clearError = false,
    String? retryText,
    bool clearRetry = false,
    String? applyingProposalId,
    bool clearApplyingProposal = false,
  }) {
    return AiCoachState(
      messages: messages ?? this.messages,
      recommendations: recommendations ?? this.recommendations,
      isGenerating: isGenerating ?? this.isGenerating,
      isLoadingRecommendations:
          isLoadingRecommendations ?? this.isLoadingRecommendations,
      effectiveMode: effectiveMode ?? this.effectiveMode,
      errorMessage: clearError ? null : errorMessage ?? this.errorMessage,
      retryText: clearRetry ? null : retryText ?? this.retryText,
      applyingProposalId: clearApplyingProposal
          ? null
          : applyingProposalId ?? this.applyingProposalId,
    );
  }
}
