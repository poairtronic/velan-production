package com.velan.production.integration.internal.application;

import com.velan.production.integration.api.EcrExceptionPayload;
import com.velan.production.integration.api.EcrGateway;
import com.velan.production.integration.api.EcrDeliveryFailedEvent;
import com.velan.production.integration.api.EcrReportDelivered;
import com.velan.production.integration.api.EcrSendResult;
import com.velan.production.integration.api.domain.EcrConnectorMode;
import com.velan.production.integration.internal.domain.EcrOutboxStore;
import com.velan.production.integration.internal.domain.OutboxEvent;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * Dispatches pending/retryable ECR outbox events outside any database transaction,
 * enforces {@code BR-062} (never auto-retries ambiguous timeouts), recovers stale
 * {@code IN_FLIGHT} rows, and publishes {@link EcrReportDelivered} after commit.
 */
@Service
public class EcrOutboxDispatcher {

    private static final Logger log = LoggerFactory.getLogger(EcrOutboxDispatcher.class);
    private static final int MAX_ERROR_LENGTH = 500;

    private final EcrOutboxStore store;
    private final EcrGateway ecrGateway;
    private final EcrDispatchConfigPort configPort;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate txTemplate;
    private final ApplicationEventPublisher eventPublisher;
    private final Clock clock;

    public EcrOutboxDispatcher(
            EcrOutboxStore store,
            EcrGateway ecrGateway,
            EcrDispatchConfigPort configPort,
            ObjectMapper objectMapper,
            ObjectProvider<PlatformTransactionManager> transactionManagerProvider,
            ApplicationEventPublisher eventPublisher,
            ObjectProvider<Clock> clockProvider) {
        this.store = Objects.requireNonNull(store, "store must not be null");
        this.ecrGateway = Objects.requireNonNull(ecrGateway, "ecrGateway must not be null");
        this.configPort = Objects.requireNonNull(configPort, "configPort must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        PlatformTransactionManager txManager = transactionManagerProvider != null
                ? transactionManagerProvider.getIfAvailable()
                : null;
        this.txTemplate = txManager != null ? new TransactionTemplate(txManager) : null;
        this.eventPublisher = Objects.requireNonNull(eventPublisher, "eventPublisher must not be null");
        this.clock = clockProvider.getIfAvailable(Clock::systemUTC);
    }

    /**
     * Executes one stale-recovery + batch-dispatch cycle.
     * No-ops when {@code app.integration.ecr} is {@code DISABLED}.
     *
     * @return number of outbox events claimed and processed in this cycle
     */
    public int runOnce() {
        if (configPort.effectiveMode() == EcrConnectorMode.DISABLED) {
            return 0;
        }
        if (txTemplate == null) {
            throw new IllegalStateException("PlatformTransactionManager is not available");
        }

        Instant now = Instant.now(clock);
        Duration staleThreshold = configPort.staleInFlightAfter();
        Instant staleBefore = now.minus(staleThreshold);
        int recovered = txTemplate.execute(status -> store.recoverStaleInFlight(
                staleBefore, "Stale IN_FLIGHT exceeded " + staleThreshold));
        if (recovered > 0) {
            log.warn("Recovered {} stale IN_FLIGHT ECR outbox event(s) to AMBIGUOUS_TIMEOUT", recovered);
        }

        List<OutboxEvent> batch = txTemplate.execute(
                status -> store.claimBatch(configPort.batchSize(), now));
        if (batch == null || batch.isEmpty()) {
            return 0;
        }

        for (OutboxEvent event : batch) {
            processSingleEvent(event);
        }
        return batch.size();
    }

    private void processSingleEvent(OutboxEvent event) {
        EcrExceptionPayload payload;
        try {
            payload = objectMapper.readValue(event.payloadJson(), EcrExceptionPayload.class);
            configPort.validatePayload(payload);
        } catch (Exception ex) {
            String err = truncateError("Unreadable or unmappable ECR payload: " + ex.getMessage());
            log.warn("Dead-lettering ECR outbox event id={} without calling ECR: {}", event.id(), err);
            txTemplate.executeWithoutResult(status -> store.update(event.markDeadLetter(null, err)));
            return;
        }

        EcrSendResult result;
        try {
            // Strictly outside any database transaction
            result = ecrGateway.dispatch(payload, event.id());
        } catch (RuntimeException ex) {
            String err = truncateError("Unexpected gateway exception: " + ex.getMessage());
            log.error("ECR gateway threw unexpected exception for outbox id={}", event.id(), ex);
            result = EcrSendResult.ambiguousTimeout(null, err);
        }

        applyOutcome(event, result);
    }

    private void applyOutcome(OutboxEvent event, EcrSendResult result) {
        Instant now = Instant.now(clock);
        txTemplate.executeWithoutResult(status -> {
            switch (result.outcome()) {
                case SENT -> {
                    OutboxEvent published = event.publish(
                            now, result.ack().ecrReference(), result.ack().reportId());
                    store.update(published);
                    publishAfterCommit(new EcrReportDelivered(
                            published.id(),
                            published.aggregateType(),
                            published.aggregateId(),
                            published.scId(),
                            published.ecrReportNumber(),
                            published.ecrReportId(),
                            published.sentAt(),
                            false));
                }
                case RETRYABLE_FAILURE -> {
                    List<Duration> delays = configPort.retryDelays();
                    String err = truncateError(result.message());
                    if (event.attempts() < delays.size()) {
                        Duration delay = delays.get(event.attempts());
                        store.update(event.scheduleRetry(now.plus(delay), result.httpStatus(), err));
                    } else {
                        store.update(event.markDeadLetter(result.httpStatus(), err));
                        eventPublisher.publishEvent(new EcrDeliveryFailedEvent(event.id(), "DEAD_LETTER", null));
                    }
                }
                case AMBIGUOUS_TIMEOUT -> {
                    store.update(event.markAmbiguousTimeout(result.httpStatus(), truncateError(result.message())));
                    eventPublisher.publishEvent(new EcrDeliveryFailedEvent(event.id(), "AMBIGUOUS_TIMEOUT", null));
                }
                case FATAL -> {
                    store.update(event.markDeadLetter(result.httpStatus(), truncateError(result.message())));
                    eventPublisher.publishEvent(new EcrDeliveryFailedEvent(event.id(), "DEAD_LETTER", null));
                }
                case DISABLED -> store.update(event.releaseFromDisabled());
            }
        });
    }

    void publishAfterCommit(EcrReportDelivered delivered) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    eventPublisher.publishEvent(delivered);
                }
            });
        } else {
            eventPublisher.publishEvent(delivered);
        }
    }

    private static String truncateError(String msg) {
        if (msg == null || msg.isBlank()) {
            return "Unknown ECR dispatch error";
        }
        String trimmed = msg.trim();
        if (trimmed.length() <= MAX_ERROR_LENGTH) {
            return trimmed;
        }
        return trimmed.substring(0, MAX_ERROR_LENGTH - 3) + "...";
    }
}
