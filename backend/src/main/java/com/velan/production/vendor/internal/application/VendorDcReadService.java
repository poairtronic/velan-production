package com.velan.production.vendor.internal.application;

import com.velan.production.shared.error.ValidationException;
import com.velan.production.shared.security.PermissionService;
import com.velan.production.vendor.api.VendorDcDtos.InwardCandidatesResponse;
import com.velan.production.vendor.api.VendorDcDtos.ProductVendorStatusResponse;
import com.velan.production.vendor.api.VendorDcDtos.VendorAttentionResponse;
import com.velan.production.vendor.api.VendorDcDtos.VendorDcDetailResponse;
import com.velan.production.vendor.api.VendorDcDtos.VendorDcPageResponse;
import com.velan.production.vendor.api.domain.VendorDcSource;
import com.velan.production.vendor.api.domain.VendorDcStatus;
import com.velan.production.vendor.internal.domain.VendorDcReadRepository;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class VendorDcReadService {

    public static final String PERMISSION_VENDOR_TRACKING_VIEW = "VENDOR_TRACKING_VIEW";
    public static final String PERMISSION_VENDOR_RETURN_TAG = "VENDOR_RETURN_TAG";
    public static final int MAX_PAGE_SIZE = 100;

    private final VendorDcReadRepository readRepository;
    private final PermissionService permissionService;

    @Autowired
    public VendorDcReadService(
            VendorDcReadRepository readRepository,
            PermissionService permissionService) {
        this.readRepository = Objects.requireNonNull(readRepository, "readRepository must not be null");
        this.permissionService = permissionService;
    }

    @Transactional(readOnly = true)
    public VendorDcPageResponse listVendorDcs(
            UUID scId,
            UUID scProductId,
            UUID vendorId,
            VendorDcStatus status,
            VendorDcSource source,
            int page,
            int size) {
        requirePermission(PERMISSION_VENDOR_TRACKING_VIEW);
        if (page < 0) {
            throw new ValidationException("page must be >= 0");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new ValidationException("size must be between 1 and " + MAX_PAGE_SIZE);
        }
        return readRepository.listVendorDcs(scId, scProductId, vendorId, status, source, page, size);
    }

    @Transactional(readOnly = true)
    public VendorDcDetailResponse getVendorDcDetail(UUID dcId) {
        requirePermission(PERMISSION_VENDOR_TRACKING_VIEW);
        if (dcId == null) {
            throw new ValidationException("dcId is required");
        }
        return readRepository.getVendorDcDetail(dcId);
    }

    @Transactional(readOnly = true)
    public InwardCandidatesResponse getInwardCandidates(UUID dcId) {
        requirePermission(PERMISSION_VENDOR_RETURN_TAG);
        if (dcId == null) {
            throw new ValidationException("dcId is required");
        }
        return readRepository.getInwardCandidates(dcId);
    }

    @Transactional(readOnly = true)
    public ProductVendorStatusResponse getProductVendorStatus(UUID scProductId) {
        requirePermission(PERMISSION_VENDOR_TRACKING_VIEW);
        if (scProductId == null) {
            throw new ValidationException("scProductId is required");
        }
        return readRepository.getProductVendorStatus(scProductId);
    }

    @Transactional(readOnly = true)
    public VendorAttentionResponse getVendorAttention() {
        requirePermission(PERMISSION_VENDOR_TRACKING_VIEW);
        return readRepository.getVendorAttention();
    }

    private void requirePermission(String perm) {
        if (permissionService != null && !permissionService.has(perm)) {
            throw new AccessDeniedException("Missing permission: " + perm);
        }
    }
}
