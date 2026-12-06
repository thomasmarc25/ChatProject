package com.chatsystem.server.mail;

import jakarta.mail.internet.MimeMessage;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.Properties;

/**
 * Runtime-configured SMTP delivery using Spring's {@link JavaMailSenderImpl}.
 * Reads all SMTP settings from runtime properties / environment variables
 * ({@code CHAT_SMTP_HOST}, {@code CHAT_SMTP_PORT}, {@code CHAT_SMTP_USERNAME},
 * {@code CHAT_SMTP_PASSWORD}, {@code CHAT_SMTP_FROM}, {@code CHAT_SMTP_AUTH},
 * {@code CHAT_SMTP_STARTTLS}, {@code CHAT_SMTP_SSL}).
 * Never logs passwords or credentials.
 */
@Component
public class SmtpPasswordResetMailSender implements PasswordResetMailSender {

    private final String host;
    private final int port;
    private final String username;
    private final String password;
    private final String fromAddress;
    private final boolean authEnabled;
    private final boolean startTlsEnabled;
    private final boolean sslEnabled;
    private final int connectTimeoutMs;
    private final int readTimeoutMs;

    public SmtpPasswordResetMailSender(
            @Value("${chat.mail.host:}") String host,
            @Value("${chat.mail.port:587}") int port,
            @Value("${chat.mail.username:}") String username,
            @Value("${chat.mail.password:}") String password,
            @Value("${chat.mail.from:no-reply@chatsystem.local}") String fromAddress,
            @Value("${chat.mail.auth:true}") boolean authEnabled,
            @Value("${chat.mail.starttls:true}") boolean startTlsEnabled,
            @Value("${chat.mail.ssl:false}") boolean sslEnabled,
            @Value("${chat.mail.connect-timeout-ms:5000}") int connectTimeoutMs,
            @Value("${chat.mail.read-timeout-ms:5000}") int readTimeoutMs
    ) {
        this.host = host == null ? "" : host.strip();
        this.port = port > 0 ? port : 587;
        this.username = username == null ? "" : username.strip();
        this.password = password == null ? "" : password;
        String resolvedFrom = fromAddress == null ? "" : fromAddress.strip();
        this.fromAddress = resolvedFrom.isEmpty()
                ? (!this.username.isEmpty() ? this.username : "no-reply@chatsystem.local")
                : resolvedFrom;
        this.authEnabled = authEnabled && !this.username.isEmpty();
        this.startTlsEnabled = startTlsEnabled;
        this.sslEnabled = sslEnabled;
        this.connectTimeoutMs = connectTimeoutMs > 0 ? connectTimeoutMs : 5_000;
        this.readTimeoutMs = readTimeoutMs > 0 ? readTimeoutMs : 5_000;
    }

    @Override
    public boolean isConfigured() {
        return !host.isEmpty();
    }

    @Override
    public void sendTemporaryPassword(String recipientEmail, String fullName, String username, String temporaryPassword) {
        if (!isConfigured()) {
            throw new MailSendException("SMTP host is not configured.");
        }

        JavaMailSenderImpl mailSender = buildMailSender();
        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, false, StandardCharsets.UTF_8.name());
            helper.setFrom(fromAddress);
            helper.setTo(recipientEmail);
            helper.setSubject("ChatSystem — Khôi phục mật khẩu tài khoản");

            String safeName = (fullName == null || fullName.isBlank()) ? username : fullName;
            String body = """
                    Xin chào %s,

                    Hệ thống ChatSystem đã nhận được yêu cầu khôi phục mật khẩu cho tài khoản @%s.

                    Mật khẩu tạm thời mới của bạn là: %s

                    Vui lòng đăng nhập bằng mật khẩu mới này và đổi lại mật khẩu trong mục Cài đặt -> Đổi mật khẩu để đảm bảo an toàn.

                    Trân trọng,
                    ChatSystem
                    """.formatted(safeName, username, temporaryPassword);

            helper.setText(body, false);
            mailSender.send(message);
        } catch (MailException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new MailSendException("SMTP delivery failed", ex);
        }
    }

    private JavaMailSenderImpl buildMailSender() {
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost(host);
        sender.setPort(port);
        sender.setDefaultEncoding(StandardCharsets.UTF_8.name());
        if (authEnabled) {
            sender.setUsername(username);
            sender.setPassword(password);
        }
        Properties props = sender.getJavaMailProperties();
        props.put("mail.transport.protocol", "smtp");
        props.put("mail.smtp.auth", Boolean.toString(authEnabled));
        props.put("mail.smtp.starttls.enable", Boolean.toString(startTlsEnabled));
        props.put("mail.smtp.ssl.enable", Boolean.toString(sslEnabled));
        props.put("mail.smtp.connectiontimeout", Integer.toString(connectTimeoutMs));
        props.put("mail.smtp.timeout", Integer.toString(readTimeoutMs));
        props.put("mail.smtp.writetimeout", Integer.toString(readTimeoutMs));
        return sender;
    }
}
