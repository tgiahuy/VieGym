import 'package:dio/dio.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:viegym/features/ai/data/ai_repository.dart';
import 'package:viegym/features/ai/presentation/ai_consent_screen.dart';

void main() {
  testWidgets('discloses personal data categories and Gemini processing', (
    tester,
  ) async {
    await tester.pumpWidget(
      ProviderScope(
        overrides: [
          aiRepositoryProvider.overrideWithValue(_ConsentRepository()),
        ],
        child: const MaterialApp(home: AiConsentScreen()),
      ),
    );
    await tester.pumpAndSettle();

    expect(find.textContaining('BMI/BMR/TDEE'), findsOneWidget);
    expect(find.textContaining('Google Gemini'), findsOneWidget);
    expect(find.textContaining('không gồm họ tên, email'), findsOneWidget);
    expect(find.textContaining('hết hạn sau tối đa 7 ngày'), findsOneWidget);
  });
}

class _ConsentRepository extends AiRepository {
  _ConsentRepository() : super(Dio());

  @override
  Future<bool> getConsent() async => true;
}
