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

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface AdminRepository {
    default boolean isLive() { return false; }

    default void refresh() {}

    void addDataChangeListener(Runnable listener);

    List<User> getUsers();

    Optional<User> findUserById(long id);

    LocalDateTime getExactCreatedAtForUser(User user);

    User addUser(String username, String fullName, String address, LocalDate dateOfBirth,
                 String gender, String email, String password);

    void updateUser(long id, String username, String fullName, String address, LocalDate dateOfBirth,
                    String gender, String email);

    void setLocked(long id, boolean locked);

    void setReportedUserLocked(long reportId, boolean locked);

    void deleteUser(long id);

    void setPassword(long id, String password);

    List<LoginRecord> getLoginHistoryForUser(long id);

    List<LoginRecord> getAllLoginHistory();

    List<UserFriendRecord> getDirectFriendsForUser(long id);

    List<ChatGroupRecord> getChatGroups();

    List<GroupMemberRecord> getCurrentMembersForGroup(long id);

    List<GroupMemberRecord> getCurrentAdminsForGroup(long id);

    List<SpamReportRecord> getSpamReports();

    List<RegistrationRecord> getRegistrationRecords();

    int[] getMonthlyRegistrationCounts(int year);

    List<FriendStatRecord> getFriendStatistics();

    List<UserActivityRecord> getUserActivityRecords(LocalDate from, LocalDate to);

    int[] getMonthlyDistinctAppOpeningUsers(int year);

    default int getTotalCount() { return getUsers().size(); }

    default int getActiveOnlineCount() {
        return (int) getUsers().stream().filter(user -> user.isOnline() && !user.isLocked()).count();
    }

    default int getOfflineCount() { return getTotalCount() - getActiveOnlineCount() - getLockedCount(); }

    default int getLockedCount() { return (int) getUsers().stream().filter(User::isLocked).count(); }
}
