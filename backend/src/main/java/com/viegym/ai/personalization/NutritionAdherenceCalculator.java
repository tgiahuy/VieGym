package com.viegym.ai.personalization;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class NutritionAdherenceCalculator implements FeatureCalculator<Map<String, Object>> {
    public static final String KEY = "nutritionAdherence";
    private static final String VERSION = "nutrition-adherence-v1";
    private static final Set<String> MEAL_TYPES =
            Set.of("BREAKFAST", "LUNCH", "DINNER", "SNACK");
    private static final FeatureProvenance PROVENANCE =
            new FeatureProvenance(
                    "meal_entries+nutrition_targets",
                    List.of(
                            "plan_date",
                            "calories_snapshot",
                            "protein_g_snapshot",
                            "meal_type",
                            "calories_kcal",
                            "protein_g"));

    private final JdbcTemplate jdbc;

    public NutritionAdherenceCalculator(JdbcTemplate jdbc) {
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
        List<Target> targets =
                jdbc.query(
                        """
                        select calories_kcal, protein_g, updated_at
                        from nutrition_targets where user_id = ?
                        """,
                        (rs, rowNum) ->
                                new Target(
                                        rs.getBigDecimal("calories_kcal"),
                                        rs.getBigDecimal("protein_g"),
                                        rs.getObject("updated_at", OffsetDateTime.class)),
                        request.userId());
        if (targets.isEmpty()) {
            return FeatureValue.insufficient(
                    KEY, VERSION, PROVENANCE, "NUTRITION_TARGET_INSUFFICIENT_DATA");
        }
        Target target = targets.getFirst();
        List<LoggedDay> days =
                jdbc.query(
                        """
                        select p.plan_date,
                               sum(e.calories_snapshot) calories,
                               sum(e.protein_g_snapshot) protein,
                               array_agg(distinct m.meal_type order by m.meal_type) meal_types,
                               max(e.updated_at) observed_at
                        from meal_plans p
                        join meals m on m.meal_plan_id = p.id
                        join meal_entries e on e.meal_id = m.id
                        where p.user_id = ? and p.plan_date between ? and ?
                        group by p.plan_date order by p.plan_date
                        """,
                        this::mapDay,
                        request.userId(),
                        request.asOfDate().minusDays(27),
                        request.asOfDate());

        List<LoggedDay> days7 =
                days.stream()
                        .filter(day -> !day.date().isBefore(request.asOfDate().minusDays(6)))
                        .toList();
        LoggedDay today =
                days.stream()
                        .filter(day -> day.date().equals(request.asOfDate()))
                        .findFirst()
                        .orElse(null);
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("calorieAdherence7dPct", adherence(days7, target.calories(), true));
        value.put("calorieAdherence28dPct", adherence(days, target.calories(), true));
        value.put("proteinAdherence7dPct", adherence(days7, target.protein(), false));
        value.put("proteinAdherence28dPct", adherence(days, target.protein(), false));
        value.put("loggedDayCount7d", days7.size());
        value.put("loggedDayCount28d", days.size());
        value.put(
                "remainingTodayCalories",
                target.calories().subtract(today == null ? BigDecimal.ZERO : today.calories()));
        value.put(
                "remainingTodayProteinG",
                target.protein().subtract(today == null ? BigDecimal.ZERO : today.protein()));
        Set<String> missingMeals = new LinkedHashSet<>(MEAL_TYPES);
        if (today != null) missingMeals.removeAll(today.mealTypes());
        value.put("missingMealTypesToday", List.copyOf(missingMeals));

        List<PersonalizationEvidence> evidence = new ArrayList<>();
        if (days.size() < 28) {
            evidence.add(
                    new PersonalizationEvidence(
                            "MEAL_LOG_PARTIAL", Map.of("loggedDays28d", days.size())));
        }
        BigDecimal protein7d = adherence(days7, target.protein(), false);
        if (protein7d != null && protein7d.compareTo(new BigDecimal("90")) < 0) {
            evidence.add(PersonalizationEvidence.of("PROTEIN_BELOW_TARGET_7D"));
        }
        long targetAgeDays =
                Math.max(
                        0,
                        java.time.temporal.ChronoUnit.DAYS.between(
                                target.updatedAt()
                                        .atZoneSameInstant(request.timezone())
                                        .toLocalDate(),
                                request.asOfDate()));
        if (targetAgeDays > 30) {
            evidence.add(PersonalizationEvidence.of("CALORIE_TARGET_STALE"));
        }
        FeatureConfidence confidence =
                days.size() >= 14
                        ? FeatureConfidence.HIGH
                        : days.size() >= 5
                                ? FeatureConfidence.MEDIUM
                                : FeatureConfidence.LOW;
        OffsetDateTime observedAt =
                days.isEmpty() ? target.updatedAt() : days.getLast().observedAt();
        return new FeatureValue<>(
                KEY,
                value,
                days.size(),
                VERSION,
                new FeatureFreshness(
                        targetAgeDays <= 30
                                ? FeatureFreshness.State.FRESH
                                : FeatureFreshness.State.STALE,
                        observedAt,
                        targetAgeDays),
                confidence,
                PROVENANCE,
                evidence);
    }

    private LoggedDay mapDay(ResultSet rs, int rowNum) throws SQLException {
        Array rawTypes = rs.getArray("meal_types");
        String[] types = rawTypes == null ? new String[0] : (String[]) rawTypes.getArray();
        return new LoggedDay(
                rs.getObject("plan_date", LocalDate.class),
                rs.getBigDecimal("calories"),
                rs.getBigDecimal("protein"),
                Set.copyOf(Arrays.asList(types)),
                rs.getObject("observed_at", OffsetDateTime.class));
    }

    private BigDecimal adherence(List<LoggedDay> days, BigDecimal target, boolean calories) {
        if (days.isEmpty() || target.signum() == 0) return null;
        BigDecimal total =
                days.stream()
                        .map(day -> calories ? day.calories() : day.protein())
                        .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal average = total.divide(BigDecimal.valueOf(days.size()), 4, RoundingMode.HALF_UP);
        return average
                .multiply(BigDecimal.valueOf(100))
                .divide(target, 1, RoundingMode.HALF_UP);
    }

    private record Target(BigDecimal calories, BigDecimal protein, OffsetDateTime updatedAt) {}

    private record LoggedDay(
            LocalDate date,
            BigDecimal calories,
            BigDecimal protein,
            Set<String> mealTypes,
            OffsetDateTime observedAt) {}
}
