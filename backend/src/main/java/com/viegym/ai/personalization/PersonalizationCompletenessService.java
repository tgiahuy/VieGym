package com.viegym.ai.personalization;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;

@Service
public class PersonalizationCompletenessService {
    public Map<String, Object> evaluate(
            String purpose, boolean personalized, Map<String, Object> data) {
        if (!personalized) {
            return Map.of("status", "READY", "score", 100, "missingFields", List.of());
        }
        List<String> required =
                switch (normalizePurpose(purpose)) {
                    case "WORKOUT_PLAN" -> List.of("health", "workout");
                    case "MEAL_PLAN" -> List.of("nutritionTarget", "today");
                    case "DAILY_RECOMMENDATION" ->
                            List.of("health", "nutritionTarget", "today", "workout");
                    default -> List.of("health");
                };
        List<String> missing = required.stream().filter(key -> !data.containsKey(key)).toList();
        int score =
                required.isEmpty()
                        ? 100
                        : (required.size() - missing.size()) * 100 / required.size();
        String status = missing.isEmpty() ? "READY" : score == 0 ? "NEEDS_INPUT" : "PARTIAL";
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", status);
        result.put("score", score);
        result.put("missingFields", missing);
        return result;
    }

    public static String normalizePurpose(String purpose) {
        return Set.of("CHAT", "DAILY_RECOMMENDATION", "WORKOUT_PLAN", "MEAL_PLAN")
                        .contains(purpose)
                ? purpose
                : "CHAT";
    }
}
