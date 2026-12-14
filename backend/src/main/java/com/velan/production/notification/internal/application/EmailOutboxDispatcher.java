package com.velan.production.notification.internal.application;

import com.velan.production.notification.api.domain.EmailMode;
import com.velan.production.notification.api.EmailOutboxStorePort;
import com.velan.production.notification.api.EmailProperties;
import com.velan.production.notification.api.MailGatewayPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

@Service
public class EmailOutboxDispatcher {

    private static final Logger log = LoggerFactory.getLogger(EmailOutboxDispatcher.class);
    private static final int MAX_ERROR_LENGTH = 500;
    private static final List<Duration> RETRY_DELAYS = List.of(
            Duration.ofMinutes(1),
            Duration.ofMinutes(5),
            Duration.ofMinutes(30),
            Duration.ofHours(2)
    );

    private final EmailOutboxStorePort store;
    private final MailGatewayPort mailGateway;
    private final EmailProperties properties;
    private final TransactionTemplate txTemplate;
    private final Clock clock;

    public EmailOutboxDispatcher(
            EmailOutboxStorePort store,
            MailGatewayPort mailGateway,
            EmailProperties properties,
            ObjectProvider<PlatformTransactionManager> txManagerProvider,
            ObjectProvider<Clock> clockProvider) {
        this.store = store;
        this.mailGateway = mailGateway;
        this.properties = properties != null ? properties : EmailProperties.defaults();
        PlatformTransactionManager txManager = txManagerProvider != null ? txManagerProvider.getIfAvailable() : null;
        this.txTemplate = txManager != null ? new TransactionTemplate(txManager) : null;
        this.clock = clockProvider != null ? clockProvider.getIfAvailable(Clock::systemUTC) : Clock.systemUTC();
    }

    public int runOnce() {
        if (properties.mode() == EmailMode.DISABLED) {
            return 0;
        }
        if (txTemplate == null) {
            throw new IllegalStateException("PlatformTransactionManager is not available");
        }

        Instant now = Instant.now(clock);
        Duration staleThreshold = properties.staleInFlightAfter();
        Instant staleBefore = now.minus(staleThreshold);
        int recovered = txTemplate.execute(status -> store.recoverStaleInFlight(
                staleBefore, "Stale IN_FLIGHT exceeded " + staleThreshold, now));
        if (recovered > 0) {
            log.warn("Recovered {} stale IN_FLIGHT email outbox row(s) to AMBIGUOUS", recovered);
        }

        List<EmailOutboxStorePort.EmailOutboxRow> batch = txTemplate.execute(
                status -> store.claimBatch(properties.batchSize(), now));
        if (batch == null || batch.isEmpty()) {
            return 0;
        }

        for (EmailOutboxStorePort.EmailOutboxRow row : batch) {
            processSingleRow(row);
        }
        return batch.size();
    }

    public int cleanupExpired() {
        Instant cutoff = Instant.now(clock).minus(properties.retentionDays(), ChronoUnit.DAYS);
        int deleted = store.deleteOlderThan(cutoff);
        if (deleted > 0) {
            log.info("Deleted {} expired email_outbox row(s) (retentionDays={})", deleted, properties.retentionDays());
        }
        return deleted;
    }

    private void processSingleRow(EmailOutboxStorePort.EmailOutboxRow row) {
        MailGatewayPort.MailSendResult result;
        try {
            result = mailGateway.send(row.toEmail(), row.subject(), row.body());
        } catch (RuntimeException ex) {
            result = MailGatewayPort.MailSendResult.ambiguous("Unexpected mail gateway exception: " + ex.getMessage());
        }

        Instant now = Instant.now(clock);
        MailGatewayPort.MailSendResult finalResult = result;
        txTemplate.executeWithoutResult(status -> {
            switch (finalResult.outcome()) {
                case SENT -> store.markSent(row.id(), now);
                case RETRYABLE_FAILURE -> {
                    String err = truncate(finalResult.errorMessage());
                    int retryIndex = row.attempts() - 1;
                    if (retryIndex >= 0 && retryIndex < RETRY_DELAYS.size()) {
                        Instant nextAttempt = now.plus(RETRY_DELAYS.get(retryIndex));
                        store.scheduleRetry(row.id(), row.attempts(), nextAttempt, err, now);
                    } else {
                        store.markDeadLetter(row.id(), row.attempts(), err, now);
                    }
                }
                case PERMANENT_FAILURE -> store.markDeadLetter(row.id(), row.attempts(), truncate(finalResult.errorMessage()), now);
                case AMBIGUOUS -> store.markAmbiguous(row.id(), row.attempts(), truncate(finalResult.errorMessage()), now);
            }
        });
    }

    private static String truncate(String msg) {
        if (msg == null) {
            return null;
        }
        return msg.length() <= MAX_ERROR_LENGTH ? msg : msg.substring(0, MAX_ERROR_LENGTH);
    }
}
