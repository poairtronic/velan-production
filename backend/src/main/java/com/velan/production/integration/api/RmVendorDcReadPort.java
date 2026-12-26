package com.velan.production.integration.api;

import java.util.List;

/**
 * Read-only port exposing RM V1 vendors and Type 1 DCs to other modules.
 */
public interface RmVendorDcReadPort {

    IntegrationResult<List<RmVendorDto>> fetchVendors();

    IntegrationResult<List<RmDcDto>> fetchType1Dcs();
}
