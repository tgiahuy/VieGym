package com.viegym.ai.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.viegym.ai.api.AiDtos;
import com.viegym.ai.infrastructure.AiProviderClient;
import com.viegym.ai.infrastructure.AiProviderClient.ProviderRequest;
import com.viegym.ai.infrastructure.AiProviderClient.ProviderResponse;
import com.viegym.common.error.ApiErrorCode;
import com.viegym.common.error.ApiException;
import com.viegym.observability.CorrelationId;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * AI workout and meal plan generation.
 *
 * <p>The backend builds a filtered shortlist, Gemini picks and orders items from it, and the
 * backend validates and clamps the result. Calories are always recomputed from the food catalog.
 * When the provider is unavailable or its output is unusable, a deterministic heuristic planner
 * produces the plan instead ({@code generatedBy = "heuristic"}). Plans are stored as pending
 * recommendations, so the existing apply/dismiss endpoints act on them.
 */
@Service
public class AiPlanService {
    static final String WORKOUT_PURPOSE = "WORKOUT_PLAN";
    static final String MEAL_PURPOSE = "MEAL_PLAN";
    static final String WORKOUT_ACTION = "CREATE_WORKOUT_SCHEDULE_PROPOSAL";
    static final String HEURISTIC = "heuristic";
    private static final int MAX_DAYS_AHEAD = 14;

    private static final List<String> MEAL_ORDER = List.of("BREAKFAST", "LUNCH", "DINNER", "SNACK");
    private static final Map<String, Double> MEAL_SHARE =
            Map.of("BREAKFAST", 0.25, "LUNCH", 0.35, "DINNER", 0.30, "SNACK", 0.10);
    private static final Map<String, String> MEAL_LABEL =
            Map.of(
                    "BREAKFAST", "bữa sáng",
                    "LUNCH", "bữa trưa",
                    "DINNER", "bữa tối",
                    "SNACK", "bữa phụ");
    private static final List<String> MAIN_MEAL_CATEGORIES =
            List.of("COM", "DAM", "CANH_RAU", "MON_NUOC", "TINH_BOT");
    private static final Map<String, List<String>> MEAL_CATEGORIES =
            Map.of(
                    "BREAKFAST",
                    List.of("MON_NUOC", "BANH", "TINH_BOT", "DAM", "DO_UONG", "TRAI_CAY"),
                    "LUNCH",
                    MAIN_MEAL_CATEGORIES,
                    "DINNER",
                    MAIN_MEAL_CATEGORIES,
                    "SNACK",
                    List.of("DAM", "AN_VAT", "TRAI_CAY", "DO_UONG"));

    /** Heuristic meal = one food from each group, in order. */
    private static final Map<String, List<List<String>>> HEURISTIC_MEAL_GROUPS =
            Map.of(
                    "BREAKFAST",
                            List.of(
                                    List.of("MON_NUOC", "BANH", "TINH_BOT"),
                                    List.of("DO_UONG", "TRAI_CAY")),
                    "LUNCH",
                            List.of(
                                    List.of("COM", "MON_NUOC", "TINH_BOT"),
                                    List.of("DAM"),
                                    List.of("CANH_RAU")),
                    "DINNER",
                            List.of(
                                    List.of("COM", "MON_NUOC", "TINH_BOT"),
                                    List.of("DAM"),
                                    List.of("CANH_RAU")),
                    "SNACK", List.of(List.of("DAM", "AN_VAT", "DO_UONG", "TRAI_CAY")));

    private static final BigDecimal MIN_SERVING = new BigDecimal("0.25");
    private static final BigDecimal MAX_SERVING = new BigDecimal("2.5");

    private static final Set<String> INTENSITIES = Set.of("LIGHT", "MODERATE", "HARD");

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final AiContextBuilder contextBuilder;
    private final AiProviderClient provider;
    private final AiPromptConfigurationService promptConfiguration;
    private final TransactionTemplate transactions;
    private final AiTelemetry telemetry;
    private final AiFeatureFlags featureFlags;
    private final int planGenerationsPerDay;

    public AiPlanService(
            JdbcTemplate jdbc,
            ObjectMapper objectMapper,
            Clock clock,
            AiContextBuilder contextBuilder,
            AiProviderClient provider,
            AiPromptConfigurationService promptConfiguration,
            PlatformTransactionManager transactionManager,
            AiTelemetry telemetry,
            AiFeatureFlags featureFlags,
            @Value("${ai.generation.plans-per-day:10}") int planGenerationsPerDay) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.contextBuilder = contextBuilder;
        this.provider = provider;
        this.promptConfiguration = promptConfiguration;
        this.transactions = new TransactionTemplate(transactionManager);
        this.telemetry = telemetry;
        this.featureFlags = featureFlags;
        this.planGenerationsPerDay = Math.max(1, planGenerationsPerDay);
    }

    // ---------------------------------------------------------------------------------------
    // Workout
    // ---------------------------------------------------------------------------------------

    public AiDtos.WorkoutPlan generateWorkout(
            Long userId, AiDtos.GenerateWorkout request, String idempotencyKey) {
        validateIdempotencyKey(idempotencyKey);
        requireUser(userId);
        if (recentMedicalRiskInChat(userId)) {
            throw new ApiException(
                    ApiErrorCode.VALIDATION_ERROR,
                    "Không thể tạo lịch tập sau khi bạn báo đau ngực hoặc triệu chứng nguy hiểm. Hãy được nhân viên y tế đánh giá trước khi tập.");
        }
        AiDtos.GenerateWorkout input =
                request == null
                        ? new AiDtos.GenerateWorkout(null, null, null, null, null, null, null)
                        : request;
        LocalDate date = targetDate(userId, input.targetDate());
        int duration = input.durationMinutes() == null ? 45 : input.durationMinutes();
        if (duration < 15 || duration > 120)
            invalid("durationMinutes", "must be between 15 and 120");
        String intensity =
                input.intensity() == null
                        ? "MODERATE"
                        : input.intensity().trim().toUpperCase(Locale.ROOT);
        if (!INTENSITIES.contains(intensity))
            invalid("intensity", "must be LIGHT, MODERATE or HARD");
        Set<String> muscles = muscleCodes(input.targetMuscles());
        Set<Long> equipment =
                new LinkedHashSet<>(positiveIds(input.equipmentIds(), "equipmentIds"));
        equipment.addAll(equipmentIdsForCodes(input.equipmentCodes()));
        Set<Long> excluded = positiveIds(input.excludedExerciseIds(), "excludedExerciseIds");

        Map<String, Object> normalized = new LinkedHashMap<>();
        normalized.put("date", date.toString());
        normalized.put("muscles", muscles);
        normalized.put("equipment", equipment);
        normalized.put("excluded", excluded);
        normalized.put("duration", duration);
        normalized.put("intensity", intensity);
        Batch batch =
                beginBatch(userId, WORKOUT_PURPOSE, date, idempotencyKey, sha256(json(normalized)));
        if (!batch.created()) return workoutReplay(userId, batch);

        try {
            boolean personalized = consentEnabled(userId);
            boolean adaptiveWorkout =
                    personalized && featureFlags.isAdaptiveWorkoutPlanV2EnabledFor(userId);
            telemetry.recordRolloutDecision(
                    "ADAPTIVE_WORKOUT_PLAN_V2",
                    adaptiveWorkout,
                    featureFlags.getRolloutPercentage());
            WorkoutPolicy policy =
                    adaptiveWorkout
                            ? workoutPolicy(userId, date, duration, intensity)
                            : WorkoutPolicy.legacy(duration, intensity);
            telemetry.recordPersonalization(WORKOUT_PURPOSE, personalized);
            AiContextBuilder.ContextBundle bundle =
                    contextBuilder.build(
                            userId,
                            WORKOUT_PURPOSE,
                            new AiContextBuilder.CandidateQuery(
                                    date,
                                    muscles,
                                    equipment.isEmpty() ? null : equipment,
                                    excluded,
                                    List.of(),
                                    30,
                                    0,
                                    true),
                            personalized);
            List<Map<String, Object>> candidates = list(bundle.candidates().get("exercises"));
            if (candidates.isEmpty()) {
                throw new ApiException(
                        ApiErrorCode.VALIDATION_ERROR,
                        "Không có bài tập phù hợp với thiết bị và nhóm cơ đã chọn");
            }
            if (personalized) persistSnapshot(userId, WORKOUT_PURPOSE, bundle);
            int minExercises = clamp(policy.durationMinutes() / 10, 2, 8);
            int maxExercises =
                    Math.min(
                            clamp(policy.durationMinutes() / 8, 2, 10),
                            Math.max(2, policy.totalSetLimit() / 2));

            AiPromptConfigurationService.ResolvedPrompt prompt =
                    promptConfiguration.resolve(
                            "WORKOUT_ENGINE",
                            "workout-plan-v1",
                            "Create safe Vietnamese workout plans using only candidate exercise IDs.");
            String rendered =
                    prompt.content()
                            + "\n\nNHIỆM VỤ: Thiết kế một buổi tập cho ngày "
                            + date
                            + ". Thời lượng: "
                            + policy.durationMinutes()
                            + " phút. Cường độ: "
                            + policy.intensity()
                            + ". Nhóm cơ mục tiêu: "
                            + (muscles.isEmpty()
                                    ? "toàn thân/tuỳ chọn"
                                    : String.join(", ", muscles))
                            + ". Số bài: "
                            + minExercises
                            + "-"
                            + maxExercises
                            + ". Mỗi bài tối đa "
                            + policy.maxSetsPerExercise()
                            + " hiệp; tổng tối đa "
                            + policy.totalSetLimit()
                            + " hiệp; số lần lặp mỗi hiệp trong khoảng "
                            + policy.repsMin()
                            + "-"
                            + policy.repsMax()
                            + " lần. Chỉ đặt mức tạ khi candidate có lastWeightKg và "
                            + "capabilitySessionCount >= 3. "
                            + "Tránh nhóm cơ RECOVERING và không chọn nhóm cơ AVOID.";
            startRequest(userId, WORKOUT_PURPOSE, batch.correlationId(), prompt.version());
            Map<String, Object> providerContext =
                    adaptiveWorkout && bundle.shadowContext() != null
                            ? bundle.shadowContext()
                            : bundle.context();
            Map<String, Object> providerCandidates = new LinkedHashMap<>(bundle.candidates());
            if (adaptiveWorkout) {
                providerCandidates.put(
                        "workoutConstraints",
                        Map.of(
                                "maxSetsPerExercise",
                                policy.maxSetsPerExercise(),
                                "maxTotalSets",
                                policy.totalSetLimit(),
                                "repsMin",
                                policy.repsMin(),
                                "repsMax",
                                policy.repsMax(),
                                "durationMinutes",
                                policy.durationMinutes(),
                                "allowWeightSuggestion",
                                "capabilitySessionCount >= 3"));
            }

            WorkoutDraft draft = null;
            String failure = null;
            String generatedBy = HEURISTIC;
            String safety = personalized ? "NORMAL" : "CAUTION";
            try {
                ProviderResponse response =
                        provider.generate(
                                new ProviderRequest(
                                        batch.correlationId(),
                                        WORKOUT_PURPOSE,
                                        prompt.version(),
                                        rendered,
                                        providerContext,
                                        providerCandidates,
                                        List.of(),
                                        List.of()));
                if ("BLOCKED".equalsIgnoreCase(response.safetyLevel())) {
                    failure = "AI_OUTPUT_BLOCKED";
                } else {
                    draft =
                            validateWorkout(
                                    response.plan(),
                                    candidates,
                                    maxExercises,
                                    policy.maxSetsPerExercise(),
                                    policy.repsMin(),
                                    policy.repsMax(),
                                    adaptiveWorkout);
                    if (draft == null) {
                        failure = "AI_OUTPUT_INVALID";
                    } else {
                        generatedBy = providerName(response);
                        if ("CAUTION".equalsIgnoreCase(response.safetyLevel())) {
                            safety = "CAUTION";
                        }
                    }
                }
            } catch (ApiException exception) {
                failure = exception.code().name();
            }
            if (draft == null) {
                telemetry.recordFallback(WORKOUT_PURPOSE);
                draft =
                        heuristicWorkout(
                                candidates,
                                muscles,
                                policy.durationMinutes(),
                                policy.intensity(),
                                minExercises,
                                policy.maxSetsPerExercise(),
                                policy.repsMin(),
                                policy.repsMax(),
                                adaptiveWorkout);
            } else if (draft.exercises().size() < minExercises) {
                draft =
                        padWorkout(
                                draft,
                                candidates,
                                policy.intensity(),
                                minExercises,
                                policy.maxSetsPerExercise(),
                                policy.repsMin(),
                                policy.repsMax(),
                                adaptiveWorkout);
            }
            if (adaptiveWorkout) {
                draft = constrainWorkout(draft, policy);
            }
            WorkoutDraft finalDraft = draft;
            String finalGeneratedBy = generatedBy;
            String finalSafety = safety;
            transactions.executeWithoutResult(
                    status -> {
                        insertWorkoutRecommendation(
                                userId,
                                batch,
                                date,
                                finalDraft,
                                finalGeneratedBy,
                                finalSafety,
                                personalized,
                                policy);
                        completeBatch(batch.id(), "SUCCEEDED");
                    });
            finishRequest(batch.correlationId(), failure == null ? "SUCCEEDED" : "FAILED", failure);
            return workoutReplay(userId, batch);
        } catch (ApiException exception) {
            completeBatch(batch.id(), "FAILED");
            finishRequestIfStarted(batch.correlationId(), exception.code().name());
            throw exception;
        }
    }

    private boolean recentMedicalRiskInChat(Long userId) {
        Boolean found =
                jdbc.queryForObject(
                        "select exists(select 1 from ai_requests r "
                                + "join ai_messages m on m.correlation_id = r.correlation_id "
                                + "where r.user_id = ? and r.request_type = 'CHAT' "
                                + "and r.failure_code = 'MEDICAL_RISK' and m.role = 'USER' "
                                + "and r.completed_at >= current_timestamp - interval '24 hours')",
                        Boolean.class,
                        userId);
        return Boolean.TRUE.equals(found);
    }

    private WorkoutDraft validateWorkout(
            Map<String, Object> plan,
            List<Map<String, Object>> candidates,
            int maxExercises,
            int maxSetsPerExercise,
            int policyRepsMin,
            int policyRepsMax,
            boolean adaptive) {
        if (plan == null) return null;
        Map<Long, Map<String, Object>> byId = byId(candidates);
        List<Map<String, Object>> exercises = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (Map<String, Object> raw : list(plan.get("exercises"))) {
            Long id = longValue(raw.get("exerciseId"));
            if (id == null || !byId.containsKey(id) || !seen.add(id)) continue;
            Map<String, Object> candidate = byId.get(id);
            int sets = clamp(intValue(raw.get("targetSets"), 3), 1, maxSetsPerExercise);
            int repsMin =
                    clamp(intValue(raw.get("targetRepsMin"), 8), policyRepsMin, policyRepsMax);
            int repsMax =
                    clamp(
                            intValue(raw.get("targetRepsMax"), repsMin),
                            repsMin,
                            policyRepsMax);
            int rest = clamp(intValue(raw.get("restSeconds"), 90), 30, 300);
            exercises.add(
                    exercise(
                            candidate,
                            sets,
                            repsMin,
                            repsMax,
                            rest,
                            safeWeight(raw.get("targetWeightKg"), candidate, adaptive),
                            optionalText(raw.get("coachingTip"), 300)));
            if (exercises.size() == maxExercises) break;
        }
        if (exercises.isEmpty()) return null;
        return new WorkoutDraft(
                textOr(plan.get("planTitle"), 120, "Buổi tập AI"),
                textOr(
                        plan.get("rationale"),
                        1000,
                        "Giáo án được thiết kế theo thiết bị và mục tiêu của bạn."),
                exercises);
    }

    /** Tops up a too-short AI plan with unused shortlisted exercises. */
    private static WorkoutDraft padWorkout(
            WorkoutDraft draft,
            List<Map<String, Object>> candidates,
            String intensity,
            int minExercises,
            int maxSetsPerExercise,
            int policyRepsMin,
            int policyRepsMax,
            boolean adaptive) {
        Set<Long> used =
                draft.exercises().stream()
                        .map(ex -> longValue(ex.get("exerciseId")))
                        .collect(Collectors.toSet());
        int[] scheme = scheme(intensity);
        int repsMin = clamp(scheme[1], policyRepsMin, policyRepsMax);
        int repsMax = clamp(scheme[2], repsMin, policyRepsMax);
        List<Map<String, Object>> exercises = new ArrayList<>(draft.exercises());
        for (Map<String, Object> candidate : candidates) {
            if (exercises.size() >= minExercises) break;
            if (used.contains(longValue(candidate.get("id")))) continue;
            exercises.add(
                    exercise(
                            candidate,
                            Math.min(scheme[0], maxSetsPerExercise),
                            repsMin,
                            repsMax,
                            scheme[3],
                            candidateWeight(candidate, adaptive),
                            null));
        }
        return new WorkoutDraft(draft.title(), draft.rationale(), exercises);
    }

    /** {sets, repsMin, repsMax, restSeconds} for an intensity. */
    private static int[] scheme(String intensity) {
        return switch (intensity) {
            case "LIGHT" -> new int[] {3, 12, 15, 60};
            case "HARD" -> new int[] {4, 6, 10, 120};
            default -> new int[] {3, 8, 12, 90};
        };
    }

    private WorkoutDraft heuristicWorkout(
            List<Map<String, Object>> candidates,
            Set<String> muscles,
            int duration,
            String intensity,
            int minExercises,
            int maxSetsPerExercise,
            int policyRepsMin,
            int policyRepsMax,
            boolean adaptive) {
        int[] scheme = scheme(intensity);
        int sets = Math.min(scheme[0], maxSetsPerExercise);
        int repsMin = clamp(scheme[1], policyRepsMin, policyRepsMax);
        int repsMax = clamp(scheme[2], repsMin, policyRepsMax);
        int rest = scheme[3];
        int count = Math.min(candidates.size(), Math.max(minExercises, clamp(duration / 10, 3, 8)));
        // Candidates are already ordered round-robin across muscles, recovered muscles first.
        List<Map<String, Object>> exercises = new ArrayList<>();
        for (Map<String, Object> candidate : candidates.subList(0, count)) {
            exercises.add(
                    exercise(
                            candidate,
                            sets,
                            repsMin,
                            repsMax,
                            rest,
                            candidateWeight(candidate, adaptive),
                            null));
        }
        String focus = muscles.isEmpty() ? "toàn thân" : muscleNames(muscles);
        return new WorkoutDraft(
                "Buổi tập " + focus,
                "Gợi ý cơ bản: AI Coach tạm thời chưa phản hồi nên hệ thống chọn bài phù hợp thiết bị, "
                        + "nhóm cơ và trạng thái phục hồi của bạn.",
                exercises);
    }

    private static Map<String, Object> exercise(
            Map<String, Object> candidate,
            int sets,
            int repsMin,
            int repsMax,
            int rest,
            BigDecimal weight,
            String tip) {
        Map<String, Object> exercise = new LinkedHashMap<>();
        exercise.put("exerciseId", longValue(candidate.get("id")));
        exercise.put("name", candidate.get("name"));
        exercise.put("primaryMuscle", candidate.get("primaryMuscle"));
        exercise.put("equipment", candidate.get("equipment"));
        exercise.put("targetSets", sets);
        exercise.put("targetRepsMin", repsMin);
        exercise.put("targetRepsMax", repsMax);
        exercise.put("restSeconds", rest);
        exercise.put("targetWeightKg", weight);
        exercise.put("coachingTip", tip);
        return exercise;
    }

    /**
     * A target weight is only kept when the user has logged this exercise; it may progress at most
     * 5% above the heaviest recent set.
     */
    private static BigDecimal safeWeight(
            Object proposed, Map<String, Object> candidate, boolean adaptive) {
        Object lastWeight = candidate.get("lastWeightKg");
        if (lastWeight == null) return null;
        if (adaptive && intValue(candidate.get("capabilitySessionCount"), 0) < 3) return null;
        BigDecimal last = decimal(lastWeight);
        boolean holdWeight =
                "DECLINING".equals(candidate.get("performanceTrend"))
                        || (candidate.get("recentRpe") != null
                                && decimal(candidate.get("recentRpe"))
                                                .compareTo(new BigDecimal("9.0"))
                                        >= 0);
        BigDecimal cap =
                holdWeight ? last : roundToHalf(last.multiply(new BigDecimal("1.05")));
        if (proposed == null) return last;
        BigDecimal value = decimal(proposed);
        if (value.signum() <= 0) return last;
        return roundToHalf(value.min(cap));
    }

    private static BigDecimal candidateWeight(
            Map<String, Object> candidate, boolean adaptive) {
        return safeWeight(null, candidate, adaptive);
    }

    private WorkoutPolicy workoutPolicy(
            Long userId, LocalDate date, int requestedDuration, String requestedIntensity) {
        List<Map<String, Object>> profiles =
                jdbc.queryForList(
                        "select training_experience, fitness_goal from health_profiles where user_id = ?",
                        userId);
        String experience =
                profiles.isEmpty()
                        ? "BEGINNER"
                        : String.valueOf(profiles.getFirst().get("training_experience"));
        String goal =
                profiles.isEmpty()
                        ? "MAINTAIN_WEIGHT"
                        : String.valueOf(profiles.getFirst().get("fitness_goal"));
        int maxSets =
                switch (experience) {
                    case "ADVANCED" -> 5;
                    case "INTERMEDIATE" -> 4;
                    default -> 3;
                };
        int totalSets =
                switch (experience) {
                    case "ADVANCED" -> 24;
                    case "INTERMEDIATE" -> 18;
                    default -> 12;
                };
        int maximumDuration =
                switch (experience) {
                    case "ADVANCED" -> 120;
                    case "INTERMEDIATE" -> 90;
                    default -> 60;
                };
        int duration = Math.min(requestedDuration, maximumDuration);
        String intensity = requestedIntensity;
        boolean deload = false;
        List<String> reasons = new ArrayList<>();
        if (duration < requestedDuration) reasons.add("EXPERIENCE_DURATION_CLAMPED");
        int repsMin =
                switch (goal) {
                    case "GAIN_MUSCLE" -> 6;
                    case "LOSE_WEIGHT" -> 10;
                    default -> 8;
                };
        int repsMax =
                switch (goal) {
                    case "GAIN_MUSCLE", "GAIN_WEIGHT" -> 15;
                    case "LOSE_WEIGHT" -> 20;
                    default -> 15;
                };
        List<Map<String, Object>> readiness =
                jdbc.queryForList(
                        "select sleep_hours, energy_level, overall_soreness, available_minutes from user_readiness_checkins where user_id = ? and checkin_date = ?",
                        userId,
                        Date.valueOf(date));
        if (!readiness.isEmpty()) {
            Map<String, Object> row = readiness.getFirst();
            Object available = row.get("available_minutes");
            if (available instanceof Number number && number.intValue() < duration) {
                duration = Math.max(15, number.intValue());
                reasons.add("READINESS_DURATION_CLAMPED");
            }
            int energy = intValue(row.get("energy_level"), 3);
            int soreness = intValue(row.get("overall_soreness"), 0);
            BigDecimal sleep =
                    row.get("sleep_hours") == null ? null : decimal(row.get("sleep_hours"));
            if (energy <= 2
                    || soreness >= 7
                    || (sleep != null && sleep.compareTo(new BigDecimal("5.0")) < 0)) {
                deload = true;
                reasons.add("LOW_READINESS_DELOAD");
            }
        } else {
            reasons.add("READINESS_UNKNOWN");
        }
        Map<String, Object> load =
                jdbc.queryForMap(
                        "select count(f.id) samples, avg(f.session_rpe) average_rpe from workout_session_feedback f join workout_logs wl on wl.id = f.workout_log_id where wl.user_id = ? and wl.completed_at >= current_timestamp - interval '7 days'",
                        userId);
        int samples = intValue(load.get("samples"), 0);
        BigDecimal averageRpe =
                load.get("average_rpe") == null ? null : decimal(load.get("average_rpe"));
        if (samples >= 2
                && averageRpe != null
                && averageRpe.compareTo(new BigDecimal("8.5")) >= 0) {
            deload = true;
            reasons.add("HIGH_RECENT_RPE_DELOAD");
        }
        if (deload) {
            intensity = "LIGHT";
            maxSets = Math.min(maxSets, 3);
            totalSets = Math.min(totalSets, experience.equals("BEGINNER") ? 8 : 12);
        }
        return new WorkoutPolicy(
                duration,
                intensity,
                maxSets,
                totalSets,
                experience,
                goal,
                repsMin,
                repsMax,
                deload,
                List.copyOf(reasons),
                "adaptive-workout-v2");
    }

    private static WorkoutDraft constrainWorkout(WorkoutDraft draft, WorkoutPolicy policy) {
        List<Map<String, Object>> exercises = new ArrayList<>();
        int usedSets = 0;
        for (Map<String, Object> original : draft.exercises()) {
            if (usedSets >= policy.totalSetLimit()) break;
            Map<String, Object> exercise = new LinkedHashMap<>(original);
            int sets =
                    Math.min(
                            intValue(exercise.get("targetSets"), 3),
                            Math.min(
                                    policy.maxSetsPerExercise(),
                                    policy.totalSetLimit() - usedSets));
            if (sets <= 0) continue;
            exercise.put("targetSets", sets);
            if (exercise.get("targetWeightKg") == null
                    && optionalText(exercise.get("coachingTip"), 300) == null) {
                exercise.put(
                        "coachingTip",
                        "Chọn mức tạ giúp bạn còn khoảng 3 reps dự trữ (RPE 7); không cần tăng tạ nếu kỹ thuật chưa ổn định.");
            }
            exercises.add(exercise);
            usedSets += sets;
        }
        int upper = Math.round(policy.durationMinutes() * 1.15f);
        int lower = Math.round(policy.durationMinutes() * 0.85f);
        while (estimatedMinutes(exercises) > upper && !exercises.isEmpty()) {
            Map<String, Object> last = exercises.getLast();
            int sets = intValue(last.get("targetSets"), 1);
            if (sets > 1) {
                last.put("targetSets", sets - 1);
                usedSets--;
            } else if (exercises.size() > 2) {
                exercises.removeLast();
                usedSets--;
            } else {
                break;
            }
        }
        int cursor = 0;
        while (estimatedMinutes(exercises) < lower
                && usedSets < policy.totalSetLimit()
                && !exercises.isEmpty()) {
            Map<String, Object> exercise = exercises.get(cursor % exercises.size());
            int sets = intValue(exercise.get("targetSets"), 1);
            if (sets < policy.maxSetsPerExercise()) {
                exercise.put("targetSets", sets + 1);
                usedSets++;
            }
            cursor++;
            if (cursor > exercises.size() * policy.maxSetsPerExercise()) break;
        }
        String rationale = draft.rationale();
        if (policy.deload()) {
            rationale +=
                    " Hệ thống đã giảm cường độ và khối lượng dựa trên readiness hoặc tải gần đây.";
        }
        return new WorkoutDraft(draft.title(), rationale, exercises);
    }

    private void insertWorkoutRecommendation(
            Long userId,
            Batch batch,
            LocalDate date,
            WorkoutDraft draft,
            String generatedBy,
            String safety,
            boolean personalized,
            WorkoutPolicy policy) {
        int estimated = estimatedMinutes(draft.exercises());
        Map<String, Object> preview = new LinkedHashMap<>();
        preview.put("allowedAction", WORKOUT_ACTION);
        preview.put("targetDate", date.toString());
        preview.put("title", draft.title());
        preview.put("rationale", draft.rationale());
        preview.put("estimatedDurationMinutes", estimated);
        preview.put("exercises", draft.exercises());
        preview.put(
                "adaptivePolicy",
                Map.of(
                        "ruleVersion",
                        policy.ruleVersion(),
                        "experience",
                        policy.experience(),
                        "goal",
                        policy.goal(),
                        "repsMin",
                        policy.repsMin(),
                        "repsMax",
                        policy.repsMax(),
                        "deload",
                        policy.deload(),
                        "reasonCodes",
                        policy.reasonCodes()));
        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("generatedBy", generatedBy);
        metrics.put("personalized", personalized);
        metrics.put("intensity", policy.intensity());
        metrics.put("durationMinutes", policy.durationMinutes());
        metrics.put("adaptiveRuleVersion", policy.ruleVersion());
        metrics.put("deload", policy.deload());
        insertRecommendation(
                userId,
                batch,
                date,
                "WORKOUT",
                draft.title(),
                draft.rationale(),
                draft.exercises().size()
                        + " bài tập, khoảng "
                        + estimated
                        + " phút, cường độ "
                        + policy.intensity()
                        + ".",
                safety,
                WORKOUT_ACTION,
                preview,
                metrics);
    }

    private AiDtos.WorkoutPlan workoutReplay(Long userId, Batch batch) {
        StoredRecommendation row = storedRecommendations(userId, batch).getFirst();
        Map<String, Object> preview = row.preview();
        List<AiDtos.WorkoutPlanExercise> exercises =
                list(preview.get("exercises")).stream()
                        .map(
                                raw ->
                                        new AiDtos.WorkoutPlanExercise(
                                                longValue(raw.get("exerciseId")),
                                                (String) raw.get("name"),
                                                (String) raw.get("primaryMuscle"),
                                                raw.get("equipment") == null
                                                        ? List.of()
                                                        : List.of(
                                                                String.valueOf(raw.get("equipment"))
                                                                        .split(",")),
                                                intValue(raw.get("targetSets"), 3),
                                                intValue(raw.get("targetRepsMin"), 8),
                                                intValue(raw.get("targetRepsMax"), 12),
                                                intValue(raw.get("restSeconds"), 90),
                                                raw.get("targetWeightKg") == null
                                                        ? null
                                                        : decimal(raw.get("targetWeightKg")),
                                                (String) raw.get("coachingTip")))
                        .toList();
        return new AiDtos.WorkoutPlan(
                row.id(),
                row.version(),
                row.status(),
                LocalDate.parse(String.valueOf(preview.get("targetDate"))),
                String.valueOf(preview.get("title")),
                String.valueOf(preview.get("rationale")),
                intValue(preview.get("estimatedDurationMinutes"), 0),
                exercises,
                WORKOUT_ACTION,
                String.valueOf(row.metrics().get("generatedBy")),
                Boolean.TRUE.equals(row.metrics().get("personalized")),
                row.safety(),
                row.expiresAt());
    }

    // ---------------------------------------------------------------------------------------
    // Meals
    // ---------------------------------------------------------------------------------------

    public AiDtos.MealPlan generateMeals(
            Long userId, AiDtos.GenerateMeals request, String idempotencyKey) {
        validateIdempotencyKey(idempotencyKey);
        requireUser(userId);
        AiDtos.GenerateMeals input =
                request == null ? new AiDtos.GenerateMeals(null, null, null, null) : request;
        LocalDate date = targetDate(userId, input.targetDate());
        boolean personalized = consentEnabled(userId);
        boolean adaptiveNutrition =
                personalized && featureFlags.isNutritionAdaptationEnabledFor(userId);
        telemetry.recordPersonalization(MEAL_PURPOSE, personalized);
        List<String> mealTypes =
                mealTypes(userId, date, input.mealTypes(), personalized, adaptiveNutrition);
        Integer maxPrep = input.maxPrepTimeMinutes();
        if (maxPrep != null && (maxPrep < 5 || maxPrep > 180)) {
            invalid("maxPrepTimeMinutes", "must be between 5 and 180");
        }
        String customPrompt = input.customPrompt() == null ? "" : input.customPrompt().trim();
        if (AiPromptSafety.looksLikePromptInjection(customPrompt)) customPrompt = "";

        Map<String, Object> normalized = new LinkedHashMap<>();
        normalized.put("date", date.toString());
        normalized.put("mealTypes", mealTypes);
        normalized.put("maxPrep", maxPrep);
        normalized.put("prompt", customPrompt);
        normalized.put("personalized", personalized);
        normalized.put("adaptiveNutrition", adaptiveNutrition);
        Batch batch =
                beginBatch(userId, MEAL_PURPOSE, date, idempotencyKey, sha256(json(normalized)));
        if (!batch.created()) return mealReplay(userId, batch);

        telemetry.recordRolloutDecision(
                "NUTRITION_ADAPTATION", adaptiveNutrition, featureFlags.getRolloutPercentage());
        try {
            List<String> categories = new ArrayList<>();
            for (String type : mealTypes) {
                for (String category : MEAL_CATEGORIES.get(type)) {
                    if (!categories.contains(category)) categories.add(category);
                }
            }
            AiContextBuilder.ContextBundle bundle =
                    contextBuilder.build(
                            userId,
                            MEAL_PURPOSE,
                            new AiContextBuilder.CandidateQuery(
                                    date, Set.of(), null, Set.of(), categories, 0, 40, false),
                            personalized);
            List<Map<String, Object>> foods = list(bundle.candidates().get("foods"));
            if (foods.isEmpty()) {
                throw new ApiException(
                        ApiErrorCode.VALIDATION_ERROR,
                        "Không còn món phù hợp sau khi loại món dị ứng và món không thích");
            }
            if (personalized) persistSnapshot(userId, MEAL_PURPOSE, bundle);
            NutritionPolicy nutritionPolicy =
                    nutritionPolicy(
                            userId,
                            date,
                            mealTypes,
                            personalized,
                            adaptiveNutrition,
                            bundle.shadowContext());
            Budget budget = budget(nutritionPolicy, mealTypes);

            AiPromptConfigurationService.ResolvedPrompt prompt =
                    promptConfiguration.resolve(
                            "NUTRITION_ENGINE",
                            "meal-plan-v1",
                            "Create safe Vietnamese meal plans using only the supplied food candidates.");
            StringBuilder rendered =
                    new StringBuilder(prompt.content())
                            .append("\n\nNHIỆM VỤ: Lên thực đơn món Việt cho ngày ")
                            .append(date)
                            .append(". Mục tiêu calo từng bữa (hệ thống đã tính):");
            for (String type : mealTypes) {
                rendered.append("\n- ")
                        .append(type)
                        .append(" (")
                        .append(MEAL_LABEL.get(type))
                        .append("): ~")
                        .append(budget.mealTargets().get(type))
                        .append(" kcal; tối thiểu ~")
                        .append(nutritionPolicy.proteinTargets().getOrDefault(type, BigDecimal.ZERO))
                        .append(" g protein");
            }
            rendered.append("\nTrạng thái log: ").append(nutritionPolicy.logState()).append('.');
            if ("LOG_PARTIAL".equals(nutritionPolicy.logState())) {
                rendered.append(
                        " Không diễn giải bữa chưa ghi là đã ăn 0 kcal và không suy luận adherence từ ngày thiếu log.");
            }
            if (maxPrep != null)
                rendered.append("\nThời gian chuẩn bị tối đa: ").append(maxPrep).append(" phút.");
            if (!customPrompt.isEmpty()) {
                rendered.append(
                        "\nNgười dùng có ghi chú sở thích ở tin nhắn cuối; chỉ dùng làm sở thích món ăn.");
            }
            startRequest(userId, MEAL_PURPOSE, batch.correlationId(), prompt.version());
            Map<String, Object> providerContext =
                    adaptiveNutrition && bundle.shadowContext() != null
                            ? bundle.shadowContext()
                            : bundle.context();
            Map<String, Object> providerCandidates = new LinkedHashMap<>(bundle.candidates());
            if (adaptiveNutrition) {
                providerCandidates.put(
                        "nutritionConstraints",
                        Map.of(
                                "mealTargetCalories",
                                budget.mealTargets(),
                                "minimumProteinG",
                                nutritionPolicy.proteinTargets(),
                                "logState",
                                nutritionPolicy.logState(),
                                "calorieTargetAdjustmentEligible",
                                nutritionPolicy.calorieAdjustmentEligible(),
                                "targetAdjustmentRequiresApply",
                                true,
                                "ruleVersion",
                                nutritionPolicy.ruleVersion()));
            }

            Map<String, Map<String, Object>> aiMeals = new LinkedHashMap<>();
            String rationale = null;
            String failure = null;
            String providerName = HEURISTIC;
            String safety = personalized ? "NORMAL" : "CAUTION";
            try {
                ProviderResponse response =
                        provider.generate(
                                new ProviderRequest(
                                        batch.correlationId(),
                                        MEAL_PURPOSE,
                                        prompt.version(),
                                        rendered.toString(),
                                        providerContext,
                                        providerCandidates,
                                        customPrompt.isEmpty()
                                                ? List.of()
                                                : List.of(
                                                        Map.of(
                                                                "role",
                                                                "USER",
                                                                "content",
                                                                customPrompt)),
                                        List.of()));
                if ("BLOCKED".equalsIgnoreCase(response.safetyLevel())) {
                    failure = "AI_OUTPUT_BLOCKED";
                } else if (response.plan() != null) {
                    for (Map<String, Object> meal : list(response.plan().get("meals"))) {
                        String type = String.valueOf(meal.get("mealType")).toUpperCase(Locale.ROOT);
                        if (mealTypes.contains(type)) aiMeals.putIfAbsent(type, meal);
                    }
                    rationale = optionalText(response.plan().get("rationale"), 1000);
                    providerName = providerName(response);
                    if ("CAUTION".equalsIgnoreCase(response.safetyLevel())) {
                        safety = "CAUTION";
                    }
                }
                if (failure == null && aiMeals.isEmpty()) failure = "AI_OUTPUT_INVALID";
            } catch (ApiException exception) {
                failure = exception.code().name();
            }

            Map<Long, Map<String, Object>> foodsById = byId(foods);
            List<MealDraft> drafts = new ArrayList<>();
            Set<Long> used = new HashSet<>();
            boolean usedHeuristic = false;
            for (String type : mealTypes) {
                int target = budget.mealTargets().get(type);
                BigDecimal proteinMinimum =
                        nutritionPolicy.proteinTargets().getOrDefault(type, BigDecimal.ZERO);
                MealDraft draft =
                        validateMeal(
                                type,
                                aiMeals.get(type),
                                foodsById,
                                foods,
                                target,
                                proteinMinimum,
                                providerName);
                if (draft == null) {
                    usedHeuristic = true;
                    draft =
                            heuristicMeal(
                                    type,
                                    foods,
                                    target,
                                    proteinMinimum,
                                    used,
                                    userId,
                                    date);
                }
                if (draft != null) {
                    draft.items().forEach(item -> used.add(longValue(item.get("foodId"))));
                    drafts.add(draft);
                }
            }
            if (drafts.isEmpty()) {
                throw new ApiException(
                        ApiErrorCode.VALIDATION_ERROR, "Không đủ món phù hợp để lên thực đơn");
            }
            if (adaptiveNutrition && drafts.size() != mealTypes.size()) {
                throw new ApiException(
                        ApiErrorCode.VALIDATION_ERROR,
                        "Không đủ món để đáp ứng đồng thời ngân sách năng lượng và protein");
            }
            if (usedHeuristic) telemetry.recordFallback(MEAL_PURPOSE);
            String finalRationale =
                    rationale != null
                            ? rationale
                            : "Thực đơn được cân theo lượng calo còn lại trong ngày của bạn.";
            String finalSafety = safety;
            transactions.executeWithoutResult(
                    status -> {
                        for (MealDraft draft : drafts) {
                            insertMealRecommendation(
                                    userId,
                                    batch,
                                    date,
                                    draft,
                                    finalSafety,
                                    personalized,
                                    finalRationale,
                                    budget.remainingBefore(),
                                    nutritionPolicy);
                        }
                        insertCalorieTargetRecommendation(
                                userId,
                                batch,
                                date,
                                finalSafety,
                                nutritionPolicy,
                                bundle.shadowContext());
                        completeBatch(batch.id(), "SUCCEEDED");
                    });
            finishRequest(batch.correlationId(), failure == null ? "SUCCEEDED" : "FAILED", failure);
            return mealReplay(userId, batch);
        } catch (ApiException exception) {
            completeBatch(batch.id(), "FAILED");
            finishRequestIfStarted(batch.correlationId(), exception.code().name());
            throw exception;
        }
    }

    private MealDraft validateMeal(
            String type,
            Map<String, Object> meal,
            Map<Long, Map<String, Object>> foodsById,
            List<Map<String, Object>> foods,
            int target,
            BigDecimal proteinMinimum,
            String generatedBy) {
        if (meal == null) return null;
        List<Map<String, Object>> items = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (Map<String, Object> raw : list(meal.get("items"))) {
            Long id = longValue(raw.get("foodId"));
            if (id == null || !foodsById.containsKey(id) || !seen.add(id)) continue;
            BigDecimal multiplier =
                    clampServing(
                            raw.get("servingMultiplier") == null
                                    ? BigDecimal.ONE
                                    : decimal(raw.get("servingMultiplier")));
            items.add(item(foodsById.get(id), multiplier));
            if (items.size() == 4) break;
        }
        if (items.isEmpty()) return null;
        // The dish name is built from the chosen foods: the model's own name may mention
        // foods it did not actually pick.
        List<Map<String, Object>> constrained =
                ensureProteinMinimum(items, foods, target, proteinMinimum);
        if (proteinMinimum.signum() > 0
                && sum(constrained, "protein").compareTo(proteinMinimum) < 0) {
            return null;
        }
        return new MealDraft(
                type,
                bounded(
                        items.stream()
                                .map(i -> String.valueOf(i.get("name")))
                                .collect(Collectors.joining(" + ")),
                        200),
                textOr(
                        meal.get("coachingReason"),
                        1000,
                        "Phù hợp mục tiêu " + MEAL_LABEL.get(type) + "."),
                target,
                constrained,
                generatedBy);
    }

    private MealDraft heuristicMeal(
            String type,
            List<Map<String, Object>> foods,
            int target,
            BigDecimal proteinMinimum,
            Set<Long> used,
            Long userId,
            LocalDate date) {
        List<Map<String, Object>> items = new ArrayList<>();
        int variety = Math.floorMod(Objects.hash(userId, date, type), 3);
        for (List<String> group : HEURISTIC_MEAL_GROUPS.get(type)) {
            List<Map<String, Object>> options =
                    foods.stream()
                            .filter(food -> group.contains(String.valueOf(food.get("category"))))
                            .filter(food -> !used.contains(longValue(food.get("id"))))
                            .filter(
                                    food ->
                                            items.stream()
                                                    .noneMatch(
                                                            i ->
                                                                    i.get("foodId")
                                                                            .equals(
                                                                                    longValue(
                                                                                            food
                                                                                                    .get(
                                                                                                            "id")))))
                            .sorted((a, b) -> Double.compare(proteinDensity(b), proteinDensity(a)))
                            .limit(3)
                            .toList();
            if (options.isEmpty()) continue;
            items.add(item(options.get(Math.min(variety, options.size() - 1)), BigDecimal.ONE));
        }
        if (items.isEmpty()) return null;
        List<Map<String, Object>> constrained =
                ensureProteinMinimum(items, foods, target, proteinMinimum);
        if (proteinMinimum.signum() > 0
                && sum(constrained, "protein").compareTo(proteinMinimum) < 0) {
            return null;
        }
        return new MealDraft(
                type,
                bounded(
                        items.stream()
                                .map(i -> String.valueOf(i.get("name")))
                                .collect(Collectors.joining(" + ")),
                        200),
                "Gợi ý cơ bản cho "
                        + MEAL_LABEL.get(type)
                        + " khoảng "
                        + target
                        + " kcal, ưu tiên món giàu đạm.",
                target,
                constrained,
                HEURISTIC);
    }

    /**
     * Scales serving multipliers proportionally (step 0.25, between 0.25 and 2.5) when the meal
     * misses its calorie target by more than 10%; macros are then recomputed from the catalog.
     */
    private static List<Map<String, Object>> scaleToTarget(
            List<Map<String, Object>> items, int target) {
        BigDecimal total = sum(items, "calories");
        if (total.signum() <= 0 || target <= 0) return items;
        BigDecimal deviation =
                total.subtract(BigDecimal.valueOf(target))
                        .abs()
                        .divide(BigDecimal.valueOf(target), 4, RoundingMode.HALF_UP);
        if (deviation.compareTo(new BigDecimal("0.10")) <= 0) return items;
        BigDecimal factor = BigDecimal.valueOf(target).divide(total, 6, RoundingMode.HALF_UP);
        List<Map<String, Object>> scaled = new ArrayList<>();
        for (Map<String, Object> item : items) {
            BigDecimal multiplier =
                    clampServing(
                            roundToQuarter(
                                    decimal(item.get("servingMultiplier")).multiply(factor)));
            @SuppressWarnings("unchecked")
            Map<String, Object> food = (Map<String, Object>) item.get("_food");
            scaled.add(item(food, multiplier));
        }
        return scaled;
    }

    private static List<Map<String, Object>> ensureProteinMinimum(
            List<Map<String, Object>> items,
            List<Map<String, Object>> foods,
            int calorieTarget,
            BigDecimal proteinMinimum) {
        List<Map<String, Object>> result = scaleToTarget(items, calorieTarget);
        if (proteinMinimum.signum() <= 0
                || sum(result, "protein").compareTo(proteinMinimum) >= 0) {
            return result;
        }
        Map<String, Object> bestFood =
                foods.stream()
                        .filter(food -> decimal(food.get("proteinG")).signum() > 0)
                        .max((left, right) -> Double.compare(proteinDensity(left), proteinDensity(right)))
                        .orElse(null);
        if (bestFood == null) return result;
        Long bestId = longValue(bestFood.get("id"));
        int index = -1;
        for (int current = 0; current < result.size(); current++) {
            if (Objects.equals(longValue(result.get(current).get("foodId")), bestId)) {
                index = current;
                break;
            }
        }
        if (index < 0) {
            if (result.size() == 4) {
                int weakest = 0;
                for (int current = 1; current < result.size(); current++) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> currentFood =
                            (Map<String, Object>) result.get(current).get("_food");
                    @SuppressWarnings("unchecked")
                    Map<String, Object> weakestFood =
                            (Map<String, Object>) result.get(weakest).get("_food");
                    if (proteinDensity(currentFood) < proteinDensity(weakestFood)) weakest = current;
                }
                result.remove(weakest);
            }
            result.add(item(bestFood, MIN_SERVING));
            index = result.size() - 1;
        }
        for (int attempt = 0; attempt < 10; attempt++) {
            result = scaleToTarget(result, calorieTarget);
            if (sum(result, "protein").compareTo(proteinMinimum) >= 0) return result;
            Map<String, Object> proteinItem = result.get(index);
            BigDecimal next =
                    decimal(proteinItem.get("servingMultiplier")).add(new BigDecimal("0.25"));
            if (next.compareTo(MAX_SERVING) > 0) break;
            result.set(index, item(bestFood, next));
        }
        return scaleToTarget(result, calorieTarget);
    }

    private static Map<String, Object> item(Map<String, Object> food, BigDecimal multiplier) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("foodId", longValue(food.get("id")));
        item.put("name", food.get("name"));
        item.put("servingUnit", food.get("servingUnit"));
        item.put("servingMultiplier", multiplier);
        item.put("calories", scaled(food.get("caloriesKcal"), multiplier));
        item.put("protein", scaled(food.get("proteinG"), multiplier));
        item.put("carbs", scaled(food.get("carbsG"), multiplier));
        item.put("fat", scaled(food.get("fatG"), multiplier));
        item.put("_food", food);
        return item;
    }

    private void insertMealRecommendation(
            Long userId,
            Batch batch,
            LocalDate date,
            MealDraft draft,
            String safety,
            boolean personalized,
            String rationale,
            BigDecimal remainingBefore,
            NutritionPolicy policy) {
        List<Map<String, Object>> entries = new ArrayList<>();
        for (Map<String, Object> item : draft.items()) {
            Map<String, Object> entry = new LinkedHashMap<>(item);
            entry.remove("_food");
            entries.add(entry);
        }
        Map<String, Object> preview = new LinkedHashMap<>();
        preview.put("allowedAction", AiCoachService.MEAL_PLAN_ACTION);
        preview.put("targetDate", date.toString());
        preview.put("mealType", draft.mealType());
        preview.put("dishName", draft.dishName());
        preview.put("entries", entries);
        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("generatedBy", draft.generatedBy());
        metrics.put("personalized", personalized);
        metrics.put("mealTargetCalories", draft.targetCalories());
        metrics.put("remainingCaloriesBeforePlan", remainingBefore);
        metrics.put("planRationale", rationale);
        metrics.put("nutritionRuleVersion", policy.ruleVersion());
        metrics.put("nutritionLogState", policy.logState());
        metrics.put("minimumProteinG", policy.proteinTargets().get(draft.mealType()));
        metrics.put("calorieTargetAdjustmentEligible", policy.calorieAdjustmentEligible());
        metrics.put("targetAdjustmentRequiresApply", true);
        metrics.put("nutritionEvidence", policy.evidenceCodes());
        insertRecommendation(
                userId,
                batch,
                date,
                "NUTRITION",
                draft.dishName(),
                draft.coachingReason(),
                "Mục tiêu "
                        + MEAL_LABEL.get(draft.mealType())
                        + " khoảng "
                        + draft.targetCalories()
                        + " kcal.",
                safety,
                AiCoachService.MEAL_PLAN_ACTION,
                preview,
                metrics);
    }

    private void insertCalorieTargetRecommendation(
            Long userId,
            Batch batch,
            LocalDate date,
            String safety,
            NutritionPolicy policy,
            Map<String, Object> contextV2) {
        if (!policy.calorieAdjustmentEligible()) return;
        BigDecimal adherence = contextFeatureNumber(contextV2, "nutritionAdherence", "calorieAdherence28dPct");
        if (adherence == null
                || adherence.compareTo(new BigDecimal("80")) < 0
                || adherence.compareTo(new BigDecimal("120")) > 0) {
            return;
        }
        String direction = contextFeatureText(contextV2, "weightTrend", "trendDirection");
        List<String> goals =
                jdbc.queryForList(
                        "select fitness_goal from health_profiles where user_id = ?",
                        String.class,
                        userId);
        String goal = goals.isEmpty() ? "MAINTAIN_WEIGHT" : goals.getFirst();
        int delta =
                switch (goal) {
                    case "LOSE_WEIGHT" -> "DOWN".equals(direction) ? 0 : -150;
                    case "GAIN_WEIGHT", "GAIN_MUSCLE" -> "UP".equals(direction) ? 0 : 150;
                    default ->
                            switch (direction) {
                                case "UP" -> -100;
                                case "DOWN" -> 100;
                                default -> 0;
                            };
                };
        if (delta == 0) return;
        BigDecimal current = policy.dailyCalories();
        BigDecimal proposed =
                current.add(BigDecimal.valueOf(delta))
                        .max(new BigDecimal("1200"))
                        .min(new BigDecimal("6000"));
        if (proposed.compareTo(current) == 0) return;
        BigDecimal protein = policy.dailyProtein().setScale(1, RoundingMode.HALF_UP);
        BigDecimal fat =
                proposed.multiply(new BigDecimal("0.25"))
                        .divide(new BigDecimal("9"), 1, RoundingMode.HALF_UP);
        BigDecimal carbs =
                proposed.subtract(protein.multiply(new BigDecimal("4")))
                        .subtract(fat.multiply(new BigDecimal("9")))
                        .divide(new BigDecimal("4"), 1, RoundingMode.HALF_UP)
                        .max(BigDecimal.ZERO);
        Map<String, Object> preview = new LinkedHashMap<>();
        preview.put("allowedAction", AiCoachService.NUTRITION_TARGET_ACTION);
        preview.put("currentCaloriesKcal", current);
        preview.put("proposedCaloriesKcal", proposed);
        preview.put("proposedProteinG", protein);
        preview.put("proposedCarbsG", carbs);
        preview.put("proposedFatG", fat);
        preview.put("requiresConfirmation", true);
        preview.put("ruleVersion", policy.ruleVersion());
        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("generatedBy", "policy");
        metrics.put("personalized", true);
        metrics.put("weightTrendDirection", direction);
        metrics.put("calorieAdherence28dPct", adherence);
        metrics.put("loggedDays28d", policy.loggedDays28());
        metrics.put("weightLogs28d", policy.weightLogs28());
        metrics.put("nutritionRuleVersion", policy.ruleVersion());
        insertRecommendation(
                userId,
                batch,
                date,
                "NUTRITION",
                "Đề xuất điều chỉnh mục tiêu năng lượng",
                "Điều chỉnh từ " + current + " lên " + proposed + " kcal/ngày.",
                "Dựa trên ít nhất 14 ngày nhật ký, xu hướng cân nặng và mức tuân thủ thực tế; chỉ thay đổi khi bạn bấm Áp dụng.",
                safety,
                AiCoachService.NUTRITION_TARGET_ACTION,
                preview,
                metrics);
    }

    private static BigDecimal contextFeatureNumber(
            Map<String, Object> contextV2, String featureKey, String valueKey) {
        Object value = contextFeatureValue(contextV2, featureKey, valueKey);
        return value == null ? null : decimal(value);
    }

    private static String contextFeatureText(
            Map<String, Object> contextV2, String featureKey, String valueKey) {
        Object value = contextFeatureValue(contextV2, featureKey, valueKey);
        return value == null ? "INSUFFICIENT" : String.valueOf(value);
    }

    private static Object contextFeatureValue(
            Map<String, Object> contextV2, String featureKey, String valueKey) {
        if (contextV2 == null || !(contextV2.get("features") instanceof Map<?, ?> features)) {
            return null;
        }
        Object rawFeature = features.get(featureKey);
        if (!(rawFeature instanceof Map<?, ?> feature)) return null;
        Object rawValue = feature.get("value");
        return rawValue instanceof Map<?, ?> value ? value.get(valueKey) : null;
    }

    private AiDtos.MealPlan mealReplay(Long userId, Batch batch) {
        List<StoredRecommendation> rows =
                storedRecommendations(userId, batch).stream()
                        .filter(row -> row.preview().containsKey("mealType"))
                        .toList();
        List<AiDtos.MealPlanMeal> meals = new ArrayList<>();
        Set<String> sources = new LinkedHashSet<>();
        int target = 0;
        BigDecimal calories = BigDecimal.ZERO;
        BigDecimal protein = BigDecimal.ZERO;
        BigDecimal carbs = BigDecimal.ZERO;
        BigDecimal fat = BigDecimal.ZERO;
        for (StoredRecommendation row : rows) {
            List<Map<String, Object>> entries = list(row.preview().get("entries"));
            List<AiDtos.MealPlanItem> items =
                    entries.stream()
                            .map(
                                    raw ->
                                            new AiDtos.MealPlanItem(
                                                    longValue(raw.get("foodId")),
                                                    (String) raw.get("name"),
                                                    (String) raw.get("servingUnit"),
                                                    decimal(raw.get("servingMultiplier")),
                                                    decimal(raw.get("calories")),
                                                    decimal(raw.get("protein")),
                                                    decimal(raw.get("carbs")),
                                                    decimal(raw.get("fat"))))
                            .toList();
            BigDecimal mealCalories = sum(entries, "calories");
            BigDecimal mealProtein = sum(entries, "protein");
            BigDecimal mealCarbs = sum(entries, "carbs");
            BigDecimal mealFat = sum(entries, "fat");
            int mealTarget = intValue(row.metrics().get("mealTargetCalories"), 0);
            String generatedBy = String.valueOf(row.metrics().get("generatedBy"));
            sources.add(generatedBy);
            meals.add(
                    new AiDtos.MealPlanMeal(
                            row.id(),
                            row.version(),
                            row.status(),
                            String.valueOf(row.preview().get("mealType")),
                            String.valueOf(row.preview().get("dishName")),
                            row.content(),
                            mealTarget,
                            mealCalories,
                            mealProtein,
                            mealCarbs,
                            mealFat,
                            items,
                            generatedBy));
            target += mealTarget;
            calories = calories.add(mealCalories);
            protein = protein.add(mealProtein);
            carbs = carbs.add(mealCarbs);
            fat = fat.add(mealFat);
        }
        Map<String, Object> first = rows.getFirst().metrics();
        return new AiDtos.MealPlan(
                LocalDate.parse(String.valueOf(rows.getFirst().preview().get("targetDate"))),
                Boolean.TRUE.equals(first.get("personalized")),
                sources.size() == 1 ? sources.iterator().next() : "mixed",
                String.valueOf(first.get("planRationale")),
                new AiDtos.MealPlanSummary(
                        target,
                        calories,
                        protein,
                        carbs,
                        fat,
                        decimal(first.get("remainingCaloriesBeforePlan"))),
                meals,
                AiCoachService.MEAL_PLAN_ACTION,
                rows.getFirst().expiresAt());
    }

    private NutritionPolicy nutritionPolicy(
            Long userId,
            LocalDate date,
            List<String> mealTypes,
            boolean personalized,
            boolean adaptive,
            Map<String, Object> contextV2) {
        Map<String, Object> target =
                personalized ? contextBuilder.nutritionTarget(userId) : Map.of();
        BigDecimal dailyCalories =
                target.isEmpty() ? new BigDecimal("2000") : decimal(target.get("calories_kcal"));
        BigDecimal dailyProtein =
                target.isEmpty() ? BigDecimal.ZERO : decimal(target.get("protein_g"));
        Map<String, BigDecimal> consumed =
                personalized
                        ? contextBuilder.consumed(userId, date)
                        : Map.of(
                                "calories",
                                BigDecimal.ZERO,
                                "protein",
                                BigDecimal.ZERO,
                                "carbs",
                                BigDecimal.ZERO,
                                "fat",
                                BigDecimal.ZERO);
        BigDecimal remainingCalories =
                dailyCalories.subtract(consumed.get("calories")).max(BigDecimal.ZERO);
        BigDecimal remainingProtein =
                dailyProtein.subtract(consumed.get("protein")).max(BigDecimal.ZERO);
        if (adaptive && remainingCalories.compareTo(new BigDecimal("50")) < 0) {
            throw new ApiException(
                    ApiErrorCode.VALIDATION_ERROR,
                    "Bạn đã đạt gần đủ mục tiêu năng lượng hôm nay; chưa cần tạo thêm bữa ăn");
        }
        List<String> loggedMealTypes =
                personalized
                        ? jdbc.queryForList(
                                "select distinct m.meal_type from meals m join meal_plans p on p.id = m.meal_plan_id join meal_entries e on e.meal_id = m.id where p.user_id = ? and p.plan_date = ? order by m.meal_type",
                                String.class,
                                userId,
                                Date.valueOf(date))
                        : List.of();
        String logState =
                loggedMealTypes.containsAll(MEAL_ORDER) ? "COMPLETE" : "LOG_PARTIAL";
        int loggedDays28 =
                personalized
                        ? jdbc.queryForObject(
                                "select count(distinct p.plan_date) from meal_plans p join meals m on m.meal_plan_id = p.id join meal_entries e on e.meal_id = m.id where p.user_id = ? and p.plan_date between ? and ?",
                                Integer.class,
                                userId,
                                Date.valueOf(date.minusDays(27)),
                                Date.valueOf(date))
                        : 0;
        int weightLogs28 =
                personalized
                        ? jdbc.queryForObject(
                                "select count(distinct logged_date) from weight_logs where user_id = ? and logged_date between ? and ?",
                                Integer.class,
                                userId,
                                Date.valueOf(date.minusDays(27)),
                                Date.valueOf(date))
                        : 0;
        boolean adjustmentEligible = adaptive && loggedDays28 >= 14 && weightLogs28 >= 5;
        List<String> evidence = new ArrayList<>();
        if ("LOG_PARTIAL".equals(logState)) evidence.add("LOG_PARTIAL");
        if (loggedDays28 < 14) evidence.add("NUTRITION_HISTORY_INSUFFICIENT");
        if (weightLogs28 < 5) evidence.add("WEIGHT_HISTORY_INSUFFICIENT");
        evidence.addAll(nutritionEvidence(contextV2));

        Map<String, BigDecimal> proteinTargets = new LinkedHashMap<>();
        double shareSum = mealTypes.stream().mapToDouble(MEAL_SHARE::get).sum();
        for (String type : mealTypes) {
            BigDecimal value =
                    adaptive
                            ? remainingProtein
                                    .multiply(BigDecimal.valueOf(MEAL_SHARE.get(type) / shareSum))
                                    .setScale(1, RoundingMode.HALF_UP)
                            : BigDecimal.ZERO;
            proteinTargets.put(type, value);
        }
        return new NutritionPolicy(
                dailyCalories,
                dailyProtein,
                consumed.get("calories"),
                consumed.get("protein"),
                remainingCalories,
                remainingProtein,
                proteinTargets,
                logState,
                List.copyOf(loggedMealTypes),
                loggedDays28,
                weightLogs28,
                adjustmentEligible,
                List.copyOf(new LinkedHashSet<>(evidence)),
                adaptive ? "adaptive-nutrition-v2" : "meal-plan-v1");
    }

    private static List<String> nutritionEvidence(Map<String, Object> contextV2) {
        if (contextV2 == null) return List.of();
        Object rawFeatures = contextV2.get("features");
        if (!(rawFeatures instanceof Map<?, ?> features)) return List.of();
        Object rawFeature = features.get("nutritionAdherence");
        if (!(rawFeature instanceof Map<?, ?> feature)) return List.of();
        Object rawEvidence = feature.get("evidence");
        if (!(rawEvidence instanceof List<?> values)) return List.of();
        List<String> result = new ArrayList<>();
        for (Object value : values) {
            if (value instanceof Map<?, ?> item && item.get("code") != null) {
                result.add(String.valueOf(item.get("code")));
            }
        }
        return result;
    }

    private Budget budget(NutritionPolicy policy, List<String> mealTypes) {
        BigDecimal daily = policy.dailyCalories();
        BigDecimal remaining = policy.remainingCalories();
        double shareSum = mealTypes.stream().mapToDouble(MEAL_SHARE::get).sum();
        Map<String, Integer> targets = new LinkedHashMap<>();
        for (String type : mealTypes) {
            double share = MEAL_SHARE.get(type);
            double byShare = daily.doubleValue() * share;
            double byRemaining = remaining.doubleValue() * share / shareSum;
            int target =
                    "adaptive-nutrition-v2".equals(policy.ruleVersion())
                            ? (int) Math.max(1, Math.round(byRemaining))
                            : (int) Math.max(150, Math.round(Math.min(byShare, byRemaining)));
            targets.put(type, target);
        }
        return new Budget(targets, remaining);
    }

    private List<String> mealTypes(
            Long userId,
            LocalDate date,
            List<String> requested,
            boolean personalized,
            boolean adaptive) {
        if (requested != null && !requested.isEmpty()) {
            Set<String> types = new HashSet<>();
            for (String raw : requested) {
                String type = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
                if (!MEAL_ORDER.contains(type))
                    invalid("mealTypes", "must be BREAKFAST, LUNCH, DINNER or SNACK");
                types.add(type);
            }
            return MEAL_ORDER.stream().filter(types::contains).toList();
        }
        if (!personalized) return MEAL_ORDER;
        List<String> logged =
                jdbc.queryForList(
                        "select distinct m.meal_type from meals m join meal_plans p on p.id = m.meal_plan_id "
                                + "join meal_entries me on me.meal_id = m.id where p.user_id = ? and p.plan_date = ?",
                        String.class,
                        userId,
                        Date.valueOf(date));
        List<String> remaining =
                MEAL_ORDER.stream().filter(type -> !logged.contains(type)).toList();
        if (adaptive && remaining.isEmpty()) {
            throw new ApiException(
                    ApiErrorCode.VALIDATION_ERROR,
                    "Bạn đã ghi đủ các bữa hôm nay; hãy chỉnh trực tiếp nhật ký nếu cần thay đổi");
        }
        return remaining.isEmpty() ? MEAL_ORDER : remaining;
    }

    // ---------------------------------------------------------------------------------------
    // Shared persistence helpers
    // ---------------------------------------------------------------------------------------

    private Batch beginBatch(
            Long userId,
            String purpose,
            LocalDate date,
            String idempotencyKey,
            String requestHash) {
        Batch batch =
                transactions.execute(
                        status -> {
                            List<Batch> existing =
                                    jdbc.query(
                                            "select id, correlation_id, request_hash, status from ai_generation_batches "
                                                    + "where user_id = ? and idempotency_key = ?",
                                            (rs, row) ->
                                                    new Batch(
                                                            rs.getLong("id"),
                                                            rs.getString("correlation_id"),
                                                            false,
                                                            rs.getString("request_hash"),
                                                            rs.getString("status")),
                                            userId,
                                            idempotencyKey);
                            if (!existing.isEmpty()) return existing.getFirst();
                            Integer count =
                                    jdbc.queryForObject(
                                            "select count(*) from ai_generation_batches where user_id = ? "
                                                    + "and target_date = ? and purpose = ?",
                                            Integer.class,
                                            userId,
                                            Date.valueOf(date),
                                            purpose);
                            int generationNo = (count == null ? 0 : count) + 1;
                            if (generationNo > planGenerationsPerDay) {
                                throw new ApiException(
                                        ApiErrorCode.DAILY_GENERATION_LIMIT_REACHED,
                                        "Đã đạt giới hạn "
                                                + planGenerationsPerDay
                                                + " lần tạo kế hoạch cho ngày này");
                            }
                            String correlationId = CorrelationId.currentOrCreate();
                            Long id =
                                    jdbc.queryForObject(
                                            "insert into ai_generation_batches (user_id, purpose, target_date, generation_no, "
                                                    + "idempotency_key, request_hash, correlation_id) values (?, ?, ?, ?, ?, ?, ?) returning id",
                                            Long.class,
                                            userId,
                                            purpose,
                                            Date.valueOf(date),
                                            generationNo,
                                            idempotencyKey,
                                            requestHash,
                                            correlationId);
                            return new Batch(id, correlationId, true, requestHash, "STARTED");
                        });
        if (!batch.created()) {
            if (!batch.requestHash().equals(requestHash)) {
                throw new ApiException(
                        ApiErrorCode.IDEMPOTENCY_CONFLICT,
                        "Idempotency key was already used with another request");
            }
            if (!"SUCCEEDED".equals(batch.status())) {
                throw new ApiException(
                        ApiErrorCode.IDEMPOTENCY_CONFLICT,
                        "The previous request with this Idempotency-Key did not complete; use a new key");
            }
        }
        return batch;
    }

    private void insertRecommendation(
            Long userId,
            Batch batch,
            LocalDate date,
            String type,
            String title,
            String content,
            String reason,
            String safety,
            String action,
            Map<String, Object> preview,
            Map<String, Object> metrics) {
        OffsetDateTime expiresAt =
                date.plusDays(1).atStartOfDay(contextBuilder.zone(userId)).toOffsetDateTime();
        jdbc.update(
                "insert into ai_recommendations (generation_batch_id, user_id, recommendation_date, type, title, "
                        + "content, reason, priority, safety_level, allowed_action, action_preview, source_metrics, expires_at) "
                        + "values (?, ?, ?, ?, ?, ?, ?, 'MEDIUM', ?, ?, ?::jsonb, ?::jsonb, ?)",
                batch.id(),
                userId,
                Date.valueOf(date),
                type,
                bounded(title, 200),
                bounded(content, 4000),
                bounded(reason, 1000),
                safety,
                action,
                json(preview),
                json(metrics),
                Timestamp.from(expiresAt.toInstant()));
    }

    private List<StoredRecommendation> storedRecommendations(Long userId, Batch batch) {
        List<StoredRecommendation> rows =
                jdbc.query(
                        "select id, version, status, content, safety_level, action_preview::text preview, "
                                + "source_metrics::text metrics, expires_at from ai_recommendations "
                                + "where generation_batch_id = ? and user_id = ? order by id",
                        (rs, row) ->
                                new StoredRecommendation(
                                        rs.getLong("id"),
                                        rs.getInt("version"),
                                        rs.getString("status"),
                                        rs.getString("content"),
                                        rs.getString("safety_level"),
                                        parseMap(rs.getString("preview")),
                                        parseMap(rs.getString("metrics")),
                                        rs.getTimestamp("expires_at")
                                                .toInstant()
                                                .atOffset(ZoneOffset.UTC)),
                        batch.id(),
                        userId);
        if (rows.isEmpty()) {
            throw new ApiException(ApiErrorCode.RESOURCE_NOT_FOUND, "Generated plan not found");
        }
        return rows;
    }

    private void completeBatch(Long batchId, String status) {
        jdbc.update(
                "update ai_generation_batches set status = ?, completed_at = current_timestamp where id = ?",
                status,
                batchId);
    }

    private void persistSnapshot(
            Long userId, String purpose, AiContextBuilder.ContextBundle bundle) {
        jdbc.update(
                "insert into ai_context_snapshots (user_id, purpose, context_version, snapshot, expires_at) "
                        + "values (?, ?, 'context-v1', ?::jsonb, ?)",
                userId,
                purpose,
                json(bundle.context()),
                Timestamp.from(bundle.expiresAt().toInstant()));
        if (bundle.shadowContext() != null) {
            jdbc.update(
                    "insert into ai_context_snapshots (user_id, purpose, context_version, snapshot, expires_at) "
                            + "values (?, ?, 'context-v2', ?::jsonb, ?)",
                    userId,
                    purpose,
                    json(bundle.shadowContext()),
                    Timestamp.from(bundle.expiresAt().toInstant()));
        }
    }

    private void startRequest(
            Long userId, String type, String correlationId, String promptVersion) {
        jdbc.update(
                "insert into ai_requests (user_id, request_type, correlation_id, prompt_version, status) "
                        + "values (?, ?, ?, ?, 'STARTED')",
                userId,
                type,
                correlationId,
                promptVersion);
    }

    private void finishRequest(String correlationId, String status, String failureCode) {
        jdbc.update(
                "update ai_requests set status = ?, failure_code = ?, completed_at = current_timestamp "
                        + "where correlation_id = ?",
                status,
                failureCode,
                correlationId);
    }

    private void finishRequestIfStarted(String correlationId, String failureCode) {
        finishRequest(correlationId, "FAILED", failureCode);
    }

    private boolean consentEnabled(Long userId) {
        List<String> rows =
                jdbc.queryForList(
                        "select mode from ai_consents where user_id = ?", String.class, userId);
        return !rows.isEmpty() && "ENABLED".equals(rows.getFirst());
    }

    private void requireUser(Long userId) {
        Integer count =
                jdbc.queryForObject(
                        "select count(*) from users where id = ? and deleted_at is null",
                        Integer.class,
                        userId);
        if (count == null || count == 0) {
            throw new ApiException(ApiErrorCode.RESOURCE_NOT_FOUND, "User not found");
        }
    }

    private LocalDate targetDate(Long userId, LocalDate requested) {
        LocalDate today = contextBuilder.today(userId);
        LocalDate date = requested == null ? today : requested;
        if (date.isBefore(today) || date.isAfter(today.plusDays(MAX_DAYS_AHEAD))) {
            invalid("targetDate", "must be between today and " + MAX_DAYS_AHEAD + " days ahead");
        }
        return date;
    }

    private Set<String> muscleCodes(List<String> requested) {
        if (requested == null || requested.isEmpty()) return Set.of();
        Set<String> codes = new LinkedHashSet<>();
        for (String raw : requested) {
            if (raw != null && !raw.isBlank()) codes.add(raw.trim().toUpperCase(Locale.ROOT));
        }
        Set<String> known =
                new HashSet<>(
                        jdbc.queryForList(
                                "select code from muscle_groups where is_active", String.class));
        if (!known.containsAll(codes))
            invalid("targetMuscles", "contains an unknown muscle group code");
        return codes;
    }

    private String muscleNames(Set<String> codes) {
        Map<String, String> names = new LinkedHashMap<>();
        for (Map<String, Object> row : jdbc.queryForList("select code, name from muscle_groups")) {
            names.put(String.valueOf(row.get("code")), String.valueOf(row.get("name")));
        }
        return codes.stream()
                .map(code -> names.getOrDefault(code, code))
                .collect(Collectors.joining(", "));
    }

    private Set<Long> equipmentIdsForCodes(List<String> codes) {
        if (codes == null || codes.isEmpty()) return Set.of();
        Set<String> wanted = new LinkedHashSet<>();
        for (String raw : codes) {
            if (raw != null && !raw.isBlank()) wanted.add(raw.trim().toUpperCase(Locale.ROOT));
        }
        Map<String, Long> known = new LinkedHashMap<>();
        for (Map<String, Object> row :
                jdbc.queryForList("select id, code from equipment where is_active")) {
            known.put(String.valueOf(row.get("code")), ((Number) row.get("id")).longValue());
        }
        if (!known.keySet().containsAll(wanted)) {
            invalid("equipmentCodes", "contains an unknown equipment code");
        }
        return wanted.stream().map(known::get).collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private static Set<Long> positiveIds(List<Long> ids, String field) {
        if (ids == null) return Set.of();
        Set<Long> result = new LinkedHashSet<>();
        for (Long id : ids) {
            if (id == null || id <= 0) invalid(field, "must contain positive IDs");
            result.add(id);
        }
        return result;
    }

    private static String providerName(ProviderResponse response) {
        Object name =
                response.providerMetadata() == null
                        ? null
                        : response.providerMetadata().get("provider");
        return name == null ? "ai" : String.valueOf(name);
    }

    private static int estimatedMinutes(List<Map<String, Object>> exercises) {
        int seconds = 0;
        for (Map<String, Object> exercise : exercises) {
            int sets = intValue(exercise.get("targetSets"), 3);
            seconds += sets * (40 + intValue(exercise.get("restSeconds"), 90));
        }
        // Include a shared warm-up/cool-down allowance and exercise setup/transitions. Without
        // these, short deload plans systematically under-report the time a user actually needs.
        return Math.round(seconds / 60f) + 10 + exercises.size();
    }

    private static Map<Long, Map<String, Object>> byId(List<Map<String, Object>> candidates) {
        Map<Long, Map<String, Object>> byId = new LinkedHashMap<>();
        for (Map<String, Object> candidate : candidates)
            byId.put(longValue(candidate.get("id")), candidate);
        return byId;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Object value) {
        if (!(value instanceof List<?> raw)) return List.of();
        List<Map<String, Object>> result = new ArrayList<>();
        for (Object item : raw) {
            if (item instanceof Map<?, ?> map) result.add((Map<String, Object>) map);
        }
        return result;
    }

    private static double proteinDensity(Map<String, Object> food) {
        double calories = Math.max(1, decimal(food.get("caloriesKcal")).doubleValue());
        return decimal(food.get("proteinG")).doubleValue() / calories;
    }

    private static BigDecimal sum(List<Map<String, Object>> items, String key) {
        return items.stream()
                .map(item -> decimal(item.get(key)))
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(1, RoundingMode.HALF_UP);
    }

    private static BigDecimal scaled(Object value, BigDecimal multiplier) {
        return decimal(value).multiply(multiplier).setScale(1, RoundingMode.HALF_UP);
    }

    private static BigDecimal clampServing(BigDecimal value) {
        return value.max(MIN_SERVING).min(MAX_SERVING).setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal roundToQuarter(BigDecimal value) {
        return value.multiply(BigDecimal.valueOf(4))
                .setScale(0, RoundingMode.HALF_UP)
                .divide(BigDecimal.valueOf(4));
    }

    private static BigDecimal roundToHalf(BigDecimal value) {
        return value.multiply(BigDecimal.valueOf(2))
                .setScale(0, RoundingMode.HALF_DOWN)
                .divide(BigDecimal.valueOf(2))
                .setScale(1, RoundingMode.HALF_UP);
    }

    private static BigDecimal decimal(Object value) {
        return AiContextBuilder.decimal(value);
    }

    private static Long longValue(Object value) {
        if (value instanceof Number number) return number.longValue();
        try {
            return value == null ? null : Long.parseLong(String.valueOf(value));
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    private static int intValue(Object value, int fallback) {
        if (value instanceof Number number) return number.intValue();
        try {
            return value == null
                    ? fallback
                    : (int) Math.round(Double.parseDouble(String.valueOf(value)));
        } catch (NumberFormatException exception) {
            return fallback;
        }
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static String optionalText(Object value, int max) {
        if (value == null) return null;
        String text = String.valueOf(value).trim();
        if (text.isEmpty()) return null;
        return text.length() > max ? text.substring(0, max) : text;
    }

    private static String textOr(Object value, int max, String fallback) {
        String text = optionalText(value, max);
        return text == null ? fallback : text;
    }

    private static String bounded(String value, int max) {
        String text = value == null ? "" : value.trim();
        return text.length() > max ? text.substring(0, max) : text;
    }

    private String json(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new ApiException(ApiErrorCode.INTERNAL_ERROR, "Could not serialize data");
        }
    }

    private Map<String, Object> parseMap(String value) {
        try {
            return objectMapper.readValue(value, new TypeReference<>() {});
        } catch (JsonProcessingException exception) {
            throw new ApiException(ApiErrorCode.INTERNAL_ERROR, "Stored JSON is invalid");
        }
    }

    private static String sha256(String value) {
        try {
            byte[] digest =
                    MessageDigest.getInstance("SHA-256")
                            .digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static void validateIdempotencyKey(String key) {
        if (key == null || key.isBlank() || key.length() > 100) {
            throw new ApiException(
                    ApiErrorCode.VALIDATION_ERROR,
                    "Idempotency-Key is required and must not exceed 100 characters");
        }
    }

    private static void invalid(String field, String message) {
        throw new ApiException(ApiErrorCode.VALIDATION_ERROR, field + ": " + message);
    }

    private record Batch(
            Long id, String correlationId, boolean created, String requestHash, String status) {}

    private record WorkoutDraft(
            String title, String rationale, List<Map<String, Object>> exercises) {}

    private record WorkoutPolicy(
            int durationMinutes,
            String intensity,
            int maxSetsPerExercise,
            int totalSetLimit,
            String experience,
            String goal,
            int repsMin,
            int repsMax,
            boolean deload,
            List<String> reasonCodes,
            String ruleVersion) {
        private static WorkoutPolicy legacy(int duration, String intensity) {
            return new WorkoutPolicy(
                    duration,
                    intensity,
                    6,
                    60,
                    "LEGACY",
                    "LEGACY",
                    1,
                    30,
                    false,
                    List.of(),
                    "workout-plan-v1");
        }
    }

    private record MealDraft(
            String mealType,
            String dishName,
            String coachingReason,
            int targetCalories,
            List<Map<String, Object>> items,
            String generatedBy) {}

    private record NutritionPolicy(
            BigDecimal dailyCalories,
            BigDecimal dailyProtein,
            BigDecimal consumedCalories,
            BigDecimal consumedProtein,
            BigDecimal remainingCalories,
            BigDecimal remainingProtein,
            Map<String, BigDecimal> proteinTargets,
            String logState,
            List<String> loggedMealTypes,
            int loggedDays28,
            int weightLogs28,
            boolean calorieAdjustmentEligible,
            List<String> evidenceCodes,
            String ruleVersion) {}

    private record Budget(Map<String, Integer> mealTargets, BigDecimal remainingBefore) {}

    private record StoredRecommendation(
            Long id,
            int version,
            String status,
            String content,
            String safety,
            Map<String, Object> preview,
            Map<String, Object> metrics,
            OffsetDateTime expiresAt) {}
}
