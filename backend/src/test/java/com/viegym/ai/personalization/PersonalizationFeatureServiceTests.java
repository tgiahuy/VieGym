package com.viegym.ai.personalization;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class PersonalizationFeatureServiceTests {
    @Test
    void requestCacheCalculatesEachFeatureOnlyOnceAndKeepsVersionedSnapshot() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        FeatureCalculator<Map<String, Object>> calculator =
                new FeatureCalculator<>() {
                    @Override
                    public String key() {
                        return "testFeature";
                    }

                    @Override
                    public String version() {
                        return "test-v2";
                    }

                    @Override
                    public FeatureValue<Map<String, Object>> calculate(
                            PersonalizationFeatureRequest request) {
                        calls.incrementAndGet();
                        return new FeatureValue<>(
                                key(),
                                Map.of("score", 42),
                                3,
                                version(),
                                new FeatureFreshness(
                                        FeatureFreshness.State.FRESH,
                                        OffsetDateTime.parse("2026-12-23T08:00:00Z"),
                                        0L),
                                FeatureConfidence.HIGH,
                                new FeatureProvenance("test_table", List.of("score")),
                                List.of(PersonalizationEvidence.of("TEST_EVIDENCE")));
                    }
                };
        PersonalizationFeatureService service =
                new PersonalizationFeatureService(List.of(calculator));
        PersonalizationFeatureRequest request =
                service.request(
                        7L,
                        "WORKOUT_PLAN",
                        LocalDate.parse("2026-12-23"),
                        ZoneId.of("Asia/Ho_Chi_Minh"));

        FeatureValue<?> first = service.get(request, "testFeature");
        FeatureValue<?> second = service.get(request, "testFeature");
        Map<String, String> versions = service.versions(request);
        Map<String, String> states = service.states(request);

        assertThat(second).isSameAs(first);
        assertThat(calls).hasValue(1);
        assertThat(versions).containsEntry("testFeature", "test-v2");
        assertThat(states).containsEntry("testFeature", "HIGH");

        ObjectMapper mapper =
                new ObjectMapper()
                        .findAndRegisterModules()
                        .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        byte[] serialized = mapper.writeValueAsBytes(first);
        assertThat(new String(serialized, java.nio.charset.StandardCharsets.UTF_8))
                .contains("\"sampleSize\":3", "\"version\":\"test-v2\"")
                .contains("\"observedAt\":\"2026-12-23T08:00:00Z\"");
        assertThat(serialized.length).isLessThan(2048);
    }

    @Test
    void emptyDatasetIsRepresentedAsInsufficientInsteadOfThrowing() {
        FeatureCalculator<Map<String, Object>> empty =
                new FeatureCalculator<>() {
                    @Override
                    public String key() {
                        return "emptyFeature";
                    }

                    @Override
                    public String version() {
                        return "empty-v1";
                    }

                    @Override
                    public FeatureValue<Map<String, Object>> calculate(
                            PersonalizationFeatureRequest request) {
                        return FeatureValue.insufficient(
                                key(),
                                version(),
                                new FeatureProvenance("empty_table", List.of()),
                                "EMPTY_INSUFFICIENT_DATA");
                    }
                };
        PersonalizationFeatureService service = new PersonalizationFeatureService(List.of(empty));
        PersonalizationFeatureRequest request =
                service.request(1L, "CHAT", LocalDate.now(), ZoneId.of("UTC"));

        FeatureValue<?> value = service.get(request, "emptyFeature");

        assertThat(value.sufficient()).isFalse();
        assertThat(value.sampleSize()).isZero();
        assertThat(value.confidence()).isEqualTo(FeatureConfidence.INSUFFICIENT);
        assertThat(value.evidence().getFirst().code()).isEqualTo("EMPTY_INSUFFICIENT_DATA");
    }
}
