package com.viegym.workout.log.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.viegym.common.api.FieldViolation;
import com.viegym.common.error.ApiErrorCode;
import com.viegym.common.error.ApiException;
import com.viegym.common.error.ApiValidationException;
import com.viegym.observability.CorrelationId;
import com.viegym.readiness.api.PainArea;
import com.viegym.workout.log.api.UpsertWorkoutFeedbackRequest;
import com.viegym.workout.log.api.WorkoutCompletionReason;
import com.viegym.workout.log.api.WorkoutDifficultyFeedback;
import com.viegym.workout.log.api.WorkoutFeedbackResponse;
import com.viegym.workout.log.api.WorkoutFeedbackUpsertResponse;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WorkoutFeedbackService {
    private static final TypeReference<LinkedHashSet<PainArea>> PAIN_AREAS =
            new TypeReference<>() {};

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public WorkoutFeedbackService(JdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public WorkoutFeedbackUpsertResponse upsert(
            long userId, long workoutLogId, UpsertWorkoutFeedbackRequest request) {
        requireCompletedOwnedLog(userId, workoutLogId);
        validatePain(request);
        StoredFeedback stored =
                jdbc.queryForObject(
                        """
                        INSERT INTO workout_session_feedback (
                            workout_log_id, session_rpe, difficulty_feedback,
                            pain_during_workout, pain_areas, enjoyment,
                            completion_reason, note
                        ) VALUES (?, ?, ?, ?, ?::jsonb, ?, ?, ?)
                        ON CONFLICT (workout_log_id) DO UPDATE SET
                            session_rpe = EXCLUDED.session_rpe,
                            difficulty_feedback = EXCLUDED.difficulty_feedback,
                            pain_during_workout = EXCLUDED.pain_during_workout,
                            pain_areas = EXCLUDED.pain_areas,
                            enjoyment = EXCLUDED.enjoyment,
                            completion_reason = EXCLUDED.completion_reason,
                            note = EXCLUDED.note,
                            updated_at = now()
                        RETURNING *, (xmax = 0) AS created
                        """,
                        (rs, rowNum) ->
                                new StoredFeedback(map(rs, rowNum), rs.getBoolean("created")),
                        workoutLogId,
                        request.sessionRpe(),
                        request.difficultyFeedback().name(),
                        request.painDuringWorkout(),
                        write(request.painAreas()),
                        request.enjoyment(),
                        request.completionReason() == null
                                ? null
                                : request.completionReason().name(),
                        normalizeNote(request.note()));
        recordAudit(userId, stored.feedback(), stored.created());
        return new WorkoutFeedbackUpsertResponse(stored.created(), stored.feedback());
    }

    @Transactional(readOnly = true)
    public WorkoutFeedbackResponse get(long userId, long workoutLogId) {
        requireCompletedOwnedLog(userId, workoutLogId);
        return jdbc.query(
                        "SELECT * FROM workout_session_feedback WHERE workout_log_id = ?",
                        this::map,
                        workoutLogId)
                .stream()
                .findFirst()
                .orElse(null);
    }

    private void requireCompletedOwnedLog(long userId, long workoutLogId) {
        boolean exists =
                Boolean.TRUE.equals(
                        jdbc.queryForObject(
                                """
                                SELECT EXISTS (
                                    SELECT 1 FROM workout_logs wl
                                    JOIN workout_sessions ws ON ws.id = wl.workout_session_id
                                    WHERE wl.id = ? AND wl.user_id = ? AND ws.status = 'COMPLETED'
                                )
                                """,
                                Boolean.class,
                                workoutLogId,
                                userId));
        if (!exists) {
            throw new ApiException(ApiErrorCode.RESOURCE_NOT_FOUND, "Workout log not found");
        }
    }

    private void validatePain(UpsertWorkoutFeedbackRequest request) {
        if (request.painDuringWorkout() != null
                && request.painDuringWorkout() > 0
                && (request.painAreas() == null || request.painAreas().isEmpty())) {
            throw new ApiValidationException(
                    List.of(
                            new FieldViolation(
                                    "painAreas",
                                    "REQUIRED_WITH_PAIN",
                                    "painAreas is required when painDuringWorkout is above 0")));
        }
    }

    private WorkoutFeedbackResponse map(ResultSet rs, int rowNum) throws SQLException {
        return new WorkoutFeedbackResponse(
                rs.getLong("id"),
                rs.getLong("workout_log_id"),
                rs.getInt("session_rpe"),
                WorkoutDifficultyFeedback.valueOf(rs.getString("difficulty_feedback")),
                rs.getInt("pain_during_workout"),
                readPainAreas(rs.getString("pain_areas")),
                nullableInteger(rs, "enjoyment"),
                rs.getString("completion_reason") == null
                        ? null
                        : WorkoutCompletionReason.valueOf(rs.getString("completion_reason")),
                rs.getString("note"),
                rs.getObject("created_at", OffsetDateTime.class),
                rs.getObject("updated_at", OffsetDateTime.class));
    }

    private void recordAudit(long userId, WorkoutFeedbackResponse feedback, boolean created) {
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("sessionRpe", feedback.sessionRpe());
        metadata.put("difficultyFeedback", feedback.difficultyFeedback());
        metadata.put("painDuringWorkout", feedback.painDuringWorkout());
        metadata.put("operation", created ? "CREATE" : "UPDATE");
        jdbc.update(
                """
                INSERT INTO audit_logs (
                    actor_user_id, actor_role, action, target_type, target_id,
                    result, correlation_id, metadata
                ) VALUES (?, 'USER', 'WORKOUT_FEEDBACK_UPSERTED', 'WORKOUT_LOG', ?,
                          'SUCCESS', ?, ?::jsonb)
                """,
                userId,
                feedback.workoutLogId().toString(),
                CorrelationId.currentOrCreate(),
                write(metadata));
    }

    private Integer nullableInteger(ResultSet rs, String column) throws SQLException {
        Number value = (Number) rs.getObject(column);
        return value == null ? null : value.intValue();
    }

    private String normalizeNote(String note) {
        return note == null || note.isBlank() ? null : note.trim();
    }

    private String write(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Unable to serialize workout feedback", exception);
        }
    }

    private Set<PainArea> readPainAreas(String value) {
        try {
            return Set.copyOf(objectMapper.readValue(value, PAIN_AREAS));
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Invalid stored workout feedback pain areas", exception);
        }
    }

    private record StoredFeedback(WorkoutFeedbackResponse feedback, boolean created) {}
}
