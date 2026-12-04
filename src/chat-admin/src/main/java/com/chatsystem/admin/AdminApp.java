package com.chatsystem.admin;

import com.chatsystem.admin.theme.AppTheme;
import com.chatsystem.admin.ui.AdminMainFrame;
import com.chatsystem.user.DirectMessageTcpClient;
import com.chatsystem.user.MockLoginFrame;

import javax.swing.SwingUtilities;
import java.util.Locale;

/**
 * Entry point for the unified ChatSystem Admin + User Swing desktop application.
 * Normal launch opens the real login screen ({@link MockLoginFrame}), which routes
 * authenticated {@code ADMIN} accounts to {@link AdminMainFrame} and {@code USER}
 * accounts to {@code UserApp}. Pass {@code --preview} for an unauthenticated UI preview
 * (no server session token is granted).
 */
public final class AdminApp {

    private AdminApp() {
        // Entry-point class
    }

    public static void main(String[] args) {
        boolean previewMode = false;
        String host = null;
        int port = -1;

        if (args != null) {
            for (String arg : args) {
                if ("--preview".equalsIgnoreCase(arg)) {
                    previewMode = true;
                } else if (arg.toLowerCase(Locale.ROOT).startsWith("--host=")) {
                    host = arg.substring("--host=".length()).strip();
                } else if (arg.toLowerCase(Locale.ROOT).startsWith("--port=")) {
                    try {
                        port = Integer.parseInt(arg.substring("--port=".length()).strip());
                    } catch (NumberFormatException ignored) {
                        port = -1;
                    }
                }
            }
        }

        final boolean openPreview = previewMode;
        final DirectMessageTcpClient client = (host != null || port > 0)
                ? new DirectMessageTcpClient(host, port)
                : DirectMessageTcpClient.fromEnvironment();

        SwingUtilities.invokeLater(() -> {
            AppTheme.setupLookAndFeel();
            if (openPreview) {
                AdminMainFrame mainFrame = new AdminMainFrame();
                mainFrame.setVisible(true);
            } else {
                new MockLoginFrame(client).setVisible(true);
            }
        });
    }
}
