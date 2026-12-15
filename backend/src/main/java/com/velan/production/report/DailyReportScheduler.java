package com.velan.production.report;

import com.velan.production.report.domain.DailyReportRunStatus;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Optional;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Schedules the daily 09:00 IST report, 09:00-12:00 IST catch-up sweeps, and startup catch-up.
 */
@Component
@ConditionalOnProperty(prefix = "app.scheduling", name = "enabled", havingValue = "true", matchIfMissing = true)
public class DailyReportScheduler {

    static final ZoneId IST = DailyReportWorkbookBuilder.IST;
    static final LocalTime WINDOW_START = LocalTime.of(9, 0);
    static final LocalTime WINDOW_END = LocalTime.of(12, 0);
    static final Duration STALE_PENDING_THRESHOLD = Duration.ofMinutes(10);

    private final DailyReportRunRepository runRepository;
    private final DailyReportGenerationService generationService;
    private final DailyReportEmailService emailService;
    private final Clock clock;

    public DailyReportScheduler(
            DailyReportRunRepository runRepository,
            DailyReportGenerationService generationService,
            DailyReportEmailService emailService,
            Clock clock) {
        this.runRepository = runRepository;
        this.generationService = generationService;
        this.emailService = emailService;
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    @Autowired
    public DailyReportScheduler(
            DailyReportRunRepository runRepository,
            DailyReportGenerationService generationService,
            DailyReportEmailService emailService,
            ObjectProvider<Clock> clockProvider) {
        this(
                runRepository,
                generationService,
                emailService,
                clockProvider != null ? clockProvider.getIfAvailable(Clock::systemUTC) : Clock.systemUTC());
    }

    @Scheduled(cron = "0 0 9 * * *", zone = "Asia/Kolkata")
    @SchedulerLock(name = "dailyReport9am", lockAtMostFor = "PT10M", lockAtLeastFor = "PT30S")
    public void runDaily9Am() {
        Instant now = Instant.now(clock);
        LocalDate todayIst = now.atZone(IST).toLocalDate();
        executeAndEnqueue(todayIst, false, now);
    }

    @Scheduled(cron = "0 */15 9-11 * * *", zone = "Asia/Kolkata")
    @SchedulerLock(name = "dailyReportCatchUp", lockAtMostFor = "PT10M", lockAtLeastFor = "PT30S")
    public void runCatchUpSweep() {
        runCatchUpIfInsideWindow(Instant.now(clock));
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        runCatchUpIfInsideWindow(Instant.now(clock));
    }

    public boolean runCatchUpIfInsideWindow(Instant now) {
        ZonedDateTime istNow = now.atZone(IST);
        LocalTime time = istNow.toLocalTime();
        if (time.isBefore(WINDOW_START) || !time.isBefore(WINDOW_END)) {
            return false;
        }
        LocalDate todayIst = istNow.toLocalDate();
        Optional<DailyReportRun> existing = runRepository.findByReportDate(todayIst);
        if (existing.isPresent()) {
            DailyReportRun run = existing.get();
            if (run.status() == DailyReportRunStatus.GENERATED) {
                return false;
            }
            if (run.status() == DailyReportRunStatus.PENDING
                    && run.updatedAt() != null
                    && !run.updatedAt().isBefore(now.minus(STALE_PENDING_THRESHOLD))) {
                return false;
            }
        }
        executeAndEnqueue(todayIst, false, now);
        return true;
    }

    public DailyReportRun executeAndEnqueue(LocalDate reportDateIst, boolean forceResend, Instant now) {
        DailyReportRun run = generationService.generateForScheduledRun(reportDateIst, now);
        if (run != null && run.status() == DailyReportRunStatus.GENERATED) {
            emailService.enqueueDailyReportEmails(run, forceResend, now);
        }
        return run;
    }
}
