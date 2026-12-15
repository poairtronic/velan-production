package com.velan.production.reconciliation.internal.application;

import com.velan.production.notification.api.NotificationProducerPort;
import com.velan.production.notification.api.NotificationProducerPort.NotificationCommand;
import com.velan.production.notification.api.NotificationRecipientResolverPort.RecipientScope;
import com.velan.production.notification.api.domain.NotificationEventType;
import com.velan.production.notification.api.domain.NotificationPriority;
import com.velan.production.reconciliation.internal.application.ReconciliationRepository.AckState;
import com.velan.production.reconciliation.internal.application.ReconciliationRepository.ItemInsert;
import com.velan.production.reconciliation.internal.domain.ReconciliationReopenRule;
import com.velan.production.reconciliation.internal.domain.ReconciliationSeverity;
import com.velan.production.reconciliation.internal.domain.ReconciliationTriggerType;
import com.velan.production.shared.error.ConflictException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import net.javacrumbs.shedlock.core.DefaultLockingTaskExecutor;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.LockingTaskExecutor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class ReconciliationRunService {

    private final ReconciliationRepository repository;
    private final ScReconciliationQueryPort scQueryPort;
    private final VendorDcAndEcrReconciliationQueryPort vendorDcAndEcrQueryPort;
    private final NotificationProducerPort notificationPort;
    private final LockProvider lockProvider;
    private final ScReconciliationEngine scEngine = new ScReconciliationEngine();
    private final VendorDcAndEcrReconciliationEngine vendorDcAndEcrEngine = new VendorDcAndEcrReconciliationEngine();

    public ReconciliationRunService(
            ReconciliationRepository repository,
            ScReconciliationQueryPort scQueryPort,
            VendorDcAndEcrReconciliationQueryPort vendorDcAndEcrQueryPort,
            NotificationProducerPort notificationPort) {
        this(repository, scQueryPort, vendorDcAndEcrQueryPort, notificationPort, null);
    }

    @Autowired
    public ReconciliationRunService(
            ReconciliationRepository repository,
            ScReconciliationQueryPort scQueryPort,
            VendorDcAndEcrReconciliationQueryPort vendorDcAndEcrQueryPort,
            NotificationProducerPort notificationPort,
            ObjectProvider<LockProvider> lockProviderProvider) {
        this.repository = repository;
        this.scQueryPort = scQueryPort;
        this.vendorDcAndEcrQueryPort = vendorDcAndEcrQueryPort;
        this.notificationPort = notificationPort;
        this.lockProvider = lockProviderProvider != null ? lockProviderProvider.getIfAvailable() : null;
    }

    public UUID executeRun(ReconciliationTriggerType triggerType, UUID triggeredBy, Instant vendorDcCutoverAt) {
        if (lockProvider == null) {
            return doExecuteRun(triggerType, triggeredBy, vendorDcCutoverAt);
        }
        DefaultLockingTaskExecutor executor = new DefaultLockingTaskExecutor(lockProvider);
        LockConfiguration lockConfig = new LockConfiguration(
                Instant.now(),
                "reconciliationRun",
                Duration.ofMinutes(10),
                Duration.ofSeconds(5));
        try {
            LockingTaskExecutor.TaskResult<UUID> result = executor.executeWithLock(
                    (LockingTaskExecutor.TaskWithResult<UUID>) () -> doExecuteRun(triggerType, triggeredBy, vendorDcCutoverAt),
                    lockConfig);
            if (!result.wasExecuted()) {
                throw new ConflictException("A reconciliation run is already in progress");
            }
            return result.getResult();
        } catch (RuntimeException ex) {
            throw ex;
        } catch (Throwable ex) {
            throw new IllegalStateException("Unexpected error executing reconciliation run", ex);
        }
    }

    private UUID doExecuteRun(ReconciliationTriggerType triggerType, UUID triggeredBy, Instant vendorDcCutoverAt) {
        Instant startedAt = Instant.now();
        UUID runId = repository.insertRun(triggerType, startedAt, triggeredBy);
        try {
            List<ReconciliationFinding> allFindings = new ArrayList<>();
            allFindings.addAll(scEngine.evaluate(scQueryPort.loadSnapshot()));
            allFindings.addAll(vendorDcAndEcrEngine.evaluate(vendorDcAndEcrQueryPort.loadSnapshot(vendorDcCutoverAt, startedAt)));

            Set<String> fingerprints = allFindings.stream()
                    .map(f -> f.fingerprint())
                    .collect(Collectors.toSet());
            Set<String> earlierFingerprints = repository.findFingerprintsInEarlierCompletedRuns(runId);
            Map<String, AckState> acks = repository.findAcknowledgementsByFingerprints(fingerprints);

            int high = 0;
            int medium = 0;
            int low = 0;
            int newHighCount = 0;
            List<ItemInsert> toInsert = new ArrayList<>(allFindings.size());

            for (ReconciliationFinding f : allFindings) {
                AckState ack = acks.get(f.fingerprint());
                boolean isAcknowledged = false;
                if (ack != null && "ACKNOWLEDGED".equals(ack.status())) {
                    if (ReconciliationReopenRule.shouldReopen(ack.valueHash(), f.valueHash())) {
                        repository.reopenAcknowledgement(f.fingerprint(), startedAt);
                    } else {
                        isAcknowledged = true;
                    }
                }
                boolean isNewHigh = !isAcknowledged && ReconciliationReopenRule.isNewHighItem(
                        f.severity(), earlierFingerprints.contains(f.fingerprint()));
                if (isNewHigh) {
                    newHighCount++;
                }
                if (f.severity() == ReconciliationSeverity.HIGH) {
                    high++;
                } else if (f.severity() == ReconciliationSeverity.MEDIUM) {
                    medium++;
                } else {
                    low++;
                }
                toInsert.add(new ItemInsert(f, isNewHigh));
            }

            repository.insertItemsBatch(runId, toInsert);
            repository.markRunCompleted(runId, Instant.now(), allFindings.size(), high, medium, low);

            if (newHighCount > 0) {
                String message = newHighCount + " new high-severity reconciliation items";
                notificationPort.publish(new NotificationCommand(
                        NotificationEventType.VENDOR_DC_ATTENTION,
                        NotificationPriority.HIGH,
                        "Reconciliation Alert",
                        message,
                        "RECONCILIATION_RUN",
                        runId,
                        "reconciliation-high-" + runId,
                        Map.of("newHighCount", newHighCount, "runId", runId.toString()),
                        RecipientScope.global()));
            }
            return runId;
        } catch (Exception ex) {
            repository.markRunFailed(runId, Instant.now(), ex.getMessage());
            throw ex;
        }
    }
}
