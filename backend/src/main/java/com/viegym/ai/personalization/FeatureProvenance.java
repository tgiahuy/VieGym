package com.viegym.ai.personalization;

import java.util.List;

public record FeatureProvenance(String source, List<String> sourceFields) {
    public FeatureProvenance {
        sourceFields = sourceFields == null ? List.of() : List.copyOf(sourceFields);
    }
}
