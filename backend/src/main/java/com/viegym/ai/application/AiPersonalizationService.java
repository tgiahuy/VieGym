package com.viegym.ai.application;

import com.viegym.ai.api.AiDtos;
import com.viegym.ai.personalization.ExerciseCapabilityCalculator;
import com.viegym.ai.personalization.FeatureValue;
import com.viegym.ai.personalization.HealthProfileFeatureCalculator;
import com.viegym.ai.personalization.NutritionAdherenceCalculator;
import com.viegym.ai.personalization.PersonalizationContextAssembler;
import com.viegym.ai.personalization.PersonalizationContextV2;
import com.viegym.ai.personalization.PersonalizationFeatureRequest;
import com.viegym.ai.personalization.PersonalizationFeatureService;
import com.viegym.ai.personalization.ReadinessFeatureCalculator;
import com.viegym.ai.personalization.RecoveryEstimator;
import com.viegym.ai.personalization.WeightTrendCalculator;
import com.viegym.ai.personalization.WorkoutFeedbackFeatureCalculator;
import com.viegym.ai.personalization.WorkoutLoadFeatureCalculator;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class AiPersonalizationService {
    private static final List<String> PURPOSES =
            List.of("WORKOUT_PLAN", "MEAL_PLAN", "CHAT", "DAILY_RECOMMENDATION");
    private static final List<String> FEATURE_KEYS =
            List.of(
                    HealthProfileFeatureCalculator.KEY,
                    WeightTrendCalculator.KEY,
                    NutritionAdherenceCalculator.KEY,
                    ReadinessFeatureCalculator.KEY,
                    WorkoutLoadFeatureCalculator.KEY,
                    ExerciseCapabilityCalculator.KEY,
                    RecoveryEstimator.KEY,
                    WorkoutFeedbackFeatureCalculator.KEY);
    private static final Map<String, String> DEEP_LINKS =
            Map.of(
                    "healthProfile", "/profile/health",
                    "weight", "/progress",
                    "equipment", "/profile/equipment",
                    "injury", "/profile/preferences",
                    "readiness", "/workout/generate",
                    "foodPreferences", "/profile/preferences",
                    "trainingPreferences", "/profile/preferences");

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final AiCoachService coach;
    private final PersonalizationFeatureService features;
    private final PersonalizationContextAssembler assembler;

    public AiPersonalizationService(
            JdbcTemplate jdbc,
            Clock clock,
            AiCoachService coach,
            PersonalizationFeatureService features,
            PersonalizationContextAssembler assembler) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.coach = coach;
        this.features = features;
        this.assembler = assembler;
    }

    public AiDtos.PersonalizationStatus status(Long userId) {
        AiDtos.Consent consent = coach.getConsent(userId);
        ZoneId timezone = zone(userId);
        LocalDate date = LocalDate.now(clock.withZone(timezone));
        Map<String, Map<String, Object>> completeness = new LinkedHashMap<>();
        if ("ENABLED".equals(consent.mode())) {
            PersonalizationFeatureRequest request =
                    features.request(userId, "PERSONALIZATION_CENTER", date, timezone);
            for (String purpose : PURPOSES) {
                PersonalizationContextV2 context =
                        assembler.assembleV2(request, purpose, date, timezone, true);
                completeness.put(purpose, context.completeness());
            }
        } else {
            PURPOSES.forEach(
                    purpose ->
                            completeness.put(
                                    purpose,
                                    Map.of(
                                            "status",
                                            "DISABLED",
                                            "score",
                                            0,
                                            "missingFeatures",
                                            List.of())));
        }
        return new AiDtos.PersonalizationStatus(
                consent, completeness, OffsetDateTime.now(clock.withZone(timezone)));
    }

    public AiDtos.PersonalizationDataSummary dataSummary(Long userId) {
        AiDtos.Consent consent = coach.getConsent(userId);
        ZoneId timezone = zone(userId);
        OffsetDateTime now = OffsetDateTime.now(clock.withZone(timezone));
        if (!"ENABLED".equals(consent.mode())) {
            return new AiDtos.PersonalizationDataSummary(false, Map.of(), DEEP_LINKS, now);
        }
        PersonalizationFeatureRequest request =
                features.request(userId, "PERSONALIZATION_CENTER", now.toLocalDate(), timezone);
        Map<String, Map<String, Object>> summaries = new LinkedHashMap<>();
        for (String key : FEATURE_KEYS) {
            FeatureValue<?> feature = features.get(request, key);
            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("value", feature.value());
            summary.put("version", feature.version());
            summary.put("sampleSize", feature.sampleSize());
            summary.put("confidence", feature.confidence().name());
            summary.put("freshness", feature.freshness().state().name());
            summary.put("observedAt", feature.freshness().observedAt());
            summary.put("ageDays", feature.freshness().ageDays());
            summary.put(
                    "evidenceCodes",
                    feature.evidence().stream().map(item -> item.code()).toList());
            summaries.put(key, summary);
        }
        return new AiDtos.PersonalizationDataSummary(true, summaries, DEEP_LINKS, now);
    }

    private ZoneId zone(Long userId) {
        List<String> zones =
                jdbc.queryForList(
                        "select timezone from user_profiles where user_id = ?",
                        String.class,
                        userId);
        return ZoneId.of(zones.isEmpty() ? "Asia/Ho_Chi_Minh" : zones.getFirst());
    }
}
