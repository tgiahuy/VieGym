package com.viegym.ai.personalization;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

@Service
public class PersonalizationContextAssembler {
    private static final Map<String, List<String>> PURPOSE_FEATURES =
            Map.of(
                    "WORKOUT_PLAN",
                            List.of(
                                    HealthProfileFeatureCalculator.KEY,
                                    ReadinessFeatureCalculator.KEY,
                                    WorkoutLoadFeatureCalculator.KEY,
                                    ExerciseCapabilityCalculator.KEY,
                                    RecoveryEstimator.KEY,
                                    WorkoutFeedbackFeatureCalculator.KEY),
                    "MEAL_PLAN",
                            List.of(
                                    HealthProfileFeatureCalculator.KEY,
                                    WeightTrendCalculator.KEY,
                                    NutritionAdherenceCalculator.KEY),
                    "DAILY_RECOMMENDATION",
                            List.of(
                                    HealthProfileFeatureCalculator.KEY,
                                    ReadinessFeatureCalculator.KEY,
                                    WeightTrendCalculator.KEY,
                                    NutritionAdherenceCalculator.KEY,
                                    WorkoutLoadFeatureCalculator.KEY,
                                    RecoveryEstimator.KEY),
                    "CHAT",
                            List.of(
                                    HealthProfileFeatureCalculator.KEY,
                                    ReadinessFeatureCalculator.KEY,
                                    WorkoutFeedbackFeatureCalculator.KEY));
    private final PersonalizationFeatureService features;
    private final PersonalizationCompletenessService completeness;

    public PersonalizationContextAssembler(
            PersonalizationFeatureService features,
            PersonalizationCompletenessService completeness) {
        this.features = features;
        this.completeness = completeness;
    }

    public void applyFoundation(
            PersonalizationFeatureRequest request, Map<String, Object> legacyData) {
        FeatureValue<?> health = features.get(request, HealthProfileFeatureCalculator.KEY);
        if (health.sufficient() && health.value() instanceof Map<?, ?> raw) {
            Map<String, Object> value = new LinkedHashMap<>();
            raw.forEach((key, item) -> value.put(String.valueOf(key), item));
            legacyData.put("health", value);
        }
    }

    public Map<String, Object> completeness(
            String purpose, boolean personalized, Map<String, Object> data) {
        return completeness.evaluate(purpose, personalized, data);
    }

    public Map<String, Object> snapshot(PersonalizationFeatureRequest request) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("versions", features.versions(request));
        result.put("states", features.states(request));
        return result;
    }

    public PersonalizationContextV2 assembleV2(
            PersonalizationFeatureRequest request,
            String purpose,
            java.time.LocalDate asOfDate,
            java.time.ZoneId timezone,
            boolean personalized) {
        String normalizedPurpose = PersonalizationCompletenessService.normalizePurpose(purpose);
        if (!personalized) {
            return new PersonalizationContextV2(
                    "context-v2",
                    normalizedPurpose,
                    asOfDate.atStartOfDay(timezone).toOffsetDateTime(),
                    timezone.getId(),
                    "DISABLED",
                    Map.of("status", "READY", "score", 100, "missingFeatures", List.of()),
                    Map.of());
        }
        if (request == null) throw new IllegalArgumentException("Feature request is required");
        Map<String, FeatureValue<?>> selected = new LinkedHashMap<>();
        for (String key : PURPOSE_FEATURES.getOrDefault(normalizedPurpose, List.of())) {
            selected.put(key, features.get(request, key));
        }
        List<String> missing =
                selected.entrySet().stream()
                        .filter(entry -> !entry.getValue().sufficient())
                        .map(Map.Entry::getKey)
                        .toList();
        int score =
                selected.isEmpty()
                        ? 100
                        : (selected.size() - missing.size()) * 100 / selected.size();
        Map<String, Object> completeness = new LinkedHashMap<>();
        completeness.put(
                "status", missing.isEmpty() ? "READY" : score == 0 ? "NEEDS_INPUT" : "PARTIAL");
        completeness.put("score", score);
        completeness.put("missingFeatures", missing);
        return new PersonalizationContextV2(
                "context-v2",
                normalizedPurpose,
                asOfDate.atStartOfDay(timezone).toOffsetDateTime(),
                timezone.getId(),
                "ENABLED",
                completeness,
                selected);
    }
}
