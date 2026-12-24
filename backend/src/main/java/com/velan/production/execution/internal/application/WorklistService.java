package com.velan.production.execution.internal.application;

import com.velan.production.execution.api.OperatorWorklistResponse;
import com.velan.production.execution.api.PmBoardPiecesResponse;
import com.velan.production.execution.api.PmSectionBoardResponse;
import com.velan.production.execution.api.QcWorklistResponse;
import com.velan.production.execution.api.QcWorklistSummaryResponse;
import com.velan.production.execution.internal.domain.PieceOperationStatus;
import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.security.AuthenticatedUser;
import com.velan.production.shared.security.SectionScope;
import com.velan.production.shared.security.SectionScopeResolver;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WorklistService {

    public static final int DEFAULT_PAGE_SIZE = 100;
    public static final int MAX_PAGE_SIZE = 300;

    private final WorklistRepository repository;
    private final SectionScopeResolver sectionScopeResolver;

    public WorklistService(WorklistRepository repository, SectionScopeResolver sectionScopeResolver) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.sectionScopeResolver = Objects.requireNonNull(sectionScopeResolver, "sectionScopeResolver must not be null");
    }

    @Transactional(readOnly = true)
    public OperatorWorklistResponse operatorWorklist(
            LocalDate date,
            UUID requestedOperatorId,
            Integer pageParam,
            Integer sizeParam,
            AuthenticatedUser actor,
            boolean canManage) {
        Objects.requireNonNull(date, "date must not be null");
        Objects.requireNonNull(actor, "actor must not be null");

        int page = normalizePage(pageParam);
        int size = normalizeSize(sizeParam);

        if (requestedOperatorId != null && !requestedOperatorId.equals(actor.userId())) {
            throw new AccessDeniedException("Users may only view their own My Work list");
        }
        UUID effectiveOperatorId = actor.userId();

        List<OperatorWorklistResponse.EntrySummary> summaries =
                repository.findOperatorEntrySummaries(date, effectiveOperatorId);
        if (summaries.isEmpty()) {
            return new OperatorWorklistResponse(date, effectiveOperatorId, page, size, 0L, 0, List.of(), List.of());
        }

        long total = repository.countOperatorWorklistItems(date, effectiveOperatorId);
        List<OperatorWorklistResponse.PieceOperationItem> items = total == 0
                ? List.of()
                : repository.findOperatorWorklistItems(date, effectiveOperatorId, size, page * size);
        int totalPages = (int) Math.ceil((double) total / size);
        return new OperatorWorklistResponse(date, effectiveOperatorId, page, size, total, totalPages, summaries, items);
    }

    @Transactional(readOnly = true)
    public List<java.util.Map<String, Object>> operatorActiveEntries(AuthenticatedUser actor) {
        Objects.requireNonNull(actor, "actor must not be null");
        return repository.findOperatorActiveEntries(actor.userId());
    }

    @Transactional(readOnly = true)
    public List<java.util.Map<String, Object>> scSteps(UUID scId) {
        Objects.requireNonNull(scId, "scId must not be null");
        return repository.findScSteps(scId);
    }

    @Transactional(readOnly = true)
    public QcWorklistResponse qcWorklist(
            LocalDate date,
            Integer pageParam,
            Integer sizeParam,
            AuthenticatedUser actor) {
        return qcWorklist(date, null, null, null, null, pageParam, sizeParam, actor);
    }

    @Transactional(readOnly = true)
    public QcWorklistResponse qcWorklist(
            LocalDate date,
            UUID scId,
            UUID scProductId,
            UUID snapshotStepId,
            String status,
            Integer pageParam,
            Integer sizeParam,
            AuthenticatedUser actor) {
        Objects.requireNonNull(actor, "actor must not be null");

        int page = normalizePage(pageParam);
        int size = normalizeSize(sizeParam);
        String normalizedStatus = normalizeQcWorklistStatus(status);

        SectionScope scope = sectionScopeResolver.resolve(actor.userId(), actor.roles());
        if (!scope.allSections() && scope.sectionIds().isEmpty()) {
            return new QcWorklistResponse(date, page, size, 0L, 0, List.of());
        }

        Set<UUID> restrictedSections = scope.allSections() ? null : scope.sectionIds();
        boolean hasExtendedFilters = scId != null
                || scProductId != null
                || snapshotStepId != null
                || normalizedStatus != null;

        long total = hasExtendedFilters
                ? repository.countQcWorklistItems(
                        date, scId, scProductId, snapshotStepId, normalizedStatus, restrictedSections)
                : repository.countQcWorklistItems(date, restrictedSections);
        List<QcWorklistResponse.QcWorklistItem> items;
        if (total == 0) {
            items = List.of();
        } else if (hasExtendedFilters) {
            items = repository.findQcWorklistItems(
                    date, scId, scProductId, snapshotStepId, normalizedStatus, restrictedSections, size, page * size);
        } else {
            items = repository.findQcWorklistItems(date, restrictedSections, size, page * size);
        }
        int totalPages = (int) Math.ceil((double) total / size);
        return new QcWorklistResponse(date, page, size, total, totalPages, items);
    }

    @Transactional(readOnly = true)
    public QcWorklistSummaryResponse qcSummary(LocalDate date, AuthenticatedUser actor) {
        Objects.requireNonNull(actor, "actor must not be null");

        SectionScope scope = sectionScopeResolver.resolve(actor.userId(), actor.roles());
        if (!scope.allSections() && scope.sectionIds().isEmpty()) {
            return new QcWorklistSummaryResponse(date, List.of());
        }
        Set<UUID> restrictedSections = scope.allSections() ? null : scope.sectionIds();
        List<QcWorklistSummaryResponse.QcSummaryItem> items =
                repository.findQcWorklistSummary(date, actor.userId(), restrictedSections);
        return new QcWorklistSummaryResponse(date, items);
    }

    @Transactional(readOnly = true)
    public java.util.Map<String, Object> boardSummary(
            LocalDate fromDate,
            LocalDate toDate,
            UUID sectionId,
            UUID userId,
            UUID vendorId,
            String scNumber,
            String poNumber,
            UUID productId,
            UUID operationId) {
        LocalDate from = fromDate != null ? fromDate : LocalDate.now().minusDays(7);
        LocalDate to = toDate != null ? toDate : LocalDate.now().plusDays(1);
        return repository.findBoardSummaryS8(from, to, sectionId, userId, vendorId, scNumber, poNumber, productId, operationId);
    }

    @Transactional(readOnly = true)
    public PmSectionBoardResponse sectionBoard(
            LocalDate date,
            UUID sectionId,
            AuthenticatedUser actor,
            boolean canManage) {
        Objects.requireNonNull(date, "date must not be null");
        Objects.requireNonNull(actor, "actor must not be null");

        List<PmSectionBoardResponse.BoardStepSummary> items = repository.findBoardStepSummaries(date, sectionId);
        return new PmSectionBoardResponse(date, sectionId, items);
    }

    @Transactional(readOnly = true)
    public PmBoardPiecesResponse boardPieces(
            LocalDate date,
            UUID sectionId,
            UUID operationId,
            String status,
            Integer pageParam,
            Integer sizeParam,
            AuthenticatedUser actor,
            boolean canManage) {
        Objects.requireNonNull(date, "date must not be null");
        Objects.requireNonNull(actor, "actor must not be null");

        int page = normalizePage(pageParam);
        int size = normalizeSize(sizeParam);
        String normalizedStatus = normalizeOperationStatus(status);

        long total = repository.countBoardPieces(date, sectionId, operationId, normalizedStatus);
        List<PmBoardPiecesResponse.BoardPieceItem> items = total == 0
                ? List.of()
                : repository.findBoardPieces(date, sectionId, operationId, normalizedStatus, size, page * size);
        int totalPages = (int) Math.ceil((double) total / size);
        return new PmBoardPiecesResponse(
                date, sectionId, operationId, normalizedStatus, page, size, total, totalPages, items);
    }

    private static int normalizePage(Integer pageParam) {
        if (pageParam == null) {
            return 0;
        }
        if (pageParam < 0) {
            throw new ValidationException("page must be >= 0");
        }
        return pageParam;
    }

    private static int normalizeSize(Integer sizeParam) {
        if (sizeParam == null) {
            return DEFAULT_PAGE_SIZE;
        }
        if (sizeParam < 1 || sizeParam > MAX_PAGE_SIZE) {
            throw new ValidationException("size must be between 1 and " + MAX_PAGE_SIZE);
        }
        return sizeParam;
    }

    private static String normalizeOperationStatus(String status) {
        if (status == null || status.isBlank()) {
            return null;
        }
        String upper = status.trim().toUpperCase();
        try {
            PieceOperationStatus.valueOf(upper);
        } catch (IllegalArgumentException ex) {
            throw new ValidationException("Invalid operation status: " + status);
        }
        return upper;
    }

    private static String normalizeQcWorklistStatus(String status) {
        if (status == null || status.isBlank()) {
            return null;
        }
        String upper = status.trim().toUpperCase();
        if (!"QC_PENDING".equals(upper) && !"QC_IN_PROGRESS".equals(upper) && !"READY".equals(upper)) {
            throw new ValidationException("QC worklist status must be QC_PENDING, QC_IN_PROGRESS, or READY");
        }
        return upper;
    }
}
