package com.velan.production.order.internal.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.velan.production.order.api.DynamicValuesCommitRequest;
import com.velan.production.order.api.DynamicValuesCommitResponse;
import com.velan.production.order.api.DynamicValuesPreviewResponse;
import com.velan.production.order.api.domain.DynamicValuesScopeType;
import com.velan.production.order.internal.application.DynamicValuesImportPreviewService.ParsedBatchPayload;
import com.velan.production.order.internal.application.DynamicValuesImportPreviewService.ValidatedValueItem;
import com.velan.production.order.internal.domain.ScStatus;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.idempotency.IdempotencyService;
import com.velan.production.shared.security.AuthenticatedUser;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import tools.jackson.databind.ObjectMapper;

class ToleranceImportNoSkipTests {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-21T10:00:00Z");

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void toleranceImportPreviewAndCommitSkipNoProduct() throws Exception {
        UUID userId = UUID.randomUUID();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        new AuthenticatedUser(userId, "designer@velan.local", List.of("DESIGNER"), true),
                        null,
                        List.of()));

        ImportBatchRepository repository = mock(ImportBatchRepository.class);
        DynamicValuesExcelParser parser = mock(DynamicValuesExcelParser.class);
        DynamicValuesTemplateGenerator templateGenerator = mock(DynamicValuesTemplateGenerator.class);
        ExcelImportProperties properties = new ExcelImportProperties(Duration.ofMinutes(30), "0 */15 * * * *");
        ObjectMapper objectMapper = new ObjectMapper();
        @SuppressWarnings("unchecked")
        ObjectProvider<Clock> clockProvider = mock(ObjectProvider.class);
        when(clockProvider.getIfAvailable(any())).thenReturn(Clock.fixed(FIXED_NOW, ZoneOffset.UTC));

        UUID scId = UUID.randomUUID();
        UUID poId = UUID.randomUUID();
        UUID prod1Id = UUID.randomUUID();
        UUID prod2Id = UUID.randomUUID();
        UUID opId = UUID.randomUUID();
        UUID paramId = UUID.randomUUID();
        UUID step1Id = UUID.randomUUID();
        UUID step2Id = UUID.randomUUID();

        ScStatus scStatus = ScStatus.values()[0];
        when(repository.findSizeCardScope(scId))
                .thenReturn(Optional.of(new ImportBatchRepository.SizeCardScopeRow(scId, "SC-100", poId, scStatus)));
        when(repository.findScopedProductsBySizeCard(scId)).thenReturn(List.of(
                new ImportBatchRepository.ScopedProductRow(scId, "SC-100", scStatus, prod1Id, UUID.randomUUID(), "Product A", 10),
                new ImportBatchRepository.ScopedProductRow(scId, "SC-100", scStatus, prod2Id, UUID.randomUUID(), "Product B", 20)));
        when(repository.findFrozenOperationStepsForProducts(any())).thenReturn(List.of(
                new ImportBatchRepository.FrozenOperationStepRow(prod1Id, step1Id, 1, opId, "OP-1", "Turning", true),
                new ImportBatchRepository.FrozenOperationStepRow(prod2Id, step2Id, 1, opId, "OP-1", "Turning", true)));
        when(repository.findOperationsByCodesLower(any())).thenReturn(List.of(
                new ImportBatchRepository.MasterOperationRow(opId, "OP-1", "Turning", true)));
        when(repository.findAllParameters()).thenReturn(List.of(
                new ImportBatchRepository.MasterParameterRow(paramId, "OD", "Outer Diameter", "DYNAMIC", "NUMERIC", true)));
        when(repository.findOperationParametersForOperations(any())).thenReturn(List.of(
                new ImportBatchRepository.OperationParamLinkRow(opId, paramId, "OD", "Outer Diameter", "DYNAMIC", "NUMERIC", true)));

        when(parser.parse(any(), eq("tolerances.xlsx"))).thenReturn(
                new DynamicValuesExcelParser.ParseResult(
                        true,
                        null,
                        null,
                        "hash",
                        2,
                        List.of(
                                new DynamicValuesExcelParser.ParsedRow(
                                        2, "Product A", "OP-1", "OD",
                                        new BigDecimal("9.5"), new BigDecimal("10.5"), new BigDecimal("10.0"), List.of()),
                                new DynamicValuesExcelParser.ParsedRow(
                                        3, "Product B", "OP-1", "OD",
                                        new BigDecimal("19.5"), new BigDecimal("20.5"), new BigDecimal("20.0"), List.of())),
                        List.of()));

        DynamicValuesImportPreviewService previewService = new DynamicValuesImportPreviewService(
                repository, parser, templateGenerator, properties, objectMapper, clockProvider);

        MockMultipartFile file = new MockMultipartFile(
                "file", "tolerances.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                new byte[] {1, 2, 3});

        DynamicValuesPreviewResponse preview = previewService.preview(DynamicValuesScopeType.SC, scId, file);
        assertEquals(2, preview.summary().totalRows());
        assertEquals(2, preview.summary().totalProducts());
        assertEquals(2, preview.summary().validProducts(), () -> "errors=" + preview.errors());
        assertEquals(0, preview.summary().failedProducts());

        // Commit path: all 2 products are committed without skipping any product
        IdempotencyService idempotencyService = mock(IdempotencyService.class);
        AuditService auditService = mock(AuditService.class);

        ParsedBatchPayload payload = new ParsedBatchPayload(
                DynamicValuesScopeType.SC,
                scId,
                List.of(
                        new ValidatedValueItem("Product A", scId, prod1Id, step1Id, opId, "OP-1", paramId, "OD", "Outer Diameter",
                                new BigDecimal("9.5"), new BigDecimal("10.5"), new BigDecimal("10.0"), 2),
                        new ValidatedValueItem("Product B", scId, prod2Id, step2Id, opId, "OP-1", paramId, "OD", "Outer Diameter",
                                new BigDecimal("19.5"), new BigDecimal("20.5"), new BigDecimal("20.0"), 3)));

        UUID batchId = preview.importBatchId();
        when(repository.lockImportBatchForUpdate(batchId)).thenReturn(Optional.of(
                new ImportBatchRepository.LockedImportBatchRow(
                        batchId,
                        DynamicValuesScopeType.SC,
                        scId,
                        "tolerances.xlsx",
                        2, 2, 2, 0,
                        objectMapper.writeValueAsString(payload),
                        "PREVIEW_READY",
                        "[]",
                        FIXED_NOW.plusSeconds(600),
                        userId,
                        FIXED_NOW)));
        when(repository.lockScProductsOrdered(any())).thenReturn(List.of(
                new ImportBatchRepository.LockedScProductDetailRow(prod1Id, scId, "SC-100", scStatus, UUID.randomUUID(), "Product A", 10),
                new ImportBatchRepository.LockedScProductDetailRow(prod2Id, scId, "SC-100", scStatus, UUID.randomUUID(), "Product B", 20)));
        when(repository.findScProductIdsWithPiecesOrStartedOperations(any())).thenReturn(Set.of());
        when(repository.findStepParametersForSteps(any())).thenReturn(List.of(
                new ImportBatchRepository.ScProductStepParamRow(UUID.randomUUID(), scId, prod1Id, step1Id, paramId, "OD", "Outer Diameter", "DYNAMIC", "NUMERIC"),
                new ImportBatchRepository.ScProductStepParamRow(UUID.randomUUID(), scId, prod2Id, step2Id, paramId, "OD", "Outer Diameter", "DYNAMIC", "NUMERIC")));
        when(repository.findProductDynamicCoverage(any())).thenReturn(List.of());

        DynamicValuesImportCommitService commitService = new DynamicValuesImportCommitService(
                repository, idempotencyService, auditService, objectMapper, clockProvider);

        DynamicValuesCommitResponse commit = commitService.commit(
                new DynamicValuesCommitRequest(batchId),
                "idem-key-no-skip");
        assertEquals("COMMITTED", commit.status());
        assertEquals(2, commit.summary().totalProducts());
        assertEquals(0, commit.summary().failedProducts());
    }
}
