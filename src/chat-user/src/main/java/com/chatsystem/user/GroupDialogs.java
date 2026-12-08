package com.chatsystem.user;

import javax.swing.*;
import java.awt.*;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.function.Consumer;

final class GroupDialogs {
    private final ChatPanel chat;
    private final GroupChatClient groups;

    GroupDialogs(ChatPanel chat, GroupChatClient groups) {
        this.chat = chat;
        this.groups = groups;
    }

    JDialog create(String username) {
        JDialog dialog = dialog("Tạo nhóm chat");
        JPanel form = Ui.form();
        JTextField name = Ui.input("Tên nhóm");
        JTextField members = Ui.input("Ví dụ: tranthibich, lehoangnam");
        if (username != null) members.setText(username);
        JLabel feedback = new JLabel(" ");
        JButton save = new JButton("Tạo nhóm");
        record Draft(String name, List<String> members, UUID requestId) {}
        var last = new java.util.concurrent.atomic.AtomicReference<Draft>();
        save.addActionListener(event -> {
            String title = name.getText().strip();
            List<String> selected = usernames(members);
            Draft draft = last.updateAndGet(previous -> previous != null && previous.name().equals(title)
                    && previous.members().equals(selected) ? previous : new Draft(title, selected, UUID.randomUUID()));
            submit(save, feedback, () -> groups.create(draft.name(), draft.members(), draft.requestId()), id -> {
                dialog.dispose();
                chat.refreshGroups(id);
            });
        });
        Ui.field(form, 0, "Tên nhóm", name);
        Ui.field(form, 1, "Tên đăng nhập thành viên", members);
        Ui.field(form, 2, "", Ui.row(save, Ui.button("Đóng", dialog::dispose)));
        Ui.field(form, 3, "", feedback);
        finish(dialog, form);
        dialog.getRootPane().setDefaultButton(save);
        return dialog;
    }

    JDialog manage(long id) {
        JDialog dialog = dialog("Quản lý nhóm");
        JPanel form = Ui.form();
        JTextField name = Ui.input("Tên nhóm");
        JTextField add = Ui.input("Tên đăng nhập");
        JComboBox<GroupChatClient.Member> members = new JComboBox<>();
        JLabel feedback = new JLabel("Đang tải thành viên…");
        JLabel encryption = new JLabel(" ");
        JButton rename = new JButton("Lưu tên");
        JButton addMember = new JButton("Thêm thành viên");
        JButton promote = new JButton("Gán admin");
        JButton remove = new JButton("Xóa thành viên");
        JButton leave = new JButton("Rời nhóm");
        JButton encrypt = new JButton("Bật mã hóa");
        JButton reload = new JButton("Tải lại");
        List<JButton> actions = List.of(rename, addMember, promote, remove, leave, encrypt);
        actions.forEach(button -> button.setEnabled(false));

        Runnable refresh = () -> submit(reload, feedback, () -> groups.history(id), snapshot -> {
            if (!dialog.isDisplayable()) return;
            name.setText(snapshot.conversation().name());
            members.setModel(new DefaultComboBoxModel<>(snapshot.members().toArray(GroupChatClient.Member[]::new)));
            boolean admin = snapshot.members().stream().anyMatch(member ->
                    member.id() == groups.viewerId() && member.role().equals("ADMIN"));
            rename.setEnabled(true);
            addMember.setEnabled(true);
            leave.setEnabled(true);
            promote.setEnabled(admin);
            remove.setEnabled(admin);
            if (!admin) remove.setToolTipText(ChatPanel.NON_ADMIN_REMOVE_TOOLTIP);
            boolean encrypted = snapshot.conversation().encrypted();
            encrypt.setEnabled(admin);
            encrypt.setText(encrypted ? "Đổi khóa" : "Bật mã hóa");
            encrypt.setActionCommand(encrypted ? "ROTATE" : "ENABLE");
            encryption.setText(encrypted ? (snapshot.currentKeyAvailable() ? "Đã bật mã hóa đầu cuối"
                    : "Thiết bị này chưa có khóa hiện tại") : "Chưa bật mã hóa");
            feedback.setText(" ");
        });
        Runnable updated = () -> {
            chat.refreshGroups(0);
            refresh.run();
        };
        rename.addActionListener(event -> {
            String title = name.getText();
            submit(rename, feedback, () -> { groups.rename(id, title); return null; }, ignored -> updated.run());
        });
        addMember.addActionListener(event -> change(addMember, feedback, id, "ADD", usernames(add), updated));
        promote.addActionListener(event -> {
            var member = (GroupChatClient.Member) members.getSelectedItem();
            if (member != null) {
                submit(promote, feedback, () -> { groups.promote(id, member.username()); return null; },
                        ignored -> updated.run());
            }
        });
        remove.addActionListener(event -> {
            var member = (GroupChatClient.Member) members.getSelectedItem();
            if (member != null && confirm(dialog, "Xóa @" + member.username() + " khỏi nhóm?")) {
                change(remove, feedback, id, "REMOVE", List.of(member.username()), updated);
            }
        });
        leave.addActionListener(event -> {
            if (confirm(dialog, "Rời nhóm chat này?")) {
                change(leave, feedback, id, "LEAVE", List.of(), () -> {
                    dialog.dispose();
                    chat.refreshGroups(0);
                });
            }
        });
        encrypt.addActionListener(event -> change(encrypt, feedback, id, event.getActionCommand(), List.of(), updated));
        reload.addActionListener(event -> refresh.run());

        Ui.field(form, 0, "Tên nhóm", Ui.row(name, rename));
        Ui.field(form, 1, "Thành viên hiện tại", members);
        Ui.field(form, 2, "", Ui.row(promote, remove, leave));
        Ui.field(form, 3, "Tên đăng nhập", Ui.row(add, addMember));
        Ui.field(form, 4, "Mã hóa", Ui.row(encryption, encrypt));
        Ui.field(form, 5, "", Ui.row(reload, Ui.button("Đóng", dialog::dispose)));
        Ui.field(form, 6, "", feedback);
        finish(dialog, form);
        refresh.run();
        return dialog;
    }

    private void change(JButton button, JLabel feedback, long id, String action, List<String> users, Runnable success) {
        submit(button, feedback, () -> {
            groups.changeMembership(id, action, users);
            return null;
        }, ignored -> success.run());
    }

    private <T> void submit(JButton button, JLabel feedback, Callable<T> operation, Consumer<T> complete) {
        button.setEnabled(false);
        feedback.setForeground(Ui.MUTED);
        feedback.setText("Đang xử lý…");
        chat.runNetwork(operation, value -> {
            button.setEnabled(true);
            complete.accept(value);
        }, error -> {
            button.setEnabled(true);
            feedback.setForeground(Ui.DANGER);
            feedback.setText(error);
        });
    }

    private JDialog dialog(String title) {
        Window owner = SwingUtilities.getWindowAncestor(chat);
        return new JDialog(owner, title, Dialog.ModalityType.APPLICATION_MODAL);
    }

    private static void finish(JDialog dialog, JPanel form) {
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        dialog.setContentPane(form);
        dialog.pack();
        dialog.setMinimumSize(new Dimension(600, dialog.getHeight()));
        dialog.setLocationRelativeTo(dialog.getOwner());
    }

    private static boolean confirm(Component parent, String question) {
        return JOptionPane.showConfirmDialog(parent, question, "Xác nhận", JOptionPane.OK_CANCEL_OPTION)
                == JOptionPane.OK_OPTION;
    }

    private static List<String> usernames(JTextField input) {
        return Arrays.stream(input.getText().strip().split("[\\s,;]+")).filter(name -> !name.isBlank()).toList();
    }
}
