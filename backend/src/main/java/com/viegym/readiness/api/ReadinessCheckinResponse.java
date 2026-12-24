package com.viegym.readiness.api;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Set;

public record ReadinessCheckinResponse(
        Long id,
        LocalDate checkinDate,
        BigDecimal sleepHours,
        Integer sleepQuality,
        Integer energyLevel,
        Integer stressLevel,
        Integer overallSoreness,
        Integer painLevel,
        Set<PainArea> painAreas,
        Integer availableMinutes,
        String note,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt) {}
