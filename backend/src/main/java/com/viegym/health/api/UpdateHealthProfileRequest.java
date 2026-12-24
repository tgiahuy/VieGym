package com.viegym.health.api;

import com.viegym.health.domain.ActivityLevel;
import com.viegym.health.domain.CalculationSex;
import com.viegym.health.domain.FitnessGoal;
import com.viegym.health.domain.Gender;
import com.viegym.health.domain.TrainingExperience;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;

public record UpdateHealthProfileRequest(
        @NotNull(message = "dateOfBirth is required") LocalDate dateOfBirth,
        @NotNull(message = "gender is required") Gender gender,
        CalculationSex calculationSex,
        @NotNull(message = "heightCm is required")
                @DecimalMin(value = "0.01", message = "heightCm must be greater than 0")
                @DecimalMax(value = "999.99", message = "heightCm exceeds supported precision")
                @Digits(integer = 3, fraction = 2, message = "heightCm supports at most 2 decimals")
                BigDecimal heightCm,
        @NotNull(message = "activityLevel is required") ActivityLevel activityLevel,
        @NotNull(message = "fitnessGoal is required") FitnessGoal fitnessGoal,
        @NotNull(message = "trainingExperience is required") TrainingExperience trainingExperience,
        @Size(max = 120, message = "nickname must not exceed 120 characters") String nickname,
        @DecimalMin(value = "0.01", message = "targetWeightKg must be greater than 0")
                @DecimalMax(
                        value = "9999.99",
                        message = "targetWeightKg exceeds supported precision")
                @Digits(
                        integer = 4,
                        fraction = 2,
                        message = "targetWeightKg supports at most 2 decimals")
                BigDecimal targetWeightKg,
        @Min(value = 1, message = "workoutDaysPerWeek must be at least 1")
                @Max(value = 7, message = "workoutDaysPerWeek must be at most 7")
                Integer workoutDaysPerWeek,
        @Min(value = 15, message = "sessionDurationMinutes must be at least 15")
                @Max(value = 240, message = "sessionDurationMinutes must be at most 240")
                Integer sessionDurationMinutes,
        @Min(value = 2, message = "roadmapWeeks must be at least 2")
                @Max(value = 52, message = "roadmapWeeks must be at most 52")
                Integer roadmapWeeks) {

    public UpdateHealthProfileRequest(
            LocalDate dateOfBirth,
            Gender gender,
            CalculationSex calculationSex,
            BigDecimal heightCm,
            ActivityLevel activityLevel,
            FitnessGoal fitnessGoal,
            TrainingExperience trainingExperience) {
        this(
                dateOfBirth,
                gender,
                calculationSex,
                heightCm,
                activityLevel,
                fitnessGoal,
                trainingExperience,
                null,
                null,
                null,
                null,
                null);
    }

    public CalculationSex normalizedCalculationSex() {
        return calculationSex == null ? CalculationSex.UNSPECIFIED : calculationSex;
    }
}
