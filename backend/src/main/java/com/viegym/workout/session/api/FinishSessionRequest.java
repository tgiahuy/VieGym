package com.viegym.workout.session.api;

import java.util.List;

public record FinishSessionRequest(
        String note, Integer durationSeconds, List<FinishExerciseLogRequest> exercises) {}
