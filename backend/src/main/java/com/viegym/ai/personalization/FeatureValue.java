package com.viegym.ai.personalization;

import java.util.List;

public record FeatureValue<T>(
        String key,
        T value,
        int sampleSize,
        String version,
        FeatureFreshness freshness,
        FeatureConfidence confidence,
        FeatureProvenance provenance,
        List<PersonalizationEvidence> evidence) {
    public FeatureValue {
        if (sampleSize < 0) throw new IllegalArgumentException("sampleSize must not be negative");
        evidence = evidence == null ? List.of() : List.copyOf(evidence);
    }

    public static <T> FeatureValue<T> insufficient(
            String key, String version, FeatureProvenance provenance, String evidenceCode) {
        return new FeatureValue<>(
                key,
                null,
                0,
                version,
                FeatureFreshness.missing(),
                FeatureConfidence.INSUFFICIENT,
                provenance,
                List.of(PersonalizationEvidence.of(evidenceCode)));
    }

    public boolean sufficient() {
        return confidence != FeatureConfidence.INSUFFICIENT && value != null;
    }
}
