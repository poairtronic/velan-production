package com.velan.production.notification.api;

import com.velan.production.notification.api.domain.MailOutcome;

public interface MailGatewayPort {

    MailSendResult send(String to, String subject, String body);

    default MailSendResult sendWithAttachment(
            String to,
            String subject,
            String body,
            String attachmentFilename,
            byte[] attachmentBytes,
            String contentType) {
        return send(to, subject, body);
    }

    record MailSendResult(MailOutcome outcome, String errorMessage) {
        public static MailSendResult sent() {
            return new MailSendResult(MailOutcome.SENT, null);
        }

        public static MailSendResult retryable(String errorMessage) {
            return new MailSendResult(MailOutcome.RETRYABLE_FAILURE, errorMessage);
        }

        public static MailSendResult permanent(String errorMessage) {
            return new MailSendResult(MailOutcome.PERMANENT_FAILURE, errorMessage);
        }

        public static MailSendResult ambiguous(String errorMessage) {
            return new MailSendResult(MailOutcome.AMBIGUOUS, errorMessage);
        }
    }
}
