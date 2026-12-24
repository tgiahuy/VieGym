package com.viegym.ai.infrastructure;

import java.util.List;
import java.util.Map;

public interface AiProviderClient {
    ProviderResponse generate(ProviderRequest request);

    default ProviderStatus status() {
        return new ProviderStatus("unknown", "unknown", false);
    }

    record ProviderRequest(
            String correlationId,
            String requestType,
            String promptVersion,
            String renderedPrompt,
            Map<String, Object> context,
            Map<String, Object> candidates,
            List<Map<String, String>> messages,
            List<String> allowedActions,
            String responseSchemaVersion) {
        public ProviderRequest(
                String correlationId,
                String requestType,
                String promptVersion,
                String renderedPrompt,
                Map<String, Object> context,
                Map<String, Object> candidates,
                List<Map<String, String>> messages,
                List<String> allowedActions) {
            this(
                    correlationId,
                    requestType,
                    promptVersion,
                    renderedPrompt,
                    context,
                    candidates,
                    messages,
                    allowedActions,
                    null);
        }
    }

    record ProviderResponse(
            String correlationId,
            String content,
            String safetyLevel,
            List<Map<String, Object>> items,
            Map<String, Object> plan,
            Map<String, Object> providerMetadata,
            Map<String, Object> assistantPayload) {
        public ProviderResponse(
                String correlationId,
                String content,
                String safetyLevel,
                List<Map<String, Object>> items,
                Map<String, Object> plan,
                Map<String, Object> providerMetadata) {
            this(
                    correlationId,
                    content,
                    safetyLevel,
                    items,
                    plan,
                    providerMetadata,
                    null);
        }
    }

    record ProviderStatus(String provider, String model, boolean reachable) {}
}
