package com.viegym.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.viegym.ai.application.AiFeatureFlags;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;

class AiFeatureFlagsTests {
    @Test
    void rolloutIsDeterministicStickyAndSharedAcrossCapabilities() {
        AiFeatureFlags flags = enabledFlags();
        flags.setRolloutPercentage(5);

        for (long userId = 1; userId <= 500; userId++) {
            boolean expected = flags.isContextV2EnabledFor(userId);
            assertThat(flags.isContextV2EnabledFor(userId)).isEqualTo(expected);
            assertThat(flags.isStructuredChatEnabledFor(userId)).isEqualTo(expected);
            assertThat(flags.isAdaptiveWorkoutPlanV2EnabledFor(userId)).isEqualTo(expected);
            assertThat(flags.isNutritionAdaptationEnabledFor(userId)).isEqualTo(expected);
        }

        long enabled =
                LongStream.rangeClosed(1, 10_000)
                        .filter(flags::isContextV2EnabledFor)
                        .count();
        assertThat(enabled).isBetween(400L, 600L);
    }

    @Test
    void killSwitchAndPercentageBoundariesAreEnforced() {
        AiFeatureFlags flags = enabledFlags();
        flags.setRolloutPercentage(0);
        assertThat(flags.isContextV2EnabledFor(42L)).isFalse();

        flags.setRolloutPercentage(100);
        assertThat(flags.isContextV2EnabledFor(42L)).isTrue();
        assertThat(flags.isContextV2EnabledFor(null)).isFalse();

        flags.setContextV2Enabled(false);
        assertThat(flags.isContextV2EnabledFor(42L)).isFalse();
        assertThatThrownBy(() -> flags.setRolloutPercentage(-1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> flags.setRolloutPercentage(101))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static AiFeatureFlags enabledFlags() {
        AiFeatureFlags flags = new AiFeatureFlags();
        flags.setContextV2Enabled(true);
        flags.setReadinessEnabled(true);
        flags.setStructuredChatEnabled(true);
        flags.setWorkoutRankingV2Enabled(true);
        flags.setAdaptiveWorkoutPlanV2Enabled(true);
        flags.setNutritionAdaptationEnabled(true);
        return flags;
    }
}
