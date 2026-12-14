package com.velan.production.notification.internal.infrastructure;

import com.velan.production.notification.api.domain.EmailMode;
import com.velan.production.notification.api.EmailProperties;
import com.velan.production.notification.api.MailGatewayPort;
import jakarta.mail.MessagingException;
import jakarta.mail.SendFailedException;
import jakarta.mail.internet.AddressException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailParseException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.List;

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
            return classifyMailSendException(ex);
        } catch (RuntimeException ex) {
            return MailSendResult.retryable(ex.getMessage());
        }
    }

    @Override
    public MailSendResult sendWithAttachment(
            String to,
            String subject,
            String body,
            String attachmentFilename,
            byte[] attachmentBytes,
            String contentType) {
        if (emailProperties.mode() == EmailMode.FAKE) {
            log.info("[FAKE EMAIL] to={} subject={} attachment={}", to, subject, attachmentFilename);
            return MailSendResult.sent();
        }
        if (emailProperties.mode() == EmailMode.DISABLED) {
            return MailSendResult.permanent("Email mode is DISABLED");
        }
        if (mailSender == null) {
            return MailSendResult.permanent("JavaMailSender bean is not configured");
        }
        try {
            jakarta.mail.internet.MimeMessage mimeMessage = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(mimeMessage, true, "UTF-8");
            if (emailProperties.from() != null && !emailProperties.from().isBlank()) {
                helper.setFrom(emailProperties.from());
            }
            helper.setTo(to);
            helper.setSubject(subject);
            helper.setText(body, false);
            helper.addAttachment(attachmentFilename, new ByteArrayResource(attachmentBytes), contentType);
            mailSender.send(mimeMessage);
            return MailSendResult.sent();
        } catch (MessagingException ex) {
            return MailSendResult.permanent(ex.getMessage());
        } catch (MailParseException | MailAuthenticationException ex) {
            return MailSendResult.permanent(ex.getMessage());
        } catch (MailSendException ex) {
            return classifyMailSendException(ex);
        } catch (RuntimeException ex) {
            return MailSendResult.retryable(ex.getMessage());
        }
    }

    private static MailSendResult classifyMailSendException(MailSendException ex) {
        List<Throwable> candidates = new ArrayList<>();
        candidates.add(ex);
        if (ex.getMessageExceptions() != null) {
            for (Exception me : ex.getMessageExceptions()) {
                candidates.add(me);
            }
        }

        for (Throwable root : candidates) {
            for (Throwable cur = root; cur != null; cur = getNextThrowable(cur)) {
                String simpleName = cur.getClass().getSimpleName();
                if ("MailConnectException".equals(simpleName) || cur instanceof ConnectException) {
                    return MailSendResult.retryable(cur.getMessage());
                }
                if (cur instanceof AddressException) {
                    return MailSendResult.permanent(cur.getMessage());
                }
                if ("SMTPSendFailedException".equals(simpleName) || "SMTPAddressFailedException".equals(simpleName)) {
                    int rc = extractReturnCode(cur);
                    if (rc >= 400 && rc < 500) {
                        return MailSendResult.retryable(cur.getMessage());
                    }
                    if (rc >= 500 && rc < 600) {
                        return MailSendResult.permanent(cur.getMessage());
                    }
                }
                if (cur instanceof SocketTimeoutException) {
                    String msg = cur.getMessage() != null ? cur.getMessage().toLowerCase() : "";
                    if (msg.contains("connect")) {
                        return MailSendResult.retryable(cur.getMessage());
                    }
                    return MailSendResult.ambiguous("SMTP timeout during send: " + cur.getMessage());
                }
                if (cur instanceof IOException) {
                    return MailSendResult.ambiguous("SMTP I/O failure during send: " + cur.getMessage());
                }
                if (cur instanceof SendFailedException) {
                    return MailSendResult.permanent(cur.getMessage());
                }
            }
        }
        return MailSendResult.retryable(ex.getMessage());
    }

    private static int extractReturnCode(Throwable cur) {
        try {
            Object rc = cur.getClass().getMethod("getReturnCode").invoke(cur);
            if (rc instanceof Integer i) {
                return i;
            }
        } catch (Exception ignored) {
        }
        return -1;
    }

    private static Throwable getNextThrowable(Throwable cur) {
        if (cur instanceof MessagingException me && me.getNextException() != null) {
            return me.getNextException();
        }
        return cur.getCause();
    }
}
