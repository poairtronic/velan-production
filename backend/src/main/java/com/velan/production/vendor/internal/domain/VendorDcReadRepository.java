package com.velan.production.vendor.internal.domain;

import com.velan.production.vendor.api.VendorDcDtos.InwardCandidatesResponse;
import com.velan.production.vendor.api.VendorDcDtos.ProductVendorStatusResponse;
import com.velan.production.vendor.api.VendorDcDtos.VendorAttentionResponse;
import com.velan.production.vendor.api.VendorDcDtos.VendorDcDetailResponse;
import com.velan.production.vendor.api.VendorDcDtos.VendorDcPageResponse;
import com.velan.production.vendor.api.domain.VendorDcSource;
import com.velan.production.vendor.api.domain.VendorDcStatus;
import java.util.UUID;

public interface VendorDcReadRepository {

    VendorDcPageResponse listVendorDcs(
            UUID scId,
            UUID scProductId,
            UUID vendorId,
            VendorDcStatus status,
            VendorDcSource source,
            int page,
            int size);

    VendorDcDetailResponse getVendorDcDetail(UUID dcId);

    InwardCandidatesResponse getInwardCandidates(UUID dcId);

    ProductVendorStatusResponse getProductVendorStatus(UUID scProductId);

    VendorAttentionResponse getVendorAttention();
}
