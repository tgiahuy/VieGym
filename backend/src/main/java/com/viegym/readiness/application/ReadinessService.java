package com.viegym.readiness.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.viegym.common.api.FieldViolation;
import com.viegym.common.error.ApiValidationException;
import com.viegym.observability.CorrelationId;
import com.viegym.readiness.api.PainArea;
import com.viegym.readiness.api.ReadinessCheckinResponse;
import com.viegym.readiness.api.ReadinessUpsertResponse;
import com.viegym.readiness.api.UpsertReadinessCheckinRequest;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ReadinessService {
    private static final ZoneId DEFAULT_TIMEZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final int MAX_RANGE_DAYS = 90;
    private static final TypeReference<LinkedHashSet<PainArea>> PAIN_AREA_SET =
            new TypeReference<>() {};

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public ReadinessService(JdbcTemplate jdbc, ObjectMapper objectMapper, Clock clock) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    @Transactional
    public ReadinessUpsertResponse upsert(
            long userId, LocalDate checkinDate, UpsertReadinessCheckinRequest request) {
        validateDate(userId, checkinDate);
        validatePain(request);

        StoredCheckin stored =
                jdbc.queryForObject(
                        """
                        INSERT INTO user_readiness_checkins (
                            user_id, checkin_date, sleep_hours, sleep_quality, energy_level,
                            stress_level, overall_soreness, pain_level, pain_areas,
                            available_minutes, note
                        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?)
                        ON CONFLICT (user_id, checkin_date) DO UPDATE SET
                            sleep_hours = EXCLUDED.sleep_hours,
                            sleep_quality = EXCLUDED.sleep_quality,
                            energy_level = EXCLUDED.energy_level,
                            stress_level = EXCLUDED.stress_level,
                            overall_soreness = EXCLUDED.overall_soreness,
                            pain_level = EXCLUDED.pain_level,
                            pain_areas = EXCLUDED.pain_areas,
                            available_minutes = EXCLUDED.available_minutes,
                            note = EXCLUDED.note,
                            updated_at = now()
                        RETURNING *, (xmax = 0) AS created
                        """,
                        (rs, rowNum) ->
                                new StoredCheckin(map(rs, rowNum), rs.getBoolean("created")),
                        userId,
                        checkinDate,
                        request.sleepHours(),
                        request.sleepQuality(),
                        request.energyLevel(),
                        request.stressLevel(),
                        request.overallSoreness(),
                        request.painLevel(),
                        write(request.painAreas()),
                        request.availableMinutes(),
                        normalizeNote(request.note()));

        recordAudit(userId, stored.response(), stored.created());
        return new ReadinessUpsertResponse(stored.created(), stored.response());
    }

    @Transactional(readOnly = true)
    public ReadinessCheckinResponse today(long userId) {
        return find(userId, todayFor(userId));
    }

    @Transactional(readOnly = true)
    public List<ReadinessCheckinResponse> list(long userId, LocalDate from, LocalDate to) {
        LocalDate resolvedTo = to == null ? todayFor(userId) : to;
        LocalDate resolvedFrom = from == null ? resolvedTo.minusDays(13) : from;
        List<FieldViolation> violations = new ArrayList<>();
        if (resolvedFrom.isAfter(resolvedTo)) {
            violations.add(
                    new FieldViolation("from", "INVALID_RANGE", "from must not be after to"));
        } else if (resolvedFrom.plusDays(MAX_RANGE_DAYS - 1L).isBefore(resolvedTo)) {
            violations.add(
                    new FieldViolation(
                            "from", "RANGE_TOO_LARGE", "date range supports at most 90 days"));
        }
        if (!violations.isEmpty()) {
            throw new ApiValidationException(violations);
        }
        return jdbc.query(
                """
                SELECT * FROM user_readiness_checkins
                WHERE user_id = ? AND checkin_date BETWEEN ? AND ?
                ORDER BY checkin_date DESC
                """,
                this::map,
                userId,
                resolvedFrom,
                resolvedTo);
    }

    private ReadinessCheckinResponse find(long userId, LocalDate date) {
        try {
            return jdbc.queryForObject(
                    "SELECT * FROM user_readiness_checkins WHERE user_id = ? AND checkin_date = ?",
                    this::map,
                    userId,
                    date);
        } catch (EmptyResultDataAccessException exception) {
            return null;
        }
    }

    private void validateDate(long userId, LocalDate checkinDate) {
        if (checkinDate.isAfter(todayFor(userId))) {
            throw new ApiValidationException(
                    List.of(
                            new FieldViolation(
                                    "checkinDate",
                                    "PAST_OR_PRESENT",
                                    "checkinDate must not be in the future")));
        }
    }

    private void validatePain(UpsertReadinessCheckinRequest request) {
        if (request.painLevel() != null
                && request.painLevel() > 0
                && (request.painAreas() == null || request.painAreas().isEmpty())) {
            throw new ApiValidationException(
                    List.of(
                            new FieldViolation(
                                    "painAreas",
                                    "REQUIRED_WITH_PAIN",
                                    "painAreas is required when painLevel is above 0")));
        }
    }

    private LocalDate todayFor(long userId) {
        String timezone =
                jdbc.query(
                                "SELECT timezone FROM user_profiles WHERE user_id = ?",
                                (rs, rowNum) -> rs.getString("timezone"),
                                userId)
                        .stream()
                        .findFirst()
                        .orElse(DEFAULT_TIMEZONE.getId());
        ZoneId zone;
        try {
            zone = ZoneId.of(timezone);
        } catch (DateTimeException exception) {
            zone = DEFAULT_TIMEZONE;
        }
        return LocalDate.now(clock.withZone(zone));
    }

    private ReadinessCheckinResponse map(ResultSet rs, int rowNum) throws SQLException {
        return new ReadinessCheckinResponse(
                rs.getLong("id"),
                rs.getObject("checkin_date", LocalDate.class),
                rs.getBigDecimal("sleep_hours"),
                nullableInteger(rs, "sleep_quality"),
                rs.getInt("energy_level"),
                nullableInteger(rs, "stress_level"),
                rs.getInt("overall_soreness"),
                rs.getInt("pain_level"),
                readPainAreas(rs.getString("pain_areas")),
                nullableInteger(rs, "available_minutes"),
                rs.getString("note"),
                rs.getObject("created_at", OffsetDateTime.class),
                rs.getObject("updated_at", OffsetDateTime.class));
    }

    private void recordAudit(long userId, ReadinessCheckinResponse response, boolean created) {
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("checkinDate", response.checkinDate());
        metadata.put("energyLevel", response.energyLevel());
        metadata.put("overallSoreness", response.overallSoreness());
        metadata.put("painLevel", response.painLevel());
        metadata.put("operation", created ? "CREATE" : "UPDATE");
        jdbc.update(
                """
                INSERT INTO audit_logs (
                    actor_user_id, actor_role, action, target_type, target_id,
                    result, correlation_id, metadata
                ) VALUES (?, 'USER', 'READINESS_CHECKIN_UPSERTED', 'READINESS_CHECKIN', ?,
                          'SUCCESS', ?, ?::jsonb)
                """,
                userId,
                response.id().toString(),
                CorrelationId.currentOrCreate(),
                write(metadata));
    }

    private String write(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Unable to serialize readiness data", exception);
        }
    }

    private Set<PainArea> readPainAreas(String value) {
        try {
            return Set.copyOf(objectMapper.readValue(value, PAIN_AREA_SET));
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Invalid stored pain areas", exception);
        }
    }

    private Integer nullableInteger(ResultSet rs, String column) throws SQLException {
        Number value = (Number) rs.getObject(column);
        return value == null ? null : value.intValue();
    }

    private String normalizeNote(String note) {
        return note == null || note.isBlank() ? null : note.trim();
    }

    private record StoredCheckin(ReadinessCheckinResponse response, boolean created) {}
}
