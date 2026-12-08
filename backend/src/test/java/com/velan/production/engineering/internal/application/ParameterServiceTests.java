package com.velan.production.engineering.internal.application;

import com.velan.production.engineering.api.ParameterCreateRequest;
import com.velan.production.engineering.api.ParameterResponse;
import com.velan.production.engineering.api.ParameterUpdateRequest;
import com.velan.production.engineering.internal.domain.ParameterDataType;
import com.velan.production.engineering.internal.domain.ParameterKind;
import com.velan.production.engineering.internal.domain.ParameterOptionRecord;
import com.velan.production.engineering.internal.domain.ParameterOptionRepository;
import com.velan.production.engineering.internal.domain.ParameterRecord;
import com.velan.production.engineering.internal.domain.ParameterRepository;
import com.velan.production.shared.audit.AuditService;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ParameterServiceTests {

    private static final Instant NOW = Instant.parse("2026-11-30T11:00:00Z");

    private ParameterRepository parameterRepository;
    private ParameterOptionRepository optionRepository;
    private UnitValidationService unitValidationService;
    private AuditService auditService;
    private ParameterService parameterService;
    private ParameterOptionService optionService;

    @BeforeEach
    void setUp() {
        parameterRepository = mock(ParameterRepository.class);
        optionRepository = mock(ParameterOptionRepository.class);
        unitValidationService = mock(UnitValidationService.class);
        auditService = mock(AuditService.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<Clock> clockProvider = mock(ObjectProvider.class);
        when(clockProvider.getIfAvailable(any())).thenReturn(Clock.fixed(NOW, ZoneOffset.UTC));
        parameterService = new ParameterService(
                parameterRepository, optionRepository, unitValidationService, auditService, clockProvider);
        optionService = new ParameterOptionService(parameterRepository, optionRepository, auditService);
    }

    @Test
    void staticNumericRequiresExpectedNumericAndForbidsBoolOrOption() {
        assertThrows(BusinessRuleException.class, () -> parameterService.create(
                new ParameterCreateRequest("P1", "N", ParameterKind.STATIC, ParameterDataType.NUMERIC, "mm", null, null, null)));
        assertThrows(BusinessRuleException.class, () -> parameterService.create(
                new ParameterCreateRequest("P1", "N", ParameterKind.STATIC, ParameterDataType.NUMERIC, "mm", BigDecimal.ONE, true, null)));
    }

    @Test
    void dynamicNumericForbidsExpectedValues() {
        assertThrows(BusinessRuleException.class, () -> parameterService.create(
                new ParameterCreateRequest("P1", "N", ParameterKind.DYNAMIC, ParameterDataType.NUMERIC, "mm", BigDecimal.TEN, null, null)));
    }

    @Test
    void nonNumericTypesForbidUnit() {
        for (ParameterDataType dt : List.of(
                ParameterDataType.YES_NO,
                ParameterDataType.SINGLE_SELECT,
                ParameterDataType.TEXT,
                ParameterDataType.SIGNATURE,
                ParameterDataType.IMAGE)) {
            assertThrows(BusinessRuleException.class, () -> parameterService.create(
                    new ParameterCreateRequest("P_" + dt, "Name", ParameterKind.DYNAMIC, dt, "mm", null, null, null)));
        }
    }

    @Test
    void staticYesNoAllowsOptionalBoolAndForbidsNumericOrOption() {
        when(parameterRepository.insert(any(), eq("YN1"), eq("Check"), eq(ParameterKind.STATIC),
                eq(ParameterDataType.YES_NO), eq(null), eq(null), eq(true), eq(null), eq(false), eq(NOW)))
                .thenReturn(new ParameterRecord(UUID.randomUUID(), "YN1", "Check", ParameterKind.STATIC,
                        ParameterDataType.YES_NO, null, null, true, null, true, 0L, NOW, NOW));

        ParameterResponse res = parameterService.create(
                new ParameterCreateRequest("YN1", "Check", ParameterKind.STATIC, ParameterDataType.YES_NO, null, null, true, null));
        assertEquals(true, res.expectedBool());

        assertThrows(BusinessRuleException.class, () -> parameterService.create(
                new ParameterCreateRequest("YN2", "Check", ParameterKind.STATIC, ParameterDataType.YES_NO, null, BigDecimal.ONE, true, null)));
    }

    @Test
    void staticSingleSelectForbidsExpectedOptionOnCreateAndTextSignatureImageForbidAllExpected() {
        assertThrows(BusinessRuleException.class, () -> parameterService.create(
                new ParameterCreateRequest("SS1", "Sel", ParameterKind.STATIC, ParameterDataType.SINGLE_SELECT, null, null, null, UUID.randomUUID())));

        for (ParameterDataType dt : List.of(ParameterDataType.TEXT, ParameterDataType.SIGNATURE, ParameterDataType.IMAGE)) {
            assertThrows(BusinessRuleException.class, () -> parameterService.create(
                    new ParameterCreateRequest("T_" + dt, "N", ParameterKind.STATIC, dt, null, null, true, null)));
        }
    }

    @Test
    void updateBlocksKindOrDataTypeChangeWhenInUseAndDeactivatesOptionsWhenUnusedChangesFromSingleSelect() {
        UUID inUseId = UUID.randomUUID();
        when(parameterRepository.findById(inUseId)).thenReturn(Optional.of(
                new ParameterRecord(inUseId, "P1", "Name", ParameterKind.DYNAMIC, ParameterDataType.NUMERIC,
                        "mm", null, null, null, true, 1L, NOW, NOW)));

        assertThrows(ConflictException.class, () -> parameterService.update(inUseId,
                new ParameterUpdateRequest("Name", ParameterKind.STATIC, ParameterDataType.TEXT, null, null, null, null)));

        UUID unusedId = UUID.randomUUID();
        when(parameterRepository.findById(unusedId)).thenReturn(Optional.of(
                new ParameterRecord(unusedId, "P2", "Sel", ParameterKind.STATIC, ParameterDataType.SINGLE_SELECT,
                        null, null, null, null, true, 0L, NOW, NOW)));
        when(parameterRepository.update(eq(unusedId), eq("Text"), eq(ParameterKind.DYNAMIC), eq(ParameterDataType.TEXT),
                eq(null), eq(null), eq(null), eq(null), eq(false), eq(NOW)))
                .thenReturn(new ParameterRecord(unusedId, "P2", "Text", ParameterKind.DYNAMIC, ParameterDataType.TEXT,
                        null, null, null, null, true, 0L, NOW, NOW));

        ParameterResponse updated = parameterService.update(unusedId,
                new ParameterUpdateRequest("Text", ParameterKind.DYNAMIC, ParameterDataType.TEXT, null, null, null, null));
        assertEquals(ParameterDataType.TEXT, updated.dataType());
        verify(optionRepository).deactivateAllByParameterId(unusedId);
    }

    @Test
    void optionDeactivateBlockedWhenReferencedAsExpectedOptionId() {
        UUID paramId = UUID.randomUUID();
        UUID optId = UUID.randomUUID();
        when(parameterRepository.findById(paramId)).thenReturn(Optional.of(
                new ParameterRecord(paramId, "SS", "Sel", ParameterKind.STATIC, ParameterDataType.SINGLE_SELECT,
                        null, null, null, optId, true, 0L, NOW, NOW)));
        when(optionRepository.findByIdAndParameterId(optId, paramId)).thenReturn(Optional.of(
                new ParameterOptionRecord(optId, paramId, "OPT1", "Option 1", 1, true)));

        assertThrows(ConflictException.class, () -> optionService.updateStatus(paramId, optId, false, "retire"));
    }

    @Test
    void reorderRequiresExactSetOfParameterOptionIds() {
        UUID paramId = UUID.randomUUID();
        UUID opt1 = UUID.randomUUID();
        UUID opt2 = UUID.randomUUID();
        when(parameterRepository.findById(paramId)).thenReturn(Optional.of(
                new ParameterRecord(paramId, "SS", "Sel", ParameterKind.DYNAMIC, ParameterDataType.SINGLE_SELECT,
                        null, null, null, null, true, 0L, NOW, NOW)));
        when(optionRepository.findByParameterId(paramId)).thenReturn(List.of(
                new ParameterOptionRecord(opt1, paramId, "A", "A", 1, true),
                new ParameterOptionRecord(opt2, paramId, "B", "B", 2, true)));

        assertThrows(BusinessRuleException.class, () -> optionService.reorder(paramId, List.of(opt1)));
        assertThrows(BusinessRuleException.class, () -> optionService.reorder(paramId, List.of(opt1, opt1)));
    }

    @Test
    void isOptionalAllowedOnlyForTextParametersOnCreateAndUpdate() {
        for (ParameterDataType dt : List.of(
                ParameterDataType.NUMERIC,
                ParameterDataType.YES_NO,
                ParameterDataType.SINGLE_SELECT,
                ParameterDataType.SIGNATURE,
                ParameterDataType.IMAGE)) {
            BigDecimal expNum = dt == ParameterDataType.NUMERIC ? BigDecimal.ONE : null;
            ParameterKind kind = dt == ParameterDataType.NUMERIC ? ParameterKind.STATIC : ParameterKind.DYNAMIC;
            assertThrows(BusinessRuleException.class, () -> parameterService.create(
                    new ParameterCreateRequest("OPT_" + dt, "N", kind, dt, null, expNum, null, null, true)));
        }

        UUID textId = UUID.randomUUID();
        when(parameterRepository.insert(any(), eq("NOTE"), eq("Operator Note"), eq(ParameterKind.DYNAMIC),
                eq(ParameterDataType.TEXT), eq(null), eq(null), eq(null), eq(null), eq(true), eq(NOW)))
                .thenReturn(new ParameterRecord(textId, "NOTE", "Operator Note", ParameterKind.DYNAMIC,
                        ParameterDataType.TEXT, null, null, null, null, true, 0L, NOW, NOW, true));

        ParameterResponse created = parameterService.create(
                new ParameterCreateRequest("NOTE", "Operator Note", ParameterKind.DYNAMIC,
                        ParameterDataType.TEXT, null, null, null, null, true));
        assertEquals(true, created.isOptional());

        UUID numId = UUID.randomUUID();
        when(parameterRepository.findById(numId)).thenReturn(Optional.of(
                new ParameterRecord(numId, "NUM", "Num", ParameterKind.STATIC, ParameterDataType.NUMERIC,
                        "mm", BigDecimal.TEN, null, null, true, 0L, NOW, NOW, false)));
        assertThrows(BusinessRuleException.class, () -> parameterService.update(numId,
                new ParameterUpdateRequest("Num", ParameterKind.STATIC, ParameterDataType.NUMERIC,
                        "mm", BigDecimal.TEN, null, null, true)));
    }
}
