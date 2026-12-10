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
import java.util.function.BiConsumer;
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
    private final BiConsumer<DirectMessageTcpClient.AuthenticatedAccountPayload, DirectMessageTcpClient> onAuthenticatedLogin;
    private Consumer<UserSessionProfile> onProfileUpdated;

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

    // Profile form controls (package-private for UI verification)
    JTextField profileUsernameField;
    JTextField profileFullNameField;
    JTextField profileEmailField;
    JTextField profileAddressField;
    JTextField profileDobField;
    JComboBox<String> profileGenderCombo;
    JLabel profileStatusLabel;
    JButton profileSaveBtn;
    JButton profileReloadBtn;

    // Change-password form controls (package-private for UI verification)
    JPasswordField changeCurrentPasswordField;
    JPasswordField changeNewPasswordField;
    JPasswordField changeConfirmPasswordField;
    JLabel changePasswordStatusLabel;
    JButton changePasswordSubmitBtn;

    // Forgot-password form controls (package-private for UI verification)
    JTextField forgotEmailField;
    JLabel forgotStatusLabel;
    JButton forgotSubmitBtn;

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
            BiConsumer<DirectMessageTcpClient.AuthenticatedAccountPayload, DirectMessageTcpClient> onAuthenticatedLogin,
            Runnable openChat,
            Runnable openAdmin
    ) {
        super(new BorderLayout());
        this.tcpClient = tcpClient != null ? tcpClient : DirectMessageTcpClient.fromEnvironment();
        this.onAuthenticatedLogin = onAuthenticatedLogin;
        UserSessionProfile activeSession = session != null ? session : UserSessionProfile.DEMO_USER;
        String subtitle = signedInSettingsOnly
                ? "Hồ sơ cá nhân & bảo mật tài khoản của " + activeSession.displayLabel() + (this.tcpClient.isAuthenticated() ? "" : " · Bản xem trước giao diện")
                : "Kết nối và trò chuyện cùng ChatSystem · Máy chủ TCP " + this.tcpClient.endpoint();
        JPanel page = Ui.page(signedInSettingsOnly ? "Cài đặt tài khoản" : "Tài khoản của bạn", subtitle);

        if (!signedInSettingsOnly) {
            tabs.addTab("Đăng nhập", loginPanel(openChat, openAdmin));
            tabs.addTab("Đăng ký", registerPanel(null));
            tabs.addTab("Quên mật khẩu", forgotPasswordPanel(null));
        }

        tabs.addTab("Thông tin cá nhân", profilePanel(activeSession));
        tabs.addTab("Đổi mật khẩu", changePasswordPanel());
        page.add(tabs, BorderLayout.CENTER);
        add(page);
        if (this.tcpClient.isAuthenticated()) {
            refreshProfile();
        }
    }

    void setOnProfileUpdated(Consumer<UserSessionProfile> onProfileUpdated) {
        this.onProfileUpdated = onProfileUpdated;
    }

    private JComponent profilePanel(UserSessionProfile activeSession) {
        JPanel p = Ui.form();

        profileUsernameField = Ui.input("Tên đăng nhập");
        profileUsernameField.setText(activeSession.username());
        profileUsernameField.setEditable(false);
        profileUsernameField.setBackground(new Color(0xF3F4F6));
        profileUsernameField.setToolTipText("Tên đăng nhập cố định, không thể chỉnh sửa");

        profileFullNameField = Ui.input("Họ và tên");
        profileFullNameField.setText(activeSession.fullName());

        profileEmailField = Ui.input("Email");
        profileEmailField.setText(activeSession.email());

        profileAddressField = Ui.input("Địa chỉ");
        profileAddressField.setText(activeSession.address());

        profileDobField = Ui.input("Ngày sinh (dd/MM/yyyy)");
        profileDobField.setText(activeSession.dateOfBirth());

        profileGenderCombo = new JComboBox<>(new String[]{"Nam", "Nữ", "Khác", "Không muốn chia sẻ"});
        profileGenderCombo.setSelectedItem(activeSession.gender());

        profileStatusLabel = new JLabel(
                this.tcpClient.isAuthenticated()
                        ? "<html>Tải và lưu thông tin cá nhân trực tiếp với máy chủ TCP (" + this.tcpClient.endpoint() + ").</html>"
                        : "<html>Chưa đăng nhập xác thực — hãy đăng nhập để tải và lưu hồ sơ trên máy chủ.</html>"
        );
        profileStatusLabel.setForeground(Ui.MUTED);

        profileSaveBtn = Ui.primaryButton("Lưu thông tin", this::submitProfileUpdate);
        profileReloadBtn = Ui.button("Tải lại", this::refreshProfile);

        Ui.field(p, 0, "Tên đăng nhập", profileUsernameField);
        Ui.field(p, 1, "Họ và tên *", profileFullNameField);
        Ui.field(p, 2, "Email *", profileEmailField);
        Ui.field(p, 3, "Địa chỉ", profileAddressField);
        Ui.field(p, 4, "Ngày sinh (dd/MM/yyyy)", profileDobField);
        Ui.field(p, 5, "Giới tính", profileGenderCombo);
        Ui.field(p, 6, "Trạng thái", profileStatusLabel);
        Ui.field(p, 7, "", Ui.row(profileSaveBtn, profileReloadBtn));

        JScrollPane scroll = new JScrollPane(p);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getViewport().setBackground(Color.WHITE);
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        return scroll;
    }

    void refreshProfile() {
        if (profileUsernameField == null) {
            return;
        }
        if (!tcpClient.isAuthenticated()) {
            setProfileStatus("Vui lòng đăng nhập xác thực để tải hồ sơ từ máy chủ.", Ui.MUTED);
            return;
        }
        profileSaveBtn.setEnabled(false);
        profileReloadBtn.setEnabled(false);
        setProfileStatus("Đang tải thông tin cá nhân từ máy chủ...", Ui.MUTED);

        new SwingWorker<DirectMessageTcpClient.RegisteredAccountPayload, Void>() {
            @Override
            protected DirectMessageTcpClient.RegisteredAccountPayload doInBackground() throws Exception {
                return tcpClient.fetchProfile();
            }

            @Override
            protected void done() {
                profileSaveBtn.setEnabled(true);
                profileReloadBtn.setEnabled(true);
                try {
                    DirectMessageTcpClient.RegisteredAccountPayload payload = get();
                    UserSessionProfile loaded = UserSessionProfile.fromRegisteredPayload(payload);
                    applyProfileToForm(loaded);
                    setProfileStatus("Đã đồng bộ thông tin cá nhân từ PostgreSQL.", Ui.MUTED);
                    if (onProfileUpdated != null) {
                        onProfileUpdated.accept(loaded);
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    setProfileStatus("Tải thông tin cá nhân bị gián đoạn.", Ui.DANGER);
                } catch (ExecutionException ex) {
                    Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                    String msg = cause.getMessage();
                    setProfileStatus((msg == null || msg.isBlank()) ? "Không thể tải thông tin cá nhân." : msg, Ui.DANGER);
                }
            }
        }.execute();
    }

    void submitProfileUpdate() {
        if (!tcpClient.isAuthenticated()) {
            setProfileStatus("Phiên đăng nhập chưa được xác thực. Vui lòng đăng nhập trước khi lưu thông tin.", Ui.DANGER);
            return;
        }
        String fullName = profileFullNameField.getText().strip();
        String email = profileEmailField.getText().strip();
        String address = profileAddressField.getText().strip();
        String dob = profileDobField.getText().strip();
        String genderLabel = profileGenderCombo.getSelectedItem() != null
                ? profileGenderCombo.getSelectedItem().toString()
                : "Khác";

        String validationError = validateProfileInput(fullName, email, dob, address);
        if (validationError != null) {
            setProfileStatus(validationError, Ui.DANGER);
            return;
        }

        String genderCode = mapGenderCode(genderLabel);
        profileSaveBtn.setEnabled(false);
        profileReloadBtn.setEnabled(false);
        setProfileStatus("Đang lưu thông tin cá nhân lên máy chủ TCP (" + tcpClient.endpoint() + ")...", Ui.MUTED);

        new SwingWorker<DirectMessageTcpClient.RegisteredAccountPayload, Void>() {
            @Override
            protected DirectMessageTcpClient.RegisteredAccountPayload doInBackground() throws Exception {
                return tcpClient.updateProfile(
                        fullName,
                        email,
                        address.isEmpty() ? null : address,
                        dob.isEmpty() ? null : dob,
                        genderCode
                );
            }

            @Override
            protected void done() {
                profileSaveBtn.setEnabled(true);
                profileReloadBtn.setEnabled(true);
                try {
                    DirectMessageTcpClient.RegisteredAccountPayload saved = get();
                    UserSessionProfile updated = UserSessionProfile.fromRegisteredPayload(saved);
                    applyProfileToForm(updated);
                    setProfileStatus("Đã lưu thông tin cá nhân thành công.", Ui.SUCCESS);
                    if (onProfileUpdated != null) {
                        onProfileUpdated.accept(updated);
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    setProfileStatus("Lưu thông tin cá nhân bị gián đoạn.", Ui.DANGER);
                } catch (ExecutionException ex) {
                    Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                    String msg = cause.getMessage();
                    setProfileStatus((msg == null || msg.isBlank()) ? "Không thể lưu thông tin cá nhân." : msg, Ui.DANGER);
                }
            }
        }.execute();
    }

    private JComponent changePasswordPanel() {
        JPanel p = Ui.form();

        changeCurrentPasswordField = new JPasswordField(22);
        changeCurrentPasswordField.setName("Mật khẩu hiện tại");
        changeCurrentPasswordField.putClientProperty("JTextField.placeholderText", "Nhập mật khẩu hiện tại");

        changeNewPasswordField = new JPasswordField(22);
        changeNewPasswordField.setName("Mật khẩu mới");
        changeNewPasswordField.putClientProperty("JTextField.placeholderText", "Tối thiểu 6 ký tự");

        changeConfirmPasswordField = new JPasswordField(22);
        changeConfirmPasswordField.setName("Xác nhận mật khẩu mới");
        changeConfirmPasswordField.putClientProperty("JTextField.placeholderText", "Nhập lại mật khẩu mới");

        changePasswordStatusLabel = new JLabel(
                this.tcpClient.isAuthenticated()
                        ? "<html>Mật khẩu hiện tại được xác minh trên máy chủ trước khi cập nhật mật khẩu mới.</html>"
                        : "<html>Chưa đăng nhập xác thực — hãy đăng nhập để đổi mật khẩu tài khoản.</html>"
        );
        changePasswordStatusLabel.setForeground(Ui.MUTED);

        changePasswordSubmitBtn = Ui.primaryButton("Đổi mật khẩu", this::submitChangePassword);
        changeConfirmPasswordField.addActionListener(e -> submitChangePassword());

        Ui.field(p, 0, "Mật khẩu hiện tại *", changeCurrentPasswordField);
        Ui.field(p, 1, "Mật khẩu mới *", changeNewPasswordField);
        Ui.field(p, 2, "Xác nhận mật khẩu mới *", changeConfirmPasswordField);
        Ui.field(p, 3, "Trạng thái", changePasswordStatusLabel);
        Ui.field(p, 4, "", Ui.row(changePasswordSubmitBtn));

        JScrollPane scroll = new JScrollPane(p);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getViewport().setBackground(Color.WHITE);
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        return scroll;
    }

    void submitChangePassword() {
        if (!tcpClient.isAuthenticated()) {
            setChangePasswordStatus("Phiên đăng nhập chưa được xác thực. Vui lòng đăng nhập trước khi đổi mật khẩu.", Ui.DANGER);
            return;
        }
        char[] curChars = changeCurrentPasswordField.getPassword();
        char[] newChars = changeNewPasswordField.getPassword();
        char[] confirmChars = changeConfirmPasswordField.getPassword();
        String currentPassword = new String(curChars);
        String newPassword = new String(newChars);
        String confirmPassword = new String(confirmChars);
        Arrays.fill(curChars, '\0');
        Arrays.fill(newChars, '\0');
        Arrays.fill(confirmChars, '\0');

        String validationError = validateChangePasswordInput(currentPassword, newPassword, confirmPassword);
        if (validationError != null) {
            setChangePasswordStatus(validationError, Ui.DANGER);
            return;
        }

        changePasswordSubmitBtn.setEnabled(false);
        setChangePasswordStatus("Đang gửi yêu cầu đổi mật khẩu tới máy chủ TCP (" + tcpClient.endpoint() + ")...", Ui.MUTED);

        new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() throws Exception {
                tcpClient.changePassword(currentPassword, newPassword, confirmPassword);
                return null;
            }

            @Override
            protected void done() {
                changePasswordSubmitBtn.setEnabled(true);
                try {
                    get();
                    changeCurrentPasswordField.setText("");
                    changeNewPasswordField.setText("");
                    changeConfirmPasswordField.setText("");
                    setChangePasswordStatus("Đổi mật khẩu thành công. Lần đăng nhập tiếp theo hãy sử dụng mật khẩu mới.", Ui.SUCCESS);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    setChangePasswordStatus("Yêu cầu đổi mật khẩu bị gián đoạn.", Ui.DANGER);
                } catch (ExecutionException ex) {
                    Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                    String msg = cause.getMessage();
                    setChangePasswordStatus((msg == null || msg.isBlank()) ? "Không thể đổi mật khẩu. Vui lòng thử lại." : msg, Ui.DANGER);
                }
            }
        }.execute();
    }

    private void setChangePasswordStatus(String message, Color color) {
        changePasswordStatusLabel.setForeground(color);
        changePasswordStatusLabel.setText("<html>" + escapeHtml(message) + "</html>");
    }

    private static String validateChangePasswordInput(String currentPassword, String newPassword, String confirmPassword) {
        if (currentPassword.isEmpty()) {
            return "Vui lòng nhập mật khẩu hiện tại.";
        }
        if (newPassword.isBlank()) {
            return "Vui lòng nhập mật khẩu mới.";
        }
        if (newPassword.length() < 6) {
            return "Mật khẩu mới phải có ít nhất 6 ký tự.";
        }
        if (newPassword.length() > 128) {
            return "Mật khẩu mới không được vượt quá 128 ký tự.";
        }
        if (!newPassword.equals(confirmPassword)) {
            return "Xác nhận mật khẩu mới không khớp.";
        }
        if (newPassword.equals(currentPassword)) {
            return "Mật khẩu mới phải khác mật khẩu hiện tại.";
        }
        return null;
    }

    private void applyProfileToForm(UserSessionProfile profile) {
        profileUsernameField.setText(profile.username());
        profileFullNameField.setText(profile.fullName());
        profileEmailField.setText(profile.email());
        profileAddressField.setText(profile.address());
        profileDobField.setText(profile.dateOfBirth());
        profileGenderCombo.setSelectedItem(profile.gender());
    }

    private void setProfileStatus(String message, Color color) {
        profileStatusLabel.setForeground(color);
        profileStatusLabel.setText("<html>" + escapeHtml(message) + "</html>");
    }

    private static String validateProfileInput(String fullName, String email, String dob, String address) {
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

    static JComponent createStandaloneForgotPasswordPanel(
            DirectMessageTcpClient client,
            Consumer<String> onSent
    ) {
        AccountPanel holder = new AccountPanel(
                UserSessionProfile.DEMO_USER,
                true,
                client,
                null,
                () -> {},
                () -> {}
        );
        return holder.forgotPasswordPanel(onSent);
    }

    private JPanel forgotPasswordPanel(Consumer<String> onSent) {
        JPanel p = Ui.form();
        forgotEmailField = Ui.input("Nhập địa chỉ email đã đăng ký");
        Ui.field(p, 0, "Email khôi phục *", forgotEmailField);

        JLabel hint = new JLabel(
            "<html><div style='width:330px;'>Máy chủ sẽ tạo mật khẩu ngẫu nhiên và gửi đến địa chỉ email đã đăng ký. "
                + "Nếu gửi email thất bại, mật khẩu hiện tại của bạn vẫn giữ nguyên.</div></html>"
        );
        hint.setForeground(Ui.MUTED);
        Ui.field(p, 1, "Lưu ý", hint);

        forgotStatusLabel = new JLabel(
                "<html><div style='width:330px;'>Gửi yêu cầu khôi phục mật khẩu qua máy chủ TCP ("
                        + escapeHtml(tcpClient.endpoint()) + ").</div></html>"
        );
        forgotStatusLabel.setForeground(Ui.MUTED);
        Ui.field(p, 2, "Trạng thái", forgotStatusLabel);

        forgotSubmitBtn = Ui.primaryButton("Gửi mật khẩu mới qua email", () -> submitForgotPassword(onSent));
        forgotSubmitBtn.setPreferredSize(new Dimension(Math.max(220, forgotSubmitBtn.getPreferredSize().width + 20), 40));
        forgotEmailField.addActionListener(e -> submitForgotPassword(onSent));
        Ui.field(p, 3, "", Ui.row(forgotSubmitBtn));
        return p;
    }

    void submitForgotPassword(Consumer<String> onSent) {
        String email = forgotEmailField.getText() == null ? "" : forgotEmailField.getText().strip();
        if (email.isEmpty()) {
            setForgotStatus("Vui lòng nhập địa chỉ email đã đăng ký.", Ui.DANGER);
            return;
        }
        if (email.length() > 254 || !EMAIL_PATTERN.matcher(email).matches()) {
            setForgotStatus("Địa chỉ email không hợp lệ.", Ui.DANGER);
            return;
        }

        forgotSubmitBtn.setEnabled(false);
        setForgotStatus("Đang tạo mật khẩu mới và gửi email qua máy chủ TCP (" + tcpClient.endpoint() + ")...", Ui.MUTED);

        new SwingWorker<String, Void>() {
            @Override
            protected String doInBackground() throws Exception {
                return tcpClient.forgotPassword(email);
            }

            @Override
            protected void done() {
                forgotSubmitBtn.setEnabled(true);
                try {
                    String msg = get();
                    setForgotStatus(msg, Ui.SUCCESS);
                    if (onSent != null) {
                        onSent.accept(email);
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    setForgotStatus("Yêu cầu khôi phục mật khẩu bị gián đoạn.", Ui.DANGER);
                } catch (ExecutionException ex) {
                    Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                    String msg = cause.getMessage();
                    setForgotStatus((msg == null || msg.isBlank()) ? "Không thể khôi phục mật khẩu. Vui lòng thử lại." : msg, Ui.DANGER);
                }
            }
        }.execute();
    }

    private void setForgotStatus(String message, Color color) {
        forgotStatusLabel.setForeground(color);
        forgotStatusLabel.setText("<html><div style='width:330px;'>" + escapeHtml(message) + "</div></html>");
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

        if (username.isEmpty()) {
            Arrays.fill(passChars, '\0');
            setLoginStatus("Vui lòng nhập tên đăng nhập.", Ui.DANGER);
            return;
        }
        if (passChars.length == 0) {
            setLoginStatus("Vui lòng nhập mật khẩu.", Ui.DANGER);
            return;
        }

        loginSubmitBtn.setEnabled(false);
        setLoginStatus("Đang xác thực với máy chủ TCP (" + tcpClient.endpoint() + ")...", Ui.MUTED);

        record Workspace(DirectMessageTcpClient.AuthenticatedAccountPayload account, DirectMessageTcpClient client) {}
        new SwingWorker<Workspace, Void>() {
            @Override
            protected Workspace doInBackground() throws Exception {
                try {
                    DirectMessageTcpClient.AuthenticatedAccountPayload account = tcpClient.login(username, new String(passChars));
                    DirectMessageTcpClient prepared = tcpClient.prepareWorkspace(account, passChars);
                    return new Workspace(account, prepared);
                } finally {
                    Arrays.fill(passChars, '\0');
                }
            }

            @Override
            protected void done() {
                loginSubmitBtn.setEnabled(true);
                try {
                    Workspace workspace = get();
                    DirectMessageTcpClient.AuthenticatedAccountPayload payload = workspace.account();
                    loginPasswordField.setText("");
                    setLoginStatus("Đăng nhập thành công: @" + payload.username() + " (" + payload.fullName() + ").", Ui.SUCCESS);
                    if (onAuthenticatedLogin != null) {
                        onAuthenticatedLogin.accept(payload, workspace.client());
                    } else {
                        Thread.startVirtualThread(workspace.client()::close);
                        if ("ADMIN".equalsIgnoreCase(payload.role())) {
                            openAdmin.run();
                        } else {
                            openChat.run();
                        }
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
