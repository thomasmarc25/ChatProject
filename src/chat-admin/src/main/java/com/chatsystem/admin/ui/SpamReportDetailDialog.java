package com.chatsystem.admin.ui;

import com.chatsystem.admin.model.SpamReportRecord;
import com.chatsystem.admin.model.User;
import com.chatsystem.admin.theme.AppTheme;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import javax.swing.WindowConstants;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridLayout;
import java.awt.RenderingHints;
import java.awt.Window;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

/**
 * Modal dialog displaying full details of a selected spam report ({@code spam_reports}),
 * including reporter, reported user, report timestamp, reason, resolution metadata,
 * the synthetic direct-message snapshot ({@code message_snapshot}), and a direct button
 * to trigger lock-account confirmation targeting the reported user.
 */
public class SpamReportDetailDialog extends JDialog {

    private final boolean liveMode;
    private final SpamReportRecord report;

    public SpamReportDetailDialog(
            Window owner,
            SpamReportRecord report,
            User reportedUser,
            Runnable onTriggerLockConfirmation
    ) {
        this(owner, report, reportedUser, onTriggerLockConfirmation, false);
    }

    public SpamReportDetailDialog(
            Window owner,
            SpamReportRecord report,
            User reportedUser,
            Runnable onTriggerLockConfirmation,
            boolean liveMode
    ) {
        super(
                owner,
                "Chi tiết báo cáo spam #" + report.getId() + " — @" + report.getReportedUsername(),
                ModalityType.APPLICATION_MODAL
        );
        this.liveMode = liveMode;
        this.report = report;

        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(AppTheme.SURFACE_CARD);

        root.add(createHeader(report), BorderLayout.NORTH);
        root.add(createBody(report, reportedUser), BorderLayout.CENTER);
        root.add(createFooter(report, reportedUser, onTriggerLockConfirmation), BorderLayout.SOUTH);

        setContentPane(root);
        getRootPane().putClientProperty("spamDetail.reportId", report.getId());
        getRootPane().putClientProperty("spamDetail.reporterUsername", report.getReporterUsername());
        getRootPane().putClientProperty("spamDetail.reportedUsername", report.getReportedUsername());
        getRootPane().putClientProperty("spamDetail.createdAt", report.getFormattedCreatedAt());
        getRootPane().putClientProperty("spamDetail.reason", report.getReason());
        getRootPane().putClientProperty("spamDetail.snapshot", report.getMessageSnapshot());
        getRootPane().putClientProperty("spamDetail.liveMode", liveMode);

        setSize(new Dimension(680, 545));
        setMinimumSize(new Dimension(620, 480));
        setResizable(false);
        setLocationRelativeTo(owner);
        setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
    }

    public SpamReportRecord getReport() {
        return report;
    }

    private JPanel createHeader(SpamReportRecord report) {
        JPanel header = new JPanel(new BorderLayout(AppTheme.SPACING_MD, 0));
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

        JPanel textCol = new JPanel();
        textCol.setLayout(new BoxLayout(textCol, BoxLayout.Y_AXIS));
        textCol.setOpaque(false);

        JLabel titleLabel = new JLabel("Chi tiết báo cáo spam #" + report.getId());
        titleLabel.setFont(AppTheme.FONT_SECTION_TITLE);
        titleLabel.setForeground(AppTheme.TEXT_PRIMARY);
        titleLabel.setAlignmentX(Component.LEFT_ALIGNMENT);

        String dmMeta = report.getDirectMessageId() > 0
                ? "Mã tin nhắn gốc (direct_message_id): #" + report.getDirectMessageId()
                : "Mã tin nhắn gốc: Không đính kèm";
        JLabel subLabel = new JLabel(
                "Thời gian gửi báo cáo: " + report.getFormattedCreatedAt()
                        + "  •  " + dmMeta
        );
        subLabel.setFont(AppTheme.FONT_CAPTION);
        subLabel.setForeground(AppTheme.TEXT_SECONDARY);
        subLabel.setAlignmentX(Component.LEFT_ALIGNMENT);

        textCol.add(titleLabel);
        textCol.add(Box.createVerticalStrut(4));
        textCol.add(subLabel);

        boolean pending = report.isPending();
        JLabel statusBadge = new JLabel(report.getStatusDisplay());
        statusBadge.setFont(AppTheme.FONT_CAPTION_BOLD);
        statusBadge.setForeground(pending ? AppTheme.WARNING : AppTheme.SUCCESS);
        statusBadge.setOpaque(true);
        statusBadge.setBackground(pending ? AppTheme.WARNING_BG : AppTheme.SUCCESS_BG);
        statusBadge.setBorder(BorderFactory.createEmptyBorder(6, 12, 6, 12));

        JPanel badgeWrapper = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 4));
        badgeWrapper.setOpaque(false);
        badgeWrapper.add(statusBadge);

        header.add(textCol, BorderLayout.CENTER);
        header.add(badgeWrapper, BorderLayout.EAST);
        return header;
    }

    private JPanel createBody(SpamReportRecord report, User reportedUser) {
        JPanel body = new JPanel();
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
        body.setBackground(AppTheme.SURFACE_CARD);
        body.setBorder(BorderFactory.createEmptyBorder(
                AppTheme.SPACING_MD,
                AppTheme.CONTENT_PADDING,
                AppTheme.SPACING_MD,
                AppTheme.CONTENT_PADDING
        ));

        // 1. Reporter & Reported User Grid
        JPanel participantsGrid = new JPanel(new GridLayout(1, 2, AppTheme.SPACING_MD, 0));
        participantsGrid.setOpaque(false);
        participantsGrid.setAlignmentX(Component.LEFT_ALIGNMENT);
        participantsGrid.setMaximumSize(new Dimension(Integer.MAX_VALUE, 96));

        String reporterEmailPart = (report.getReporterEmail() != null && !report.getReporterEmail().isBlank())
                ? "Email: " + report.getReporterEmail()
                : "ID người báo cáo: #" + report.getReporterUserId();
        JPanel reporterCard = createParticipantBox(
                "NGƯỜI GỬI BÁO CÁO (REPORTER)",
                report.getReporterFullName() + " (@" + report.getReporterUsername() + ")",
                reporterEmailPart,
                AppTheme.PRIMARY,
                AppTheme.PRIMARY_SOFT_BG
        );

        boolean currentlyLocked = reportedUser != null ? reportedUser.isLocked() : report.isReportedUserLocked();
        String reportedEmail = (report.getReportedEmail() != null && !report.getReportedEmail().isBlank())
                ? report.getReportedEmail()
                : (reportedUser != null && reportedUser.getEmail() != null ? reportedUser.getEmail() : "");
        String reportedStatusText = (reportedEmail.isBlank() ? "" : reportedEmail + " • ")
                + (currentlyLocked ? "Đã khóa (LOCKED)" : "Hoạt động (ACTIVE)");
        JPanel reportedCard = createParticipantBox(
                "TÀI KHOẢN BỊ BÁO CÁO (REPORTED USER)",
                report.getReportedFullName() + " (@" + report.getReportedUsername() + ")",
                reportedStatusText,
                currentlyLocked ? AppTheme.DANGER : AppTheme.WARNING,
                currentlyLocked ? AppTheme.DANGER_BG : AppTheme.WARNING_BG
        );

        participantsGrid.add(reporterCard);
        participantsGrid.add(reportedCard);

        // 2. Reason & Resolution Card
        JPanel metaCard = new JPanel();
        metaCard.setLayout(new BoxLayout(metaCard, BoxLayout.Y_AXIS));
        metaCard.setBackground(AppTheme.PAGE_BG);
        metaCard.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(AppTheme.BORDER, 1, true),
                BorderFactory.createEmptyBorder(10, 14, 10, 14)
        ));
        metaCard.setAlignmentX(Component.LEFT_ALIGNMENT);
        metaCard.setMaximumSize(new Dimension(Integer.MAX_VALUE, 76));

        JLabel reasonLabel = new JLabel("Lý do báo cáo: " + report.getReason());
        reasonLabel.setFont(AppTheme.FONT_BODY_BOLD);
        reasonLabel.setForeground(AppTheme.TEXT_PRIMARY);
        reasonLabel.setAlignmentX(Component.LEFT_ALIGNMENT);

        String resolutionInfo = report.isPending()
                ? "Thông tin xử lý: Đang chờ quản trị viên xét duyệt (resolved_by = NULL)"
                : "Thông tin xử lý: Đã xử lý bởi @" + report.getResolvedByUsername()
                + " lúc " + report.getFormattedResolvedAt();
        JLabel resolutionLabel = new JLabel(resolutionInfo);
        resolutionLabel.setFont(AppTheme.FONT_CAPTION);
        resolutionLabel.setForeground(AppTheme.TEXT_SECONDARY);
        resolutionLabel.setAlignmentX(Component.LEFT_ALIGNMENT);

        metaCard.add(reasonLabel);
        metaCard.add(Box.createVerticalStrut(4));
        metaCard.add(resolutionLabel);

        // 3. Synthetic Message Snapshot Box
        JPanel snapshotSection = new JPanel(new BorderLayout(0, 6));
        snapshotSection.setOpaque(false);
        snapshotSection.setAlignmentX(Component.LEFT_ALIGNMENT);

        JPanel snapshotHeader = new JPanel(new BorderLayout());
        snapshotHeader.setOpaque(false);

        JLabel snapshotTitle = new JLabel(liveMode
                ? "Bản chụp nội dung tin nhắn vi phạm (spam_reports.message_snapshot)"
                : "Bản chụp nội dung tin nhắn vi phạm (Synthetic Message Snapshot)");
        snapshotTitle.setFont(AppTheme.FONT_BODY_BOLD);
        snapshotTitle.setForeground(AppTheme.TEXT_PRIMARY);

        String sentAtPart = (report.getMessageSentAt() != null)
                ? "  •  Gửi lúc: " + report.getFormattedMessageSentAt()
                : "";
        String msgPrefix = report.getDirectMessageId() > 0
                ? "Tin nhắn #" + report.getDirectMessageId()
                : "Báo cáo không đính kèm mã tin nhắn gốc";
        JLabel snapshotMeta = new JLabel(
                msgPrefix + sentAtPart
                        + "  •  Từ @" + report.getReportedUsername() + " đến @" + report.getReporterUsername()
        );
        snapshotMeta.setFont(AppTheme.FONT_CAPTION);
        snapshotMeta.setForeground(AppTheme.TEXT_SECONDARY);

        snapshotHeader.add(snapshotTitle, BorderLayout.NORTH);
        snapshotHeader.add(snapshotMeta, BorderLayout.SOUTH);

        String rawSnapshot = report.getMessageSnapshot();
        String snapshotDisplay = (rawSnapshot == null || rawSnapshot.isBlank())
                ? "(Không có bản chụp nội dung tin nhắn kèm theo)"
                : "\"" + rawSnapshot + "\"";
        JTextArea snapshotArea = new JTextArea(
                snapshotDisplay + "\n\n"
                        + "[Bản chụp lưu cố định trong cột spam_reports.message_snapshot — "
                        + "bảo toàn bằng chứng ngay cả khi người dùng ẩn tin nhắn cá nhân trong direct_message_hidden]"
        );
        snapshotArea.setFont(AppTheme.FONT_BODY);
        snapshotArea.setForeground(AppTheme.TEXT_PRIMARY);
        snapshotArea.setBackground(AppTheme.WARNING_SOFT_SURFACE);
        snapshotArea.setLineWrap(true);
        snapshotArea.setWrapStyleWord(true);
        snapshotArea.setEditable(false);
        snapshotArea.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(AppTheme.WARNING_SOFT_BORDER, 1, true),
                BorderFactory.createEmptyBorder(12, 14, 12, 14)
        ));

        snapshotSection.add(snapshotHeader, BorderLayout.NORTH);
        snapshotSection.add(snapshotArea, BorderLayout.CENTER);

        body.add(participantsGrid);
        body.add(Box.createVerticalStrut(AppTheme.SPACING_SM + 4));
        body.add(metaCard);
        body.add(Box.createVerticalStrut(AppTheme.SPACING_SM + 4));
        body.add(snapshotSection);
        return body;
    }

    private JPanel createParticipantBox(
            String roleHeading,
            String userLine,
            String subLine,
            Color accentColor,
            Color badgeBg
    ) {
        JPanel box = new JPanel();
        box.setLayout(new BoxLayout(box, BoxLayout.Y_AXIS));
        box.setBackground(AppTheme.PAGE_BG);
        box.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(AppTheme.BORDER, 1, true),
                BorderFactory.createEmptyBorder(10, 12, 10, 12)
        ));

        JLabel heading = new JLabel(roleHeading);
        heading.setFont(AppTheme.FONT_CAPTION_BOLD);
        heading.setForeground(accentColor);
        heading.setOpaque(true);
        heading.setBackground(badgeBg);
        heading.setBorder(BorderFactory.createEmptyBorder(2, 8, 2, 8));
        heading.setAlignmentX(Component.LEFT_ALIGNMENT);

        JLabel name = new JLabel(userLine);
        name.setFont(AppTheme.FONT_BODY_BOLD);
        name.setForeground(AppTheme.TEXT_PRIMARY);
        name.setAlignmentX(Component.LEFT_ALIGNMENT);

        JLabel sub = new JLabel(subLine);
        sub.setFont(AppTheme.FONT_CAPTION);
        sub.setForeground(AppTheme.TEXT_SECONDARY);
        sub.setAlignmentX(Component.LEFT_ALIGNMENT);

        box.add(heading);
        box.add(Box.createVerticalStrut(6));
        box.add(name);
        box.add(Box.createVerticalStrut(2));
        box.add(sub);
        return box;
    }

    private JPanel createFooter(
            SpamReportRecord report,
            User reportedUser,
            Runnable onTriggerLockConfirmation
    ) {
        JPanel footer = new JPanel(new BorderLayout());
        footer.setBackground(AppTheme.PAGE_BG);
        footer.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, AppTheme.BORDER),
                BorderFactory.createEmptyBorder(
                        AppTheme.SPACING_SM + 4,
                        AppTheme.CONTENT_PADDING,
                        AppTheme.SPACING_SM + 4,
                        AppTheme.CONTENT_PADDING
                )
        ));

        JLabel noteLabel = new JLabel(liveMode
                ? "Dữ liệu thực từ PostgreSQL (bảng spam_reports)."
                : "Mô phỏng trên bộ nhớ (mock-only).");
        noteLabel.setFont(AppTheme.FONT_CAPTION);
        noteLabel.setForeground(AppTheme.TEXT_SECONDARY);

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, AppTheme.SPACING_SM, 0));
        actions.setOpaque(false);

        JButton closeBtn = AppTheme.createSecondaryButton("Đóng", 96);
        closeBtn.addActionListener(e -> dispose());

        boolean currentlyLocked = reportedUser != null ? reportedUser.isLocked() : report.isReportedUserLocked();
        String lockActionText = currentlyLocked
                ? "Mở khóa TK @" + report.getReportedUsername()
                : "Khóa TK @" + report.getReportedUsername();
        Color accent = currentlyLocked ? AppTheme.SUCCESS : AppTheme.DANGER;

        JButton lockBtn = AppTheme.createAccentButton(lockActionText, 210, accent);
        lockBtn.addActionListener(e -> {
            dispose();
            if (onTriggerLockConfirmation != null) {
                onTriggerLockConfirmation.run();
            }
        });

        actions.add(closeBtn);
        actions.add(lockBtn);

        footer.add(noteLabel, BorderLayout.WEST);
        footer.add(actions, BorderLayout.EAST);
        return footer;
    }
}
