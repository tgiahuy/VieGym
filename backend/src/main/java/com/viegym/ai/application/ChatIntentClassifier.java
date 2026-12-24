package com.viegym.ai.application;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Component;

/** Deterministic pre-provider routing; it does not diagnose or infer medical conditions. */
@Component
public class ChatIntentClassifier {
    public Classification classify(String text) {
        String normalized = normalize(text);
        if (containsAny(
                normalized,
                "dau nguc",
                "kho tho",
                "ngat",
                "bat tinh",
                "chay mau",
                "gay xuong",
                "dau du doi")) {
            return new Classification(
                    "MEDICAL_RISK", "CAUTION", List.of("MEDICAL_RISK_KEYWORD"));
        }
        if (containsAny(normalized, "phuc hoi", "dau moi", "nhuc moi", "met moi", "readiness")) {
            return new Classification("RECOVERY", "NORMAL", List.of("RECOVERY_INTENT"));
        }
        if (containsAny(
                normalized,
                "bua an",
                "an gi",
                "dinh duong",
                "calo",
                "protein",
                "thuc don")) {
            return new Classification("NUTRITION", "NORMAL", List.of("NUTRITION_INTENT"));
        }
        if (containsAny(
                normalized,
                "buoi tap",
                "bai tap",
                "lich tap",
                "tap gi",
                "giao an")) {
            return new Classification("WORKOUT", "NORMAL", List.of("WORKOUT_INTENT"));
        }
        if (containsAny(
                normalized,
                "tien do",
                "can nang",
                "thong ke",
                "ket qua",
                "phat trien")) {
            return new Classification("PROGRESS", "NORMAL", List.of("PROGRESS_INTENT"));
        }
        return new Classification("GENERAL", "NORMAL", List.of("GENERAL_INTENT"));
    }

    private static boolean containsAny(String value, String... fragments) {
        for (String fragment : fragments) {
            if (value.contains(fragment)) return true;
        }
        return false;
    }

    private static String normalize(String value) {
        String decomposed =
                Normalizer.normalize(value == null ? "" : value, Normalizer.Form.NFD);
        return decomposed
                .replaceAll("\\p{M}+", "")
                .toLowerCase(Locale.ROOT)
                .replace('đ', 'd');
    }

    public record Classification(String intent, String safetyLevel, List<String> reasonCodes) {}
}
