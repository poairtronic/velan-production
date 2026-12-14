package com.velan.production.notification;

import com.velan.production.notification.api.domain.EmailMode;
import com.velan.production.notification.api.EmailProperties;
import com.velan.production.notification.api.MailGatewayPort;
import com.velan.production.notification.internal.infrastructure.SmtpMailGateway;
import jakarta.mail.MessagingException;
import jakarta.mail.SendFailedException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.Map;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SmtpMailGatewayFailureTest {

    private static SmtpMailGateway gatewayWith(JavaMailSender sender) {
        @SuppressWarnings("unchecked")
        ObjectProvider<JavaMailSender> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(sender);
        EmailProperties props = new EmailProperties(
                EmailMode.LIVE, "noreply@velan.test", 10, Duration.ofSeconds(10), Duration.ofMinutes(5), 30);
        return new SmtpMailGateway(provider, props);
    }

    @Test
    void connectRefusedReturnsRetryable() throws Exception {
        int unusedPort;
        try (ServerSocket ss = new ServerSocket(0)) {
            unusedPort = ss.getLocalPort();
        }
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost("127.0.0.1");
        sender.setPort(unusedPort);
        Properties p = sender.getJavaMailProperties();
        p.put("mail.smtp.connectiontimeout", "1000");

        MailGatewayPort.MailSendResult res = gatewayWith(sender).send("to@velan.test", "Sub", "Body");
        assertThat(res.outcome()).isEqualTo(com.velan.production.notification.api.domain.MailOutcome.RETRYABLE_FAILURE);
    }

    @Test
    void readTimeoutAfterDataReturnsAmbiguous() {
        JavaMailSender sender = mock(JavaMailSender.class);
        MessagingException me = new MessagingException("send", new SocketTimeoutException("Read timed out"));
        doThrow(new MailSendException("failed", null, Map.of("msg", me)))
                .when(sender).send(any(SimpleMailMessage.class));

        MailGatewayPort.MailSendResult res = gatewayWith(sender).send("to@velan.test", "Sub", "Body");
        assertThat(res.outcome()).isEqualTo(com.velan.production.notification.api.domain.MailOutcome.AMBIGUOUS);
    }

    @Test
    void smtp4xxReturnsRetryable() throws Exception {
        try (ServerSocket server = new ServerSocket(0)) {
            Thread t = new Thread(() -> {
                try (Socket s = server.accept();
                     BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream()));
                     PrintWriter out = new PrintWriter(s.getOutputStream(), true)) {
                    out.println("220 localhost ESMTP");
                    String line;
                    while ((line = in.readLine()) != null) {
                        if (line.startsWith("EHLO") || line.startsWith("HELO")) {
                            out.println("250 localhost");
                        } else if (line.startsWith("MAIL FROM:")) {
                            out.println("451 4.3.0 Temporary local problem");
                        } else if (line.startsWith("RSET")) {
                            out.println("250 OK");
                        } else if (line.startsWith("QUIT")) {
                            out.println("221 Bye");
                            break;
                        }
                    }
                } catch (Exception ignored) {
                }
            });
            t.setDaemon(true);
            t.start();

            JavaMailSenderImpl sender = new JavaMailSenderImpl();
            sender.setHost("127.0.0.1");
            sender.setPort(server.getLocalPort());
            sender.getJavaMailProperties().put("mail.smtp.timeout", "2000");
            MailGatewayPort.MailSendResult res = gatewayWith(sender).send("to@velan.test", "Sub", "Body");
            assertThat(res.outcome()).isEqualTo(com.velan.production.notification.api.domain.MailOutcome.RETRYABLE_FAILURE);
        }
    }

    @Test
    void smtp5xxReturnsPermanent() {
        JavaMailSender sender = mock(JavaMailSender.class);
        SendFailedException ex5xx = new SendFailedException("550 5.1.1 User unknown");
        doThrow(new MailSendException("failed", null, Map.of("msg", ex5xx)))
                .when(sender).send(any(SimpleMailMessage.class));

        MailGatewayPort.MailSendResult res = gatewayWith(sender).send("to@velan.test", "Sub", "Body");
        assertThat(res.outcome()).isEqualTo(com.velan.production.notification.api.domain.MailOutcome.PERMANENT_FAILURE);
    }
}
