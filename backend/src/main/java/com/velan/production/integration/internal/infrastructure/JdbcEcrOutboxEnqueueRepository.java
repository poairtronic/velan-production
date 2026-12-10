package com.velan.production.integration.internal.infrastructure;

import com.velan.production.integration.api.EcrOutboxEnqueuePort;
import com.velan.production.integration.internal.application.EcrExceptionPayloadBuilder;
import com.velan.production.integration.internal.application.EcrExceptionPayloadBuilder.BuildOutcome;
import com.velan.production.integration.internal.domain.OutboxEventStatus;
import com.velan.production.integration.internal.domain.OutboxEventType;
import com.velan.production.integration.internal.infrastructure.JdbcEcrExceptionPayloadQuery.ExceptionPayloadSourceRow;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * Set-based idempotent outbox enqueue repository for executed QC exceptions.
 * Uses at most 4 SQL statements for 1 to 150 exception IDs regardless of {@code ECR_SEND_MODE}.
 */
@Repository
public class JdbcEcrOutboxEnqueueRepository implements EcrOutboxEnqueuePort {

    private static final String AGGREGATE_TYPE = "QC_EXCEPTION";
    private static final String EVENT_TYPE = OutboxEventType.ECR_EXCEPTION_RAISED.name();

    private record BuiltOutboxRow(
            UUID outboxId,
            UUID exceptionId,
            String payloadJson,
            UUID scId) {
    }

    private final ObjectProvider<JdbcTemplate> jdbcProvider;
    private final JdbcEcrExceptionPayloadQuery payloadQuery;
    private final EcrExceptionPayloadBuilder payloadBuilder;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public JdbcEcrOutboxEnqueueRepository(
            ObjectProvider<JdbcTemplate> jdbcProvider,
            JdbcEcrExceptionPayloadQuery payloadQuery,
            EcrExceptionPayloadBuilder payloadBuilder,
            ObjectMapper objectMapper,
            ObjectProvider<Clock> clockProvider) {
        this.jdbcProvider = Objects.requireNonNull(jdbcProvider, "jdbcProvider must not be null");
        this.payloadQuery = Objects.requireNonNull(payloadQuery, "payloadQuery must not be null");
        this.payloadBuilder = Objects.requireNonNull(payloadBuilder, "payloadBuilder must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.clock = clockProvider != null ? clockProvider.getIfAvailable(Clock::systemUTC) : Clock.systemUTC();
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public EnqueueResult enqueue(List<UUID> exceptionIds) {
        if (exceptionIds == null || exceptionIds.isEmpty()) {
            return new EnqueueResult(0, 0, 0, 0);
        }
        List<UUID> uniqueIds = List.copyOf(new LinkedHashSet<>(exceptionIds));

        // SQL 1 + SQL 2: Load headers and failed QC parameters
        List<ExceptionPayloadSourceRow> rows = payloadQuery.load(uniqueIds);

        List<BuiltOutboxRow> built = new ArrayList<>(rows.size());
        int skippedMissingPo = 0;
        int skippedNotExecuted = 0;

        for (ExceptionPayloadSourceRow row : rows) {
            BuildOutcome outcome = payloadBuilder.build(row);
            switch (outcome) {
                case BuildOutcome.Built b -> built.add(new BuiltOutboxRow(
                        UUID.randomUUID(),
                        b.exceptionId(),
                        serializePayload(b.payload()),
                        row.scId()));
                case BuildOutcome.SkippedMissingPo s -> skippedMissingPo++;
                case BuildOutcome.SkippedNotExecuted s -> skippedNotExecuted++;
                case BuildOutcome.SkippedScCancelled s -> skippedNotExecuted++;
                case BuildOutcome.SkippedNotEcrType s -> skippedNotExecuted++;
            }
        }

        if (built.isEmpty()) {
            return new EnqueueResult(0, 0, skippedMissingPo, skippedNotExecuted);
        }

        JdbcTemplate jdbc = jdbcProvider.getIfAvailable();
        if (jdbc == null) {
            throw new IllegalStateException("JdbcTemplate is not available");
        }

        Timestamp nowTs = Timestamp.from(Instant.now(clock));
        UUID[] outboxIds = built.stream().map(BuiltOutboxRow::outboxId).toArray(UUID[]::new);
        String[] aggregateIds = built.stream().map(r -> r.exceptionId().toString()).toArray(String[]::new);
        String[] payloads = built.stream().map(BuiltOutboxRow::payloadJson).toArray(String[]::new);
        UUID[] scIds = built.stream().map(BuiltOutboxRow::scId).toArray(UUID[]::new);
        UUID[] builtExceptionIds = built.stream().map(BuiltOutboxRow::exceptionId).toArray(UUID[]::new);

        // SQL 3: Set-based idempotent multi-row insert into outbox_events
        int inserted = jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement("""
                    INSERT INTO outbox_events (
                        id, aggregate_type, aggregate_id, event_type, payload,
                        status, attempts, next_retry_at, created_at, sc_id
                    )
                    SELECT u.id, ?, u.aggregate_id, ?, u.payload::jsonb, ?, 0, ?, ?, u.sc_id
                    FROM UNNEST(?::uuid[], ?::varchar[], ?::text[], ?::uuid[])
                         AS u(id, aggregate_id, payload, sc_id)
                    ON CONFLICT (aggregate_type, aggregate_id, event_type)
                        WHERE event_type = 'ECR_EXCEPTION_RAISED'
                    DO NOTHING
                    """);
            ps.setString(1, AGGREGATE_TYPE);
            ps.setString(2, EVENT_TYPE);
            ps.setString(3, OutboxEventStatus.PENDING.name());
            ps.setTimestamp(4, nowTs);
            ps.setTimestamp(5, nowTs);
            ps.setArray(6, con.createArrayOf("uuid", outboxIds));
            ps.setArray(7, con.createArrayOf("varchar", aggregateIds));
            ps.setArray(8, con.createArrayOf("text", payloads));
            ps.setArray(9, con.createArrayOf("uuid", scIds));
            return ps;
        });

        // SQL 4: Link qc_exceptions to outbox_events (covers concurrent listener/sweep inserts too)
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement("""
                    UPDATE qc_exceptions qe
                    SET ecr_outbox_event_id = o.id,
                        ecr_status = 'PENDING'
                    FROM outbox_events o
                    WHERE o.aggregate_type = ?
                      AND o.aggregate_id = qe.id::text
                      AND o.event_type = ?
                      AND qe.ecr_outbox_event_id IS NULL
                      AND qe.id = ANY(?)
                    """);
            ps.setString(1, AGGREGATE_TYPE);
            ps.setString(2, EVENT_TYPE);
            ps.setArray(3, con.createArrayOf("uuid", builtExceptionIds));
            return ps;
        });

        int skippedAlreadyQueued = Math.max(0, built.size() - inserted);
        return new EnqueueResult(inserted, skippedAlreadyQueued, skippedMissingPo, skippedNotExecuted);
    }

    private String serializePayload(Object payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JacksonException ex) {
            throw new IllegalStateException("Failed to serialize EcrExceptionPayload", ex);
        }
    }
}
