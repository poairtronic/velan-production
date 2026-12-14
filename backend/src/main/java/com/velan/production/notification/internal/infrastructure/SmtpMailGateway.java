package com.velan.production.notification.internal.infrastructure;

import com.velan.production.notification.api.EmailMode;
import com.velan.production.notification.api.EmailProperties;
import com.velan.production.notification.api.MailGatewayPort;
import jakarta.mail.SendFailedException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailParseException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

import java.net.SocketTimeoutException;

@Component
public class SmtpMailGateway implements MailGatewayPort {

    private static final Logger log = LoggerFactory.getLogger(SmtpMailGateway.class);

    private final JavaMailSender mailSender;
    private final EmailProperties emailProperties;

    public SmtpMailGateway(ObjectProvider<JavaMailSender> mailSenderProvider, EmailProperties emailProperties) {
        this.mailSender = mailSenderProvider != null ? mailSenderProvider.getIfAvailable() : null;
        this.emailProperties = emailProperties != null ? emailProperties : EmailProperties.defaults();
    }

    @Override
    public MailSendResult send(String to, String subject, String body) {
        if (emailProperties.mode() == EmailMode.FAKE) {
            log.info("[FAKE EMAIL] to={} subject={}", to, subject);
            return MailSendResult.sent();
        }
        if (emailProperties.mode() == EmailMode.DISABLED) {
            return MailSendResult.permanent("Email mode is DISABLED");
        }
        if (mailSender == null) {
            return MailSendResult.permanent("JavaMailSender bean is not configured");
        }
        try {
            SimpleMailMessage message = new SimpleMailMessage();
            if (emailProperties.from() != null && !emailProperties.from().isBlank()) {
                message.setFrom(emailProperties.from());
            }
            message.setTo(to);
            message.setSubject(subject);
            message.setText(body);
            mailSender.send(message);
            return MailSendResult.sent();
        } catch (MailParseException | MailAuthenticationException ex) {
            return MailSendResult.permanent(ex.getMessage());
        } catch (MailSendException ex) {
            if (hasCause(ex, SocketTimeoutException.class)) {
                return MailSendResult.ambiguous("SMTP timeout: " + ex.getMessage());
            }
            if (hasCause(ex, SendFailedException.class)) {
                return MailSendResult.permanent(ex.getMessage());
            }
            return MailSendResult.retryable(ex.getMessage());
        } catch (RuntimeException ex) {
            return MailSendResult.retryable(ex.getMessage());
        }
    }

    private static boolean hasCause(Throwable ex, Class<? extends Throwable> type) {
        Throwable cur = ex;
        while (cur != null) {
            if (type.isInstance(cur)) {
                return true;
            }
            cur = cur.getCause();
        }
        return false;
    }
}
