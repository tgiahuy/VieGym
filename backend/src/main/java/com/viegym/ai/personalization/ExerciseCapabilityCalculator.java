package com.viegym.ai.personalization;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class ExerciseCapabilityCalculator
        implements FeatureCalculator<List<Map<String, Object>>> {
    public static final String KEY = "exerciseCapabilities";
    private static final String VERSION = "exercise-capability-v1";
    private static final FeatureProvenance PROVENANCE =
            new FeatureProvenance(
                    "workout_exercise_logs+workout_set_logs",
                    List.of(
                            "exercise_id",
                            "exercise_name_snapshot",
                            "scheduled_date",
                            "weight_kg",
                            "reps",
                            "rpe",
                            "completed"));

    private final JdbcTemplate jdbc;

    public ExerciseCapabilityCalculator(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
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
    public FeatureValue<List<Map<String, Object>>> calculate(
            PersonalizationFeatureRequest request) {
        List<CapabilityRow> rows =
                jdbc.query(
                        """
                        with per_session as (
                            select el.exercise_id, max(el.exercise_name_snapshot) exercise_name,
                                   ws.scheduled_date, wl.id workout_log_id,
                                   max(sl.weight_kg) filter (
                                       where sl.completed and sl.weight_kg > 0
                                   ) working_weight,
                                   count(sl.id) total_sets,
                                   count(sl.id) filter (where sl.completed) completed_sets,
                                   avg(sl.reps) filter (where sl.completed and sl.reps is not null) avg_reps,
                                   avg(sl.rpe) filter (where sl.completed and sl.rpe is not null) avg_rpe,
                                   max(wl.completed_at) observed_at
                            from workout_exercise_logs el
                            join workout_logs wl on wl.id = el.workout_log_id
                            join workout_schedules ws on ws.id = wl.workout_schedule_id
                            left join workout_set_logs sl on sl.workout_exercise_log_id = el.id
                            where wl.user_id = ? and ws.scheduled_date between ? and ?
                            group by el.exercise_id, ws.scheduled_date, wl.id
                        ), ranked as (
                            select *, row_number() over (
                                partition by exercise_id
                                order by scheduled_date desc, workout_log_id desc
                            ) rn
                            from per_session
                        )
                        select exercise_id, max(exercise_name) exercise_name,
                               max(scheduled_date) last_performed,
                               max(working_weight) filter (where rn = 1) latest_weight,
                               max(working_weight) filter (where rn = 2) previous_weight,
                               sum(total_sets) total_sets,
                               sum(completed_sets) completed_sets,
                               avg(avg_reps) avg_reps,
                               avg(avg_rpe) avg_rpe,
                               count(*) session_count,
                               max(observed_at) observed_at
                        from ranked
                        group by exercise_id
                        order by last_performed desc, exercise_id
                        limit 30
                        """,
                        this::map,
                        request.userId(),
                        request.asOfDate().minusDays(89),
                        request.asOfDate());
        if (rows.isEmpty()) {
            return FeatureValue.insufficient(
                    KEY, VERSION, PROVENANCE, "EXERCISE_CAPABILITY_INSUFFICIENT_DATA");
        }
        List<Map<String, Object>> values =
                rows.stream().map(this::value).toList();
        CapabilityRow latest = rows.getFirst();
        int sessionSamples = rows.stream().mapToInt(CapabilityRow::sessionCount).sum();
        FeatureConfidence confidence =
                sessionSamples >= 10
                        ? FeatureConfidence.HIGH
                        : sessionSamples >= 3
                                ? FeatureConfidence.MEDIUM
                                : FeatureConfidence.LOW;
        long ageDays =
                Math.max(
                        0,
                        java.time.temporal.ChronoUnit.DAYS.between(
                                latest.lastPerformed(), request.asOfDate()));
        return new FeatureValue<>(
                KEY,
                values,
                rows.size(),
                VERSION,
                new FeatureFreshness(
                        ageDays <= 30
                                ? FeatureFreshness.State.FRESH
                                : FeatureFreshness.State.STALE,
                        latest.observedAt(),
                        ageDays),
                confidence,
                PROVENANCE,
                List.of());
    }

    private CapabilityRow map(ResultSet rs, int rowNum) throws SQLException {
        return new CapabilityRow(
                rs.getLong("exercise_id"),
                rs.getString("exercise_name"),
                rs.getObject("last_performed", LocalDate.class),
                rs.getBigDecimal("latest_weight"),
                rs.getBigDecimal("previous_weight"),
                rs.getInt("total_sets"),
                rs.getInt("completed_sets"),
                rs.getBigDecimal("avg_reps"),
                rs.getBigDecimal("avg_rpe"),
                rs.getInt("session_count"),
                rs.getObject("observed_at", OffsetDateTime.class));
    }

    private Map<String, Object> value(CapabilityRow row) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("exerciseId", row.exerciseId());
        result.put("name", row.name());
        result.put("lastPerformed", row.lastPerformed().toString());
        result.put("workingWeightKg", row.latestWeight());
        result.put("completedSets", row.completedSets());
        result.put("averageReps", rounded(row.averageReps()));
        result.put("averageRpe", rounded(row.averageRpe()));
        result.put(
                "setCompletionRate",
                row.totalSets() == 0
                        ? null
                        : BigDecimal.valueOf(row.completedSets() * 100L)
                                .divide(
                                        BigDecimal.valueOf(row.totalSets()),
                                        1,
                                        RoundingMode.HALF_UP));
        result.put("sessionCount", row.sessionCount());
        result.put("performanceTrend", trend(row.latestWeight(), row.previousWeight()));
        return result;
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

    private record CapabilityRow(
            long exerciseId,
            String name,
            LocalDate lastPerformed,
            BigDecimal latestWeight,
            BigDecimal previousWeight,
            int totalSets,
            int completedSets,
            BigDecimal averageReps,
            BigDecimal averageRpe,
            int sessionCount,
            OffsetDateTime observedAt) {}
}
