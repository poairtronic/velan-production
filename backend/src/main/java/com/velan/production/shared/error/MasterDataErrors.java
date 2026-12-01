package com.velan.production.shared.error;

import java.util.UUID;

/**
 * Standard 404, 409, and 422 exception factories for master-data services.
 */
public final class MasterDataErrors {

    private MasterDataErrors() {
    }

    public static NotFoundException notFound(String entityName, UUID id) {
        return new NotFoundException(entityName + " not found: " + id);
    }

    public static ConflictException duplicateCode(String entityName, String code) {
        return new ConflictException(ErrorCode.ERR_CONFLICT, entityName + " code already exists: " + code);
    }

    public static ConflictException duplicateName(String entityName, String name) {
        return new ConflictException(ErrorCode.ERR_CONFLICT, entityName + " name already exists: " + name);
    }

    public static ConflictException staleVersion(String entityName, UUID id) {
        return new ConflictException(
                ErrorCode.ERR_CONFLICT,
                entityName + " was modified concurrently; reload and retry: " + id);
    }

    public static BusinessRuleException businessRule(String message) {
        return new BusinessRuleException(message);
    }
}
