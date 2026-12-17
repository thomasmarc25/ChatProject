package com.chatsystem.admin.ui;

import com.chatsystem.admin.model.SpamReportRecord;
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
import javax.swing.SwingWorker;
import javax.swing.WindowConstants;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Window;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;

/**
 * Reusable modal confirmation dialog for User Management actions
 * (Delete account confirmation and Lock/Unlock account confirmation).
 */
public class ConfirmActionDialog extends JDialog {

    /**
     * Async server action executed off-EDT when confirming in live PostgreSQL mode.
     * Returns a Vietnamese confirmation summary on success, or throws an exception
     * carrying a clear Vietnamese restriction/error message on failure.
     */
    @FunctionalInterface
    public interface AsyncConfirmHandler {
        String execute() throws Exception;
    }

    @FunctionalInterface
    public interface SpamResolveHandler {
        String execute(boolean lockReportedAccount) throws Exception;
    }

    private final boolean liveServerMode;
    private final long targetUserId;
    private String confirmButtonText;
    private final AsyncConfirmHandler asyncConfirmHandler;
    private final Consumer<String> onAsyncSuccess;
    private final JCheckBox optionalCheckBox;

    private boolean confirmed = false;
    private volatile boolean requestInProgress = false;
    private String lastStatusMessage = "";
    private String resultMessage = "";

    private JLabel statusLabel;
    private JButton cancelButton;
    private JButton confirmButton;

    public ConfirmActionDialog(
            Window owner,
            String dialogTitle,
            String headingText,
            String descriptionText,
            User targetUser,
            String confirmButtonText,
            Color confirmAccentColor
    ) {
        this(owner, dialogTitle, headingText, descriptionText, targetUser, confirmButtonText, confirmAccentColor, null, null, null);
    }

    public ConfirmActionDialog(
            Window owner,
            String dialogTitle,
            String headingText,
            String descriptionText,
            User targetUser,
            String confirmButtonText,
            Color confirmAccentColor,
            AsyncConfirmHandler asyncConfirmHandler,
            Consumer<String> onAsyncSuccess
    ) {
        this(owner, dialogTitle, headingText, descriptionText, targetUser, confirmButtonText, confirmAccentColor, asyncConfirmHandler, onAsyncSuccess, null);
    }

    private ConfirmActionDialog(
            Window owner,
            String dialogTitle,
            String headingText,
            String descriptionText,
            User targetUser,
            String confirmButtonText,
            Color confirmAccentColor,
            AsyncConfirmHandler asyncConfirmHandler,
            Consumer<String> onAsyncSuccess,
            JCheckBox optionalCheckBox
    ) {
        super(owner, dialogTitle, ModalityType.APPLICATION_MODAL);
        this.liveServerMode = asyncConfirmHandler != null;
        this.targetUserId = targetUser != null ? targetUser.getId() : -1L;
        this.confirmButtonText = confirmButtonText;
        this.asyncConfirmHandler = asyncConfirmHandler;
        this.onAsyncSuccess = onAsyncSuccess;
        this.optionalCheckBox = optionalCheckBox;

        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(AppTheme.SURFACE_CARD);

        root.add(createHeader(headingText, confirmAccentColor), BorderLayout.NORTH);
        root.add(createBody(descriptionText, targetUser), BorderLayout.CENTER);
        root.add(createFooter(confirmButtonText, confirmAccentColor), BorderLayout.SOUTH);

        setContentPane(root);
        pack();
        setMinimumSize(new Dimension(560, getPreferredSize().height));
        setSize(new Dimension(590, Math.max(335, getPreferredSize().height)));
        setResizable(false);
        setLocationRelativeTo(owner);
        setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
    }

    public JCheckBox getOptionalCheckBox() {
        return optionalCheckBox;
    }

    public boolean isConfirmed() {
        return confirmed;
    }

    public boolean isRequestInProgress() {
        return requestInProgress;
    }

    public long getTargetUserId() {
        return targetUserId;
    }

    public String getStatusMessage() {
        return lastStatusMessage;
    }

    public String getResultMessage() {
        return resultMessage;
    }

    public JButton getConfirmButton() {
        return confirmButton;
    }

    public JButton getCancelButton() {
        return cancelButton;
    }

    public static ConfirmActionDialog createLiveResetPasswordEmailDialog(
            Window owner,
            User user,
            AsyncConfirmHandler resetHandler,
            Consumer<String> onSuccess
    ) {
        String emailDisplay = (user != null && user.getEmail() != null && !user.getEmail().isBlank())
                ? user.getEmail()
                : "(chưa có email)";
        return new ConfirmActionDialog(
                owner,
                "Khởi tạo lại mật khẩu (gửi email)",
                "Khởi tạo mật khẩu ngẫu nhiên và gửi email?",
                "Hệ thống sẽ tạo mật khẩu tạm thời ngẫu nhiên, gửi trực tiếp tới email " + emailDisplay
                        + " và đăng xuất các phiên hiện tại của tài khoản. Nếu gửi email thất bại, mật khẩu cũ vẫn được giữ nguyên.",
                user,
                "Tạo & Gửi email",
                AppTheme.PRIMARY,
                resetHandler,
                onSuccess
        );
    }

    public static ConfirmActionDialog createLiveDeleteUserDialog(
            Window owner,
            User user,
            AsyncConfirmHandler deleteHandler,
            Consumer<String> onSuccess
    ) {
        return new ConfirmActionDialog(
                owner,
                "Xác nhận xóa người dùng",
                "Xóa tài khoản người dùng?",
                "Tài khoản sẽ được đánh dấu xóa mềm (deleted_at) và ẩn khỏi danh sách hiện hành. Dữ liệu thống kê và lịch sử liên quan vẫn được bảo toàn theo ràng buộc khóa ngoại (ON DELETE RESTRICT).",
                user,
                "Xác nhận xóa",
                AppTheme.DANGER,
                deleteHandler,
                onSuccess
        );
    }

    public static ConfirmActionDialog createLiveLockToggleDialog(
            Window owner,
            User user,
            AsyncConfirmHandler lockHandler,
            Consumer<String> onSuccess
    ) {
        boolean willLock = !user.isLocked();
        String title = willLock ? "Xác nhận khóa tài khoản" : "Xác nhận mở khóa tài khoản";
        String heading = willLock ? "Khóa tài khoản người dùng?" : "Mở khóa tài khoản người dùng?";
        String desc = willLock
                ? "Người dùng bị khóa sẽ bị đăng xuất khỏi phiên hiện tại và không thể đăng nhập mới cho đến khi được quản trị viên mở khóa."
                : "Tài khoản sẽ được khôi phục trạng thái Hoạt động trong PostgreSQL và có thể đăng nhập trở lại bình thường.";
        String actionText = willLock ? "Khóa tài khoản" : "Mở khóa tài khoản";
        Color accent = willLock ? AppTheme.WARNING : AppTheme.SUCCESS;

        return new ConfirmActionDialog(
                owner,
                title,
                heading,
                desc,
                user,
                actionText,
                accent,
                lockHandler,
                onSuccess
        );
    }

    public static boolean showDeleteUserConfirm(Window owner, User user) {
        ConfirmActionDialog dialog = new ConfirmActionDialog(
                owner,
                "Xác nhận xóa người dùng",
                "Xóa tài khoản người dùng?",
                "Tài khoản sẽ được đánh dấu xóa mềm (deleted_at) và ẩn khỏi danh sách hiện hành. Dữ liệu thống kê lịch sử vẫn được bảo toàn.",
                user,
                "Xác nhận xóa",
                AppTheme.DANGER
        );
        dialog.setVisible(true);
        return dialog.isConfirmed();
    }

    public static boolean showLockToggleConfirm(Window owner, User user) {
        boolean willLock = !user.isLocked();
        String title = willLock ? "Xác nhận khóa tài khoản" : "Xác nhận mở khóa tài khoản";
        String heading = willLock ? "Khóa tài khoản người dùng?" : "Mở khóa tài khoản người dùng?";
        String desc = willLock
                ? "Người dùng bị khóa sẽ không thể đăng nhập hoặc gửi tin nhắn mới cho đến khi được quản trị viên mở khóa."
                : "Tài khoản sẽ được khôi phục trạng thái Hoạt động và có thể đăng nhập trở lại bình thường.";
        String actionText = willLock ? "Khóa tài khoản" : "Mở khóa tài khoản";
        Color accent = willLock ? AppTheme.WARNING : AppTheme.SUCCESS;

        ConfirmActionDialog dialog = new ConfirmActionDialog(
                owner,
                title,
                heading,
                desc,
                user,
                actionText,
                accent
        );
        dialog.setVisible(true);
        return dialog.isConfirmed();
    }

    public static boolean showSpamReportLockConfirm(
            Window owner,
            User reportedUser,
            SpamReportRecord report
    ) {
        boolean willLock = !reportedUser.isLocked();
        String title = willLock
                ? "Xác nhận khóa tài khoản bị báo cáo spam"
                : "Xác nhận mở khóa tài khoản bị báo cáo";
        String heading = willLock
                ? "Khóa tài khoản @" + reportedUser.getUsername() + " từ báo cáo #" + report.getId() + "?"
                : "Mở khóa tài khoản @" + reportedUser.getUsername() + "?";
        String desc = willLock
                ? "Báo cáo #" + report.getId() + " (" + report.getReason() + "): Tài khoản @"
                + reportedUser.getUsername() + " sẽ bị chuyển sang trạng thái Đã khóa và báo cáo được đánh dấu Đã xử lý (chỉ áp dụng in-memory)."
                : "Tài khoản @" + reportedUser.getUsername()
                + " sẽ được khôi phục trạng thái Hoạt động trong bộ nhớ xem trước (mock-only).";
        String actionText = willLock ? "Khóa tài khoản" : "Mở khóa TK";
        Color accent = willLock ? AppTheme.DANGER : AppTheme.SUCCESS;

        ConfirmActionDialog dialog = new ConfirmActionDialog(
                owner,
                title,
                heading,
                desc,
                reportedUser,
                actionText,
                accent
        );
        dialog.setVisible(true);
        return dialog.isConfirmed();
    }

    public static ConfirmActionDialog createLiveSpamReportResolveDialog(
            Window owner,
            SpamReportRecord report,
            SpamResolveHandler resolveHandler,
            Consumer<String> onSuccess
    ) {
        boolean alreadyLocked = report.isReportedUserLocked();
        User summaryUser = new User(
                report.getReportedUserId(),
                report.getReportedUsername(),
                report.getReportedFullName(),
                "",
                null,
                "",
                "Báo cáo #" + report.getId() + " (" + report.getReason() + ")",
                report.getCreatedAt() != null ? report.getCreatedAt().toLocalDate() : null,
                false,
                alreadyLocked
        );

        String title;
        String heading;
        String desc;
        String initialActionText;
        Color initialAccent;
        JCheckBox lockBox = null;

        if (alreadyLocked) {
            title = "Xác nhận mở khóa tài khoản bị báo cáo";
            heading = "Mở khóa tài khoản @" + report.getReportedUsername() + " từ báo cáo #" + report.getId() + "?";
            desc = "Tài khoản @" + report.getReportedUsername()
                    + " sẽ được mở khóa qua thao tác quản lý tài khoản dùng chung và báo cáo #"
                    + report.getId() + " giữ trạng thái Đã xử lý (RESOLVED) trong PostgreSQL.";
            initialActionText = "Mở khóa tài khoản";
            initialAccent = AppTheme.SUCCESS;
        } else {
            title = "Xử lý báo cáo spam #" + report.getId();
            heading = "Xử lý báo cáo spam #" + report.getId() + " — @" + report.getReportedUsername();
            desc = "Báo cáo sẽ được lưu trạng thái Đã xử lý (RESOLVED) kèm quản trị viên và thời gian xử lý. "
                    + "Nếu chọn khóa tài khoản, cả hai thay đổi được thực hiện trong cùng một giao dịch PostgreSQL để đảm bảo nhất quán.";
            initialActionText = "Khóa TK & Đã xử lý";
            initialAccent = AppTheme.DANGER;

            lockBox = new JCheckBox(
                    "Đồng thời khóa tài khoản @" + report.getReportedUsername() + " (không thể đăng nhập mới)",
                    true
            );
            lockBox.setFont(AppTheme.FONT_BODY_BOLD);
            lockBox.setForeground(AppTheme.TEXT_PRIMARY);
            lockBox.setOpaque(false);
            lockBox.setAlignmentX(Component.LEFT_ALIGNMENT);
        }

        final JCheckBox finalLockBox = lockBox;
        ConfirmActionDialog dialog = new ConfirmActionDialog(
                owner,
                title,
                heading,
                desc,
                summaryUser,
                initialActionText,
                initialAccent,
                () -> resolveHandler.execute(finalLockBox != null && finalLockBox.isSelected()),
                onSuccess,
                finalLockBox
        );

        if (finalLockBox != null) {
            finalLockBox.addActionListener(e -> {
                boolean willLock = finalLockBox.isSelected();
                String nextText = willLock ? "Khóa TK & Đã xử lý" : "Đánh dấu Đã xử lý";
                Color nextAccent = willLock ? AppTheme.DANGER : AppTheme.PRIMARY;
                dialog.confirmButtonText = nextText;
                if (!dialog.requestInProgress && dialog.confirmButton != null) {
                    dialog.confirmButton.setText(nextText);
                    dialog.confirmButton.setBackground(nextAccent);
                }
            });
        }
        return dialog;
    }

    private JPanel createHeader(String headingText, Color accentColor) {
        JPanel header = new JPanel(new BorderLayout());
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

        JLabel titleLabel = new JLabel(headingText);
        titleLabel.setFont(AppTheme.FONT_SECTION_TITLE);
        titleLabel.setForeground(accentColor.equals(AppTheme.DANGER) ? AppTheme.DANGER : AppTheme.TEXT_PRIMARY);
        header.add(titleLabel, BorderLayout.CENTER);
        return header;
    }

    private JPanel createBody(String descriptionText, User user) {
        JPanel body = new JPanel();
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
        body.setBackground(AppTheme.SURFACE_CARD);
        body.setBorder(BorderFactory.createEmptyBorder(
                AppTheme.SPACING_MD + 2,
                AppTheme.CONTENT_PADDING,
                AppTheme.SPACING_MD + 2,
                AppTheme.CONTENT_PADDING
        ));

        JPanel userSummaryCard = new JPanel();
        userSummaryCard.setLayout(new BoxLayout(userSummaryCard, BoxLayout.Y_AXIS));
        userSummaryCard.setBackground(AppTheme.PAGE_BG);
        userSummaryCard.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(AppTheme.BORDER, 1, true),
                BorderFactory.createEmptyBorder(12, 16, 12, 16)
        ));
        userSummaryCard.setAlignmentX(Component.LEFT_ALIGNMENT);

        String identityHeading = liveServerMode && user.getId() > 0
                ? user.getFullName() + " (@" + user.getUsername() + ")  •  ID #" + user.getId()
                : user.getFullName() + " (@" + user.getUsername() + ")";
        JLabel nameLabel = new JLabel(identityHeading);
        nameLabel.setFont(AppTheme.FONT_BODY_BOLD);
        nameLabel.setForeground(AppTheme.TEXT_PRIMARY);
        nameLabel.setAlignmentX(Component.LEFT_ALIGNMENT);

        String emailOrContext = user.getEmail() != null ? user.getEmail() : "";
        String metaText = emailOrContext.startsWith("Báo cáo #")
                ? emailOrContext + "  •  TK: " + user.getAccountStatusLabel()
                : "Email: " + emailOrContext
                        + "  •  TK: " + user.getAccountStatusLabel()
                        + "  •  Phiên: " + user.getPresenceStatusLabel();
        JLabel metaLabel = new JLabel(metaText);
        metaLabel.setFont(AppTheme.FONT_CAPTION);
        metaLabel.setForeground(AppTheme.TEXT_SECONDARY);
        metaLabel.setAlignmentX(Component.LEFT_ALIGNMENT);

        userSummaryCard.add(nameLabel);
        userSummaryCard.add(Box.createVerticalStrut(4));
        userSummaryCard.add(metaLabel);

        JLabel descLabel = new JLabel("<html><div style='width:390px;'>" + descriptionText + "</div></html>");
        descLabel.setFont(AppTheme.FONT_BODY);
        descLabel.setForeground(AppTheme.TEXT_SECONDARY);
        descLabel.setAlignmentX(Component.LEFT_ALIGNMENT);

        statusLabel = new JLabel("");
        statusLabel.setFont(AppTheme.FONT_CAPTION_BOLD);
        statusLabel.setForeground(AppTheme.DANGER);
        statusLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        statusLabel.setVisible(false);

        body.add(userSummaryCard);
        body.add(Box.createVerticalStrut(AppTheme.SPACING_MD));
        body.add(descLabel);
        if (optionalCheckBox != null) {
            body.add(Box.createVerticalStrut(AppTheme.SPACING_SM + 4));
            body.add(optionalCheckBox);
        }
        body.add(Box.createVerticalStrut(AppTheme.SPACING_SM));
        body.add(statusLabel);
        return body;
    }

    private JPanel createFooter(String confirmButtonText, Color confirmAccentColor) {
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
                ? "Lưu trực tiếp vào PostgreSQL (ID #" + targetUserId + ")"
                : (liveServerMode ? "Lưu trực tiếp vào PostgreSQL" : "Chế độ xem trước (in-memory)");
        JLabel noteLabel = new JLabel(footerNote);
        noteLabel.setFont(AppTheme.FONT_CAPTION);
        noteLabel.setForeground(AppTheme.TEXT_SECONDARY);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, AppTheme.SPACING_SM, 0));
        buttons.setOpaque(false);

        cancelButton = AppTheme.createSecondaryButton("Hủy", 96);
        cancelButton.addActionListener(e -> {
            if (!requestInProgress) {
                confirmed = false;
                dispose();
            }
        });

        confirmButton = AppTheme.createAccentButton(confirmButtonText, 164, confirmAccentColor);
        confirmButton.addActionListener(e -> handleConfirmClick());

        buttons.add(cancelButton);
        buttons.add(confirmButton);

        footer.add(noteLabel, BorderLayout.WEST);
        footer.add(buttons, BorderLayout.EAST);
        return footer;
    }

    private void handleConfirmClick() {
        if (!liveServerMode) {
            confirmed = true;
            dispose();
            return;
        }
        if (requestInProgress) {
            return;
        }
        requestInProgress = true;
        cancelButton.setEnabled(false);
        confirmButton.setEnabled(false);
        if (optionalCheckBox != null) {
            optionalCheckBox.setEnabled(false);
        }
        confirmButton.setText("Đang xử lý...");
        showInlineStatus("Đang gửi yêu cầu đến máy chủ TCP...", AppTheme.TEXT_SECONDARY);

        new SwingWorker<String, Void>() {
            @Override
            protected String doInBackground() throws Exception {
                return asyncConfirmHandler.execute();
            }

            @Override
            protected void done() {
                requestInProgress = false;
                try {
                    String summary = get();
                    confirmed = true;
                    resultMessage = summary != null ? summary : "";
                    lastStatusMessage = resultMessage;
                    dispose();
                    if (onAsyncSuccess != null) {
                        onAsyncSuccess.accept(resultMessage);
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    restoreControlsAfterError("Yêu cầu bị gián đoạn trước khi hoàn tất.");
                } catch (ExecutionException ex) {
                    Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                    String msg = (cause.getMessage() == null || cause.getMessage().isBlank())
                            ? "Không thể thực hiện thao tác trên máy chủ."
                            : cause.getMessage();
                    restoreControlsAfterError(msg);
                }
            }
        }.execute();
    }

    private void restoreControlsAfterError(String message) {
        cancelButton.setEnabled(true);
        confirmButton.setEnabled(true);
        if (optionalCheckBox != null) {
            optionalCheckBox.setEnabled(true);
        }
        confirmButton.setText(confirmButtonText);
        showInlineStatus(message, AppTheme.DANGER);
    }

    private void showInlineStatus(String message, Color color) {
        lastStatusMessage = message != null ? message : "";
        if (statusLabel == null) {
            return;
        }
        if (lastStatusMessage.isBlank()) {
            statusLabel.setText("");
            statusLabel.setVisible(false);
        } else {
            statusLabel.setForeground(color);
            statusLabel.setText("<html><div style='width:390px;'>" + escapeHtml(lastStatusMessage) + "</div></html>");
            statusLabel.setVisible(true);
        }
        pack();
        setSize(new Dimension(580, Math.max(330, getPreferredSize().height)));
    }

    private static String escapeHtml(String text) {
        return text
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;");
    }
}
