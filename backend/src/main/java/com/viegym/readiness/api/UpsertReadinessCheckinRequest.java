package com.viegym.readiness.api;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.Set;

public record UpsertReadinessCheckinRequest(
        @DecimalMin(value = "0.0", message = "sleepHours must be at least 0")
                @DecimalMax(value = "16.0", message = "sleepHours must be at most 16")
                @Digits(integer = 2, fraction = 1, message = "sleepHours supports one decimal place")
                BigDecimal sleepHours,
        @Min(value = 1, message = "sleepQuality must be at least 1")
                @Max(value = 5, message = "sleepQuality must be at most 5")
                Integer sleepQuality,
        @NotNull(message = "energyLevel is required")
                @Min(value = 1, message = "energyLevel must be at least 1")
                @Max(value = 5, message = "energyLevel must be at most 5")
                Integer energyLevel,
        @Min(value = 1, message = "stressLevel must be at least 1")
                @Max(value = 5, message = "stressLevel must be at most 5")
                Integer stressLevel,
        @NotNull(message = "overallSoreness is required")
                @Min(value = 0, message = "overallSoreness must be at least 0")
                @Max(value = 10, message = "overallSoreness must be at most 10")
                Integer overallSoreness,
        @NotNull(message = "painLevel is required")
                @Min(value = 0, message = "painLevel must be at least 0")
                @Max(value = 10, message = "painLevel must be at most 10")
                Integer painLevel,
        @NotNull(message = "painAreas is required")
                @Size(max = 11, message = "painAreas contains too many values")
                Set<PainArea> painAreas,
        @Min(value = 10, message = "availableMinutes must be at least 10")
                @Max(value = 240, message = "availableMinutes must be at most 240")
                Integer availableMinutes,
        @Size(max = 500, message = "note supports at most 500 characters") String note) {}
