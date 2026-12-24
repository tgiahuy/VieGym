package com.viegym.ai;

import static org.assertj.core.api.Assertions.assertThat;

import com.viegym.ai.application.AiTelemetry;
import com.viegym.ai.infrastructure.AiProviderClient.ProviderRequest;
import com.viegym.ai.infrastructure.HttpAiProviderClient;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.MockClientHttpResponse;
import org.springframework.web.client.RestClient;

class AiTelemetryTests {

    @Test
    void recordsOnlyLowCardinalityAiMetrics() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        AiTelemetry telemetry = new AiTelemetry(registry);

        telemetry.recordProviderCall("CHAT", "SUCCESS", "context-v2", Duration.ofMillis(25));
        telemetry.recordFallback("WORKOUT_PLAN");
        telemetry.recordPersonalization("CHAT", true);
        telemetry.recordRecommendationAction("DISMISS");
        telemetry.recordCandidateRanking("WORKOUT_PLAN", "candidate-ranking-v2-rules-1", 0.75, 12);
        telemetry.recordRolloutDecision("STRUCTURED_CHAT", true, 5);

        assertThat(
                        registry.get("viegym.ai.provider.calls")
                                .tag("request_type", "CHAT")
                                .tag("outcome", "SUCCESS")
                                .tag("context_version", "context-v2")
                                .counter()
                                .count())
                .isEqualTo(1);
        assertThat(
                        registry.get("viegym.ai.fallbacks")
                                .tag("request_type", "WORKOUT_PLAN")
                                .counter()
                                .count())
                .isEqualTo(1);
        assertThat(
                        registry.get("viegym.ai.personalization.mode")
                                .tag("mode", "PERSONALIZED")
                                .counter()
                                .count())
                .isEqualTo(1);
        assertThat(
                        registry.get("viegym.ai.recommendation.actions")
                                .tag("action", "DISMISS")
                                .counter()
                                .count())
                .isEqualTo(1);
        assertThat(
                        registry.get("viegym.ai.candidate.ranking.overlap")
                                .tag("request_type", "WORKOUT_PLAN")
                                .summary()
                                .totalAmount())
                .isEqualTo(0.75);
        assertThat(
                        registry.get("viegym.ai.rollout.decisions")
                                .tag("capability", "STRUCTURED_CHAT")
                                .tag("version", "V2")
                                .tag("configured_traffic", "5")
                                .counter()
                                .count())
                .isEqualTo(1);
    }

    @Test
    void providerFailuresDistinguishChatSchemasAndDoNotDuplicateApplicationFallbacks() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        var builder =
                RestClient.builder()
                        .requestInterceptor(
                                (request, body, execution) -> {
                                    var response =
                                            new MockClientHttpResponse(
                                                    """
                                                    {"providerMetadata":{"fallback":true}}
                                                    """
                                                            .getBytes(StandardCharsets.UTF_8),
                                                    HttpStatus.OK);
                                    response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
                                    return response;
                                });
        var client =
                new HttpAiProviderClient(builder, "http://localhost", "test", 100, 100,
                        new AiTelemetry(registry));

        for (String responseSchema : List.of("chat-v1", "chat-v2")) {
            client.generate(
                    new ProviderRequest("test", "CHAT", "v1", "test",
                            Map.of("contextVersion", "context-v1"), Map.of(), List.of(), List.of(),
                            responseSchema));
            assertThat(registry.get("viegym.ai.provider.calls")
                            .tags("request_type", "CHAT", "outcome", "FAILURE",
                                    "context_version", "context-v1", "response_schema", responseSchema)
                            .counter().count())
                    .isEqualTo(1);
        }
        assertThat(registry.find("viegym.ai.fallbacks").tag("request_type", "CHAT").counter())
                .isNull();
        assertThat(registry.find("viegym.ai.fallbacks").tag("request_type", "MEAL_PLAN").counter())
                .isNull();
        AiTelemetry telemetry = new AiTelemetry(registry);
        telemetry.recordFallback("CHAT", "chat-v2");
        assertThat(registry.get("viegym.ai.fallbacks")
                        .tags("request_type", "CHAT", "response_schema", "chat-v2").counter().count())
                .isEqualTo(1);
    }

    @Test
    void normalizesUnknownTags() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        AiTelemetry telemetry = new AiTelemetry(registry);

        telemetry.recordProviderCall("user-controlled-value", "other", Duration.ZERO);
        telemetry.recordRolloutDecision("user-controlled-value", true, 7);

        assertThat(
                        registry.get("viegym.ai.provider.calls")
                                .tag("request_type", "UNKNOWN")
                                .tag("outcome", "FAILURE")
                                .counter()
                                .count())
                .isEqualTo(1);
        assertThat(
                        registry.get("viegym.ai.rollout.decisions")
                                .tag("capability", "UNKNOWN")
                                .tag("configured_traffic", "CUSTOM")
                                .counter()
                                .count())
                .isEqualTo(1);
    }
}
