package com.velan.production.engineering.internal.application;

import com.velan.production.engineering.internal.domain.UnitRecord;
import com.velan.production.engineering.internal.domain.UnitRepository;
import com.velan.production.shared.error.MasterDataErrors;
import com.velan.production.shared.persistence.MasterDataQuerySupport;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reusable validation helper ensuring parameter unit codes reference an active unit in {@code units}.
 */
@Service
public class UnitValidationService {

    private final UnitRepository unitRepository;

    public UnitValidationService(UnitRepository unitRepository) {
        this.unitRepository = unitRepository;
    }

    @Transactional(readOnly = true)
    public String validateOptionalActiveUnitCode(String rawUnitCode) {
        String code = MasterDataQuerySupport.normalize(rawUnitCode);
        if (code.isEmpty()) {
            return null;
        }
        UnitRecord unit = unitRepository.findByCode(code)
                .orElseThrow(() -> MasterDataErrors.businessRule("Unknown unit code: " + code));
        if (!unit.active()) {
            throw MasterDataErrors.businessRule("Unit is inactive: " + code);
        }
        return unit.code();
    }
}
