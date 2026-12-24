package com.viegym.ai.application;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Removes expired, short-lived AI context snapshots in small lock-safe batches. */
@Component
public class AiDataRetentionJob {
    private final JdbcTemplate jdbc;
    private final int batchSize;

    public AiDataRetentionJob(
            JdbcTemplate jdbc,
            @Value("${ai.retention.snapshot-purge-batch-size:500}") int batchSize) {
        this.jdbc = jdbc;
        this.batchSize = Math.max(1, batchSize);
    }

    @Scheduled(fixedDelayString = "${ai.retention.snapshot-purge-interval-ms:900000}")
    public void purgeExpiredSnapshotsOnSchedule() {
        purgeExpiredSnapshots();
    }

    public int purgeExpiredSnapshots() {
        return jdbc.update(
                "with expired as ("
                        + "select id from ai_context_snapshots "
                        + "where expires_at <= current_timestamp "
                        + "order by expires_at, id limit ? for update skip locked"
                        + ") delete from ai_context_snapshots snapshot using expired "
                        + "where snapshot.id = expired.id",
                batchSize);
    }
}
