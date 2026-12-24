package com.viegym.ai.personalization;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class WeightTrendCalculator implements FeatureCalculator<Map<String, Object>> {
    public static final String KEY = "weightTrend";
    private static final String VERSION = "weight-trend-v1";
    private static final FeatureProvenance PROVENANCE =
            new FeatureProvenance("weight_logs", List.of("logged_date", "weight_kg"));

    private final JdbcTemplate jdbc;

    public WeightTrendCalculator(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String key() {
        return KEY;
    }

    @Override
    public String version() {
        return VERSION;
    }

    @Override
    public FeatureValue<Map<String, Object>> calculate(PersonalizationFeatureRequest request) {
        List<WeightPoint> raw =
                jdbc.query(
                        """
                        select logged_date, weight_kg, updated_at
                        from weight_logs
                        where user_id = ? and logged_date between ? and ?
                        order by logged_date asc
                        """,
                        this::map,
                        request.userId(),
                        request.asOfDate().minusDays(27),
                        request.asOfDate());
        if (raw.isEmpty()) {
            return FeatureValue.insufficient(
                    KEY, VERSION, PROVENANCE, "WEIGHT_TREND_INSUFFICIENT_DATA");
        }

        List<WeightPoint> accepted = new ArrayList<>();
        int outliers = 0;
        for (WeightPoint point : raw) {
            if (!accepted.isEmpty() && implausible(accepted.getLast().weightKg(), point.weightKg())) {
                outliers++;
            } else {
                accepted.add(point);
            }
        }
        if (accepted.isEmpty()) {
            return FeatureValue.insufficient(
                    KEY, VERSION, PROVENANCE, "WEIGHT_TREND_INSUFFICIENT_DATA");
        }

        WeightPoint current = accepted.getLast();
        BigDecimal change7d = changeSince(accepted, current, request.asOfDate().minusDays(6));
        BigDecimal change28d =
                accepted.size() < 2
                        ? null
                        : current.weightKg().subtract(accepted.getFirst().weightKg());
        long spanDays =
                accepted.size() < 2
                        ? 0
                        : java.time.temporal.ChronoUnit.DAYS.between(
                                accepted.getFirst().date(), current.date());
        BigDecimal weeklyRate =
                change28d == null || spanDays == 0
                        ? null
                        : change28d
                                .multiply(BigDecimal.valueOf(7))
                                .divide(BigDecimal.valueOf(spanDays), 2, RoundingMode.HALF_UP);

        Map<String, Object> value = new LinkedHashMap<>();
        value.put("currentWeightKg", current.weightKg());
        value.put("change7dKg", rounded(change7d));
        value.put("change28dKg", rounded(change28d));
        value.put("weeklyRateKg", weeklyRate);
        value.put("dataPointCount", accepted.size());
        value.put("trendDirection", direction(weeklyRate));
        value.put("outlierCount", outliers);

        List<PersonalizationEvidence> evidence = new ArrayList<>();
        if (accepted.size() < 2) {
            evidence.add(PersonalizationEvidence.of("WEIGHT_TREND_INSUFFICIENT_DATA"));
        }
        if (outliers > 0) {
            evidence.add(
                    new PersonalizationEvidence(
                            "WEIGHT_OUTLIER_EXCLUDED", Map.of("count", outliers)));
        }
        FeatureConfidence confidence =
                accepted.size() >= 14
                        ? FeatureConfidence.HIGH
                        : accepted.size() >= 5
                                ? FeatureConfidence.MEDIUM
                                : FeatureConfidence.LOW;
        OffsetDateTime observedAt =
                current.updatedAt() == null
                        ? current.date().atStartOfDay(request.timezone()).toOffsetDateTime()
                        : current.updatedAt();
        long ageDays =
                Math.max(
                        0,
                        java.time.temporal.ChronoUnit.DAYS.between(
                                current.date(), request.asOfDate()));
        return new FeatureValue<>(
                KEY,
                value,
                accepted.size(),
                VERSION,
                new FeatureFreshness(
                        ageDays <= 14
                                ? FeatureFreshness.State.FRESH
                                : FeatureFreshness.State.STALE,
                        observedAt,
                        ageDays),
                confidence,
                PROVENANCE,
                evidence);
    }

    private WeightPoint map(ResultSet rs, int rowNum) throws SQLException {
        return new WeightPoint(
                rs.getObject("logged_date", LocalDate.class),
                rs.getBigDecimal("weight_kg"),
                rs.getObject("updated_at", OffsetDateTime.class));
    }

    private boolean implausible(BigDecimal previous, BigDecimal current) {
        BigDecimal delta = current.subtract(previous).abs();
        BigDecimal relativeLimit = previous.multiply(new BigDecimal("0.10"));
        BigDecimal limit = relativeLimit.max(new BigDecimal("10.0"));
        return delta.compareTo(limit) > 0;
    }

    private BigDecimal changeSince(
            List<WeightPoint> points, WeightPoint current, LocalDate earliestDate) {
        WeightPoint baseline =
                points.stream().filter(point -> !point.date().isBefore(earliestDate)).findFirst().orElse(null);
        if (baseline == null || baseline == current) return null;
        return current.weightKg().subtract(baseline.weightKg());
    }

    private BigDecimal rounded(BigDecimal value) {
        return value == null ? null : value.setScale(2, RoundingMode.HALF_UP);
    }

    private String direction(BigDecimal weeklyRate) {
        if (weeklyRate == null) return "INSUFFICIENT";
        if (weeklyRate.compareTo(new BigDecimal("0.20")) > 0) return "UP";
        if (weeklyRate.compareTo(new BigDecimal("-0.20")) < 0) return "DOWN";
        return "STABLE";
    }

    private record WeightPoint(
            LocalDate date, BigDecimal weightKg, OffsetDateTime updatedAt) {}
}
