import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../core/network/api_error_handler.dart';
import '../../../core/theme/app_theme.dart';
import '../application/readiness_controller.dart';
import '../domain/readiness_checkin.dart';

enum ReadinessPromptResult { saved, savedHighPain, skipped }

Future<ReadinessPromptResult?> showReadinessCheckinSheet(
  BuildContext context, {
  required WidgetRef ref,
  ReadinessCheckin? existing,
  int? availableMinutes,
}) {
  return showModalBottomSheet<ReadinessPromptResult>(
    context: context,
    isScrollControlled: true,
    useSafeArea: true,
    backgroundColor: Colors.transparent,
    builder: (_) => ReadinessCheckinSheet(
      existing: existing,
      availableMinutes: availableMinutes,
    ),
  );
}

class ReadinessCheckinSheet extends ConsumerStatefulWidget {
  const ReadinessCheckinSheet({
    super.key,
    this.existing,
    this.availableMinutes,
  });

  final ReadinessCheckin? existing;
  final int? availableMinutes;

  @override
  ConsumerState<ReadinessCheckinSheet> createState() =>
      _ReadinessCheckinSheetState();
}

class _ReadinessCheckinSheetState extends ConsumerState<ReadinessCheckinSheet> {
  late double _energy;
  late double _soreness;
  late double _pain;
  late Set<PainArea> _painAreas;
  String? _localError;

  @override
  void initState() {
    super.initState();
    _energy = (widget.existing?.energyLevel ?? 3).toDouble();
    _soreness = (widget.existing?.overallSoreness ?? 2).toDouble();
    _pain = (widget.existing?.painLevel ?? 0).toDouble();
    _painAreas = {...?widget.existing?.painAreas};
  }

  @override
  Widget build(BuildContext context) {
    final colors = Theme.of(context).colorScheme;
    final saving = ref.watch(readinessProvider).isSaving;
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
        padding: EdgeInsets.fromLTRB(
          20,
          12,
          20,
          20 + MediaQuery.viewInsetsOf(context).bottom,
        ),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Center(
              child: Container(
                width: 42,
                height: 4,
                decoration: BoxDecoration(
                  color: colors.outlineVariant,
                  borderRadius: BorderRadius.circular(2),
                ),
              ),
            ),
            const SizedBox(height: 18),
            const Text(
              'Thể trạng hôm nay',
              style: TextStyle(
                fontSize: 21,
                fontWeight: FontWeight.w900,
                color: AppColors.textPrimary,
              ),
            ),
            const SizedBox(height: 6),
            Text(
              'Khoảng 20 giây để AI tránh đề xuất quá sức. Bạn có thể bỏ qua.',
              style: TextStyle(color: colors.onSurfaceVariant, height: 1.35),
            ),
            const SizedBox(height: 18),
            _ScaleInput(
              key: const Key('readiness_energy'),
              title: 'Năng lượng',
              value: _energy,
              min: 1,
              max: 5,
              onChanged: saving
                  ? null
                  : (value) => setState(() => _energy = value),
            ),
            _ScaleInput(
              key: const Key('readiness_soreness'),
              title: 'Độ nhức mỏi',
              value: _soreness,
              min: 0,
              max: 10,
              onChanged: saving
                  ? null
                  : (value) => setState(() => _soreness = value),
            ),
            _ScaleInput(
              key: const Key('readiness_pain'),
              title: 'Mức đau hoặc khó chịu',
              value: _pain,
              min: 0,
              max: 10,
              onChanged: saving
                  ? null
                  : (value) => setState(() {
                      _pain = value;
                      if (value == 0) _painAreas.clear();
                    }),
            ),
            if (_pain > 0) ...[
              const SizedBox(height: 4),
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
                    onSelected: saving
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
                key: const Key('readiness_high_pain_warning'),
                padding: const EdgeInsets.all(12),
                decoration: BoxDecoration(
                  color: colors.errorContainer,
                  borderRadius: BorderRadius.circular(12),
                ),
                child: Text(
                  'Mức đau này không phù hợp để AI tạo buổi tập cường độ. Hãy ưu tiên nghỉ và cân nhắc trao đổi với chuyên gia y tế nếu đau nghiêm trọng hoặc kéo dài.',
                  style: TextStyle(
                    color: colors.onErrorContainer,
                    fontWeight: FontWeight.w700,
                    height: 1.35,
                  ),
                ),
              ),
            ],
            if (_localError != null) ...[
              const SizedBox(height: 12),
              Text(
                _localError!,
                key: const Key('readiness_save_error'),
                style: TextStyle(
                  color: colors.error,
                  fontWeight: FontWeight.w700,
                ),
              ),
            ],
            const SizedBox(height: 18),
            FilledButton(
              key: const Key('readiness_save'),
              onPressed: saving ? null : _save,
              child: saving
                  ? const SizedBox.square(
                      dimension: 20,
                      child: CircularProgressIndicator(strokeWidth: 2),
                    )
                  : Text(
                      highPain ? 'Lưu và không tạo buổi tập' : 'Lưu thể trạng',
                    ),
            ),
            TextButton(
              key: const Key('readiness_skip'),
              onPressed: saving
                  ? null
                  : () => Navigator.pop(context, ReadinessPromptResult.skipped),
              child: const Text('Bỏ qua lần này'),
            ),
          ],
        ),
      ),
    );
  }

  Future<void> _save() async {
    if (_pain > 0 && _painAreas.isEmpty) {
      setState(() => _localError = 'Hãy chọn ít nhất một vị trí đau.');
      return;
    }
    final draft = ReadinessDraft(
      energyLevel: _energy.round(),
      overallSoreness: _soreness.round(),
      painLevel: _pain.round(),
      painAreas: _painAreas,
      availableMinutes: widget.availableMinutes?.clamp(10, 240),
    );
    try {
      final saved = await ref.read(readinessProvider.notifier).save(draft);
      if (!mounted) return;
      Navigator.pop(
        context,
        saved.requiresSafetyPause
            ? ReadinessPromptResult.savedHighPain
            : ReadinessPromptResult.saved,
      );
    } catch (error) {
      if (!mounted) return;
      setState(() {
        _localError =
            '${ApiErrorHandler.getMessage(error)} Dữ liệu bạn vừa nhập vẫn được giữ.';
      });
    }
  }
}

class _ScaleInput extends StatelessWidget {
  const _ScaleInput({
    super.key,
    required this.title,
    required this.value,
    required this.min,
    required this.max,
    required this.onChanged,
  });

  final String title;
  final double value;
  final double min;
  final double max;
  final ValueChanged<double>? onChanged;

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: const EdgeInsets.only(bottom: 10),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Expanded(
                child: Text(
                  title,
                  style: const TextStyle(fontWeight: FontWeight.w800),
                ),
              ),
              Text(
                value.round().toString(),
                style: const TextStyle(
                  color: AppColors.primary,
                  fontSize: 17,
                  fontWeight: FontWeight.w900,
                ),
              ),
            ],
          ),
          Slider(
            value: value,
            min: min,
            max: max,
            divisions: (max - min).round(),
            label: value.round().toString(),
            onChanged: onChanged,
          ),
        ],
      ),
    );
  }
}
