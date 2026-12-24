import 'package:dio/dio.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:viegym/features/ai/data/ai_repository.dart';
import 'package:viegym/features/ai/domain/ai_models.dart';

void main() {
  test('consent state is loaded and updated through backend API', () async {
    final interceptor = _QueueInterceptor([
      {'mode': 'DISABLED'},
      {'mode': 'ENABLED'},
    ]);
    final repository = AiRepository(_dio(interceptor));

    expect(await repository.getConsent(), isFalse);
    expect(await repository.updateConsent(true), isTrue);
    expect(interceptor.requests.last.data, {
      'mode': 'ENABLED',
      'consentVersion': 'v1.0',
      'source': 'SETTINGS',
    });
  });

  test('daily recommendation maps server state and action preview', () async {
    final interceptor = _QueueInterceptor([
      {
        'recommendations': [
          {
            'id': 601,
            'type': 'NUTRITION',
            'title': 'Bổ sung protein',
            'content': 'Thêm một khẩu phần.',
            'reason': 'Protein còn thiếu.',
            'status': 'PENDING',
            'allowedAction': 'ADD_MEAL_ENTRY_PROPOSAL',
            'actionPreview': {'foodId': 205},
            'version': 2,
          },
        ],
      },
      {},
    ]);
    final repository = AiRepository(_dio(interceptor));

    final items = await repository.getDailyRecommendations();
    expect(items, hasLength(1));
    expect(items.single.type, RecommendationType.nutrition);
    expect(items.single.actionType, RecommendationActionType.adjustNutrition);
    expect(items.single.version, 2);
    expect(items.single.metadata?['foodId'], 205);

    await repository.apply(items.single);
    expect(interceptor.requests.last.headers['Idempotency-Key'], 'apply-601');
    expect(interceptor.requests.last.data, {'expectedVersion': 2});
  });

  test(
    'personalization center combines status and privacy-safe summary',
    () async {
      final interceptor = _QueueInterceptor([
        {
          'consent': {'mode': 'ENABLED'},
          'completenessByPurpose': {
            'WORKOUT_PLAN': {'status': 'PARTIAL', 'score': 80},
          },
        },
        {
          'personalizationEnabled': true,
          'features': {
            'healthProfile': {
              'confidence': 'HIGH',
              'freshness': 'FRESH',
              'sampleSize': 1,
            },
          },
          'deepLinks': {'healthProfile': '/profile/health'},
        },
      ]);
      final repository = AiRepository(_dio(interceptor));

      final center = await repository.getPersonalizationCenter();

      expect(center.enabled, isTrue);
      expect(center.completenessByPurpose['WORKOUT_PLAN']?['score'], 80);
      expect(center.features['healthProfile']?['confidence'], 'HIGH');
      expect(center.deepLinks['healthProfile'], '/profile/health');
      expect(interceptor.requests.map((item) => item.path), [
        '/api/v1/ai/personalization/status',
        '/api/v1/ai/personalization/data-summary',
      ]);
    },
  );

  test('calorie target proposal maps to nutrition apply action', () async {
    final interceptor = _QueueInterceptor([
      {
        'recommendations': [
          {
            'id': 777,
            'type': 'NUTRITION',
            'title': 'Điều chỉnh năng lượng',
            'content': 'Tăng nhẹ mục tiêu.',
            'reason': 'Xu hướng cân nặng.',
            'status': 'PENDING',
            'allowedAction': 'UPDATE_NUTRITION_TARGET_PROPOSAL',
            'actionPreview': {
              'currentCaloriesKcal': 2400,
              'proposedCaloriesKcal': 2550,
            },
            'version': 0,
          },
        ],
      },
    ]);
    final repository = AiRepository(_dio(interceptor));

    final item = (await repository.getDailyRecommendations()).single;

    expect(item.actionType, RecommendationActionType.adjustNutrition);
    expect(item.metadata?['proposedCaloriesKcal'], 2550);
  });

  test('each daily generation uses a fresh idempotency key', () async {
    final interceptor = _QueueInterceptor([
      {'recommendations': <Map<String, dynamic>>[]},
      {'recommendations': <Map<String, dynamic>>[]},
    ]);
    final repository = AiRepository(_dio(interceptor));

    await repository.generateDailyRecommendations();
    await repository.generateDailyRecommendations();

    final first = '${interceptor.requests[0].headers['Idempotency-Key']}';
    final second = '${interceptor.requests[1].headers['Idempotency-Key']}';
    expect(first, startsWith('daily-'));
    expect(second, startsWith('daily-'));
    expect(second, isNot(first));
  });

  test('chat response exposes effective general knowledge mode', () async {
    final interceptor = _QueueInterceptor([
      {
        'mode': 'GENERAL_KNOWLEDGE',
        'userMessage': {'id': 1, 'role': 'USER', 'content': 'Xin chào'},
        'assistantMessage': {
          'id': 2,
          'role': 'ASSISTANT',
          'content': 'Chào bạn',
        },
      },
    ]);
    final repository = AiRepository(_dio(interceptor));

    final exchange = await repository.sendMessage(10, 'Xin chào');
    expect(exchange.mode, 'GENERAL_KNOWLEDGE');
    expect(exchange.assistant.sender, AiMessageSender.assistant);
    expect(exchange.assistant.text, 'Chào bạn');
  });

  test('chat response parses optional structured assistant payload', () async {
    final interceptor = _QueueInterceptor([
      {
        'mode': 'PERSONALIZED',
        'userMessage': {'id': 1, 'role': 'USER', 'content': 'Nên tập gì?'},
        'assistantMessage': {
          'id': 2,
          'role': 'ASSISTANT',
          'content': 'Bạn hãy check-in trước nhé.',
        },
        'assistantPayload': {
          'intent': 'WORKOUT',
          'safetyLevel': 'CAUTION',
          'confidence': 'LOW',
          'evidenceIds': ['WORKOUT_INTENT', 'READINESS_REQUIRED'],
          'followUpQuestions': [
            'Bạn ngủ được bao lâu?',
            'Mức năng lượng hôm nay?',
            'Bạn có đau ở đâu không?',
            'Câu thứ tư không được giữ',
          ],
          'proposal': {'allowedAction': 'NONE'},
        },
      },
    ]);
    final repository = AiRepository(_dio(interceptor));

    final exchange = await repository.sendMessage(10, 'Nên tập gì?');

    expect(exchange.assistant.assistantPayload?.intent, 'WORKOUT');
    expect(exchange.assistant.assistantPayload?.safetyLevel, 'CAUTION');
    expect(exchange.assistant.assistantPayload?.evidenceIds, [
      'WORKOUT_INTENT',
      'READINESS_REQUIRED',
    ]);
    expect(
      exchange.assistant.assistantPayload?.followUpQuestions,
      hasLength(3),
    );
  });

  test('conversation history restores assistant payload', () async {
    final interceptor = _QueueInterceptor([
      {
        'id': 10,
        'title': 'Bữa ăn',
        'requestedMode': 'PERSONALIZED',
        'messages': [
          {'id': 1, 'role': 'USER', 'content': 'Gợi ý bữa ăn'},
          {
            'id': 2,
            'role': 'ASSISTANT',
            'content': 'Bạn có thể ăn món này.',
            'assistantPayload': {
              'intent': 'NUTRITION',
              'safetyLevel': 'NORMAL',
              'confidence': 'HIGH',
              'evidenceIds': ['NUTRITION_INTENT'],
              'followUpQuestions': <String>[],
              'proposal': {'allowedAction': 'ADD_MEAL_ENTRY_PROPOSAL'},
              'recommendation': {
                'id': 91,
                'version': 1,
                'status': 'APPLIED',
                'type': 'NUTRITION',
                'title': 'Bữa trưa',
                'content': 'Phù hợp mục tiêu đạm.',
                'actionPreview': {
                  'dishName': 'Cơm gà',
                  'entries': [
                    {
                      'name': 'Cơm gà',
                      'servingMultiplier': 1,
                      'servingUnit': 'phần',
                      'calories': 520,
                      'protein': 42,
                    },
                  ],
                },
              },
            },
          },
        ],
      },
    ]);
    final repository = AiRepository(_dio(interceptor));

    final conversation = await repository.getConversation(10);

    expect(conversation.messages, hasLength(2));
    expect(conversation.messages.last.assistantPayload?.intent, 'NUTRITION');
    expect(
      conversation.messages.last.assistantPayload?.proposal['allowedAction'],
      'ADD_MEAL_ENTRY_PROPOSAL',
    );
    expect(conversation.messages.last.proposal, isA<MealProposal>());
    expect(conversation.messages.last.proposal?.status, ProposalStatus.applied);
  });
}

Dio _dio(_QueueInterceptor interceptor) {
  final dio = Dio(BaseOptions(baseUrl: 'http://localhost'));
  dio.interceptors.add(interceptor);
  return dio;
}

class _QueueInterceptor extends Interceptor {
  _QueueInterceptor(this.responses);

  final List<Map<String, dynamic>> responses;
  final List<RequestOptions> requests = [];
  var _index = 0;

  @override
  void onRequest(RequestOptions options, RequestInterceptorHandler handler) {
    requests.add(options);
    final data = responses[_index++];
    handler.resolve(
      Response<Map<String, dynamic>>(
        requestOptions: options,
        statusCode: 200,
        data: {'success': true, 'data': data},
      ),
    );
  }
}
