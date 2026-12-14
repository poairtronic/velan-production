package com.velan.production.engineering.internal.application;

import com.velan.production.integration.api.StorageDeleteOutboxPort;
import com.velan.production.integration.api.StorageDeleteOutboxPort.StorageDeleteOutboxEvent;
import com.velan.production.shared.storage.FileStoragePort;
import com.velan.production.shared.storage.StorageProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Claims due {@code STORAGE_DELETE} outbox events, executes idempotent storage deletes
 * strictly outside DB transactions, enforces key-prefix and batch time-budget guards,
 * and schedules retries or moves exhausted/invalid events to {@code DEAD_LETTER}.
 */
@Service
public class StorageDeleteDispatcher {

    private static final Logger log = LoggerFactory.getLogger(StorageDeleteDispatcher.class);
    private static final String REQUIRED_KEY_PREFIX = "sc/";
    private static final String DAILY_REPORT_KEY_PREFIX = "reports/daily/";
    private static final int MAX_ERROR_LENGTH = 500;

    private final StorageDeleteOutboxPort store;
    private final FileStoragePort storage;
    private final StorageProperties storageProperties;
    private final StorageCleanupProperties properties;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate txTemplate;
    private final Clock clock;

    @Autowired
    public StorageDeleteDispatcher(
            StorageDeleteOutboxPort store,
            FileStoragePort storage,
            StorageProperties storageProperties,
            StorageCleanupProperties properties,
            ObjectMapper objectMapper,
            ObjectProvider<PlatformTransactionManager> transactionManagerProvider,
            ObjectProvider<Clock> clockProvider) {
        this(
                store,
                storage,
                storageProperties,
                properties,
                objectMapper,
                transactionManagerProvider != null && transactionManagerProvider.getIfAvailable() != null
                        ? new TransactionTemplate(transactionManagerProvider.getIfAvailable())
                        : null,
                clockProvider != null ? clockProvider.getIfAvailable(Clock::systemUTC) : Clock.systemUTC());
    }

    StorageDeleteDispatcher(
            StorageDeleteOutboxPort store,
            FileStoragePort storage,
            StorageProperties storageProperties,
            StorageCleanupProperties properties,
            ObjectMapper objectMapper,
            TransactionTemplate txTemplate,
            Clock clock) {
        this.store = Objects.requireNonNull(store, "store must not be null");
        this.storage = Objects.requireNonNull(storage, "storage must not be null");
        this.storageProperties = Objects.requireNonNull(storageProperties, "storageProperties must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.txTemplate = txTemplate;
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public int runOnce() {
        if (!properties.enabled()
                || "disabled".equalsIgnoreCase(storageProperties.type().trim().toLowerCase(Locale.ROOT))) {
            return 0;
        }
        if (txTemplate == null) {
            throw new IllegalStateException("PlatformTransactionManager is not available");
        }

        Instant now = Instant.now(clock);
        Instant staleBefore = now.minus(properties.staleInFlightAfter());
        Integer recoveredBoxed = txTemplate.execute(status -> store.recoverStaleInFlight(
                staleBefore, now, "Stale IN_FLIGHT exceeded " + properties.staleInFlightAfter()));
        int recovered = recoveredBoxed != null ? recoveredBoxed : 0;

        List<StorageDeleteOutboxEvent> batch = txTemplate.execute(
                status -> store.claimBatch(properties.batchSize(), now));
        if (batch == null || batch.isEmpty()) {
            if (recovered > 0) {
                log.info("Storage delete cleanup batch: recovered={}, claimed=0, published=0, retried=0, deadLettered=0, released=0",
                        recovered);
            }
            return 0;
        }

        Instant deadline = Instant.now(clock).plus(properties.batchTimeBudget());
        int published = 0;
        int retried = 0;
        int deadLettered = 0;
        int released = 0;

        for (int i = 0; i < batch.size(); i++) {
            if (!Instant.now(clock).isBefore(deadline)) {
                List<UUID> remainingIds = batch.subList(i, batch.size()).stream()
                        .map(ev -> ev.id())
                        .toList();
                Instant releaseAt = Instant.now(clock);
                txTemplate.executeWithoutResult(status -> store.releaseUnprocessed(remainingIds, releaseAt));
                released = remainingIds.size();
                break;
            }

            StorageDeleteOutboxEvent event = batch.get(i);
            String storageKey = extractStorageKey(event.payloadJson());
            if (storageKey == null || (!storageKey.startsWith(REQUIRED_KEY_PREFIX)
                    && !storageKey.startsWith(DAILY_REPORT_KEY_PREFIX))) {
                int nextAttempts = event.attempts() + 1;
                String message = "Invalid or missing storage_key prefix (expected '"
                        + REQUIRED_KEY_PREFIX + "' or '" + DAILY_REPORT_KEY_PREFIX + "')";
                txTemplate.executeWithoutResult(status -> store.markDeadLetter(
                        event.id(),
                        nextAttempts,
                        message));
                deadLettered++;
                continue;
            }

            try {
                // Strictly outside any database transaction
                storage.delete(storageKey);
                Instant sentAt = Instant.now(clock);
                txTemplate.executeWithoutResult(status -> store.markPublished(event.id(), sentAt));
                published++;
            } catch (RuntimeException ex) {
                int nextAttempts = event.attempts() + 1;
                Instant outcomeNow = Instant.now(clock);
                String err = truncateError(ex.getMessage());
                List<Duration> delays = properties.retryDelays();
                if (event.attempts() < delays.size()) {
                    Duration delay = delays.get(event.attempts());
                    Instant nextRetryAt = outcomeNow.plus(delay);
                    txTemplate.executeWithoutResult(status ->
                            store.scheduleRetry(event.id(), nextAttempts, nextRetryAt, err));
                    retried++;
                } else {
                    txTemplate.executeWithoutResult(status ->
                            store.markDeadLetter(event.id(), nextAttempts, err));
                    deadLettered++;
                }
            }
        }

        log.info("Storage delete cleanup batch: recovered={}, claimed={}, published={}, retried={}, deadLettered={}, released={}",
                recovered, batch.size(), published, retried, deadLettered, released);
        return published + retried + deadLettered;
    }

    private String extractStorageKey(String payloadJson) {
        if (payloadJson == null || payloadJson.isBlank()) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(payloadJson);
            JsonNode keyNode = node.get("storage_key");
            if (keyNode == null || keyNode.isNull()) {
                return null;
            }
            String key = keyNode.asString();
            return key.isBlank() ? null : key;
        } catch (Exception ex) {
            return null;
        }
    }

    private static String truncateError(String message) {
        if (message == null || message.isBlank()) {
            return "Storage delete failed";
        }
        return message.length() <= MAX_ERROR_LENGTH
                ? message
                : message.substring(0, MAX_ERROR_LENGTH);
    }
}
