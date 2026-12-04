package com.chatsystem.user;

import javax.swing.*;
import java.awt.*;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import java.util.regex.Pattern;

final class AccountPanel extends JPanel {

    private static final Pattern USERNAME_PATTERN = Pattern.compile("^[A-Za-z0-9._-]{3,50}$");
    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]{2,}$");
    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter VN_DATE_FORMAT =
            DateTimeFormatter.ofPattern("dd/MM/uuuu").withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter ISO_DATE_FORMAT =
            DateTimeFormatter.ofPattern("uuuu-MM-dd").withResolverStyle(ResolverStyle.STRICT);
    private static final LocalDate MIN_DOB = LocalDate.of(1900, 1, 1);

    final JTabbedPane tabs = new JTabbedPane();
    private final DirectMessageTcpClient tcpClient;
    private final Consumer<DirectMessageTcpClient.AuthenticatedAccountPayload> onAuthenticatedLogin;

    // Login form controls (package-private for UI verification)
    JTextField loginUsernameField;
    JPasswordField loginPasswordField;
    JLabel loginStatusLabel;
    JButton loginSubmitBtn;

    // Registration form controls (package-private for UI verification)
    JTextField regUsernameField;
    JTextField regFullNameField;
    JTextField regEmailField;
    JPasswordField regPasswordField;
    JPasswordField regConfirmPasswordField;
    JComboBox<String> regGenderCombo;
    JTextField regDobField;
    JTextField regAddressField;
    JLabel regStatusLabel;
    JButton regSubmitBtn;

    AccountPanel(Runnable openChat, Runnable openAdmin) {
        this(UserSessionProfile.DEMO_USER, false, DirectMessageTcpClient.fromEnvironment(), null, openChat, openAdmin);
    }

    AccountPanel(UserSessionProfile session, boolean signedInSettingsOnly, Runnable openChat, Runnable openAdmin) {
        this(session, signedInSettingsOnly, DirectMessageTcpClient.fromEnvironment(), null, openChat, openAdmin);
    }

    AccountPanel(
            UserSessionProfile session,
            boolean signedInSettingsOnly,
            DirectMessageTcpClient tcpClient,
            Runnable openChat,
            Runnable openAdmin
    ) {
        this(session, signedInSettingsOnly, tcpClient, null, openChat, openAdmin);
    }

    AccountPanel(
            UserSessionProfile session,
            boolean signedInSettingsOnly,
            DirectMessageTcpClient tcpClient,
            Consumer<DirectMessageTcpClient.AuthenticatedAccountPayload> onAuthenticatedLogin,
            Runnable openChat,
            Runnable openAdmin
    ) {
        super(new BorderLayout());
        this.tcpClient = tcpClient != null ? tcpClient : DirectMessageTcpClient.fromEnvironment();
        this.onAuthenticatedLogin = onAuthenticatedLogin;
        UserSessionProfile activeSession = session != null ? session : UserSessionProfile.DEMO_USER;
        String subtitle = signedInSettingsOnly
                ? "Hồ sơ cá nhân & bảo mật tài khoản của " + activeSession.displayLabel() + " · Bản xem trước giao diện"
                : "Kết nối và trò chuyện cùng ChatSystem · Máy chủ TCP " + this.tcpClient.endpoint();
        JPanel page = Ui.page(signedInSettingsOnly ? "Cài đặt tài khoản" : "Tài khoản của bạn", subtitle);

        if (!signedInSettingsOnly) {
            tabs.addTab("Đăng nhập", loginPanel(openChat, openAdmin));
            tabs.addTab("Đăng ký", registerPanel(null));
            tabs.addTab("Quên mật khẩu", forgotPassword());
        }

        JPanel profile = fields(
            new String[]{"Tên đăng nhập", "Họ và tên", "Email", "Địa chỉ", "Ngày sinh (dd/MM/yyyy)"},
            new String[]{
                activeSession.username(),
                activeSession.fullName(),
                activeSession.email(),
                activeSession.address(),
                activeSession.dateOfBirth()
            },
            "Lưu thông tin"
        );
        JComboBox<String> gender = new JComboBox<>(new String[]{"Nam", "Nữ", "Khác", "Không muốn chia sẻ"});
        gender.setSelectedItem(activeSession.gender());
        Ui.field(profile, 5, "Giới tính", gender);
        tabs.addTab("Thông tin cá nhân", profile);
        tabs.addTab("Đổi mật khẩu", fields(new String[]{"Mật khẩu hiện tại", "Mật khẩu mới", "Xác nhận mật khẩu mới"}, new String[]{"", "", ""}, "Đổi mật khẩu"));
        page.add(tabs, BorderLayout.CENTER);
        add(page);
    }

    /**
     * Builds a standalone registration panel reusing this exact Swing form without opening
     * an unauthenticated {@link UserApp} workspace.
     */
    static JComponent createStandaloneRegistrationPanel(
            DirectMessageTcpClient client,
            Consumer<DirectMessageTcpClient.RegisteredAccountPayload> onRegistered
    ) {
        AccountPanel holder = new AccountPanel(
                UserSessionProfile.DEMO_USER,
                true,
                client,
                null,
                () -> {},
                () -> {}
        );
        return holder.registerPanel(onRegistered);
    }

    private JComponent registerPanel(Consumer<DirectMessageTcpClient.RegisteredAccountPayload> onRegistered) {
        JPanel p = Ui.form();

        regUsernameField = Ui.input("Tên đăng nhập");
        regUsernameField.putClientProperty("JTextField.placeholderText", "VD: nguyenvanb (3-50 ký tự, không dấu)");
        regFullNameField = Ui.input("Họ và tên");
        regFullNameField.putClientProperty("JTextField.placeholderText", "VD: Nguyễn Văn B");
        regEmailField = Ui.input("Email");
        regEmailField.putClientProperty("JTextField.placeholderText", "VD: nguyenvanb@chatsystem.vn");

        regPasswordField = new JPasswordField(22);
        regPasswordField.setName("Mật khẩu");
        regPasswordField.putClientProperty("JTextField.placeholderText", "Tối thiểu 6 ký tự");

        regConfirmPasswordField = new JPasswordField(22);
        regConfirmPasswordField.setName("Xác nhận mật khẩu");
        regConfirmPasswordField.putClientProperty("JTextField.placeholderText", "Nhập lại mật khẩu");

        regGenderCombo = new JComboBox<>(new String[]{"Khác", "Nam", "Nữ"});
        regGenderCombo.setName("Giới tính");

        regDobField = Ui.input("Ngày sinh");
        regDobField.putClientProperty("JTextField.placeholderText", "dd/MM/yyyy (không bắt buộc)");

        regAddressField = Ui.input("Địa chỉ");
        regAddressField.putClientProperty("JTextField.placeholderText", "Địa chỉ liên hệ (không bắt buộc)");

        regStatusLabel = new JLabel(
                "<html>Các trường có dấu <b>*</b> là bắt buộc. Tài khoản mới được lưu trực tiếp vào PostgreSQL qua máy chủ TCP ("
                        + tcpClient.endpoint() + ").</html>"
        );
        regStatusLabel.setForeground(Ui.MUTED);

        regSubmitBtn = Ui.primaryButton("Tạo tài khoản", () -> submitRegistration(onRegistered));

        Ui.field(p, 0, "Tên đăng nhập *", regUsernameField);
        Ui.field(p, 1, "Họ và tên *", regFullNameField);
        Ui.field(p, 2, "Email *", regEmailField);
        Ui.field(p, 3, "Mật khẩu *", regPasswordField);
        Ui.field(p, 4, "Xác nhận mật khẩu *", regConfirmPasswordField);
        Ui.field(p, 5, "Giới tính", regGenderCombo);
        Ui.field(p, 6, "Ngày sinh", regDobField);
        Ui.field(p, 7, "Địa chỉ", regAddressField);
        Ui.field(p, 8, "Trạng thái", regStatusLabel);
        Ui.field(p, 9, "", Ui.row(regSubmitBtn));

        JScrollPane scroll = new JScrollPane(p);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getViewport().setBackground(Color.WHITE);
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        return scroll;
    }

    void submitRegistration() {
        submitRegistration(null);
    }

    void submitRegistration(Consumer<DirectMessageTcpClient.RegisteredAccountPayload> onRegistered) {
        String username = regUsernameField.getText().strip();
        String fullName = regFullNameField.getText().strip();
        String email = regEmailField.getText().strip();
        char[] passChars = regPasswordField.getPassword();
        char[] confirmChars = regConfirmPasswordField.getPassword();
        String password = new String(passChars);
        String confirmPassword = new String(confirmChars);
        Arrays.fill(passChars, '\0');
        Arrays.fill(confirmChars, '\0');

        String genderLabel = regGenderCombo.getSelectedItem() != null
                ? regGenderCombo.getSelectedItem().toString()
                : "Khác";
        String dob = regDobField.getText().strip();
        String address = regAddressField.getText().strip();

        String validationError = validateRegistrationInput(username, fullName, email, password, confirmPassword, dob, address);
        if (validationError != null) {
            setRegStatus(validationError, Ui.DANGER);
            return;
        }

        String genderCode = mapGenderCode(genderLabel);
        regSubmitBtn.setEnabled(false);
        setRegStatus("Đang gửi yêu cầu đăng ký tới máy chủ TCP (" + tcpClient.endpoint() + ")...", Ui.MUTED);

        new SwingWorker<DirectMessageTcpClient.RegisteredAccountPayload, Void>() {
            @Override
            protected DirectMessageTcpClient.RegisteredAccountPayload doInBackground() throws Exception {
                return tcpClient.registerAccount(
                        username,
                        fullName,
                        email,
                        password,
                        confirmPassword,
                        address.isEmpty() ? null : address,
                        dob.isEmpty() ? null : dob,
                        genderCode
                );
            }

            @Override
            protected void done() {
                regSubmitBtn.setEnabled(true);
                try {
                    DirectMessageTcpClient.RegisteredAccountPayload created = get();
                    setRegStatus(
                            "Đăng ký tài khoản thành công: @" + created.username()
                                    + " (" + created.fullName() + ", ID #" + created.id() + ").",
                            Ui.SUCCESS
                    );
                    clearRegistrationFields();
                    if (onRegistered != null) {
                        onRegistered.accept(created);
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    setRegStatus("Yêu cầu đăng ký bị gián đoạn.", Ui.DANGER);
                } catch (ExecutionException ex) {
                    Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                    String msg = cause.getMessage();
                    if (msg == null || msg.isBlank()) {
                        msg = "Không thể đăng ký tài khoản. Vui lòng thử lại.";
                    }
                    setRegStatus(msg, Ui.DANGER);
                }
            }
        }.execute();
    }

    private void clearRegistrationFields() {
        regUsernameField.setText("");
        regFullNameField.setText("");
        regEmailField.setText("");
        regPasswordField.setText("");
        regConfirmPasswordField.setText("");
        regDobField.setText("");
        regAddressField.setText("");
        regGenderCombo.setSelectedIndex(0);
    }

    private void setRegStatus(String message, Color color) {
        regStatusLabel.setForeground(color);
        regStatusLabel.setText("<html>" + escapeHtml(message) + "</html>");
    }

    private void setLoginStatus(String message, Color color) {
        loginStatusLabel.setForeground(color);
        loginStatusLabel.setText("<html>" + escapeHtml(message) + "</html>");
    }

    private static String validateRegistrationInput(
            String username,
            String fullName,
            String email,
            String password,
            String confirmPassword,
            String dob,
            String address
    ) {
        if (username.isEmpty()) {
            return "Vui lòng nhập tên đăng nhập.";
        }
        if (!USERNAME_PATTERN.matcher(username).matches()) {
            return "Tên đăng nhập phải từ 3 đến 50 ký tự và chỉ gồm chữ không dấu, số, '.', '_' hoặc '-'.";
        }
        if (fullName.isEmpty()) {
            return "Vui lòng nhập họ và tên.";
        }
        if (fullName.length() > 120) {
            return "Họ và tên không được vượt quá 120 ký tự.";
        }
        if (email.isEmpty()) {
            return "Vui lòng nhập địa chỉ email.";
        }
        if (email.length() > 254 || !EMAIL_PATTERN.matcher(email).matches()) {
            return "Địa chỉ email không hợp lệ.";
        }
        if (password.isBlank()) {
            return "Vui lòng nhập mật khẩu.";
        }
        if (password.length() < 6) {
            return "Mật khẩu phải có ít nhất 6 ký tự.";
        }
        if (password.length() > 128) {
            return "Mật khẩu không được vượt quá 128 ký tự.";
        }
        if (!password.equals(confirmPassword)) {
            return "Xác nhận mật khẩu không khớp với mật khẩu.";
        }
        if (address.length() > 255) {
            return "Địa chỉ không được vượt quá 255 ký tự.";
        }
        if (!dob.isEmpty()) {
            try {
                LocalDate parsed = dob.contains("/")
                        ? LocalDate.parse(dob, VN_DATE_FORMAT)
                        : LocalDate.parse(dob, ISO_DATE_FORMAT);
                LocalDate today = LocalDate.now(VN_ZONE);
                if (parsed.isBefore(MIN_DOB) || parsed.isAfter(today)) {
                    return "Ngày sinh phải từ năm 1900 trở về sau và không vượt quá ngày hiện tại.";
                }
            } catch (DateTimeParseException ex) {
                return "Ngày sinh không hợp lệ. Vui lòng nhập theo định dạng dd/MM/yyyy hoặc yyyy-MM-dd.";
            }
        }
        return null;
    }

    private static String mapGenderCode(String label) {
        if (label == null) {
            return "OTHER";
        }
        return switch (label.strip().toLowerCase(Locale.ROOT)) {
            case "nam", "male" -> "MALE";
            case "nữ", "nu", "female" -> "FEMALE";
            default -> "OTHER";
        };
    }

    private static String escapeHtml(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private JPanel forgotPassword() {
        JPanel p = Ui.form();
        JTextField emailField = Ui.input("Nhập địa chỉ email đã đăng ký");
        Ui.field(p, 0, "Email khôi phục", emailField);
        JLabel hint = new JLabel(
            "<html>Hệ thống sẽ tạo mật khẩu mới ngẫu nhiên và gửi đến địa chỉ email đã đăng ký của bạn.</html>"
        );
        hint.setForeground(Ui.MUTED);
        Ui.field(p, 1, "Lưu ý", hint);
        JButton sendBtn = Ui.primaryButton("Gửi mật khẩu mới qua email", () -> {
            String email = emailField.getText().strip();
            String target = email.isEmpty() ? "email đã đăng ký" : "email " + email;
            JOptionPane.showMessageDialog(
                this,
                "Mô phỏng Phiên bản 1 (giao diện mẫu): Hệ thống sẽ tạo mật khẩu mới ngẫu nhiên và gửi tới "
                    + target + ".\nChưa kết nối máy chủ gửi email thật ở phiên bản này.",
                "Phiên bản 1 — Mô phỏng khôi phục mật khẩu",
                JOptionPane.INFORMATION_MESSAGE
            );
        });
        Ui.field(p, 2, "", sendBtn);
        return p;
    }

    private JPanel loginPanel(Runnable openChat, Runnable openAdmin) {
        JPanel p = Ui.form();
        loginUsernameField = Ui.input("Nhập tên đăng nhập đã đăng ký");
        loginPasswordField = new JPasswordField(22);
        loginPasswordField.setName("Mật khẩu");
        loginPasswordField.putClientProperty("JTextField.placeholderText", "Nhập mật khẩu");

        loginStatusLabel = new JLabel(
                "<html>Xác thực tài khoản trực tiếp qua máy chủ TCP (" + tcpClient.endpoint() + ").</html>"
        );
        loginStatusLabel.setForeground(Ui.MUTED);

        loginSubmitBtn = Ui.primaryButton("Đăng nhập", () -> submitLogin(openChat, openAdmin));
        loginUsernameField.addActionListener(e -> submitLogin(openChat, openAdmin));
        loginPasswordField.addActionListener(e -> submitLogin(openChat, openAdmin));

        Ui.field(p, 0, "Tên đăng nhập *", loginUsernameField);
        Ui.field(p, 1, "Mật khẩu *", loginPasswordField);
        Ui.field(p, 2, "Trạng thái", loginStatusLabel);
        Ui.field(p, 3, "", Ui.row(loginSubmitBtn));
        return p;
    }

    void submitLogin(Runnable openChat, Runnable openAdmin) {
        String username = loginUsernameField.getText().strip().replace("@", "");
        char[] passChars = loginPasswordField.getPassword();
        String password = new String(passChars);
        Arrays.fill(passChars, '\0');

        if (username.isEmpty()) {
            setLoginStatus("Vui lòng nhập tên đăng nhập.", Ui.DANGER);
            return;
        }
        if (password.isEmpty()) {
            setLoginStatus("Vui lòng nhập mật khẩu.", Ui.DANGER);
            return;
        }

        loginSubmitBtn.setEnabled(false);
        setLoginStatus("Đang xác thực với máy chủ TCP (" + tcpClient.endpoint() + ")...", Ui.MUTED);

        new SwingWorker<DirectMessageTcpClient.AuthenticatedAccountPayload, Void>() {
            @Override
            protected DirectMessageTcpClient.AuthenticatedAccountPayload doInBackground() throws Exception {
                return tcpClient.login(username, password);
            }

            @Override
            protected void done() {
                loginSubmitBtn.setEnabled(true);
                try {
                    DirectMessageTcpClient.AuthenticatedAccountPayload payload = get();
                    loginPasswordField.setText("");
                    setLoginStatus("Đăng nhập thành công: @" + payload.username() + " (" + payload.fullName() + ").", Ui.SUCCESS);
                    if (onAuthenticatedLogin != null) {
                        onAuthenticatedLogin.accept(payload);
                    } else if ("ADMIN".equalsIgnoreCase(payload.role())) {
                        openAdmin.run();
                    } else {
                        openChat.run();
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    setLoginStatus("Yêu cầu đăng nhập bị gián đoạn.", Ui.DANGER);
                } catch (ExecutionException ex) {
                    Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                    String msg = cause.getMessage();
                    if (msg == null || msg.isBlank()) {
                        msg = "Không thể đăng nhập. Vui lòng thử lại.";
                    }
                    setLoginStatus(msg, Ui.DANGER);
                }
            }
        }.execute();
    }

    private JPanel fields(String[] labels, String[] values, String action) {
        JPanel p = Ui.form();
        for (int i = 0; i < labels.length; i++) {
            JTextField f = labels[i].toLowerCase().contains("mật khẩu") ? new JPasswordField(22) : Ui.input(labels[i]);
            f.setText(values[i]);
            Ui.field(p, i, labels[i], f);
        }
        Ui.field(p, labels.length + 1, "", Ui.button(action, () -> Ui.demo(this)));
        return p;
    }
}
