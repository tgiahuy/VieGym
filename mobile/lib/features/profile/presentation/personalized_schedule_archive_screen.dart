import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import '../../../core/theme/app_theme.dart';
import '../../auth/application/auth_controller.dart';
import '../../workout/application/workout_schedule_controller.dart';
import '../../workout/domain/workout_models.dart';

class PersonalizedScheduleArchiveScreen extends ConsumerStatefulWidget {
  const PersonalizedScheduleArchiveScreen({super.key});

  @override
  ConsumerState<PersonalizedScheduleArchiveScreen> createState() =>
      _PersonalizedScheduleArchiveScreenState();
}

class _PersonalizedScheduleArchiveScreenState
    extends ConsumerState<PersonalizedScheduleArchiveScreen> {
  bool _loading = false;

  @override
  void initState() {
    super.initState();
    Future<void>.microtask(_refresh);
  }

  Future<void> _refresh() async {
    if (!ref.read(authProvider).isAuthenticated) return;
    if (mounted) setState(() => _loading = true);
    final now = DateTime.now();
    await ref
        .read(workoutScheduleProvider.notifier)
        .syncFromServer(
          from: now.subtract(const Duration(days: 365)),
          to: now.add(const Duration(days: 730)),
        );
    if (mounted) setState(() => _loading = false);
  }

  @override
  Widget build(BuildContext context) {
    final personalizedSchedules =
        _currentPersonalizedRoadmap(
          ref.watch(workoutScheduleProvider).schedules,
        )..sort((a, b) {
          final dateCompare = a.date.compareTo(b.date);
          return dateCompare != 0 ? dateCompare : a.time.compareTo(b.time);
        });
    final completed = personalizedSchedules
        .where((schedule) => schedule.status == ScheduleStatus.completed)
        .length;
    final upcoming = personalizedSchedules.length - completed;
    final weekGroups = _groupSchedulesByWeek(personalizedSchedules);

    return Scaffold(
      appBar: AppBar(
        title: const Text(
          'Lịch trình đã được cá nhân hoá',
          style: TextStyle(fontWeight: FontWeight.w900, fontSize: 18),
        ),
      ),
      body: RefreshIndicator(
        onRefresh: _refresh,
        child: ListView(
          physics: const AlwaysScrollableScrollPhysics(),
          padding: const EdgeInsets.fromLTRB(16, 12, 16, 120),
          children: [
            Container(
              padding: const EdgeInsets.all(18),
              decoration: BoxDecoration(
                gradient: LinearGradient(
                  colors: [
                    AppColors.aiViolet.withValues(alpha: 0.28),
                    AppColors.surface,
                  ],
                  begin: Alignment.topLeft,
                  end: Alignment.bottomRight,
                ),
                borderRadius: BorderRadius.circular(22),
                border: Border.all(
                  color: AppColors.aiViolet.withValues(alpha: 0.35),
                ),
              ),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  const Row(
                    children: [
                      Icon(
                        Icons.auto_awesome_rounded,
                        color: AppColors.aiViolet,
                      ),
                      SizedBox(width: 10),
                      Expanded(
                        child: Text(
                          'Lộ trình AI dành riêng cho bạn',
                          style: TextStyle(
                            fontSize: 17,
                            fontWeight: FontWeight.w900,
                          ),
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 8),
                  const Text(
                    'Nơi lưu các buổi tập đã được AI cá nhân hoá theo mục tiêu, thể trạng, kinh nghiệm và thiết bị của bạn.',
                    style: TextStyle(
                      fontSize: 12.5,
                      height: 1.45,
                      color: AppColors.textSecondary,
                    ),
                  ),
                  const SizedBox(height: 14),
                  Row(
                    children: [
                      _SummaryChip(label: '$upcoming sắp tới'),
                      const SizedBox(width: 8),
                      _SummaryChip(label: '$completed hoàn thành'),
                    ],
                  ),
                ],
              ),
            ),
            const SizedBox(height: 16),
            FilledButton.icon(
              onPressed: () => context.push('/ai/personalized-schedule'),
              icon: const Icon(Icons.add_rounded),
              label: const Text(
                'Tạo lịch trình cá nhân hoá mới',
                style: TextStyle(fontWeight: FontWeight.w800),
              ),
            ),
            const SizedBox(height: 20),
            const Text(
              'LỊCH TRÌNH ĐÃ LƯU',
              style: TextStyle(
                fontSize: 12,
                fontWeight: FontWeight.w900,
                letterSpacing: 0.8,
                color: AppColors.textSecondary,
              ),
            ),
            const SizedBox(height: 10),
            if (_loading && personalizedSchedules.isEmpty)
              const Padding(
                padding: EdgeInsets.symmetric(vertical: 48),
                child: Center(child: CircularProgressIndicator()),
              )
            else if (personalizedSchedules.isEmpty)
              _EmptyScheduleCard(
                onCreate: () => context.push('/ai/personalized-schedule'),
              )
            else
              ...weekGroups.indexed.map(
                (entry) => _WeekScheduleSection(
                  weekNumber: entry.$1 + 1,
                  weekStart: entry.$2.weekStart,
                  schedules: entry.$2.schedules,
                ),
              ),
          ],
        ),
      ),
    );
  }
}

List<WorkoutScheduleItem> _currentPersonalizedRoadmap(
  List<WorkoutScheduleItem> schedules,
) {
  final roadmaps = schedules
      .where(
        (schedule) =>
            schedule.sourceType == 'AI' && schedule.proposalScope == 'ROADMAP',
      )
      .toList();
  final proposalIds = roadmaps
      .map((schedule) => schedule.proposalId)
      .whereType<int>()
      .toList();
  if (proposalIds.isEmpty) return roadmaps;
  final latestProposalId = proposalIds.reduce(
    (current, candidate) => candidate > current ? candidate : current,
  );
  return roadmaps
      .where((schedule) => schedule.proposalId == latestProposalId)
      .toList();
}

List<_ScheduleWeekGroup> _groupSchedulesByWeek(
  List<WorkoutScheduleItem> schedules,
) {
  final grouped = <DateTime, List<WorkoutScheduleItem>>{};
  for (final schedule in schedules) {
    final parsed = DateTime.tryParse(schedule.date);
    if (parsed == null) continue;
    final date = DateTime(parsed.year, parsed.month, parsed.day);
    final monday = date.subtract(Duration(days: date.weekday - 1));
    grouped.putIfAbsent(monday, () => []).add(schedule);
  }
  final starts = grouped.keys.toList()..sort();
  return starts.map((start) {
    final items = grouped[start]!
      ..sort((a, b) {
        final dateCompare = a.date.compareTo(b.date);
        return dateCompare != 0 ? dateCompare : a.time.compareTo(b.time);
      });
    return _ScheduleWeekGroup(weekStart: start, schedules: items);
  }).toList();
}

class _ScheduleWeekGroup {
  const _ScheduleWeekGroup({required this.weekStart, required this.schedules});

  final DateTime weekStart;
  final List<WorkoutScheduleItem> schedules;
}

class _WeekScheduleSection extends StatelessWidget {
  const _WeekScheduleSection({
    required this.weekNumber,
    required this.weekStart,
    required this.schedules,
  });

  final int weekNumber;
  final DateTime weekStart;
  final List<WorkoutScheduleItem> schedules;

  @override
  Widget build(BuildContext context) {
    final weekEnd = weekStart.add(const Duration(days: 6));
    return Padding(
      padding: const EdgeInsets.only(bottom: 18),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Container(
                padding: const EdgeInsets.symmetric(
                  horizontal: 10,
                  vertical: 6,
                ),
                decoration: BoxDecoration(
                  color: AppColors.aiViolet.withValues(alpha: 0.14),
                  borderRadius: BorderRadius.circular(10),
                ),
                child: Text(
                  'TUẦN $weekNumber',
                  style: const TextStyle(
                    color: AppColors.aiViolet,
                    fontWeight: FontWeight.w900,
                    fontSize: 12,
                  ),
                ),
              ),
              const SizedBox(width: 10),
              Text(
                '${_shortDate(weekStart)} – ${_shortDate(weekEnd, includeYear: true)}',
                style: const TextStyle(
                  fontSize: 12,
                  fontWeight: FontWeight.w700,
                  color: AppColors.textSecondary,
                ),
              ),
            ],
          ),
          const SizedBox(height: 9),
          ...schedules.map(
            (schedule) => Padding(
              padding: const EdgeInsets.only(bottom: 10),
              child: _PersonalizedScheduleCard(schedule: schedule),
            ),
          ),
        ],
      ),
    );
  }

  static String _shortDate(DateTime date, {bool includeYear = false}) {
    final value =
        '${date.day.toString().padLeft(2, '0')}/${date.month.toString().padLeft(2, '0')}';
    return includeYear ? '$value/${date.year}' : value;
  }
}

class _SummaryChip extends StatelessWidget {
  const _SummaryChip({required this.label});

  final String label;

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 6),
      decoration: BoxDecoration(
        color: AppColors.aiViolet.withValues(alpha: 0.14),
        borderRadius: BorderRadius.circular(20),
      ),
      child: Text(
        label,
        style: const TextStyle(
          color: AppColors.aiViolet,
          fontWeight: FontWeight.w800,
          fontSize: 12,
        ),
      ),
    );
  }
}

class _PersonalizedScheduleCard extends StatelessWidget {
  const _PersonalizedScheduleCard({required this.schedule});

  final WorkoutScheduleItem schedule;

  @override
  Widget build(BuildContext context) {
    final completed = schedule.status == ScheduleStatus.completed;
    return Card(
      margin: EdgeInsets.zero,
      child: ExpansionTile(
        leading: Container(
          width: 42,
          height: 42,
          decoration: BoxDecoration(
            color: completed
                ? AppColors.success.withValues(alpha: 0.14)
                : AppColors.aiViolet.withValues(alpha: 0.14),
            borderRadius: BorderRadius.circular(13),
          ),
          child: Icon(
            completed
                ? Icons.check_circle_rounded
                : Icons.calendar_month_rounded,
            color: completed ? AppColors.success : AppColors.aiViolet,
          ),
        ),
        title: Text(
          schedule.title,
          style: const TextStyle(fontSize: 14, fontWeight: FontWeight.w900),
        ),
        subtitle: Padding(
          padding: const EdgeInsets.only(top: 4),
          child: Text(
            '${_dateVi(schedule.date)} • ${schedule.time} • ${schedule.plannedExercises.length} bài',
            style: const TextStyle(fontSize: 12),
          ),
        ),
        childrenPadding: const EdgeInsets.fromLTRB(16, 0, 16, 16),
        children: [
          const Divider(),
          if (schedule.plannedExercises.isEmpty)
            const Align(
              alignment: Alignment.centerLeft,
              child: Text(
                'Chi tiết bài tập chưa có sẵn.',
                style: TextStyle(color: AppColors.textSecondary, fontSize: 12),
              ),
            )
          else
            ...schedule.plannedExercises.indexed.map((entry) {
              final exercise = entry.$2;
              return Padding(
                padding: const EdgeInsets.symmetric(vertical: 6),
                child: Row(
                  children: [
                    CircleAvatar(
                      radius: 13,
                      backgroundColor: AppColors.aiViolet.withValues(
                        alpha: 0.12,
                      ),
                      child: Text(
                        '${entry.$1 + 1}',
                        style: const TextStyle(
                          fontSize: 11,
                          fontWeight: FontWeight.w900,
                          color: AppColors.aiViolet,
                        ),
                      ),
                    ),
                    const SizedBox(width: 10),
                    Expanded(
                      child: Text(
                        exercise.name,
                        style: const TextStyle(
                          fontSize: 12.5,
                          fontWeight: FontWeight.w700,
                        ),
                      ),
                    ),
                    Text(
                      exercise.setsReps,
                      style: const TextStyle(
                        fontSize: 12,
                        color: AppColors.textSecondary,
                        fontWeight: FontWeight.w700,
                      ),
                    ),
                  ],
                ),
              );
            }),
        ],
      ),
    );
  }

  static String _dateVi(String value) {
    final date = DateTime.tryParse(value);
    if (date == null) return value;
    return '${date.day.toString().padLeft(2, '0')}/${date.month.toString().padLeft(2, '0')}/${date.year}';
  }
}

class _EmptyScheduleCard extends StatelessWidget {
  const _EmptyScheduleCard({required this.onCreate});

  final VoidCallback onCreate;

  @override
  Widget build(BuildContext context) {
    return Card(
      margin: EdgeInsets.zero,
      child: Padding(
        padding: const EdgeInsets.all(24),
        child: Column(
          children: [
            const Icon(
              Icons.event_note_rounded,
              size: 44,
              color: AppColors.aiViolet,
            ),
            const SizedBox(height: 12),
            const Text(
              'Chưa có lịch trình AI nào được lưu',
              textAlign: TextAlign.center,
              style: TextStyle(fontWeight: FontWeight.w900),
            ),
            const SizedBox(height: 6),
            const Text(
              'Tạo và áp dụng một lịch trình để theo dõi tại đây.',
              textAlign: TextAlign.center,
              style: TextStyle(fontSize: 12, color: AppColors.textSecondary),
            ),
            const SizedBox(height: 14),
            OutlinedButton(
              onPressed: onCreate,
              child: const Text('Tạo lịch trình'),
            ),
          ],
        ),
      ),
    );
  }
}
