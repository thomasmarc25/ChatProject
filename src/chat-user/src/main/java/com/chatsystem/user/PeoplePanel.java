package com.chatsystem.user;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableModel;
import javax.swing.table.TableRowSorter;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;

final class PeoplePanel extends JPanel {
    final JTable table;
    final JTextField search = Ui.input("Tìm tên hoặc tên đăng nhập");
    final JComboBox<String> status = new JComboBox<>(new String[]{"Tất cả", "Trực tuyến", "Ngoại tuyến"});
    private final FriendshipService friendships;
    private final boolean databaseFriends;
    private final JLabel feedback = new JLabel(" ");
    private final JButton reload = Ui.button("Tải lại", this::refreshFriends);
    private final JButton unfriend = Ui.button("Hủy kết bạn", this::unfriendSelected);
    private final List<FriendshipDao.Friend> friendRows = new ArrayList<>();
    private boolean busy;
    private boolean friendsLoaded;

    PeoplePanel(String kind, Consumer<String> openChatForTarget, Consumer<String> createGroupWithTarget) {
        this(kind, openChatForTarget, createGroupWithTarget, null);
    }

    PeoplePanel(String kind, Consumer<String> openChatForTarget, Consumer<String> createGroupWithTarget,
                FriendshipService friendships) {
        super(new BorderLayout());
        this.friendships = friendships;
        databaseFriends = friendships != null && friendships.isConfigured();
        boolean friends = kind.equals("Bạn bè"), requests = kind.equals("Yêu cầu kết bạn");
        JPanel p = Ui.page(kind, friends ? "Giữ liên lạc với những người bạn của bạn"
                : requests ? "Những người đang muốn kết nối với bạn"
                : "Tìm và kết nối với mọi người trong ChatSystem");
        table = Ui.table(
            requests ? new String[]{"Tên đăng nhập", "Họ và tên", "Lời nhắn", "Ngày gửi"}
                     : new String[]{"Tên đăng nhập", "Họ và tên", "Trạng thái"},
            databaseFriends ? new Object[0][] : friends ? MockData.friends()
                    : requests ? MockData.requests() : MockData.people()
        );
        JPanel body = new JPanel(new BorderLayout(8, 8));
        JPanel toolbar = Ui.row(search);
        if (friends) toolbar.add(status);
        if (databaseFriends) {
            status.setEnabled(false);
            status.setToolTipText("Trạng thái trực tuyến chưa được kết nối.");
            toolbar.add(reload);
        }
        body.add(toolbar, BorderLayout.NORTH);
        body.add(new JScrollPane(table), BorderLayout.CENTER);
        JPanel actions = Ui.row();
        Runnable openSelectedChat = () -> openChatForTarget.accept(selectedUsername());
        Runnable openCreateGroup = () -> createGroupWithTarget.accept(selectedUsername());
        if (friends) {
            actions.add(Ui.button("Chat", openSelectedChat));
            actions.add(Ui.button("Tạo nhóm", openCreateGroup));
            actions.add(friendships == null ? Ui.button("Hủy kết bạn", () -> confirm("Hủy kết bạn")) : unfriend);
            actions.add(Ui.button("Chặn người dùng", () -> confirm("Chặn người dùng")));
        } else if (requests) {
            actions.add(Ui.button("Đồng ý", () -> confirm("Đồng ý kết bạn")));
            actions.add(Ui.button("Từ chối", () -> confirm("Từ chối kết bạn")));
        } else {
            actions.add(Ui.button("Kết bạn", () -> confirm("Gửi yêu cầu kết bạn")));
            actions.add(Ui.button("Chat", openSelectedChat));
            actions.add(Ui.button("Tạo nhóm", openCreateGroup));
        }
        if (friendships == null) {
            body.add(actions, BorderLayout.SOUTH);
        } else {
            JPanel footer = new JPanel(new BorderLayout());
            footer.add(actions, BorderLayout.NORTH);
            footer.add(feedback, BorderLayout.SOUTH);
            body.add(footer, BorderLayout.SOUTH);
            table.getSelectionModel().addListSelectionListener(e -> updateFriendActions());
            updateFriendActions();
            if (!databaseFriends) {
                showFeedback("Danh sách mẫu. Cấu hình PostgreSQL để hủy kết bạn.", Ui.MUTED);
            }
        }
        p.add(body);
        add(p);
        search.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) { filter(friends); }
            public void removeUpdate(DocumentEvent e) { filter(friends); }
            public void changedUpdate(DocumentEvent e) { filter(friends); }
        });
        status.addActionListener(e -> filter(friends));
    }

    void refreshFriends() {
        if (!databaseFriends || busy) return;
        runFriendTask("Đang tải danh sách bạn bè…", "Không thể tải danh sách bạn bè. Vui lòng thử lại.",
                friendships::listFriends, friends -> {
                    var rows = (DefaultTableModel) table.getModel();
                    rows.setRowCount(0);
                    friendRows.clear();
                    for (var friend : friends) {
                        friendRows.add(friend);
                        rows.addRow(new Object[]{"@" + friend.username(), friend.fullName(), "Chưa xác định"});
                    }
                    friendsLoaded = true;
                    showFeedback(friends.isEmpty() ? "Bạn chưa có bạn bè." : " ", Ui.MUTED);
                });
    }

    private void unfriendSelected() {
        int viewRow = table.getSelectedRow();
        if (!friendsLoaded || busy || viewRow < 0) return;
        int modelRow = table.convertRowIndexToModel(viewRow);
        var friend = friendRows.get(modelRow);
        String keepFriend = "Giữ kết bạn";
        String removeFriend = "Hủy kết bạn";
        int decision = JOptionPane.showOptionDialog(this,
                "Hủy kết bạn với " + friend.fullName() + " (@" + friend.username() + ")?",
                removeFriend, JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE,
                null, new String[]{keepFriend, removeFriend}, keepFriend);
        if (decision != 1) return;

        runFriendTask("Đang hủy kết bạn…", "Không thể xác nhận kết quả. Hãy tải lại danh sách.",
                () -> friendships.unfriend(friend.id()), removed -> {
                    friendRows.remove(modelRow);
                    ((DefaultTableModel) table.getModel()).removeRow(modelRow);
                    showFeedback(removed ? "Đã hủy kết bạn với @" + friend.username() + "."
                                    : "Quan hệ bạn bè với @" + friend.username() + " không còn.",
                            removed ? Ui.SUCCESS : Ui.MUTED);
                });
    }

    private <T> void runFriendTask(String progress, String failure, Callable<T> task, Consumer<T> completed) {
        busy = true;
        updateFriendActions();
        showFeedback(progress, Ui.MUTED);
        new SwingWorker<T, Void>() {
            @Override
            protected T doInBackground() throws Exception {
                return task.call();
            }

            @Override
            protected void done() {
                try {
                    completed.accept(get());
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    friendsLoaded = false;
                    showFeedback(failure, Ui.DANGER);
                } catch (ExecutionException error) {
                    friendsLoaded = false;
                    showFeedback(failure, Ui.DANGER);
                } finally {
                    busy = false;
                    updateFriendActions();
                }
            }
        }.execute();
    }

    private void updateFriendActions() {
        reload.setEnabled(!busy);
        unfriend.setEnabled(friendsLoaded && !busy && table.getSelectedRow() >= 0);
    }

    private void showFeedback(String message, Color color) {
        feedback.setForeground(color);
        feedback.setText(message);
    }

    /** Returns the selected row's normalized username via model index conversion (safe under filtering/sorting). */
    String selectedUsername() {
        int viewRow = table.getSelectedRow();
        if (viewRow < 0) return "";
        int modelRow = table.convertRowIndexToModel(viewRow);
        return table.getModel().getValueAt(modelRow, 0).toString().strip().replace("@", "");
    }

    private void filter(boolean friends) {
        @SuppressWarnings("unchecked")
        TableRowSorter<TableModel> sorter = (TableRowSorter<TableModel>) table.getRowSorter();
        String term = search.getText().strip().toLowerCase(Locale.ROOT), state = (String) status.getSelectedItem();
        sorter.setRowFilter(new RowFilter<>() {
            public boolean include(Entry<? extends TableModel, ? extends Integer> e) {
                return (e.getStringValue(0) + " " + e.getStringValue(1)).toLowerCase(Locale.ROOT).contains(term)
                        && (!friends || state.equals("Tất cả") || e.getStringValue(2).equals(state));
            }
        });
    }

    private void confirm(String action) {
        int viewRow = table.getSelectedRow();
        if (viewRow < 0) {
            JOptionPane.showMessageDialog(this, "Vui lòng chọn một người dùng.");
            return;
        }
        int modelRow = table.convertRowIndexToModel(viewRow);
        String name = table.getModel().getValueAt(modelRow, 1).toString();
        if (JOptionPane.showConfirmDialog(this, action + " với " + name + "?\nThao tác minh họa, không lưu thay đổi.", action, JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION) {
            Ui.demo(this);
        }
    }
}
