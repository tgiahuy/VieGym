package com.viegym.workout.schedule.api;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.List;

public record WorkoutScheduleResponse(
        Long id,
        Long workoutProgramId,
        Long workoutDayId,
        LocalDate scheduledDate,
        LocalTime scheduledTime,
        String title,
        String status,
        String sourceType,
        Long sourceId,
        Long proposalId,
        String proposalScope,
        String cancelReason,
        OffsetDateTime completedAt,
        Long activeSessionId,
        List<WorkoutScheduleExerciseResponse> exercises) {}
