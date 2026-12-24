package com.viegym.ai.personalization;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class HealthProfileFeatureCalculator implements FeatureCalculator<Map<String, Object>> {
    public static final String KEY = "healthProfile";
    private static final String VERSION = "health-profile-v1";
    private static final FeatureProvenance PROVENANCE =
            new FeatureProvenance(
                    "health_profiles",
                    List.of(
                            "bmi",
                            "bmr_kcal",
                            "tdee_kcal",
                            "fitness_goal",
                            "training_experience",
                            "target_weight_kg",
                            "workout_days_per_week",
                            "session_duration_minutes",
                            "roadmap_weeks"));

    private final JdbcTemplate jdbc;
    private final Clock clock;

    public HealthProfileFeatureCalculator(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Override
    public String key() {
        return KEY;
    }

    @Override
    public String version() {
        return VERSION;
    }

    @Override
    public FeatureValue<Map<String, Object>> calculate(PersonalizationFeatureRequest request) {
        List<HealthRow> rows =
                jdbc.query(
                        """
                        select bmi, bmr_kcal, tdee_kcal, fitness_goal, training_experience,
                               target_weight_kg, workout_days_per_week, session_duration_minutes,
                               roadmap_weeks, updated_at
                        from health_profiles where user_id = ?
                        """,
                        this::map,
                        request.userId());
        if (rows.isEmpty()) {
            return FeatureValue.insufficient(
                    KEY, VERSION, PROVENANCE, "HEALTH_PROFILE_INSUFFICIENT_DATA");
        }
        HealthRow row = rows.getFirst();
        long ageDays =
                Math.max(
                        0,
                        ChronoUnit.DAYS.between(
                                row.updatedAt().atZoneSameInstant(request.timezone()).toLocalDate(),
                                request.asOfDate()));
        FeatureFreshness freshness =
                new FeatureFreshness(
                        ageDays <= 180
                                ? FeatureFreshness.State.FRESH
                                : FeatureFreshness.State.STALE,
                        row.updatedAt(),
                        ageDays);
        return new FeatureValue<>(
                KEY,
                row.value(),
                1,
                VERSION,
                freshness,
                FeatureConfidence.HIGH,
                PROVENANCE,
                ageDays <= 180
                        ? List.of()
                        : List.of(PersonalizationEvidence.of("HEALTH_PROFILE_STALE")));
    }

    private HealthRow map(ResultSet rs, int rowNum) throws SQLException {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("bmi", rs.getObject("bmi"));
        value.put("bmr_kcal", rs.getObject("bmr_kcal"));
        value.put("tdee_kcal", rs.getObject("tdee_kcal"));
        value.put("fitness_goal", rs.getString("fitness_goal"));
        value.put("training_experience", rs.getString("training_experience"));
        value.put("target_weight_kg", rs.getObject("target_weight_kg"));
        value.put("workout_days_per_week", rs.getObject("workout_days_per_week"));
        value.put("session_duration_minutes", rs.getObject("session_duration_minutes"));
        value.put("roadmap_weeks", rs.getObject("roadmap_weeks"));
        return new HealthRow(value, rs.getObject("updated_at", OffsetDateTime.class));
    }

    private record HealthRow(Map<String, Object> value, OffsetDateTime updatedAt) {}
}
