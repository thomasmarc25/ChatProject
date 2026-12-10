package com.chatsystem.user;

import javax.swing.*;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/** Java Swing user workspace using the team's dark-sidebar reference. */
public final class UserApp extends JFrame {
    final CardLayout cards = new CardLayout();
    final JPanel content = new JPanel(cards);
    UserSessionProfile session;
    final DirectMessageTcpClient tcpClient;
    final DirectMessageTcpClient.PresenceConnection presenceConnection;
    final ChatPanel chat;
    final AccountPanel account;
    final PeoplePanel friends;
    private final FriendRequestsPanel requests;
    private final PeoplePanel people;
    private final JLabel whoLabel;
    private final Map<String, JButton> navigation = new LinkedHashMap<>();
    private final AtomicBoolean sessionClosed = new AtomicBoolean(false);
    private final Thread shutdownHook;

    public UserApp() {
        this(UserSessionProfile.DEMO_USER, DirectMessageTcpClient.fromEnvironment());
    }

    public UserApp(UserSessionProfile session) {
        this(session, DirectMessageTcpClient.fromEnvironment());
    }

    public UserApp(UserSessionProfile session, DirectMessageTcpClient tcpClient) {
        super("ChatSystem User — Màn hình chat chính (" + (session != null ? session.fullName() : ChatData.CURRENT_FULL_NAME) + ")");
        this.session = session != null ? session : UserSessionProfile.DEMO_USER;
        this.tcpClient = tcpClient != null ? tcpClient : DirectMessageTcpClient.fromEnvironment();
        this.chat = new ChatPanel(this.session, this.tcpClient);
        this.presenceConnection = this.tcpClient.isAuthenticated()
                ? this.tcpClient.openPresenceChannel(this.chat::onLiveDirectMessageReceived)
                : null;
        this.shutdownHook = this.tcpClient.isAuthenticated()
                ? new Thread(() -> closeSessionNow(true), "chat-user-presence-shutdown")
                : null;
        if (this.shutdownHook != null) {
            try {
                Runtime.getRuntime().addShutdownHook(this.shutdownHook);
            } catch (IllegalStateException ignored) {
                // JVM already shutting down
            }
        }
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                closeSessionNow(true);
            }

            @Override
            public void windowClosed(WindowEvent e) {
                closeSessionNow(false);
            }
        });
        this.chat.setOnGroupOpened(() -> showPage("Tin nhắn"));
        this.account = new AccountPanel(
                this.session,
                this.tcpClient.isAuthenticated(),
                this.tcpClient,
                this::handleAuthenticatedSwitch,
                () -> showPage("Tin nhắn"),
                this::switchToAdminWorkspace
        );
        boolean authenticated = this.tcpClient.isAuthenticated();
        var personalClient = authenticated ? this.tcpClient : null;
        this.friends = new PeoplePanel("Bạn bè", this::openChatForTarget, chat::openCreateGroupDialog, personalClient);
        this.requests = authenticated
                ? new FriendRequestsPanel(new FriendRequestService(personalClient), this.session.username()) : null;
        this.people = new PeoplePanel("Tìm người", this::openChatForTarget, chat::openCreateGroupDialog, personalClient);

        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setSize(1440, 900);
        setMinimumSize(new Dimension(1100, 700));
        setLocationRelativeTo(null);

        JPanel sidebar = new JPanel(new BorderLayout());
        sidebar.setBackground(Ui.NAV);
        sidebar.setPreferredSize(new Dimension(210, 0));
        sidebar.setBorder(BorderFactory.createEmptyBorder(26, 12, 18, 12));
        JPanel top = new JPanel();
        top.setOpaque(false);
        top.setLayout(new BoxLayout(top, BoxLayout.Y_AXIS));
        JLabel brand = new JLabel("ChatSystem User");
        brand.setForeground(Color.WHITE);
        brand.setFont(brand.getFont().deriveFont(Font.BOLD, 21));
        brand.setAlignmentX(LEFT_ALIGNMENT);
        brand.setBorder(BorderFactory.createEmptyBorder(0, 0, 28, 0));
        top.add(brand);
        JSeparator separator = new JSeparator(); separator.setForeground(new Color(0x374151));
        separator.setMaximumSize(new Dimension(Integer.MAX_VALUE, 1)); top.add(separator);
        top.add(Box.createVerticalStrut(28));

        content.add(chat, "Tin nhắn");
        content.add(friends, "Bạn bè");
        content.add(requests != null ? requests : new PeoplePanel("Yêu cầu kết bạn",
                this::openChatForTarget, chat::openCreateGroupDialog), "Yêu cầu kết bạn");
        content.add(people, "Tìm người");
        content.add(account, "Tài khoản");

        addNavigation(top, "Tin nhắn", "chat", () -> showPage("Tin nhắn"));
        addNavigation(top, "Bạn bè", "friends", () -> showPage("Bạn bè"));
        addNavigation(top, "Nhóm chat", "group", () -> showPage("Nhóm chat"));
        addNavigation(top, "Tìm kiếm", "search", () -> showPage("Tìm người"));
        addNavigation(top, "Yêu cầu kết bạn", "requests", () -> showPage("Yêu cầu kết bạn"));
        addNavigation(top, "Cài đặt", "settings", () -> showPage("Tài khoản"));
        sidebar.add(top, BorderLayout.NORTH);
        JPanel footer = new JPanel(new GridLayout(0, 1, 0, 7)); footer.setOpaque(false);
        this.whoLabel = new JLabel(this.session.fullName() + " (@" + this.session.username() + ")");
        this.whoLabel.setForeground(new Color(0xCBD5E1)); this.whoLabel.setFont(this.whoLabel.getFont().deriveFont(12f));
        this.account.setOnProfileUpdated(updated -> {
            this.session = updated;
            setTitle("ChatSystem User — Màn hình chat chính (" + updated.fullName() + ")");
            this.whoLabel.setText(updated.fullName() + " (@" + updated.username() + ")");
        });
        JLabel note = new JLabel(this.tcpClient.isAuthenticated()
                ? "TCP " + this.tcpClient.endpoint() + " · Đã xác thực"
                : "TCP " + this.tcpClient.endpoint() + " · Xem trước (chưa xác thực)");
        note.setForeground(new Color(0x9CA3AF)); note.setFont(note.getFont().deriveFont(11f));
        JButton logout = new JButton("Đăng xuất");
        logout.setForeground(new Color(0xCBD5E1)); logout.setBorderPainted(false);
        logout.setContentAreaFilled(false); logout.setHorizontalAlignment(SwingConstants.LEFT);
        logout.addActionListener(e -> performLogout());
        footer.add(logout); footer.add(this.whoLabel); footer.add(note); sidebar.add(footer, BorderLayout.SOUTH);
        add(sidebar, BorderLayout.WEST); add(content);
        showPage("Tin nhắn");
    }

    /**
     * Single reusable entry point to open a 1-to-1 private conversation with {@code targetUsername}
     * (callable from Friends list, User search, or any other screen).
     * Validates server block/messaging rules, adds the conversation if absent, and avoids duplicates on reopen.
     */
    public void openPrivateConversation(String targetUsername) {
        chat.openDirectConversation(targetUsername, () -> showPage("Tin nhắn"), null);
    }

    @Override
    public void dispose() {
        closeSessionNow(false);
        super.dispose();
    }

    private void openChatForTarget(String target) {
        openPrivateConversation(target);
    }

    private void handleAuthenticatedSwitch(
            DirectMessageTcpClient.AuthenticatedAccountPayload payload,
            DirectMessageTcpClient preparedClient
    ) {
        DirectMessageTcpClient authenticatedClient = preparedClient != null
                ? preparedClient
                : this.tcpClient.withSessionToken(payload.sessionToken());
        UserSessionProfile newProfile = UserSessionProfile.fromAuthenticatedPayload(payload);
        if ("ADMIN".equalsIgnoreCase(payload.role())) {
            if (MockLoginFrame.launchAdminWorkspace(this, newProfile, authenticatedClient) != null) {
                dispose();
            } else if (preparedClient != null) {
                Thread.startVirtualThread(preparedClient::close);
            }
            return;
        }
        new UserApp(newProfile, authenticatedClient).setVisible(true);
        dispose();
    }

    private void performLogout() {
        DirectMessageTcpClient cleanClient = this.tcpClient.withoutSession();
        closeSessionNow(false);
        new MockLoginFrame(cleanClient).setVisible(true);
        dispose();
    }

    void closeSessionNow(boolean synchronous) {
        if (!sessionClosed.compareAndSet(false, true)) {
            return;
        }
        if (shutdownHook != null) {
            try {
                Runtime.getRuntime().removeShutdownHook(shutdownHook);
            } catch (IllegalStateException ignored) {
                // Already executing shutdown hook
            }
        }
        if (presenceConnection != null) {
            presenceConnection.close();
        }
        if (!tcpClient.isAuthenticated()) {
            return;
        }
        if (synchronous) {
            try {
                tcpClient.logout();
            } catch (Exception ignored) {
                // Best-effort server session cleanup
            }
        } else {
            new SwingWorker<Void, Void>() {
                @Override
                protected Void doInBackground() {
                    try {
                        tcpClient.logout();
                    } catch (Exception ignored) {
                        // Best-effort server session cleanup when server is unreachable
                    }
                    return null;
                }
            }.execute();
        }
    }

    private void switchToAdminWorkspace() {
        if (MockLoginFrame.launchAdminWorkspace(this, this.session, this.tcpClient) != null) {
            dispose();
        }
    }

    private void addNavigation(JPanel parent, String name, String icon, Runnable action) {
        JButton button = new JButton(name, new NavigationIcon(icon));
        button.setHorizontalAlignment(SwingConstants.LEFT);
        button.setIconTextGap(12);
        button.setForeground(new Color(0xD1D5DB));
        button.setBackground(Ui.NAV);
        button.setBorder(BorderFactory.createEmptyBorder(14, 12, 14, 8));
        button.setBorderPainted(false);
        button.setFocusPainted(false);
        button.setAlignmentX(LEFT_ALIGNMENT);
        button.setMaximumSize(new Dimension(Integer.MAX_VALUE, 54));
        button.setPreferredSize(new Dimension(184, 54));
        button.addActionListener(e -> action.run());
        parent.add(button); parent.add(Box.createVerticalStrut(10));
        navigation.put(name, button);
    }

    void showPage(String name) {
        if (name.equals("Nhóm chat")) {
            cards.show(content, "Tin nhắn");
            chat.showGroups();
        } else {
            cards.show(content, name);
            if (name.equals("Tin nhắn")) chat.conversationList.groupsOnly(false);
            if (name.equals("Bạn bè")) friends.refreshFriends();
            if (name.equals("Yêu cầu kết bạn") && requests != null) requests.refresh();
            if (name.equals("Tìm người")) people.refreshFriends();
            if (name.equals("Tài khoản") && tcpClient.isAuthenticated()) account.refreshProfile();
        }
        String selected = switch (name) { case "Tìm người" -> "Tìm kiếm"; case "Tài khoản" -> "Cài đặt"; default -> name; };
        navigation.forEach((label, button) -> {
            boolean active = label.equals(selected);
            button.setBackground(active ? Ui.BLUE : Ui.NAV);
            button.setForeground(active ? Color.WHITE : new Color(0xD1D5DB));
            button.setFont(button.getFont().deriveFont(active ? Font.BOLD : Font.PLAIN));
        });
    }

    public static void main(String[] args) {
        boolean directUser = false;
        String requestedUser = null;
        String host = null;
        int port = -1;

        if (args != null) {
            for (int i = 0; i < args.length; i++) {
                String arg = args[i];
                if ("--direct-user".equalsIgnoreCase(arg)) {
                    directUser = true;
                } else if (arg.toLowerCase(Locale.ROOT).startsWith("--user=")) {
                    requestedUser = arg.substring("--user=".length()).strip();
                    directUser = true;
                } else if ("--user".equalsIgnoreCase(arg) && i + 1 < args.length) {
                    requestedUser = args[++i].strip();
                    directUser = true;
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

        final boolean openDirect = directUser;
        final String targetUsername = requestedUser;
        final DirectMessageTcpClient client = DirectMessageTcpClient.forEndpoint(host, port);

        SwingUtilities.invokeLater(() -> {
            Ui.setup();
            MockLoginFrame login = new MockLoginFrame(client);
            if (openDirect && targetUsername != null) login.usernameField.setText(targetUsername);
            login.setVisible(true);
        });
    }
}
