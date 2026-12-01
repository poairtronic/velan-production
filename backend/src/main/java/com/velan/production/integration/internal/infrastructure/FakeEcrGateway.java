package com.velan.production.integration.internal.infrastructure;

import com.velan.production.integration.api.EcrAck;
import com.velan.production.integration.api.EcrExceptionPayload;
import com.velan.production.integration.api.EcrGateway;
import com.velan.production.integration.api.EcrSendResult;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Deterministic fake {@link EcrGateway} for local development and tests.
 * <p>
 * Returns stable {@code AGIPL-2026-ERR-9xxxx} acknowledgements per {@code idempotencyKey}
 * and provides a test hook ({@link #enqueueSimulatedResult(EcrSendResult)},
 * {@link #simulateForKey(UUID, EcrSendResult)}, {@link #reset()}) to simulate retryable
 * failures, fatal 4xx errors, and ambiguous timeouts.
 */
public class FakeEcrGateway implements EcrGateway {

    private final AtomicInteger sequence = new AtomicInteger(90000);
    private final ConcurrentHashMap<UUID, EcrAck> ackByIdempotencyKey = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, EcrSendResult> simulatedByKey = new ConcurrentHashMap<>();
    private final Queue<EcrSendResult> simulatedQueue = new ConcurrentLinkedQueue<>();

    @Override
    public EcrSendResult dispatch(EcrExceptionPayload payload, UUID idempotencyKey) {
        Objects.requireNonNull(payload, "payload must not be null");
        UUID key = Objects.requireNonNull(idempotencyKey, "idempotencyKey must not be null");

        EcrSendResult perKey = simulatedByKey.remove(key);
        if (perKey != null) {
            return perKey;
        }
        EcrSendResult queued = simulatedQueue.poll();
        if (queued != null) {
            return queued;
        }

        EcrAck ack = ackByIdempotencyKey.computeIfAbsent(key, k -> {
            int num = sequence.incrementAndGet();
            String reportNumber = String.format("AGIPL-2026-ERR-%05d", num);
            String reportId = UUID.nameUUIDFromBytes(("fake-ecr-" + k).getBytes(StandardCharsets.UTF_8)).toString();
            return new EcrAck(reportNumber, reportId);
        });
        return EcrSendResult.sent(ack);
    }

    /**
     * Test hook: queues a one-shot simulated result for the next {@link #dispatch} call.
     */
    public void enqueueSimulatedResult(EcrSendResult result) {
        simulatedQueue.add(Objects.requireNonNull(result, "result must not be null"));
    }

    /**
     * Test hook: registers a one-shot simulated result for a specific {@code idempotencyKey}.
     */
    public void simulateForKey(UUID idempotencyKey, EcrSendResult result) {
        simulatedByKey.put(
                Objects.requireNonNull(idempotencyKey, "idempotencyKey must not be null"),
                Objects.requireNonNull(result, "result must not be null"));
    }

    /**
     * Test hook: clears cached acknowledgements and queued simulations, resetting sequence to 90000.
     */
    public void reset() {
        sequence.set(90000);
        ackByIdempotencyKey.clear();
        simulatedByKey.clear();
        simulatedQueue.clear();
    }
}
