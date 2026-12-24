import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../core/config/env_config.dart';
import '../../../core/theme/app_theme.dart';
import '../application/readiness_controller.dart';
import 'readiness_checkin_sheet.dart';

class ReadinessStatusBanner extends ConsumerStatefulWidget {
  const ReadinessStatusBanner({super.key, this.availableMinutes});
  final int? availableMinutes;

  @override
  ConsumerState<ReadinessStatusBanner> createState() =>
      _ReadinessStatusBannerState();
}

class _ReadinessStatusBannerState extends ConsumerState<ReadinessStatusBanner> {
  @override
  void initState() {
    super.initState();
    Future<void>.microtask(
      () => ref.read(readinessProvider.notifier).loadToday(),
    );
  }

  @override
  Widget build(BuildContext context) {
    if (!EnvConfig.aiReadinessEnabled) return const SizedBox.shrink();
    final state = ref.watch(readinessProvider);
    final hasValue = state.today != null;
    return Container(
      margin: const EdgeInsets.only(bottom: 12),
      padding: const EdgeInsets.fromLTRB(12, 10, 6, 10),
      decoration: BoxDecoration(
        color: AppColors.aiVioletSoft,
        borderRadius: BorderRadius.circular(14),
        border: Border.all(color: AppColors.aiViolet.withValues(alpha: 0.3)),
      ),
      child: Row(
        children: [
          const Icon(Icons.monitor_heart_outlined, color: AppColors.aiViolet),
          const SizedBox(width: 10),
          Expanded(
            child: Text(
              state.isLoading
                  ? 'Đang tải thể trạng hôm nay…'
                  : hasValue
                  ? 'AI sẽ cân nhắc năng lượng, nhức mỏi và mức đau hôm nay.'
                  : 'Cập nhật thể trạng để AI tránh đề xuất quá sức.',
              style: const TextStyle(fontSize: 12, fontWeight: FontWeight.w700),
            ),
          ),
          TextButton(
            onPressed: state.isLoading
                ? null
                : () => showReadinessCheckinSheet(
                    context,
                    ref: ref,
                    existing: state.today,
                    availableMinutes: widget.availableMinutes,
                  ),
            child: Text(hasValue ? 'Sửa' : 'Nhập'),
          ),
        ],
      ),
    );
  }
}
