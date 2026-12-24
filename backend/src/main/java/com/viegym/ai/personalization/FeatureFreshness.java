package com.viegym.ai.personalization;

import java.time.OffsetDateTime;

public record FeatureFreshness(State state, OffsetDateTime observedAt, Long ageDays) {
    public enum State {
        FRESH,
        STALE,
        MISSING
    }

    public static FeatureFreshness missing() {
        return new FeatureFreshness(State.MISSING, null, null);
    }
}
