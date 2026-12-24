package com.viegym.ai.infrastructure;

import com.viegym.ai.application.AiTelemetry;
import com.viegym.common.error.ApiErrorCode;
import com.viegym.common.error.ApiException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
public class HttpAiProviderClient implements AiProviderClient {
    private final RestClient client;
    private final String token;
    private final AiTelemetry telemetry;

    public HttpAiProviderClient(
            RestClient.Builder builder,
            @Value("${AI_SERVICE_BASE_URL:http://localhost:8000}") String baseUrl,
            @Value("${AI_SERVICE_TOKEN:}") String token,
            @Value("${AI_CONNECT_TIMEOUT_MS:3000}") int connectTimeoutMs,
            @Value("${AI_READ_TIMEOUT_MS:20000}") int readTimeoutMs,
            AiTelemetry telemetry) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(connectTimeoutMs);
        requestFactory.setReadTimeout(readTimeoutMs);
        this.client = builder.baseUrl(baseUrl).requestFactory(requestFactory).build();
        this.token = token;
        this.telemetry = telemetry;
    }

    @Override
    public ProviderResponse generate(ProviderRequest request) {
        long startedAt = System.nanoTime();
        String contextVersion = String.valueOf(request.context().get("contextVersion"));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("schemaVersion", "1.0");
        body.put("correlationId", request.correlationId());
        body.put("requestType", request.requestType());
        body.put("promptVersion", request.promptVersion());
        body.put("renderedPrompt", request.renderedPrompt());
        body.put("context", request.context());
        body.put("candidates", request.candidates());
        body.put("messages", request.messages());
        body.put("allowedActions", request.allowedActions());
        if (request.responseSchemaVersion() != null) {
            body.put("responseSchemaVersion", request.responseSchemaVersion());
        }
        try {
            ProviderResponse response =
                    client.post()
                            .uri("/internal/v1/ai/generate")
                            .header("X-Internal-Token", token)
                            .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                            .body(body)
                            .retrieve()
                            .body(ProviderResponse.class);
            if (response == null) {
                throw new ApiException(
                        ApiErrorCode.AI_OUTPUT_INVALID, "AI service returned an empty response");
            }
            boolean providerFallback =
                    response.providerMetadata() != null
                            && Boolean.TRUE.equals(response.providerMetadata().get("fallback"));
            telemetry.recordProviderCall(
                    request.requestType(),
                    providerFallback ? "FAILURE" : "SUCCESS",
                    contextVersion,
                    request.responseSchemaVersion(),
                    Duration.ofNanos(System.nanoTime() - startedAt));
            // Chat and plan services record their own fallback after validating the response.
            if (providerFallback && "DAILY_RECOMMENDATION".equals(request.requestType())) {
                telemetry.recordFallback(request.requestType());
            }
            return response;
        } catch (ApiException exception) {
            telemetry.recordProviderCall(
                    request.requestType(),
                    "FAILURE",
                    contextVersion,
                    request.responseSchemaVersion(),
                    Duration.ofNanos(System.nanoTime() - startedAt));
            throw exception;
        } catch (RestClientException exception) {
            telemetry.recordProviderCall(
                    request.requestType(),
                    "FAILURE",
                    contextVersion,
                    request.responseSchemaVersion(),
                    Duration.ofNanos(System.nanoTime() - startedAt));
            throw new ApiException(
                    ApiErrorCode.AI_PROVIDER_UNAVAILABLE, "AI service is temporarily unavailable");
        }
    }

    @Override
    public ProviderStatus status() {
        try {
            ProviderStatus response =
                    client.get()
                            .uri("/internal/v1/ai/status")
                            .header("X-Internal-Token", token)
                            .retrieve()
                            .body(ProviderStatus.class);
            return response == null
                    ? new ProviderStatus("unavailable", "unavailable", false)
                    : response;
        } catch (RestClientException exception) {
            return new ProviderStatus("unavailable", "unavailable", false);
        }
    }
}
