package com.viegym.ai.personalization;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.Map;

public final class PersonalizationFeatureRequest {
    private final long userId;
    private final String purpose;
    private final LocalDate asOfDate;
    private final ZoneId timezone;
    private final Map<String, FeatureValue<?>> cache = new HashMap<>();

    public PersonalizationFeatureRequest(
            long userId, String purpose, LocalDate asOfDate, ZoneId timezone) {
        this.userId = userId;
        this.purpose = purpose;
        this.asOfDate = asOfDate;
        this.timezone = timezone;
    }

    public long userId() {
        return userId;
    }

    public String purpose() {
        return purpose;
    }

    public LocalDate asOfDate() {
        return asOfDate;
    }

    public ZoneId timezone() {
        return timezone;
    }

    Map<String, FeatureValue<?>> cache() {
        return cache;
    }
}
