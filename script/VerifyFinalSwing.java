package com.chatsystem.user;

import com.chatsystem.admin.components.MonthlyBarChartPanel;
import com.chatsystem.admin.components.SidebarPanel;
import com.chatsystem.admin.components.StatCard;
import com.chatsystem.admin.ui.AdminMainFrame;
import com.chatsystem.admin.ui.GroupMembersDialog;
import com.chatsystem.admin.ui.SpamReportDetailDialog;
import com.chatsystem.admin.ui.UserFriendsDialog;
import com.chatsystem.admin.ui.UserLoginHistoryDialog;

import javax.imageio.ImageIO;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JComboBox;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPasswordField;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.MenuSelectionManager;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.awt.Window;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** Runs actual Swing actions against a fresh seed database and an isolated device key directory. */
public final class VerifyFinalSwing {
    private static final String A = "nguyenvanan";
    private static final String B = "tranthibich";

    public static void main(String[] args) {
        try {
            Ui.setup();
            verify(new DirectMessageTcpClient("127.0.0.1", Integer.parseInt(args[0])),
                    args.length > 1 ? Path.of(args[1]) : null);
        } catch (Throwable ex) {
            ex.printStackTrace();
            System.exit(1);
        } finally {
            SwingUtilities.invokeLater(() -> Arrays.stream(Window.getWindows()).forEach(Window::dispose));
        }
        System.exit(0);
    }

    private static void verify(DirectMessageTcpClient endpoint, Path screenshots) throws Exception {
        String userPassword = environment("CHAT_TEST_USER_PASSWORD");
        String adminPassword = environment("CHAT_TEST_ADMIN_PASSWORD");
        String firstPassword = UUID.randomUUID().toString();
        String nextPassword = UUID.randomUUID().toString();
        String tag = UUID.randomUUID().toString().substring(0, 8);
        String registered = "swing_" + tag;
        MockLoginFrame login = loginFrame(endpoint);
        click(login, "Đăng ký tài khoản");
        JDialog register = dialog(JDialog.class, "Đăng ký tài khoản mới");
        edt(() -> {
            var fields = visible(register, JTextField.class).stream().filter(f -> !(f instanceof JPasswordField)).toList();
            fields.get(0).setText(registered);
            fields.get(1).setText("Swing Registration");
            fields.get(2).setText("invalid");
            visible(register, JPasswordField.class).forEach(f -> f.setText(firstPassword));
            return null;
        });
        click(register, "Tạo tài khoản");
        await("invalid email feedback", () -> edt(() -> labelContains(register, "không hợp lệ")));
        edt(() -> {
            visible(register, JTextField.class).stream().filter(f -> !(f instanceof JPasswordField))
                    .toList().get(2).setText(registered + "@example.test");
            visible(register, JPasswordField.class).forEach(f -> f.setText(firstPassword));
            return null;
        });
        click(register, "Tạo tài khoản");
        await("registration saved", () -> edt(() -> login.usernameField.getText().equals(registered)));
        edt(() -> {
            register.dispose();
            return null;
        });
        signIn(login, registered, firstPassword);
        UserApp newUser = user(login);
        edt(() -> {
            newUser.showPage("Tài khoản");
            return null;
        });
        await("profile loaded", () -> edt(() -> newUser.account.profileFullNameField.getText().equals("Swing Registration")
                && newUser.account.profileSaveBtn.isEnabled()));
        edt(() -> {
            newUser.account.profileFullNameField.setText("Swing Profile Updated");
            newUser.account.profileAddressField.setText("Swing address");
            newUser.account.profileSaveBtn.doClick();
            return null;
        });
        await("profile persisted", () -> edt(() -> newUser.session.fullName().equals("Swing Profile Updated")));
        edt(() -> { newUser.dispose(); return null; });
        UserApp reopened = user(signIn(loginFrame(endpoint), registered, firstPassword));
        require(reopened.session.fullName().equals("Swing Profile Updated"), "profile after restart");
        edt(() -> { reopened.dispose(); return null; });
        System.out.println("PASS Swing User 1, 2, 5: invalid registration, success, profile update and reopen");

        UserApp a = user(signIn(loginFrame(endpoint), A, userPassword));
        UserApp b = user(signIn(loginFrame(endpoint), B, userPassword));
        open(a, B);
        open(b, A);
        int before = edt(() -> b.chat.messages.visibleCount());
        String chatMessage = "Swing live report " + tag;
        edt(() -> {
            a.chat.composer.setText(chatMessage);
            a.chat.sendButton.doClick();
            return null;
        });
        await("recipient receives without click or reopen", () -> edt(() -> b.chat.messages.visibleCount() == before + 1));
        SwingUtilities.invokeLater(() -> b.chat.openDialog("spam"));
        JDialog spam = dialog(JDialog.class, "Báo cáo spam");
        click(spam, "Gửi báo cáo");
        await("spam saved", () -> edt(() -> labelContains(spam, "Đã gửi báo cáo #")));
        edt(() -> { spam.dispose(); return null; });
        capture(b, screenshots, "user-live-chat.png");

        long group = a.tcpClient.groups().create("Swing Key " + tag, List.of(B), UUID.randomUUID());
        a.tcpClient.groups().changeMembership(group, "ENABLE", List.of());
        a.tcpClient.groups().send(group, "Encrypted test " + tag, UUID.randomUUID());
        edt(() -> {
            b.showPage("Tài khoản");
            b.account.tabs.setSelectedIndex(1);
            return null;
        });
        changePassword(b, "wrong-current-password", nextPassword);
        await("current password rejected", () -> edt(() -> b.account.changePasswordStatusLabel.getText().contains("không chính xác")));
        changePassword(b, userPassword, nextPassword);
        await("password updated", () -> edt(() -> b.account.changePasswordStatusLabel.getText().contains("thành công")));
        edt(() -> { b.dispose(); return null; });
        UserApp bReopened = user(signIn(loginFrame(endpoint), B, nextPassword));
        var saved = bReopened.tcpClient.groups().history(group);
        require(saved.currentKeyAvailable() && saved.messages().stream()
                .anyMatch(message -> message.text().endsWith("\nEncrypted test " + tag)),
                "encrypted history decrypts after password change");
        System.out.println("PASS Swing User 4, 10, 11a, 12g: online delivery, spam and encrypted reopen after password change");

        MockLoginFrame adminLogin = signIn(loginFrame(endpoint), "admin", adminPassword);
        await("Admin role routing", () -> edt(() -> adminLogin.getOpenedAdminFrame() != null));
        AdminMainFrame admin = (AdminMainFrame) edt(adminLogin::getOpenedAdminFrame);
        gotoPage(admin, SidebarPanel.NAV_USERS, A);
        capture(admin, screenshots, "admin-users.png");

        JTable userTable = edt(() -> table(admin));
        tableAction(userTable, A, 0.75);
        menu("Lịch sử đăng nhập");
        JDialog history = dialog(UserLoginHistoryDialog.class, null);
        require(edt(() -> table(history).getRowCount() > 0), "user login history");
        edt(() -> { history.dispose(); return null; });
        tableAction(userTable, A, 0.75);
        menu("Danh sách bạn bè");
        JDialog friends = dialog(UserFriendsDialog.class, null);
        require(edt(() -> table(friends).getRowCount() > 0), "direct friends dialog");
        edt(() -> { friends.dispose(); return null; });

        String adminCreated = "admin_swing_" + tag;
        click(admin, "+ Thêm người dùng");
        JDialog add = dialog(JDialog.class, "Thêm người dùng mới");
        edt(() -> {
            var fields = visible(add, JTextField.class).stream().filter(f -> !(f instanceof JPasswordField)).toList();
            fields.get(0).setText(adminCreated);
            fields.get(1).setText("Admin Swing Record");
            fields.get(2).setText(adminCreated + "@example.test");
            visible(add, JPasswordField.class).getFirst().setText(firstPassword);
            return null;
        });
        click(add, "Lưu thông tin");
        await("admin account created", () -> edt(() -> row(table(admin), adminCreated) >= 0));
        tableAction(edt(() -> table(admin)), adminCreated, 0.2);
        JDialog edit = dialog(JDialog.class, "Cập nhật thông tin người dùng");
        edt(() -> {
            visible(edit, JTextField.class).get(1).setText("Admin Swing Updated");
            return null;
        });
        click(edit, "Lưu thông tin");
        await("admin account updated", () -> edt(() -> row(table(admin), "Admin Swing Updated") >= 0));
        tableAction(edt(() -> table(admin)), adminCreated, 0.75);
        menu("Đổi mật khẩu");
        JDialog password = dialog(JDialog.class, "Cập nhật mật khẩu người dùng");
        edt(() -> {
            visible(password, JPasswordField.class).forEach(f -> f.setText(nextPassword));
            return null;
        });
        click(password, "Cập nhật mật khẩu");
        await("admin password dialog saved", () -> edt(() -> !password.isShowing()));
        try (var createdSession = endpoint.login(adminCreated, nextPassword.toCharArray()).client()) {
            require(createdSession.fetchProfile().fullName().equals("Admin Swing Updated"), "admin password works");
        }
        tableAction(edt(() -> table(admin)), adminCreated, 0.75);
        menu("Xóa tài khoản");
        click(dialog(JDialog.class, "Xác nhận xóa người dùng"), "Xác nhận xóa");
        await("removed from active accounts", () -> edt(() -> row(table(admin), adminCreated) < 0));

        gotoPage(admin, SidebarPanel.NAV_LOGIN_HISTORY, adminCreated);
        gotoPage(admin, SidebarPanel.NAV_GROUPS, "Swing Key " + tag);
        JTable groups = edt(() -> table(admin));
        tableAction(groups, "Swing Key " + tag, 0.2);
        JDialog members = dialog(GroupMembersDialog.class, null);
        require(edt(() -> row(table(members), B) >= 0), "group member shown");
        edt(() -> { members.dispose(); return null; });
        tableAction(groups, "Swing Key " + tag, 0.8);
        JDialog admins = dialog(GroupMembersDialog.class, null);
        require(edt(() -> row(table(admins), A) >= 0 && row(table(admins), B) < 0), "group admin view");
        edt(() -> { admins.dispose(); return null; });
        require(edt(() -> summaryCount(admin, "Tổng số nhóm chat", "5")), "group summary uses live data");
        capture(admin, screenshots, "admin-groups.png");

        gotoPage(admin, SidebarPanel.NAV_SPAM, A);
        JTable reports = edt(() -> table(admin));
        tableAction(reports, A, 0.2);
        JDialog detail = dialog(SpamReportDetailDialog.class, null);
        require(edt(() -> visible(detail, javax.swing.JTextArea.class).stream()
                .anyMatch(area -> area.getText().contains(chatMessage))), "saved spam snapshot");
        edt(() -> { detail.dispose(); return null; });
        tableAction(reports, A, 0.8);
        click(dialog(JDialog.class, "Xác nhận khóa tài khoản bị báo cáo spam"), "Khóa tài khoản");
        await("live User session revoked", () -> {
            try {
                a.tcpClient.fetchProfile();
                return false;
            } catch (java.io.IOException ex) {
                return true;
            }
        });
        gotoPage(admin, SidebarPanel.NAV_USERS, A);
        await("locked value appears in UI", () -> edt(() -> isLocked(table(admin), A)));
        tableAction(edt(() -> table(admin)), A, 0.75);
        menu("Mở khóa tài khoản");
        click(dialog(JDialog.class, "Xác nhận mở khóa tài khoản"), "Mở khóa tài khoản");
        await("account unlocked", () -> edt(() -> !isLocked(table(admin), A)));
        System.out.println("PASS Swing Admin 1–4: CRUD, password, login/friends, live group roster and spam lock");

        gotoPage(admin, SidebarPanel.NAV_NEW_REGISTRATIONS, registered);
        gotoPage(admin, SidebarPanel.NAV_FRIEND_STATS, A);
        gotoPage(admin, SidebarPanel.NAV_USER_ACTIVITY, A);
        testChart(admin, SidebarPanel.NAV_REGISTRATION_CHART, false, screenshots, "admin-registrations.png");
        testChart(admin, SidebarPanel.NAV_ACTIVITY_CHART, true, screenshots, "admin-activity.png");

        checkAdminFilters(admin, group, tag, registered);
        admin.closeSessionNow(true);
        edt(() -> { admin.dispose(); return null; });
        MockLoginFrame again = signIn(loginFrame(endpoint), "admin", adminPassword);
        await("admin returns after restart", () -> edt(() -> again.getOpenedAdminFrame() instanceof AdminMainFrame));
        AdminMainFrame reopenedAdmin = (AdminMainFrame) edt(again::getOpenedAdminFrame);
        gotoPage(reopenedAdmin, SidebarPanel.NAV_USERS, registered);
        require(edt(() -> row(table(reopenedAdmin), adminCreated) < 0), "soft deletion persisted on reopen");
        System.out.println("PASS Swing Admin 5–9: registration list, friend/activity metrics, year selection, reopen");
    }

    private static void checkAdminFilters(AdminMainFrame admin, long group, String tag, String registered) throws Exception {
        gotoPage(admin, SidebarPanel.NAV_USERS, A);
        edt(() -> {
            reverseSort(admin, "Cũ nhất", "Mới nhất", 1);
            select(admin, "Tên A–Z");
            visible(admin, JTextField.class).getFirst().setText(A);
            require(table(admin).getRowCount() == 1, "exact username filter");
            visible(admin, JTextField.class).getFirst().setText("");
            select(admin, "Đã khóa");
            JTable users = table(admin);
            require(users.getRowCount() > 0, "locked users present");
            for (int r = 0; r < users.getRowCount(); r++) {
                var user = (com.chatsystem.admin.model.User) users.getValueAt(r,
                        com.chatsystem.admin.table.UserTableModel.COL_STATUS);
                require(user.isLocked(), "locked status filter");
            }
            return null;
        });

        gotoPage(admin, SidebarPanel.NAV_LOGIN_HISTORY, A);
        edt(() -> {
            reverseSort(admin, "Mới nhất trước", "Cũ nhất trước", 1);
            return null;
        });

        gotoPage(admin, SidebarPanel.NAV_GROUPS, "Swing Key " + tag);
        edt(() -> {
            reverseSort(admin, "Ngày tạo: Cũ nhất", "Ngày tạo: Mới nhất", 1);
            select(admin, "Tên nhóm: A–Z");
            visible(admin, JTextField.class).getFirst().setText("Swing Key " + tag);
            require(table(admin).getRowCount() == 1 && row(table(admin), "Swing Key " + tag) == 0,
                    "group filter finds persisted group " + group);
            return null;
        });

        gotoPage(admin, SidebarPanel.NAV_SPAM, A);
        edt(() -> {
            reverseSort(admin, "Mới nhất", "Cũ nhất", 4);
            reverseSort(admin, "Username A–Z", "Username Z–A", 4);
            var fields = visible(admin, JTextField.class);
            fields.getFirst().setText(A);
            require(table(admin).getRowCount() == 1, "spam username filter");
            fields.get(1).setText("2026-01-01");
            fields.get(2).setText("2026-02-28");
            fields.get(2).postActionEvent();
            require(table(admin) == null || table(admin).getRowCount() == 0, "spam date filter");
            return null;
        });

        gotoPage(admin, SidebarPanel.NAV_NEW_REGISTRATIONS, registered);
        click(admin, "Mẫu Tháng 02/2026 (QUERY 6)");
        await("February registrations", () -> edt(() -> table(admin) != null && table(admin).getRowCount() == 5));
        edt(() -> {
            reverseSort(admin, "Ngày tạo: Cũ nhất", "Ngày tạo: Mới nhất", 2);
            select(admin, "Họ tên: A–Z");
            visible(admin, JTextField.class).getFirst().setText("deleteduser01");
            require(table(admin).getRowCount() == 1, "new registrations include soft-deleted account");
            return null;
        });

        gotoPage(admin, SidebarPanel.NAV_FRIEND_STATS, A);
        require(edt(() -> summaryCount(admin, "Tài khoản đang thống kê", "25")), "friend statistics summary uses live data");
        edt(() -> {
            reverseSort(admin, "Ngày tạo: Cũ nhất", "Ngày tạo: Mới nhất", 2);
            select(admin, "Họ tên: A–Z");
            visible(admin, JTextField.class).getFirst().setText(A);
            var count = visible(admin, JTextField.class).get(1);
            count.setText("3");
            select(admin, "=");
            require(row(table(admin), A) >= 0, "three direct friends");
            select(admin, "<");
            require(row(table(admin), A) < 0, "fewer than three excludes account");
            count.setText("0");
            select(admin, ">");
            require(row(table(admin), A) >= 0, "positive friend count includes account");
            return null;
        });

        gotoPage(admin, SidebarPanel.NAV_USER_ACTIVITY, A);
        edt(() -> {
            reverseSort(admin, "Ngày tạo: Cũ nhất", "Ngày tạo: Mới nhất", 2);
            select(admin, "Họ tên: A–Z");
            var fields = visible(admin, JTextField.class);
            fields.getFirst().setText(A);
            var metric = fields.getLast();
            metric.setText("3");
            select(admin, "=");
            require(row(table(admin), A) >= 0, "three recorded opens");
            select(admin, "<");
            require(row(table(admin), A) < 0, "open count filter excludes equal");
            metric.setText("1");
            select(admin, ">");
            require(row(table(admin), A) >= 0, "greater open count");
            return null;
        });
        System.out.println("PASS Swing Admin filters: status, names, dates, sorting and numeric comparisons");
    }

    private static void reverseSort(Container container, String first, String second, int keyColumn) {
        select(container, first);
        JTable table = table(container);
        require(table.getRowCount() > 1, "sort needs several real rows");
        Object expected = table.getValueAt(table.getRowCount() - 1, keyColumn);
        select(container, second);
        require(expected.equals(table.getValueAt(0, keyColumn)), "sort order reverses");
    }

    private static void select(Container container, String value) {
        for (JComboBox<?> combo : visible(container, JComboBox.class)) {
            for (int i = 0; i < combo.getItemCount(); i++) {
                if (value.equals(combo.getItemAt(i))) {
                    combo.setSelectedIndex(i);
                    return;
                }
            }
        }
        throw new AssertionError("Missing filter option " + value);
    }

    private static void testChart(AdminMainFrame app, String section, boolean activity, Path screenshots, String file)
            throws Exception {
        edt(() -> {
            app.navigateTo(section);
            if (activity) app.getActivityChartPanel().selectYear(2026);
            else app.getRegistrationChartPanel().selectYear(2026);
            return null;
        });
        await(section, () -> edt(() -> visible(app, MonthlyBarChartPanel.class).stream()
                .anyMatch(chart -> chart.getMonthlyValues().length == 12
                        && Arrays.stream(chart.getMonthlyValues()).anyMatch(value -> value > 0))));
        capture(app, screenshots, file);
        edt(() -> {
            if (activity) app.getActivityChartPanel().selectYear(2024);
            else app.getRegistrationChartPanel().selectYear(2024);
            return null;
        });
        require(edt(() -> Arrays.stream(visible(app, MonthlyBarChartPanel.class).getFirst().getMonthlyValues())
                .allMatch(value -> value == 0)), "empty-year chart");
    }

    private static void capture(JFrame frame, Path directory, String name) throws Exception {
        if (directory == null) return;
        Files.createDirectories(directory);
        BufferedImage rendered = edt(() -> {
            var image = new BufferedImage(frame.getWidth(), frame.getHeight(), BufferedImage.TYPE_INT_RGB);
            var graphics = image.createGraphics();
            try { frame.printAll(graphics); } finally { graphics.dispose(); }
            return image;
        });
        ImageIO.write(rendered, "png", directory.resolve(name).toFile());
    }

    private static String environment(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Missing test setting " + name);
        return value;
    }

    private static MockLoginFrame loginFrame(DirectMessageTcpClient endpoint) throws Exception {
        return edt(() -> {
            var frame = new MockLoginFrame(endpoint);
            frame.setVisible(true);
            return frame;
        });
    }

    private static MockLoginFrame signIn(MockLoginFrame frame, String username, String password) throws Exception {
        edt(() -> {
            frame.usernameField.setText(username);
            frame.passwordField.setText(password);
            frame.handleLogin();
            return null;
        });
        return frame;
    }

    private static UserApp user(MockLoginFrame frame) throws Exception {
        await("User sign-in", () -> edt(() -> frame.getOpenedUserApp() != null));
        return edt(frame::getOpenedUserApp);
    }

    private static void changePassword(UserApp app, String oldPassword, String newPassword) throws Exception {
        edt(() -> {
            app.account.changeCurrentPasswordField.setText(oldPassword);
            app.account.changeNewPasswordField.setText(newPassword);
            app.account.changeConfirmPasswordField.setText(newPassword);
            app.account.changePasswordSubmitBtn.doClick();
            return null;
        });
    }

    private static void open(UserApp app, String peer) throws Exception {
        edt(() -> {
            app.showPage("Tin nhắn");
            app.chat.selectConversationByTarget(peer);
            return null;
        });
        await("direct history with " + peer, () -> edt(() -> app.chat.current.username().equals(peer)
                && app.chat.messages.hasLiveMessages(peer)));
    }

    private static void gotoPage(AdminMainFrame app, String section, String text) throws Exception {
        edt(() -> { app.navigateTo(section); return null; });
        await(section + " contains " + text, () -> edt(() -> {
            JTable table = table(app);
            return table != null && row(table, text) >= 0;
        }));
    }

    private static JTable table(Container parent) {
        return visible(parent, JTable.class).stream().findFirst().orElse(null);
    }

    private static int row(JTable table, String term) {
        if (table == null) return -1;
        for (int row = 0; row < table.getRowCount(); row++) {
            for (int column = 0; column < table.getColumnCount(); column++) {
                if (String.valueOf(table.getValueAt(row, column)).contains(term)) return row;
            }
        }
        return -1;
    }

    private static boolean isLocked(JTable table, String username) {
        int index = row(table, username);
        if (index < 0) return false;
        Object status = table.getValueAt(index, com.chatsystem.admin.table.UserTableModel.COL_STATUS);
        return status instanceof com.chatsystem.admin.model.User user && user.isLocked();
    }

    private static void tableAction(JTable table, String key, double side) throws Exception {
        int row = edt(() -> row(table, key));
        require(row >= 0, "missing row " + key);
        SwingUtilities.invokeLater(() -> {
            int column = table.getColumnCount() - 1;
            var bounds = table.getCellRect(row, column, true);
            table.scrollRectToVisible(bounds);
            table.dispatchEvent(new MouseEvent(table, MouseEvent.MOUSE_CLICKED, System.currentTimeMillis(),
                    0, bounds.x + (int) (bounds.width * side), bounds.y + bounds.height / 2,
                    1, false, MouseEvent.BUTTON1));
        });
    }

    private static void menu(String text) throws Exception {
        await("row menu", () -> edt(() -> MenuSelectionManager.defaultManager().getSelectedPath().length > 0));
        JMenuItem item = edt(() -> Arrays.stream(MenuSelectionManager.defaultManager().getSelectedPath())
                .map(element -> element.getComponent()).filter(Container.class::isInstance).map(Container.class::cast)
                .flatMap(container -> visible(container, JMenuItem.class).stream())
                .filter(candidate -> text.equals(candidate.getText())).findFirst().orElseThrow());
        SwingUtilities.invokeLater(() -> {
            MenuSelectionManager.defaultManager().clearSelectedPath();
            item.doClick();
        });
    }

    private static <T extends JDialog> T dialog(Class<T> type, String title) throws Exception {
        Callable<T> find = () -> Arrays.stream(Window.getWindows()).filter(type::isInstance).map(type::cast)
                .filter(Window::isShowing).filter(window -> title == null || window.getTitle().contains(title))
                .findFirst().orElse(null);
        await("dialog " + type.getSimpleName() + " " + title, () -> edt(find) != null);
        return edt(find);
    }

    private static void click(Container container, String text) throws Exception {
        JButton button = edt(() -> visible(container, JButton.class).stream()
                .filter(b -> b.getText().equals(text)).findFirst().orElseThrow());
        SwingUtilities.invokeLater(button::doClick);
    }

    private static boolean summaryCount(Container root, String title, String value) {
        return visible(root, StatCard.class).stream().anyMatch(card -> labelContains(card, title)
                && visible(card, JLabel.class).stream().anyMatch(label -> value.equals(label.getText())));
    }

    private static boolean labelContains(Container root, String text) {
        return visible(root, JLabel.class).stream().anyMatch(label -> label.getText() != null && label.getText().contains(text));
    }

    private static <T extends Component> List<T> visible(Container root, Class<T> type) {
        var result = new ArrayList<T>();
        for (Component component : root.getComponents()) {
            if (!component.isShowing()) continue;
            if (type.isInstance(component)) result.add(type.cast(component));
            if (component instanceof Container nested) result.addAll(visible(nested, type));
        }
        return result;
    }

    private static void await(String label, Callable<Boolean> condition) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(18);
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

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
