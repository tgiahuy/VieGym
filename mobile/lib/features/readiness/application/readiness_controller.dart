import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../data/readiness_repository.dart';
import '../domain/readiness_checkin.dart';

class ReadinessState {
  const ReadinessState({
    this.today,
    this.isLoading = false,
    this.isSaving = false,
    this.loaded = false,
    this.error,
  });

  final ReadinessCheckin? today;
  final bool isLoading;
  final bool isSaving;
  final bool loaded;
  final Object? error;

  bool get needsCheckin => loaded && today == null;

  ReadinessState copyWith({
    ReadinessCheckin? today,
    bool? isLoading,
    bool? isSaving,
    bool? loaded,
    Object? error,
    bool clearToday = false,
  }) {
    return ReadinessState(
      today: clearToday ? null : today ?? this.today,
      isLoading: isLoading ?? this.isLoading,
      isSaving: isSaving ?? this.isSaving,
      loaded: loaded ?? this.loaded,
      error: error,
    );
  }
}

final readinessProvider = NotifierProvider<ReadinessController, ReadinessState>(
  ReadinessController.new,
);

class ReadinessController extends Notifier<ReadinessState> {
  @override
  ReadinessState build() => const ReadinessState();

  Future<ReadinessCheckin?> loadToday({bool force = false}) async {
    if (state.loaded && !force) return state.today;
    state = state.copyWith(isLoading: true, error: null);
    try {
      final value = await ref.read(readinessRepositoryProvider).getToday();
      if (!ref.mounted) return value;
      state = ReadinessState(today: value, loaded: true);
      return value;
    } catch (error) {
      if (ref.mounted) {
        state = state.copyWith(isLoading: false, loaded: true, error: error);
      }
      return null;
    }
  }

  Future<ReadinessCheckin> save(ReadinessDraft draft) async {
    state = state.copyWith(isSaving: true, error: null);
    try {
      final value = await ref
          .read(readinessRepositoryProvider)
          .upsertToday(draft);
      if (ref.mounted) state = ReadinessState(today: value, loaded: true);
      return value;
    } catch (error) {
      if (ref.mounted) state = state.copyWith(isSaving: false, error: error);
      rethrow;
    }
  }
}
