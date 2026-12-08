package com.chatsystem.admin.ui;

import com.chatsystem.admin.model.User;
import com.chatsystem.admin.theme.AppTheme;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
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
import java.util.Arrays;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;

/**
 * Modal dialog for Admin password update of a selected user account using masked input.
 * Never displays existing passwords or password hashes, and immediately clears sensitive
 * character buffers after submission or cancellation. Supports both offline preview mode
 * and live authenticated PostgreSQL persistence via {@link AsyncPasswordUpdateHandler}.
 */
public class PasswordUpdateDialog extends JDialog {

    @FunctionalInterface
    public interface AsyncPasswordUpdateHandler {
        String update(long userId, String newPassword, String confirmNewPassword) throws Exception;
    }

    private final boolean liveServerMode;
    private final long targetUserId;
    private final AsyncPasswordUpdateHandler asyncUpdateHandler;
    private final Consumer<String> onAsyncSuccess;

    private final JPasswordField newPasswordField;
    private final JPasswordField confirmPasswordField;
    private final JLabel feedbackLabel;
    private final char defaultEchoChar;

    private JButton cancelButton;
    private JButton updateButton;
    private volatile boolean requestInProgress = false;
    private boolean updatedSuccessfully = false;
    private String lastFeedbackText = "";

    public PasswordUpdateDialog(Window owner, User targetUser) {
        this(owner, targetUser, null, null);
    }

    public PasswordUpdateDialog(
            Window owner,
            User targetUser,
            AsyncPasswordUpdateHandler asyncUpdateHandler,
            Consumer<String> onAsyncSuccess
    ) {
        super(owner, "Cập nhật mật khẩu người dùng", ModalityType.APPLICATION_MODAL);
        this.liveServerMode = asyncUpdateHandler != null;
        this.targetUserId = targetUser != null ? targetUser.getId() : -1L;
        this.asyncUpdateHandler = asyncUpdateHandler;
        this.onAsyncSuccess = onAsyncSuccess;

        this.newPasswordField = createMaskedPasswordField("Nhập mật khẩu mới (tối thiểu 8 ký tự)");
        this.confirmPasswordField = createMaskedPasswordField("Nhập lại mật khẩu mới để xác nhận");
        this.defaultEchoChar = this.newPasswordField.getEchoChar();
        this.feedbackLabel = new JLabel(" ");
        this.feedbackLabel.setFont(AppTheme.FONT_CAPTION_BOLD);
        this.feedbackLabel.setForeground(AppTheme.DANGER);

        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(AppTheme.SURFACE_CARD);

        root.add(createHeader(), BorderLayout.NORTH);
        root.add(createBody(targetUser), BorderLayout.CENTER);
        root.add(createFooter(), BorderLayout.SOUTH);

        setContentPane(root);
        pack();
        setMinimumSize(new Dimension(560, getPreferredSize().height));
        setSize(new Dimension(580, Math.max(450, getPreferredSize().height)));
        setResizable(false);
        setLocationRelativeTo(owner);
        setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
    }

    public long getTargetUserId() {
        return targetUserId;
    }

    public boolean isRequestInProgress() {
        return requestInProgress;
    }

    public boolean isUpdatedSuccessfully() {
        return updatedSuccessfully;
    }

    public String getFeedbackText() {
        return lastFeedbackText;
    }

    public JPasswordField getNewPasswordField() {
        return newPasswordField;
    }

    public JPasswordField getConfirmPasswordField() {
        return confirmPasswordField;
    }

    public JButton getUpdateButton() {
        return updateButton;
    }

    public JButton getCancelButton() {
        return cancelButton;
    }

    private JPanel createHeader() {
        JPanel header = new JPanel();
        header.setLayout(new BoxLayout(header, BoxLayout.Y_AXIS));
        header.setBackground(AppTheme.SURFACE_CARD);
        header.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, AppTheme.BORDER),
                BorderFactory.createEmptyBorder(
                        AppTheme.SPACING_MD + 2,
                        AppTheme.CONTENT_PADDING,
                        AppTheme.SPACING_MD,
                        AppTheme.CONTENT_PADDING
                )
        ));

        JLabel titleLabel = new JLabel("Cập nhật mật khẩu tài khoản");
        titleLabel.setFont(AppTheme.FONT_SECTION_TITLE);
        titleLabel.setForeground(AppTheme.TEXT_PRIMARY);
        titleLabel.setAlignmentX(Component.LEFT_ALIGNMENT);

        JLabel subtitleLabel = new JLabel(
                "Nhập mật khẩu mới bên dưới (dữ liệu được che ký tự và không lưu bản rõ)"
        );
        subtitleLabel.setFont(AppTheme.FONT_CAPTION);
        subtitleLabel.setForeground(AppTheme.TEXT_SECONDARY);
        subtitleLabel.setAlignmentX(Component.LEFT_ALIGNMENT);

        header.add(titleLabel);
        header.add(Box.createVerticalStrut(4));
        header.add(subtitleLabel);
        return header;
    }

    private JPanel createBody(User user) {
        JPanel formPanel = new JPanel(new GridBagLayout());
        formPanel.setBackground(AppTheme.SURFACE_CARD);
        formPanel.setBorder(BorderFactory.createEmptyBorder(
                AppTheme.SPACING_MD,
                AppTheme.CONTENT_PADDING,
                AppTheme.SPACING_MD,
                AppTheme.CONTENT_PADDING
        ));

        GridBagConstraints gbc = new GridBagConstraints();
        gbc.gridx = 0;
        gbc.weightx = 1.0;
        gbc.fill = GridBagConstraints.HORIZONTAL;
        gbc.anchor = GridBagConstraints.WEST;

        // Target user summary card
        JPanel userCard = new JPanel();
        userCard.setLayout(new BoxLayout(userCard, BoxLayout.Y_AXIS));
        userCard.setBackground(AppTheme.PAGE_BG);
        userCard.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(AppTheme.BORDER, 1, true),
                BorderFactory.createEmptyBorder(10, 14, 10, 14)
        ));

        String identityLine = liveServerMode && user.getId() > 0
                ? "Tài khoản: " + user.getFullName() + " (@" + user.getUsername() + ")  •  ID #" + user.getId()
                : "Tài khoản: " + user.getFullName() + " (@" + user.getUsername() + ")";
        JLabel userTitle = new JLabel(identityLine);
        userTitle.setFont(AppTheme.FONT_BODY_BOLD);
        userTitle.setForeground(AppTheme.TEXT_PRIMARY);

        JLabel userMeta = new JLabel(
                "Email: " + user.getEmail() + "  •  TT Tài khoản: " + user.getAccountStatusLabel()
        );
        userMeta.setFont(AppTheme.FONT_CAPTION);
        userMeta.setForeground(AppTheme.TEXT_SECONDARY);

        userCard.add(userTitle);
        userCard.add(Box.createVerticalStrut(3));
        userCard.add(userMeta);

        gbc.gridy = 0;
        gbc.insets = new Insets(0, 0, 14, 0);
        formPanel.add(userCard, gbc);

        // New password label & masked field
        JLabel newPwLabel = new JLabel("Mật khẩu mới *");
        newPwLabel.setFont(AppTheme.FONT_BODY_BOLD);
        newPwLabel.setForeground(AppTheme.TEXT_PRIMARY);
        gbc.gridy = 1;
        gbc.insets = new Insets(0, 0, 6, 0);
        formPanel.add(newPwLabel, gbc);

        gbc.gridy = 2;
        gbc.insets = new Insets(0, 0, 12, 0);
        formPanel.add(newPasswordField, gbc);

        // Confirm password label & masked field
        JLabel confirmPwLabel = new JLabel("Xác nhận mật khẩu mới *");
        confirmPwLabel.setFont(AppTheme.FONT_BODY_BOLD);
        confirmPwLabel.setForeground(AppTheme.TEXT_PRIMARY);
        gbc.gridy = 3;
        gbc.insets = new Insets(0, 0, 6, 0);
        formPanel.add(confirmPwLabel, gbc);

        gbc.gridy = 4;
        gbc.insets = new Insets(0, 0, 8, 0);
        formPanel.add(confirmPasswordField, gbc);

        // Show password toggle checkbox
        JCheckBox showPasswordCheck = new JCheckBox("Hiển thị ký tự mật khẩu khi nhập");
        showPasswordCheck.setFont(AppTheme.FONT_CAPTION);
        showPasswordCheck.setForeground(AppTheme.TEXT_SECONDARY);
        showPasswordCheck.setOpaque(false);
        showPasswordCheck.setFocusPainted(false);
        showPasswordCheck.addActionListener(e -> {
            char echo = showPasswordCheck.isSelected() ? (char) 0 : defaultEchoChar;
            newPasswordField.setEchoChar(echo);
            confirmPasswordField.setEchoChar(echo);
        });
        gbc.gridy = 5;
        gbc.insets = new Insets(0, 0, 6, 0);
        formPanel.add(showPasswordCheck, gbc);

        gbc.gridy = 6;
        gbc.insets = new Insets(0, 0, 0, 0);
        formPanel.add(feedbackLabel, gbc);

        return formPanel;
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

        String footerNote = liveServerMode && targetUserId > 0
                ? "Lưu mã băm vào PostgreSQL (ID #" + targetUserId + ")"
                : (liveServerMode ? "Lưu mã băm vào PostgreSQL" : "Nguyên mẫu (không lưu mật khẩu)");
        JLabel noteLabel = new JLabel(footerNote);
        noteLabel.setFont(AppTheme.FONT_CAPTION);
        noteLabel.setForeground(AppTheme.TEXT_SECONDARY);

        JPanel buttonGroup = new JPanel(new FlowLayout(FlowLayout.RIGHT, AppTheme.SPACING_SM, 0));
        buttonGroup.setOpaque(false);

        cancelButton = AppTheme.createSecondaryButton("Hủy", 96);
        cancelButton.addActionListener(e -> {
            if (!requestInProgress) {
                clearSensitiveBuffers();
                dispose();
            }
        });

        updateButton = AppTheme.createPrimaryButton("Cập nhật mật khẩu", 168);
        updateButton.addActionListener(e -> handleValidateAndSubmit());

        buttonGroup.add(cancelButton);
        buttonGroup.add(updateButton);

        footer.add(noteLabel, BorderLayout.WEST);
        footer.add(buttonGroup, BorderLayout.EAST);
        return footer;
    }

    private void handleValidateAndSubmit() {
        if (requestInProgress) {
            return;
        }
        char[] pw1 = newPasswordField.getPassword();
        char[] pw2 = confirmPasswordField.getPassword();
        final String newPassword;
        final String confirmPassword;
        try {
            if (pw1.length == 0 || pw2.length == 0) {
                showFeedback("Vui lòng nhập đầy đủ mật khẩu mới và xác nhận mật khẩu.", AppTheme.DANGER);
                return;
            }
            if (pw1.length < 8) {
                showFeedback("Mật khẩu mới phải có độ dài tối thiểu 8 ký tự.", AppTheme.DANGER);
                return;
            }
            if (pw1.length > 128) {
                showFeedback("Mật khẩu mới không được vượt quá 128 ký tự.", AppTheme.DANGER);
                return;
            }
            if (!Arrays.equals(pw1, pw2)) {
                showFeedback("Mật khẩu xác nhận không khớp với mật khẩu mới.", AppTheme.DANGER);
                return;
            }
            if (!liveServerMode) {
                updatedSuccessfully = true;
                clearSensitiveBuffers();
                dispose();
                return;
            }
            newPassword = new String(pw1);
            confirmPassword = new String(pw2);
        } finally {
            Arrays.fill(pw1, '\0');
            Arrays.fill(pw2, '\0');
        }

        requestInProgress = true;
        cancelButton.setEnabled(false);
        updateButton.setEnabled(false);
        updateButton.setText("Đang lưu...");
        showFeedback("Đang mã hóa và cập nhật mật khẩu trên máy chủ...", AppTheme.TEXT_SECONDARY);

        new SwingWorker<String, Void>() {
            @Override
            protected String doInBackground() throws Exception {
                return asyncUpdateHandler.update(targetUserId, newPassword, confirmPassword);
            }

            @Override
            protected void done() {
                requestInProgress = false;
                try {
                    String summary = get();
                    updatedSuccessfully = true;
                    lastFeedbackText = summary != null ? summary : "";
                    clearSensitiveBuffers();
                    dispose();
                    if (onAsyncSuccess != null) {
                        onAsyncSuccess.accept(lastFeedbackText);
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    restoreAfterError("Yêu cầu cập nhật mật khẩu bị gián đoạn.");
                } catch (ExecutionException ex) {
                    Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                    String msg = (cause.getMessage() == null || cause.getMessage().isBlank())
                            ? "Không thể cập nhật mật khẩu trên máy chủ."
                            : cause.getMessage();
                    restoreAfterError(msg);
                }
            }
        }.execute();
    }

    private void restoreAfterError(String message) {
        cancelButton.setEnabled(true);
        updateButton.setEnabled(true);
        updateButton.setText("Cập nhật mật khẩu");
        showFeedback(message, AppTheme.DANGER);
    }

    private void showFeedback(String message, Color color) {
        lastFeedbackText = message != null ? message : "";
        feedbackLabel.setForeground(color);
        if (lastFeedbackText.isBlank()) {
            feedbackLabel.setText(" ");
        } else {
            String escaped = lastFeedbackText
                    .replace("&", "&amp;")
                    .replace("<", "&lt;")
                    .replace(">", "&gt;");
            feedbackLabel.setText("<html><div style='width:390px;'>" + escaped + "</div></html>");
        }
        pack();
        setSize(new Dimension(580, Math.max(450, getPreferredSize().height)));
    }

    private void clearSensitiveBuffers() {
        newPasswordField.setText("");
        confirmPasswordField.setText("");
    }

    private JPasswordField createMaskedPasswordField(String placeholder) {
        JPasswordField field = new JPasswordField();
        field.setFont(AppTheme.FONT_BODY);
        field.setForeground(AppTheme.TEXT_PRIMARY);
        field.setPreferredSize(new Dimension(260, AppTheme.CONTROL_HEIGHT));
        field.putClientProperty("JTextField.placeholderText", placeholder);
        return field;
    }
}
