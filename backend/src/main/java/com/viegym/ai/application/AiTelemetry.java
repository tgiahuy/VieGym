package com.viegym.ai.application;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import org.springframework.stereotype.Component;

/** Low-cardinality AI metrics. Raw prompts and personal context must never be tags. */
@Component
public class AiTelemetry {
    private final MeterRegistry registry;

    public AiTelemetry(MeterRegistry registry) {
        this.registry = registry;
    }

    public void recordProviderCall(String requestType, String outcome, Duration duration) {
        recordProviderCall(requestType, outcome, "UNKNOWN", duration);
    }

    public void recordProviderCall(
            String requestType, String outcome, String contextVersion, Duration duration) {
        recordProviderCall(requestType, outcome, contextVersion, null, duration);
    }

    public void recordProviderCall(
            String requestType,
            String outcome,
            String contextVersion,
            String responseSchema,
            Duration duration) {
        Timer.builder("viegym.ai.provider.duration")
                .description("AI provider call duration")
                .tag("request_type", safeType(requestType))
                .tag("outcome", safeOutcome(outcome))
                .tag("context_version", safeContextVersion(contextVersion))
                .tag("response_schema", safeResponseSchema(responseSchema))
                .register(registry)
                .record(duration);
        Counter.builder("viegym.ai.provider.calls")
                .tag("request_type", safeType(requestType))
                .tag("outcome", safeOutcome(outcome))
                .tag("context_version", safeContextVersion(contextVersion))
                .tag("response_schema", safeResponseSchema(responseSchema))
                .register(registry)
                .increment();
    }

    public void recordRolloutDecision(
            String capability, boolean v2Enabled, int configuredPercentage) {
        Counter.builder("viegym.ai.rollout.decisions")
                .description("Effective AI v1/v2 rollout decisions")
                .tag("capability", safeCapability(capability))
                .tag("version", v2Enabled ? "V2" : "V1")
                .tag("configured_traffic", safeTraffic(configuredPercentage))
                .register(registry)
                .increment();
    }

    public void recordFallback(String requestType) {
        recordFallback(requestType, null);
    }

    public void recordFallback(String requestType, String responseSchema) {
        Counter.builder("viegym.ai.fallbacks")
                .tag("request_type", safeType(requestType))
                .tag("response_schema", safeResponseSchema(responseSchema))
                .register(registry)
                .increment();
    }

    public void recordPersonalization(String requestType, boolean personalized) {
        Counter.builder("viegym.ai.personalization.mode")
                .tag("request_type", safeType(requestType))
                .tag("mode", personalized ? "PERSONALIZED" : "GENERAL")
                .register(registry)
                .increment();
    }

    public void recordRecommendationAction(String action) {
        Counter.builder("viegym.ai.recommendation.actions")
                .tag("action", "DISMISS".equals(action) ? "DISMISS" : "APPLY")
                .register(registry)
                .increment();
    }

    public void recordContextShadow(
            String requestType,
            int v1Bytes,
            int v2Bytes,
            String completeness,
            Duration buildDuration) {
        String type = safeType(requestType);
        DistributionSummary.builder("viegym.ai.context.shadow.bytes")
                .tag("request_type", type)
                .tag("version", "context-v1")
                .register(registry)
                .record(v1Bytes);
        DistributionSummary.builder("viegym.ai.context.shadow.bytes")
                .tag("request_type", type)
                .tag("version", "context-v2")
                .register(registry)
                .record(v2Bytes);
        Counter.builder("viegym.ai.context.shadow.builds")
                .tag("request_type", type)
                .tag("completeness", safeCompleteness(completeness))
                .register(registry)
                .increment();
        Timer.builder("viegym.ai.context.shadow.build.duration")
                .tag("request_type", type)
                .register(registry)
                .record(buildDuration);
    }

    public void recordContextShadowFailure(String requestType) {
        registry.counter("viegym.ai.context.shadow.failures", "request_type", safeType(requestType))
                .increment();
    }

    public void recordCandidateRanking(
            String requestType, String version, double topOverlap, int candidateCount) {
        String type = safeType(requestType);
        DistributionSummary.builder("viegym.ai.candidate.ranking.overlap")
                .tag("request_type", type)
                .tag("version", "candidate-ranking-v2")
                .register(registry)
                .record(Math.max(0, Math.min(1, topOverlap)));
        DistributionSummary.builder("viegym.ai.candidate.ranking.count")
                .tag("request_type", type)
                .tag("version", "candidate-ranking-v2")
                .register(registry)
                .record(Math.max(0, candidateCount));
    }

    private static String safeType(String value) {
        return switch (value == null ? "" : value) {
            case "CHAT", "DAILY_RECOMMENDATION", "WORKOUT_PLAN", "MEAL_PLAN" -> value;
            default -> "UNKNOWN";
        };
    }

    private static String safeOutcome(String value) {
        return "SUCCESS".equals(value) ? "SUCCESS" : "FAILURE";
    }

    private static String safeCompleteness(String value) {
        return switch (value == null ? "" : value) {
            case "READY", "PARTIAL", "NEEDS_INPUT" -> value;
            default -> "UNKNOWN";
        };
    }

    private static String safeContextVersion(String value) {
        return switch (value == null ? "" : value) {
            case "context-v1", "context-v2" -> value;
            default -> "UNKNOWN";
        };
    }

    private static String safeResponseSchema(String value) {
        return switch (value == null ? "" : value) {
            case "chat-v1", "chat-v2" -> value;
            default -> "UNKNOWN";
        };
    }

    private static String safeCapability(String value) {
        return switch (value == null ? "" : value) {
            case "CONTEXT_V2",
                            "READINESS",
                            "WORKOUT_RANKING_V2",
                            "STRUCTURED_CHAT",
                            "ADAPTIVE_WORKOUT_PLAN_V2",
                            "NUTRITION_ADAPTATION" ->
                    value;
            default -> "UNKNOWN";
        };
    }

    private static String safeTraffic(int percentage) {
        return switch (percentage) {
            case 0, 5, 25, 50, 100 -> Integer.toString(percentage);
            default -> "CUSTOM";
        };
    }
}
