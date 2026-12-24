import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../../core/network/api_error_handler.dart';
import '../../../../core/theme/app_theme.dart';
import '../../../readiness/domain/readiness_checkin.dart';
import '../../data/workout_feedback_repository.dart';

Future<void> showWorkoutFeedbackSheet(
  BuildContext context, {
  required int workoutLogId,
}) {
  return showModalBottomSheet<void>(
    context: context,
    isScrollControlled: true,
    useSafeArea: true,
    isDismissible: false,
    backgroundColor: Colors.transparent,
    builder: (_) => WorkoutFeedbackSheet(workoutLogId: workoutLogId),
  );
}

class WorkoutFeedbackSheet extends ConsumerStatefulWidget {
  const WorkoutFeedbackSheet({super.key, required this.workoutLogId});
  final int workoutLogId;

  @override
  ConsumerState<WorkoutFeedbackSheet> createState() =>
      _WorkoutFeedbackSheetState();
}

class _WorkoutFeedbackSheetState extends ConsumerState<WorkoutFeedbackSheet> {
  double _rpe = 7;
  double _pain = 0;
  WorkoutDifficulty _difficulty = WorkoutDifficulty.appropriate;
  final Set<PainArea> _painAreas = {};
  bool _saving = false;
  String? _error;

  @override
  Widget build(BuildContext context) {
    final colors = Theme.of(context).colorScheme;
    final highPain = _pain >= 7;
    return Container(
      constraints: BoxConstraints(
        maxHeight: MediaQuery.sizeOf(context).height * 0.9,
      ),
      decoration: BoxDecoration(
        color: colors.surface,
        borderRadius: const BorderRadius.vertical(top: Radius.circular(24)),
      ),
      child: SingleChildScrollView(
        padding: const EdgeInsets.fromLTRB(20, 16, 20, 24),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            const Text(
              'Buổi tập vừa rồi thế nào?',
              style: TextStyle(
                fontSize: 21,
                fontWeight: FontWeight.w900,
                color: AppColors.textPrimary,
              ),
            ),
            const SizedBox(height: 6),
            Text(
              'Phản hồi này giúp AI điều chỉnh buổi sau sát với cơ thể bạn hơn.',
              style: TextStyle(color: colors.onSurfaceVariant),
            ),
            const SizedBox(height: 18),
            _FeedbackSlider(
              key: const Key('feedback_rpe'),
              label: 'Cảm nhận gắng sức (RPE)',
              value: _rpe,
              min: 1,
              max: 10,
              onChanged: _saving
                  ? null
                  : (value) => setState(() => _rpe = value),
            ),
            const Text('Độ khó', style: TextStyle(fontWeight: FontWeight.w800)),
            const SizedBox(height: 8),
            SegmentedButton<WorkoutDifficulty>(
              segments: const [
                ButtonSegment(
                  value: WorkoutDifficulty.tooEasy,
                  label: Text('Dễ'),
                ),
                ButtonSegment(
                  value: WorkoutDifficulty.appropriate,
                  label: Text('Vừa'),
                ),
                ButtonSegment(
                  value: WorkoutDifficulty.tooHard,
                  label: Text('Khó'),
                ),
              ],
              selected: {_difficulty},
              onSelectionChanged: _saving
                  ? null
                  : (value) => setState(() => _difficulty = value.single),
            ),
            const SizedBox(height: 16),
            _FeedbackSlider(
              key: const Key('feedback_pain'),
              label: 'Đau hoặc khó chịu khi tập',
              value: _pain,
              min: 0,
              max: 10,
              onChanged: _saving
                  ? null
                  : (value) => setState(() {
                      _pain = value;
                      if (value == 0) _painAreas.clear();
                    }),
            ),
            if (_pain > 0) ...[
              const Text(
                'Vị trí đau',
                style: TextStyle(fontWeight: FontWeight.w800),
              ),
              const SizedBox(height: 8),
              Wrap(
                spacing: 7,
                runSpacing: 6,
                children: PainArea.values.map((area) {
                  return FilterChip(
                    label: Text(area.label),
                    selected: _painAreas.contains(area),
                    onSelected: _saving
                        ? null
                        : (selected) => setState(() {
                            selected
                                ? _painAreas.add(area)
                                : _painAreas.remove(area);
                          }),
                  );
                }).toList(),
              ),
            ],
            if (highPain) ...[
              const SizedBox(height: 14),
              Container(
                key: const Key('feedback_high_pain_warning'),
                padding: const EdgeInsets.all(12),
                decoration: BoxDecoration(
                  color: colors.errorContainer,
                  borderRadius: BorderRadius.circular(12),
                ),
                child: Text(
                  'Hãy ưu tiên hồi phục. Nếu đau nghiêm trọng, tăng dần hoặc kéo dài, hãy cân nhắc trao đổi với chuyên gia y tế.',
                  style: TextStyle(
                    color: colors.onErrorContainer,
                    fontWeight: FontWeight.w700,
                  ),
                ),
              ),
            ],
            if (_error != null) ...[
              const SizedBox(height: 12),
              Text(_error!, style: TextStyle(color: colors.error)),
            ],
            const SizedBox(height: 18),
            FilledButton(
              key: const Key('feedback_save'),
              onPressed: _saving ? null : _save,
              child: _saving
                  ? const SizedBox.square(
                      dimension: 20,
                      child: CircularProgressIndicator(strokeWidth: 2),
                    )
                  : const Text('Lưu phản hồi'),
            ),
            TextButton(
              key: const Key('feedback_skip'),
              onPressed: _saving ? null : () => Navigator.pop(context),
              child: const Text('Bỏ qua'),
            ),
          ],
        ),
      ),
    );
  }

  Future<void> _save() async {
    if (_pain > 0 && _painAreas.isEmpty) {
      setState(() => _error = 'Hãy chọn ít nhất một vị trí đau.');
      return;
    }
    setState(() {
      _saving = true;
      _error = null;
    });
    try {
      await ref
          .read(workoutFeedbackRepositoryProvider)
          .save(
            widget.workoutLogId,
            WorkoutFeedbackDraft(
              sessionRpe: _rpe.round(),
              difficulty: _difficulty,
              painDuringWorkout: _pain.round(),
              painAreas: _painAreas,
            ),
          );
      if (mounted) Navigator.pop(context);
    } catch (error) {
      if (!mounted) return;
      setState(() {
        _saving = false;
        _error = ApiErrorHandler.getMessage(error);
      });
    }
  }
}

class _FeedbackSlider extends StatelessWidget {
  const _FeedbackSlider({
    super.key,
    required this.label,
    required this.value,
    required this.min,
    required this.max,
    required this.onChanged,
  });

  final String label;
  final double value;
  final double min;
  final double max;
  final ValueChanged<double>? onChanged;

  @override
  Widget build(BuildContext context) {
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Row(
          children: [
            Expanded(
              child: Text(
                label,
                style: const TextStyle(fontWeight: FontWeight.w800),
              ),
            ),
            Text(
              value.round().toString(),
              style: const TextStyle(
                color: AppColors.primary,
                fontWeight: FontWeight.w900,
                fontSize: 17,
              ),
            ),
          ],
        ),
        Slider(
          value: value,
          min: min,
          max: max,
          divisions: (max - min).round(),
          onChanged: onChanged,
        ),
      ],
    );
  }
}
