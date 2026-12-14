package com.velan.production.report;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface DailyReportRunRepository {

    Optional<DailyReportRun> findByReportDate(LocalDate reportDate);

    List<DailyReportRun> findRecentGenerated(int limit, int offset);

    DailyReportRun createOrResetForRetry(LocalDate reportDate);

    void markGenerated(LocalDate reportDate, String storageKey, Instant generatedAt);

    void markFailed(LocalDate reportDate, String lastError);

    default List<DailyReportRun> findExpiredFiles(Instant cutoff) {
        return List.of();
    }

    default void markFileDeleted(LocalDate reportDate, Instant deletedAt) {
    }
}
