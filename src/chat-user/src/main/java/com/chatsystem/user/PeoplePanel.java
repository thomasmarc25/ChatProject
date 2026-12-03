package com.chatsystem.user;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableRowSorter;
import java.awt.BorderLayout;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;

final class PeoplePanel extends JPanel {
    final JTable table;
    final JTextField search = Ui.input("Tìm tên hoặc tên đăng nhập");
    final JComboBox<String> status = new JComboBox<>(new String[]{"Tất cả", "Trực tuyến", "Ngoại tuyến"});

    private final DirectMessageTcpClient client;
    private final boolean friends;
    private final JLabel feedback = new JLabel(" ");
    private final JButton reload = Ui.button("Tải lại", this::refreshFriends);
    private final JPanel actions = Ui.row();
    private final Timer searchDelay;
    private final Timer presenceRefresh;
    private boolean busy;
    private boolean loaded;
    private boolean refreshPending;

    PeoplePanel(String kind, Consumer<String> openChat, Consumer<String> createGroup) {
        this(kind, openChat, createGroup, null);
    }

    PeoplePanel(String kind, Consumer<String> openChat, Consumer<String> createGroup, DirectMessageTcpClient client) {
        super(new BorderLayout());
        this.client = client;
        friends = kind.equals("Bạn bè");
        boolean previewRequests = kind.equals("Yêu cầu kết bạn");
        JPanel page = Ui.page(kind, friends ? "Giữ liên lạc với bạn bè" : "Tìm tên hoặc tên đăng nhập");
        table = Ui.table(previewRequests ? new String[]{"Tên đăng nhập", "Họ và tên", "Lời nhắn", "Ngày gửi"}
                        : new String[]{"Tên đăng nhập", "Họ và tên", "Trạng thái"},
                client != null ? new Object[0][] : friends ? MockData.friends()
                        : previewRequests ? MockData.requests() : MockData.people());

        JPanel body = new JPanel(new BorderLayout(8, 8));
        JPanel toolbar = Ui.row(search);
        if (friends) toolbar.add(status);
        if (client != null) toolbar.add(reload);
        body.add(toolbar, BorderLayout.NORTH);
        body.add(new JScrollPane(table), BorderLayout.CENTER);

        if (previewRequests) {
            actions.add(Ui.button("Đồng ý", () -> Ui.demo(this)));
            actions.add(Ui.button("Từ chối", () -> Ui.demo(this)));
        } else {
            actions.add(Ui.button("Chat", () -> openChat.accept(selectedUsername())));
            actions.add(Ui.button("Tạo nhóm", () -> createGroup.accept(selectedUsername())));
            if (friends) {
                actions.add(Ui.button("Hủy kết bạn", () -> change("UNFRIEND", "Hủy kết bạn")));
            } else {
                actions.add(Ui.button("Kết bạn", () -> change("SEND_FRIEND_REQUEST", "Gửi lời mời kết bạn")));
            }
            actions.add(Ui.button("Chặn người dùng", () -> change("BLOCK_USER", "Chặn người dùng")));
        }
        JPanel footer = new JPanel(new BorderLayout());
        footer.add(actions, BorderLayout.NORTH);
        footer.add(feedback, BorderLayout.SOUTH);
        body.add(footer, BorderLayout.SOUTH);
        page.add(body);
        add(page);

        searchDelay = new Timer(250, event -> refreshFriends());
        searchDelay.setRepeats(false);
        presenceRefresh = new Timer(4_000, event -> {
            if (isShowing() && !busy && loaded) loadRows(true);
        });
        addHierarchyListener(event -> {
            if ((event.getChangeFlags() & java.awt.event.HierarchyEvent.SHOWING_CHANGED) != 0
                    && client != null && friends) {
                if (isShowing()) presenceRefresh.start();
                else presenceRefresh.stop();
            }
        });
        search.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent event) { filter(); }
            public void removeUpdate(DocumentEvent event) { filter(); }
            public void changedUpdate(DocumentEvent event) { filter(); }
        });
        status.addActionListener(event -> filterLocal());
        table.getSelectionModel().addListSelectionListener(event -> updateActions());
        updateActions();
    }

    void refreshFriends() {
        if (client == null) return;
        if (busy) {
            refreshPending = true;
            return;
        }
        loadRows(false);
    }

    private void loadRows(boolean silent) {
        String username = selectedUsername();
        String query = search.getText();
        runTask(silent ? null : "Đang tải…",
                () -> client.request(friends ? "LIST_FRIENDS" : "SEARCH_PEOPLE", Map.of("query", query)),
                response -> {
                    if (!friends && !query.equals(search.getText())) return;
                    var model = (DefaultTableModel) table.getModel();
                    model.setRowCount(0);
                    for (var person : response.path("people")) {
                        model.addRow(new Object[]{"@" + person.path("username").asText(),
                                person.path("fullName").asText(),
                                person.path("online").asBoolean() ? "Trực tuyến" : "Ngoại tuyến"});
                    }
                    loaded = true;
                    filterLocal();
                    for (int row = 0; row < table.getRowCount(); row++) {
                        if (table.getValueAt(row, 0).equals("@" + username)) {
                            table.setRowSelectionInterval(row, row);
                            break;
                        }
                    }
                    if (!silent) setFeedback(model.getRowCount() == 0 ? "Không có kết quả." : " ", false);
                });
    }

    private void change(String type, String label) {
        String username = selectedUsername();
        if (username.isEmpty()) return;
        if (client == null) {
            Ui.demo(this);
            return;
        }
        if (busy || !loaded || JOptionPane.showConfirmDialog(this, label + " với @" + username + "?",
                label, JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) return;

        runTask("Đang lưu…", () -> client.request(type, Map.of("peerUsername", username)), response -> {
            if (!type.equals("SEND_FRIEND_REQUEST")) {
                var model = (DefaultTableModel) table.getModel();
                for (int row = 0; row < model.getRowCount(); row++) {
                    if (model.getValueAt(row, 0).equals("@" + username)) {
                        model.removeRow(row);
                        break;
                    }
                }
            }
            setFeedback(switch (type) {
                case "UNFRIEND" -> response.path("changed").asBoolean() ? "Đã hủy kết bạn." : "Quan hệ bạn bè không còn.";
                case "BLOCK_USER" -> "Đã chặn @" + username + ".";
                default -> "Đã gửi lời mời kết bạn.";
            }, false);
        });
    }

    private <T> void runTask(String progress, Callable<T> task, Consumer<T> done) {
        busy = true;
        updateActions();
        if (progress != null) setFeedback(progress, false);
        new SwingWorker<T, Void>() {
            @Override protected T doInBackground() throws Exception { return task.call(); }
            @Override protected void done() {
                try {
                    done.accept(get());
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    setFeedback("Thao tác bị gián đoạn. Bấm Tải lại để thử lại.", true);
                } catch (ExecutionException ex) {
                    setFeedback(ex.getCause().getMessage(), true);
                } finally {
                    busy = false;
                    updateActions();
                    if (refreshPending) {
                        refreshPending = false;
                        refreshFriends();
                    }
                }
            }
        }.execute();
    }

    private void setFeedback(String message, boolean error) {
        feedback.setForeground(error ? Ui.DANGER : Ui.MUTED);
        feedback.setText(message);
    }

    private void updateActions() {
        reload.setEnabled(!busy);
        for (var component : actions.getComponents()) {
            component.setEnabled((client == null || (!busy && loaded)) && table.getSelectedRow() >= 0);
        }
    }

    String selectedUsername() {
        int row = table.getSelectedRow();
        return row < 0 ? "" : table.getValueAt(row, 0).toString().strip().replaceFirst("^@", "");
    }

    private void filter() {
        if (client != null && !friends) {
            loaded = false;
            updateActions();
            searchDelay.restart();
        } else {
            filterLocal();
        }
    }

    private void filterLocal() {
        @SuppressWarnings("unchecked")
        var sorter = (TableRowSorter<DefaultTableModel>) table.getRowSorter();
        String term = client != null && !friends ? "" : search.getText().strip().replaceFirst("^@", "").toLowerCase(Locale.ROOT);
        String state = (String) status.getSelectedItem();
        sorter.setRowFilter(new RowFilter<>() {
            @Override public boolean include(Entry<? extends DefaultTableModel, ? extends Integer> row) {
                return (row.getStringValue(0) + " " + row.getStringValue(1)).toLowerCase(Locale.ROOT).contains(term)
                        && (!friends || state.equals("Tất cả") || state.equals(row.getStringValue(2)));
            }
        });
    }
}
