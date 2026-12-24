import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import '../../../core/theme/app_theme.dart';
import '../application/ai_coach_controller.dart';
import '../domain/ai_models.dart';
import 'widgets/ai_personalization_banner.dart';

class AiCoachChatScreen extends ConsumerStatefulWidget {
  const AiCoachChatScreen({super.key});

  @override
  ConsumerState<AiCoachChatScreen> createState() => _AiCoachChatScreenState();
}

class _AiCoachChatScreenState extends ConsumerState<AiCoachChatScreen> {
  final _inputController = TextEditingController();
  final _scrollController = ScrollController();

  @override
  void dispose() {
    _inputController.dispose();
    _scrollController.dispose();
    super.dispose();
  }

  Future<void> _send([String? suggestedText]) async {
    final text = suggestedText ?? _inputController.text;
    if (text.trim().isEmpty) return;
    _inputController.clear();
    await ref.read(aiCoachProvider.notifier).send(text);
    if (mounted) {
      await Future<void>.delayed(const Duration(milliseconds: 50));
      if (_scrollController.hasClients) {
        _scrollController.animateTo(
          _scrollController.position.maxScrollExtent,
          duration: const Duration(milliseconds: 250),
          curve: Curves.easeOut,
        );
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    final state = ref.watch(aiCoachProvider);
    final colors = Theme.of(context).colorScheme;

    final quickSuggestions = [
      // Bữa ăn
      (
        '🥗 Gợi ý thực đơn tăng cơ',
        'Gợi ý cho tôi thực đơn tăng cơ giàu protein tối ưu',
      ),
      ('🍳 Bữa sáng nhanh gọn', 'Gợi ý bữa sáng lành mạnh chuẩn bị nhanh gọn'),
      (
        '🍱 Bữa trưa 500 kcal',
        'Hãy lên thực đơn bữa trưa khoảng 500 kcal giàu đạm',
      ),
      ('🥑 Bữa tối nhẹ bụng', 'Gợi ý bữa tối nhẹ bụng dễ tiêu hóa phục hồi cơ'),
      (
        '⚡ Bữa phụ giàu protein',
        'Gợi ý bữa phụ nạp năng lượng trước hoặc sau khi tập',
      ),
      // Buổi tập
      (
        '🏋️ Gợi ý buổi tập Ngực & Tay',
        'Gợi ý cho tôi buổi tập Ngực & Tay sau hiệu quả',
      ),
      (
        '🦅 Gợi ý buổi tập Lưng xô',
        'Gợi ý cho tôi buổi tập Lưng xô & Tay trước Pull Day',
      ),
      (
        '🦵 Gợi ý buổi tập Chân mông',
        'Gợi ý cho tôi buổi tập Chân & Mông toàn diện',
      ),
      (
        '⏱️ Buổi tập Full Body 45\'',
        'Gợi ý buổi tập toàn thân Full Body 45 phút',
      ),
      (
        '⚠️ Đau cổ tay khi Bench Press',
        'Hôm nay tôi bị đau cổ tay, có bài nào thay Bench Press không?',
      ),
    ];

    return Scaffold(
      appBar: AppBar(
        title: const Column(
          children: [
            Text(
              'AI Coach Chat',
              style: TextStyle(fontSize: 16, fontWeight: FontWeight.w800),
            ),
            Text(
              'Hỏi đáp & Hỗ trợ thông minh',
              style: TextStyle(fontSize: 10, color: AppColors.textSecondary),
            ),
          ],
        ),
        actions: [
          IconButton(
            onPressed: () => context.push('/ai/history'),
            icon: const Icon(Icons.history_rounded),
            tooltip: 'Lịch sử trò chuyện',
          ),
        ],
      ),
      body: Column(
        children: [
          Container(
            width: double.infinity,
            padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 8),
            color: state.effectiveMode == 'PERSONALIZED'
                ? AppColors.aiVioletSoft
                : AppColors.amberSoft,
            child: Text(
              state.effectiveMode == 'PERSONALIZED'
                  ? 'AI cá nhân hóa theo dữ liệu đã cho phép'
                  : 'Chế độ kiến thức chung — không dùng dữ liệu cá nhân',
              style: TextStyle(
                fontSize: 11.5,
                fontWeight: FontWeight.w700,
                color: state.effectiveMode == 'PERSONALIZED'
                    ? AppColors.aiViolet
                    : AppColors.amber,
              ),
            ),
          ),
          const AiPersonalizationBanner(
            message:
                'AI Coach đang trả lời theo kiến thức chung. Bật Cá nhân hoá để nhận lời khuyên theo hồ sơ của bạn.',
            margin: EdgeInsets.fromLTRB(12, 8, 12, 0),
          ),
          // Chat Messages List
          Expanded(
            child: ListView.builder(
              controller: _scrollController,
              padding: const EdgeInsets.fromLTRB(14, 12, 14, 16),
              itemCount: state.messages.length + (state.isGenerating ? 1 : 0),
              itemBuilder: (context, index) {
                if (index == state.messages.length) {
                  return const _GeneratingBubble();
                }
                return _MessageBubble(message: state.messages[index]);
              },
            ),
          ),

          if (state.retryText != null && !state.isGenerating)
            Container(
              width: double.infinity,
              padding: const EdgeInsets.fromLTRB(14, 6, 6, 6),
              color: colors.errorContainer.withValues(alpha: 0.35),
              child: Row(
                children: [
                  Icon(Icons.wifi_off_rounded, size: 16, color: colors.error),
                  const SizedBox(width: 8),
                  Expanded(
                    child: Text(
                      'Chưa kết nối được AI Coach.',
                      style: TextStyle(fontSize: 12, color: colors.onSurface),
                    ),
                  ),
                  TextButton.icon(
                    onPressed: () => ref.read(aiCoachProvider.notifier).retry(),
                    icon: const Icon(Icons.refresh_rounded, size: 16),
                    label: const Text('Thử lại'),
                  ),
                ],
              ),
            ),

          if (state.errorMessage != null && state.retryText == null)
            Container(
              width: double.infinity,
              padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 8),
              color: colors.errorContainer.withValues(alpha: 0.45),
              child: Text(
                state.errorMessage!,
                style: TextStyle(fontSize: 12, color: colors.onErrorContainer),
              ),
            ),

          // Horizontal Quick Suggestion Chips (Gợi ý bữa ăn & buổi tập)
          Container(
            padding: const EdgeInsets.symmetric(vertical: 8),
            decoration: BoxDecoration(
              color: colors.surfaceContainer.withValues(alpha: 0.5),
              border: Border(
                top: BorderSide(
                  color: colors.outlineVariant.withValues(alpha: 0.3),
                ),
              ),
            ),
            child: SingleChildScrollView(
              scrollDirection: Axis.horizontal,
              padding: const EdgeInsets.symmetric(horizontal: 12),
              child: Row(
                children: quickSuggestions.map((item) {
                  final (label, prompt) = item;
                  return Padding(
                    padding: const EdgeInsets.only(right: 8),
                    child: ActionChip(
                      label: Text(
                        label,
                        style: const TextStyle(
                          fontSize: 11.5,
                          fontWeight: FontWeight.w700,
                        ),
                      ),
                      backgroundColor: colors.surfaceContainerHighest,
                      shape: RoundedRectangleBorder(
                        borderRadius: BorderRadius.circular(16),
                      ),
                      onPressed: () => _send(prompt),
                    ),
                  );
                }).toList(),
              ),
            ),
          ),

          // Bottom Input Bar
          SafeArea(
            top: false,
            child: Container(
              padding: const EdgeInsets.fromLTRB(12, 8, 12, 10),
              decoration: BoxDecoration(
                color: Theme.of(context).colorScheme.surface,
                border: Border(
                  top: BorderSide(
                    color: Theme.of(context).colorScheme.outlineVariant,
                  ),
                ),
              ),
              child: Row(
                children: [
                  Expanded(
                    child: TextField(
                      controller: _inputController,
                      enabled: !state.isGenerating,
                      textInputAction: TextInputAction.send,
                      onSubmitted: (_) => _send(),
                      decoration: InputDecoration(
                        hintText: 'Hỏi AI về món ăn, buổi tập, bài tập...',
                        hintStyle: TextStyle(
                          fontSize: 13,
                          color: colors.onSurfaceVariant,
                        ),
                        contentPadding: const EdgeInsets.symmetric(
                          horizontal: 14,
                          vertical: 10,
                        ),
                        filled: true,
                        fillColor: colors.surfaceContainer,
                        border: OutlineInputBorder(
                          borderRadius: BorderRadius.circular(20),
                          borderSide: BorderSide.none,
                        ),
                      ),
                    ),
                  ),
                  const SizedBox(width: 8),
                  IconButton.filled(
                    onPressed: state.isGenerating ? null : _send,
                    icon: const Icon(Icons.send_rounded, size: 20),
                  ),
                ],
              ),
            ),
          ),
        ],
      ),
    );
  }
}

class _MessageBubble extends ConsumerWidget {
  const _MessageBubble({required this.message});

  final AiChatMessage message;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final isUser = message.sender == AiMessageSender.user;
    final assistantPayload = message.assistantPayload;
    final colors = Theme.of(context).colorScheme;
    return Align(
      alignment: isUser ? Alignment.centerRight : Alignment.centerLeft,
      child: ConstrainedBox(
        constraints: BoxConstraints(
          maxWidth: MediaQuery.sizeOf(context).width * .88,
        ),
        child: Column(
          crossAxisAlignment: isUser
              ? CrossAxisAlignment.end
              : CrossAxisAlignment.start,
          children: [
            Container(
              margin: const EdgeInsets.only(bottom: 7),
              padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 12),
              decoration: BoxDecoration(
                color: isUser ? colors.primary : colors.surfaceContainerHigh,
                borderRadius: BorderRadius.only(
                  topLeft: const Radius.circular(18),
                  topRight: const Radius.circular(18),
                  bottomLeft: Radius.circular(isUser ? 18 : 4),
                  bottomRight: Radius.circular(isUser ? 4 : 18),
                ),
              ),
              child: Text(
                message.text,
                style: TextStyle(
                  color: isUser ? colors.onPrimary : colors.onSurface,
                  fontSize: 13.5,
                  height: 1.35,
                ),
              ),
            ),
            if (message.proposal
                case final AlternativeExerciseProposal proposal)
              _ReplacementProposalCard(proposal: proposal),
            if (message.proposal case final MealProposal proposal)
              _MealProposalCard(proposal: proposal),
            if (message.proposal case final WorkoutProposal proposal)
              _WorkoutProposalCard(proposal: proposal),
            if (!isUser && assistantPayload != null)
              _AssistantContext(payload: assistantPayload),
            const SizedBox(height: 9),
          ],
        ),
      ),
    );
  }
}

class _AssistantContext extends ConsumerWidget {
  const _AssistantContext({required this.payload});

  final AiAssistantPayload payload;

  static const _evidenceLabels = <String, String>{
    'WORKOUT_INTENT': 'mục tiêu buổi tập',
    'NUTRITION_INTENT': 'mục tiêu dinh dưỡng',
    'RECOVERY_INTENT': 'trạng thái phục hồi',
    'PROGRESS_INTENT': 'tiến độ đã ghi nhận',
    'READINESS_REQUIRED': 'check-in hôm nay',
    'NUTRITION_TARGET_REQUIRED': 'mục tiêu dinh dưỡng',
    'WEIGHT_HISTORY_REQUIRED': 'lịch sử cân nặng',
  };

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final colors = Theme.of(context).colorScheme;
    final evidence = payload.evidenceIds
        .map(
          (id) => _evidenceLabels[id] ?? id.toLowerCase().replaceAll('_', ' '),
        )
        .toSet()
        .toList();
    final showBadge =
        payload.safetyLevel != 'NORMAL' || payload.confidence == 'LOW';
    if (evidence.isEmpty && payload.followUpQuestions.isEmpty && !showBadge) {
      return const SizedBox.shrink();
    }

    return Container(
      width: double.infinity,
      margin: const EdgeInsets.only(bottom: 7),
      padding: const EdgeInsets.all(11),
      decoration: BoxDecoration(
        color: colors.surfaceContainerLow,
        borderRadius: BorderRadius.circular(12),
        border: Border.all(color: colors.outlineVariant),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          if (showBadge)
            Container(
              margin: const EdgeInsets.only(bottom: 8),
              padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 4),
              decoration: BoxDecoration(
                color: payload.safetyLevel == 'CAUTION'
                    ? AppColors.amberSoft
                    : colors.surfaceContainerHighest,
                borderRadius: BorderRadius.circular(20),
              ),
              child: Text(
                payload.safetyLevel == 'CAUTION'
                    ? 'Cần thận trọng'
                    : 'Độ tin cậy thấp',
                style: TextStyle(
                  fontSize: 11,
                  fontWeight: FontWeight.w700,
                  color: payload.safetyLevel == 'CAUTION'
                      ? AppColors.amber
                      : colors.onSurfaceVariant,
                ),
              ),
            ),
          if (evidence.isNotEmpty) ...[
            Text(
              'Dựa trên',
              style: TextStyle(
                color: colors.onSurfaceVariant,
                fontSize: 11,
                fontWeight: FontWeight.w800,
              ),
            ),
            const SizedBox(height: 4),
            Text(
              evidence.join(' • '),
              style: TextStyle(color: colors.onSurfaceVariant, fontSize: 11.5),
            ),
          ],
          if (payload.followUpQuestions.isNotEmpty) ...[
            if (evidence.isNotEmpty) const SizedBox(height: 8),
            Wrap(
              spacing: 6,
              runSpacing: 6,
              children: payload.followUpQuestions
                  .map(
                    (question) => ActionChip(
                      label: Text(question),
                      onPressed: () =>
                          ref.read(aiCoachProvider.notifier).send(question),
                    ),
                  )
                  .toList(),
            ),
          ],
        ],
      ),
    );
  }
}

class _ReplacementProposalCard extends ConsumerWidget {
  const _ReplacementProposalCard({required this.proposal});

  final AlternativeExerciseProposal proposal;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final isPending = proposal.status == ProposalStatus.pending;
    final selected = proposal.alternatives
        .where((item) => item.exerciseId == proposal.selectedExerciseId)
        .firstOrNull;
    return Card(
      margin: EdgeInsets.zero,
      child: Padding(
        padding: const EdgeInsets.all(14),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                Container(
                  padding: const EdgeInsets.all(6),
                  decoration: const BoxDecoration(
                    color: AppColors.aiVioletSoft,
                    shape: BoxShape.circle,
                  ),
                  child: const Icon(
                    Icons.auto_awesome_rounded,
                    size: 16,
                    color: AppColors.aiViolet,
                  ),
                ),
                const SizedBox(width: 8),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      const Text(
                        'GỢI Ý THAY BÀI AI',
                        style: TextStyle(
                          fontSize: 10,
                          fontWeight: FontWeight.w900,
                          color: AppColors.aiViolet,
                          letterSpacing: 0.5,
                        ),
                      ),
                      Text(
                        proposal.originalExerciseName,
                        style: const TextStyle(fontWeight: FontWeight.w800),
                      ),
                    ],
                  ),
                ),
                _StatusChip(status: proposal.status),
              ],
            ),
            const Divider(height: 22),
            ...proposal.alternatives.map((item) {
              final isApplied = item.exerciseId == proposal.selectedExerciseId;
              return Container(
                margin: const EdgeInsets.only(bottom: 8),
                padding: const EdgeInsets.all(10),
                decoration: BoxDecoration(
                  color: isApplied
                      ? Theme.of(
                          context,
                        ).colorScheme.primary.withValues(alpha: 0.12)
                      : Theme.of(context).colorScheme.surfaceContainerHighest,
                  borderRadius: BorderRadius.circular(12),
                  border: Border.all(
                    color: isApplied
                        ? Theme.of(context).colorScheme.primary
                        : Colors.transparent,
                  ),
                ),
                child: Row(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Expanded(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(
                            item.name,
                            style: const TextStyle(fontWeight: FontWeight.w800),
                          ),
                          const SizedBox(height: 2),
                          Text(
                            'Thiết bị: ${item.equipment} • Nhóm cơ: ${item.targetMuscles.join(', ')}',
                            style: const TextStyle(fontSize: 11),
                          ),
                          const SizedBox(height: 4),
                          Text(
                            item.reason,
                            style: TextStyle(
                              fontSize: 11,
                              color: Theme.of(
                                context,
                              ).colorScheme.onSurfaceVariant,
                            ),
                          ),
                        ],
                      ),
                    ),
                    if (isPending)
                      FilledButton.tonal(
                        onPressed: () =>
                            _confirmReplacement(context, ref, item),
                        child: const Text(
                          'Chọn bài này',
                          style: TextStyle(fontSize: 11),
                        ),
                      ),
                  ],
                ),
              );
            }),
            Container(
              margin: const EdgeInsets.only(top: 6),
              padding: const EdgeInsets.all(10),
              decoration: BoxDecoration(
                color: Colors.amber.withValues(alpha: 0.1),
                borderRadius: BorderRadius.circular(10),
              ),
              child: Row(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  const Icon(
                    Icons.warning_amber_rounded,
                    color: Colors.amber,
                    size: 16,
                  ),
                  const SizedBox(width: 6),
                  Expanded(
                    child: Text(
                      proposal.warning,
                      style: const TextStyle(fontSize: 11),
                    ),
                  ),
                ],
              ),
            ),
            if (isPending)
              TextButton(
                onPressed: () => ref
                    .read(aiCoachProvider.notifier)
                    .dismissProposal(proposal.id),
                child: const Text('Bỏ qua'),
              ),
            if (selected != null)
              Padding(
                padding: const EdgeInsets.only(top: 8),
                child: Text(
                  'Đã thay bằng ${selected.name}',
                  style: const TextStyle(
                    color: Colors.greenAccent,
                    fontWeight: FontWeight.w800,
                  ),
                ),
              ),
          ],
        ),
      ),
    );
  }

  Future<void> _confirmReplacement(
    BuildContext context,
    WidgetRef ref,
    AlternativeExerciseItem alternative,
  ) async {
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (dialogContext) => AlertDialog(
        title: const Text('Xác nhận thay bài tập?'),
        content: Text(
          'Chỉ thay ${proposal.originalExerciseName} bằng ${alternative.name}. Các bài khác và tiến độ của chúng sẽ được giữ nguyên.',
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(dialogContext, false),
            child: const Text('Quay lại'),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(dialogContext, true),
            child: const Text('Xác nhận thay bài'),
          ),
        ],
      ),
    );
    if (confirmed == true) {
      ref
          .read(aiCoachProvider.notifier)
          .applyReplacement(proposal.id, alternative.exerciseId);
    }
  }
}

class _MealProposalCard extends ConsumerWidget {
  const _MealProposalCard({required this.proposal});

  final MealProposal proposal;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final isApplying =
        ref.watch(aiCoachProvider).applyingProposalId == proposal.id;
    return Card(
      margin: EdgeInsets.zero,
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(16),
        side: BorderSide(
          color: Theme.of(context).colorScheme.primary.withValues(alpha: 0.3),
        ),
      ),
      child: Padding(
        padding: const EdgeInsets.all(14),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                Container(
                  padding: const EdgeInsets.all(6),
                  decoration: BoxDecoration(
                    color: AppColors.aiVioletSoft,
                    shape: BoxShape.circle,
                  ),
                  child: const Icon(
                    Icons.restaurant_rounded,
                    size: 16,
                    color: AppColors.aiViolet,
                  ),
                ),
                const SizedBox(width: 8),
                Expanded(
                  child: Text(
                    proposal.mealName,
                    style: const TextStyle(
                      fontWeight: FontWeight.w900,
                      fontSize: 14,
                    ),
                  ),
                ),
                _StatusChip(status: proposal.status),
              ],
            ),
            const Divider(height: 18),
            ...proposal.items.map(
              (item) => Padding(
                padding: const EdgeInsets.symmetric(vertical: 3),
                child: Row(
                  mainAxisAlignment: MainAxisAlignment.spaceBetween,
                  children: [
                    Expanded(
                      child: Text(
                        '• ${item.name} (${item.serving})',
                        style: const TextStyle(
                          fontSize: 12.5,
                          fontWeight: FontWeight.w600,
                        ),
                      ),
                    ),
                    Text.rich(
                      TextSpan(
                        children: [
                          TextSpan(
                            text: '${item.calories} kcal',
                            style: const TextStyle(
                              color: AppColors.nutritionCalories,
                            ),
                          ),
                          TextSpan(
                            text: ' • ',
                            style: const TextStyle(
                              color: AppColors.textSecondary,
                            ),
                          ),
                          TextSpan(
                            text: '${item.protein}g đạm',
                            style: const TextStyle(
                              color: AppColors.nutritionProtein,
                            ),
                          ),
                        ],
                      ),
                      style: const TextStyle(
                        fontSize: 11,
                        color: AppColors.textSecondary,
                      ),
                    ),
                  ],
                ),
              ),
            ),
            const SizedBox(height: 10),
            Container(
              padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 6),
              decoration: BoxDecoration(
                color: Theme.of(context).colorScheme.surfaceContainer,
                borderRadius: BorderRadius.circular(10),
              ),
              child: Row(
                mainAxisAlignment: MainAxisAlignment.spaceBetween,
                children: [
                  Text(
                    'Tổng dinh dưỡng:',
                    style: TextStyle(
                      fontSize: 12,
                      color: Theme.of(context).colorScheme.onSurfaceVariant,
                    ),
                  ),
                  Text.rich(
                    TextSpan(
                      children: [
                        TextSpan(
                          text: '${proposal.totalCalories} kcal',
                          style: const TextStyle(
                            color: AppColors.nutritionCalories,
                          ),
                        ),
                        TextSpan(
                          text: ' • ',
                          style: const TextStyle(
                            color: AppColors.textSecondary,
                          ),
                        ),
                        TextSpan(
                          text:
                              '${proposal.totalProtein.toStringAsFixed(1)}g Protein',
                          style: const TextStyle(
                            color: AppColors.nutritionProtein,
                          ),
                        ),
                      ],
                    ),
                    style: TextStyle(
                      fontSize: 12.5,
                      fontWeight: FontWeight.w900,
                      color: Theme.of(context).colorScheme.primary,
                    ),
                  ),
                ],
              ),
            ),
            const SizedBox(height: 8),
            Text(
              proposal.reason,
              style: TextStyle(
                fontSize: 11.5,
                color: Theme.of(context).colorScheme.onSurfaceVariant,
                height: 1.25,
              ),
            ),
            if (proposal.status == ProposalStatus.pending) ...[
              const SizedBox(height: 12),
              Align(
                alignment: Alignment.centerLeft,
                child: TextButton.icon(
                  onPressed: isApplying
                      ? null
                      : () async {
                          final multiplier = await _mealServingDialog(context);
                          if (multiplier == null || !context.mounted) return;
                          await ref
                              .read(aiCoachProvider.notifier)
                              .applyMealWithServingMultiplier(
                                proposal.id,
                                multiplier,
                              );
                        },
                  icon: const Icon(Icons.tune_rounded, size: 17),
                  label: const Text('Chỉnh khẩu phần rồi áp dụng'),
                ),
              ),
              Row(
                children: [
                  Expanded(
                    child: FilledButton(
                      onPressed: isApplying
                          ? null
                          : () => ref
                                .read(aiCoachProvider.notifier)
                                .applyMeal(proposal.id),
                      child: isApplying
                          ? const SizedBox.square(
                              dimension: 18,
                              child: CircularProgressIndicator(strokeWidth: 2),
                            )
                          : const Text(
                              'Áp dụng vào thực đơn',
                              style: TextStyle(fontWeight: FontWeight.w800),
                            ),
                    ),
                  ),
                  const SizedBox(width: 8),
                  OutlinedButton(
                    onPressed: () => ref
                        .read(aiCoachProvider.notifier)
                        .dismissProposal(proposal.id),
                    child: const Text('Bỏ qua'),
                  ),
                ],
              ),
            ],
          ],
        ),
      ),
    );
  }
}

class _WorkoutProposalCard extends ConsumerWidget {
  const _WorkoutProposalCard({required this.proposal});

  final WorkoutProposal proposal;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final colors = Theme.of(context).colorScheme;
    final isApplying =
        ref.watch(aiCoachProvider).applyingProposalId == proposal.id;

    return Card(
      margin: EdgeInsets.zero,
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(16),
        side: const BorderSide(color: AppColors.aiVioletBorder),
      ),
      child: Padding(
        padding: const EdgeInsets.all(14),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                Container(
                  padding: const EdgeInsets.all(6),
                  decoration: const BoxDecoration(
                    color: AppColors.aiVioletSoft,
                    shape: BoxShape.circle,
                  ),
                  child: const Icon(
                    Icons.auto_awesome_rounded,
                    size: 16,
                    color: AppColors.aiViolet,
                  ),
                ),
                const SizedBox(width: 8),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(
                        proposal.workoutTitle,
                        style: const TextStyle(
                          fontWeight: FontWeight.w900,
                          fontSize: 14,
                        ),
                      ),
                      Text(
                        '${proposal.focusArea} • ~${proposal.durationMinutes} phút',
                        style: TextStyle(
                          fontSize: 11,
                          color: colors.onSurfaceVariant,
                        ),
                      ),
                    ],
                  ),
                ),
                _StatusChip(status: proposal.status),
              ],
            ),
            const Divider(height: 18),
            ...proposal.items.map((item) {
              return Container(
                margin: const EdgeInsets.only(bottom: 6),
                padding: const EdgeInsets.symmetric(
                  horizontal: 10,
                  vertical: 8,
                ),
                decoration: BoxDecoration(
                  color: colors.surfaceContainerHighest,
                  borderRadius: BorderRadius.circular(10),
                ),
                child: Row(
                  children: [
                    Expanded(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(
                            item.name,
                            style: const TextStyle(
                              fontSize: 12.5,
                              fontWeight: FontWeight.w800,
                            ),
                          ),
                          Text(
                            'Tác động: ${item.targetMuscle} • Nghỉ: ${item.restSeconds}s',
                            style: TextStyle(
                              fontSize: 10.5,
                              color: colors.onSurfaceVariant,
                            ),
                          ),
                        ],
                      ),
                    ),
                    Container(
                      padding: const EdgeInsets.symmetric(
                        horizontal: 8,
                        vertical: 3,
                      ),
                      decoration: BoxDecoration(
                        color: colors.primary.withValues(alpha: 0.15),
                        borderRadius: BorderRadius.circular(8),
                      ),
                      child: Text(
                        item.setsReps,
                        style: TextStyle(
                          fontSize: 10.5,
                          fontWeight: FontWeight.w800,
                          color: colors.primary,
                        ),
                      ),
                    ),
                  ],
                ),
              );
            }),
            const SizedBox(height: 6),
            Text(
              proposal.reason,
              style: TextStyle(
                fontSize: 11.5,
                color: colors.onSurfaceVariant,
                height: 1.25,
              ),
            ),
            if (proposal.status == ProposalStatus.pending) ...[
              const SizedBox(height: 12),
              Align(
                alignment: Alignment.centerLeft,
                child: TextButton.icon(
                  onPressed: isApplying
                      ? null
                      : () async {
                          final sets = await _workoutSetsDialog(context);
                          if (sets == null || !context.mounted) return;
                          await ref
                              .read(aiCoachProvider.notifier)
                              .applyWorkoutWithSets(proposal.id, sets);
                        },
                  icon: const Icon(Icons.tune_rounded, size: 17),
                  label: const Text('Chỉnh số hiệp rồi áp dụng'),
                ),
              ),
              Row(
                children: [
                  Expanded(
                    child: FilledButton.icon(
                      onPressed: isApplying
                          ? null
                          : () async {
                              await ref
                                  .read(aiCoachProvider.notifier)
                                  .applyWorkout(proposal.id);
                            },
                      icon: isApplying
                          ? const SizedBox.square(
                              dimension: 18,
                              child: CircularProgressIndicator(strokeWidth: 2),
                            )
                          : const Icon(Icons.play_arrow_rounded, size: 18),
                      label: Text(
                        isApplying ? 'Đang áp dụng...' : 'Áp dụng vào lịch tập',
                        style: const TextStyle(fontWeight: FontWeight.w800),
                      ),
                    ),
                  ),
                  const SizedBox(width: 8),
                  OutlinedButton(
                    onPressed: () => ref
                        .read(aiCoachProvider.notifier)
                        .dismissProposal(proposal.id),
                    child: const Text('Bỏ qua'),
                  ),
                ],
              ),
            ],
          ],
        ),
      ),
    );
  }
}

Future<double?> _mealServingDialog(BuildContext context) {
  return showDialog<double>(
    context: context,
    builder: (context) => SimpleDialog(
      title: const Text('Chọn khẩu phần'),
      children: [0.5, 1.0, 1.5, 2.0]
          .map(
            (value) => SimpleDialogOption(
              onPressed: () => Navigator.pop(context, value),
              child: Text('${value.toStringAsFixed(1)} khẩu phần'),
            ),
          )
          .toList(),
    ),
  );
}

Future<int?> _workoutSetsDialog(BuildContext context) {
  return showDialog<int>(
    context: context,
    builder: (context) => SimpleDialog(
      title: const Text('Số hiệp cho mỗi bài'),
      children: [2, 3, 4, 5]
          .map(
            (value) => SimpleDialogOption(
              onPressed: () => Navigator.pop(context, value),
              child: Text('$value hiệp'),
            ),
          )
          .toList(),
    ),
  );
}

class _StatusChip extends StatelessWidget {
  const _StatusChip({required this.status});

  final ProposalStatus status;

  @override
  Widget build(BuildContext context) {
    final label = switch (status) {
      ProposalStatus.pending => 'Chờ xác nhận',
      ProposalStatus.applied => 'Đã áp dụng',
      ProposalStatus.dismissed => 'Đã bỏ qua',
    };
    return Chip(
      visualDensity: VisualDensity.compact,
      label: Text(label, style: const TextStyle(fontSize: 9)),
    );
  }
}

class _GeneratingBubble extends StatelessWidget {
  const _GeneratingBubble();

  @override
  Widget build(BuildContext context) {
    return const Align(
      alignment: Alignment.centerLeft,
      child: Padding(
        padding: EdgeInsets.symmetric(vertical: 8),
        child: Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            SizedBox(
              width: 18,
              height: 18,
              child: CircularProgressIndicator(
                strokeWidth: 2,
                color: AppColors.aiViolet,
              ),
            ),
            SizedBox(width: 9),
            Text(
              'AI Coach đang phân tích yêu cầu...',
              style: TextStyle(fontSize: 13, color: AppColors.textSecondary),
            ),
          ],
        ),
      ),
    );
  }
}
