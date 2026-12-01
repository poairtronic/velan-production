package com.velan.production.integration.internal.infrastructure;

import com.velan.production.integration.api.domain.EcrConnectorMode;
import com.velan.production.integration.internal.application.EcrOutboxDispatcher;
import java.util.Objects;
import java.util.concurrent.locks.ReentrantLock;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Scheduled ECR outbox dispatcher trigger.
 * Guarded by ShedLock ({@code ecrOutboxDispatch}) and a local {@link ReentrantLock},
 * and no-ops when {@code app.integration.ecr} is {@code DISABLED}.
 */
@Component
@ConditionalOnProperty(prefix = "app.scheduling", name = "enabled", havingValue = "true", matchIfMissing = true)
public class EcrOutboxScheduler {

    private final EcrOutboxDispatcher dispatcher;
    private final IntegrationProperties properties;
    private final ReentrantLock localLock = new ReentrantLock();

    public EcrOutboxScheduler(EcrOutboxDispatcher dispatcher, IntegrationProperties properties) {
        this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
    }

    @Scheduled(fixedDelayString = "${app.integration.ecr.poll-interval:PT10S}")
    @SchedulerLock(name = "ecrOutboxDispatch", lockAtMostFor = "PT5M", lockAtLeastFor = "PT1S")
    public void dispatchEcrOutbox() {
        if (properties.ecr().effectiveMode() == EcrConnectorMode.DISABLED) {
            return;
        }
        if (!localLock.tryLock()) {
            return;
        }
        try {
            dispatcher.runOnce();
        } finally {
            localLock.unlock();
        }
    }
}
