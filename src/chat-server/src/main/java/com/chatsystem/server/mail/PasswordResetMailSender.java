package com.chatsystem.server.mail;

/**
 * Abstraction for delivering password-reset emails via runtime-configured SMTP.
 * Implementations must never log plaintext passwords or SMTP credentials.
 */
public interface PasswordResetMailSender {

    boolean isConfigured();

    void sendTemporaryPassword(String recipientEmail, String fullName, String username, String temporaryPassword);
}
