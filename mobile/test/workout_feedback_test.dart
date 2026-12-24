import 'package:dio/dio.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:viegym/features/workout/data/workout_feedback_repository.dart';
import 'package:viegym/features/workout/presentation/widgets/workout_feedback_sheet.dart';

void main() {
  testWidgets('high pain prioritizes safety warning and requires pain area', (
    tester,
  ) async {
    final repository = _FakeFeedbackRepository();
    await tester.pumpWidget(
      ProviderScope(
        overrides: [
          workoutFeedbackRepositoryProvider.overrideWithValue(repository),
        ],
        child: const MaterialApp(
          home: Scaffold(body: WorkoutFeedbackSheet(workoutLogId: 42)),
        ),
      ),
    );

    _setSlider(tester, const Key('feedback_pain'), 8);
    await tester.pump();
    expect(find.byKey(const Key('feedback_high_pain_warning')), findsOneWidget);
    await tester.ensureVisible(find.byKey(const Key('feedback_save')));
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const Key('feedback_save')));
    await tester.pump();
    expect(find.text('Hãy chọn ít nhất một vị trí đau.'), findsOneWidget);
    expect(repository.saved, isNull);
  });

  testWidgets('skip closes feedback without creating a fake response', (
    tester,
  ) async {
    final repository = _FakeFeedbackRepository();
    await tester.pumpWidget(
      ProviderScope(
        overrides: [
          workoutFeedbackRepositoryProvider.overrideWithValue(repository),
        ],
        child: MaterialApp(
          home: Builder(
            builder: (context) => Scaffold(
              body: FilledButton(
                onPressed: () =>
                    showWorkoutFeedbackSheet(context, workoutLogId: 42),
                child: const Text('Mở'),
              ),
            ),
          ),
        ),
      ),
    );

    await tester.tap(find.text('Mở'));
    await tester.pumpAndSettle();
    await tester.ensureVisible(find.byKey(const Key('feedback_skip')));
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const Key('feedback_skip')));
    await tester.pumpAndSettle();
    expect(find.byType(WorkoutFeedbackSheet), findsNothing);
    expect(repository.saved, isNull);
  });
}

void _setSlider(WidgetTester tester, Key owner, double value) {
  final slider = tester.widget<Slider>(
    find.descendant(of: find.byKey(owner), matching: find.byType(Slider)),
  );
  slider.onChanged!(value);
}

class _FakeFeedbackRepository extends WorkoutFeedbackRepository {
  _FakeFeedbackRepository() : super(Dio());

  WorkoutFeedbackDraft? saved;

  @override
  Future<void> save(int workoutLogId, WorkoutFeedbackDraft draft) async {
    saved = draft;
  }
}
