package com.viegym.ai.personalization;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class WorkoutLoadFeatureCalculator implements FeatureCalculator<Map<String, Object>> {
    public static final String KEY = "workoutLoad";
    private static final String VERSION = "workout-load-v1";
    private static final FeatureProvenance PROVENANCE =
            new FeatureProvenance(
                    "workout_schedules+workout_logs+workout_set_logs+workout_session_feedback",
                    List.of(
                            "scheduled_date",
                            "status",
                            "duration_seconds",
                            "total_volume_kg",
                            "completed",
                            "rpe",
                            "session_rpe"));

    private final JdbcTemplate jdbc;

    public WorkoutLoadFeatureCalculator(JdbcTemplate jdbc) {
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
    public FeatureValue<Map<String, Object>> calculate(PersonalizationFeatureRequest request) {
        LocalDate from28 = request.asOfDate().minusDays(27);
        Map<String, Object> adherence =
                jdbc.queryForMap(
                        """
                        select
                          count(*) filter (where scheduled_date >= ? and status <> 'CANCELLED') planned_7d,
                          count(*) filter (where scheduled_date >= ? and status = 'COMPLETED') completed_7d,
                          count(*) filter (where status <> 'CANCELLED') planned_28d,
                          count(*) filter (where status = 'COMPLETED') completed_28d
                        from workout_schedules
                        where user_id = ? and scheduled_date between ? and ?
                        """,
                        request.asOfDate().minusDays(6),
                        request.asOfDate().minusDays(6),
                        request.userId(),
                        from28,
                        request.asOfDate());
        List<SessionLoad> sessions =
                jdbc.query(
                        """
                        select ws.scheduled_date, wl.duration_seconds, wl.total_volume_kg,
                               f.session_rpe, wl.completed_at
                        from workout_logs wl
                        join workout_schedules ws on ws.id = wl.workout_schedule_id
                        left join workout_session_feedback f on f.workout_log_id = wl.id
                        where wl.user_id = ? and ws.scheduled_date between ? and ?
                        order by ws.scheduled_date, wl.id
                        """,
                        this::mapSession,
                        request.userId(),
                        from28,
                        request.asOfDate());
        if (sessions.isEmpty() && number(adherence.get("planned_28d")) == 0) {
            return FeatureValue.insufficient(
                    KEY, VERSION, PROVENANCE, "WORKOUT_LOAD_INSUFFICIENT_DATA");
        }

        SetSummary sets = setSummary(request.userId(), from28, request.asOfDate());
        List<Map<String, Object>> muscles =
                muscleSummary(request.userId(), from28, request.asOfDate());
        int planned7 = number(adherence.get("planned_7d"));
        int completed7 = number(adherence.get("completed_7d"));
        int planned28 = number(adherence.get("planned_28d"));
        int completed28 = number(adherence.get("completed_28d"));
        BigDecimal volume7 =
                sessions.stream()
                        .filter(s -> !s.date().isBefore(request.asOfDate().minusDays(6)))
                        .map(SessionLoad::volume)
                        .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal volume28 =
                sessions.stream()
                        .map(SessionLoad::volume)
                        .reduce(BigDecimal.ZERO, BigDecimal::add);
        List<BigDecimal> rpes =
                sessions.stream().map(SessionLoad::sessionRpe).filter(java.util.Objects::nonNull).toList();
        BigDecimal acuteLoad = sessionLoad(sessions, request.asOfDate().minusDays(6));
        BigDecimal chronicWeeklyLoad = sessionLoad(sessions, from28);
        if (chronicWeeklyLoad != null) {
            chronicWeeklyLoad = chronicWeeklyLoad.divide(BigDecimal.valueOf(4), 1, RoundingMode.HALF_UP);
        }
        BigDecimal loadRatio =
                acuteLoad == null
                                || chronicWeeklyLoad == null
                                || chronicWeeklyLoad.signum() == 0
                        ? null
                        : acuteLoad.divide(chronicWeeklyLoad, 2, RoundingMode.HALF_UP);

        Map<String, Object> value = new LinkedHashMap<>();
        value.put("plannedSessions7d", planned7);
        value.put("completedSessions7d", completed7);
        value.put("completionRate7d", percentage(completed7, planned7));
        value.put("plannedSessions28d", planned28);
        value.put("completedSessions28d", completed28);
        value.put("completionRate28d", percentage(completed28, planned28));
        value.put("averageDurationMinutes", averageDuration(sessions));
        value.put("volume7dKg", volume7);
        value.put("volume28dKg", volume28);
        value.put("completedSets28d", sets.completedSets());
        value.put("hardSets28d", sets.hardSets());
        value.put("averageSetRpe", sets.averageRpe());
        value.put("averageSessionRpe", average(rpes));
        value.put("acuteLoad7d", acuteLoad);
        value.put("chronicWeeklyLoad28d", chronicWeeklyLoad);
        value.put("acuteChronicRatio", loadRatio);
        value.put("loadTrend", loadRatio == null ? "UNKNOWN" : loadRatio.compareTo(BigDecimal.ONE) > 0 ? "UP" : "STABLE_OR_DOWN");
        value.put("loadSpike", loadRatio != null && loadRatio.compareTo(new BigDecimal("1.50")) > 0);
        value.put("muscleGroups", muscles);

        List<PersonalizationEvidence> evidence = new ArrayList<>();
        if (sessions.isEmpty()) {
            evidence.add(PersonalizationEvidence.of("WORKOUT_HISTORY_INSUFFICIENT_DATA"));
        }
        if (!sessions.isEmpty() && rpes.isEmpty() && sets.averageRpe() == null) {
            evidence.add(PersonalizationEvidence.of("RPE_INSUFFICIENT_DATA"));
        }
        if (loadRatio != null && loadRatio.compareTo(new BigDecimal("1.50")) > 0) {
            evidence.add(
                    new PersonalizationEvidence(
                            "TRAINING_LOAD_SPIKE", Map.of("ratio", loadRatio)));
        }
        FeatureConfidence confidence =
                completed28 >= 8
                        ? FeatureConfidence.HIGH
                        : completed28 >= 3
                                ? FeatureConfidence.MEDIUM
                                : FeatureConfidence.LOW;
        SessionLoad latest = sessions.isEmpty() ? null : sessions.getLast();
        OffsetDateTime observedAt = latest == null ? null : latest.completedAt();
        long ageDays =
                latest == null
                        ? 0
                        : Math.max(
                                0,
                                java.time.temporal.ChronoUnit.DAYS.between(
                                        latest.date(), request.asOfDate()));
        return new FeatureValue<>(
                KEY,
                value,
                sessions.size(),
                VERSION,
                observedAt == null
                        ? FeatureFreshness.missing()
                        : new FeatureFreshness(
                                ageDays <= 14
                                        ? FeatureFreshness.State.FRESH
                                        : FeatureFreshness.State.STALE,
                                observedAt,
                                ageDays),
                confidence,
                PROVENANCE,
                evidence);
    }

    private SetSummary setSummary(long userId, LocalDate from, LocalDate to) {
        return jdbc.queryForObject(
                """
                select count(*) filter (where sl.completed) completed_sets,
                       count(*) filter (where sl.completed and sl.rpe >= 7) hard_sets,
                       avg(sl.rpe) filter (where sl.completed and sl.rpe is not null) avg_rpe
                from workout_set_logs sl
                join workout_exercise_logs el on el.id = sl.workout_exercise_log_id
                join workout_logs wl on wl.id = el.workout_log_id
                join workout_schedules ws on ws.id = wl.workout_schedule_id
                where wl.user_id = ? and ws.scheduled_date between ? and ?
                """,
                (rs, rowNum) ->
                        new SetSummary(
                                rs.getInt("completed_sets"),
                                rs.getInt("hard_sets"),
                                rs.getBigDecimal("avg_rpe")),
                userId,
                from,
                to);
    }

    private List<Map<String, Object>> muscleSummary(long userId, LocalDate from, LocalDate to) {
        return jdbc.query(
                """
                select mg.code,
                       count(*) filter (where sl.completed) completed_sets,
                       count(*) filter (where sl.completed and sl.rpe >= 7) hard_sets,
                       coalesce(sum(case when sl.completed then coalesce(sl.weight_kg, 0) * coalesce(sl.reps, 0) else 0 end), 0) volume
                from workout_set_logs sl
                join workout_exercise_logs el on el.id = sl.workout_exercise_log_id
                join workout_logs wl on wl.id = el.workout_log_id
                join workout_schedules ws on ws.id = wl.workout_schedule_id
                join exercise_muscle_groups emg on emg.exercise_id = el.exercise_id and emg.role = 'PRIMARY'
                join muscle_groups mg on mg.id = emg.muscle_group_id
                where wl.user_id = ? and ws.scheduled_date between ? and ?
                group by mg.code order by mg.code
                """,
                (rs, rowNum) -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("muscle", rs.getString("code"));
                    row.put("completedSets", rs.getInt("completed_sets"));
                    row.put("hardSets", rs.getInt("hard_sets"));
                    row.put("volumeKg", rs.getBigDecimal("volume"));
                    return row;
                },
                userId,
                from,
                to);
    }

    private SessionLoad mapSession(ResultSet rs, int rowNum) throws SQLException {
        Number rpe = (Number) rs.getObject("session_rpe");
        return new SessionLoad(
                rs.getObject("scheduled_date", LocalDate.class),
                rs.getInt("duration_seconds"),
                rs.getBigDecimal("total_volume_kg"),
                rpe == null ? null : BigDecimal.valueOf(rpe.doubleValue()),
                rs.getObject("completed_at", OffsetDateTime.class));
    }

    private BigDecimal sessionLoad(List<SessionLoad> sessions, LocalDate from) {
        List<BigDecimal> loads =
                sessions.stream()
                        .filter(session -> !session.date().isBefore(from))
                        .filter(session -> session.sessionRpe() != null)
                        .map(
                                session ->
                                        BigDecimal.valueOf(session.durationSeconds())
                                                .divide(BigDecimal.valueOf(60), 2, RoundingMode.HALF_UP)
                                                .multiply(session.sessionRpe()))
                        .toList();
        return loads.isEmpty()
                ? null
                : loads.stream().reduce(BigDecimal.ZERO, BigDecimal::add).setScale(1, RoundingMode.HALF_UP);
    }

    private BigDecimal averageDuration(List<SessionLoad> sessions) {
        if (sessions.isEmpty()) return null;
        double seconds = sessions.stream().mapToInt(SessionLoad::durationSeconds).average().orElse(0);
        return BigDecimal.valueOf(seconds / 60).setScale(1, RoundingMode.HALF_UP);
    }

    private BigDecimal average(List<BigDecimal> values) {
        if (values.isEmpty()) return null;
        return values.stream()
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .divide(BigDecimal.valueOf(values.size()), 1, RoundingMode.HALF_UP);
    }

    private BigDecimal percentage(int completed, int planned) {
        return planned == 0
                ? null
                : BigDecimal.valueOf(completed * 100L)
                        .divide(BigDecimal.valueOf(planned), 1, RoundingMode.HALF_UP);
    }

    private int number(Object value) {
        return value == null ? 0 : ((Number) value).intValue();
    }

    private record SessionLoad(
            LocalDate date,
            int durationSeconds,
            BigDecimal volume,
            BigDecimal sessionRpe,
            OffsetDateTime completedAt) {}

    private record SetSummary(int completedSets, int hardSets, BigDecimal averageRpe) {}
}
