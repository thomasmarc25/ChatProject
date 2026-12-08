package com.chatsystem.admin.ui;

import com.chatsystem.admin.model.User;
import com.chatsystem.admin.model.UserFriendRecord;
import com.chatsystem.admin.theme.AppTheme;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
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
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Modal dialog displaying the accepted direct friends list for a selected user account.
 * Supports both static preview data and live PostgreSQL loading via {@link AsyncFriendsLoader}.
 */
public class UserFriendsDialog extends JDialog {

    @FunctionalInterface
    public interface AsyncFriendsLoader {
        List<UserFriendRecord> load(long userId) throws Exception;
    }

    private final User targetUser;
    private final boolean liveServerMode;
    private final AsyncFriendsLoader asyncLoader;
    private final FriendsTableModel tableModel;
    private final JTable table;
    private final AtomicLong loadSequence = new AtomicLong(0);

    private JLabel badgeLabel;
    private JLabel noteLabel;
    private JButton refreshButton;
    private volatile boolean liveLoadFinished = false;

    public UserFriendsDialog(Window owner, User user, List<UserFriendRecord> friends) {
        this(owner, user, friends, null);
    }

    public UserFriendsDialog(Window owner, User user, AsyncFriendsLoader asyncLoader) {
        this(owner, user, List.of(), asyncLoader);
    }

    private UserFriendsDialog(
            Window owner,
            User user,
            List<UserFriendRecord> initialFriends,
            AsyncFriendsLoader asyncLoader
    ) {
        super(
                owner,
                "Danh sách bạn bè — " + user.getFullName() + " (@" + user.getUsername() + ")",
                ModalityType.APPLICATION_MODAL
        );
        this.targetUser = user;
        this.liveServerMode = asyncLoader != null;
        this.asyncLoader = asyncLoader;
        this.tableModel = new FriendsTableModel(this.liveServerMode ? List.of() : initialFriends);
        this.table = new JTable(tableModel);

        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(AppTheme.SURFACE_CARD);

        root.add(createHeader(user, tableModel.getRowCount()), BorderLayout.NORTH);
        root.add(createTableSection(), BorderLayout.CENTER);
        root.add(createFooter(tableModel.getRowCount()), BorderLayout.SOUTH);

        setContentPane(root);
        setSize(new Dimension(880, 500));
        setMinimumSize(new Dimension(760, 420));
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

    public int getFriendCount() {
        return tableModel.getRowCount();
    }

    public UserFriendRecord getFriendAt(int rowIndex) {
        return tableModel.getFriendAt(rowIndex);
    }

    public JButton getRefreshButton() {
        return refreshButton;
    }

    public void reloadFromServer() {
        if (!liveServerMode) {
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
            noteLabel.setText("Đang tải danh sách bạn bè của @" + targetUser.getUsername() + " từ PostgreSQL...");
        }

        new SwingWorker<List<UserFriendRecord>, Void>() {
            @Override
            protected List<UserFriendRecord> doInBackground() throws Exception {
                return asyncLoader.load(targetUser.getId());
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
                    List<UserFriendRecord> loaded = get();
                    List<UserFriendRecord> safe = loaded != null ? loaded : List.of();
                    tableModel.setFriends(safe);
                    updateCountsAndFooter(safe.size());
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    showLoadError("Yêu cầu tải danh sách bạn bè bị gián đoạn.");
                } catch (ExecutionException ex) {
                    Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                    String msg = (cause.getMessage() == null || cause.getMessage().isBlank())
                            ? "Không thể tải danh sách bạn bè từ máy chủ TCP."
                            : cause.getMessage();
                    showLoadError(msg);
                } finally {
                    liveLoadFinished = true;
                }
            }
        }.execute();
    }

    private void updateCountsAndFooter(int count) {
        if (badgeLabel != null) {
            badgeLabel.setText("Bạn bè trực tiếp: " + count);
        }
        if (noteLabel != null) {
            noteLabel.setForeground(AppTheme.TEXT_SECONDARY);
            noteLabel.setText(count == 0
                    ? "Người dùng này hiện chưa có bạn bè trực tiếp nào trong PostgreSQL."
                    : "Chỉ hiển thị quan hệ đã chấp nhận (friendships); lời mời đang chờ, bị từ chối và TK đã xóa mềm không xuất hiện.");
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

        JLabel titleLabel = new JLabel("Danh sách bạn bè trực tiếp của người dùng");
        titleLabel.setFont(AppTheme.FONT_SECTION_TITLE);
        titleLabel.setForeground(AppTheme.TEXT_PRIMARY);
        titleLabel.setAlignmentX(Component.LEFT_ALIGNMENT);

        String idTag = liveServerMode && user.getId() > 0 ? "  •  ID #" + user.getId() : "";
        JLabel subLabel = new JLabel(
                user.getFullName() + " (@" + user.getUsername() + ")" + idTag
                        + "  •  Quan hệ kết bạn đã chấp nhận (friendships)"
        );
        subLabel.setFont(AppTheme.FONT_CAPTION);
        subLabel.setForeground(AppTheme.TEXT_SECONDARY);
        subLabel.setAlignmentX(Component.LEFT_ALIGNMENT);

        textCol.add(titleLabel);
        textCol.add(Box.createVerticalStrut(4));
        textCol.add(subLabel);

        refreshButton = AppTheme.createSecondaryButton("Làm mới", 84);
        refreshButton.setPreferredSize(new Dimension(84, 32));
        refreshButton.setVisible(liveServerMode);
        refreshButton.addActionListener(e -> reloadFromServer());

        badgeLabel = new JLabel("Bạn bè trực tiếp: " + count);
        badgeLabel.setFont(AppTheme.FONT_CAPTION_BOLD);
        badgeLabel.setForeground(AppTheme.SUCCESS);
        badgeLabel.setOpaque(true);
        badgeLabel.setBackground(AppTheme.SUCCESS_BG);
        badgeLabel.setBorder(BorderFactory.createEmptyBorder(6, 12, 6, 12));

        JPanel badgeWrapper = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 4));
        badgeWrapper.setOpaque(false);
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
        table.getColumnModel().getColumn(0).setMaxWidth(50);
        table.getColumnModel().getColumn(1).setPreferredWidth(115);
        table.getColumnModel().getColumn(2).setPreferredWidth(165);
        table.getColumnModel().getColumn(3).setPreferredWidth(205);
        table.getColumnModel().getColumn(4).setCellRenderer(centerRenderer);
        table.getColumnModel().getColumn(4).setPreferredWidth(95);
        table.getColumnModel().getColumn(5).setCellRenderer(centerRenderer);
        table.getColumnModel().getColumn(5).setPreferredWidth(100);
        table.getColumnModel().getColumn(6).setCellRenderer(centerRenderer);
        table.getColumnModel().getColumn(6).setPreferredWidth(125);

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
                ? "Đang tải danh sách bạn bè từ PostgreSQL..."
                : (count == 0
                        ? "Người dùng này hiện chưa có bạn bè trực tiếp nào."
                        : "Các lời mời đang chờ (PENDING) và tài khoản đã xóa mềm không được tính vào danh sách này.");
        noteLabel = new JLabel(info);
        noteLabel.setFont(AppTheme.FONT_CAPTION);
        noteLabel.setForeground(AppTheme.TEXT_SECONDARY);

        JButton closeButton = AppTheme.createSecondaryButton("Đóng", 100);
        closeButton.addActionListener(e -> dispose());

        footer.add(noteLabel, BorderLayout.WEST);
        footer.add(closeButton, BorderLayout.EAST);
        return footer;
    }

    private static final class FriendsTableModel extends AbstractTableModel {

        private static final String[] COLUMNS = {
                "STT",
                "Tên đăng nhập",
                "Họ và tên",
                "Email",
                "Ngày kết bạn",
                "TT Tài khoản",
                "Phiên trực tuyến"
        };

        private final List<UserFriendRecord> friends;

        private FriendsTableModel(List<UserFriendRecord> friends) {
            this.friends = new ArrayList<>(friends != null ? friends : List.of());
        }

        private void setFriends(List<UserFriendRecord> updated) {
            this.friends.clear();
            if (updated != null) {
                this.friends.addAll(updated);
            }
            fireTableDataChanged();
        }

        private UserFriendRecord getFriendAt(int rowIndex) {
            return friends.get(rowIndex);
        }

        @Override
        public int getRowCount() {
            return friends.size();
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
            UserFriendRecord f = friends.get(rowIndex);
            return switch (columnIndex) {
                case 0 -> rowIndex + 1;
                case 1 -> f.getFriendUsername();
                case 2 -> f.getFriendFullName();
                case 3 -> f.getFriendEmail();
                case 4 -> f.getFormattedFriendshipDate();
                case 5 -> f.getAccountStatusLabel();
                case 6 -> f.getPresenceStatusLabel();
                default -> "";
            };
        }
    }
}
