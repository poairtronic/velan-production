package com.velan.production.notification;

import com.icegreen.greenmail.configuration.GreenMailConfiguration;
import com.icegreen.greenmail.junit5.GreenMailExtension;
import com.icegreen.greenmail.util.ServerSetupTest;
import com.velan.production.notification.api.domain.EmailMode;
import com.velan.production.notification.api.EmailProperties;
import com.velan.production.notification.api.MailGatewayPort;
import com.velan.production.notification.internal.infrastructure.SmtpMailGateway;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SmtpMailGatewayGreenMailTest {

    @RegisterExtension
    static GreenMailExtension greenMail = new GreenMailExtension(ServerSetupTest.SMTP)
            .withConfiguration(GreenMailConfiguration.aConfig().withUser("smtpuser", "smtppass"))
            .withPerMethodLifecycle(false);

    @Test
    @SuppressWarnings("unchecked")
    void sendsRealSmtpMessageWithExpectedToFromSubjectAndBody() throws Exception {
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost("localhost");
        sender.setPort(greenMail.getSmtp().getPort());
        sender.setUsername("smtpuser");
        sender.setPassword("smtppass");

        ObjectProvider<JavaMailSender> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(sender);

        EmailProperties props = new EmailProperties(
                EmailMode.LIVE, "noreply@velan.test", 10, Duration.ofSeconds(10), Duration.ofMinutes(2), 30);
        SmtpMailGateway gateway = new SmtpMailGateway(provider, props);

        MailGatewayPort.MailSendResult result = gateway.send(
                "pm@velan.test",
                "QC Pending Disposition",
                "Piece P-101 is awaiting disposition.");

        assertThat(result.outcome()).isEqualTo(com.velan.production.notification.api.domain.MailOutcome.SENT);
        MimeMessage[] received = greenMail.getReceivedMessages();
        assertThat(received).hasSize(1);
        assertThat(received[0].getAllRecipients()[0].toString()).isEqualTo("pm@velan.test");
        assertThat(received[0].getFrom()[0].toString()).isEqualTo("noreply@velan.test");
        assertThat(received[0].getSubject()).isEqualTo("QC Pending Disposition");
        assertThat(received[0].getContent().toString()).contains("Piece P-101 is awaiting disposition.");
    }
}
