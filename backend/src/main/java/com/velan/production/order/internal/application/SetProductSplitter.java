package com.velan.production.order.internal.application;

import com.velan.production.order.internal.domain.IntakeConstraints;
import com.velan.production.order.internal.domain.ProductNameNormalizer;
import com.velan.production.shared.error.ConflictException;
import com.velan.production.shared.error.ErrorCode;
import com.velan.production.shared.error.MasterDataErrors;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Pure domain splitter for Set products across manual entry, Excel import, and RM intake.
 * Splits {@code set = true} items into {@code "<name> hm"} and {@code "<name> lm"} with even quantities.
 */
@Component
public class SetProductSplitter {

    private static final int MAX_PRODUCT_NAME_LENGTH = 150;

    public enum ProductOrigin {
        PLAIN,
        SET_HM,
        SET_LM
    }

    public record LineInput(String productName, int quantity, boolean set) {
    }

    public record SplitProduct(String productName, int quantity, ProductOrigin origin) {
    }

    public List<SplitProduct> split(List<LineInput> inputs) {
        if (inputs == null || inputs.isEmpty()) {
            return List.of();
        }
        List<SplitProduct> result = new ArrayList<>(inputs.size() * 2);
        for (LineInput input : inputs) {
            if (input == null) {
                throw MasterDataErrors.businessRule("Product line must not be null");
            }
            splitInto(input, result);
        }
        if (result.size() > IntakeConstraints.MAX_PRODUCTS_PER_SIZE_CARD) {
            throw MasterDataErrors.businessRule(
                    "Size Card cannot exceed " + IntakeConstraints.MAX_PRODUCTS_PER_SIZE_CARD + " products");
        }
        Set<String> seenNormalized = new LinkedHashSet<>();
        for (SplitProduct product : result) {
            String norm = ProductNameNormalizer.normalize(product.productName());
            if (!seenNormalized.add(norm)) {
                throw new ConflictException(
                        ErrorCode.ERR_CONFLICT,
                        "Duplicate product on Size Card: " + product.productName());
            }
        }
        return result;
    }

    public List<SplitProduct> splitSingle(String productName, int quantity, boolean set) {
        return split(List.of(new LineInput(productName, quantity, set)));
    }

    private void splitInto(LineInput input, List<SplitProduct> out) {
        String trimmed = input.productName() == null ? "" : input.productName().trim();
        if (trimmed.isEmpty()) {
            throw MasterDataErrors.businessRule("Product name must not be blank");
        }
        int qty = input.quantity();
        if (!input.set()) {
            if (trimmed.length() > MAX_PRODUCT_NAME_LENGTH) {
                throw MasterDataErrors.businessRule(
                        "Product name must be at most " + MAX_PRODUCT_NAME_LENGTH + " characters");
            }
            if (qty < 1 || qty > IntakeConstraints.MAX_PRODUCT_QUANTITY) {
                throw MasterDataErrors.businessRule(
                        "Product quantity must be between 1 and " + IntakeConstraints.MAX_PRODUCT_QUANTITY);
            }
            out.add(new SplitProduct(trimmed, qty, ProductOrigin.PLAIN));
            return;
        }

        if (qty < 2) {
            throw MasterDataErrors.businessRule(
                    "Set product quantity must be at least 2 NOS (1 hm + 1 lm)");
        }
        if (qty % 2 != 0) {
            throw MasterDataErrors.businessRule(
                    "Set product quantity must be even to split into hm and lm (got " + qty + ")");
        }
        int halfQty = qty / 2;
        if (halfQty > IntakeConstraints.MAX_PRODUCT_QUANTITY) {
            throw MasterDataErrors.businessRule(
                    "Each set half quantity must be at most " + IntakeConstraints.MAX_PRODUCT_QUANTITY
                            + " (got " + halfQty + " per half)");
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.endsWith("hm") || lower.endsWith("lm")) {
            throw MasterDataErrors.businessRule(
                    "Product name already ends with hm/lm; clear Set flag or provide base name: " + trimmed);
        }
        String hmName = trimmed + " hm";
        String lmName = trimmed + " lm";
        if (hmName.length() > MAX_PRODUCT_NAME_LENGTH || lmName.length() > MAX_PRODUCT_NAME_LENGTH) {
            throw MasterDataErrors.businessRule(
                    "Derived set product name exceeds " + MAX_PRODUCT_NAME_LENGTH + " characters: " + trimmed);
        }
        out.add(new SplitProduct(hmName, halfQty, ProductOrigin.SET_HM));
        out.add(new SplitProduct(lmName, halfQty, ProductOrigin.SET_LM));
    }
}
