package com.viegym.workout.log.api;

import com.viegym.readiness.api.PainArea;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.Set;

public record UpsertWorkoutFeedbackRequest(
        @NotNull(message = "sessionRpe is required")
                @Min(value = 1, message = "sessionRpe must be at least 1")
                @Max(value = 10, message = "sessionRpe must be at most 10")
                Integer sessionRpe,
        @NotNull(message = "difficultyFeedback is required")
                WorkoutDifficultyFeedback difficultyFeedback,
        @NotNull(message = "painDuringWorkout is required")
                @Min(value = 0, message = "painDuringWorkout must be at least 0")
                @Max(value = 10, message = "painDuringWorkout must be at most 10")
                Integer painDuringWorkout,
        @NotNull(message = "painAreas is required")
                @Size(max = 11, message = "painAreas contains too many values")
                Set<PainArea> painAreas,
        @Min(value = 1, message = "enjoyment must be at least 1")
                @Max(value = 5, message = "enjoyment must be at most 5")
                Integer enjoyment,
        WorkoutCompletionReason completionReason,
        @Size(max = 500, message = "note supports at most 500 characters") String note) {}
