package com.chatsystem.admin.data;

import com.chatsystem.admin.model.ChatGroupRecord;
import com.chatsystem.admin.model.FriendStatRecord;
import com.chatsystem.admin.model.GroupMemberRecord;
import com.chatsystem.admin.model.LoginRecord;
import com.chatsystem.admin.model.RegistrationRecord;
import com.chatsystem.admin.model.SpamReportRecord;
import com.chatsystem.admin.model.User;
import com.chatsystem.admin.model.UserActivityRecord;
import com.chatsystem.admin.model.UserFriendRecord;
import com.chatsystem.user.DirectMessageTcpClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.MissingNode;

import javax.swing.SwingWorker;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import java.util.stream.StreamSupport;

public final class TcpAdminRepository implements AdminRepository {
    private record Account(User user, LocalDateTime createdAt, String role, boolean deleted) {}
    private record Period(LocalDate from, LocalDate to) {}

    private final DirectMessageTcpClient tcp;
    private final Consumer<String> onStatus;
    private final List<Runnable> listeners = new ArrayList<>();
    private JsonNode snapshot = MissingNode.getInstance();
    private Map<Long, Account> accounts = Map.of();
    private boolean refreshing;
    private boolean refreshRequested;
    private Period activityPeriod;
    private List<UserActivityRecord> activity = List.of();
    private long activityGeneration;

    public TcpAdminRepository(DirectMessageTcpClient tcp, Consumer<String> onStatus) {
        this.tcp = tcp;
        this.onStatus = onStatus;
    }

    @Override
    public boolean isLive() { return true; }

    @Override
    public void refresh() {
        if (refreshing) {
            refreshRequested = true;
            return;
        }
        refreshing = true;
        onStatus.accept("Đang tải dữ liệu quản trị…");
        new SwingWorker<JsonNode, Void>() {
            @Override
            protected JsonNode doInBackground() throws IOException {
                return tcp.request("ADMIN_SNAPSHOT", Map.of()).path("snapshot");
            }

            @Override
            protected void done() {
                try {
                    snapshot = get();
                    Map<Long, Account> rows = new LinkedHashMap<>();
                    for (JsonNode row : snapshot.path("users")) {
                        var account = account(row);
                        rows.put(account.user().getId(), account);
                    }
                    accounts = rows;
                    activityPeriod = null;
                    activityGeneration++;
                    onStatus.accept("Dữ liệu quản trị đã cập nhật.");
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                } catch (ExecutionException ex) {
                    accounts = Map.of();
                    snapshot = MissingNode.getInstance();
                    activity = List.of();
                    activityGeneration++;
                    activityPeriod = null;
                    onStatus.accept(ex.getCause().getMessage());
                } finally {
                    refreshing = false;
                    notifyListeners();
                    if (refreshRequested) {
                        refreshRequested = false;
                        refresh();
                    }
                }
            }
        }.execute();
    }

    @Override
    public void addDataChangeListener(Runnable listener) { listeners.add(listener); }

    private void notifyListeners() { listeners.forEach(Runnable::run); }

    @Override
    public List<User> getUsers() {
        return accounts.values().stream().filter(account -> !account.deleted()).map(Account::user).toList();
    }

    @Override
    public Optional<User> findUserById(long id) {
        return Optional.ofNullable(accounts.get(id)).filter(account -> !account.deleted()).map(Account::user);
    }

    @Override
    public LocalDateTime getExactCreatedAtForUser(User user) {
        return accounts.get(user.getId()).createdAt();
    }

    @Override
    public User addUser(String username, String fullName, String address, LocalDate dateOfBirth,
                        String gender, String email, String password) {
        var fields = profileFields(username, fullName, address, dateOfBirth, gender, email);
        fields.put("password", password);
        fields.put("confirmPassword", password);
        JsonNode saved = request("ADMIN_ADD_USER", fields).path("user");
        return user(saved.path("id").asLong(), username, fullName, address, dateOfBirth, gender, email,
                LocalDateTime.parse(saved.path("createdAt").asText(), java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME)
                        .toLocalDate(), false, false);
    }

    @Override
    public void updateUser(long id, String username, String fullName, String address, LocalDate dateOfBirth,
                           String gender, String email) {
        var fields = profileFields(username, fullName, address, dateOfBirth, gender, email);
        fields.put("userId", id);
        request("ADMIN_UPDATE_USER", fields);
    }

    private static Map<String, Object> profileFields(String username, String fullName, String address,
                                                     LocalDate dateOfBirth, String gender, String email) {
        return new HashMap<>(Map.of("username", username, "fullName", fullName, "address", address,
                "dateOfBirth", dateOfBirth == null ? "" : dateOfBirth.toString(), "gender", gender, "email", email));
    }

    @Override
    public void setLocked(long id, boolean locked) {
        request("ADMIN_LOCK_USER", Map.of("userId", id, "locked", locked));
    }

    @Override
    public void setReportedUserLocked(long id, boolean locked) {
        request("ADMIN_LOCK_REPORTED_USER", Map.of("reportId", id, "locked", locked));
    }

    @Override
    public void deleteUser(long id) { request("ADMIN_DELETE_USER", Map.of("userId", id)); }

    @Override
    public void setPassword(long id, String password) {
        request("ADMIN_SET_PASSWORD", Map.of("userId", id, "password", password));
    }

    private JsonNode request(String type, Map<String, ?> fields) {
        try {
            return tcp.request(type, fields);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex.getMessage(), ex);
        }
    }

    @Override
    public List<LoginRecord> getLoginHistoryForUser(long id) {
        return getAllLoginHistory().stream().filter(row -> row.getUserId() == id).toList();
    }

    @Override
    public List<LoginRecord> getAllLoginHistory() {
        return rows(snapshot.path("logins")).map(row -> new LoginRecord(row.path("id").asLong(),
                row.path("user_id").asLong(), text(row, "username"), text(row, "full_name"),
                timestamp(row, "login_at"), timestamp(row, "logout_at"), text(row, "ip_address"))).toList();
    }

    @Override
    public List<UserFriendRecord> getDirectFriendsForUser(long id) {
        var result = new ArrayList<UserFriendRecord>();
        for (JsonNode edge : snapshot.path("friendships")) {
            long lo = edge.path("user_low_id").asLong(), hi = edge.path("user_high_id").asLong();
            if (lo != id && hi != id) continue;
            User friend = accounts.get(lo == id ? hi : lo).user();
            result.add(new UserFriendRecord(friend.getId(), friend.getUsername(), friend.getFullName(),
                    friend.getEmail(), LocalDate.parse(text(edge, "created_on")), friend.isLocked(), friend.isOnline()));
        }
        result.sort(Comparator.comparing(UserFriendRecord::getFriendFullName));
        return result;
    }

    @Override
    public List<ChatGroupRecord> getChatGroups() {
        Map<Long, List<JsonNode>> memberships = new HashMap<>();
        for (JsonNode member : snapshot.path("members")) {
            memberships.computeIfAbsent(member.path("group_id").asLong(), ignored -> new ArrayList<>()).add(member);
        }
        return rows(snapshot.path("groups")).map(row -> {
            long id = row.path("id").asLong(), creator = row.path("created_by").asLong();
            User owner = accounts.get(creator).user();
            var members = memberships.getOrDefault(id, List.of());
            int current = (int) members.stream().filter(member -> member.path("current_member").asBoolean()).count();
            int admins = (int) members.stream().filter(member -> member.path("current_member").asBoolean()
                    && text(member, "role").equals("ADMIN")).count();
            return new ChatGroupRecord(id, text(row, "name"), timestamp(row, "created_at"), creator,
                    owner.getUsername(), owner.getFullName(), row.path("is_encrypted").asBoolean(),
                    current, admins, members.size() - current);
        }).toList();
    }

    @Override
    public List<GroupMemberRecord> getCurrentMembersForGroup(long id) {
        return rows(snapshot.path("members"))
                .filter(row -> row.path("group_id").asLong() == id && row.path("current_member").asBoolean())
                .map(row -> {
                    User member = accounts.get(row.path("user_id").asLong()).user();
                    return new GroupMemberRecord(id, member.getId(), member.getUsername(), member.getFullName(),
                            member.getEmail(), text(row, "role"), text(row, "system_role"), member.isLocked(),
                            member.isOnline(), timestamp(row, "joined_at"), timestamp(row, "left_at"));
                }).toList();
    }

    @Override
    public List<GroupMemberRecord> getCurrentAdminsForGroup(long id) {
        return getCurrentMembersForGroup(id).stream().filter(row -> row.getGroupRole().equals("ADMIN")).toList();
    }

    @Override
    public List<SpamReportRecord> getSpamReports() {
        return rows(snapshot.path("reports")).map(row -> {
            User reporter = accounts.get(row.path("reporter_id").asLong()).user();
            User reported = accounts.get(row.path("reported_user_id").asLong()).user();
            return new SpamReportRecord(row.path("id").asLong(), reporter.getId(), reporter.getUsername(),
                    reporter.getFullName(), reported.getId(), reported.getUsername(), reported.getFullName(),
                    reported.isLocked(), row.path("direct_message_id").asLong(), timestamp(row, "message_sent_at"),
                    text(row, "reason"), text(row, "message_snapshot"), text(row, "status"),
                    timestamp(row, "created_at"), text(row, "resolved_by"), timestamp(row, "resolved_at"));
        }).toList();
    }

    @Override
    public List<RegistrationRecord> getRegistrationRecords() {
        return accounts.values().stream().filter(account -> account.role().equals("USER"))
                .map(account -> new RegistrationRecord(account.user().getId(), account.user().getUsername(),
                        account.user().getFullName(), account.user().getEmail(), account.createdAt(),
                        account.role(), account.user().isLocked(), account.deleted())).toList();
    }

    @Override
    public int[] getMonthlyRegistrationCounts(int year) {
        int[] counts = new int[12];
        for (var row : getRegistrationRecords()) {
            if (row.getCreatedAt().getYear() == year) counts[row.getCreatedAt().getMonthValue() - 1]++;
        }
        return counts;
    }

    @Override
    public List<FriendStatRecord> getFriendStatistics() {
        Map<Long, Set<Long>> graph = new HashMap<>();
        for (JsonNode edge : snapshot.path("friendships")) {
            long lo = edge.path("user_low_id").asLong(), hi = edge.path("user_high_id").asLong();
            if (!accounts.get(lo).role().equals("USER") || !accounts.get(hi).role().equals("USER")) continue;
            graph.computeIfAbsent(lo, ignored -> new HashSet<>()).add(hi);
            graph.computeIfAbsent(hi, ignored -> new HashSet<>()).add(lo);
        }
        return accounts.values().stream().filter(account -> !account.deleted() && account.role().equals("USER"))
                .map(account -> {
                    User user = account.user();
                    Set<Long> direct = graph.getOrDefault(user.getId(), Set.of());
                    Set<Long> reachable = new HashSet<>(direct);
                    for (long friend : direct) reachable.addAll(graph.getOrDefault(friend, Set.of()));
                    reachable.remove(user.getId());
                    String names = String.join(", ", reachable.stream().map(id -> accounts.get(id).user().getUsername())
                            .map(username -> "@" + username).sorted().toList());
                    return new FriendStatRecord(user.getId(), user.getUsername(), user.getFullName(), account.createdAt(),
                            user.isLocked(), direct.size(), reachable.size(), names);
                }).toList();
    }

    @Override
    public List<UserActivityRecord> getUserActivityRecords(LocalDate from, LocalDate to) {
        if (snapshot.isMissingNode()) return List.of();
        var period = new Period(from == null ? LocalDate.of(1900, 1, 1) : from,
                to == null ? LocalDate.of(9999, 12, 31) : to);
        if (period.equals(activityPeriod)) return activity;
        activityPeriod = period;
        activity = List.of();
        long generation = ++activityGeneration;
        new SwingWorker<List<UserActivityRecord>, Void>() {
            @Override
            protected List<UserActivityRecord> doInBackground() throws IOException {
                var response = tcp.request("ADMIN_ACTIVITY", Map.of("from", period.from().toString(),
                        "to", period.to().toString()));
                return rows(response.path("rows")).map(row -> new UserActivityRecord(row.path("id").asLong(),
                        text(row, "username"), text(row, "full_name"), timestamp(row, "created_at"),
                        row.path("is_locked").asBoolean(), row.path("deleted").asBoolean(),
                        row.path("opens").asInt(), row.path("direct").asInt(), row.path("groups").asInt())).toList();
            }

            @Override
            protected void done() {
                if (activityGeneration != generation) return;
                try {
                    activity = get();
                    notifyListeners();
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                } catch (ExecutionException ex) {
                    onStatus.accept(ex.getCause().getMessage());
                }
            }
        }.execute();
        return activity;
    }

    @Override
    public int[] getMonthlyDistinctAppOpeningUsers(int year) {
        int[] counts = new int[12];
        for (JsonNode row : snapshot.path("monthlyActivity")) {
            if (row.path("year").asInt() == year) counts[row.path("month").asInt() - 1] = row.path("count").asInt();
        }
        return counts;
    }

    private static java.util.stream.Stream<JsonNode> rows(JsonNode array) {
        return StreamSupport.stream(array.spliterator(), false);
    }

    private static Account account(JsonNode row) {
        String birth = row.path("date_of_birth").asText(null);
        String gender = switch (text(row, "gender")) {
            case "MALE" -> "Nam";
            case "FEMALE" -> "Nữ";
            default -> "Khác";
        };
        LocalDateTime createdAt = timestamp(row, "created_at");
        return new Account(user(row.path("id").asLong(), text(row, "username"), text(row, "full_name"),
                text(row, "address"), birth == null ? null : LocalDate.parse(birth), gender, text(row, "email"),
                createdAt.toLocalDate(), row.path("online").asBoolean(), row.path("is_locked").asBoolean()),
                createdAt, text(row, "role"), row.path("deleted").asBoolean());
    }

    private static User user(long id, String username, String fullName, String address, LocalDate birth,
                             String gender, String email, LocalDate createdAt, boolean online, boolean locked) {
        return new User(id, username, fullName, address, birth, gender, email, createdAt, online, locked);
    }

    private static String text(JsonNode row, String field) { return row.path(field).asText(""); }

    private static LocalDateTime timestamp(JsonNode row, String field) {
        String value = row.path(field).asText(null);
        return value == null ? null : LocalDateTime.parse(value.replace(' ', 'T'));
    }
}
