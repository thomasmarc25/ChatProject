package com.chatsystem.admin.ui;

import com.chatsystem.admin.components.HeaderPanel;
import com.chatsystem.admin.components.SidebarPanel;
import com.chatsystem.admin.data.MockUserRepository;
import com.chatsystem.admin.theme.AppTheme;
import com.chatsystem.user.DirectMessageTcpClient;
import com.chatsystem.user.UserSessionProfile;
import com.chatsystem.user.UserWorkspaceHost;

import javax.swing.JFrame;
import javax.swing.JPanel;
import javax.swing.SwingWorker;
import javax.swing.WindowConstants;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Main application frame for ChatSystem Admin.
 * Hosts the dark {@link SidebarPanel} organized into {@code Cá nhân} (6 embedded User pages
 * reused directly from {@code com.chatsystem.user.UserWorkspaceHost}, preserving the integrated
 * chat UI with the active authenticated session) and {@code Quản trị} (all 9 Administrator screens),
 * the 64px white {@link HeaderPanel}, and the {@link CardLayout} content deck.
 */
public class AdminMainFrame extends JFrame {

    private static final String CARD_PERSONAL_WORKSPACE = "PERSONAL_WORKSPACE";
    private static final String CARD_USER_MANAGEMENT = "USER_MANAGEMENT";
    private static final String CARD_LOGIN_HISTORY = "LOGIN_HISTORY";
    private static final String CARD_CHAT_GROUPS = "CHAT_GROUPS";
    private static final String CARD_SPAM_REPORTS = "SPAM_REPORTS";
    private static final String CARD_NEW_REGISTRATIONS = "NEW_REGISTRATIONS";
    private static final String CARD_REGISTRATION_CHART = "REGISTRATION_CHART";
    private static final String CARD_FRIEND_STATS = "FRIEND_STATS";
    private static final String CARD_USER_ACTIVITY = "USER_ACTIVITY";
    private static final String CARD_ACTIVITY_CHART = "ACTIVITY_CHART";

    private final UserSessionProfile session;
    private final DirectMessageTcpClient tcpClient;
    private final DirectMessageTcpClient.PresenceConnection presenceConnection;
    private final AtomicBoolean sessionClosed = new AtomicBoolean(false);
    private final Thread shutdownHook;
    private final SidebarPanel sidebarPanel;
    private final HeaderPanel headerPanel;
    private final CardLayout contentCardLayout;
    private final JPanel contentDeckPanel;

    private UserWorkspaceHost personalWorkspace;
    private UserManagementPanel userManagementPanel;
    private LoginHistoryPanel loginHistoryPanel;
    private ChatGroupManagementPanel chatGroupManagementPanel;
    private SpamReportPanel spamReportPanel;
    private NewUserRegistrationPanel newUserRegistrationPanel;
    private RegistrationChartPanel registrationChartPanel;
    private FriendStatisticsPanel friendStatisticsPanel;
    private UserActivityPanel userActivityPanel;
    private ActivityChartPanel activityChartPanel;

    public AdminMainFrame() {
        this(UserSessionProfile.DEMO_ADMIN, DirectMessageTcpClient.fromEnvironment().withoutSession());
    }

    public AdminMainFrame(UserSessionProfile session, DirectMessageTcpClient tcpClient) {
        super(buildFrameTitle(session, tcpClient, SidebarPanel.NAV_USERS));
        UserSessionProfile resolvedSession = session != null ? session : UserSessionProfile.DEMO_ADMIN;
        if (!resolvedSession.adminRole()) {
            throw new IllegalArgumentException("Chỉ tài khoản quản trị viên (ADMIN) mới được mở giao diện Quản trị.");
        }
        this.session = resolvedSession;
        this.tcpClient = tcpClient != null ? tcpClient : DirectMessageTcpClient.fromEnvironment().withoutSession();
        this.presenceConnection = this.tcpClient.isAuthenticated() ? this.tcpClient.openPresenceChannel() : null;
        this.shutdownHook = this.tcpClient.isAuthenticated()
                ? new Thread(() -> closeSessionNow(true), "chat-admin-presence-shutdown")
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
        this.sidebarPanel = new SidebarPanel(this.session, this.tcpClient);
        this.headerPanel = new HeaderPanel(this.session, this.tcpClient.isAuthenticated());
        this.contentCardLayout = new CardLayout();
        this.contentDeckPanel = new JPanel(contentCardLayout);

        initWindow();
        initShellLayout();
        if (this.presenceConnection != null) {
            this.presenceConnection.setDirectMessageListener(payload -> {
                UserWorkspaceHost host = this.personalWorkspace;
                if (host != null) {
                    host.onLiveDirectMessageReceived(payload);
                }
            });
        }
        bindNavigation();
    }

    private static String buildFrameTitle(UserSessionProfile session, DirectMessageTcpClient tcpClient, String section) {
        UserSessionProfile resolved = session != null ? session : UserSessionProfile.DEMO_ADMIN;
        boolean authenticated = tcpClient != null && tcpClient.isAuthenticated();
        if (authenticated) {
            return "ChatSystem Admin (" + resolved.displayLabel() + ") — " + section;
        }
        return "ChatSystem Admin (Xem trước) — " + section;
    }

    private void initWindow() {
        setDefaultCloseOperation(WindowConstants.EXIT_ON_CLOSE);
        setSize(AppTheme.DEFAULT_WINDOW_SIZE);
        setMinimumSize(AppTheme.MIN_WINDOW_SIZE);
        setResizable(true);
        setLocationRelativeTo(null);
    }

    private void initShellLayout() {
        JPanel rootPanel = new JPanel(new BorderLayout());
        rootPanel.setBackground(AppTheme.PAGE_BG);

        JPanel mainColumn = new JPanel(new BorderLayout());
        mainColumn.setBackground(AppTheme.PAGE_BG);

        // Reuse Member 1's actual Swing panels for all 6 personal destinations with the active session & TCP client
        this.personalWorkspace = new UserWorkspaceHost(
                this.session,
                true,
                this.tcpClient,
                this::navigateTo,
                null
        );

        MockUserRepository userRepository = new MockUserRepository();
        this.userManagementPanel = new UserManagementPanel(userRepository, this.tcpClient);
        this.loginHistoryPanel = new LoginHistoryPanel(userRepository, this.tcpClient);
        this.chatGroupManagementPanel = new ChatGroupManagementPanel(userRepository, this.tcpClient);
        this.spamReportPanel = new SpamReportPanel(userRepository, this.tcpClient);
        this.newUserRegistrationPanel = new NewUserRegistrationPanel(userRepository, this.tcpClient);
        this.registrationChartPanel = new RegistrationChartPanel(userRepository, this.tcpClient);
        this.friendStatisticsPanel = new FriendStatisticsPanel(userRepository, this.tcpClient);
        this.userActivityPanel = new UserActivityPanel(userRepository, this.tcpClient);
        this.activityChartPanel = new ActivityChartPanel(userRepository, this.tcpClient);

        contentDeckPanel.setBackground(AppTheme.PAGE_BG);
        contentDeckPanel.add(personalWorkspace, CARD_PERSONAL_WORKSPACE);
        contentDeckPanel.add(userManagementPanel, CARD_USER_MANAGEMENT);
        contentDeckPanel.add(loginHistoryPanel, CARD_LOGIN_HISTORY);
        contentDeckPanel.add(chatGroupManagementPanel, CARD_CHAT_GROUPS);
        contentDeckPanel.add(spamReportPanel, CARD_SPAM_REPORTS);
        contentDeckPanel.add(newUserRegistrationPanel, CARD_NEW_REGISTRATIONS);
        contentDeckPanel.add(registrationChartPanel, CARD_REGISTRATION_CHART);
        contentDeckPanel.add(friendStatisticsPanel, CARD_FRIEND_STATS);
        contentDeckPanel.add(userActivityPanel, CARD_USER_ACTIVITY);
        contentDeckPanel.add(activityChartPanel, CARD_ACTIVITY_CHART);
        contentCardLayout.show(contentDeckPanel, CARD_USER_MANAGEMENT);

        mainColumn.add(headerPanel, BorderLayout.NORTH);
        mainColumn.add(contentDeckPanel, BorderLayout.CENTER);

        rootPanel.add(sidebarPanel, BorderLayout.WEST);
        rootPanel.add(mainColumn, BorderLayout.CENTER);

        setContentPane(rootPanel);
    }

    private void bindNavigation() {
        sidebarPanel.setNavigationListener(this::navigateTo);
    }

    public void navigateTo(String selectedSection) {
        sidebarPanel.setSelectedItem(selectedSection);
        boolean isPersonal = SidebarPanel.isPersonalDestination(selectedSection);
        headerPanel.setSection(isPersonal ? "Cá nhân" : "Quản trị", selectedSection);
        setTitle(buildFrameTitle(this.session, this.tcpClient, selectedSection));

        if (isPersonal) {
            personalWorkspace.showPersonalPage(selectedSection);
            contentCardLayout.show(contentDeckPanel, CARD_PERSONAL_WORKSPACE);
            return;
        }

        switch (selectedSection) {
            case SidebarPanel.NAV_USERS -> {
                contentCardLayout.show(contentDeckPanel, CARD_USER_MANAGEMENT);
                if (this.tcpClient.isAuthenticated() && this.userManagementPanel != null) {
                    this.userManagementPanel.refreshFromServer();
                }
            }
            case SidebarPanel.NAV_LOGIN_HISTORY -> {
                contentCardLayout.show(contentDeckPanel, CARD_LOGIN_HISTORY);
                if (this.tcpClient.isAuthenticated() && this.loginHistoryPanel != null) {
                    this.loginHistoryPanel.refreshFromServer();
                }
            }
            case SidebarPanel.NAV_GROUPS -> {
                contentCardLayout.show(contentDeckPanel, CARD_CHAT_GROUPS);
                if (this.tcpClient.isAuthenticated() && this.chatGroupManagementPanel != null) {
                    this.chatGroupManagementPanel.refreshFromServer();
                }
            }
            case SidebarPanel.NAV_SPAM -> {
                contentCardLayout.show(contentDeckPanel, CARD_SPAM_REPORTS);
                if (this.tcpClient.isAuthenticated() && this.spamReportPanel != null) {
                    this.spamReportPanel.refreshFromServer();
                }
            }
            case SidebarPanel.NAV_NEW_REGISTRATIONS -> {
                contentCardLayout.show(contentDeckPanel, CARD_NEW_REGISTRATIONS);
                if (this.tcpClient.isAuthenticated() && this.newUserRegistrationPanel != null) {
                    this.newUserRegistrationPanel.refreshFromServer();
                }
            }
            case SidebarPanel.NAV_REGISTRATION_CHART -> {
                contentCardLayout.show(contentDeckPanel, CARD_REGISTRATION_CHART);
                if (this.tcpClient.isAuthenticated() && this.registrationChartPanel != null) {
                    this.registrationChartPanel.refreshFromServer();
                }
            }
            case SidebarPanel.NAV_FRIEND_STATS -> {
                contentCardLayout.show(contentDeckPanel, CARD_FRIEND_STATS);
                if (this.tcpClient.isAuthenticated() && this.friendStatisticsPanel != null) {
                    this.friendStatisticsPanel.refreshFromServer();
                }
            }
            case SidebarPanel.NAV_USER_ACTIVITY -> {
                contentCardLayout.show(contentDeckPanel, CARD_USER_ACTIVITY);
                if (this.tcpClient.isAuthenticated() && this.userActivityPanel != null) {
                    this.userActivityPanel.refreshFromServer();
                }
            }
            case SidebarPanel.NAV_ACTIVITY_CHART -> {
                contentCardLayout.show(contentDeckPanel, CARD_ACTIVITY_CHART);
                if (this.tcpClient.isAuthenticated() && this.activityChartPanel != null) {
                    this.activityChartPanel.refreshFromServer();
                }
            }
            default -> contentCardLayout.show(contentDeckPanel, CARD_USER_MANAGEMENT);
        }
    }

    public UserSessionProfile getSessionProfile() {
        return session;
    }

    public DirectMessageTcpClient getTcpClient() {
        return tcpClient;
    }

    public DirectMessageTcpClient.PresenceConnection getPresenceConnection() {
        return presenceConnection;
    }

    public void closeSessionNow(boolean synchronous) {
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
                // Best-effort cleanup
            }
        } else {
            new SwingWorker<Void, Void>() {
                @Override
                protected Void doInBackground() {
                    try {
                        tcpClient.logout();
                    } catch (Exception ignored) {
                        // Best-effort cleanup
                    }
                    return null;
                }
            }.execute();
        }
    }

    public UserWorkspaceHost getPersonalWorkspace() {
        return personalWorkspace;
    }

    public UserManagementPanel getUserManagementPanel() {
        return userManagementPanel;
    }

    public LoginHistoryPanel getLoginHistoryPanel() {
        return loginHistoryPanel;
    }

    public ChatGroupManagementPanel getChatGroupManagementPanel() {
        return chatGroupManagementPanel;
    }

    public SpamReportPanel getSpamReportPanel() {
        return spamReportPanel;
    }

    public NewUserRegistrationPanel getNewUserRegistrationPanel() {
        return newUserRegistrationPanel;
    }

    public RegistrationChartPanel getRegistrationChartPanel() {
        return registrationChartPanel;
    }

    public FriendStatisticsPanel getFriendStatisticsPanel() {
        return friendStatisticsPanel;
    }

    public UserActivityPanel getUserActivityPanel() {
        return userActivityPanel;
    }

    public ActivityChartPanel getActivityChartPanel() {
        return activityChartPanel;
    }
}
