package com.chatsystem.admin.ui;

import com.chatsystem.admin.model.LoginRecord;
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
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.SwingConstants;
import javax.swing.SwingWorker;
import javax.swing.WindowConstants;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Window;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Modal dialog displaying the chronological login history for a selected user account.
 * Supports both static preview records and live PostgreSQL loading via {@link AsyncHistoryLoader}.
 */
public class UserLoginHistoryDialog extends JDialog {

    @FunctionalInterface
    public interface AsyncHistoryLoader {
        List<LoginRecord> load(long userId, String sortOrder) throws Exception;
    }

    private static final String[] SORT_OPTIONS = {
            "Mới nhất trước",
            "Cũ nhất trước"
    };

    private final User targetUser;
    private final boolean liveServerMode;
    private final AsyncHistoryLoader asyncLoader;
    private final List<LoginRecord> staticSourceRecords;
    private final LoginHistoryTableModel tableModel;
    private final JTable table;
    private final AtomicLong loadSequence = new AtomicLong(0);

    private JLabel badgeLabel;
    private JLabel noteLabel;
    private JComboBox<String> sortCombo;
    private JButton refreshButton;
    private volatile boolean liveLoadFinished = false;

    public UserLoginHistoryDialog(Window owner, User user, List<LoginRecord> loginRecords) {
        this(owner, user, loginRecords, null);
    }

    public UserLoginHistoryDialog(Window owner, User user, AsyncHistoryLoader asyncLoader) {
        this(owner, user, List.of(), asyncLoader);
    }

    private UserLoginHistoryDialog(
            Window owner,
            User user,
            List<LoginRecord> initialRecords,
            AsyncHistoryLoader asyncLoader
    ) {
        super(
                owner,
                "Lịch sử đăng nhập — " + user.getFullName() + " (@" + user.getUsername() + ")",
                ModalityType.APPLICATION_MODAL
        );
        this.targetUser = user;
        this.liveServerMode = asyncLoader != null;
        this.asyncLoader = asyncLoader;
        this.staticSourceRecords = initialRecords != null ? new ArrayList<>(initialRecords) : List.of();
        this.tableModel = new LoginHistoryTableModel(this.liveServerMode ? List.of() : this.staticSourceRecords);
        this.table = new JTable(tableModel);

        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(AppTheme.SURFACE_CARD);

        root.add(createHeader(user, tableModel.getRowCount()), BorderLayout.NORTH);
        root.add(createTableSection(), BorderLayout.CENTER);
        root.add(createFooter(tableModel.getRowCount()), BorderLayout.SOUTH);

        setContentPane(root);
        setSize(new Dimension(800, 500));
        setMinimumSize(new Dimension(700, 420));
        setLocationRelativeTo(owner);
        setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);

        if (this.liveServerMode) {
            reloadFromServer();
        } else {
            this.liveLoadFinished = true;
        }
    }

    public long getTargetUserId() {
        return targetUser.getId();
    }

    public boolean isLiveLoadFinished() {
        return liveLoadFinished;
    }

    public int getRecordCount() {
        return tableModel.getRowCount();
    }

    public LoginRecord getRecordAt(int rowIndex) {
        return tableModel.getRecordAt(rowIndex);
    }

    public JComboBox<String> getSortCombo() {
        return sortCombo;
    }

    public JButton getRefreshButton() {
        return refreshButton;
    }

    public void reloadFromServer() {
        String selected = sortCombo != null ? (String) sortCombo.getSelectedItem() : SORT_OPTIONS[0];
        String sortOrder = "Cũ nhất trước".equals(selected) ? "ASC" : "DESC";

        if (!liveServerMode) {
            List<LoginRecord> sorted = new ArrayList<>(staticSourceRecords);
            Comparator<LoginRecord> cmp = Comparator.comparing(LoginRecord::getLoginAt)
                    .thenComparingLong(LoginRecord::getId);
            if ("DESC".equals(sortOrder)) {
                cmp = cmp.reversed();
            }
            sorted.sort(cmp);
            tableModel.setRecords(sorted);
            updateCountsAndFooter(sorted.size(), "DESC".equals(sortOrder));
            liveLoadFinished = true;
            return;
        }

        final long reqId = loadSequence.incrementAndGet();
        liveLoadFinished = false;
        if (refreshButton != null) {
            refreshButton.setEnabled(false);
        }
        if (noteLabel != null) {
            noteLabel.setForeground(AppTheme.TEXT_SECONDARY);
            noteLabel.setText("Đang tải lịch sử đăng nhập của @" + targetUser.getUsername() + " từ PostgreSQL...");
        }

        new SwingWorker<List<LoginRecord>, Void>() {
            @Override
            protected List<LoginRecord> doInBackground() throws Exception {
                return asyncLoader.load(targetUser.getId(), sortOrder);
            }

            @Override
            protected void done() {
                if (reqId != loadSequence.get()) {
                    return;
                }
                if (refreshButton != null) {
                    refreshButton.setEnabled(true);
                }
                try {
                    List<LoginRecord> loaded = get();
                    List<LoginRecord> safe = loaded != null ? loaded : List.of();
                    tableModel.setRecords(safe);
                    updateCountsAndFooter(safe.size(), "DESC".equals(sortOrder));
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    showLoadError("Yêu cầu tải lịch sử đăng nhập bị gián đoạn.");
                } catch (ExecutionException ex) {
                    Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                    String msg = (cause.getMessage() == null || cause.getMessage().isBlank())
                            ? "Không thể tải lịch sử đăng nhập từ máy chủ TCP."
                            : cause.getMessage();
                    showLoadError(msg);
                } finally {
                    liveLoadFinished = true;
                }
            }
        }.execute();
    }

    private void updateCountsAndFooter(int count, boolean newestFirst) {
        if (badgeLabel != null) {
            badgeLabel.setText("Tổng số phiên: " + count);
        }
        if (noteLabel != null) {
            noteLabel.setForeground(AppTheme.TEXT_SECONDARY);
            if (count == 0) {
                noteLabel.setText(liveServerMode
                        ? "Người dùng này chưa có bản ghi đăng nhập nào trong PostgreSQL."
                        : "Người dùng này chưa có bản ghi đăng nhập nào trong dữ liệu mẫu.");
            } else {
                noteLabel.setText(newestFirst
                        ? "Hiển thị theo thứ tự thời gian đăng nhập mới nhất trước (Múi giờ Asia/Ho_Chi_Minh)."
                        : "Hiển thị theo thứ tự thời gian đăng nhập cũ nhất trước (Múi giờ Asia/Ho_Chi_Minh).");
            }
        }
    }

    private void showLoadError(String message) {
        if (noteLabel != null) {
            noteLabel.setForeground(AppTheme.DANGER);
            noteLabel.setText("Lỗi tải dữ liệu: " + message);
        }
    }

    private JPanel createHeader(User user, int count) {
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

        JLabel titleLabel = new JLabel("Lịch sử đăng nhập của người dùng");
        titleLabel.setFont(AppTheme.FONT_SECTION_TITLE);
        titleLabel.setForeground(AppTheme.TEXT_PRIMARY);
        titleLabel.setAlignmentX(Component.LEFT_ALIGNMENT);

        String idTag = liveServerMode && user.getId() > 0 ? "  •  ID #" + user.getId() : "";
        JLabel subLabel = new JLabel(
                user.getFullName() + " (@" + user.getUsername() + ")" + idTag
                        + "  •  " + user.getEmail()
                        + "  •  TK: " + user.getAccountStatusLabel()
        );
        subLabel.setFont(AppTheme.FONT_CAPTION);
        subLabel.setForeground(AppTheme.TEXT_SECONDARY);
        subLabel.setAlignmentX(Component.LEFT_ALIGNMENT);

        textCol.add(titleLabel);
        textCol.add(Box.createVerticalStrut(4));
        textCol.add(subLabel);

        sortCombo = new JComboBox<>(SORT_OPTIONS);
        sortCombo.setFont(AppTheme.FONT_CAPTION);
        sortCombo.setPreferredSize(new Dimension(132, 32));
        sortCombo.addActionListener(e -> reloadFromServer());

        refreshButton = AppTheme.createSecondaryButton("Làm mới", 84);
        refreshButton.setPreferredSize(new Dimension(84, 32));
        refreshButton.addActionListener(e -> reloadFromServer());

        badgeLabel = new JLabel("Tổng số phiên: " + count);
        badgeLabel.setFont(AppTheme.FONT_CAPTION_BOLD);
        badgeLabel.setForeground(AppTheme.PRIMARY);
        badgeLabel.setOpaque(true);
        badgeLabel.setBackground(AppTheme.PRIMARY_SOFT_BG);
        badgeLabel.setBorder(BorderFactory.createEmptyBorder(6, 12, 6, 12));

        JPanel badgeWrapper = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 4));
        badgeWrapper.setOpaque(false);
        badgeWrapper.add(sortCombo);
        badgeWrapper.add(refreshButton);
        badgeWrapper.add(badgeLabel);

        header.add(textCol, BorderLayout.CENTER);
        header.add(badgeWrapper, BorderLayout.EAST);
        return header;
    }

    private JPanel createTableSection() {
        JPanel body = new JPanel(new BorderLayout());
        body.setBackground(AppTheme.PAGE_BG);
        body.setBorder(BorderFactory.createEmptyBorder(
                AppTheme.SPACING_MD,
                AppTheme.CONTENT_PADDING,
                AppTheme.SPACING_MD,
                AppTheme.CONTENT_PADDING
        ));

        AppTheme.configureSharedTable(table);

        DefaultTableCellRenderer centerRenderer = new DefaultTableCellRenderer();
        centerRenderer.setHorizontalAlignment(SwingConstants.CENTER);

        table.getColumnModel().getColumn(0).setCellRenderer(centerRenderer);
        table.getColumnModel().getColumn(0).setMaxWidth(60);
        table.getColumnModel().getColumn(1).setCellRenderer(centerRenderer);
        table.getColumnModel().getColumn(2).setCellRenderer(centerRenderer);
        table.getColumnModel().getColumn(3).setCellRenderer(centerRenderer);
        table.getColumnModel().getColumn(4).setCellRenderer(centerRenderer);

        JScrollPane scrollPane = new JScrollPane(table);
        scrollPane.setBorder(BorderFactory.createLineBorder(AppTheme.BORDER, 1, true));
        scrollPane.getViewport().setBackground(AppTheme.SURFACE_CARD);

        body.add(scrollPane, BorderLayout.CENTER);
        return body;
    }

    private JPanel createFooter(int count) {
        JPanel footer = new JPanel(new BorderLayout());
        footer.setBackground(AppTheme.SURFACE_CARD);
        footer.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, AppTheme.BORDER),
                BorderFactory.createEmptyBorder(
                        AppTheme.SPACING_SM + 4,
                        AppTheme.CONTENT_PADDING,
                        AppTheme.SPACING_SM + 4,
                        AppTheme.CONTENT_PADDING
                )
        ));

        String info = liveServerMode
                ? "Đang tải lịch sử đăng nhập từ PostgreSQL..."
                : (count == 0
                        ? "Người dùng này chưa có bản ghi đăng nhập nào trong dữ liệu mẫu."
                        : "Hiển thị theo thứ tự thời gian đăng nhập mới nhất trước (Múi giờ Asia/Ho_Chi_Minh).");
        noteLabel = new JLabel(info);
        noteLabel.setFont(AppTheme.FONT_CAPTION);
        noteLabel.setForeground(AppTheme.TEXT_SECONDARY);

        JButton closeButton = AppTheme.createSecondaryButton("Đóng", 100);
        closeButton.addActionListener(e -> dispose());

        footer.add(noteLabel, BorderLayout.WEST);
        footer.add(closeButton, BorderLayout.EAST);
        return footer;
    }

    private static final class LoginHistoryTableModel extends AbstractTableModel {

        private static final String[] COLUMNS = {
                "STT",
                "Thời gian đăng nhập",
                "Thời gian đăng xuất",
                "Địa chỉ IP",
                "Trạng thái phiên"
        };

        private final List<LoginRecord> records;

        private LoginHistoryTableModel(List<LoginRecord> records) {
            this.records = new ArrayList<>(records != null ? records : List.of());
        }

        private void setRecords(List<LoginRecord> updated) {
            this.records.clear();
            if (updated != null) {
                this.records.addAll(updated);
            }
            fireTableDataChanged();
        }

        private LoginRecord getRecordAt(int rowIndex) {
            return records.get(rowIndex);
        }

        @Override
        public int getRowCount() {
            return records.size();
        }

        @Override
        public int getColumnCount() {
            return COLUMNS.length;
        }

        @Override
        public String getColumnName(int column) {
            return COLUMNS[column];
        }

        @Override
        public Object getValueAt(int rowIndex, int columnIndex) {
            LoginRecord r = records.get(rowIndex);
            return switch (columnIndex) {
                case 0 -> rowIndex + 1;
                case 1 -> r.getFormattedLoginAt();
                case 2 -> r.getFormattedLogoutAt();
                case 3 -> r.getIpAddress();
                case 4 -> r.getLogoutAt() == null ? "Phiên đang mở" : "Đã kết thúc";
                default -> "";
            };
        }
    }
}
