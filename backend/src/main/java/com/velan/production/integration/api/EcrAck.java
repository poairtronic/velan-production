package com.velan.production.integration.api;

/**
 * Acknowledgement returned by ECR upon accepting an exception payload.
 */
public record EcrAck(String ecrReference, String reportId) {

    public EcrAck {
        if (ecrReference == null || ecrReference.isBlank()) {
            throw new IllegalArgumentException("ecrReference must not be blank");
        }
    }

    public EcrAck(String ecrReference) {
        this(ecrReference, null);
    }
}
