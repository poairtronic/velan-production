package com.velan.production.order.internal.application;

import com.velan.production.integration.api.RmScContractDtos.RmScContractItem;
import com.velan.production.integration.api.RmScContractDtos.RmScContractPayload;
import com.velan.production.integration.api.domain.RmScStatus;
import com.velan.production.order.internal.domain.IntakeConstraints;
import com.velan.production.order.internal.domain.ProductNameNormalizer;
import com.velan.production.order.internal.domain.RmAttentionReasonCode;
import com.velan.production.order.internal.domain.SetHalf;
import com.velan.production.order.internal.domain.SetProductOrigin;
import com.velan.production.shared.error.BusinessRuleException;
import com.velan.production.shared.error.ConflictException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Pure, stateless validator for RM Size Card payloads (zero DB access).
 * Enforces Po's Q1, Q2, Q3, Q10, Q11, and Q13 rules using {@link SetProductSplitter},
 * {@link IntakeConstraints}, and {@link ProductNameNormalizer}.
 */
@Component
public class RmIntakeValidator {

    private static final int MAX_PO_SC_LENGTH = 64;
    private static final int MAX_PRODUCT_NAME_LENGTH = 150;

    private final SetProductSplitter setProductSplitter;

    public RmIntakeValidator() {
        this(new SetProductSplitter());
    }

    @org.springframework.beans.factory.annotation.Autowired
    public RmIntakeValidator(SetProductSplitter setProductSplitter) {
        this.setProductSplitter = setProductSplitter;
    }

    public record ValidationFlag(
            RmAttentionReasonCode reasonCode,
            String rmScId,
            String rmItemId,
            String scNumber,
            String detail) {
    }

    public record ExpandedLine(
            String rmItemId,
            String partNumber,
            String productName,
            String normalizedName,
            int quantity,
            SetProductOrigin origin,
            SetHalf setHalf,
            boolean isSetSource) {
    }

    public record ValidationResult(
            boolean accepted,
            List<ExpandedLine> expandedLines,
            List<ValidationFlag> flags) {

        public ValidationResult {
            expandedLines = expandedLines == null ? List.of() : List.copyOf(expandedLines);
            flags = flags == null ? List.of() : List.copyOf(flags);
        }
    }

    public ValidationResult validate(RmScContractPayload payload) {
        if (payload == null) {
            return new ValidationResult(
                    false,
                    List.of(),
                    List.of(new ValidationFlag(
                            RmAttentionReasonCode.MISSING_RM_SC_ID, null, null, null, "Payload is null")));
        }

        List<ValidationFlag> flags = new ArrayList<>();
        String rmScId = trimToNull(payload.rmScId());
        String scNumber = trimToNull(payload.scNumber());
        String poNumber = trimToNull(payload.poNumber());

        if (rmScId == null) {
            flags.add(new ValidationFlag(
                    RmAttentionReasonCode.MISSING_RM_SC_ID, null, null, scNumber, "Missing mandatory rmScId"));
        }
        if (scNumber == null) {
            flags.add(new ValidationFlag(
                    RmAttentionReasonCode.BLANK_SC_NUMBER, rmScId, null, null, "Missing or blank scNumber"));
        } else if (scNumber.length() > MAX_PO_SC_LENGTH) {
            flags.add(new ValidationFlag(
                    RmAttentionReasonCode.SC_NUMBER_TOO_LONG, rmScId, null, scNumber,
                    "scNumber exceeds " + MAX_PO_SC_LENGTH + " characters"));
        }
        if (poNumber == null) {
            flags.add(new ValidationFlag(
                    RmAttentionReasonCode.BLANK_PO_NUMBER, rmScId, null, scNumber, "Missing or blank poNumber"));
        } else if (poNumber.length() > MAX_PO_SC_LENGTH) {
            flags.add(new ValidationFlag(
                    RmAttentionReasonCode.PO_NUMBER_TOO_LONG, rmScId, null, scNumber,
                    "poNumber exceeds " + MAX_PO_SC_LENGTH + " characters"));
        }
        if (RmScStatus.parseOrNull(payload.status()) == null) {
            flags.add(new ValidationFlag(
                    RmAttentionReasonCode.UNKNOWN_RM_STATUS, rmScId, null, scNumber,
                    "Unknown RM status: " + payload.status()));
        }

        List<RmScContractItem> items = payload.rmItems();
        if (items == null || items.isEmpty()) {
            flags.add(new ValidationFlag(
                    RmAttentionReasonCode.EMPTY_ITEMS, rmScId, null, scNumber, "RM Size Card has no items"));
            return new ValidationResult(false, List.of(), flags);
        }

        List<SetProductSplitter.LineInput> splitterInputs = new ArrayList<>(items.size());
        List<RmScContractItem> lineSourceItems = new ArrayList<>(items.size());
        Set<String> seenExpandedNormalized = new LinkedHashSet<>();
        int projectedExpandedCount = 0;

        for (RmScContractItem item : items) {
            String rmItemId = item == null ? null : trimToNull(item.rmItemId());
            if (item == null) {
                flags.add(new ValidationFlag(
                        RmAttentionReasonCode.MISSING_RM_ITEM_ID, rmScId, null, scNumber, "Item is null"));
                continue;
            }
            if (rmItemId == null) {
                flags.add(new ValidationFlag(
                        RmAttentionReasonCode.MISSING_RM_ITEM_ID, rmScId, null, scNumber, "Missing mandatory rmItemId"));
            }

            String partName = trimToNull(item.partName());
            if (partName == null) {
                flags.add(new ValidationFlag(
                        RmAttentionReasonCode.BLANK_PART_NAME, rmScId, rmItemId, scNumber,
                        "partName is null/blank (never falls back to material or sc.productName)"));
            }

            boolean isSet = Boolean.TRUE.equals(item.isSet());
            projectedExpandedCount += isSet ? 2 : 1;

            Integer exactQty = validateItemQuantity(item.quantity(), isSet, rmScId, rmItemId, scNumber, flags);

            if (partName != null) {
                if (!isSet) {
                    if (partName.length() > MAX_PRODUCT_NAME_LENGTH) {
                        flags.add(new ValidationFlag(
                                RmAttentionReasonCode.PRODUCT_NAME_TOO_LONG, rmScId, rmItemId, scNumber,
                                "partName exceeds " + MAX_PRODUCT_NAME_LENGTH + " characters"));
                    }
                    String norm = ProductNameNormalizer.normalize(partName);
                    if (!seenExpandedNormalized.add(norm)) {
                        flags.add(new ValidationFlag(
                                RmAttentionReasonCode.DUPLICATE_PRODUCT_IN_SC, rmScId, rmItemId, scNumber,
                                "Duplicate normalized product name in SC: " + partName));
                    }
                } else {
                    String lower = partName.toLowerCase(Locale.ROOT);
                    if (lower.endsWith("hm") || lower.endsWith("lm")) {
                        flags.add(new ValidationFlag(
                                RmAttentionReasonCode.SET_NAME_ALREADY_SUFFIXED, rmScId, rmItemId, scNumber,
                                "partName already ends with hm/lm with isSet=true: " + partName));
                    } else {
                        String hmName = partName + " hm";
                        String lmName = partName + " lm";
                        if (hmName.length() > MAX_PRODUCT_NAME_LENGTH || lmName.length() > MAX_PRODUCT_NAME_LENGTH) {
                            flags.add(new ValidationFlag(
                                    RmAttentionReasonCode.PRODUCT_NAME_TOO_LONG, rmScId, rmItemId, scNumber,
                                    "Derived set product name exceeds " + MAX_PRODUCT_NAME_LENGTH + " characters"));
                        }
                        if (!seenExpandedNormalized.add(ProductNameNormalizer.normalize(hmName))
                                || !seenExpandedNormalized.add(ProductNameNormalizer.normalize(lmName))) {
                            flags.add(new ValidationFlag(
                                    RmAttentionReasonCode.DUPLICATE_PRODUCT_IN_SC, rmScId, rmItemId, scNumber,
                                    "Duplicate normalized set product name in SC: " + partName));
                        }
                    }
                }
            }

            if (partName != null && exactQty != null) {
                splitterInputs.add(new SetProductSplitter.LineInput(partName, exactQty, isSet));
                lineSourceItems.add(item);
            }
        }

        if (projectedExpandedCount > IntakeConstraints.MAX_PRODUCTS_PER_SIZE_CARD) {
            flags.add(new ValidationFlag(
                    RmAttentionReasonCode.PRODUCT_CAP_EXCEEDED, rmScId, null, scNumber,
                    "Expanded products (" + projectedExpandedCount + ") exceed max "
                            + IntakeConstraints.MAX_PRODUCTS_PER_SIZE_CARD));
        }

        if (!flags.isEmpty()) {
            return new ValidationResult(false, List.of(), flags);
        }

        List<SetProductSplitter.SplitProduct> splitProducts;
        try {
            splitProducts = setProductSplitter.split(splitterInputs);
        } catch (ConflictException ex) {
            flags.add(new ValidationFlag(
                    RmAttentionReasonCode.DUPLICATE_PRODUCT_IN_SC, rmScId, null, scNumber, ex.getMessage()));
            return new ValidationResult(false, List.of(), flags);
        } catch (BusinessRuleException ex) {
            flags.add(new ValidationFlag(
                    RmAttentionReasonCode.SET_QUANTITY_INVALID, rmScId, null, scNumber, ex.getMessage()));
            return new ValidationResult(false, List.of(), flags);
        }

        List<ExpandedLine> expanded = new ArrayList<>(splitProducts.size());
        int splitIdx = 0;
        for (RmScContractItem src : lineSourceItems) {
            boolean isSet = Boolean.TRUE.equals(src.isSet());
            int count = isSet ? 2 : 1;
            for (int i = 0; i < count; i++) {
                SetProductSplitter.SplitProduct sp = splitProducts.get(splitIdx++);
                SetHalf half = switch (sp.origin()) {
                    case PLAIN -> null;
                    case SET_HM -> SetHalf.HM;
                    case SET_LM -> SetHalf.LM;
                };
                expanded.add(new ExpandedLine(
                        trimToNull(src.rmItemId()),
                        trimToNull(src.partNumber()),
                        sp.productName(),
                        ProductNameNormalizer.normalize(sp.productName()),
                        sp.quantity(),
                        sp.origin(),
                        half,
                        isSet));
            }
        }

        String mainName = trimToNull(payload.productName());
        if (mainName != null) {
            String mainNorm = ProductNameNormalizer.normalize(mainName);
            boolean singleSetSource = lineSourceItems.size() == 1
                    && Boolean.TRUE.equals(lineSourceItems.getFirst().isSet());
            boolean alreadyPresent = singleSetSource || expanded.stream().anyMatch(l -> {
                String norm = ProductNameNormalizer.normalize(l.productName());
                if (norm.equals(mainNorm)) {
                    return true;
                }
                return l.isSetSource() && (norm.equals(mainNorm + "hm") || norm.equals(mainNorm + "lm"));
            });
            if (!alreadyPresent) {
                int mainQty = (payload.targetQuantity() != null && payload.targetQuantity().intValue() > 0)
                        ? payload.targetQuantity().intValue()
                        : 1;
                expanded.add(0, new ExpandedLine(
                        null,
                        null,
                        mainName,
                        mainNorm,
                        mainQty,
                        SetProductOrigin.PLAIN,
                        null,
                        false));
            }
        }

        return new ValidationResult(true, expanded, List.of());
    }

    private static Integer validateItemQuantity(
            BigDecimal qty,
            boolean isSet,
            String rmScId,
            String rmItemId,
            String scNumber,
            List<ValidationFlag> flags) {
        if (qty == null) {
            flags.add(new ValidationFlag(
                    RmAttentionReasonCode.INVALID_QUANTITY_FORMAT, rmScId, rmItemId, scNumber, "Missing quantity"));
            return null;
        }
        if (qty.signum() <= 0) {
            flags.add(new ValidationFlag(
                    RmAttentionReasonCode.NON_POSITIVE_QUANTITY, rmScId, rmItemId, scNumber,
                    "Quantity must be >= 1 (got " + qty.toPlainString() + ")"));
            return null;
        }
        BigDecimal normalized = qty.stripTrailingZeros();
        if (normalized.scale() > 0) {
            flags.add(new ValidationFlag(
                    RmAttentionReasonCode.FRACTIONAL_QUANTITY, rmScId, rmItemId, scNumber,
                    "Fractional quantity is not allowed (got " + qty.toPlainString() + ")"));
            return null;
        }
        int intQty;
        try {
            intQty = normalized.intValueExact();
        } catch (ArithmeticException ex) {
            flags.add(new ValidationFlag(
                    RmAttentionReasonCode.QUANTITY_EXCEEDS_MAX, rmScId, rmItemId, scNumber,
                    "Quantity exceeds maximum integer range"));
            return null;
        }

        if (!isSet) {
            if (intQty > IntakeConstraints.MAX_PRODUCT_QUANTITY) {
                flags.add(new ValidationFlag(
                        RmAttentionReasonCode.QUANTITY_EXCEEDS_MAX, rmScId, rmItemId, scNumber,
                        "Non-set quantity must be <= " + IntakeConstraints.MAX_PRODUCT_QUANTITY + " (got " + intQty + ")"));
                return null;
            }
            return intQty;
        }

        if (intQty < 2 || intQty % 2 != 0 || intQty > IntakeConstraints.MAX_SET_TOTAL_QUANTITY) {
            flags.add(new ValidationFlag(
                    RmAttentionReasonCode.SET_QUANTITY_INVALID, rmScId, rmItemId, scNumber,
                    "Set total quantity must be even and between 2 and "
                            + IntakeConstraints.MAX_SET_TOTAL_QUANTITY + " (got " + intQty + ")"));
            return null;
        }
        return intQty;
    }

    private static String trimToNull(String s) {
        if (s == null) {
            return null;
        }
        String trimmed = s.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
