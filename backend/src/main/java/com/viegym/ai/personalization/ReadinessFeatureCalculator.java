package com.viegym.ai.personalization;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class ReadinessFeatureCalculator implements FeatureCalculator<Map<String, Object>> {
    public static final String KEY = "readinessToday";
    private static final String VERSION = "readiness-v1";
    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {};
    private static final FeatureProvenance PROVENANCE =
            new FeatureProvenance(
                    "user_readiness_checkins",
                    List.of(
                            "sleep_hours",
                            "sleep_quality",
                            "energy_level",
                            "stress_level",
                            "overall_soreness",
                            "pain_level",
                            "pain_areas",
                            "available_minutes"));

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public ReadinessFeatureCalculator(JdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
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
        List<ReadinessRow> rows =
                jdbc.query(
                        """
                        select sleep_hours, sleep_quality, energy_level, stress_level,
                               overall_soreness, pain_level, pain_areas::text pain_areas,
                               available_minutes, updated_at
                        from user_readiness_checkins
                        where user_id = ? and checkin_date = ?
                        """,
                        this::map,
                        request.userId(),
                        request.asOfDate());
        if (rows.isEmpty()) {
            return FeatureValue.insufficient(
                    KEY, VERSION, PROVENANCE, "READINESS_INSUFFICIENT_DATA");
        }
        ReadinessRow row = rows.getFirst();
        FeatureConfidence confidence =
                row.value().get("sleepHours") == null
                                && row.value().get("stressLevel") == null
                        ? FeatureConfidence.MEDIUM
                        : FeatureConfidence.HIGH;
        return new FeatureValue<>(
                KEY,
                row.value(),
                1,
                VERSION,
                new FeatureFreshness(FeatureFreshness.State.FRESH, row.updatedAt(), 0L),
                confidence,
                PROVENANCE,
                List.of());
    }

    private ReadinessRow map(ResultSet rs, int rowNum) throws SQLException {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("sleepHours", rs.getObject("sleep_hours"));
        value.put("sleepQuality", nullableInteger(rs, "sleep_quality"));
        value.put("energyLevel", rs.getInt("energy_level"));
        value.put("stressLevel", nullableInteger(rs, "stress_level"));
        value.put("overallSoreness", rs.getInt("overall_soreness"));
        value.put("painLevel", rs.getInt("pain_level"));
        value.put("painAreas", readList(rs.getString("pain_areas")));
        value.put("availableMinutes", nullableInteger(rs, "available_minutes"));
        return new ReadinessRow(value, rs.getObject("updated_at", OffsetDateTime.class));
    }

    private Integer nullableInteger(ResultSet rs, String column) throws SQLException {
        Number value = (Number) rs.getObject(column);
        return value == null ? null : value.intValue();
    }

    private List<String> readList(String json) {
        try {
            return objectMapper.readValue(json, STRING_LIST);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Invalid stored readiness pain areas", exception);
        }
    }

    private record ReadinessRow(Map<String, Object> value, OffsetDateTime updatedAt) {}
}
