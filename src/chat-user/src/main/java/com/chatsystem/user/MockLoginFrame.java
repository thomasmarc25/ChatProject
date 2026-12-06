package com.chatsystem.user;

import javax.swing.*;
import java.awt.*;
import java.util.Arrays;
import java.util.concurrent.ExecutionException;

/**
 * Primary Swing login entry window styled with {@link Ui} tokens.
 * Authenticates username and password through the Spring Boot TCP socket + JSON server
 * against PostgreSQL {@code users}, establishes a server-side session token, and opens
 * either {@link UserApp} (for {@code USER}) or {@code AdminMainFrame} (for {@code ADMIN}).
 * Demo account selection cannot bypass authentication or obtain a server session.
 */
public final class MockLoginFrame extends JFrame {

    final JTextField usernameField = Ui.input("Nhập tên đăng nhập đã đăng ký");
    final JPasswordField passwordField = new JPasswordField(22);
    final JLabel feedbackLabel = new JLabel(" ");
    final JButton loginBtn;
    final JButton registerBtn;
    final JButton forgotBtn;
    private final DirectMessageTcpClient tcpClient;
    volatile UserApp openedUserApp;
    volatile JFrame openedAdminFrame;

    public MockLoginFrame() {
        this(DirectMessageTcpClient.fromEnvironment());
    }

    public MockLoginFrame(DirectMessageTcpClient tcpClient) {
        super("ChatSystem — Đăng nhập");
        this.tcpClient = (tcpClient != null ? tcpClient : DirectMessageTcpClient.fromEnvironment()).withoutSession();
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setSize(960, 560);
        setMinimumSize(new Dimension(900, 520));
        setResizable(false);
        setLocationRelativeTo(null);

        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(Ui.BG);

        // Left dark brand panel matching UserApp sidebar
        JPanel left = new JPanel(new BorderLayout());
        left.setBackground(Ui.NAV);
        left.setPreferredSize(new Dimension(340, 0));
        left.setBorder(BorderFactory.createEmptyBorder(34, 28, 28, 28));

        JPanel brandStack = new JPanel();
        brandStack.setOpaque(false);
        brandStack.setLayout(new BoxLayout(brandStack, BoxLayout.Y_AXIS));

        JLabel title = new JLabel("ChatSystem");
        title.setForeground(Color.WHITE);
        title.setFont(title.getFont().deriveFont(Font.BOLD, 26));
        title.setAlignmentX(LEFT_ALIGNMENT);

        JLabel subtitle = new JLabel(
                "<html><div style='width:220px;'>Ứng dụng Desktop Java Swing — Xác thực tài khoản và nhắn tin qua máy chủ TCP Socket + JSON và PostgreSQL.</div></html>"
        );
        subtitle.setForeground(new Color(0xCBD5E1));
        subtitle.setFont(subtitle.getFont().deriveFont(13f));
        subtitle.setAlignmentX(LEFT_ALIGNMENT);

        JSeparator sep = new JSeparator();
        sep.setForeground(new Color(0x374151));
        sep.setMaximumSize(new Dimension(Integer.MAX_VALUE, 1));
        sep.setAlignmentX(LEFT_ALIGNMENT);

        JLabel authTitle = new JLabel("Xác thực phiên làm việc");
        authTitle.setForeground(Color.WHITE);
        authTitle.setFont(authTitle.getFont().deriveFont(Font.BOLD, 12.5f));
        authTitle.setAlignmentX(LEFT_ALIGNMENT);

        JLabel authInfo = new JLabel(
            "<html><div style='width:220px; line-height:1.5;'>"
            + "• Nhập tên đăng nhập và mật khẩu đã đăng ký trong PostgreSQL.<br><br>"
            + "• Máy chủ kiểm tra mã băm mật khẩu (PBKDF2) và trạng thái khóa tài khoản trước khi cấp phiên đăng nhập.<br><br>"
            + "• Chưa có tài khoản? Nhấn <b>Đăng ký tài khoản</b> để tạo tài khoản mới.<br><br>"
            + "<i>Máy chủ TCP: <code>" + this.tcpClient.endpoint() + "</code></i>"
            + "</div></html>"
        );
        authInfo.setForeground(new Color(0x9CA3AF));
        authInfo.setFont(authInfo.getFont().deriveFont(12f));
        authInfo.setAlignmentX(LEFT_ALIGNMENT);

        brandStack.add(title);
        brandStack.add(Box.createVerticalStrut(10));
        brandStack.add(subtitle);
        brandStack.add(Box.createVerticalStrut(20));
        brandStack.add(sep);
        brandStack.add(Box.createVerticalStrut(18));
        brandStack.add(authTitle);
        brandStack.add(Box.createVerticalStrut(10));
        brandStack.add(authInfo);
        left.add(brandStack, BorderLayout.NORTH);

        JLabel footerNote = new JLabel("Swing + Spring Boot TCP JSON + PostgreSQL");
        footerNote.setForeground(new Color(0x9CA3AF));
        footerNote.setFont(footerNote.getFont().deriveFont(11f));
        left.add(footerNote, BorderLayout.SOUTH);

        // Right login form card
        JPanel rightWrapper = new JPanel(new GridBagLayout());
        rightWrapper.setBackground(Ui.BG);
        rightWrapper.setBorder(BorderFactory.createEmptyBorder(26, 30, 26, 30));

        JPanel card = new JPanel();
        card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
        card.setBackground(Color.WHITE);
        card.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(Ui.BORDER, 1, true),
            BorderFactory.createEmptyBorder(26, 28, 24, 28)
        ));

        JLabel formHeading = new JLabel("Đăng nhập hệ thống");
        formHeading.setFont(formHeading.getFont().deriveFont(Font.BOLD, 22));
        formHeading.setForeground(Ui.TEXT);
        formHeading.setAlignmentX(LEFT_ALIGNMENT);

        JLabel formSub = new JLabel("Đăng nhập bằng tên đăng nhập và mật khẩu để bắt đầu phiên đã xác thực");
        formSub.setForeground(Ui.MUTED);
        formSub.setFont(formSub.getFont().deriveFont(12.5f));
        formSub.setAlignmentX(LEFT_ALIGNMENT);

        usernameField.setText("");
        usernameField.setMaximumSize(new Dimension(Integer.MAX_VALUE, 40));
        usernameField.setPreferredSize(new Dimension(460, 40));
        usernameField.setAlignmentX(LEFT_ALIGNMENT);

        passwordField.setText("");
        passwordField.putClientProperty("JTextField.placeholderText", "Nhập mật khẩu tài khoản");
        passwordField.setMaximumSize(new Dimension(Integer.MAX_VALUE, 40));
        passwordField.setPreferredSize(new Dimension(460, 40));
        passwordField.setAlignmentX(LEFT_ALIGNMENT);

        JLabel userLbl = new JLabel("Tên đăng nhập");
        userLbl.setFont(userLbl.getFont().deriveFont(Font.BOLD, 13f));
        userLbl.setAlignmentX(LEFT_ALIGNMENT);

        JLabel passLbl = new JLabel("Mật khẩu");
        passLbl.setFont(passLbl.getFont().deriveFont(Font.BOLD, 13f));
        passLbl.setAlignmentX(LEFT_ALIGNMENT);

        feedbackLabel.setForeground(Ui.DANGER);
        feedbackLabel.setFont(feedbackLabel.getFont().deriveFont(12f));
        feedbackLabel.setAlignmentX(LEFT_ALIGNMENT);

        JPanel actionRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        actionRow.setOpaque(false);
        actionRow.setAlignmentX(LEFT_ALIGNMENT);
        loginBtn = Ui.primaryButton("Đăng nhập", this::handleLogin);
        registerBtn = Ui.button("Đăng ký tài khoản", this::openRegistrationDialog);
        forgotBtn = Ui.button("Quên mật khẩu", this::openForgotPasswordDialog);
        actionRow.add(loginBtn);
        actionRow.add(registerBtn);
        actionRow.add(forgotBtn);
        actionRow.setPreferredSize(new Dimension(500, 46));
        actionRow.setMinimumSize(new Dimension(500, 46));
        actionRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, 46));

        usernameField.addActionListener(e -> handleLogin());
        passwordField.addActionListener(e -> handleLogin());

        card.add(formHeading);
        card.add(Box.createVerticalStrut(4));
        card.add(formSub);
        card.add(Box.createVerticalStrut(20));
        card.add(userLbl);
        card.add(Box.createVerticalStrut(6));
        card.add(usernameField);
        card.add(Box.createVerticalStrut(14));
        card.add(passLbl);
        card.add(Box.createVerticalStrut(6));
        card.add(passwordField);
        card.add(Box.createVerticalStrut(10));
        card.add(feedbackLabel);
        card.add(Box.createVerticalStrut(16));
        card.add(actionRow);

        GridBagConstraints gbc = new GridBagConstraints();
        gbc.fill = GridBagConstraints.HORIZONTAL;
        gbc.weightx = 1.0;
        rightWrapper.add(card, gbc);

        root.add(left, BorderLayout.WEST);
        root.add(rightWrapper, BorderLayout.CENTER);
        setContentPane(root);
        getRootPane().setDefaultButton(loginBtn);
    }

    void handleLogin() {
        String username = usernameField.getText() == null ? "" : usernameField.getText().strip().replace("@", "");
        char[] passChars = passwordField.getPassword();


        if (username.isEmpty()) {
            Arrays.fill(passChars, '\0');
            setFeedback("Vui lòng nhập tên đăng nhập.", Ui.DANGER);
            usernameField.requestFocusInWindow();
            return;
        }
        if (passChars.length == 0) {
            setFeedback("Vui lòng nhập mật khẩu.", Ui.DANGER);
            passwordField.requestFocusInWindow();
            return;
        }

        loginBtn.setEnabled(false);
        registerBtn.setEnabled(false);
        forgotBtn.setEnabled(false);
        setFeedback("Đang xác thực với máy chủ TCP (" + tcpClient.endpoint() + ")...", Ui.MUTED);

        record Workspace(DirectMessageTcpClient.AuthenticatedAccountPayload account, DirectMessageTcpClient client) {}
        new SwingWorker<Workspace, Void>() {
            @Override
            protected Workspace doInBackground() throws Exception {
                try {
                    var account = tcpClient.login(username, new String(passChars));
                    return new Workspace(account, tcpClient.prepareWorkspace(account, passChars));
                } finally {
                    Arrays.fill(passChars, '\0');
                }
            }

            @Override
            protected void done() {
                loginBtn.setEnabled(true);
                registerBtn.setEnabled(true);
                forgotBtn.setEnabled(true);
                try {
                    Workspace workspace = get();
                    passwordField.setText("");
                    openAuthenticatedWorkspace(workspace.account(), workspace.client());
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    setFeedback("Yêu cầu đăng nhập bị gián đoạn.", Ui.DANGER);
                } catch (ExecutionException ex) {
                    Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                    String msg = cause.getMessage();
                    if (msg == null || msg.isBlank()) {
                        msg = "Không thể đăng nhập. Vui lòng thử lại.";
                    }
                    setFeedback(msg, Ui.DANGER);
                }
            }
        }.execute();
    }

    private void openAuthenticatedWorkspace(DirectMessageTcpClient.AuthenticatedAccountPayload payload,
                                            DirectMessageTcpClient authenticatedClient) {
        UserSessionProfile profile = UserSessionProfile.fromAuthenticatedPayload(payload);

        if ("ADMIN".equalsIgnoreCase(payload.role())) {
            JFrame adminFrame = launchAdminWorkspace(this, profile, authenticatedClient);
            if (adminFrame != null) {
                this.openedAdminFrame = adminFrame;
                dispose();
            } else {
                Thread.startVirtualThread(authenticatedClient::close);
                setFeedback("Xác thực ADMIN thành công (@" + payload.username() + "), nhưng phân hệ Admin chưa có trên classpath.", Ui.WARNING);
            }
            return;
        }

        if ("USER".equalsIgnoreCase(payload.role())) {
            UserApp userApp = new UserApp(profile, authenticatedClient);
            this.openedUserApp = userApp;
            userApp.setVisible(true);
            dispose();
            return;
        }

        setFeedback("Vai trò tài khoản không được hỗ trợ: " + payload.role(), Ui.DANGER);
    }

    public UserApp getOpenedUserApp() {
        return openedUserApp;
    }

    public JFrame getOpenedAdminFrame() {
        return openedAdminFrame;
    }

    private void openRegistrationDialog() {
        JDialog dialog = new JDialog(this, "ChatSystem — Đăng ký tài khoản mới", Dialog.ModalityType.APPLICATION_MODAL);
        JComponent regForm = AccountPanel.createStandaloneRegistrationPanel(tcpClient, created -> {
            usernameField.setText(created.username());
            passwordField.setText("");
            setFeedback("Đăng ký thành công @" + created.username() + ". Nhập mật khẩu để đăng nhập.", Ui.SUCCESS);
        });
        JPanel wrapper = new JPanel(new BorderLayout(0, 8));
        wrapper.setBackground(Color.WHITE);
        wrapper.setBorder(BorderFactory.createEmptyBorder(12, 16, 12, 16));
        wrapper.add(regForm, BorderLayout.CENTER);
        JPanel bottom = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 4));
        bottom.setBackground(Color.WHITE);
        bottom.add(Ui.button("Quay lại đăng nhập", dialog::dispose));
        wrapper.add(bottom, BorderLayout.SOUTH);

        dialog.setContentPane(wrapper);
        dialog.setSize(680, 620);
        dialog.setMinimumSize(new Dimension(620, 560));
        dialog.setLocationRelativeTo(this);
        dialog.setVisible(true);
    }

    private void openForgotPasswordDialog() {
        JDialog dialog = new JDialog(this, "ChatSystem — Quên mật khẩu", Dialog.ModalityType.APPLICATION_MODAL);
        JComponent forgotForm = AccountPanel.createStandaloneForgotPasswordPanel(tcpClient, sentEmail -> {
            passwordField.setText("");
            setFeedback("Đã gửi mật khẩu mới đến " + sentEmail + ". Vui lòng kiểm tra hộp thư để đăng nhập.", Ui.SUCCESS);
        });
        JPanel wrapper = new JPanel(new BorderLayout(0, 8));
        wrapper.setBackground(Color.WHITE);
        wrapper.setBorder(BorderFactory.createEmptyBorder(12, 16, 12, 16));
        wrapper.add(forgotForm, BorderLayout.CENTER);
        JPanel bottom = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 4));
        bottom.setBackground(Color.WHITE);
        bottom.add(Ui.button("Quay lại đăng nhập", dialog::dispose));
        wrapper.add(bottom, BorderLayout.SOUTH);

        dialog.setContentPane(wrapper);
        dialog.setSize(680, 420);
        dialog.setMinimumSize(new Dimension(620, 380));
        dialog.setLocationRelativeTo(this);
        dialog.setVisible(true);
    }

    private void setFeedback(String message, Color color) {
        feedbackLabel.setForeground(color);
        feedbackLabel.setText("<html><div style='width:440px;'>"
                + message.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                + "</div></html>");
    }

    /**
     * Launches {@code com.chatsystem.admin.ui.AdminMainFrame} via reflection when {@code chat-admin}
     * is present on the runtime classpath (no compile-time Maven dependency).
     * Requires an authenticated {@code ADMIN} profile and server-issued session token.
     */
    static JFrame launchAdminWorkspace(
            Component owner,
            UserSessionProfile profile,
            DirectMessageTcpClient authenticatedClient
    ) {
        if (profile == null || !profile.adminRole() || authenticatedClient == null || !authenticatedClient.isAuthenticated()) {
            JOptionPane.showMessageDialog(
                owner,
                "Bạn không có quyền quản trị viên hoặc chưa đăng nhập bằng tài khoản ADMIN.",
                "Từ chối truy cập Quản trị",
                JOptionPane.WARNING_MESSAGE
            );
            return null;
        }
        try {
            Class<?> themeClass = Class.forName("com.chatsystem.admin.theme.AppTheme");
            themeClass.getMethod("setupLookAndFeel").invoke(null);
            Class<?> frameClass = Class.forName("com.chatsystem.admin.ui.AdminMainFrame");
            JFrame adminFrame = (JFrame) frameClass
                    .getConstructor(UserSessionProfile.class, DirectMessageTcpClient.class)
                    .newInstance(profile, authenticatedClient);
            adminFrame.setVisible(true);
            return adminFrame;
        } catch (ClassNotFoundException ex) {
            JOptionPane.showMessageDialog(
                owner,
                "Không tìm thấy phân hệ Admin trên classpath hiện tại.\n"
                    + "Hãy chạy phân hệ hợp nhất (mvn -f src/chat-admin/pom.xml exec:java hoặc classpath gồm cả chat-user và chat-admin).",
                "Phân hệ Admin chưa được nạp",
                JOptionPane.WARNING_MESSAGE
            );
            return null;
        } catch (Exception ex) {
            Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
            JOptionPane.showMessageDialog(
                owner,
                "Không thể mở giao diện Admin: " + cause.getMessage(),
                "Lỗi khởi chạy Admin",
                JOptionPane.ERROR_MESSAGE
            );
            return null;
        }
    }
}
