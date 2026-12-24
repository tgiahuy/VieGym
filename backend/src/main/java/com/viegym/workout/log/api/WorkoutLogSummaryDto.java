package com.viegym.workout.log.api;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

public record WorkoutLogSummaryDto(
        Long id,
        Long workoutSessionId,
        Long workoutScheduleId,
        String title,
        LocalDate workoutDate,
        OffsetDateTime startedAt,
        OffsetDateTime completedAt,
        int durationSeconds,
        Double totalVolumeKg,
        int totalExercises,
        int prCount,
        List<WorkoutExerciseLogDto> exercises) {}
