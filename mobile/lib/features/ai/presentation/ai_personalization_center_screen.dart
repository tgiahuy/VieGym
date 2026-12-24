import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import '../../../core/theme/app_theme.dart';
import '../data/ai_repository.dart';
import '../domain/ai_personalization_models.dart';

final aiPersonalizationCenterProvider =
    FutureProvider<AiPersonalizationCenterData>((ref) {
      return ref.watch(aiRepositoryProvider).getPersonalizationCenter();
    });

class AiPersonalizationCenterScreen extends ConsumerWidget {
  const AiPersonalizationCenterScreen({super.key});

  static const _purposeLabels = {
    'WORKOUT_PLAN': 'Giáo án luyện tập',
    'MEAL_PLAN': 'Thực đơn',
    'CHAT': 'Chat AI Coach',
    'DAILY_RECOMMENDATION': 'Đề xuất hằng ngày',
  };
  static const _featureLabels = {
    'healthProfile': ('Hồ sơ thể chất', 'healthProfile'),
    'weightTrend': ('Xu hướng cân nặng', 'weight'),
    'nutritionAdherence': ('Nhật ký dinh dưỡng', 'foodPreferences'),
    'readinessToday': ('Trạng thái hôm nay', 'readiness'),
    'workoutLoad': ('Tải và mức độ tuân thủ tập luyện', 'trainingPreferences'),
    'exerciseCapability': ('Năng lực theo bài tập', 'trainingPreferences'),
    'muscleRecovery': ('Phục hồi nhóm cơ', 'readiness'),
    'workoutFeedback': ('Phản hồi sau buổi tập', 'trainingPreferences'),
  };

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final state = ref.watch(aiPersonalizationCenterProvider);
    return Scaffold(
      appBar: AppBar(
        title: const Text(
          'Dữ liệu cá nhân hoá AI',
          style: TextStyle(fontWeight: FontWeight.w900),
        ),
      ),
      body: state.when(
        loading: () => const Center(child: CircularProgressIndicator()),
        error: (_, _) => _ErrorView(
          onRetry: () => ref.invalidate(aiPersonalizationCenterProvider),
        ),
        data: (data) => RefreshIndicator(
          onRefresh: () async {
            ref.invalidate(aiPersonalizationCenterProvider);
            await ref.read(aiPersonalizationCenterProvider.future);
          },
          child: ListView(
            padding: const EdgeInsets.fromLTRB(16, 12, 16, 32),
            children: [
              _ConsentCard(enabled: data.enabled),
              if (!data.enabled) ...[
                const SizedBox(height: 12),
                FilledButton.icon(
                  onPressed: () => context.push('/ai/consent'),
                  icon: const Icon(Icons.privacy_tip_outlined),
                  label: const Text('Xem và bật quyền cá nhân hoá'),
                ),
              ] else ...[
                const SizedBox(height: 20),
                const _SectionTitle('Mức độ đầy đủ theo chức năng'),
                const SizedBox(height: 8),
                ...data.completenessByPurpose.entries.map(
                  (entry) => _CompletenessTile(
                    label: _purposeLabels[entry.key] ?? entry.key,
                    data: entry.value,
                  ),
                ),
                const SizedBox(height: 20),
                const _SectionTitle('Dữ liệu AI đang sử dụng'),
                const SizedBox(height: 8),
                ...data.features.entries.map((entry) {
                  final descriptor =
                      _featureLabels[entry.key] ?? (entry.key, 'healthProfile');
                  final route = data.deepLinks[descriptor.$2];
                  return _FeatureCard(
                    label: descriptor.$1,
                    data: entry.value,
                    onEdit: route == null ? null : () => context.push(route),
                  );
                }),
              ],
              const SizedBox(height: 16),
              const Text(
                'AI chỉ nhận các feature đã được backend tổng hợp, kèm độ mới và độ tin cậy. '
                'Ứng dụng không gửi toàn bộ nhật ký thô cho mô hình AI.',
                style: TextStyle(fontSize: 12, color: AppColors.textSecondary),
              ),
            ],
          ),
        ),
      ),
    );
  }
}

class _ConsentCard extends StatelessWidget {
  const _ConsentCard({required this.enabled});
  final bool enabled;

  @override
  Widget build(BuildContext context) => Card(
    child: ListTile(
      leading: Icon(
        enabled ? Icons.verified_user_rounded : Icons.shield_outlined,
        color: enabled ? AppColors.success : AppColors.textSecondary,
      ),
      title: Text(
        enabled ? 'Cá nhân hoá đang bật' : 'Cá nhân hoá đang tắt',
        style: const TextStyle(fontWeight: FontWeight.w800),
      ),
      subtitle: Text(
        enabled
            ? 'Bạn có thể xem và sửa từng nguồn dữ liệu bên dưới.'
            : 'Không có feature cá nhân nào được trả về khi quyền đang tắt.',
      ),
    ),
  );
}

class _CompletenessTile extends StatelessWidget {
  const _CompletenessTile({required this.label, required this.data});
  final String label;
  final Map<String, dynamic> data;

  @override
  Widget build(BuildContext context) {
    final score = (data['score'] as num?)?.toInt() ?? 0;
    final missingFeatures = (data['missingFeatures'] as List? ?? const [])
        .map((item) => item.toString())
        .toList(growable: false);
    final missingLabels = missingFeatures
        .map(
          (key) => AiPersonalizationCenterScreen._featureLabels[key]?.$1 ?? key,
        )
        .take(3)
        .join(', ');
    return Card(
      margin: const EdgeInsets.only(bottom: 8),
      child: Padding(
        padding: const EdgeInsets.all(14),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                Expanded(
                  child: Text(
                    label,
                    style: const TextStyle(fontWeight: FontWeight.w700),
                  ),
                ),
                Text(
                  '$score%',
                  style: const TextStyle(fontWeight: FontWeight.w900),
                ),
              ],
            ),
            const SizedBox(height: 8),
            LinearProgressIndicator(value: score.clamp(0, 100) / 100),
            if (missingFeatures.isNotEmpty) ...[
              const SizedBox(height: 6),
              Text(
                '${missingFeatures.length} nhóm dữ liệu còn thiếu: '
                '$missingLabels${missingFeatures.length > 3 ? ', …' : ''}',
                style: const TextStyle(fontSize: 12),
              ),
            ],
          ],
        ),
      ),
    );
  }
}

class _FeatureCard extends StatelessWidget {
  const _FeatureCard({required this.label, required this.data, this.onEdit});
  final String label;
  final Map<String, dynamic> data;
  final VoidCallback? onEdit;

  @override
  Widget build(BuildContext context) {
    final confidence = '${data['confidence'] ?? 'INSUFFICIENT'}';
    final freshness = '${data['freshness'] ?? 'MISSING'}';
    final samples = (data['sampleSize'] as num?)?.toInt() ?? 0;
    final observedAt = DateTime.tryParse('${data['observedAt'] ?? ''}');
    final updatedLabel = observedAt == null
        ? 'Chưa có lần cập nhật'
        : 'Cập nhật ${observedAt.day.toString().padLeft(2, '0')}/'
              '${observedAt.month.toString().padLeft(2, '0')}/'
              '${observedAt.year}';
    return Card(
      margin: const EdgeInsets.only(bottom: 8),
      child: ListTile(
        title: Text(label, style: const TextStyle(fontWeight: FontWeight.w700)),
        subtitle: Text(
          'Độ tin cậy: $confidence • Độ mới: $freshness • $samples mẫu\n'
          '$updatedLabel',
          style: const TextStyle(fontSize: 12),
        ),
        trailing: onEdit == null
            ? null
            : IconButton(
                tooltip: 'Xem hoặc cập nhật',
                onPressed: onEdit,
                icon: const Icon(Icons.edit_outlined),
              ),
      ),
    );
  }
}

class _SectionTitle extends StatelessWidget {
  const _SectionTitle(this.text);
  final String text;

  @override
  Widget build(BuildContext context) => Text(
    text,
    style: const TextStyle(fontWeight: FontWeight.w900, fontSize: 15),
  );
}

class _ErrorView extends StatelessWidget {
  const _ErrorView({required this.onRetry});
  final VoidCallback onRetry;

  @override
  Widget build(BuildContext context) => Center(
    child: Column(
      mainAxisSize: MainAxisSize.min,
      children: [
        const Text('Không thể tải dữ liệu cá nhân hoá.'),
        const SizedBox(height: 8),
        OutlinedButton(onPressed: onRetry, child: const Text('Thử lại')),
      ],
    ),
  );
}
