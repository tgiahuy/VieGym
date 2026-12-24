package com.viegym.readiness.api;

public record ReadinessUpsertResponse(boolean created, ReadinessCheckinResponse checkin) {}
