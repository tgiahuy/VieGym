package com.viegym.ai.personalization;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.viegym.ai.application.SafetyConstraintEngine;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Rule-based recovery estimate. It is intentionally explainable and is not a medical model. */
@Component
public class RecoveryEstimator implements FeatureCalculator<List<Map<String, Object>>> {
    public static final String KEY = "muscleRecovery";
    public static final String RULE_VERSION = "recovery-v2-rules-1";
    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {};
    private static final FeatureProvenance PROVENANCE =
            new FeatureProvenance(
                    "workout_logs+workout_set_logs+workout_session_feedback+user_readiness_checkins",
                    List.of(
                            "scheduled_date",
                            "completed",
                            "rpe",
                            "session_rpe",
                            "pain_during_workout",
                            "pain_areas",
                            "overall_soreness",
                            "training_experience"));

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public RecoveryEstimator(JdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    @Override
    public String key() {
        return KEY;
    }

    @Override
    public String version() {
        return RULE_VERSION;
    }

    @Override
    public FeatureValue<List<Map<String, Object>>> calculate(
            PersonalizationFeatureRequest request) {
        Readiness readiness = readiness(request.userId(), request.asOfDate());
        RecentPain recentPain = recentWorkoutPain(request.userId(), request.asOfDate());
        String experience = trainingExperience(request.userId());
        List<MuscleLoad> loads = muscleLoads(request.userId(), request.asOfDate());
        Set<String> painAreas = new LinkedHashSet<>();
        if (readiness != null) painAreas.addAll(readiness.painAreas());
        if (recentPain != null) painAreas.addAll(recentPain.painAreas());
        Set<String> painMuscles = SafetyConstraintEngine.affectedMuscles(painAreas);

        List<Map<String, Object>> values =
                loads.stream()
                        .map(load -> estimate(load, readiness, recentPain, painMuscles, experience, request.asOfDate()))
                        .toList();
        List<PersonalizationEvidence> evidence = new ArrayList<>();
        if (readiness == null) {
            evidence.add(PersonalizationEvidence.of("READINESS_INSUFFICIENT_DATA"));
        }
        if (readiness != null && readiness.painLevel() >= 7) {
            evidence.add(PersonalizationEvidence.of("HIGH_PAIN_AVOID_WORKOUT"));
        }
        if (!painMuscles.isEmpty()) {
            evidence.add(
                    new PersonalizationEvidence(
                            "PAIN_AFFECTED_MUSCLES", Map.of("muscles", painMuscles)));
        }
        long trainedMuscles = loads.stream().filter(load -> load.lastTrained() != null).count();
        OffsetDateTime observedAt =
                readiness != null
                        ? readiness.observedAt()
                        : recentPain != null ? recentPain.observedAt() : latestObservedAt(loads);
        return new FeatureValue<>(
                KEY,
                values,
                Math.toIntExact(trainedMuscles),
                RULE_VERSION,
                observedAt == null
                        ? FeatureFreshness.missing()
                        : new FeatureFreshness(
                                FeatureFreshness.State.FRESH,
                                observedAt,
                                readiness == null ? null : 0L),
                readiness == null
                        ? FeatureConfidence.LOW
                        : trainedMuscles >= 3
                                ? FeatureConfidence.HIGH
                                : FeatureConfidence.MEDIUM,
                PROVENANCE,
                evidence);
    }

    private Map<String, Object> estimate(
            MuscleLoad load,
            Readiness readiness,
            RecentPain recentPain,
            Set<String> painMuscles,
            String experience,
            LocalDate asOfDate) {
        List<String> reasons = new ArrayList<>();
        String status;
        Integer estimatedHours = null;
        Long elapsedHours =
                load.lastTrained() == null
                        ? null
                        : Math.max(0, ChronoUnit.DAYS.between(load.lastTrained(), asOfDate) * 24);
        int effectivePain =
                Math.max(
                        readiness == null ? 0 : readiness.painLevel(),
                        recentPain == null ? 0 : recentPain.painLevel());
        if (readiness == null) {
            status = "UNKNOWN";
            reasons.add("READINESS_UNKNOWN");
        } else if (effectivePain >= 7 || painMuscles.contains(load.muscle())) {
            status = "AVOID";
            reasons.add(effectivePain >= 7 ? "HIGH_PAIN" : "PAIN_AREA_MATCH");
        } else if (load.lastTrained() == null) {
            status = readiness.overallSoreness() >= 7 ? "PARTIAL" : "READY";
            reasons.add("NO_RECENT_TRAINING_LOAD");
        } else {
            estimatedHours = recoveryHours(load, readiness, experience);
            if (elapsedHours >= estimatedHours) {
                status = "READY";
                reasons.add("RECOVERY_WINDOW_MET");
            } else if (elapsedHours * 4 >= estimatedHours * 3L) {
                status = "PARTIAL";
                reasons.add("RECOVERY_WINDOW_PARTIAL");
            } else {
                status = "RECOVERING";
                reasons.add("RECOVERY_WINDOW_NOT_MET");
            }
        }

        Map<String, Object> value = new LinkedHashMap<>();
        value.put("muscle", load.muscle());
        value.put("status", status);
        value.put("lastTrained", load.lastTrained() == null ? null : load.lastTrained().toString());
        value.put("hoursSinceLastTrained", elapsedHours);
        value.put("estimatedRecoveryHours", estimatedHours);
        value.put("hardSets14d", load.hardSets());
        value.put("averageSetRpe", rounded(load.averageSetRpe()));
        value.put("averageSessionRpe", rounded(load.averageSessionRpe()));
        value.put("performanceTrend", trend(load.latestWeight(), load.previousWeight()));
        value.put("reasonCodes", reasons);
        value.put("ruleVersion", RULE_VERSION);
        return value;
    }

    private int recoveryHours(MuscleLoad load, Readiness readiness, String experience) {
        int hours =
                switch (experience) {
                    case "ADVANCED" -> 36;
                    case "INTERMEDIATE" -> 42;
                    default -> 48;
                };
        hours += Math.min(24, load.hardSets() * 2);
        if (atLeast(load.averageSetRpe(), "8")) hours += 12;
        if (atLeast(load.averageSessionRpe(), "8")) hours += 12;
        if ("DECLINING".equals(trend(load.latestWeight(), load.previousWeight()))) hours += 12;
        if (readiness.overallSoreness() >= 7) hours += 24;
        else if (readiness.overallSoreness() >= 4) hours += 12;
        return Math.min(96, hours);
    }

    private List<MuscleLoad> muscleLoads(long userId, LocalDate asOfDate) {
        return jdbc.query(
                """
                with per_session as (
                    select mg.code muscle, wl.id workout_log_id, ws.scheduled_date,
                           count(sl.id) filter (where sl.completed and sl.rpe >= 7) hard_sets,
                           avg(sl.rpe) filter (where sl.completed and sl.rpe is not null) avg_set_rpe,
                           max(f.session_rpe) avg_session_rpe,
                           max(sl.weight_kg) filter (where sl.completed and sl.weight_kg > 0) working_weight,
                           max(wl.completed_at) observed_at
                    from workout_logs wl
                    join workout_schedules ws on ws.id = wl.workout_schedule_id
                    join workout_exercise_logs el on el.workout_log_id = wl.id
                    join exercise_muscle_groups emg on emg.exercise_id = el.exercise_id and emg.role = 'PRIMARY'
                    join muscle_groups mg on mg.id = emg.muscle_group_id
                    left join workout_set_logs sl on sl.workout_exercise_log_id = el.id
                    left join workout_session_feedback f on f.workout_log_id = wl.id
                    where wl.user_id = ? and ws.scheduled_date between ? and ?
                    group by mg.code, wl.id, ws.scheduled_date
                ), ranked as (
                    select *, row_number() over (
                        partition by muscle order by scheduled_date desc, workout_log_id desc
                    ) rn
                    from per_session
                ), aggregate_load as (
                    select muscle, max(scheduled_date) last_trained, sum(hard_sets) hard_sets,
                           avg(avg_set_rpe) avg_set_rpe,
                           avg(avg_session_rpe) avg_session_rpe,
                           max(working_weight) filter (where rn = 1) latest_weight,
                           max(working_weight) filter (where rn = 2) previous_weight,
                           max(observed_at) observed_at
                    from ranked group by muscle
                )
                select mg.code muscle, a.last_trained, coalesce(a.hard_sets, 0) hard_sets,
                       a.avg_set_rpe, a.avg_session_rpe, a.latest_weight, a.previous_weight,
                       a.observed_at
                from muscle_groups mg
                left join aggregate_load a on a.muscle = mg.code
                order by mg.code
                """,
                this::mapLoad,
                userId,
                asOfDate.minusDays(13),
                asOfDate);
    }

    private MuscleLoad mapLoad(ResultSet rs, int rowNum) throws SQLException {
        return new MuscleLoad(
                rs.getString("muscle"),
                rs.getObject("last_trained", LocalDate.class),
                rs.getInt("hard_sets"),
                rs.getBigDecimal("avg_set_rpe"),
                rs.getBigDecimal("avg_session_rpe"),
                rs.getBigDecimal("latest_weight"),
                rs.getBigDecimal("previous_weight"),
                rs.getObject("observed_at", OffsetDateTime.class));
    }

    private Readiness readiness(long userId, LocalDate date) {
        List<Readiness> rows =
                jdbc.query(
                        """
                        select overall_soreness, pain_level, pain_areas::text pain_areas, updated_at
                        from user_readiness_checkins where user_id = ? and checkin_date = ?
                        """,
                        (rs, row) ->
                                new Readiness(
                                        rs.getInt("overall_soreness"),
                                        rs.getInt("pain_level"),
                                        readList(rs.getString("pain_areas")),
                                        rs.getObject("updated_at", OffsetDateTime.class)),
                        userId,
                        date);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    private RecentPain recentWorkoutPain(long userId, LocalDate asOfDate) {
        List<RecentPain> rows =
                jdbc.query(
                        """
                        select f.pain_during_workout, f.pain_areas::text pain_areas, f.updated_at
                        from workout_session_feedback f
                        join workout_logs wl on wl.id = f.workout_log_id
                        join workout_schedules ws on ws.id = wl.workout_schedule_id
                        where wl.user_id = ? and ws.scheduled_date between ? and ?
                          and f.pain_during_workout > 0
                        order by ws.scheduled_date desc, f.id desc limit 1
                        """,
                        (rs, row) ->
                                new RecentPain(
                                        rs.getInt("pain_during_workout"),
                                        readList(rs.getString("pain_areas")),
                                        rs.getObject("updated_at", OffsetDateTime.class)),
                        userId,
                        asOfDate.minusDays(6),
                        asOfDate);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    private String trainingExperience(long userId) {
        List<String> values =
                jdbc.queryForList(
                        "select training_experience from health_profiles where user_id = ?",
                        String.class,
                        userId);
        return values.isEmpty() || values.getFirst() == null ? "BEGINNER" : values.getFirst();
    }

    private List<String> readList(String json) {
        try {
            return objectMapper.readValue(json, STRING_LIST);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Invalid stored pain areas", exception);
        }
    }

    private OffsetDateTime latestObservedAt(List<MuscleLoad> loads) {
        return loads.stream()
                .map(MuscleLoad::observedAt)
                .filter(java.util.Objects::nonNull)
                .max(OffsetDateTime::compareTo)
                .orElse(null);
    }

    private boolean atLeast(BigDecimal value, String threshold) {
        return value != null && value.compareTo(new BigDecimal(threshold)) >= 0;
    }

    private BigDecimal rounded(BigDecimal value) {
        return value == null ? null : value.setScale(1, RoundingMode.HALF_UP);
    }

    private String trend(BigDecimal current, BigDecimal previous) {
        if (current == null || previous == null) return "UNKNOWN";
        int comparison = current.compareTo(previous);
        if (comparison > 0) return "IMPROVING";
        if (comparison < 0) return "DECLINING";
        return "STABLE";
    }

    private record MuscleLoad(
            String muscle,
            LocalDate lastTrained,
            int hardSets,
            BigDecimal averageSetRpe,
            BigDecimal averageSessionRpe,
            BigDecimal latestWeight,
            BigDecimal previousWeight,
            OffsetDateTime observedAt) {}

    private record Readiness(
            int overallSoreness,
            int painLevel,
            List<String> painAreas,
            OffsetDateTime observedAt) {}

    private record RecentPain(
            int painLevel, List<String> painAreas, OffsetDateTime observedAt) {}
}
