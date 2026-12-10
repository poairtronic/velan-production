package com.velan.production.integration.internal.application;

import com.velan.production.integration.api.EcrOutboxEnqueuePort;
import com.velan.production.quality.api.ExtraProcessExecutedEvent;
import com.velan.production.quality.api.RejectAndRestartExecutedEvent;
import com.velan.production.quality.api.ReturnExecutedEvent;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Listens to post-commit exception execution events ({@link ExtraProcessExecutedEvent},
 * {@link ReturnExecutedEvent}, {@link RejectAndRestartExecutedEvent}) and delegates to
 * {@link EcrOutboxEnqueuePort} in a new transaction. Failures are logged and never propagated
 * to the execute caller; {@code EcrExceptionEnqueueSweepJob} recovers any missed rows.
 */
@Component
public class EcrExceptionEnqueueListener {

    private static final Logger log = LoggerFactory.getLogger(EcrExceptionEnqueueListener.class);

    private final EcrOutboxEnqueuePort enqueuePort;

    public EcrExceptionEnqueueListener(EcrOutboxEnqueuePort enqueuePort) {
        this.enqueuePort = Objects.requireNonNull(enqueuePort, "enqueuePort must not be null");
    }

    @EventListener
    public void onExtraProcessExecuted(ExtraProcessExecutedEvent event) {
        if (event == null || event.exceptionIds().isEmpty()) {
            return;
        }
        safeEnqueue(event.exceptionIds());
    }

    @EventListener
    public void onReturnExecuted(ReturnExecutedEvent event) {
        if (event == null || event.exceptionIds().isEmpty()) {
            return;
        }
        safeEnqueue(event.exceptionIds());
    }

    @EventListener
    public void onRejectAndRestartExecuted(RejectAndRestartExecutedEvent event) {
        if (event == null) {
            return;
        }
        safeEnqueue(List.of(event.exceptionId()));
    }

    private void safeEnqueue(List<UUID> exceptionIds) {
        try {
            enqueuePort.enqueue(exceptionIds);
        } catch (RuntimeException ex) {
            log.error(
                    "Failed to enqueue ECR outbox events for exceptionIds={}; sweep will recover",
                    exceptionIds,
                    ex);
        }
    }
}
