package com.viegym.workout.log.api;

import com.viegym.readiness.api.PainArea;
import java.time.OffsetDateTime;
import java.util.Set;

public record WorkoutFeedbackResponse(
        Long id,
        Long workoutLogId,
        Integer sessionRpe,
        WorkoutDifficultyFeedback difficultyFeedback,
        Integer painDuringWorkout,
        Set<PainArea> painAreas,
        Integer enjoyment,
        WorkoutCompletionReason completionReason,
        String note,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt) {}
