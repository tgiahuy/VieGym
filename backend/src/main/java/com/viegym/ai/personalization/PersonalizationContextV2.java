package com.viegym.ai.personalization;

import java.time.OffsetDateTime;
import java.util.Map;

/** Typed, purpose-scoped context built in shadow mode before it is sent to the AI provider. */
public record PersonalizationContextV2(
        String contextVersion,
        String purpose,
        OffsetDateTime asOf,
        String timezone,
        String consentMode,
        Map<String, Object> completeness,
        Map<String, FeatureValue<?>> features) {
    public PersonalizationContextV2 {
        features = Map.copyOf(features);
        completeness = Map.copyOf(completeness);
        if ("DISABLED".equals(consentMode) && !features.isEmpty()) {
            throw new IllegalArgumentException(
                    "Disabled consent must not contain personalization features");
        }
    }
}
