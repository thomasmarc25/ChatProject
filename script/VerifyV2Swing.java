package com.chatsystem.user;

import javax.swing.*;
import java.awt.Component;
import java.awt.Container;
import java.awt.Window;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

public final class VerifyV2Swing {
    private static final String A = "nguyenvanan";
    private static final String B = "tranthibich";
    private static final String C = "lehoangnam";
    private static final String D = "ngothuyduong";
    private static final String PASSWORD = "UserDemo#2026";
    private static final String MARK = "swing-v2-" + UUID.randomUUID();

    public static void main(String[] args) throws Exception {
        try {
            int port = Integer.parseInt(args[0]);
            edt(() -> { Ui.setup(); return null; });
            if (args.length == 1) verify(port);
            else if (args[1].equals("--clear-history")) {
                var endpoint = new DirectMessageTcpClient("127.0.0.1", port);
                checkClearHistory(login(endpoint, A), login(endpoint, B));
            }
            else followUp(port, Long.parseLong(args[1]));
            System.exit(0);
        } catch (Throwable ex) {
            ex.printStackTrace();
            System.exit(1);
        }
    }

    private static void verify(int port) throws Exception {
        var endpoint = new DirectMessageTcpClient("127.0.0.1", port);
        UserApp a = login(endpoint, A);
        open(a, B);
        send(a, MARK + " offline");
        send(a, MARK + " offline");
        UserApp b = login(endpoint, B);
        open(b, A);
        await("recipient received two offline messages", () -> edt(() -> b.chat.messages.currentMessages().stream()
                .filter(row -> row.text().equals(MARK + " offline")).count() == 2));

        SwingUtilities.invokeAndWait(() -> {
            a.chat.showSearch(true);
            a.chat.scope.setSelectedIndex(0);
            a.chat.search.setText(MARK + " offline");
            a.chat.search.postActionEvent();
        });
        await("two local search results", () -> edt(() -> a.chat.messages.visibleCount() == 2));
        var duplicates = a.tcpClient.fetchDirectMessages(B).stream()
                .filter(row -> row.content().equals(MARK + " offline")).toList();
        var newest = duplicates.getLast();
        edt(() -> { button(a.chat.messages, "Đi tới tin nhắn").doClick(); return null; });
        await("jump highlights newest exact ID after reloading", () -> edt(() ->
                ("db-" + newest.id()).equals(a.chat.messages.highlightedMessageId())
                        && a.chat.messages.currentMessages().stream().anyMatch(row -> row.id().equals("db-" + newest.id()))));

        try (var peer = endpoint.login(D, PASSWORD.toCharArray()).client()) {
            long invitation = peer.request("LIST_FRIEND_REQUESTS", Map.of()).path("requests").findValues("id").getFirst().asLong();
            peer.request("RESPOND_FRIEND_REQUEST", Map.of("requestId", invitation, "decision", "ACCEPTED"));
            peer.sendDirectMessage(A, MARK + " unseen peer", UUID.randomUUID());
        }
        SwingUtilities.invokeAndWait(() -> {
            a.chat.showSearch(true);
            a.chat.scope.setSelectedIndex(1);
            a.chat.search.setText(MARK + " unseen peer");
            a.chat.search.postActionEvent();
        });
        await("global search finds a peer unopened in this session", () -> edt(() -> a.chat.messages.visibleCount() == 1));
        edt(() -> { button(a.chat.messages, "Đi tới tin nhắn").doClick(); return null; });
        await("global jump remains highlighted after TCP reload", () -> edt(() ->
                a.chat.current.username().equals(D) && a.chat.messages.highlightedMessageId() != null
                        && a.chat.messages.currentMessages().stream().anyMatch(row -> row.text().contains("unseen peer"))));
        open(a, B);
        edt(() -> {
            a.chat.messages.toggleSelection("db-" + newest.id());
            a.chat.messages.toggleSelection("db-" + duplicates.getFirst().id());
            return null;
        });
        confirmClick(a.chat.hideSelectedBtn);
        await("two selected messages hidden in Swing", () -> edt(() -> a.chat.messages.currentMessages().stream()
                .noneMatch(row -> row.text().equals(MARK + " offline"))));

        var firstRequest = a.tcpClient.request("LIST_FRIEND_REQUESTS", Map.of()).path("requests").get(0);
        String incoming = firstRequest.path("username").asText();
        String incomingName = firstRequest.path("fullName").asText();
        edt(() -> { a.showPage("Yêu cầu kết bạn"); return null; });
        await("incoming table loaded", () -> edt(() -> tableShown(a).getRowCount() > 0));
        edt(() -> {
            findShown(a, JTextField.class).setText(incomingName);
            require(tableShown(a).getRowCount() == 1, "name filter isolates incoming request");
            tableShown(a).setRowSelectionInterval(0, 0);
            return null;
        });
        confirmClick(edt(() -> buttonShown(a, "Đồng ý")));
        await("accepted request removed", () -> edt(() -> tableShown(a).getRowCount() == 0));
        try (var peer = endpoint.login(incoming, PASSWORD.toCharArray()).client()) {
            assertFriend(peer, A, true);
            edt(() -> {
                a.showPage("Bạn bè");
                a.friends.search.setText(incoming);
                return null;
            });
            await("accepted friendship shown", () -> edt(() -> a.friends.table.getRowCount() == 1));
            edt(() -> { a.friends.table.getRowSorter().toggleSortOrder(0); a.friends.table.setRowSelectionInterval(0, 0); return null; });
            confirmClick(edt(() -> buttonShown(a, "Hủy kết bạn")));
            await("unfriend row removed", () -> edt(() -> a.friends.table.getRowCount() == 0));
            assertFriend(peer, A, false);
        }
        try (var peer = endpoint.login("caothevinh", PASSWORD.toCharArray()).client()) {
            peer.request("SEND_FRIEND_REQUEST", Map.of("peerUsername", A));
            edt(() -> { a.showPage("Yêu cầu kết bạn"); findShown(a, JTextField.class).setText("caothevinh"); return null; });
            await("decline row shown", () -> edt(() -> tableShown(a).getRowCount() == 1));
            edt(() -> { tableShown(a).setRowSelectionInterval(0, 0); return null; });
            confirmClick(edt(() -> buttonShown(a, "Từ chối")));
            await("declined request removed", () -> edt(() -> tableShown(a).getRowCount() == 0));
            assertFriend(peer, A, false);
        }
        edt(() -> { a.dispose(); return null; });
        UserApp reopened = login(endpoint, A);
        assertFriend(reopened.tcpClient, incoming, false);
        open(reopened, B);
        require(edt(() -> reopened.chat.messages.currentMessages().stream().noneMatch(row -> row.text().equals(MARK + " offline"))),
                "hidden after login");
        require(edt(() -> b.chat.messages.currentMessages().stream().anyMatch(row -> row.text().equals(MARK + " offline"))),
                "the other client still sees the message");
        System.out.println("PASS Swing: login, offline, same-text IDs, global jump, multi-hide, W08 accept/decline, W09 reopen");

        edt(() -> {
            reopened.showPage("Bạn bè");
            reopened.friends.search.setText(B);
            reopened.friends.status.setSelectedItem("Trực tuyến");
            return null;
        });
        await("online friend filter includes B", () -> edt(() -> reopened.friends.table.getRowCount() == 1));
        edt(() -> { reopened.friends.table.setRowSelectionInterval(0, 0); return null; });
        SwingUtilities.invokeLater(() -> buttonShown(reopened, "Tạo nhóm").doClick());
        JDialog create = dialog("Tạo nhóm chat");
        edt(() -> {
            var fields = findAll(create, JTextField.class);
            require(fields.get(1).getText().equals(B), "group creation prefilled with selected online friend");
            fields.get(0).setText(MARK);
            button(create, "Tạo nhóm").doClick();
            return null;
        });
        await("created group visible and selected", () -> edt(() -> reopened.chat.isShowing()
                && reopened.chat.group && reopened.chat.current.name().equals(MARK)));
        long groupId = edt(() -> GroupChatClient.groupId(reopened.chat.current));
        await("B has group", () -> edt(() -> b.chat.conversationList.conversations().stream()
                .anyMatch(row -> row.username().equals("group-" + groupId))));
        selectGroup(b, groupId);
        send(reopened, MARK + " plain");
        await("B receives plain group message", () -> edt(() -> b.chat.messages.currentMessages().stream()
                .anyMatch(row -> row.text().contains(MARK + " plain"))));

        JDialog memberManage = openDialog(b.chat, "group", "Quản lý nhóm");
        await("member commands loaded", () -> edt(() -> button(memberManage, "Lưu tên").isEnabled()));
        require(edt(() -> !button(memberManage, "Xóa thành viên").isEnabled()), "member remove disabled");
        edt(() -> {
            findAll(memberManage, JTextField.class).getFirst().setText(MARK + " renamed");
            button(memberManage, "Lưu tên").doClick();
            return null;
        });
        await("rename visible to A", () -> edt(() -> reopened.chat.current.name().equals(MARK + " renamed")));
        try (var outsider = endpoint.login(C, PASSWORD.toCharArray()).client()) {
            reject(() -> outsider.groups().history(groupId));
            edt(() -> {
                findAll(memberManage, JTextField.class).get(1).setText(C);
                button(memberManage, "Thêm thành viên").doClick();
                return null;
            });
            await("C joins", () -> outsider.groups().list().stream().anyMatch(row -> GroupChatClient.groupId(row) == groupId));
            edt(() -> { memberManage.dispose(); return null; });

            JDialog adminManage = openDialog(reopened.chat, "group", "Quản lý nhóm");
            await("admin actions ready", () -> edt(() -> button(adminManage, "Gán admin").isEnabled()));
            selectMember(adminManage, B);
            edt(() -> { button(adminManage, "Gán admin").doClick(); return null; });
            await("B promoted", () -> b.tcpClient.groups().history(groupId).members().stream()
                    .anyMatch(row -> row.username().equals(B) && row.role().equals("ADMIN")));
            edt(() -> { button(adminManage, "Bật mã hóa").doClick(); return null; });
            await("encryption enabled with all three keys", () -> b.tcpClient.groups().history(groupId).currentKeyAvailable()
                    && outsider.groups().history(groupId).conversation().encrypted());
            edt(() -> { adminManage.dispose(); return null; });
            send(reopened, MARK + " secret before rotation");
            await("B decrypts first key version", () -> edt(() -> b.chat.messages.currentMessages().stream()
                    .anyMatch(row -> row.text().contains("secret before rotation"))));
            require(outsider.groups().history(groupId).messages().stream()
                    .anyMatch(row -> row.text().contains("secret before rotation")), "C had the prior group key");

            JDialog remove = openDialog(reopened.chat, "group", "Quản lý nhóm");
            await("remove actions loaded", () -> edt(() -> button(remove, "Xóa thành viên").isEnabled()));
            selectMember(remove, C);
            confirmClick(edt(() -> button(remove, "Xóa thành viên")));
            await("C removed", () -> outsider.groups().list().stream().noneMatch(row -> GroupChatClient.groupId(row) == groupId));
            edt(() -> { remove.dispose(); return null; });
            send(reopened, MARK + " secret after rotation");
            await("B decrypts new key version", () -> edt(() -> b.chat.messages.currentMessages().stream()
                    .anyMatch(row -> row.text().contains("secret after rotation"))));
            reject(() -> outsider.groups().history(groupId));
            reject(() -> { outsider.groups().send(groupId, "outside", UUID.randomUUID()); return null; });
        }
        edt(() -> { b.dispose(); return null; });
        UserApp bReopened = login(endpoint, B);
        selectGroup(bReopened, groupId);
        await("B reloads old and new group keys after reopening", () -> edt(() -> bReopened.chat.messages.currentMessages().stream()
                .filter(row -> row.text().contains("secret ")).count() == 2));
        System.out.println("PASS Swing: create from online friends, rename, add, promote, remove, encrypted send/receive/reopen");
        System.out.println("SWING_GROUP_ID=" + groupId);

        checkComposition(reopened, bReopened, groupId);
        checkClearHistory(reopened, bReopened);
    }

    private static void checkClearHistory(UserApp actor, UserApp recipient) throws Exception {
        open(actor, B);
        require(!actor.tcpClient.fetchDirectMessages(B).isEmpty(), "sender has history before clear");
        var recipientHistory = recipient.tcpClient.fetchDirectMessages(A);
        edt(() -> { buttonShown(actor, "Chi tiết").doClick(); return null; });
        JMenuItem item = edt(() -> {
            var menu = MenuSelectionManager.defaultManager();
            for (var part : menu.getSelectedPath()) {
                if (part instanceof JPopupMenu popup) {
                    JMenuItem clear = findAll(popup, JMenuItem.class).stream()
                            .filter(row -> row.getText().equals("Xóa lịch sử trò chuyện")).findFirst().orElseThrow();
                    menu.clearSelectedPath();
                    return clear;
                }
            }
            throw new AssertionError("Conversation action menu unavailable");
        });
        confirmClick(item);
        await("entire private history cleared", () -> edt(() -> actor.chat.messages.currentMessages().isEmpty()));
        require(actor.tcpClient.fetchDirectMessages(B).isEmpty(), "all rows hidden for sender in PostgreSQL");
        require(recipient.tcpClient.fetchDirectMessages(A).equals(recipientHistory), "recipient retains full history");
        System.out.println("PASS Swing: clear entire history, persistence and recipient isolation");
    }

    private static void checkComposition(UserApp actor, UserApp recipient, long groupId) throws Exception {
        edt(() -> {
            actor.chat.composer.setText("prefix selected only suffix");
            actor.chat.composer.select(7, 20);
            return null;
        });
        JDialog llm = openDialog(actor.chat, "llm", "Trợ lý soạn tin");
        edt(() -> {
            require(findAll(llm, JTextArea.class).getFirst().getText().equals("selected only"), "LLM receives the selection");
            button(llm, "Tạo gợi ý").doClick();
            return null;
        });
        await("LLM fixture suggestion shown", () -> edt(() -> findAll(llm, JTextArea.class).get(1).getText()
                .equals("fixture: selected only")));
        edt(() -> {
            findAll(llm, JTextArea.class).get(1).setText("edited suggestion");
            button(llm, "Đưa vào ô soạn tin").doClick();
            return null;
        });
        require(edt(() -> actor.chat.composer.getText().equals("prefix edited suggestion suffix")), "LLM result replaces the selection");
        require(recipient.tcpClient.groups().history(groupId).messages().stream()
                .noneMatch(row -> row.text().equals("edited suggestion")), "draft was not sent");
        System.out.println("PASS Swing: LLM progress, HTTP fixture suggestion, edit and copy to composer");
    }

    private static void followUp(int port, long groupId) throws Exception {
        var endpoint = new DirectMessageTcpClient("127.0.0.1", port);
        UserApp actor = login(endpoint, A);
        UserApp recipient = login(endpoint, B);
        try (var former = endpoint.login(C, PASSWORD.toCharArray()).client();
             var found = endpoint.login("dinhgiabao", PASSWORD.toCharArray()).client()) {
            reject(() -> former.groups().history(groupId));
            var priorPlan = actor.tcpClient.request("GROUP_KEY_PLAN",
                    Map.of("groupId", groupId, "action", "ROTATE", "usernames", List.of())).path("plan");
            actor.tcpClient.groups().changeMembership(groupId, "ADD", List.of(C));
            var rejoined = former.groups().history(groupId);
            require(rejoined.currentKeyAvailable() && rejoined.messages().stream().noneMatch(row -> row.text().contains("secret ")),
                    "validator grants only the new group key and history after rejoin");
            try {
                actor.tcpClient.request("CHANGE_GROUP_MEMBERSHIP", Map.of("groupId", groupId, "action", "ROTATE",
                        "expectedVersion", priorPlan.path("version").asInt(), "envelopes", List.of()));
                throw new AssertionError("stale group-key plan accepted");
            } catch (IOException expected) {
                require(expected.getMessage().contains("đã thay đổi"), expected.getMessage());
            }
            System.out.println("PASS keys: encrypted rejoin rotated the key, old encrypted history and stale plan excluded");

            edt(() -> {
                actor.showPage("Tìm người");
                findShown(actor, JTextField.class).setText("Đinh Gia Bảo");
                return null;
            });
            await("people search full name", () -> edt(() -> tableShown(actor).getRowCount() == 1));
            edt(() -> { tableShown(actor).setRowSelectionInterval(0, 0); return null; });
            confirmClick(edt(() -> buttonShown(actor, "Kết bạn")));
            await("invitation from Swing result", () -> found.request("LIST_FRIEND_REQUESTS", Map.of())
                    .path("requests").findValuesAsText("username").contains(A));
            long id = found.request("LIST_FRIEND_REQUESTS", Map.of()).path("requests").get(0).path("id").asLong();
            assertFriend(found, A, false);
            edt(() -> { buttonShown(actor, "Chat").doClick(); return null; });
            await("people result opens selected peer", () -> edt(() -> actor.chat.isShowing()
                    && actor.chat.current.username().equals("dinhgiabao")));
            String firstMessage = MARK + " first contact";
            send(actor, firstMessage);
            require(found.fetchDirectMessages(A).stream().anyMatch(row -> row.content().equals(firstMessage)),
                    "message stored before accepting the friend request");
            edt(() -> { actor.showPage("Tìm người"); return null; });
            await("people result for group", () -> edt(() -> tableShown(actor).getRowCount() == 1
                    && buttonShown(actor, "Tải lại").isEnabled()));
            SwingUtilities.invokeLater(() -> {
                tableShown(actor).setRowSelectionInterval(0, 0);
                buttonShown(actor, "Tạo nhóm").doClick();
            });
            JDialog fromSearch = dialog("Tạo nhóm chat");
            String groupName = MARK + " people result";
            edt(() -> {
                var fields = findAll(fromSearch, JTextField.class);
                require(fields.get(1).getText().equals("dinhgiabao"), "selected search result prefills group member");
                fields.get(0).setText(groupName);
                button(fromSearch, "Tạo nhóm").doClick();
                return null;
            });
            await("new group from search", () -> edt(() -> actor.chat.isShowing()
                    && actor.chat.group && actor.chat.current.name().equals(groupName)));
            require(found.groups().list().stream().anyMatch(row -> row.name().equals(groupName)),
                    "group from search saved before accepting friendship");
            found.request("RESPOND_FRIEND_REQUEST", Map.of("requestId", id, "decision", "ACCEPTED"));
            edt(() -> { actor.showPage("Tìm người"); return null; });
            await("people result reload", () -> edt(() -> tableShown(actor).getRowCount() == 1
                    && findAll(actor, JButton.class).stream().anyMatch(button -> button.isShowing()
                    && button.getText().equals("Tải lại") && button.isEnabled())));
            edt(() -> { tableShown(actor).setRowSelectionInterval(0, 0); return null; });
            confirmClick(edt(() -> buttonShown(actor, "Chặn người dùng")));
            await("block removes search result", () -> edt(() -> tableShown(actor).getRowCount() == 0));
            assertFriend(found, A, false);
            System.out.println("PASS Swing: name search, first-contact message and group from search, invitation and block");
            checkComposition(actor, recipient, groupId);
        }
    }

    private static UserApp login(DirectMessageTcpClient endpoint, String username) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var login = new MockLoginFrame(endpoint);
            login.usernameField.setText(username);
            login.passwordField.setText(PASSWORD);
            login.setVisible(true);
            button(login, "Đăng nhập").doClick();
        });
        await("login for " + username, () -> edt(() -> findApp(username) != null));
        return edt(() -> findApp(username));
    }

    private static UserApp findApp(String username) {
        for (Window window : Window.getWindows()) {
            if (window instanceof UserApp app && window.isShowing() && app.session.username().equals(username)) return app;
        }
        return null;
    }

    private static void open(UserApp app, String peer) throws Exception {
        edt(() -> { app.showPage("Tin nhắn"); app.chat.selectConversationByTarget(peer); return null; });
        await("conversation with " + peer, () -> edt(() -> app.chat.current.username().equals(peer)
                && app.chat.messages.hasLiveMessages(peer)));
    }

    private static void send(UserApp app, String text) throws Exception {
        edt(() -> { app.chat.composer.setText(text); app.chat.sendButton.doClick(); return null; });
        await("saved message " + text, () -> edt(() -> app.chat.composer.getText().isEmpty()));
    }

    private static void selectGroup(UserApp app, long id) throws Exception {
        await("group listed " + id, () -> edt(() -> app.chat.conversationList.conversations().stream()
                .anyMatch(row -> row.username().equals("group-" + id))));
        edt(() -> {
            var list = app.chat.conversationList;
            list.open(list.conversations().stream().filter(row -> row.username().equals("group-" + id)).findFirst().orElseThrow());
            return null;
        });
    }

    private static void selectMember(JDialog dialog, String username) throws Exception {
        edt(() -> {
            var box = findAll(dialog, JComboBox.class).getFirst();
            for (int i = 0; i < box.getItemCount(); i++) {
                if (((GroupChatClient.Member) box.getItemAt(i)).username().equals(username)) box.setSelectedIndex(i);
            }
            return null;
        });
    }

    private static JDialog openDialog(ChatPanel chat, String type, String title) throws Exception {
        SwingUtilities.invokeLater(() -> chat.openDialog(type));
        return dialog(title);
    }

    private static JDialog dialog(String title) throws Exception {
        await("dialog " + title, () -> edt(() -> shownDialog(title) != null));
        return edt(() -> shownDialog(title));
    }

    private static JDialog shownDialog(String title) {
        for (Window window : Window.getWindows()) {
            if (window instanceof JDialog dialog && dialog.isShowing() && dialog.getTitle().equals(title)) return dialog;
        }
        return null;
    }

    private static void confirmClick(AbstractButton button) throws Exception {
        SwingUtilities.invokeLater(button::doClick);
        await("confirmation", () -> edt(() -> confirmation() != null));
        edt(() -> { confirmation().setValue(JOptionPane.OK_OPTION); return null; });
    }

    private static JOptionPane confirmation() {
        for (Window window : Window.getWindows()) {
            if (window instanceof JDialog && window.isShowing()) {
                var panes = findAll(window, JOptionPane.class);
                if (!panes.isEmpty()) return panes.getFirst();
            }
        }
        return null;
    }

    private static void assertFriend(DirectMessageTcpClient client, String name, boolean expected) throws IOException {
        var found = client.request("LIST_FRIENDS", Map.of()).path("people").findValuesAsText("username").contains(name);
        require(found == expected, "friendship with " + name + " = " + expected);
    }

    private static void reject(Callable<?> request) throws Exception {
        try {
            request.call();
            throw new AssertionError("request should be rejected");
        } catch (IOException expected) {
            require(expected.getMessage().contains("thành viên"), expected.getMessage());
        }
    }

    private static JTable tableShown(Container parent) { return findShown(parent, JTable.class); }

    private static JButton button(Container parent, String name) {
        return findAll(parent, JButton.class).stream().filter(button -> name.equals(button.getText())).findFirst().orElseThrow();
    }

    private static JButton buttonShown(Container parent, String name) {
        return findAll(parent, JButton.class).stream().filter(button -> button.isShowing() && name.equals(button.getText()))
                .findFirst().orElseThrow();
    }

    private static <T extends Component> T findShown(Container parent, Class<T> type) {
        return findAll(parent, type).stream().filter(Component::isShowing).findFirst().orElseThrow();
    }

    private static <T extends Component> List<T> findAll(Container parent, Class<T> type) {
        List<T> items = new ArrayList<>();
        for (Component child : parent.getComponents()) {
            if (type.isInstance(child)) items.add(type.cast(child));
            if (child instanceof Container container) items.addAll(findAll(container, type));
        }
        return items;
    }

    private static void await(String label, Callable<Boolean> condition) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(16);
        while (System.nanoTime() < deadline) {
            if (condition.call()) return;
            Thread.sleep(60);
        }
        throw new AssertionError("Timed out: " + label);
    }

    private static <T> T edt(Callable<T> task) throws Exception {
        FutureTask<T> work = new FutureTask<>(task);
        SwingUtilities.invokeAndWait(work);
        return work.get();
    }

    private static void require(boolean passed, String label) {
        if (!passed) throw new AssertionError(label);
    }
}
