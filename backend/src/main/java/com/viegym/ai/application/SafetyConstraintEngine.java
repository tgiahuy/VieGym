package com.viegym.ai.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Central, deterministic hard constraints applied before workout candidates reach an AI model. */
@Component
public class SafetyConstraintEngine {
    public static final String RULE_VERSION = "safety-constraints-v1";
    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {};

    private static final Map<String, Set<String>> PAIN_MUSCLES =
            Map.ofEntries(
                    Map.entry("HEAD_NECK", Set.of("NECK", "TRAPS")),
                    Map.entry("SHOULDER", Set.of("SHOULDERS", "TRAPS")),
                    Map.entry("CHEST", Set.of("CHEST")),
                    Map.entry("UPPER_BACK", Set.of("UPPER_BACK", "LATS", "TRAPS")),
                    Map.entry("LOWER_BACK", Set.of("LOWER_BACK")),
                    Map.entry("ELBOW", Set.of("BICEPS", "TRICEPS", "FOREARMS")),
                    Map.entry("WRIST_HAND", Set.of("FOREARMS")),
                    Map.entry("HIP", Set.of("GLUTES", "ADDUCTORS", "ABDUCTORS")),
                    Map.entry("KNEE", Set.of("QUADRICEPS", "HAMSTRINGS", "CALVES")),
                    Map.entry("ANKLE_FOOT", Set.of("CALVES")));

    private static final Map<String, String> PAIN_TO_INJURY =
            Map.of(
                    "HEAD_NECK", "NECK",
                    "SHOULDER", "SHOULDER",
                    "LOWER_BACK", "LOWER_BACK",
                    "ELBOW", "ELBOW",
                    "WRIST_HAND", "WRIST",
                    "HIP", "HIP",
                    "KNEE", "KNEE",
                    "ANKLE_FOOT", "ANKLE");

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public SafetyConstraintEngine(JdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    public SafetyDecision evaluate(long userId, LocalDate date, Collection<String> injuries) {
        Set<String> injuryCodes = new LinkedHashSet<>(injuries == null ? List.of() : injuries);
        Set<String> excludedMuscles =
                new LinkedHashSet<>(InjuryExerciseRules.excludedMuscles(injuryCodes));
        Set<String> excludedNames =
                new LinkedHashSet<>(InjuryExerciseRules.excludedNameFragments(injuryCodes));
        List<String> reasons = new ArrayList<>();
        if (!injuryCodes.isEmpty()) reasons.add("DECLARED_INJURY_CONSTRAINT");

        List<Map<String, Object>> readiness =
                jdbc.queryForList(
                        """
                        select pain_level, pain_areas::text pain_areas
                        from user_readiness_checkins
                        where user_id = ? and checkin_date = ?
                        """,
                        userId,
                        date);
        if (readiness.isEmpty()) {
            reasons.add("READINESS_UNKNOWN");
            return new SafetyDecision(
                    false, excludedMuscles, excludedNames, reasons, RULE_VERSION);
        }

        Map<String, Object> row = readiness.getFirst();
        int painLevel = ((Number) row.get("pain_level")).intValue();
        List<String> painAreas = readList(String.valueOf(row.get("pain_areas")));
        for (String area : painAreas) {
            excludedMuscles.addAll(affectedMuscles(Set.of(area)));
            String injury = PAIN_TO_INJURY.get(area);
            if (injury != null) {
                excludedNames.addAll(InjuryExerciseRules.excludedNameFragments(Set.of(injury)));
            }
        }
        if (painLevel > 0 && !painAreas.isEmpty()) reasons.add("CURRENT_PAIN_AREA_EXCLUDED");
        boolean blocked = painLevel >= 7;
        if (blocked) reasons.add("HIGH_PAIN_BLOCKS_WORKOUT");
        return new SafetyDecision(blocked, excludedMuscles, excludedNames, reasons, RULE_VERSION);
    }

    public static Set<String> affectedMuscles(Collection<String> painAreas) {
        Set<String> result = new LinkedHashSet<>();
        if (painAreas == null) return result;
        painAreas.forEach(area -> result.addAll(PAIN_MUSCLES.getOrDefault(area, Set.of())));
        return result;
    }

    private List<String> readList(String json) {
        try {
            return objectMapper.readValue(json, STRING_LIST);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Invalid stored readiness pain areas", exception);
        }
    }

    public record SafetyDecision(
            boolean blocked,
            Set<String> excludedMuscles,
            Set<String> excludedNameFragments,
            List<String> reasonCodes,
            String ruleVersion) {
        public SafetyDecision {
            excludedMuscles = Set.copyOf(excludedMuscles);
            excludedNameFragments = Set.copyOf(excludedNameFragments);
            reasonCodes = List.copyOf(reasonCodes);
        }
    }
}
