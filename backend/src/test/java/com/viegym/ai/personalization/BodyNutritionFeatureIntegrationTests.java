package com.viegym.ai.personalization;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.viegym.ai.application.AiContextBuilder;
import com.viegym.ai.application.CandidateRankingService;
import com.viegym.ai.application.SafetyConstraintEngine;
import com.viegym.common.error.ApiException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
@SpringBootTest
class BodyNutritionFeatureIntegrationTests {
    private static final LocalDate AS_OF = LocalDate.parse("2026-12-23");

    @Container
    static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>("postgres:16.14-bookworm")
                    .withDatabaseName("viegym_features")
                    .withUsername("viegym_features")
                    .withPassword("test_password");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("SPRING_DATASOURCE_URL", POSTGRES::getJdbcUrl);
        registry.add("SPRING_DATASOURCE_USERNAME", POSTGRES::getUsername);
        registry.add("SPRING_DATASOURCE_PASSWORD", POSTGRES::getPassword);
        registry.add("ai.features.readiness-enabled", () -> true);
        registry.add("ai.features.workout-ranking-v2-enabled", () -> true);
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired WeightTrendCalculator weightTrend;
    @Autowired NutritionAdherenceCalculator nutritionAdherence;
    @Autowired WorkoutLoadFeatureCalculator workoutLoad;
    @Autowired ExerciseCapabilityCalculator exerciseCapability;
    @Autowired RecoveryEstimator recoveryEstimator;
    @Autowired SafetyConstraintEngine safetyConstraints;
    @Autowired AiContextBuilder contextBuilder;
    @Autowired CandidateRankingService candidateRanking;

    @BeforeEach
    void clean() {
        jdbc.update("delete from workout_session_feedback");
        jdbc.update("delete from workout_set_logs");
        jdbc.update("delete from workout_exercise_logs");
        jdbc.update("delete from workout_logs");
        jdbc.update("delete from workout_sessions");
        jdbc.update("delete from workout_schedule_exercises");
        jdbc.update("delete from workout_schedules");
        jdbc.update("delete from meal_entries");
        jdbc.update("delete from meals");
        jdbc.update("delete from meal_plans");
        jdbc.update("delete from weight_logs");
        jdbc.update("delete from nutrition_targets");
        jdbc.update("delete from health_profiles");
        jdbc.update("delete from user_preferences");
        jdbc.update("delete from user_profiles");
        jdbc.update("delete from exercise_muscle_groups");
        jdbc.update("delete from exercise_equipment");
        jdbc.update("delete from exercises");
        jdbc.update("delete from users");
    }

    @Test
    void weightTrendHandlesZeroOneFiveFourteenAndTwentyEightUniqueDays() {
        long userId = user("weight-features@example.com");
        PersonalizationFeatureRequest request = request(userId);

        assertThat(weightTrend.calculate(request).confidence())
                .isEqualTo(FeatureConfidence.INSUFFICIENT);

        upsertWeight(userId, AS_OF, "70.00");
        FeatureValue<Map<String, Object>> one = weightTrend.calculate(request);
        assertThat(one.sampleSize()).isOne();
        assertThat(one.confidence()).isEqualTo(FeatureConfidence.LOW);
        assertThat(one.value().get("weeklyRateKg")).isNull();

        upsertWeight(userId, AS_OF, "69.90");
        assertThat(weightTrend.calculate(request).sampleSize()).isOne();

        for (int daysAgo = 1; daysAgo < 5; daysAgo++) {
            upsertWeight(
                    userId,
                    AS_OF.minusDays(daysAgo),
                    BigDecimal.valueOf(69.9 + daysAgo * 0.1).toPlainString());
        }
        FeatureValue<Map<String, Object>> five = weightTrend.calculate(request);
        assertThat(five.sampleSize()).isEqualTo(5);
        assertThat(five.confidence()).isEqualTo(FeatureConfidence.MEDIUM);

        for (int daysAgo = 5; daysAgo < 14; daysAgo++) {
            upsertWeight(
                    userId,
                    AS_OF.minusDays(daysAgo),
                    BigDecimal.valueOf(69.9 + daysAgo * 0.1).toPlainString());
        }
        FeatureValue<Map<String, Object>> fourteen = weightTrend.calculate(request);
        assertThat(fourteen.sampleSize()).isEqualTo(14);
        assertThat(fourteen.confidence()).isEqualTo(FeatureConfidence.HIGH);

        for (int daysAgo = 14; daysAgo < 28; daysAgo++) {
            upsertWeight(
                    userId,
                    AS_OF.minusDays(daysAgo),
                    BigDecimal.valueOf(69.9 + daysAgo * 0.1).toPlainString());
        }
        FeatureValue<Map<String, Object>> twentyEight = weightTrend.calculate(request);
        assertThat(twentyEight.sampleSize()).isEqualTo(28);
        assertThat(twentyEight.value().get("trendDirection")).isEqualTo("DOWN");
        assertThat(twentyEight.value().get("change28dKg"))
                .isEqualTo(new BigDecimal("-2.70"));
    }

    @Test
    void weightTrendExcludesImplausiblePoint() {
        long userId = user("weight-outlier@example.com");
        upsertWeight(userId, AS_OF.minusDays(1), "70.00");
        upsertWeight(userId, AS_OF, "150.00");

        FeatureValue<Map<String, Object>> feature = weightTrend.calculate(request(userId));

        assertThat(feature.sampleSize()).isOne();
        assertThat(feature.value().get("currentWeightKg")).isEqualTo(new BigDecimal("70.00"));
        assertThat(feature.evidence()).extracting(PersonalizationEvidence::code)
                .contains("WEIGHT_OUTLIER_EXCLUDED");
    }

    @Test
    void nutritionAveragesOnlyLoggedDaysAndReportsMissingMeals() {
        long userId = user("nutrition-features@example.com");
        long healthId = healthProfile(userId);
        jdbc.update(
                """
                insert into nutrition_targets (
                    user_id, health_profile_id, calories_kcal, protein_g, carbs_g, fat_g,
                    calculation_version, effective_from, updated_at
                ) values (?, ?, 2000, 100, 250, 60, 'test-v1', now(), now())
                """,
                userId,
                healthId);
        long foodId = jdbc.queryForObject("select min(id) from foods", Long.class);
        for (int daysAgo = 0; daysAgo < 5; daysAgo++) {
            addLoggedDay(userId, foodId, AS_OF.minusDays(daysAgo));
        }

        FeatureValue<Map<String, Object>> feature =
                nutritionAdherence.calculate(request(userId));

        assertThat(feature.sampleSize()).isEqualTo(5);
        assertThat(feature.confidence()).isEqualTo(FeatureConfidence.MEDIUM);
        assertThat(feature.value().get("loggedDayCount7d")).isEqualTo(5);
        assertThat(feature.value().get("loggedDayCount28d")).isEqualTo(5);
        assertThat(feature.value().get("calorieAdherence7dPct"))
                .isEqualTo(new BigDecimal("90.0"));
        assertThat(feature.value().get("calorieAdherence28dPct"))
                .isEqualTo(new BigDecimal("90.0"));
        assertThat(feature.value().get("remainingTodayCalories"))
                .isEqualTo(new BigDecimal("200.00"));
        java.util.List<String> missingMeals =
                ((java.util.List<?>) feature.value().get("missingMealTypesToday"))
                        .stream().map(String::valueOf).toList();
        assertThat(missingMeals)
                .contains("LUNCH", "DINNER", "SNACK")
                .doesNotContain("BREAKFAST");
        assertThat(feature.evidence()).extracting(PersonalizationEvidence::code)
                .contains("MEAL_LOG_PARTIAL");
    }

    @Test
    void workoutLoadUsesScheduledDateAndDoesNotInventBodyweightVolumeOrRpe() {
        long userId = user("workout-load@example.com");
        long exerciseId = exercise("Bodyweight Squat", "QUADRICEPS");
        long scheduleId = schedule(userId, AS_OF.minusDays(10), "COMPLETED");
        long sessionId =
                jdbc.queryForObject(
                        """
                        insert into workout_sessions (
                            user_id, workout_schedule_id, status, started_at, finished_at
                        ) values (?, ?, 'COMPLETED', now() - interval '30 minutes', now())
                        returning id
                        """,
                        Long.class,
                        userId,
                        scheduleId);
        long logId =
                jdbc.queryForObject(
                        """
                        insert into workout_logs (
                            user_id, workout_session_id, workout_schedule_id, title_snapshot,
                            started_at, completed_at, duration_seconds, total_volume_kg
                        ) values (?, ?, ?, 'Manual bodyweight', now() - interval '30 minutes',
                                  now(), 1800, 0) returning id
                        """,
                        Long.class,
                        userId,
                        sessionId,
                        scheduleId);
        long exerciseLogId =
                jdbc.queryForObject(
                        """
                        insert into workout_exercise_logs (
                            workout_log_id, exercise_id, exercise_name_snapshot, sort_order,
                            exercise_volume_kg, completed
                        ) values (?, ?, 'Bodyweight Squat', 1, 0, true) returning id
                        """,
                        Long.class,
                        logId,
                        exerciseId);
        jdbc.update(
                """
                insert into workout_set_logs (
                    workout_exercise_log_id, set_number, reps, weight_kg, rpe, completed
                ) values (?, 1, 10, 0, null, true), (?, 2, 10, 0, 9, false)
                """,
                exerciseLogId,
                exerciseLogId);
        schedule(userId, AS_OF.minusDays(5), "MISSED");
        schedule(userId, AS_OF.minusDays(4), "CANCELLED");

        FeatureValue<Map<String, Object>> feature = workoutLoad.calculate(request(userId));

        assertThat(feature.sampleSize()).isOne();
        assertThat(feature.value().get("plannedSessions28d")).isEqualTo(2);
        assertThat(feature.value().get("completedSessions28d")).isEqualTo(1);
        assertThat(feature.value().get("completionRate28d"))
                .isEqualTo(new BigDecimal("50.0"));
        assertThat(feature.value().get("volume28dKg")).isEqualTo(new BigDecimal("0.00"));
        assertThat(feature.value().get("completedSets28d")).isEqualTo(1);
        assertThat(feature.value().get("hardSets28d")).isEqualTo(0);
        assertThat(feature.value().get("averageSetRpe")).isNull();
        assertThat(feature.value().get("averageSessionRpe")).isNull();
        assertThat(feature.value().get("acuteLoad7d")).isNull();
        assertThat(feature.evidence()).extracting(PersonalizationEvidence::code)
                .contains("RPE_INSUFFICIENT_DATA");
        java.util.List<?> muscles = (java.util.List<?>) feature.value().get("muscleGroups");
        assertThat(muscles).hasSize(1);
        assertThat(((Map<?, ?>) muscles.getFirst()).get("completedSets")).isEqualTo(1);

        FeatureValue<java.util.List<Map<String, Object>>> capabilities =
                exerciseCapability.calculate(request(userId));
        assertThat(capabilities.sampleSize()).isOne();
        Map<String, Object> capability = capabilities.value().getFirst();
        assertThat(capability.get("lastPerformed")).isEqualTo(AS_OF.minusDays(10).toString());
        assertThat(capability.get("workingWeightKg")).isNull();
        assertThat(capability.get("setCompletionRate"))
                .isEqualTo(new BigDecimal("50.0"));
        assertThat(capability.get("averageRpe")).isNull();
        assertThat(capability.get("performanceTrend")).isEqualTo("UNKNOWN");
    }

    @Test
    void recoveryIsUnknownWithoutReadinessAndDeclaredInjuryStillApplies() {
        long userId = user("recovery-unknown@example.com");

        FeatureValue<java.util.List<Map<String, Object>>> recovery =
                recoveryEstimator.calculate(request(userId));
        Map<String, Object> quadriceps = muscle(recovery.value(), "QUADRICEPS");
        assertThat(quadriceps.get("status")).isEqualTo("UNKNOWN");
        assertThat(recovery.evidence()).extracting(PersonalizationEvidence::code)
                .contains("READINESS_INSUFFICIENT_DATA");

        SafetyConstraintEngine.SafetyDecision safety =
                safetyConstraints.evaluate(userId, AS_OF, java.util.List.of("KNEE"));
        assertThat(safety.blocked()).isFalse();
        assertThat(safety.excludedNameFragments()).contains("lunge");
        assertThat(safety.reasonCodes())
                .contains("DECLARED_INJURY_CONSTRAINT", "READINESS_UNKNOWN");
    }

    @Test
    void currentPainAreaExcludesRelatedMusclesAndHighPainBlocksWorkoutGeneration() {
        long userId = user("recovery-pain@example.com");
        long kneeExercise = exercise("Controlled Knee Extension", "QUADRICEPS");
        long safeExercise = exercise("Safe Shoulder Raise", "SHOULDERS");
        readiness(userId, 4, 5, "[\"KNEE\"]");

        SafetyConstraintEngine.SafetyDecision areaSafety =
                safetyConstraints.evaluate(userId, AS_OF, java.util.List.of());
        assertThat(areaSafety.blocked()).isFalse();
        assertThat(areaSafety.excludedMuscles())
                .contains("QUADRICEPS", "HAMSTRINGS", "CALVES");
        assertThat(muscle(recoveryEstimator.calculate(request(userId)).value(), "QUADRICEPS")
                        .get("status"))
                .isEqualTo("AVOID");
        AiContextBuilder.ContextBundle painFiltered =
                contextBuilder.build(
                        userId,
                        "WORKOUT_PLAN",
                        AiContextBuilder.CandidateQuery.defaults(AS_OF),
                        true);
        java.util.List<Long> candidateIds =
                ((java.util.List<?>) painFiltered.candidates().get("exercises"))
                        .stream()
                                .map(item -> ((Number) ((Map<?, ?>) item).get("id")).longValue())
                                .toList();
        assertThat(candidateIds).contains(safeExercise).doesNotContain(kneeExercise);

        readiness(userId, 7, 5, "[\"SHOULDER\"]");
        SafetyConstraintEngine.SafetyDecision blocked =
                safetyConstraints.evaluate(userId, AS_OF, java.util.List.of());
        assertThat(blocked.blocked()).isTrue();
        assertThat(blocked.reasonCodes()).contains("HIGH_PAIN_BLOCKS_WORKOUT");
        assertThatThrownBy(
                        () ->
                                contextBuilder.build(
                                        userId,
                                        "WORKOUT_PLAN",
                                        AiContextBuilder.CandidateQuery.defaults(AS_OF),
                                        true))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("7/10");
    }

    @Test
    void candidateRankingV2IsDeterministicAndHonorsExplicitFavorites() {
        long userId = user("ranking-v2@example.com");
        healthProfile(userId);
        long favoriteExercise = exercise("Favorite Row", "LATS");
        long otherExercise = exercise("Other Row", "LATS");
        jdbc.update(
                "insert into favorite_exercises (user_id, exercise_id) values (?, ?)",
                userId,
                favoriteExercise);
        java.util.List<Map<String, Object>> exerciseCandidates =
                java.util.List.of(
                        exerciseCandidate(otherExercise, "Other Row", "LATS"),
                        exerciseCandidate(favoriteExercise, "Favorite Row", "LATS"));
        java.util.List<Map<String, Object>> recovery =
                java.util.List.of(Map.of("muscle", "LATS", "status", "READY"));

        java.util.List<Map<String, Object>> first =
                candidateRanking.rankExercises(
                        userId,
                        AS_OF,
                        exerciseCandidates,
                        exerciseCandidates,
                        recovery,
                        request(userId),
                        2);
        java.util.List<Map<String, Object>> second =
                candidateRanking.rankExercises(
                        userId,
                        AS_OF,
                        exerciseCandidates,
                        exerciseCandidates,
                        recovery,
                        request(userId),
                        2);

        assertThat(first).isEqualTo(second);
        assertThat(((Number) first.getFirst().get("id")).longValue())
                .isEqualTo(favoriteExercise);
        assertThat(first.getFirst())
                .containsEntry("recoveryStatus", "READY")
                .containsEntry("rankingVersion", CandidateRankingService.VERSION)
                .doesNotContainKey("score");

        java.util.List<Map<String, Object>> foodRows =
                jdbc.queryForList(
                        """
                        select id, name, category, serving_unit "servingUnit",
                               calories_per_serving "caloriesKcal",
                               protein_g_per_serving "proteinG",
                               carbs_g_per_serving "carbsG",
                               fat_g_per_serving "fatG"
                        from foods order by id limit 2
                        """);
        foodRows.forEach(
                row -> {
                    row.put("caloriesKcal", new BigDecimal("200"));
                    row.put("proteinG", new BigDecimal("20"));
                    row.put("carbsG", new BigDecimal("20"));
                    row.put("fatG", new BigDecimal("5"));
                });
        long repeatedFood = ((Number) foodRows.getFirst().get("id")).longValue();
        long freshFood = ((Number) foodRows.get(1).get("id")).longValue();
        addLoggedDay(userId, repeatedFood, AS_OF);
        java.util.List<Map<String, Object>> repetitionRanked =
                candidateRanking.rankFoods(
                        userId,
                        AS_OF,
                        foodRows,
                        foodRows,
                        java.util.List.of(),
                        request(userId),
                        2);
        assertThat(((Number) repetitionRanked.getFirst().get("id")).longValue())
                .isEqualTo(freshFood);

        jdbc.update(
                "insert into favorite_foods (user_id, food_id) values (?, ?)",
                userId,
                repeatedFood);
        java.util.List<Map<String, Object>> rankedFoods =
                candidateRanking.rankFoods(
                        userId,
                        AS_OF,
                        foodRows,
                        foodRows,
                        java.util.List.of(),
                        request(userId),
                        2);
        assertThat(((Number) rankedFoods.getFirst().get("id")).longValue())
                .isEqualTo(repeatedFood);
        assertThat(rankedFoods.getFirst()).doesNotContainKey("score");

        jdbc.update(
                """
                insert into user_preferences (
                    user_id, disliked_foods, allergies, dietary_constraints,
                    meal_preferences, training_preferences
                ) values (?, jsonb_build_array(?::text), '[]', '[]', '{}', '{}')
                """,
                userId,
                foodRows.getFirst().get("name"));
        AiContextBuilder.ContextBundle filteredFoods =
                contextBuilder.build(
                        userId,
                        "MEAL_PLAN",
                        new AiContextBuilder.CandidateQuery(
                                AS_OF,
                                java.util.Set.of(),
                                null,
                                java.util.Set.of(),
                                java.util.List.of(),
                                0,
                                20,
                                true),
                        true);
        java.util.List<Long> filteredFoodIds =
                ((java.util.List<?>) filteredFoods.candidates().get("foods"))
                        .stream()
                                .map(item -> ((Number) ((Map<?, ?>) item).get("id")).longValue())
                                .toList();
        assertThat(filteredFoodIds).doesNotContain(repeatedFood);
    }

    private long user(String email) {
        long userId =
                jdbc.queryForObject(
                        """
                        insert into users (
                            email, password_hash, auth_provider, role, status, email_verified_at
                        ) values (?, 'hash', 'LOCAL', 'USER', 'ACTIVE', now()) returning id
                        """,
                        Long.class,
                        email);
        jdbc.update(
                "insert into user_profiles (user_id, display_name, timezone) values (?, 'Feature User', 'Asia/Ho_Chi_Minh')",
                userId);
        return userId;
    }

    private long healthProfile(long userId) {
        return jdbc.queryForObject(
                """
                insert into health_profiles (
                    user_id, date_of_birth, gender, calculation_sex, height_cm,
                    current_weight_kg, activity_level, fitness_goal, training_experience,
                    bmi, bmr_kcal, tdee_kcal, calculation_version, calculated_at,
                    target_weight_kg, workout_days_per_week, session_duration_minutes,
                    roadmap_weeks
                ) values (?, '1995-01-01', 'MALE', 'MALE', 175, 70, 'MODERATE',
                          'MAINTAIN_WEIGHT', 'INTERMEDIATE', 22.86, 1700, 2400,
                          'test-v1', now(), 70, 4, 60, 8) returning id
                """,
                Long.class,
                userId);
    }

    private long exercise(String name, String muscleCode) {
        long exerciseId =
                jdbc.queryForObject(
                        """
                        insert into exercises (
                            name, search_name, slug, difficulty, description, visibility
                        ) values (?, lower(?), ?, 'BEGINNER', 'Feature exercise', 'PUBLIC')
                        returning id
                        """,
                        Long.class,
                        name,
                        name,
                        name.toLowerCase().replace(' ', '-'));
        long muscleId =
                jdbc.queryForObject(
                        "select id from muscle_groups where code = ?", Long.class, muscleCode);
        jdbc.update(
                "insert into exercise_muscle_groups (exercise_id, muscle_group_id, role) values (?, ?, 'PRIMARY')",
                exerciseId,
                muscleId);
        return exerciseId;
    }

    private long schedule(long userId, LocalDate date, String status) {
        return jdbc.queryForObject(
                """
                insert into workout_schedules (user_id, scheduled_date, title, status)
                values (?, ?, 'Feature schedule', ?) returning id
                """,
                Long.class,
                userId,
                date,
                status);
    }

    private void upsertWeight(long userId, LocalDate date, String weight) {
        jdbc.update(
                """
                insert into weight_logs (user_id, logged_date, weight_kg)
                values (?, ?, ?::numeric)
                on conflict (user_id, logged_date)
                do update set weight_kg = excluded.weight_kg, updated_at = now()
                """,
                userId,
                date,
                weight);
    }

    private void addLoggedDay(long userId, long foodId, LocalDate date) {
        long planId =
                jdbc.queryForObject(
                        "insert into meal_plans (user_id, plan_date, nutrition_target_snapshot) values (?, ?, '{}'::jsonb) returning id",
                        Long.class,
                        userId,
                        date);
        long mealId =
                jdbc.queryForObject(
                        "insert into meals (meal_plan_id, meal_type, name) values (?, 'BREAKFAST', 'Logged meal') returning id",
                        Long.class,
                        planId);
        jdbc.update(
                """
                insert into meal_entries (
                    meal_id, food_id, serving_multiplier, food_name_snapshot,
                    serving_amount_snapshot, serving_unit_snapshot, calories_snapshot,
                    protein_g_snapshot, carbs_g_snapshot, fat_g_snapshot, estimated_snapshot
                ) values (?, ?, 1, 'Feature meal', 1, 'phần', 1800, 90, 200, 50, false)
                """,
                mealId,
                foodId);
    }

    private void readiness(long userId, int painLevel, int soreness, String painAreas) {
        jdbc.update(
                """
                insert into user_readiness_checkins (
                    user_id, checkin_date, energy_level, overall_soreness, pain_level, pain_areas
                ) values (?, ?, 3, ?, ?, ?::jsonb)
                on conflict (user_id, checkin_date) do update set
                    overall_soreness = excluded.overall_soreness,
                    pain_level = excluded.pain_level,
                    pain_areas = excluded.pain_areas,
                    updated_at = now()
                """,
                userId,
                AS_OF,
                soreness,
                painLevel,
                painAreas);
    }

    private Map<String, Object> muscle(
            java.util.List<Map<String, Object>> recovery, String muscle) {
        return recovery.stream()
                .filter(item -> muscle.equals(item.get("muscle")))
                .findFirst()
                .orElseThrow();
    }

    private Map<String, Object> exerciseCandidate(long id, String name, String muscle) {
        Map<String, Object> candidate = new java.util.LinkedHashMap<>();
        candidate.put("id", id);
        candidate.put("name", name);
        candidate.put("difficulty", "BEGINNER");
        candidate.put("primaryMuscle", muscle);
        candidate.put("equipment", "BODYWEIGHT");
        return candidate;
    }

    private PersonalizationFeatureRequest request(long userId) {
        return new PersonalizationFeatureRequest(
                userId, "DAILY_RECOMMENDATION", AS_OF, ZoneId.of("Asia/Ho_Chi_Minh"));
    }
}
