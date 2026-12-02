package com.velan.production.order.internal.domain;

public enum DynamicValuesExcelColumn {
    PRODUCT_CODE("Product Code", true),
    OPERATION_CODE("Operation Code", true),
    PARAMETERS_NAME("Parameters Name", true),
    MIN("Min", false),
    MAX("Max", false),
    TARGET("Target", true);

    private final String header;
    private final boolean required;

    DynamicValuesExcelColumn(String header, boolean required) {
        this.header = header;
        this.required = required;
    }

    public String header() {
        return header;
    }

    public boolean required() {
        return required;
    }
}
