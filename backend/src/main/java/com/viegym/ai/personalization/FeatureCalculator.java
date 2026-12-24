package com.viegym.ai.personalization;

public interface FeatureCalculator<T> {
    String key();

    String version();

    FeatureValue<T> calculate(PersonalizationFeatureRequest request);
}
