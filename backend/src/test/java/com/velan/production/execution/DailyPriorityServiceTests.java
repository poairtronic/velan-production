package com.velan.production.execution;

import com.velan.production.execution.api.AddDailyPriorityRequest;
import com.velan.production.execution.api.CopyDailyPriorityRequest;
import com.velan.production.execution.api.CopyDailyPriorityResponse;
import com.velan.production.execution.api.DailyPriorityCandidateResponse;
import com.velan.production.execution.api.DailyPriorityEntryResponse;
import com.velan.production.execution.api.DailyPriorityListResponse;
import com.velan.production.execution.api.ReassignDailyPriorityRequest;
import com.velan.production.execution.api.ReassignFromInactiveRequest;
import com.velan.production.execution.api.ReassignFromInactiveResponse;
import com.velan.production.execution.api.RemoveDailyPriorityRequest;
import com.velan.production.execution.api.ReorderDailyPriorityRequest;
import com.velan.production.execution.internal.application.DailyPriorityRepository;
import com.velan.production.execution.internal.application.DailyPriorityService;
import com.velan.production.execution.internal.domain.DailyPriorityEntry;
import com.velan.production.execution.internal.domain.DailyPriorityStatus;
import com.velan.production.shared.audit.AuditAction;
import com.velan.production.shared.audit.AuditEvent;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.security.AuthenticatedUser;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DailyPriorityServiceTests {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-08T05:00:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(FIXED_NOW, ZoneOffset.UTC);

    private static final UUID PM_ID = UUID.randomUUID();
    private static final UUID OP_USER_ID = UUID.randomUUID();
    private static final UUID OTHER_OP_USER_ID = UUID.randomUUID();
    private static final UUID SC_ID = UUID.randomUUID();
    private static final UUID SC_PRODUCT_ID = UUID.randomUUID();
    private static final UUID STEP_ID = UUID.randomUUID();
    private static final UUID STEP_ID_2 = UUID.randomUUID();
    private static final UUID OPERATION_ID = UUID.randomUUID();
    private static final UUID SECTION_ID = UUID.randomUUID();

    private static final AuthenticatedUser PM_USER =
            new AuthenticatedUser(PM_ID, "pm.user", List.of("PM"), false);
    private static final AuthenticatedUser OPERATOR_USER =
            new AuthenticatedUser(OP_USER_ID, "op.user", List.of("OPERATOR"), false);

    @Test
    void addEntry_assigns_next_free_rank_and_shifts_on_explicit_rank() {
        InMemoryDailyPriorityRepository repo = new InMemoryDailyPriorityRepository();
        RecordingAuditService audit = new RecordingAuditService();
        DailyPriorityService service = new DailyPriorityService(repo, null, audit, null, FIXED_CLOCK);

        repo.putStep(STEP_ID, eligibleStep(STEP_ID, 1, "ACTIVE", "IN_HOUSE", true, 5, true));
        repo.putStep(STEP_ID_2, eligibleStep(STEP_ID_2, 2, "ACTIVE", "IN_HOUSE", true, 5, true));
        repo.putOperator(OP_USER_ID, new DailyPriorityRepository.OperatorEligibility(
                OP_USER_ID, "Op One", true, true, true));

        LocalDate today = LocalDate.of(2026, 12, 8);
        DailyPriorityEntryResponse first = service.addEntry(
                new AddDailyPriorityRequest(SC_PRODUCT_ID, STEP_ID, OP_USER_ID, today, null, 5, "First"),
                PM_USER);
        assertEquals(1, first.priorityRank());

        DailyPriorityEntryResponse insertedAtOne = service.addEntry(
                new AddDailyPriorityRequest(SC_PRODUCT_ID, STEP_ID_2, OP_USER_ID, today, 1, null, null),
                PM_USER);
        assertEquals(1, insertedAtOne.priorityRank());

        List<DailyPriorityEntry> stored = repo.findByDateAndOperator(today, OP_USER_ID);
        assertEquals(2, stored.size());
        assertEquals(STEP_ID_2, stored.get(0).snapshotStepId());
        assertEquals(1, stored.get(0).priorityRank());
        assertEquals(STEP_ID, stored.get(1).snapshotStepId());
        assertEquals(2, stored.get(1).priorityRank());
        assertEquals(2, audit.events.size());
    }

    @Test
    void addEntry_rejects_ineligible_step_operator_and_duplicates() {
        InMemoryDailyPriorityRepository repo = new InMemoryDailyPriorityRepository();
        RecordingAuditService audit = new RecordingAuditService();
        DailyPriorityService service = new DailyPriorityService(repo, null, audit, null, FIXED_CLOCK);
        LocalDate today = LocalDate.of(2026, 12, 8);

        repo.putOperator(OP_USER_ID, new DailyPriorityRepository.OperatorEligibility(
                OP_USER_ID, "Op One", true, true, true));

        // Awaiting material
        repo.putStep(STEP_ID, eligibleStep(STEP_ID, 1, "ACTIVE", "IN_HOUSE", true, 0, false));
        assertThrows(BusinessRuleException.class, () -> service.addEntry(
                new AddDailyPriorityRequest(SC_PRODUCT_ID, STEP_ID, OP_USER_ID, today, null, null, null),
                PM_USER));

        // Vendor operation
        repo.putStep(STEP_ID, eligibleStep(STEP_ID, 1, "ACTIVE", "VENDOR", true, 3, true));
        assertThrows(BusinessRuleException.class, () -> service.addEntry(
                new AddDailyPriorityRequest(SC_PRODUCT_ID, STEP_ID, OP_USER_ID, today, null, null, null),
                PM_USER));

        // Target quantity exceeds product quantity (10)
        repo.putStep(STEP_ID, eligibleStep(STEP_ID, 1, "ACTIVE", "IN_HOUSE", true, 3, true));
        assertThrows(BusinessRuleException.class, () -> service.addEntry(
                new AddDailyPriorityRequest(SC_PRODUCT_ID, STEP_ID, OP_USER_ID, today, null, 11, null),
                PM_USER));

        // Operator not in section
        repo.putOperator(OTHER_OP_USER_ID, new DailyPriorityRepository.OperatorEligibility(
                OTHER_OP_USER_ID, "Op Two", true, true, false));
        assertThrows(BusinessRuleException.class, () -> service.addEntry(
                new AddDailyPriorityRequest(SC_PRODUCT_ID, STEP_ID, OTHER_OP_USER_ID, today, null, null, null),
                PM_USER));

        // Duplicate ACTIVE entry -> 409
        service.addEntry(
                new AddDailyPriorityRequest(SC_PRODUCT_ID, STEP_ID, OP_USER_ID, today, null, null, null),
                PM_USER);
        assertThrows(ConflictException.class, () -> service.addEntry(
                new AddDailyPriorityRequest(SC_PRODUCT_ID, STEP_ID, OP_USER_ID, today, null, null, null),
                PM_USER));
    }

    @Test
    void reorder_validates_exact_set_and_version_and_audits_once() {
        InMemoryDailyPriorityRepository repo = new InMemoryDailyPriorityRepository();
        RecordingAuditService audit = new RecordingAuditService();
        DailyPriorityService service = new DailyPriorityService(repo, null, audit, null, FIXED_CLOCK);
        LocalDate today = LocalDate.of(2026, 12, 8);

        repo.putStep(STEP_ID, eligibleStep(STEP_ID, 1, "ACTIVE", "IN_HOUSE", true, 5, true));
        repo.putStep(STEP_ID_2, eligibleStep(STEP_ID_2, 2, "ACTIVE", "IN_HOUSE", true, 5, true));
        repo.putOperator(OP_USER_ID, new DailyPriorityRepository.OperatorEligibility(
                OP_USER_ID, "Op One", true, true, true));

        var e1 = service.addEntry(new AddDailyPriorityRequest(SC_PRODUCT_ID, STEP_ID, OP_USER_ID, today, null, null, null), PM_USER);
        var e2 = service.addEntry(new AddDailyPriorityRequest(SC_PRODUCT_ID, STEP_ID_2, OP_USER_ID, today, null, null, null), PM_USER);
        audit.events.clear();

        // Missing entry -> BusinessRuleException
        assertThrows(BusinessRuleException.class, () -> service.reorder(
                new ReorderDailyPriorityRequest(OP_USER_ID, today,
                        List.of(new ReorderDailyPriorityRequest.ReorderItem(e1.id(), e1.version()))),
                PM_USER));

        // Stale version -> ConflictException
        assertThrows(ConflictException.class, () -> service.reorder(
                new ReorderDailyPriorityRequest(OP_USER_ID, today,
                        List.of(
                                new ReorderDailyPriorityRequest.ReorderItem(e2.id(), e2.version() + 99),
                                new ReorderDailyPriorityRequest.ReorderItem(e1.id(), e1.version()))),
                PM_USER));

        // Valid reorder
        DailyPriorityListResponse res = service.reorder(
                new ReorderDailyPriorityRequest(OP_USER_ID, today,
                        List.of(
                                new ReorderDailyPriorityRequest.ReorderItem(e2.id(), e2.version()),
                                new ReorderDailyPriorityRequest.ReorderItem(e1.id(), e1.version()))),
                PM_USER);

        assertEquals(2, res.entries().size());
        assertEquals(e2.id(), res.entries().get(0).id());
        assertEquals(1, res.entries().get(0).priorityRank());
        assertEquals(e1.id(), res.entries().get(1).id());
        assertEquals(2, res.entries().get(1).priorityRank());
        assertEquals(1, audit.events.size());
        assertEquals(AuditAction.UPDATE, audit.events.getFirst().action());
    }

    @Test
    void remove_blocks_when_operation_started_and_requires_reason_gt_10() {
        InMemoryDailyPriorityRepository repo = new InMemoryDailyPriorityRepository();
        RecordingAuditService audit = new RecordingAuditService();
        DailyPriorityService service = new DailyPriorityService(repo, null, audit, null, FIXED_CLOCK);
        LocalDate today = LocalDate.of(2026, 12, 8);

        repo.putStep(STEP_ID, eligibleStep(STEP_ID, 1, "ACTIVE", "IN_HOUSE", true, 5, true));
        repo.putOperator(OP_USER_ID, new DailyPriorityRepository.OperatorEligibility(
                OP_USER_ID, "Op One", true, true, true));

        var e1 = service.addEntry(new AddDailyPriorityRequest(SC_PRODUCT_ID, STEP_ID, OP_USER_ID, today, null, null, null), PM_USER);

        assertThrows(ValidationException.class, () -> service.remove(
                e1.id(), new RemoveDailyPriorityRequest("too short", e1.version()), PM_USER));

        repo.startedCounts.put(STEP_ID, 1L);
        assertThrows(ConflictException.class, () -> service.remove(
                e1.id(), new RemoveDailyPriorityRequest("Valid reason over ten chars", e1.version()), PM_USER));

        repo.startedCounts.put(STEP_ID, 0L);
        DailyPriorityEntryResponse removed = service.remove(
                e1.id(), new RemoveDailyPriorityRequest("Operator reassigned to urgent job", e1.version()), PM_USER);
        assertEquals("REMOVED", removed.status());
        assertEquals("Operator reassigned to urgent job", removed.removalReason());
    }

    @Test
    void copy_skips_ineligible_and_existing_entries_and_requires_idempotency_key() {
        InMemoryDailyPriorityRepository repo = new InMemoryDailyPriorityRepository();
        RecordingAuditService audit = new RecordingAuditService();
        DailyPriorityService service = new DailyPriorityService(repo, null, audit, null, FIXED_CLOCK);
        LocalDate day1 = LocalDate.of(2026, 12, 8);
        LocalDate day2 = LocalDate.of(2026, 12, 9);

        repo.putStep(STEP_ID, eligibleStep(STEP_ID, 1, "ACTIVE", "IN_HOUSE", true, 5, true));
        repo.putStep(STEP_ID_2, eligibleStep(STEP_ID_2, 2, "ACTIVE", "IN_HOUSE", true, 5, true));
        repo.putOperator(OP_USER_ID, new DailyPriorityRepository.OperatorEligibility(
                OP_USER_ID, "Op One", true, true, true));

        service.addEntry(new AddDailyPriorityRequest(SC_PRODUCT_ID, STEP_ID, OP_USER_ID, day1, null, null, null), PM_USER);
        service.addEntry(new AddDailyPriorityRequest(SC_PRODUCT_ID, STEP_ID_2, OP_USER_ID, day1, null, null, null), PM_USER);

        // Missing Idempotency-Key
        assertThrows(ValidationException.class, () -> service.copy(
                new CopyDailyPriorityRequest(day1, day2, OP_USER_ID, null), null, PM_USER));

        // Make STEP_ID_2 no longer ready before copying
        repo.putStep(STEP_ID_2, eligibleStep(STEP_ID_2, 2, "ACTIVE", "IN_HOUSE", true, 0, true));

        CopyDailyPriorityResponse copied = service.copy(
                new CopyDailyPriorityRequest(day1, day2, OP_USER_ID, null),
                "copy-key-1",
                PM_USER);

        assertEquals(1, copied.copiedCount());
        assertEquals(1, copied.skipped().size());
        assertEquals("NO_READY_PIECES", copied.skipped().getFirst().reason());
    }

    @Test
    void list_restricts_operator_to_own_entries_and_candidates_flags_blocked_items() {
        InMemoryDailyPriorityRepository repo = new InMemoryDailyPriorityRepository();
        RecordingAuditService audit = new RecordingAuditService();
        DailyPriorityService service = new DailyPriorityService(repo, null, audit, null, FIXED_CLOCK);
        LocalDate today = LocalDate.of(2026, 12, 8);

        assertThrows(AccessDeniedException.class, () -> service.list(today, OTHER_OP_USER_ID, OPERATOR_USER, false));
        DailyPriorityListResponse ownList = service.list(today, null, OPERATOR_USER, false);
        assertEquals(OP_USER_ID, ownList.operatorId());

        repo.candidates.add(new DailyPriorityRepository.CandidateRow(
                SC_ID, "SC-100", SC_PRODUCT_ID, "Flange", 10, STEP_ID, 1,
                OPERATION_ID, "OP-10", "Turning", "IN_HOUSE", true, SECTION_ID,
                0, 0, false, false));
        repo.candidates.add(new DailyPriorityRepository.CandidateRow(
                SC_ID, "SC-100", SC_PRODUCT_ID, "Flange", 10, STEP_ID_2, 2,
                OPERATION_ID, "OP-20", "Grinding", "IN_HOUSE", true, SECTION_ID,
                4, 0, true, false));

        List<DailyPriorityCandidateResponse> candidates = service.candidates(today, OP_USER_ID);
        assertEquals(2, candidates.size());
        assertFalse(candidates.get(0).addable());
        assertEquals("AWAITING_MATERIAL", candidates.get(0).blockedReason());
        assertTrue(candidates.get(1).addable());
        assertNull(candidates.get(1).blockedReason());
    }

    @Test
    void reassign_enforces_eligibility_started_block_inactive_exception_one_operator_and_rank() {
        InMemoryDailyPriorityRepository repo = new InMemoryDailyPriorityRepository();
        RecordingAuditService audit = new RecordingAuditService();
        DailyPriorityService service = new DailyPriorityService(repo, null, audit, null, FIXED_CLOCK);
        LocalDate today = LocalDate.of(2026, 12, 8);

        repo.putStep(STEP_ID, eligibleStep(STEP_ID, 1, "ACTIVE", "IN_HOUSE", true, 5, true));
        repo.putStep(STEP_ID_2, eligibleStep(STEP_ID_2, 2, "ACTIVE", "IN_HOUSE", true, 5, true));
        repo.putOperator(OP_USER_ID, new DailyPriorityRepository.OperatorEligibility(
                OP_USER_ID, "Op One", true, true, true));
        repo.putOperator(OTHER_OP_USER_ID, new DailyPriorityRepository.OperatorEligibility(
                OTHER_OP_USER_ID, "Op Two", true, true, true));

        var e1 = service.addEntry(new AddDailyPriorityRequest(SC_PRODUCT_ID, STEP_ID, OP_USER_ID, today, null, null, null), PM_USER);
        var e2 = service.addEntry(new AddDailyPriorityRequest(SC_PRODUCT_ID, STEP_ID_2, OP_USER_ID, today, null, null, null), PM_USER);

        // Q24-5: adding STEP_ID to OTHER_OP_USER_ID while OP_USER_ID holds it -> 409
        assertThrows(ConflictException.class, () -> service.addEntry(
                new AddDailyPriorityRequest(SC_PRODUCT_ID, STEP_ID, OTHER_OP_USER_ID, today, null, null, null), PM_USER));

        // Started block when current assignee is active
        repo.startedCounts.put(STEP_ID, 1L);
        assertThrows(ConflictException.class, () -> service.reassign(
                e1.id(), new ReassignDailyPriorityRequest(OTHER_OP_USER_ID, "Valid reason > 10 chars", e1.version()), PM_USER));

        // Inactive-assignee exception allows both reassign and remove even when startedCount > 0
        repo.putOperator(OP_USER_ID, new DailyPriorityRepository.OperatorEligibility(
                OP_USER_ID, "Op One", false, true, true));
        audit.events.clear();

        DailyPriorityEntryResponse reassigned = service.reassign(
                e1.id(), new ReassignDailyPriorityRequest(OTHER_OP_USER_ID, "Assignee deactivated by Admin", e1.version()), PM_USER);
        assertEquals(OTHER_OP_USER_ID, reassigned.operatorId());
        assertEquals(1, reassigned.priorityRank());
        assertFalse(reassigned.assigneeInactive());
        assertEquals(1, audit.events.size());
        assertEquals(AuditAction.REASSIGNMENT, audit.events.getFirst().action());

        // Old operator keeps rank gap (e2 stays at rank 2)
        var oldList = service.list(today, OP_USER_ID, PM_USER, true);
        assertEquals(1, oldList.entries().size());
        assertEquals(2, oldList.entries().getFirst().priorityRank());
        assertTrue(oldList.entries().getFirst().assigneeInactive());

        // Inactive exception on remove
        repo.startedCounts.put(STEP_ID_2, 2L);
        DailyPriorityEntryResponse removed = service.remove(
                e2.id(), new RemoveDailyPriorityRequest("Removing inactive operator entry", e2.version()), PM_USER);
        assertEquals("REMOVED", removed.status());
    }

    @Test
    void reassignFromInactive_is_all_or_nothing_and_writes_per_entry_plus_summary_audit() {
        InMemoryDailyPriorityRepository repo = new InMemoryDailyPriorityRepository();
        RecordingAuditService audit = new RecordingAuditService();
        DailyPriorityService service = new DailyPriorityService(repo, null, audit, null, FIXED_CLOCK);
        LocalDate d1 = LocalDate.of(2026, 12, 8);
        LocalDate d2 = LocalDate.of(2026, 12, 9);

        repo.putStep(STEP_ID, eligibleStep(STEP_ID, 1, "ACTIVE", "IN_HOUSE", true, 5, true));
        repo.putStep(STEP_ID_2, eligibleStep(STEP_ID_2, 2, "ACTIVE", "IN_HOUSE", true, 5, true));
        repo.putOperator(OP_USER_ID, new DailyPriorityRepository.OperatorEligibility(
                OP_USER_ID, "Op One", true, true, true));
        repo.putOperator(OTHER_OP_USER_ID, new DailyPriorityRepository.OperatorEligibility(
                OTHER_OP_USER_ID, "Op Two", true, true, true));

        service.addEntry(new AddDailyPriorityRequest(SC_PRODUCT_ID, STEP_ID, OP_USER_ID, d1, null, null, null), PM_USER);
        service.addEntry(new AddDailyPriorityRequest(SC_PRODUCT_ID, STEP_ID_2, OP_USER_ID, d2, null, null, null), PM_USER);

        // Reject if source operator is still active
        assertThrows(BusinessRuleException.class, () -> service.reassignFromInactive(
                new ReassignFromInactiveRequest(OP_USER_ID, OTHER_OP_USER_ID, null, null, "Bulk move reason > 10"), PM_USER));

        // Deactivate source operator
        repo.putOperator(OP_USER_ID, new DailyPriorityRepository.OperatorEligibility(
                OP_USER_ID, "Op One", false, true, true));

        // All-or-nothing: make STEP_ID_2 non-IN_HOUSE -> whole call fails, d1 entry untouched
        repo.putStep(STEP_ID_2, eligibleStep(STEP_ID_2, 2, "ACTIVE", "VENDOR", true, 5, true));
        assertThrows(BusinessRuleException.class, () -> service.reassignFromInactive(
                new ReassignFromInactiveRequest(OP_USER_ID, OTHER_OP_USER_ID, null, null, "Bulk move reason > 10"), PM_USER));
        assertEquals(1, repo.findActiveByDate(d1, OP_USER_ID).size());

        // Restore eligibility -> both move, audit = 2 per-entry + 1 summary = 3
        repo.putStep(STEP_ID_2, eligibleStep(STEP_ID_2, 2, "ACTIVE", "IN_HOUSE", true, 5, true));
        audit.events.clear();
        ReassignFromInactiveResponse res = service.reassignFromInactive(
                new ReassignFromInactiveRequest(OP_USER_ID, OTHER_OP_USER_ID, null, null, "Operator left company"), PM_USER);
        assertEquals(2, res.movedCount());
        assertEquals(3, audit.events.size());
    }

    private static DailyPriorityRepository.ProductStepEligibility eligibleStep(
            UUID stepId, int stepOrder, String scStatus, String kind, boolean active, long readyCount, boolean materialIssued) {
        return new DailyPriorityRepository.ProductStepEligibility(
                SC_ID, "SC-100", scStatus, SC_PRODUCT_ID, "Flange", 10,
                stepId, stepOrder, "OPERATION", OPERATION_ID, "OP-10", "Turning",
                kind, active, SECTION_ID, readyCount, 0L, materialIssued);
    }

    private static final class RecordingAuditService extends AuditService {
        final List<AuditEvent> events = new ArrayList<>();

        RecordingAuditService() {
            super(null, null, null, new org.springframework.beans.factory.ObjectProvider<>() {
                @Override public Clock getObject() { return FIXED_CLOCK; }
                @Override public Clock getIfAvailable() { return FIXED_CLOCK; }
                @Override public Clock getIfUnique() { return FIXED_CLOCK; }
            });
        }

        @Override
        public void record(AuditEvent event, UUID actorId, String actorRole) {
            events.add(event);
        }

        @Override
        public void recordBatch(List<AuditEvent> batchEvents, UUID actorId, String actorRole) {
            events.addAll(batchEvents);
        }
    }

    private static final class InMemoryDailyPriorityRepository implements DailyPriorityRepository {
        final Map<UUID, DailyPriorityEntry> store = new LinkedHashMap<>();
        final Map<UUID, ProductStepEligibility> steps = new HashMap<>();
        final Map<UUID, OperatorEligibility> operators = new HashMap<>();
        final Map<UUID, Long> startedCounts = new HashMap<>();
        final List<CandidateRow> candidates = new ArrayList<>();

        void putStep(UUID stepId, ProductStepEligibility step) {
            steps.put(stepId, step);
        }

        void putOperator(UUID opId, OperatorEligibility op) {
            operators.put(opId, op);
        }

        @Override
        public DailyPriorityEntry create(DailyPriorityEntry entry) {
            store.put(entry.id(), entry);
            return entry;
        }

        @Override
        public void createBatch(List<DailyPriorityEntry> entries) {
            for (DailyPriorityEntry entry : entries) {
                create(entry);
            }
        }

        @Override
        public Optional<DailyPriorityEntry> findById(UUID id) {
            return Optional.ofNullable(store.get(id));
        }

        @Override
        public List<DailyPriorityEntry> findByDateAndOperator(LocalDate priorityDate, UUID operatorId) {
            return store.values().stream()
                    .filter(e -> e.priorityDate().equals(priorityDate) && e.operatorId().equals(operatorId))
                    .sorted(Comparator.comparingInt(DailyPriorityEntry::priorityRank))
                    .toList();
        }

        @Override
        public List<DailyPriorityEntry> lockActiveByDateAndOperator(LocalDate priorityDate, UUID operatorId) {
            return store.values().stream()
                    .filter(e -> e.priorityDate().equals(priorityDate)
                            && e.operatorId().equals(operatorId)
                            && e.status() == DailyPriorityStatus.ACTIVE)
                    .sorted(Comparator.comparingInt(DailyPriorityEntry::priorityRank))
                    .collect(java.util.stream.Collectors.toCollection(ArrayList::new));
        }

        @Override
        public List<DailyPriorityEntry> findActiveByDate(LocalDate priorityDate, UUID operatorIdFilter) {
            return store.values().stream()
                    .filter(e -> e.priorityDate().equals(priorityDate)
                            && e.status() == DailyPriorityStatus.ACTIVE
                            && (operatorIdFilter == null || e.operatorId().equals(operatorIdFilter)))
                    .sorted(Comparator.comparingInt(DailyPriorityEntry::priorityRank))
                    .toList();
        }

        @Override
        public List<EnrichedPriorityRow> findEnrichedByDate(LocalDate priorityDate, UUID operatorIdFilter) {
            return store.values().stream()
                    .filter(e -> e.priorityDate().equals(priorityDate)
                            && (operatorIdFilter == null || e.operatorId().equals(operatorIdFilter)))
                    .sorted(Comparator.comparingInt(DailyPriorityEntry::priorityRank))
                    .map(e -> {
                        var op = operators.get(e.operatorId());
                        boolean inactive = op != null && !op.active();
                        return new EnrichedPriorityRow(
                                e, "SC-100", "Flange", 10, 1, "OP-10", "Turning", SECTION_ID, "Op One", inactive);
                    })
                    .toList();
        }

        @Override
        public Optional<ProductStepEligibility> findProductStepEligibility(UUID scProductId, UUID snapshotStepId) {
            return Optional.ofNullable(steps.get(snapshotStepId));
        }

        @Override
        public Optional<EntryReassignContext> findEntryReassignContext(UUID entryId) {
            DailyPriorityEntry e = store.get(entryId);
            if (e == null) {
                return Optional.empty();
            }
            ProductStepEligibility base = steps.get(e.snapshotStepId());
            if (base == null) {
                return Optional.empty();
            }
            long started = startedCounts.getOrDefault(e.snapshotStepId(), 0L);
            ProductStepEligibility withStarted = new ProductStepEligibility(
                    base.scId(), base.scNumber(), base.scStatus(), base.scProductId(), base.productName(),
                    base.productQuantity(), base.snapshotStepId(), base.stepOrder(), base.nodeType(),
                    base.operationId(), base.operationCode(), base.operationName(), base.operationKind(),
                    base.operationActive(), base.sectionId(), base.readyPieceCount(), started, base.materialIssued());
            OperatorEligibility curOp = operators.get(e.operatorId());
            boolean active = curOp == null || curOp.active();
            boolean otherActive = existsOtherActiveOperatorForStep(
                    e.priorityDate(), e.scProductId(), e.snapshotStepId(), e.operatorId());
            return Optional.of(new EntryReassignContext(e, active, withStarted, otherActive));
        }

        @Override
        public Map<UUID, ProductStepEligibility> findProductStepEligibilities(java.util.Collection<UUID> snapshotStepIds) {
            Map<UUID, ProductStepEligibility> map = new HashMap<>();
            for (UUID id : snapshotStepIds) {
                if (steps.containsKey(id)) {
                    map.put(id, steps.get(id));
                }
            }
            return map;
        }

        @Override
        public java.util.Set<UUID> findOperatorSectionIds(UUID operatorId) {
            OperatorEligibility op = operators.get(operatorId);
            return (op != null && op.assignedToSection()) ? java.util.Set.of(SECTION_ID) : java.util.Set.of();
        }

        @Override
        public java.util.Set<String> findConflictingActiveStepsForDates(
                java.util.Collection<LocalDate> dates,
                java.util.Collection<UUID> snapshotStepIds,
                UUID excludeOperatorId) {
            java.util.Set<String> res = new java.util.HashSet<>();
            for (DailyPriorityEntry e : store.values()) {
                if (e.status() == DailyPriorityStatus.ACTIVE
                        && dates.contains(e.priorityDate())
                        && snapshotStepIds.contains(e.snapshotStepId())
                        && !e.operatorId().equals(excludeOperatorId)) {
                    res.add(e.priorityDate() + ":" + e.snapshotStepId());
                }
            }
            return res;
        }

        @Override
        public Optional<OperatorEligibility> findOperatorEligibility(UUID operatorId, UUID sectionId) {
            return Optional.ofNullable(operators.get(operatorId));
        }

        @Override
        public Optional<OperatorStatusSummary> findOperatorStatusSummary(UUID operatorId) {
            OperatorEligibility op = operators.get(operatorId);
            if (op == null) {
                return Optional.empty();
            }
            return Optional.of(new OperatorStatusSummary(op.userId(), op.name(), op.active(), op.hasOperatorRole()));
        }

        @Override
        public List<DailyPriorityEntry> lockActiveByDateAndOperatorsOrdered(
                LocalDate priorityDate, UUID operatorA, UUID operatorB) {
            return store.values().stream()
                    .filter(e -> e.priorityDate().equals(priorityDate)
                            && (e.operatorId().equals(operatorA) || e.operatorId().equals(operatorB))
                            && e.status() == DailyPriorityStatus.ACTIVE)
                    .sorted(Comparator.comparing(DailyPriorityEntry::operatorId).thenComparingInt(DailyPriorityEntry::priorityRank))
                    .collect(java.util.stream.Collectors.toCollection(ArrayList::new));
        }

        @Override
        public List<DailyPriorityEntry> lockActiveEntriesForOperatorAndDateRange(
                UUID operatorId, LocalDate fromDate, LocalDate toDate) {
            return store.values().stream()
                    .filter(e -> e.operatorId().equals(operatorId)
                            && e.status() == DailyPriorityStatus.ACTIVE
                            && (fromDate == null || !e.priorityDate().isBefore(fromDate))
                            && (toDate == null || !e.priorityDate().isAfter(toDate)))
                    .sorted(Comparator.comparing(DailyPriorityEntry::priorityDate).thenComparingInt(DailyPriorityEntry::priorityRank))
                    .toList();
        }

        @Override
        public boolean existsOtherActiveOperatorForStep(
                LocalDate priorityDate, UUID scProductId, UUID snapshotStepId, UUID excludeOperatorId) {
            return store.values().stream()
                    .anyMatch(e -> e.priorityDate().equals(priorityDate)
                            && e.scProductId().equals(scProductId)
                            && e.snapshotStepId().equals(snapshotStepId)
                            && !e.operatorId().equals(excludeOperatorId)
                            && e.status() == DailyPriorityStatus.ACTIVE);
        }

        @Override
        public boolean reassignEntry(
                UUID id, UUID newOperatorId, int newRank, long expectedVersion, UUID updatedBy, Instant updatedAt) {
            DailyPriorityEntry e = store.get(id);
            if (e == null || e.status() != DailyPriorityStatus.ACTIVE || e.version() != expectedVersion) {
                return false;
            }
            store.put(id, new DailyPriorityEntry(
                    e.id(), e.scId(), e.scProductId(), e.snapshotStepId(), e.operationId(),
                    newOperatorId, e.priorityDate(), newRank, e.targetQuantity(), e.pmNote(),
                    e.status(), e.removalReason(), e.removedBy(), e.removedAt(),
                    e.closedReason(), e.closedAt(), e.createdBy(), updatedBy, e.version() + 1,
                    e.createdAt(), updatedAt));
            return true;
        }

        @Override
        public void batchReassignEntries(List<ReassignUpdate> updates, UUID updatedBy, Instant updatedAt) {
            for (ReassignUpdate u : updates) {
                reassignEntry(u.entryId(), u.newOperatorId(), u.newRank(), u.expectedVersion(), updatedBy, updatedAt);
            }
        }

        @Override
        public List<CandidateRow> findCandidates(LocalDate priorityDate, UUID operatorId) {
            return candidates;
        }

        @Override
        public long countStartedPieceOperations(UUID scProductId, UUID snapshotStepId) {
            return startedCounts.getOrDefault(snapshotStepId, 0L);
        }

        @Override
        public void shiftActiveRanksFrom(
                LocalDate priorityDate, UUID operatorId, int fromRankInclusive, int offset, UUID updatedBy, Instant updatedAt) {
            for (DailyPriorityEntry e : new ArrayList<>(store.values())) {
                if (e.priorityDate().equals(priorityDate)
                        && e.operatorId().equals(operatorId)
                        && e.status() == DailyPriorityStatus.ACTIVE
                        && e.priorityRank() >= fromRankInclusive) {
                    store.put(e.id(), new DailyPriorityEntry(
                            e.id(), e.scId(), e.scProductId(), e.snapshotStepId(), e.operationId(),
                            e.operatorId(), e.priorityDate(), e.priorityRank() + 1, e.targetQuantity(),
                            e.pmNote(), e.status(), e.removalReason(), e.removedBy(), e.removedAt(),
                            e.closedReason(), e.closedAt(), e.createdBy(), updatedBy, e.version() + 1,
                            e.createdAt(), updatedAt));
                }
            }
        }

        @Override
        public void rewriteActiveRanksTwoStep(
                LocalDate priorityDate, UUID operatorId, List<UUID> orderedEntryIds, int offset, UUID updatedBy, Instant updatedAt) {
            for (int i = 0; i < orderedEntryIds.size(); i++) {
                DailyPriorityEntry e = store.get(orderedEntryIds.get(i));
                store.put(e.id(), new DailyPriorityEntry(
                        e.id(), e.scId(), e.scProductId(), e.snapshotStepId(), e.operationId(),
                        e.operatorId(), e.priorityDate(), i + 1, e.targetQuantity(),
                        e.pmNote(), e.status(), e.removalReason(), e.removedBy(), e.removedAt(),
                        e.closedReason(), e.closedAt(), e.createdBy(), updatedBy, e.version() + 1,
                        e.createdAt(), updatedAt));
            }
        }

        @Override
        public boolean updateRank(UUID id, int newRank, long expectedVersion, UUID updatedBy, Instant updatedAt) {
            return false;
        }

        @Override
        public boolean close(
                UUID id, DailyPriorityStatus targetStatus, String reason, UUID actorId, long expectedVersion, Instant closedAt) {
            DailyPriorityEntry e = store.get(id);
            if (e == null || e.status() != DailyPriorityStatus.ACTIVE || e.version() != expectedVersion) {
                return false;
            }
            store.put(id, new DailyPriorityEntry(
                    e.id(), e.scId(), e.scProductId(), e.snapshotStepId(), e.operationId(),
                    e.operatorId(), e.priorityDate(), e.priorityRank(), e.targetQuantity(),
                    e.pmNote(), targetStatus,
                    targetStatus == DailyPriorityStatus.REMOVED ? reason : null,
                    targetStatus == DailyPriorityStatus.REMOVED ? actorId : null,
                    targetStatus == DailyPriorityStatus.REMOVED ? closedAt : null,
                    targetStatus == DailyPriorityStatus.AUTO_CLOSED ? reason : null,
                    targetStatus == DailyPriorityStatus.AUTO_CLOSED ? closedAt : null,
                    e.createdBy(), actorId, e.version() + 1, e.createdAt(), closedAt));
            return true;
        }

        @Override
        public List<DailyPriorityEntry> autoCloseActiveBySizeCard(
                UUID scId, String closedReason, UUID actorId, Instant closedAt) {
            return List.of();
        }

        @Override
        public List<DailyPriorityEntry> autoCloseActiveByProductIds(
                List<UUID> scProductIds, String closedReason, UUID actorId, Instant closedAt) {
            return List.of();
        }
    }
}
