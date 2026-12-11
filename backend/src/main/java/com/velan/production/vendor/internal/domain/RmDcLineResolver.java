package com.velan.production.vendor.internal.domain;

import com.velan.production.vendor.api.domain.RmDcAttentionCode;
import com.velan.production.vendor.api.domain.VendorDcStatus;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Pure, DB-free Phase 35.3 resolver for RM {@code VENDOR_DC} lines.
 * Maps an {@link RmDcLine} against preloaded Production context into an {@link RmDcResolution}
 * and evaluates RM revisions against existing tracker state without guessing or silent drops.
 */
public final class RmDcLineResolver {

    public record ScCandidate(UUID scId, String rmScRef, String scNumber, boolean cancelled) {
    }

    public record ProductCandidate(UUID scProductId, UUID scId, String productName, int quantity) {
    }

    public record StepCandidate(
            UUID snapshotStepId,
            UUID scProductId,
            String operationName,
            boolean unresolved,
            int alreadySentQty) {
    }

    public record VendorCandidate(UUID vendorId, String vendorCode, String vendorName) {
    }

    public record OpenManualDc(
            UUID trackerId,
            UUID scProductId,
            UUID snapshotStepId,
            UUID vendorId,
            String dcNumber) {
    }

    public record ResolutionContext(
            List<ScCandidate> scCandidates,
            List<ProductCandidate> products,
            List<StepCandidate> vendorSteps,
            List<VendorCandidate> vendors,
            List<OpenManualDc> openManualDcs) {

        public ResolutionContext {
            scCandidates = scCandidates == null ? List.of() : List.copyOf(scCandidates);
            products = products == null ? List.of() : List.copyOf(products);
            vendorSteps = vendorSteps == null ? List.of() : List.copyOf(vendorSteps);
            vendors = vendors == null ? List.of() : List.copyOf(vendors);
            openManualDcs = openManualDcs == null ? List.of() : List.copyOf(openManualDcs);
        }
    }

    public record ExistingTrackerState(
            int quantitySent,
            int taggedQty,
            int rmReceivedQty,
            VendorDcStatus rmReturnStatus) {
    }

    public record RevisionEvaluation(
            boolean applyUpdate,
            int nextQuantitySent,
            int nextRmReceivedQty,
            VendorDcStatus nextRmReturnStatus,
            List<RmDcAttentionCode> flags,
            String detail) {

        public RevisionEvaluation {
            flags = flags == null ? List.of() : List.copyOf(flags);
        }
    }

    public RmDcResolution resolve(RmDcLine line, ResolutionContext context) {
        Objects.requireNonNull(line, "line must not be null");
        Objects.requireNonNull(context, "context must not be null");

        if (line.receivedQuantity() > line.dispatchedQuantity()) {
            return RmDcResolution.unresolved(
                    RmDcAttentionCode.RM_DC_RECEIVED_EXCEEDS_SENT,
                    "DC " + line.dcNumber() + " receivedQuantity (" + line.receivedQuantity()
                            + ") exceeds dispatchedQuantity (" + line.dispatchedQuantity() + ")");
        }

        ScResolution scResolution = resolveSc(line, context.scCandidates());
        if (scResolution.failure() != null) {
            return scResolution.failure();
        }
        ScCandidate sc = scResolution.sc();
        if (sc.cancelled()) {
            return RmDcResolution.unresolved(
                    RmDcAttentionCode.RM_DC_SC_CANCELLED,
                    "Size Card " + sc.scNumber() + " is CANCELLED");
        }

        List<ProductCandidate> scProducts = context.products().stream()
                .filter(p -> Objects.equals(p.scId(), sc.scId()))
                .toList();
        ProductResolution productResolution = resolveProduct(line, sc, scProducts);
        if (productResolution.failure() != null) {
            return productResolution.failure();
        }
        ProductCandidate product = productResolution.product();

        List<StepCandidate> productSteps = context.vendorSteps().stream()
                .filter(s -> Objects.equals(s.scProductId(), product.scProductId()))
                .toList();
        StepResolution stepResolution = resolveStep(line, product, productSteps);
        if (stepResolution.failure() != null) {
            return stepResolution.failure();
        }
        StepCandidate step = stepResolution.step();

        VendorCandidate vendor = resolveVendor(line, context.vendors());
        UUID vendorId = vendor == null ? null : vendor.vendorId();
        boolean vendorAutoCreateNeeded = vendor == null;

        if (duplicatesManualDc(line, product.scProductId(), step.snapshotStepId(), vendorId, context.openManualDcs())) {
            return RmDcResolution.unresolved(
                    RmDcAttentionCode.RM_DC_DUPLICATES_MANUAL,
                    "RM DC " + line.dcNumber() + " duplicates an open MANUAL DC");
        }

        boolean capacityConflict = (step.alreadySentQty() + line.dispatchedQuantity()) > product.quantity();
        return RmDcResolution.resolved(
                sc.scId(),
                product.scProductId(),
                step.snapshotStepId(),
                vendorId,
                vendorAutoCreateNeeded,
                capacityConflict);
    }

    public RevisionEvaluation evaluateRevision(ExistingTrackerState existing, RmDcLine line) {
        Objects.requireNonNull(existing, "existing must not be null");
        Objects.requireNonNull(line, "line must not be null");

        List<RmDcAttentionCode> flags = new ArrayList<>();
        List<String> details = new ArrayList<>();

        if (line.receivedQuantity() > line.dispatchedQuantity()) {
            flags.add(RmDcAttentionCode.RM_DC_RECEIVED_EXCEEDS_SENT);
            details.add("receivedQuantity (" + line.receivedQuantity()
                    + ") exceeds dispatchedQuantity (" + line.dispatchedQuantity() + ")");
        }

        if (line.dispatchedQuantity() < existing.taggedQty() || line.receivedQuantity() < existing.taggedQty()) {
            flags.add(RmDcAttentionCode.RM_DC_QTY_BELOW_TAGGED);
            details.add("RM quantities (sent=" + line.dispatchedQuantity()
                    + ", received=" + line.receivedQuantity()
                    + ") dropped below already-tagged quantity (" + existing.taggedQty() + ")");
        }

        if (isStatusRegressed(existing.rmReturnStatus(), line.returnStatus())) {
            flags.add(RmDcAttentionCode.RM_DC_STATUS_REGRESSED);
            details.add("RM return status regressed from " + existing.rmReturnStatus()
                    + " to " + line.returnStatus());
        }

        if (!flags.isEmpty()) {
            return new RevisionEvaluation(
                    false,
                    existing.quantitySent(),
                    existing.rmReceivedQty(),
                    existing.rmReturnStatus(),
                    flags,
                    String.join("; ", details));
        }

        return new RevisionEvaluation(
                true,
                line.dispatchedQuantity(),
                line.receivedQuantity(),
                line.returnStatus(),
                List.of(),
                null);
    }

    private record ScResolution(ScCandidate sc, RmDcResolution failure) {
    }

    private ScResolution resolveSc(RmDcLine line, List<ScCandidate> candidates) {
        if (line.rmScId() != null) {
            List<ScCandidate> byRef = candidates.stream()
                    .filter(c -> c.rmScRef() != null && c.rmScRef().trim().equals(line.rmScId()))
                    .toList();
            if (byRef.size() == 1) {
                return new ScResolution(byRef.getFirst(), null);
            }
            if (byRef.size() > 1) {
                return new ScResolution(null, RmDcResolution.unresolved(
                        RmDcAttentionCode.RM_DC_SC_UNKNOWN,
                        "Multiple Size Cards matched rmScId " + line.rmScId()));
            }
        }

        List<ScCandidate> byNumber = candidates.stream()
                .filter(c -> c.scNumber() != null && c.scNumber().trim().equalsIgnoreCase(line.sizeCardNo()))
                .toList();
        List<ScCandidate> rmMatches = byNumber.stream()
                .filter(c -> c.rmScRef() != null && !c.rmScRef().isBlank())
                .toList();
        if (rmMatches.size() == 1) {
            return new ScResolution(rmMatches.getFirst(), null);
        }
        if (rmMatches.size() > 1) {
            return new ScResolution(null, RmDcResolution.unresolved(
                    RmDcAttentionCode.RM_DC_SC_UNKNOWN,
                    "Ambiguous Size Card number " + line.sizeCardNo() + " across multiple RM Size Cards"));
        }
        boolean hasNonRmMatch = byNumber.stream()
                .anyMatch(c -> c.rmScRef() == null || c.rmScRef().isBlank());
        if (hasNonRmMatch) {
            return new ScResolution(null, RmDcResolution.unresolved(
                    RmDcAttentionCode.RM_DC_SC_MATCH_NON_RM,
                    "Size Card " + line.sizeCardNo() + " matched a non-RM Size Card"));
        }

        return new ScResolution(null, RmDcResolution.unresolved(
                RmDcAttentionCode.RM_DC_SC_UNKNOWN,
                "No Size Card found for rmScId=" + line.rmScId() + ", scNumber=" + line.sizeCardNo()));
    }

    private record ProductResolution(ProductCandidate product, RmDcResolution failure) {
    }

    private ProductResolution resolveProduct(
            RmDcLine line,
            ScCandidate sc,
            List<ProductCandidate> scProducts) {
        List<ProductCandidate> matches = scProducts.stream()
                .filter(p -> RmDcLine.normalizeName(p.productName()).equals(line.normalizedProductName()))
                .toList();
        if (matches.size() == 1) {
            return new ProductResolution(matches.getFirst(), null);
        }
        if (matches.isEmpty()) {
            String hmNorm = line.normalizedProductName() + "hm";
            String lmNorm = line.normalizedProductName() + "lm";
            boolean hasHm = scProducts.stream()
                    .anyMatch(p -> RmDcLine.normalizeName(p.productName()).equals(hmNorm));
            boolean hasLm = scProducts.stream()
                    .anyMatch(p -> RmDcLine.normalizeName(p.productName()).equals(lmNorm));
            if (hasHm && hasLm) {
                return new ProductResolution(null, RmDcResolution.unresolved(
                        RmDcAttentionCode.RM_DC_SET_SPLIT_REQUIRED,
                        "Set item '" + line.productName() + "' on SC " + sc.scNumber() + " requires PM hm/lm split"));
            }
            return new ProductResolution(null, RmDcResolution.unresolved(
                    RmDcAttentionCode.RM_DC_PRODUCT_UNMATCHED,
                    "No product matched '" + line.productName() + "' on SC " + sc.scNumber()));
        }
        return new ProductResolution(null, RmDcResolution.unresolved(
                RmDcAttentionCode.RM_DC_PRODUCT_UNMATCHED,
                "Multiple products (" + matches.size() + ") matched '" + line.productName()
                        + "' on SC " + sc.scNumber()));
    }

    private record StepResolution(StepCandidate step, RmDcResolution failure) {
    }

    private StepResolution resolveStep(
            RmDcLine line,
            ProductCandidate product,
            List<StepCandidate> productSteps) {
        List<StepCandidate> byName = productSteps.stream()
                .filter(s -> RmDcLine.normalizeName(s.operationName()).equals(line.normalizedProcessName()))
                .toList();
        if (byName.size() == 1) {
            return new StepResolution(byName.getFirst(), null);
        }

        List<StepCandidate> unresolvedSteps = productSteps.stream()
                .filter(s -> s.unresolved())
                .toList();
        if (unresolvedSteps.size() == 1) {
            return new StepResolution(unresolvedSteps.getFirst(), null);
        }

        return new StepResolution(null, RmDcResolution.unresolved(
                RmDcAttentionCode.RM_DC_STEP_AMBIGUOUS,
                "Could not uniquely resolve VENDOR step for process '" + line.processName()
                        + "' on product '" + product.productName() + "'"));
    }

    private VendorCandidate resolveVendor(RmDcLine line, List<VendorCandidate> vendors) {
        if (line.vendorCode() == null) {
            return null;
        }
        return vendors.stream()
                .filter(v -> v.vendorCode() != null && v.vendorCode().trim().equalsIgnoreCase(line.vendorCode()))
                .findFirst()
                .orElse(null);
    }

    private boolean duplicatesManualDc(
            RmDcLine line,
            UUID scProductId,
            UUID snapshotStepId,
            UUID vendorId,
            List<OpenManualDc> openManualDcs) {
        if (vendorId == null) {
            return false;
        }
        return openManualDcs.stream().anyMatch(m ->
                Objects.equals(m.vendorId(), vendorId)
                        && ((Objects.equals(m.scProductId(), scProductId)
                                && Objects.equals(m.snapshotStepId(), snapshotStepId))
                        || (m.dcNumber() != null && m.dcNumber().trim().equalsIgnoreCase(line.dcNumber()))));
    }

    private boolean isStatusRegressed(VendorDcStatus previous, VendorDcStatus next) {
        if (previous == null || next == null) {
            return false;
        }
        return statusRank(next) < statusRank(previous);
    }

    private int statusRank(VendorDcStatus status) {
        return switch (status) {
            case NOT_RECEIVED, OPEN -> 0;
            case PARTIAL -> 1;
            case RECEIVED -> 2;
            case SHORT_CLOSED, CANCELLED -> 3;
        };
    }
}
