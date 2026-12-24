package com.viegym.ai.application;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** Runtime kill switches for incremental AI personalization migrations. */
@Component
@ConfigurationProperties(prefix = "ai.features")
public class AiFeatureFlags {
    private static final String PERSONALIZATION_COHORT = "personalization-v2";

    private boolean contextV2Enabled;
    private boolean contextV2ShadowEnabled;
    private boolean readinessEnabled;
    private boolean structuredChatEnabled;
    private boolean workoutRankingV2Enabled;
    private boolean adaptiveWorkoutPlanV2Enabled;
    private boolean nutritionAdaptationEnabled;
    private int rolloutPercentage = 100;

    public boolean isContextV2Enabled() {
        return contextV2Enabled;
    }

    public void setContextV2Enabled(boolean contextV2Enabled) {
        this.contextV2Enabled = contextV2Enabled;
    }

    public boolean isContextV2ShadowEnabled() {
        return contextV2ShadowEnabled;
    }

    public void setContextV2ShadowEnabled(boolean contextV2ShadowEnabled) {
        this.contextV2ShadowEnabled = contextV2ShadowEnabled;
    }

    public boolean isReadinessEnabled() {
        return readinessEnabled;
    }

    public void setReadinessEnabled(boolean readinessEnabled) {
        this.readinessEnabled = readinessEnabled;
    }

    public boolean isStructuredChatEnabled() {
        return structuredChatEnabled;
    }

    public void setStructuredChatEnabled(boolean structuredChatEnabled) {
        this.structuredChatEnabled = structuredChatEnabled;
    }

    public boolean isWorkoutRankingV2Enabled() {
        return workoutRankingV2Enabled;
    }

    public void setWorkoutRankingV2Enabled(boolean workoutRankingV2Enabled) {
        this.workoutRankingV2Enabled = workoutRankingV2Enabled;
    }

    public boolean isAdaptiveWorkoutPlanV2Enabled() {
        return adaptiveWorkoutPlanV2Enabled;
    }

    public void setAdaptiveWorkoutPlanV2Enabled(boolean adaptiveWorkoutPlanV2Enabled) {
        this.adaptiveWorkoutPlanV2Enabled = adaptiveWorkoutPlanV2Enabled;
    }

    public boolean isNutritionAdaptationEnabled() {
        return nutritionAdaptationEnabled;
    }

    public void setNutritionAdaptationEnabled(boolean nutritionAdaptationEnabled) {
        this.nutritionAdaptationEnabled = nutritionAdaptationEnabled;
    }

    public int getRolloutPercentage() {
        return rolloutPercentage;
    }

    public void setRolloutPercentage(int rolloutPercentage) {
        if (rolloutPercentage < 0 || rolloutPercentage > 100) {
            throw new IllegalArgumentException("AI personalization rollout percentage must be 0-100");
        }
        this.rolloutPercentage = rolloutPercentage;
    }

    public boolean isContextV2EnabledFor(Long userId) {
        return enabledForUser(contextV2Enabled, userId);
    }

    public boolean isReadinessEnabledFor(Long userId) {
        return enabledForUser(readinessEnabled, userId);
    }

    public boolean isStructuredChatEnabledFor(Long userId) {
        return enabledForUser(structuredChatEnabled, userId);
    }

    public boolean isWorkoutRankingV2EnabledFor(Long userId) {
        return enabledForUser(workoutRankingV2Enabled, userId);
    }

    public boolean isAdaptiveWorkoutPlanV2EnabledFor(Long userId) {
        return enabledForUser(adaptiveWorkoutPlanV2Enabled, userId);
    }

    public boolean isNutritionAdaptationEnabledFor(Long userId) {
        return enabledForUser(nutritionAdaptationEnabled, userId);
    }

    private boolean enabledForUser(boolean enabled, Long userId) {
        if (!enabled || rolloutPercentage == 0 || userId == null) return false;
        if (rolloutPercentage == 100) return true;
        int bucket =
                Math.floorMod(
                        31 * PERSONALIZATION_COHORT.hashCode() + Long.hashCode(userId), 100);
        return bucket < rolloutPercentage;
    }
}
