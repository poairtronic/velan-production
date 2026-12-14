package com.velan.production.notification.internal.application;

import com.velan.production.notification.api.domain.EmailMode;
import com.velan.production.notification.api.EmailOutboxStorePort;
import com.velan.production.notification.api.EmailProperties;
import com.velan.production.notification.api.MailGatewayPort;
import com.velan.production.notification.api.NotificationProducerPort;
import com.velan.production.notification.api.NotificationRecipientResolverPort;
import com.velan.production.notification.api.domain.NotificationEventType;
import com.velan.production.notification.api.domain.NotificationPriority;
import com.velan.production.shared.storage.FileStoragePort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

@Service
public class EmailOutboxDispatcher {

    private static final Logger log = LoggerFactory.getLogger(EmailOutboxDispatcher.class);
    private static final int MAX_ERROR_LENGTH = 500;
    private static final String XLSX_CONTENT_TYPE =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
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
    private final FileStoragePort fileStorage;
    private final NotificationProducerPort notificationProducer;

    public EmailOutboxDispatcher(
            EmailOutboxStorePort store,
            MailGatewayPort mailGateway,
            EmailProperties properties,
            ObjectProvider<PlatformTransactionManager> txManagerProvider,
            ObjectProvider<Clock> clockProvider) {
        this(store, mailGateway, properties, txManagerProvider, clockProvider, null, null);
    }

    @Autowired
    public EmailOutboxDispatcher(
            EmailOutboxStorePort store,
            MailGatewayPort mailGateway,
            EmailProperties properties,
            ObjectProvider<PlatformTransactionManager> txManagerProvider,
            ObjectProvider<Clock> clockProvider,
            ObjectProvider<FileStoragePort> fileStorageProvider,
            ObjectProvider<NotificationProducerPort> notificationProducerProvider) {
        this.store = store;
        this.mailGateway = mailGateway;
        this.properties = properties != null ? properties : EmailProperties.defaults();
        PlatformTransactionManager txManager = txManagerProvider != null ? txManagerProvider.getIfAvailable() : null;
        this.txTemplate = txManager != null ? new TransactionTemplate(txManager) : null;
        this.clock = clockProvider != null ? clockProvider.getIfAvailable(Clock::systemUTC) : Clock.systemUTC();
        this.fileStorage = fileStorageProvider != null ? fileStorageProvider.getIfAvailable() : null;
        this.notificationProducer = notificationProducerProvider != null
                ? notificationProducerProvider.getIfAvailable()
                : null;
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
            if (row.attachmentStorageKey() != null && !row.attachmentStorageKey().isBlank()) {
                if (fileStorage == null) {
                    result = MailGatewayPort.MailSendResult.permanent("FileStoragePort is not configured for attachment");
                } else {
                    byte[] bytes;
                    try (InputStream in = fileStorage.get(row.attachmentStorageKey())) {
                        bytes = in.readAllBytes();
                    }
                    String filename = row.attachmentFilename() != null && !row.attachmentFilename().isBlank()
                            ? row.attachmentFilename()
                            : "daily-report.xlsx";
                    result = mailGateway.sendWithAttachment(
                            row.toEmail(), row.subject(), row.body(), filename, bytes, XLSX_CONTENT_TYPE);
                }
            } else {
                result = mailGateway.send(row.toEmail(), row.subject(), row.body());
            }
        } catch (IOException ex) {
            result = MailGatewayPort.MailSendResult.retryable("Failed to read attachment: " + ex.getMessage());
        } catch (RuntimeException ex) {
            result = MailGatewayPort.MailSendResult.ambiguous("Unexpected mail gateway exception: " + ex.getMessage());
        }

        Instant now = Instant.now(clock);
        MailGatewayPort.MailSendResult finalResult = result;
        boolean deadLettered = Boolean.TRUE.equals(txTemplate.execute(status -> {
            switch (finalResult.outcome()) {
                case SENT -> {
                    store.markSent(row.id(), now);
                    return false;
                }
                case RETRYABLE_FAILURE -> {
                    String err = truncate(finalResult.errorMessage());
                    int retryIndex = row.attempts() - 1;
                    if (retryIndex >= 0 && retryIndex < RETRY_DELAYS.size()) {
                        Instant nextAttempt = now.plus(RETRY_DELAYS.get(retryIndex));
                        store.scheduleRetry(row.id(), row.attempts(), nextAttempt, err, now);
                        return false;
                    } else {
                        store.markDeadLetter(row.id(), row.attempts(), err, now);
                        return true;
                    }
                }
                case PERMANENT_FAILURE -> {
                    store.markDeadLetter(row.id(), row.attempts(), truncate(finalResult.errorMessage()), now);
                    return true;
                }
                case AMBIGUOUS -> {
                    store.markAmbiguous(row.id(), row.attempts(), truncate(finalResult.errorMessage()), now);
                    return false;
                }
            }
            return false;
        }));
        if (deadLettered && row.reportDate() != null && notificationProducer != null) {
            notificationProducer.publish(new NotificationProducerPort.NotificationCommand(
                    NotificationEventType.ECR_DELIVERY_FAILED,
                    NotificationPriority.HIGH,
                    "Daily 9 AM report email failed permanently for " + row.reportDate(),
                    "Recipient: " + row.toEmail() + " - " + truncate(finalResult.errorMessage()),
                    "DAILY_REPORT_EMAIL",
                    row.id(),
                    "daily-report-email-failed:" + row.reportDate() + ":" + row.toEmail(),
                    Map.of("reportDate", row.reportDate().toString(), "toEmail", row.toEmail()),
                    new NotificationRecipientResolverPort.RecipientScope(null, null, null)));
        }
    }

    private static String truncate(String msg) {
        if (msg == null) {
            return null;
        }
        return msg.length() <= MAX_ERROR_LENGTH ? msg : msg.substring(0, MAX_ERROR_LENGTH);
    }
}
