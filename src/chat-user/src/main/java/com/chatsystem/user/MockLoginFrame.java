package com.chatsystem.user;

import javax.swing.*;
import java.awt.*;
import java.util.Locale;
import java.util.Arrays;
import java.util.concurrent.ExecutionException;

/**
 * Swing entry point for authenticated TCP sessions and the bundled Admin preview.
 */
public final class MockLoginFrame extends JFrame {

    final JTextField usernameField = Ui.input("Tên đăng nhập (VD: nguyenvanan, tranthibich hoặc admin)");
    final JPasswordField passwordField = new JPasswordField(22);
    final JLabel feedbackLabel = new JLabel(" ");
    private final DirectMessageTcpClient tcpClient;
    private boolean signingIn;

    public MockLoginFrame() {
        this(DirectMessageTcpClient.fromEnvironment());
    }

    public MockLoginFrame(DirectMessageTcpClient tcpClient) {
        super("ChatSystem — Đăng nhập");
        this.tcpClient = tcpClient != null ? tcpClient : DirectMessageTcpClient.fromEnvironment();
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setSize(980, 580);
        setMinimumSize(new Dimension(920, 540));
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

        JLabel subtitle = new JLabel("<html><div style='width:215px;'>Ứng dụng Desktop Java Swing — Nhắn tin riêng ngoại tuyến qua TCP Socket + JSON và PostgreSQL.</div></html>");
        subtitle.setForeground(new Color(0xCBD5E1));
        subtitle.setFont(subtitle.getFont().deriveFont(13f));
        subtitle.setAlignmentX(LEFT_ALIGNMENT);

        JSeparator sep = new JSeparator();
        sep.setForeground(new Color(0x374151));
        sep.setMaximumSize(new Dimension(Integer.MAX_VALUE, 1));
        sep.setAlignmentX(LEFT_ALIGNMENT);

        JLabel demoTitle = new JLabel("Tài khoản dùng thử");
        demoTitle.setForeground(Color.WHITE);
        demoTitle.setFont(demoTitle.getFont().deriveFont(Font.BOLD, 12.5f));
        demoTitle.setAlignmentX(LEFT_ALIGNMENT);

        JLabel demoInfo = new JLabel(
            "<html><div style='width:220px; line-height:1.45;'>"
            + "• <b>Người dùng A:</b> <code>nguyenvanan</code><br>"
            + "  Nguyễn Văn An (bạn của Bích Ngọc)<br><br>"
            + "• <b>Người dùng B:</b> <code>tranthibich</code><br>"
            + "  Trần Thị Bích Ngọc (bạn của Văn An)<br><br>"
            + "• <b>Quản trị:</b> <code>admin</code><br>"
            + "  Mở giao diện ChatSystem Admin<br><br>"
            + "<i>Máy chủ TCP: <code>" + this.tcpClient.endpoint() + "</code></i><br>"
            + "<i>Bạn bè và lời mời kết bạn dùng PostgreSQL.</i>"
            + "</div></html>"
        );
        demoInfo.setForeground(new Color(0x9CA3AF));
        demoInfo.setFont(demoInfo.getFont().deriveFont(12f));
        demoInfo.setAlignmentX(LEFT_ALIGNMENT);

        brandStack.add(title);
        brandStack.add(Box.createVerticalStrut(10));
        brandStack.add(subtitle);
        brandStack.add(Box.createVerticalStrut(20));
        brandStack.add(sep);
        brandStack.add(Box.createVerticalStrut(18));
        brandStack.add(demoTitle);
        brandStack.add(Box.createVerticalStrut(10));
        brandStack.add(demoInfo);
        left.add(brandStack, BorderLayout.NORTH);

        JLabel footerNote = new JLabel("Demo cục bộ · Swing + TCP JSON");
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
            BorderFactory.createEmptyBorder(24, 28, 22, 28)
        ));

        JLabel formHeading = new JLabel("Đăng nhập");
        formHeading.setFont(formHeading.getFont().deriveFont(Font.BOLD, 22));
        formHeading.setForeground(Ui.TEXT);
        formHeading.setAlignmentX(LEFT_ALIGNMENT);

        JLabel formSub = new JLabel("Đăng nhập bằng tài khoản PostgreSQL.");
        formSub.setForeground(Ui.MUTED);
        formSub.setFont(formSub.getFont().deriveFont(12.5f));
        formSub.setAlignmentX(LEFT_ALIGNMENT);

        usernameField.setText(ChatData.CURRENT_USERNAME);
        usernameField.setMaximumSize(new Dimension(Integer.MAX_VALUE, 40));
        usernameField.setPreferredSize(new Dimension(460, 40));
        usernameField.setAlignmentX(LEFT_ALIGNMENT);

        passwordField.putClientProperty("JTextField.placeholderText", "Mật khẩu");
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

        JPanel quickLaunchRow = new JPanel(new GridLayout(1, 3, 8, 0));
        quickLaunchRow.setOpaque(false);
        quickLaunchRow.setAlignmentX(LEFT_ALIGNMENT);
        JButton openUserA = Ui.button("Chọn User A (An)", () -> usernameField.setText("nguyenvanan"));
        JButton openUserB = Ui.button("Chọn User B (Ngọc)", () -> usernameField.setText("tranthibich"));
        JButton fillAdmin = Ui.button("Điền ADMIN", () -> {
            usernameField.setText("admin");
        });
        quickLaunchRow.add(openUserA);
        quickLaunchRow.add(openUserB);
        quickLaunchRow.add(fillAdmin);
        quickLaunchRow.setPreferredSize(new Dimension(500, 42));
        quickLaunchRow.setMinimumSize(new Dimension(500, 42));
        quickLaunchRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, 42));

        JPanel actionRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        actionRow.setOpaque(false);
        actionRow.setAlignmentX(LEFT_ALIGNMENT);
        JButton loginBtn = Ui.primaryButton("Đăng nhập", this::handleLogin);
        JButton registerBtn = Ui.button("Đăng ký / Quên mật khẩu", this::openRegistrationTab);
        actionRow.add(loginBtn);
        actionRow.add(registerBtn);
        actionRow.setPreferredSize(new Dimension(500, 46));
        actionRow.setMinimumSize(new Dimension(500, 46));
        actionRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, 46));

        usernameField.addActionListener(e -> handleLogin());
        passwordField.addActionListener(e -> handleLogin());

        card.add(formHeading);
        card.add(Box.createVerticalStrut(4));
        card.add(formSub);
        card.add(Box.createVerticalStrut(18));
        card.add(userLbl);
        card.add(Box.createVerticalStrut(6));
        card.add(usernameField);
        card.add(Box.createVerticalStrut(12));
        card.add(passLbl);
        card.add(Box.createVerticalStrut(6));
        card.add(passwordField);
        card.add(Box.createVerticalStrut(8));
        card.add(feedbackLabel);
        card.add(Box.createVerticalStrut(8));
        card.add(quickLaunchRow);
        card.add(Box.createVerticalStrut(14));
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

    /** Open the workspace associated with the role returned by the server. */
    boolean loginAs(String rawUsername) {
        if (signingIn) return false;
        String username = rawUsername == null ? "" : rawUsername.strip().replace("@", "").toLowerCase(Locale.ROOT);
        if (username.isEmpty()) {
            feedbackLabel.setText("Vui lòng nhập tên đăng nhập mẫu (VD: nguyenvanan, tranthibich hoặc admin).");
            return false;
        }
        char[] password = passwordField.getPassword();
        if (password.length == 0) {
            feedbackLabel.setText("Vui lòng nhập mật khẩu.");
            return false;
        }
        signingIn = true;
        feedbackLabel.setText("Đang đăng nhập…");
        new SwingWorker<DirectMessageTcpClient.Login, Void>() {
            @Override protected DirectMessageTcpClient.Login doInBackground() throws Exception {
                try {
                    return tcpClient.login(username, password);
                } finally {
                    Arrays.fill(password, '\0');
                }
            }
            @Override protected void done() {
                signingIn = false;
                try {
                    var login = get();
                    if (!isDisplayable()) {
                        login.client().close();
                        return;
                    }
                    if (login.profile().adminRole()) {
                        login.client().close();
                        if (!launchAdminWorkspace(MockLoginFrame.this)) return;
                    } else {
                        new UserApp(login.profile(), login.client()).setVisible(true);
                    }
                    dispose();
                } catch (ExecutionException ex) {
                    feedbackLabel.setText(ex.getCause().getMessage());
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    feedbackLabel.setText("Đăng nhập bị gián đoạn.");
                }
            }
        }.execute();
        return true;
    }

    private void handleLogin() {
        loginAs(usernameField.getText());
    }

    private void openRegistrationTab() {
        UserApp userApp = new UserApp(UserSessionProfile.DEMO_USER, tcpClient);
        userApp.account.tabs.setSelectedIndex(1);
        userApp.showPage("Tài khoản");
        userApp.setVisible(true);
        dispose();
    }

    /**
     * Launches {@code com.chatsystem.admin.ui.AdminMainFrame} via reflection when {@code chat-admin}
     * is present on the runtime classpath (no compile-time Maven dependency).
     */
    static boolean launchAdminWorkspace(Component owner) {
        try {
            Class<?> themeClass = Class.forName("com.chatsystem.admin.theme.AppTheme");
            themeClass.getMethod("setupLookAndFeel").invoke(null);
            Class<?> frameClass = Class.forName("com.chatsystem.admin.ui.AdminMainFrame");
            JFrame adminFrame = (JFrame) frameClass.getConstructor().newInstance();
            adminFrame.setVisible(true);
            return true;
        } catch (ClassNotFoundException ex) {
            JOptionPane.showMessageDialog(
                owner,
                "Không tìm thấy phân hệ Admin trên classpath hiện tại.\n"
                    + "Hãy chạy lệnh khởi chạy hợp nhất (gồm cả chat-user và chat-admin) hoặc chạy riêng chat-admin.",
                "Phân hệ Admin chưa được nạp",
                JOptionPane.WARNING_MESSAGE
            );
            return false;
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(
                owner,
                "Không thể mở giao diện Admin: " + ex.getMessage(),
                "Lỗi khởi chạy Admin",
                JOptionPane.ERROR_MESSAGE
            );
            return false;
        }
    }
}
