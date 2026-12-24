package com.viegym.ai.personalization;

import com.viegym.common.error.ApiErrorCode;
import com.viegym.common.error.ApiException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

@Service
public class PersonalizationFeatureService {
    private final Map<String, FeatureCalculator<?>> calculators;

    public PersonalizationFeatureService(List<FeatureCalculator<?>> calculators) {
        this.calculators =
                calculators.stream()
                        .collect(
                                Collectors.toUnmodifiableMap(
                                        FeatureCalculator::key, Function.identity()));
    }

    public PersonalizationFeatureRequest request(
            long userId, String purpose, LocalDate asOfDate, ZoneId timezone) {
        return new PersonalizationFeatureRequest(userId, purpose, asOfDate, timezone);
    }

    public FeatureValue<?> get(PersonalizationFeatureRequest request, String key) {
        return request.cache().computeIfAbsent(key, ignored -> calculate(request, key));
    }

    @SuppressWarnings("unchecked")
    public <T> FeatureValue<T> get(
            PersonalizationFeatureRequest request, String key, Class<T> valueType) {
        FeatureValue<?> feature = get(request, key);
        if (feature.value() != null && !valueType.isInstance(feature.value())) {
            throw new ApiException(
                    ApiErrorCode.INTERNAL_ERROR, "Personalization feature type mismatch: " + key);
        }
        return (FeatureValue<T>) feature;
    }

    public Map<String, String> versions(PersonalizationFeatureRequest request) {
        Map<String, String> result = new LinkedHashMap<>();
        calculators.keySet().stream()
                .sorted()
                .forEach(key -> result.put(key, get(request, key).version()));
        return result;
    }

    public Map<String, String> states(PersonalizationFeatureRequest request) {
        Map<String, String> result = new LinkedHashMap<>();
        calculators.keySet().stream()
                .sorted()
                .forEach(key -> result.put(key, get(request, key).confidence().name()));
        return result;
    }

    private FeatureValue<?> calculate(PersonalizationFeatureRequest request, String key) {
        FeatureCalculator<?> calculator = calculators.get(key);
        if (calculator == null) {
            throw new ApiException(ApiErrorCode.INTERNAL_ERROR, "Unknown personalization feature: " + key);
        }
        return calculator.calculate(request);
    }
}
