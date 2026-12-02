package com.chatsystem.user;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableRowSorter;
import java.awt.BorderLayout;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import java.util.regex.Pattern;

final class FriendRequestsPanel extends JPanel {
    private static final DateTimeFormatter DISPLAY_TIME = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")
            .withZone(ZoneId.of("Asia/Ho_Chi_Minh"));

    private final FriendRequestService service;
    private final JTable table = Ui.table(new String[]{"Tên đăng nhập", "Họ và tên", "Ngày gửi"}, new Object[0][]);
    private final DefaultTableModel rows = (DefaultTableModel) table.getModel();
    private final JTextField search = Ui.input("Tìm tên hoặc tên đăng nhập");
    private final JLabel feedback = new JLabel(" ");
    private final JButton reload = Ui.button("Tải lại", () -> refresh());
    private final JButton accept = Ui.primaryButton("Đồng ý", () -> respond(FriendRequestService.Decision.ACCEPTED));
    private final JButton reject = Ui.button("Từ chối", () -> respond(FriendRequestService.Decision.REJECTED));
    private List<ReceivedFriendRequest> pending = List.of();
    private boolean busy;

    FriendRequestsPanel(FriendRequestService service, String recipientUsername) {
        super(new BorderLayout());
        this.service = service;

        JPanel page = Ui.page("Yêu cầu kết bạn", "Lời mời đang chờ gửi đến @" + recipientUsername);
        JPanel body = new JPanel(new BorderLayout(8, 8));
        body.add(Ui.row(search, reload), BorderLayout.NORTH);
        body.add(new JScrollPane(table), BorderLayout.CENTER);
        body.add(Ui.row(accept, reject, feedback), BorderLayout.SOUTH);
        page.add(body);
        add(page);

        feedback.setForeground(Ui.MUTED);
        table.getSelectionModel().addListSelectionListener(event -> updateButtons());
        search.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent event) { updateSearch(); }
            public void removeUpdate(DocumentEvent event) { updateSearch(); }
            public void changedUpdate(DocumentEvent event) { updateSearch(); }
        });
        updateButtons();
    }

    void refresh() {
        loadPending("");
    }

    private void loadPending(String notice) {
        if (busy) return;
        if (!service.isConfigured()) {
            showFeedback("Cần cấu hình CHATSYSTEM_DB_URL để xem lời mời.", true);
            return;
        }
        runTask("Đang tải lời mời…", "Không thể tải lời mời. Kiểm tra PostgreSQL rồi bấm Tải lại.",
                service::listPending, requests -> {
                    replaceRows(requests);
                    String count = requests.isEmpty()
                            ? "Không có lời mời đang chờ."
                            : requests.size() + " lời mời đang chờ.";
                    showFeedback(notice.isEmpty() ? count : notice + " " + count, false);
                });
    }

    private void respond(FriendRequestService.Decision decision) {
        int selected = table.getSelectedRow();
        if (busy || selected < 0) return;
        ReceivedFriendRequest request = pending.get(table.convertRowIndexToModel(selected));
        boolean accepting = decision == FriendRequestService.Decision.ACCEPTED;
        String action = accepting ? "Đồng ý" : "Từ chối";
        int answer = JOptionPane.showConfirmDialog(this,
                action + " lời mời kết bạn từ " + request.senderName() + "?",
                action + " lời mời", JOptionPane.OK_CANCEL_OPTION, JOptionPane.QUESTION_MESSAGE);
        if (answer != JOptionPane.OK_OPTION) return;

        runTask("Đang lưu phản hồi…", "Không xác nhận được kết quả. Bấm Tải lại để kiểm tra.",
                () -> service.respond(request.id(), decision), saved -> {
                    replaceRows(pending.stream().filter(row -> row.id() != request.id()).toList());
                    loadPending(saved
                            ? (accepting ? "Đã đồng ý lời mời." : "Đã từ chối lời mời.")
                            : "Lời mời không còn khả dụng.");
                });
    }

    private void replaceRows(List<ReceivedFriendRequest> requests) {
        table.clearSelection();
        pending = requests;
        rows.setRowCount(0);
        for (ReceivedFriendRequest request : pending) {
            rows.addRow(new Object[]{"@" + request.senderUsername(), request.senderName(),
                    DISPLAY_TIME.format(request.sentAt())});
        }
        updateButtons();
    }

    private void updateSearch() {
        @SuppressWarnings("unchecked")
        var sorter = (TableRowSorter<DefaultTableModel>) table.getRowSorter();
        String keyword = search.getText().strip();
        sorter.setRowFilter(keyword.isEmpty() ? null
                : RowFilter.regexFilter("(?iu)" + Pattern.quote(keyword), 0, 1));
        updateButtons();
    }

    private <T> void runTask(String progress, String errorText, Callable<T> task, Consumer<T> completed) {
        busy = true;
        updateButtons();
        showFeedback(progress, false);
        new SwingWorker<T, Void>() {
            @Override
            protected T doInBackground() throws Exception {
                return task.call();
            }

            @Override
            protected void done() {
                busy = false;
                updateButtons();
                try {
                    completed.accept(get());
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    showFeedback(errorText, true);
                } catch (ExecutionException error) {
                    showFeedback(errorText, true);
                }
            }
        }.execute();
    }

    private void updateButtons() {
        reload.setEnabled(!busy);
        boolean canRespond = !busy && table.getSelectedRow() >= 0;
        accept.setEnabled(canRespond);
        reject.setEnabled(canRespond);
    }

    private void showFeedback(String message, boolean error) {
        feedback.setForeground(error ? Ui.DANGER : Ui.MUTED);
        feedback.setText(message);
    }
}
