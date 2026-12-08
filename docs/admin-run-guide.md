# Admin demo

Build the release and start the TCP server using the
[shared configuration](version2-user-guide.md). Start the Admin desktop with
`java -jar chat-admin.jar` and use an Admin account. The login route and each
Admin request check the role on the server.

1. **Quản lý người dùng** filters accounts by name, username, lock state or
   presence. Sort by name or creation date. Add an account with an initial
   password. Use **Sửa** to update it and **Thao tác** for lock/unlock, password
   update, deletion, per-user login history and direct friends.
2. **Lịch sử đăng nhập** shows authenticated sessions, newest or oldest first.
   Each row includes the account, login time and logout time when available.
3. **Quản lý nhóm chat** shows persisted groups. Filter by name and use the two
   row actions for current members and current group Admins.
4. **Báo cáo spam** filters stored reports by date and reported username. Open
   a report to see its original message snapshot. Locking the reported account
   resolves that report and ends the user's sessions. Use account management
   to unlock it.
5. **Người dùng đăng ký mới** shows the selected date range and accepts name
   and sort filters. Historical registrations include soft-deleted accounts.
6. **Biểu đồ đăng ký mới** displays the selected year's 12 registration counts.
7. **Thống kê bạn bè** displays direct and distinct one- or two-hop counts.
   Use a name filter, order and a direct-friend count comparison.
8. **Người dùng hoạt động** displays the selected period's app opens, distinct
   direct recipients and groups messaged. Use a name filter, order and metric
   comparison.
9. **Biểu đồ hoạt động** displays distinct app-opening users per month for the
   selected year.

Use **Làm mới dữ liệu** to pull the latest data while staying on the same page.
The tabs under **Cá nhân** share the signed-in Swing client and TCP session.
Soft deletes retain login, message, group and registration history.

![Live Admin account list](../screenshots/version2-final/admin-users.png)

![Live Admin group list](../screenshots/version2-final/admin-groups.png)

![Admin active-user chart](../screenshots/version2-final/admin-activity.png)
