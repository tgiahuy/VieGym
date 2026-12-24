import 'package:dio/dio.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:viegym/features/readiness/data/readiness_repository.dart';
import 'package:viegym/features/readiness/domain/readiness_checkin.dart';
import 'package:viegym/features/readiness/presentation/readiness_checkin_sheet.dart';

void main() {
  testWidgets('pain 7-10 shows safety warning and requires a pain area', (
    tester,
  ) async {
    final repository = _FakeReadinessRepository();
    await tester.pumpWidget(
      ProviderScope(
        overrides: [readinessRepositoryProvider.overrideWithValue(repository)],
        child: const MaterialApp(home: Scaffold(body: ReadinessCheckinSheet())),
      ),
    );

    _setSlider(tester, const Key('readiness_pain'), 8);
    await tester.pump();
    expect(
      find.byKey(const Key('readiness_high_pain_warning')),
      findsOneWidget,
    );

    await tester.ensureVisible(find.byKey(const Key('readiness_save')));
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const Key('readiness_save')));
    await tester.pump();
    expect(find.text('Hãy chọn ít nhất một vị trí đau.'), findsOneWidget);
    expect(repository.savedDraft, isNull);

    _setSlider(tester, const Key('readiness_pain'), 3);
    await tester.pump();
    expect(find.byKey(const Key('readiness_high_pain_warning')), findsNothing);
  });

  testWidgets('network failure keeps entered readiness values in the form', (
    tester,
  ) async {
    final repository = _FakeReadinessRepository(failSave: true);
    await tester.pumpWidget(
      ProviderScope(
        overrides: [readinessRepositoryProvider.overrideWithValue(repository)],
        child: const MaterialApp(home: Scaffold(body: ReadinessCheckinSheet())),
      ),
    );

    _setSlider(tester, const Key('readiness_energy'), 5);
    await tester.pump();
    await tester.tap(find.byKey(const Key('readiness_save')));
    await tester.pumpAndSettle();

    expect(find.byKey(const Key('readiness_save_error')), findsOneWidget);
    expect(find.textContaining('vẫn được giữ'), findsOneWidget);
    final energy = tester.widget<Slider>(
      find.descendant(
        of: find.byKey(const Key('readiness_energy')),
        matching: find.byType(Slider),
      ),
    );
    expect(energy.value, 5);
  });
}

void _setSlider(WidgetTester tester, Key owner, double value) {
  final slider = tester.widget<Slider>(
    find.descendant(of: find.byKey(owner), matching: find.byType(Slider)),
  );
  slider.onChanged!(value);
}

class _FakeReadinessRepository extends ReadinessRepository {
  _FakeReadinessRepository({this.failSave = false}) : super(Dio());

  final bool failSave;
  ReadinessDraft? savedDraft;

  @override
  Future<ReadinessCheckin?> getToday() async => null;

  @override
  Future<ReadinessCheckin> upsertToday(ReadinessDraft draft) async {
    savedDraft = draft;
    if (failSave) {
      throw DioException(
        requestOptions: RequestOptions(path: '/api/v1/readiness-checkins'),
        type: DioExceptionType.connectionError,
        message: 'offline',
      );
    }
    final now = DateTime.now();
    return ReadinessCheckin(
      id: 1,
      date: DateTime(now.year, now.month, now.day),
      energyLevel: draft.energyLevel,
      overallSoreness: draft.overallSoreness,
      painLevel: draft.painLevel,
      painAreas: draft.painAreas,
      availableMinutes: draft.availableMinutes,
      updatedAt: now,
    );
  }
}
