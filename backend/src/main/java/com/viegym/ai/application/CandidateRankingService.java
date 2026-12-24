package com.viegym.ai.application;

import com.viegym.ai.personalization.FeatureValue;
import com.viegym.ai.personalization.ExerciseCapabilityCalculator;
import com.viegym.ai.personalization.NutritionAdherenceCalculator;
import com.viegym.ai.personalization.PersonalizationFeatureRequest;
import com.viegym.ai.personalization.PersonalizationFeatureService;
import com.viegym.ai.personalization.WorkoutLoadFeatureCalculator;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Deterministic candidate scoring. Hard safety filters must run before this service. */
@Service
public class CandidateRankingService {
    public static final String VERSION = "candidate-ranking-v2-rules-1";

    private final JdbcTemplate jdbc;
    private final PersonalizationFeatureService features;
    private final AiTelemetry telemetry;

    public CandidateRankingService(
            JdbcTemplate jdbc, PersonalizationFeatureService features, AiTelemetry telemetry) {
        this.jdbc = jdbc;
        this.features = features;
        this.telemetry = telemetry;
    }

    public List<Map<String, Object>> rankExercises(
            long userId,
            LocalDate date,
            List<Map<String, Object>> candidates,
            List<Map<String, Object>> legacyOrder,
            List<Map<String, Object>> recovery,
            PersonalizationFeatureRequest request,
            int limit) {
        Set<Long> favorites = ids("favorite_exercises", "exercise_id", userId);
        Map<Long, Integer> recent = recentExercises(userId, date);
        Map<String, Integer> hardSets = hardSets(request);
        Map<Long, Map<String, Object>> capabilities = capabilities(request);
        Map<String, String> recoveryStates = new HashMap<>();
        recovery.forEach(
                row ->
                        recoveryStates.put(
                                String.valueOf(row.get("muscle")),
                                String.valueOf(row.get("status"))));
        String goal = fitnessGoal(userId);

        List<Scored> scored = new ArrayList<>();
        for (Map<String, Object> candidate : candidates) {
            long id = id(candidate);
            String muscle = String.valueOf(candidate.get("primaryMuscle"));
            double score = 0;
            if (favorites.contains(id)) score += 25;
            score += Math.max(0, 12 - hardSets.getOrDefault(muscle, 0));
            score += recoveryScore(recoveryStates.getOrDefault(muscle, "UNKNOWN"));
            score += goalScore(goal, candidate);
            Map<String, Object> capability = capabilities.get(id);
            score += capabilityScore(capability);
            score -= recent.getOrDefault(id, 0) * 8.0;
            scored.add(
                    new Scored(
                            exerciseOutput(candidate, recoveryStates, capability),
                            score,
                            tie(userId, date, id)));
        }
        scored.sort(
                Comparator.comparingDouble(Scored::score)
                        .reversed()
                        .thenComparingInt(Scored::tie)
                        .thenComparingLong(item -> id(item.value())));
        List<Map<String, Object>> ranked =
                scored.stream().limit(limit).map(Scored::value).toList();
        telemetry.recordCandidateRanking(
                "WORKOUT_PLAN", VERSION, overlap(legacyOrder, ranked), ranked.size());
        return ranked;
    }

    public List<Map<String, Object>> rankFoods(
            long userId,
            LocalDate date,
            List<Map<String, Object>> candidates,
            List<Map<String, Object>> legacyOrder,
            List<String> preferredCategories,
            PersonalizationFeatureRequest request,
            int limit) {
        Set<Long> favorites = ids("favorite_foods", "food_id", userId);
        Map<Long, Integer> recent = recentFoods(userId, date);
        RemainingNutrition remaining = remainingNutrition(request);
        List<Scored> scored = new ArrayList<>();
        for (Map<String, Object> candidate : candidates) {
            long id = id(candidate);
            double calories = number(candidate.get("caloriesKcal"));
            double protein = number(candidate.get("proteinG"));
            double score = protein / Math.max(1, calories) * 100;
            if (favorites.contains(id)) score += 25;
            int categoryIndex = preferredCategories.indexOf(String.valueOf(candidate.get("category")));
            if (categoryIndex >= 0) score += Math.max(2, 12 - categoryIndex * 2);
            if (remaining.calories() != null) {
                double mealBudget = Math.min(700, Math.max(100, remaining.calories()));
                score += Math.max(0, 12 - Math.abs(calories - mealBudget) / 50);
            }
            if (remaining.protein() != null && remaining.protein() > 0) {
                score += Math.min(12, protein / remaining.protein() * 12);
            }
            score -= recent.getOrDefault(id, 0) * 7.0;
            scored.add(new Scored(candidate, score, tie(userId, date, id)));
        }
        scored.sort(
                Comparator.comparingDouble(Scored::score)
                        .reversed()
                        .thenComparingInt(Scored::tie)
                        .thenComparingLong(item -> id(item.value())));
        List<Map<String, Object>> ranked =
                scored.stream().limit(limit).map(Scored::value).toList();
        telemetry.recordCandidateRanking(
                "MEAL_PLAN", VERSION, overlap(legacyOrder, ranked), ranked.size());
        return ranked;
    }

    private Map<String, Object> exerciseOutput(
            Map<String, Object> candidate,
            Map<String, String> recoveryStates,
            Map<String, Object> capability) {
        Map<String, Object> output = new LinkedHashMap<>(candidate);
        output.put(
                "recoveryStatus",
                recoveryStates.getOrDefault(
                        String.valueOf(candidate.get("primaryMuscle")), "UNKNOWN"));
        if (capability != null) {
            output.put("recentRpe", capability.get("averageRpe"));
            output.put("completionRate", capability.get("setCompletionRate"));
            output.put("performanceTrend", capability.get("performanceTrend"));
            output.put("capabilitySessionCount", capability.get("sessionCount"));
        }
        output.put("rankingVersion", VERSION);
        return output;
    }

    private Map<Long, Map<String, Object>> capabilities(
            PersonalizationFeatureRequest request) {
        if (request == null) return Map.of();
        FeatureValue<?> feature = features.get(request, ExerciseCapabilityCalculator.KEY);
        if (!(feature.value() instanceof List<?> rows)) return Map.of();
        Map<Long, Map<String, Object>> result = new HashMap<>();
        for (Object item : rows) {
            if (item instanceof Map<?, ?> raw && raw.get("exerciseId") instanceof Number id) {
                Map<String, Object> value = new LinkedHashMap<>();
                raw.forEach((key, field) -> value.put(String.valueOf(key), field));
                result.put(id.longValue(), value);
            }
        }
        return result;
    }

    private double capabilityScore(Map<String, Object> capability) {
        if (capability == null) return 2;
        double score = 5;
        Double completion = nullableNumber(capability.get("setCompletionRate"));
        if (completion != null) score += completion >= 80 ? 8 : completion < 50 ? -6 : 2;
        Double rpe = nullableNumber(capability.get("averageRpe"));
        if (rpe != null) score += rpe <= 8 ? 3 : -3;
        score +=
                switch (String.valueOf(capability.get("performanceTrend"))) {
                    case "IMPROVING" -> 6;
                    case "DECLINING" -> -6;
                    case "STABLE" -> 3;
                    default -> 0;
                };
        return score;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Integer> hardSets(PersonalizationFeatureRequest request) {
        if (request == null) return Map.of();
        FeatureValue<?> feature = features.get(request, WorkoutLoadFeatureCalculator.KEY);
        if (!(feature.value() instanceof Map<?, ?> value)) return Map.of();
        Object raw = value.get("muscleGroups");
        if (!(raw instanceof List<?> rows)) return Map.of();
        Map<String, Integer> result = new HashMap<>();
        for (Object item : rows) {
            if (item instanceof Map<?, ?> row) {
                Object hardSetValue = row.get("hardSets");
                result.put(
                        String.valueOf(row.get("muscle")),
                        hardSetValue instanceof Number number ? number.intValue() : 0);
            }
        }
        return result;
    }

    private RemainingNutrition remainingNutrition(PersonalizationFeatureRequest request) {
        if (request == null) return new RemainingNutrition(null, null);
        FeatureValue<?> feature = features.get(request, NutritionAdherenceCalculator.KEY);
        if (!(feature.value() instanceof Map<?, ?> value)) {
            return new RemainingNutrition(null, null);
        }
        return new RemainingNutrition(
                nullableNumber(value.get("remainingTodayCalories")),
                nullableNumber(value.get("remainingTodayProteinG")));
    }

    private Set<Long> ids(String table, String column, long userId) {
        return new HashSet<>(
                jdbc.queryForList(
                        "select " + column + " from " + table + " where user_id = ?",
                        Long.class,
                        userId));
    }

    private Map<Long, Integer> recentExercises(long userId, LocalDate date) {
        return countMap(
                """
                select el.exercise_id id, count(*) uses
                from workout_exercise_logs el
                join workout_logs wl on wl.id = el.workout_log_id
                join workout_schedules ws on ws.id = wl.workout_schedule_id
                where wl.user_id = ? and ws.scheduled_date between ? and ?
                group by el.exercise_id
                """,
                userId,
                date.minusDays(13),
                date);
    }

    private Map<Long, Integer> recentFoods(long userId, LocalDate date) {
        return countMap(
                """
                select me.food_id id, count(*) uses
                from meal_entries me
                join meals m on m.id = me.meal_id
                join meal_plans mp on mp.id = m.meal_plan_id
                where mp.user_id = ? and mp.plan_date between ? and ?
                group by me.food_id
                """,
                userId,
                date.minusDays(13),
                date);
    }

    private Map<Long, Integer> countMap(String sql, Object... args) {
        Map<Long, Integer> result = new HashMap<>();
        for (Map<String, Object> row : jdbc.queryForList(sql, args)) {
            result.put(
                    ((Number) row.get("id")).longValue(),
                    ((Number) row.get("uses")).intValue());
        }
        return result;
    }

    private String fitnessGoal(long userId) {
        List<String> rows =
                jdbc.queryForList(
                        "select fitness_goal from health_profiles where user_id = ?",
                        String.class,
                        userId);
        return rows.isEmpty() || rows.getFirst() == null ? "" : rows.getFirst();
    }

    private double recoveryScore(String status) {
        return switch (status) {
            case "READY" -> 15;
            case "PARTIAL" -> 5;
            case "RECOVERING" -> -30;
            case "AVOID" -> -1000;
            default -> 0;
        };
    }

    private double goalScore(String goal, Map<String, Object> candidate) {
        String equipment = String.valueOf(candidate.get("equipment"));
        boolean experienced = candidate.get("lastWeightKg") != null;
        return switch (goal) {
            case "BUILD_MUSCLE", "GAIN_WEIGHT" -> experienced ? 8 : 3;
            case "LOSE_WEIGHT" -> equipment.contains("BODYWEIGHT") ? 7 : 2;
            default -> 4;
        };
    }

    private double overlap(List<Map<String, Object>> legacy, List<Map<String, Object>> ranked) {
        if (ranked.isEmpty()) return 1;
        Set<Long> legacyIds = new HashSet<>();
        legacy.stream().limit(ranked.size()).forEach(item -> legacyIds.add(id(item)));
        long common = ranked.stream().mapToLong(CandidateRankingService::id).filter(legacyIds::contains).count();
        return (double) common / ranked.size();
    }

    private static int tie(long userId, LocalDate date, long candidateId) {
        return Objects.hash(userId, date, candidateId);
    }

    private static long id(Map<String, Object> value) {
        return ((Number) value.get("id")).longValue();
    }

    private static double number(Object value) {
        if (value == null) return 0;
        if (value instanceof Number number) return number.doubleValue();
        return new BigDecimal(String.valueOf(value)).doubleValue();
    }

    private static Double nullableNumber(Object value) {
        return value == null ? null : number(value);
    }

    private record Scored(Map<String, Object> value, double score, int tie) {}

    private record RemainingNutrition(Double calories, Double protein) {}
}
