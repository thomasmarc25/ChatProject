package com.chatsystem.admin.ui;

import com.chatsystem.admin.model.User;
import com.chatsystem.admin.theme.AppTheme;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JTextField;
import javax.swing.SwingWorker;
import javax.swing.WindowConstants;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Window;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.concurrent.ExecutionException;

/**
 * Modal dialog for adding or editing a user account in ChatSystem Admin.
 * Supports both live PostgreSQL user creation via {@code ADMIN_CREATE_USER} (including
 * initial password + confirmation fields) and offline in-memory preview mode.
 */
public class UserFormDialog extends JDialog {

    public interface UserFormSubmitListener {
        void onSubmit(
                String username,
                String fullName,
                String address,
                LocalDate dateOfBirth,
                String gender,
                String email
        );
    }

    public interface AsyncCreateUserHandler {
        void createUser(
                String username,
                String fullName,
                String email,
                String password,
                String confirmPassword,
                String address,
                String dateOfBirth,
                String gender
        ) throws Exception;
    }

    public interface AsyncEditUserHandler {
        void updateUser(
                long userId,
                String fullName,
                String email,
                String address,
                String dateOfBirth,
                String gender
        ) throws Exception;
    }

    private final JTextField usernameField;
    private final JTextField fullNameField;
    private final JTextField emailField;
    private final JPasswordField passwordField;
    private final JPasswordField confirmPasswordField;
    private final JTextField dateOfBirthField;
    private final JComboBox<String> genderCombo;
    private final JTextField addressField;
    private final JLabel validationLabel;
    private final UserFormSubmitListener submitListener;
    private final AsyncCreateUserHandler asyncCreateHandler;
    private final AsyncEditUserHandler asyncEditHandler;
    private final Runnable onAsyncSuccess;
    private final boolean liveCreateMode;
    private final boolean liveEditMode;
    private final long targetUserId;
    private final String targetUsername;

    private JButton saveButton;
    private JButton cancelButton;
    private volatile boolean submitInProgress;
    private volatile boolean createdSuccessfully;

    public UserFormDialog(Window owner) {
        this(owner, null, null, null, null, null);
    }

    public UserFormDialog(Window owner, User existingUser) {
        this(owner, existingUser, null, null, null, null);
    }

    public UserFormDialog(Window owner, User existingUser, UserFormSubmitListener submitListener) {
        this(owner, existingUser, submitListener, null, null, null);
    }

    public UserFormDialog(Window owner, AsyncCreateUserHandler asyncCreateHandler, Runnable onAsyncSuccess) {
        this(owner, null, null, asyncCreateHandler, null, onAsyncSuccess);
    }

    public UserFormDialog(Window owner, User existingUser, AsyncEditUserHandler asyncEditHandler, Runnable onAsyncSuccess) {
        this(owner, existingUser, null, null, asyncEditHandler, onAsyncSuccess);
    }

    private UserFormDialog(
            Window owner,
            User existingUser,
            UserFormSubmitListener submitListener,
            AsyncCreateUserHandler asyncCreateHandler,
            AsyncEditUserHandler asyncEditHandler,
            Runnable onAsyncSuccess
    ) {
        super(
                owner,
                existingUser == null ? "Thêm người dùng mới" : "Cập nhật thông tin người dùng",
                ModalityType.APPLICATION_MODAL
        );
        this.submitListener = submitListener;
        this.asyncCreateHandler = asyncCreateHandler;
        this.asyncEditHandler = asyncEditHandler;
        this.onAsyncSuccess = onAsyncSuccess;
        this.liveCreateMode = (existingUser == null && asyncCreateHandler != null);
        this.liveEditMode = (existingUser != null && asyncEditHandler != null);
        this.targetUserId = existingUser != null ? existingUser.getId() : -1L;
        this.targetUsername = existingUser != null ? existingUser.getUsername() : "";

        this.usernameField = createStyledTextField("Ví dụ: nguyenvanan");
        this.fullNameField = createStyledTextField("Ví dụ: Nguyễn Văn An");
        this.emailField = createStyledTextField("Ví dụ: nguyenvanan@chatsystem.vn");
        this.passwordField = createStyledPasswordField("Tối thiểu 6 ký tự");
        this.confirmPasswordField = createStyledPasswordField("Nhập lại mật khẩu");
        this.dateOfBirthField = createStyledTextField("dd/MM/yyyy (Ví dụ: 14/03/2002)");
        this.genderCombo = new JComboBox<>(new String[]{"Nam", "Nữ", "Khác"});
        this.genderCombo.setFont(AppTheme.FONT_BODY);
        this.genderCombo.setPreferredSize(new Dimension(220, AppTheme.CONTROL_HEIGHT));
        this.addressField = createStyledTextField("Ví dụ: 12 Nguyễn Huệ, Quận 1, TP.HCM");
        this.validationLabel = new JLabel(" ");
        this.validationLabel.setFont(AppTheme.FONT_CAPTION_BOLD);
        this.validationLabel.setForeground(AppTheme.DANGER);

        if (existingUser != null) {
            populateFields(existingUser);
            if (this.liveEditMode) {
                this.usernameField.setEditable(false);
                this.usernameField.setBackground(new Color(0xF3F4F6));
                this.usernameField.setToolTipText("Tên đăng nhập cố định — chỉnh sửa theo mã tài khoản ID #" + this.targetUserId);
            }
        }

        initDialogLayout(existingUser != null);
        pack();
        int minH = liveCreateMode ? 600 : 520;
        setMinimumSize(new Dimension(620, Math.max(minH, getPreferredSize().height)));
        setSize(new Dimension(660, Math.max(minH, getPreferredSize().height)));
        setResizable(false);
        setLocationRelativeTo(owner);
        setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
    }

    public JTextField getUsernameField() {
        return usernameField;
    }

    public JTextField getFullNameField() {
        return fullNameField;
    }

    public JTextField getEmailField() {
        return emailField;
    }

    public JPasswordField getPasswordField() {
        return passwordField;
    }

    public JPasswordField getConfirmPasswordField() {
        return confirmPasswordField;
    }

    public JTextField getDateOfBirthField() {
        return dateOfBirthField;
    }

    public JComboBox<String> getGenderCombo() {
        return genderCombo;
    }

    public JTextField getAddressField() {
        return addressField;
    }

    public JButton getSaveButton() {
        return saveButton;
    }

    public JLabel getValidationLabel() {
        return validationLabel;
    }

    public boolean isSubmitInProgress() {
        return submitInProgress;
    }

    public boolean isCreatedSuccessfully() {
        return createdSuccessfully;
    }

    public boolean isSavedSuccessfully() {
        return createdSuccessfully;
    }

    public long getTargetUserId() {
        return targetUserId;
    }

    private void populateFields(User user) {
        usernameField.setText(user.getUsername());
        fullNameField.setText(user.getFullName());
        emailField.setText(user.getEmail());
        dateOfBirthField.setText(user.getFormattedDateOfBirth());
        genderCombo.setSelectedItem(user.getGender());
        addressField.setText(user.getAddress());
    }

    private void initDialogLayout(boolean editMode) {
        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(AppTheme.SURFACE_CARD);

        root.add(createHeader(editMode), BorderLayout.NORTH);
        root.add(createFormBody(), BorderLayout.CENTER);
        root.add(createFooter(), BorderLayout.SOUTH);

        setContentPane(root);
    }

    private JPanel createHeader(boolean editMode) {
        JPanel header = new JPanel();
        header.setLayout(new BoxLayout(header, BoxLayout.Y_AXIS));
        header.setBackground(AppTheme.SURFACE_CARD);
        header.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, AppTheme.BORDER),
                BorderFactory.createEmptyBorder(
                        AppTheme.SPACING_MD + 4,
                        AppTheme.CONTENT_PADDING,
                        AppTheme.SPACING_MD,
                        AppTheme.CONTENT_PADDING
                )
        ));

        JLabel titleLabel = new JLabel(
                editMode ? "Cập nhật thông tin người dùng" : "Thêm người dùng mới"
        );
        titleLabel.setFont(AppTheme.FONT_SECTION_TITLE);
        titleLabel.setForeground(AppTheme.TEXT_PRIMARY);
        titleLabel.setAlignmentX(Component.LEFT_ALIGNMENT);

        JLabel subtitleLabel = new JLabel(
                liveCreateMode
                        ? "Tạo tài khoản người dùng mới trực tiếp vào PostgreSQL qua máy chủ TCP (vai trò USER)"
                        : liveEditMode
                            ? "Chỉnh sửa thông tin tài khoản @" + targetUsername + " (ID #" + targetUserId + ") trực tiếp vào PostgreSQL"
                            : "Điền đầy đủ các thông tin hồ sơ tài khoản bên dưới (Tên đăng nhập, Họ tên, Địa chỉ, Ngày sinh, Giới tính, Email)"
        );
        subtitleLabel.setFont(AppTheme.FONT_CAPTION);
        subtitleLabel.setForeground(AppTheme.TEXT_SECONDARY);
        subtitleLabel.setAlignmentX(Component.LEFT_ALIGNMENT);

        header.add(titleLabel);
        header.add(Box.createVerticalStrut(4));
        header.add(subtitleLabel);
        return header;
    }

    private JPanel createFormBody() {
        JPanel formPanel = new JPanel(new GridBagLayout());
        formPanel.setBackground(AppTheme.SURFACE_CARD);
        formPanel.setBorder(BorderFactory.createEmptyBorder(
                AppTheme.SPACING_MD + 4,
                AppTheme.CONTENT_PADDING,
                AppTheme.SPACING_MD + 4,
                AppTheme.CONTENT_PADDING
        ));

        int row = 0;

        // Username & Full Name
        addFormLabel(formPanel, "Tên đăng nhập *", 0, row, 0.5, new Insets(0, 0, 6, 8));
        addFormLabel(formPanel, "Họ và tên *", 1, row, 0.5, new Insets(0, 8, 6, 0));
        row++;

        addFormControl(formPanel, usernameField, 0, row, 1, 0.5, new Insets(0, 0, 14, 8));
        addFormControl(formPanel, fullNameField, 1, row, 1, 0.5, new Insets(0, 8, 14, 0));
        row++;

        // Email (full width)
        addFormLabel(formPanel, "Địa chỉ Email *", 0, row, 1.0, new Insets(0, 0, 6, 0), 2);
        row++;
        addFormControl(formPanel, emailField, 0, row, 2, 1.0, new Insets(0, 0, 14, 0));
        row++;

        // Password & Confirm Password (only in live PostgreSQL Add User mode)
        if (liveCreateMode) {
            addFormLabel(formPanel, "Mật khẩu ban đầu *", 0, row, 0.5, new Insets(0, 0, 6, 8));
            addFormLabel(formPanel, "Xác nhận mật khẩu *", 1, row, 0.5, new Insets(0, 8, 6, 0));
            row++;

            addFormControl(formPanel, passwordField, 0, row, 1, 0.5, new Insets(0, 0, 14, 8));
            addFormControl(formPanel, confirmPasswordField, 1, row, 1, 0.5, new Insets(0, 8, 14, 0));
            row++;
        }

        // Date of Birth & Gender
        addFormLabel(formPanel, "Ngày sinh (dd/MM/yyyy)", 0, row, 0.5, new Insets(0, 0, 6, 8));
        addFormLabel(formPanel, "Giới tính", 1, row, 0.5, new Insets(0, 8, 6, 0));
        row++;

        addFormControl(formPanel, dateOfBirthField, 0, row, 1, 0.5, new Insets(0, 0, 14, 8));
        addFormControl(formPanel, genderCombo, 1, row, 1, 0.5, new Insets(0, 8, 14, 0));
        row++;

        // Address (full width)
        addFormLabel(formPanel, "Địa chỉ liên hệ", 0, row, 1.0, new Insets(0, 0, 6, 0), 2);
        row++;
        addFormControl(formPanel, addressField, 0, row, 2, 1.0, new Insets(0, 0, 8, 0));
        row++;

        // Validation feedback message
        addFormControl(formPanel, validationLabel, 0, row, 2, 1.0, new Insets(2, 0, 0, 0));

        return formPanel;
    }

    private void addFormLabel(JPanel panel, String text, int gridx, int gridy, double weightx, Insets insets) {
        addFormLabel(panel, text, gridx, gridy, weightx, insets, 1);
    }

    private void addFormLabel(
            JPanel panel,
            String text,
            int gridx,
            int gridy,
            double weightx,
            Insets insets,
            int gridwidth
    ) {
        JLabel label = new JLabel(text);
        label.setFont(AppTheme.FONT_BODY_BOLD);
        label.setForeground(AppTheme.TEXT_PRIMARY);

        GridBagConstraints gbc = new GridBagConstraints();
        gbc.gridx = gridx;
        gbc.gridy = gridy;
        gbc.gridwidth = gridwidth;
        gbc.weightx = weightx;
        gbc.fill = GridBagConstraints.HORIZONTAL;
        gbc.anchor = GridBagConstraints.WEST;
        gbc.insets = insets;
        panel.add(label, gbc);
    }

    private void addFormControl(
            JPanel panel,
            Component control,
            int gridx,
            int gridy,
            int gridwidth,
            double weightx,
            Insets insets
    ) {
        GridBagConstraints gbc = new GridBagConstraints();
        gbc.gridx = gridx;
        gbc.gridy = gridy;
        gbc.gridwidth = gridwidth;
        gbc.weightx = weightx;
        gbc.fill = GridBagConstraints.HORIZONTAL;
        gbc.anchor = GridBagConstraints.WEST;
        gbc.insets = insets;
        panel.add(control, gbc);
    }

    private JPanel createFooter() {
        JPanel footer = new JPanel(new BorderLayout());
        footer.setBackground(AppTheme.PAGE_BG);
        footer.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, AppTheme.BORDER),
                BorderFactory.createEmptyBorder(
                        AppTheme.SPACING_MD - 2,
                        AppTheme.CONTENT_PADDING,
                        AppTheme.SPACING_MD - 2,
                        AppTheme.CONTENT_PADDING
                )
        ));

        JLabel noteLabel = new JLabel(
                liveCreateMode
                        ? "Lưu trực tiếp vào PostgreSQL qua máy chủ TCP"
                        : liveEditMode
                            ? "Lưu theo ID #" + targetUserId + " vào PostgreSQL qua máy chủ TCP"
                            : "Chế độ xem trước (in-memory)"
        );
        noteLabel.setFont(AppTheme.FONT_CAPTION);
        noteLabel.setForeground(AppTheme.TEXT_SECONDARY);

        JPanel buttonGroup = new JPanel(new FlowLayout(FlowLayout.RIGHT, AppTheme.SPACING_SM, 0));
        buttonGroup.setOpaque(false);

        cancelButton = AppTheme.createSecondaryButton("Hủy", 100);
        cancelButton.addActionListener(e -> dispose());

        saveButton = AppTheme.createPrimaryButton(
                liveCreateMode ? "Tạo tài khoản" : liveEditMode ? "Lưu thay đổi" : "Lưu thông tin",
                148
        );
        saveButton.addActionListener(e -> handleSave());

        buttonGroup.add(cancelButton);
        buttonGroup.add(saveButton);

        footer.add(noteLabel, BorderLayout.WEST);
        footer.add(buttonGroup, BorderLayout.EAST);
        return footer;
    }

    private void handleSave() {
        if (submitInProgress) {
            return;
        }
        String username = usernameField.getText().trim();
        String fullName = fullNameField.getText().trim();
        String email = emailField.getText().trim();
        String dobText = dateOfBirthField.getText().trim();
        String gender = (String) genderCombo.getSelectedItem();
        String address = addressField.getText().trim();

        if (username.isEmpty() || fullName.isEmpty() || email.isEmpty()) {
            setValidationMessage("Vui lòng nhập đầy đủ Tên đăng nhập, Họ và tên và Địa chỉ Email.", AppTheme.DANGER);
            return;
        }

        if (liveCreateMode) {
            handleLiveCreate(username, fullName, email, dobText, gender != null ? gender : "Khác", address);
            return;
        }
        if (liveEditMode) {
            handleLiveEdit(fullName, email, dobText, gender != null ? gender : "Khác", address);
            return;
        }

        LocalDate dob = LocalDate.of(2002, 1, 1);
        if (!dobText.isEmpty()) {
            try {
                dob = LocalDate.parse(dobText, User.DATE_FORMATTER);
            } catch (DateTimeParseException ex) {
                setValidationMessage("Ngày sinh không đúng định dạng dd/MM/yyyy (Ví dụ: 14/03/2002).", AppTheme.DANGER);
                return;
            }
        }

        if (submitListener != null) {
            submitListener.onSubmit(username, fullName, address, dob, gender != null ? gender : "Khác", email);
        }
        dispose();
    }

    private void handleLiveCreate(
            String username,
            String fullName,
            String email,
            String dobText,
            String gender,
            String address
    ) {
        char[] passChars = passwordField.getPassword();
        char[] confirmChars = confirmPasswordField.getPassword();
        String password = new String(passChars);
        String confirmPassword = new String(confirmChars);
        Arrays.fill(passChars, '\0');
        Arrays.fill(confirmChars, '\0');

        if (password.isBlank()) {
            setValidationMessage("Vui lòng nhập mật khẩu ban đầu (tối thiểu 6 ký tự).", AppTheme.DANGER);
            return;
        }
        if (password.length() < 6) {
            setValidationMessage("Mật khẩu phải có ít nhất 6 ký tự.", AppTheme.DANGER);
            return;
        }
        if (!password.equals(confirmPassword)) {
            setValidationMessage("Xác nhận mật khẩu không khớp với mật khẩu.", AppTheme.DANGER);
            return;
        }
        if (!dobText.isEmpty()) {
            try {
                LocalDate.parse(dobText, User.DATE_FORMATTER);
            } catch (DateTimeParseException ex) {
                setValidationMessage("Ngày sinh không đúng định dạng dd/MM/yyyy (Ví dụ: 14/03/2002).", AppTheme.DANGER);
                return;
            }
        }

        submitInProgress = true;
        createdSuccessfully = false;
        saveButton.setEnabled(false);
        cancelButton.setEnabled(false);
        setValidationMessage("Đang tạo tài khoản mới trên máy chủ PostgreSQL...", AppTheme.TEXT_SECONDARY);

        new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() throws Exception {
                asyncCreateHandler.createUser(
                        username,
                        fullName,
                        email,
                        password,
                        confirmPassword,
                        address,
                        dobText.isEmpty() ? null : dobText,
                        gender
                );
                return null;
            }

            @Override
            protected void done() {
                submitInProgress = false;
                saveButton.setEnabled(true);
                cancelButton.setEnabled(true);
                try {
                    get();
                    createdSuccessfully = true;
                    if (onAsyncSuccess != null) {
                        onAsyncSuccess.run();
                    }
                    dispose();
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    setValidationMessage("Yêu cầu tạo tài khoản bị gián đoạn.", AppTheme.DANGER);
                } catch (ExecutionException ex) {
                    Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                    String msg = (cause.getMessage() == null || cause.getMessage().isBlank())
                            ? "Không thể tạo tài khoản người dùng mới."
                            : cause.getMessage();
                    setValidationMessage(msg, AppTheme.DANGER);
                }
            }
        }.execute();
    }

    private void handleLiveEdit(
            String fullName,
            String email,
            String dobText,
            String gender,
            String address
    ) {
        if (!dobText.isEmpty()) {
            try {
                LocalDate.parse(dobText, User.DATE_FORMATTER);
            } catch (DateTimeParseException ex) {
                setValidationMessage("Ngày sinh không đúng định dạng dd/MM/yyyy (Ví dụ: 14/03/2002).", AppTheme.DANGER);
                return;
            }
        }

        submitInProgress = true;
        createdSuccessfully = false;
        saveButton.setEnabled(false);
        cancelButton.setEnabled(false);
        setValidationMessage("Đang cập nhật thông tin tài khoản (ID #" + targetUserId + ") lên PostgreSQL...", AppTheme.TEXT_SECONDARY);

        new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() throws Exception {
                asyncEditHandler.updateUser(
                        targetUserId,
                        fullName,
                        email,
                        address,
                        dobText.isEmpty() ? null : dobText,
                        gender
                );
                return null;
            }

            @Override
            protected void done() {
                submitInProgress = false;
                saveButton.setEnabled(true);
                cancelButton.setEnabled(true);
                try {
                    get();
                    createdSuccessfully = true;
                    if (onAsyncSuccess != null) {
                        onAsyncSuccess.run();
                    }
                    dispose();
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    setValidationMessage("Yêu cầu cập nhật thông tin bị gián đoạn.", AppTheme.DANGER);
                } catch (ExecutionException ex) {
                    Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                    String msg = (cause.getMessage() == null || cause.getMessage().isBlank())
                            ? "Không thể cập nhật thông tin người dùng."
                            : cause.getMessage();
                    setValidationMessage(msg, AppTheme.DANGER);
                }
            }
        }.execute();
    }

    private void setValidationMessage(String text, Color color) {
        validationLabel.setForeground(color);
        String escaped = text == null ? " " : text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        validationLabel.setText("<html><div style='width:540px;'>" + escaped + "</div></html>");
    }

    private JTextField createStyledTextField(String placeholder) {
        JTextField textField = new JTextField();
        textField.setFont(AppTheme.FONT_BODY);
        textField.setForeground(AppTheme.TEXT_PRIMARY);
        textField.setPreferredSize(new Dimension(220, AppTheme.CONTROL_HEIGHT));
        textField.putClientProperty("JTextField.placeholderText", placeholder);
        return textField;
    }

    private JPasswordField createStyledPasswordField(String placeholder) {
        JPasswordField field = new JPasswordField();
        field.setFont(AppTheme.FONT_BODY);
        field.setForeground(AppTheme.TEXT_PRIMARY);
        field.setPreferredSize(new Dimension(220, AppTheme.CONTROL_HEIGHT));
        field.putClientProperty("JTextField.placeholderText", placeholder);
        return field;
    }
}
