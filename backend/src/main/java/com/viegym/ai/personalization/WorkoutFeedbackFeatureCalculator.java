package com.viegym.ai.personalization;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class WorkoutFeedbackFeatureCalculator
        implements FeatureCalculator<Map<String, Object>> {
    public static final String KEY = "latestWorkoutFeedback";
    private static final String VERSION = "workout-feedback-v1";
    private static final FeatureProvenance PROVENANCE =
            new FeatureProvenance(
                    "workout_session_feedback",
                    List.of(
                            "session_rpe",
                            "difficulty_feedback",
                            "pain_during_workout",
                            "pain_areas",
                            "enjoyment"));

    private final JdbcTemplate jdbc;

    public WorkoutFeedbackFeatureCalculator(JdbcTemplate jdbc) {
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
        List<FeedbackRow> rows =
                jdbc.query(
                        """
                        select f.session_rpe, f.difficulty_feedback, f.pain_during_workout,
                               f.enjoyment, f.updated_at
                        from workout_session_feedback f
                        join workout_logs wl on wl.id = f.workout_log_id
                        where wl.user_id = ?
                        order by wl.completed_at desc, f.id desc limit 1
                        """,
                        this::map,
                        request.userId());
        if (rows.isEmpty()) {
            return FeatureValue.insufficient(
                    KEY, VERSION, PROVENANCE, "WORKOUT_FEEDBACK_INSUFFICIENT_DATA");
        }
        FeedbackRow row = rows.getFirst();
        return new FeatureValue<>(
                KEY,
                row.value(),
                1,
                VERSION,
                new FeatureFreshness(FeatureFreshness.State.FRESH, row.updatedAt(), 0L),
                FeatureConfidence.MEDIUM,
                PROVENANCE,
                List.of());
    }

    private FeedbackRow map(ResultSet rs, int rowNum) throws SQLException {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("sessionRpe", rs.getInt("session_rpe"));
        value.put("difficultyFeedback", rs.getString("difficulty_feedback"));
        value.put("painDuringWorkout", rs.getInt("pain_during_workout"));
        Number enjoyment = (Number) rs.getObject("enjoyment");
        value.put("enjoyment", enjoyment == null ? null : enjoyment.intValue());
        return new FeedbackRow(value, rs.getObject("updated_at", OffsetDateTime.class));
    }

    private record FeedbackRow(Map<String, Object> value, OffsetDateTime updatedAt) {}
}
