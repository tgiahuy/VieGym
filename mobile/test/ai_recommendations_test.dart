import 'package:dio/dio.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:viegym/features/ai/application/ai_coach_controller.dart';
import 'package:viegym/features/ai/data/ai_repository.dart';
import 'package:viegym/features/ai/domain/ai_models.dart';
import 'package:viegym/features/ai/presentation/ai_coach_chat_screen.dart';
import 'package:viegym/features/ai/presentation/ai_tab_screen.dart';
import 'package:viegym/features/ai/presentation/widgets/ai_recommendation_card.dart';

void main() {
  group('AI Recommendation State & Model tests', () {
    test('Initial AiCoachState loads active recommendations', () async {
      final container = ProviderContainer(
        overrides: [
          aiRepositoryProvider.overrideWithValue(_FakeAiRepository()),
        ],
      );
      addTearDown(container.dispose);

      container.read(aiCoachProvider);
      await container.read(aiCoachProvider.notifier).refreshRecommendations();
      final state = container.read(aiCoachProvider);
      expect(state.recommendations.length, 2);
      expect(state.activeRecommendations.length, 2);
      expect(state.newRecommendationsCount, 2);
      expect(
        state.activeRecommendations.first.title,
        'Tập trung thân trên (Upper Push)',
      );
    });

    test(
      'applyRecommendation updates status to applied and removes from active',
      () async {
        final container = ProviderContainer(
          overrides: [
            aiRepositoryProvider.overrideWithValue(_FakeAiRepository()),
          ],
        );
        addTearDown(container.dispose);

        container.read(aiCoachProvider);
        await container.read(aiCoachProvider.notifier).refreshRecommendations();
        await container
            .read(aiCoachProvider.notifier)
            .applyRecommendation('rec_upper_push_today');

        final state = container.read(aiCoachProvider);
        expect(state.activeRecommendations.length, 1);
        expect(state.newRecommendationsCount, 1);
        expect(
          state.activeRecommendations.first.id,
          'rec_legs_recovered_today',
        );
      },
    );

    test(
      'dismissRecommendation updates status to dismissed and removes from active',
      () async {
        final repository = _FakeAiRepository();
        final container = ProviderContainer(
          overrides: [aiRepositoryProvider.overrideWithValue(repository)],
        );
        addTearDown(container.dispose);

        container.read(aiCoachProvider);
        await container.read(aiCoachProvider.notifier).refreshRecommendations();
        await container
            .read(aiCoachProvider.notifier)
            .dismissRecommendation(
              'rec_legs_recovered_today',
              feedback: 'Không phù hợp mục tiêu của tôi',
            );

        final state = container.read(aiCoachProvider);
        expect(state.activeRecommendations.length, 1);
        expect(state.activeRecommendations.first.id, 'rec_upper_push_today');
        expect(
          repository.lastDismissFeedback,
          'Không phù hợp mục tiêu của tôi',
        );
      },
    );
  });

  group('AIRecommendationCard UI Widget tests', () {
    testWidgets(
      'AIRecommendationCard renders title, description, reason, and triggers callbacks',
      (tester) async {
        bool applied = false;
        bool dismissed = false;

        const rec = AiRecommendation(
          id: 'test_rec',
          type: RecommendationType.workout,
          title: 'Tập trung thân trên (Upper Push)',
          description: 'Đề xuất buổi tập 45 phút tối ưu cho ngực và vai.',
          reason: 'Nhóm cơ ngực và vai đã qua 48h nghỉ ngơi.',
          actionType: RecommendationActionType.startWorkout,
        );

        await tester.pumpWidget(
          MaterialApp(
            home: Scaffold(
              body: AIRecommendationCard(
                recommendation: rec,
                onApply: () => applied = true,
                onDismiss: () => dismissed = true,
              ),
            ),
          ),
        );

        expect(find.text('Tập trung thân trên (Upper Push)'), findsOneWidget);
        expect(
          find.text('Đề xuất buổi tập 45 phút tối ưu cho ngực và vai.'),
          findsOneWidget,
        );
        expect(find.textContaining('Lý do:'), findsOneWidget);
        expect(find.text('Áp dụng'), findsOneWidget);

        await tester.tap(find.text('Áp dụng'));
        await tester.pump();
        expect(applied, isTrue);

        await tester.tap(find.byIcon(Icons.close_rounded));
        await tester.pump();
        expect(dismissed, isTrue);
      },
    );

    testWidgets('AiCoachChatScreen renders chat interface and prompt chips', (
      tester,
    ) async {
      tester.view.physicalSize = const Size(1080, 2400);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(() {
        tester.view.resetPhysicalSize();
        tester.view.resetDevicePixelRatio();
      });

      await tester.pumpWidget(
        ProviderScope(
          overrides: [
            aiRepositoryProvider.overrideWithValue(_FakeAiRepository()),
          ],
          child: const MaterialApp(home: AiCoachChatScreen()),
        ),
      );
      await tester.pumpAndSettle();

      expect(find.text('AI Coach Chat'), findsOneWidget);
      expect(find.text('Hỏi đáp & Hỗ trợ thông minh'), findsOneWidget);
      expect(find.textContaining('Gợi ý thực đơn tăng cơ'), findsOneWidget);
      expect(find.textContaining('Gợi ý buổi tập Ngực & Tay'), findsOneWidget);
    });

    testWidgets(
      'AiTabScreen renders AI Coach banner and ĐỀ XUẤT HÔM NAY cards',
      (tester) async {
        tester.view.physicalSize = const Size(1080, 2400);
        tester.view.devicePixelRatio = 1.0;
        addTearDown(() {
          tester.view.resetPhysicalSize();
          tester.view.resetDevicePixelRatio();
        });

        await tester.pumpWidget(
          ProviderScope(
            overrides: [
              aiRepositoryProvider.overrideWithValue(_FakeAiRepository()),
            ],
            child: const MaterialApp(home: AiTabScreen()),
          ),
        );
        await tester.pumpAndSettle();

        expect(find.text('VieGym AI Coach'), findsOneWidget);
        expect(find.text('AI Coach Chat'), findsOneWidget);
        expect(find.text('Mở cuộc trò chuyện'), findsOneWidget);
        expect(find.text('ĐỀ XUẤT HÔM NAY'), findsOneWidget);
        expect(find.textContaining('đề xuất mới'), findsOneWidget);
        expect(find.text('Tập trung thân trên (Upper Push)'), findsOneWidget);
        expect(
          find.text('Cơ chân đã phục hồi hoàn toàn (100%)'),
          findsOneWidget,
        );
        expect(find.text('Áp dụng'), findsNWidgets(2));
      },
    );

    testWidgets(
      'AiTabScreen tapping "Áp dụng" opens Smart AI Apply Bottom Sheet with "Áp dụng ngay" and "Hủy"',
      (tester) async {
        tester.view.physicalSize = const Size(1080, 2400);
        tester.view.devicePixelRatio = 1.0;
        addTearDown(() {
          tester.view.resetPhysicalSize();
          tester.view.resetDevicePixelRatio();
        });

        await tester.pumpWidget(
          ProviderScope(
            overrides: [
              aiRepositoryProvider.overrideWithValue(_FakeAiRepository()),
            ],
            child: const MaterialApp(home: AiTabScreen()),
          ),
        );
        await tester.pumpAndSettle();

        // Tap on the first 'Áp dụng' button
        await tester.tap(find.text('Áp dụng').first);
        await tester.pumpAndSettle();

        // Verify Smart Bottom Sheet content is rendered
        expect(find.text('ĐỀ XUẤT BUỔI TẬP'), findsAtLeast(1));
        expect(find.text('Lý do từ AI Coach'), findsOneWidget);
        expect(
          find.text('Tự động mở màn hình tương ứng sau khi áp dụng'),
          findsOneWidget,
        );

        // Verify "Áp dụng ngay" and "Hủy" buttons
        expect(find.text('Áp dụng ngay'), findsOneWidget);
        expect(find.text('Hủy'), findsOneWidget);

        // Test tapping "Hủy" dismisses the bottom sheet cleanly
        await tester.tap(find.text('Hủy'));
        await tester.pumpAndSettle();

        expect(find.text('Áp dụng ngay'), findsNothing);
      },
    );

    testWidgets('AiTabScreen asks for a reason before dismissing', (
      tester,
    ) async {
      tester.view.physicalSize = const Size(1080, 2400);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(() {
        tester.view.resetPhysicalSize();
        tester.view.resetDevicePixelRatio();
      });
      final repository = _FakeAiRepository();

      await tester.pumpWidget(
        ProviderScope(
          overrides: [aiRepositoryProvider.overrideWithValue(repository)],
          child: const MaterialApp(home: AiTabScreen()),
        ),
      );
      await tester.pumpAndSettle();

      await tester.tap(find.byIcon(Icons.close_rounded).first);
      await tester.pumpAndSettle();
      expect(find.text('Vì sao đề xuất này chưa phù hợp?'), findsOneWidget);

      await tester.tap(find.text('Không phù hợp mục tiêu của tôi'));
      await tester.pumpAndSettle();

      expect(repository.lastDismissFeedback, 'Không phù hợp mục tiêu của tôi');
      expect(repository.lastDismissReason, 'NOT_RELEVANT');
      expect(find.textContaining('Đã ghi nhận phản hồi'), findsOneWidget);
    });
  });
}

class _FakeAiRepository extends AiRepository {
  _FakeAiRepository() : super(Dio());

  String? lastDismissFeedback;
  String? lastDismissReason;

  @override
  Future<List<AiRecommendation>> getDailyRecommendations() async =>
      _recommendations;

  @override
  Future<void> apply(AiRecommendation recommendation) async {}

  @override
  Future<void> dismiss(
    AiRecommendation recommendation, {
    String? feedback,
  }) async {
    lastDismissFeedback = feedback;
  }

  @override
  Future<void> dismissWithReason(
    AiRecommendation recommendation, {
    String? reason,
    String? feedback,
  }) async {
    lastDismissReason = reason;
    lastDismissFeedback = feedback;
  }
}

const _recommendations = [
  AiRecommendation(
    id: 'rec_upper_push_today',
    type: RecommendationType.workout,
    title: 'Tập trung thân trên (Upper Push)',
    description: 'Đề xuất buổi tập 45 phút tối ưu cho ngực và vai.',
    reason: 'Nhóm cơ ngực và vai đã qua 48h nghỉ ngơi.',
    actionType: RecommendationActionType.startWorkout,
  ),
  AiRecommendation(
    id: 'rec_legs_recovered_today',
    type: RecommendationType.recovery,
    title: 'Cơ chân đã phục hồi hoàn toàn (100%)',
    description: 'Bạn có thể lên lịch một buổi tập chân.',
    reason: 'Dữ liệu phục hồi hiện tại.',
    actionType: RecommendationActionType.viewRecovery,
  ),
];
