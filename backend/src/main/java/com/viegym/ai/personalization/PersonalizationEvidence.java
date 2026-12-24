package com.viegym.ai.personalization;

import java.util.Map;

public record PersonalizationEvidence(String code, Map<String, Object> attributes) {
    public PersonalizationEvidence {
        attributes = attributes == null ? Map.of() : Map.copyOf(attributes);
    }

    public static PersonalizationEvidence of(String code) {
        return new PersonalizationEvidence(code, Map.of());
    }
}
