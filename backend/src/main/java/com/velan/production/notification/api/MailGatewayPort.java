package com.velan.production.notification.api;

public interface MailGatewayPort {

    MailSendResult send(String to, String subject, String body);

    enum Outcome {
        SENT,
        RETRYABLE_FAILURE,
        PERMANENT_FAILURE,
        AMBIGUOUS
    }

    record MailSendResult(Outcome outcome, String errorMessage) {
        public static MailSendResult sent() {
            return new MailSendResult(Outcome.SENT, null);
        }

        public static MailSendResult retryable(String errorMessage) {
            return new MailSendResult(Outcome.RETRYABLE_FAILURE, errorMessage);
        }

        public static MailSendResult permanent(String errorMessage) {
            return new MailSendResult(Outcome.PERMANENT_FAILURE, errorMessage);
        }

        public static MailSendResult ambiguous(String errorMessage) {
            return new MailSendResult(Outcome.AMBIGUOUS, errorMessage);
        }
    }
}
