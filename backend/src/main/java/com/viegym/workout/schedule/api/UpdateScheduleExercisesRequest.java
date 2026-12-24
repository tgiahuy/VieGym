package com.viegym.workout.schedule.api;

import com.viegym.workout.planning.api.ScheduleExercisePlan;
import java.util.List;

public record UpdateScheduleExercisesRequest(List<ScheduleExercisePlan> exercises) {}
