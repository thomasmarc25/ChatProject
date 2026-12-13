# Final Project verification

Source is the five-page **Final Project 2026 — Hệ thống chat** course brief.
The two local PDF copies are byte-for-byte identical, SHA-256
`EAFC317912073FD4E1307F1EA69D776F54B2469CBB44A1CB670268ACD220DDEA`.
The matrix uses page numbers from the brief.

## Verification references

- **SF** means `script/VerifyFinalSwing.java` using the packaged Swing client, real TCP and PostgreSQL.
- **AF** means the Admin filter and sort part of SF.
- **SV** means `script/VerifyV2Swing.java` with fresh PostgreSQL fixtures.
- **TF** means `script/verify-final.py` using real TCP and a loopback SMTP server.
- **TV** means `script/verify-v2.py` using real TCP and an optional HTTP fixture.
- **SQL** means `script/04_verify.sql`, `script/verify_person1.sql`, and the encrypted-message and envelope queries below.

A test path with Swing exercises the normal Swing entry point and the
PostgreSQL-backed server. A TCP-only result identifies cases whose delivery or
authorization was exercised at the protocol boundary.

## Administrator requirements, page 2

| Code | PDF page | Requirement | Runtime path | Test | Result |
| --- | --- | --- | --- | --- | --- |
| A1 | 2 | Live account list and controls | UserManagementPanel → TcpAdminRepository → AdminService.snapshot | SF displays active rows and live status; TF inspects the snapshot | Swing/TCP |
| A1a | 2 | Name, username and status filters, name/date sorting | UserManagementPanel.applyFiltersAndSort | AF applies username and lock filters and reverses date order | Swing |
| A1b | 2 | Add, update and delete | UserFormDialog → ADMIN_CREATE_USER, ADMIN_UPDATE_USER, ADMIN_DELETE_USER | SF saves, edits and deletes through the dialogs. TF checks soft delete, logout history and concurrent attempts to delete the last two group administrators | Swing/TCP |
| A1c | 2 | Lock and unlock | UserManagementPanel → ADMIN_LOCK_USER | SF unlocks an account locked via the spam screen; TF rejects the revoked session and locked login | Swing/TCP |
| A1d | 2 | Update password | PasswordUpdateDialog → ADMIN_UPDATE_PASSWORD | SF checks that the previous session is revoked and signs in with the new password; TF also checks the previous password and PostgreSQL logout time | Swing/TCP |
| A1e | 2 | Per-user login history | UserLoginHistoryDialog → ADMIN_SNAPSHOT | SF opens the populated dialog; TF checks a real login ID and logout timestamp | Swing/TCP |
| A1f | 2 | Direct friends | UserFriendsDialog → ADMIN_SNAPSHOT | SF opens the direct friends dialog for a seeded account | Swing |
| A2 | 2 | Chronological login list with time, username and name | LoginHistoryPanel → ADMIN_SNAPSHOT | SF opens the login list and finds the deleted user's retained entry; AF reverses the chronological order | Swing |
| A3 | 2 | Chat group list | ChatGroupManagementPanel → ADMIN_SNAPSHOT | SF finds a newly created encrypted group | Swing |
| A3a | 2 | Sort groups by name or creation time | ChatGroupManagementPanel.applyFiltersAndSort | AF switches name and creation sorting | Swing |
| A3b | 2 | Filter groups by name | ChatGroupManagementPanel.applyFiltersAndSort | AF reduces the visible list to the newly created group | Swing |
| A3c | 2 | View a group's members | GroupMembersDialog → ADMIN_SNAPSHOT | SF opens the roster and finds the second member | Swing |
| A3d | 2 | View a group's Admins | GroupMembersDialog → ADMIN_SNAPSHOT | SF opens the Admin-only roster; TF verifies succession after soft deletion | Swing/TCP |
| A4 | 2 | View spam reports | SpamReportPanel → ADMIN_SNAPSHOT | SF opens a live report and verifies the received-message snapshot; TF checks actor and snapshot | Swing/TCP |
| A4a | 2 | Sort spam by time or username | SpamReportPanel.applyFiltersAndSort | AF reverses time and username ordering independently on the live reports table | Swing |
| A4b | 2 | Filter spam by time | SpamReportPanel.applyFiltersAndSort | AF excludes a new report using an earlier date range | Swing |
| A4c | 2 | Filter spam by reported username | SpamReportPanel.applyFiltersAndSort | AF isolates the new report by username | Swing |
| A4d | 2 | Lock a reported account | SpamReportPanel → ADMIN_LOCK_REPORTED_USER | SF locks the reported User from the live list; TF confirms report resolution, closed login and invalidated token | Swing/TCP |
| A5 | 2 | List new registrations in a date range | NewUserRegistrationPanel → ADMIN_SNAPSHOT | SF finds a UI-created account; AF verifies the February seeded range | Swing |
| A5a | 2 | Sort registrations by name or creation time | NewUserRegistrationPanel.applyFiltersAndSort | AF switches name and creation sorting | Swing |
| A5b | 2 | Filter registrations by name | NewUserRegistrationPanel.applyFiltersAndSort | AF finds the historical soft-deleted registration | Swing |
| A6 | 2 | Monthly registration chart for selected year | RegistrationChartPanel → ADMIN_SNAPSHOT | SF verifies a populated 12-month chart and an empty year; SQL checks year boundaries and month totals | Swing/SQL |
| A7 | 2 | Direct and distinct one- or two-hop friend counts | FriendStatisticsPanel → TcpAdminRepository.getFriendStatistics | SF opens the live table; SQL asserts three direct and five distinct reachable friends for the seeded account | Swing/SQL |
| A7a | 2 | Sort friend statistics by name or creation time | FriendStatisticsPanel.applyFiltersAndSort | AF switches name and creation sorting | Swing |
| A7b | 2 | Filter friend statistics by name | FriendStatisticsPanel.applyFiltersAndSort | AF isolates the seeded username | Swing |
| A7c | 2 | Compare direct friend count =, <, > | FriendStatisticsPanel.applyFiltersAndSort | AF exercises all three numeric comparisons | Swing |
| A8 | 2 | Period activity summaries for opens, recipients and groups | UserActivityPanel → ADMIN_ACTIVITY | SF loads the period view; TF checks March and invalid ranges; SQL verifies deduplication | Swing/TCP/SQL |
| A8a | 2 | Sort activity by name or creation time | UserActivityPanel.applyFiltersAndSort | AF switches name and creation sorting | Swing |
| A8b | 2 | Filter activity by name | UserActivityPanel.applyFiltersAndSort | AF isolates the seeded username | Swing |
| A8c | 2 | Compare activity metric =, <, > | UserActivityPanel.applyFiltersAndSort | AF exercises open-count comparisons; SQL reference query 9B covers operators for all three metrics | Swing |
| A9 | 2 | Monthly active users chart for selected year | ActivityChartPanel → AdminService.snapshot | SF uses a populated year and an empty year; SQL verifies distinct users and zero months | Swing/SQL |

## User requirements, page 3

| Code | PDF page | Requirement | Runtime path | Test | Result |
| --- | --- | --- | --- | --- | --- |
| U1 | 3 | Register | MockLoginFrame / AccountPanel → REGISTER | SF registers from Swing and rejects invalid email; TF also rejects a duplicate username | Swing/TCP |
| U2 | 3 | Update account | AccountPanel → GET_PROFILE / UPDATE_PROFILE | SF edits and reopens; TF rejects invalid dates, cross-account edits and a role change | Swing/TCP |
| U3 | 3 | Random reset password sent by email | MockLoginFrame → FORGOT_PASSWORD → SmtpPasswordResetMailSender | TF verifies delivered MIME, temporary-password login, rejection of old password and rollback on SMTP failure | SMTP loopback |
| U4 | 3 | Change own password | AccountPanel → CHANGE_PASSWORD and GroupCrypto | SF rejects the wrong password and reopens encrypted history with the new password | Swing/TCP |
| U5 | 3 | Sign in | MockLoginFrame → AuthService / ATTACH_PRESENCE | SF signs in as User and Admin; TV checks invalid and locked credentials; TF checks session records | Swing/TCP |
| U6 | 3 | Friends directory | PeoplePanel → LIST_FRIENDS | SV and TV exercise accepted friendship persistence | Swing/TCP |
| U6a | 3 | Filter friends by name and see presence | PeoplePanel → LIST_FRIENDS | SV inspects the live Friends view; TV changes a friend's online state | Swing/TCP |
| U6b | 3 | Find a person by name and send a request | PeoplePanel → SEARCH_PEOPLE / SEND_FRIEND_REQUEST | SV searches and sends; TV checks name, case-insensitive username and simultaneous invitations | Swing/TCP |
| U6c | 3 | Unfriend | PeoplePanel → UNFRIEND | SV unlinks an accepted friend and reopens the workspace; TV verifies both sides | Swing/TCP |
| U6d | 3 | Block, unfriend and prevent repeat invitation | PeoplePanel → BLOCK_USER | SV blocks from search; TV verifies friendship removal, hidden results, and denied invitations or messages | Swing/TCP |
| U7 | 3 | Received friend requests | FriendRequestsPanel → LIST_FRIEND_REQUESTS | SV opens the live inbox and TV checks receiver scoping | Swing/TCP |
| U7a | 3 | List and filter received requests by name | FriendRequestsPanel | SV checks the live received list and name filter | Swing |
| U7b | 3 | Accept or reject a request | FriendRequestsPanel → RESPOND_FRIEND_REQUEST | SV accepts and declines; TV rejects a third-party response and a repeated acceptance | Swing/TCP |
| U8 | 3 | Filter online friends, open chat and create a group | PeoplePanel / ChatPanel | SV exercises the online filter, chat and group creation from a selected friend | Swing |
| U9 | 3 | Find people by name or username, respect block, open chat/group | PeoplePanel → SEARCH_PEOPLE / OPEN_DIRECT / CREATE_GROUP | SV sends the first direct message and creates a group from search before the invitation is accepted; TV checks denied chat and sends after blocking | Swing/TCP |
| U10 | 3 | Report unwanted direct message | ChatPanel → REPORT_SPAM → SpamReportService | SF submits a report seen by Admin; TF rejects an outsider's report and stores the original message | Swing/TCP |
| U11 | 3 | Private chat | ChatPanel → DirectMessageService | SF and SV send messages and inspect the stored transcript | Swing/TCP |
| U11a | 3 | Online delivery in real time | ChatPanel → WAIT_DIRECT_ACTIVITY | SF observes a message in an already-open recipient chat without interacting; TF checks the event cursor | Swing/TCP |
| U11b | 3 | Offline delivery | ChatPanel → SEND_DIRECT_MESSAGE / GET_DIRECT_MESSAGES | SV sends while the recipient is signed out; TV verifies persistence and retry deduplication | Swing/TCP |
| U11c | 3 | View history | ChatPanel → GET_DIRECT_MESSAGES | SV opens and reopens persisted history | Swing |
| U11d | 3 | Clear chat history | ChatPanel → HIDE_DIRECT_MESSAGES | SV clears the whole chat and confirms the other participant retains their transcript | Swing/TCP |
| U11e | 3 | Hide one or several messages | MessageListPanel → HIDE_DIRECT_MESSAGES | SV multi-selects and hides; TV rejects IDs outside the chosen conversation | Swing/TCP |
| U11f | 3 | Search within one chat and jump | ChatPanel → SEARCH_DIRECT_MESSAGES | SV jumps by exact ID among duplicate message texts | Swing |
| U11g | 3 | Search all private history and jump | ChatPanel → SEARCH_DIRECT_MESSAGES | SV opens a result in a different conversation; TV checks visibility and multiple peers | Swing/TCP |
| U11h | 3 | LLM rewrite and suggestions | ChatPanel → COMPOSE_SUGGESTION → CompositionService | SV verifies selected draft text and editable insertion; TV exercises unconfigured service, HTTP 429 and timeout; the same TCP endpoint received a real SmolLM2 response via llama.cpp b12942 | Swing fixture and real local model |
| U12 | 3 | Group chat | ChatPanel / GroupDialogs → GroupsService | SV creates and reopens persistent groups | Swing/TCP |
| U12a | 3 | Create with at least one other username | GroupDialogs → CREATE_GROUP | SV creates with a friend; TV rejects empty, unknown and duplicate members | Swing/TCP |
| U12b | 3 | Rename | GroupDialogs → RENAME_GROUP | SV renames; TV verifies the new name in persisted history | Swing/TCP |
| U12c | 3 | Add members | GroupDialogs → CHANGE_GROUP_MEMBERSHIP | SV adds and re-adds users; TV rejects duplicate membership | Swing/TCP |
| U12d | 3 | Grant group Admin | GroupDialogs → PROMOTE_GROUP_MEMBER | SV promotes; TV denies promotion by an ordinary member | Swing/TCP |
| U12e | 3 | Only group Admin can remove members | GroupDialogs → CHANGE_GROUP_MEMBERSHIP | SV removes after promotion; TV denies ordinary member removal and last-Admin removal | Swing/TCP |
| U12f | 3 | Group messaging and history | ChatPanel → SEND_GROUP_MESSAGE / GET_GROUP_HISTORY | SV sends and reopens; TV checks no duplicates and denies a nonmember | Swing/TCP |
| U12g | 3 | Group encryption | GroupCrypto / GroupChatClient → GroupsService | SV checks outsider denial, rotation, removal and encrypted rejoin; SQL checks NULL plaintext and no next-version envelope for the removed user; SF changes password and decrypts again | Swing/TCP/SQL |

## Technical and submission requirements, pages 4–5

| Code | PDF position and requirement | Evidence | Status |
| --- | --- | --- | --- |
| T1 | p. 4, general, Git and an individual commit history | `git log`, merge parents, `git/commits-phuc.png` and `git/commits-trong.png` | Local history verified |
| T2 | p. 4, general and Version 2, source for both subsystems | `src/chat-user`, `src/chat-admin`, `src/chat-server`; three Maven builds | Verified |
| T3 | p. 4, general and Version 2, database creation scripts | `script/01_schema.sql`, seed and migration; fresh initialization and existing data test | Verified |
| T4 | p. 4, archive structure | Source tree, release output and evidence directories are present | Local release ZIP prepared. Formal course submission pending. |
| T5 | p. 4, Version 1, UI, schema, evidence and report | [Version 1 checklist](version1-submission-checklist.md) and the existing `report.docx` | Historical deliverables retained |
| T6 | p. 4, Version 2, at least two executable JARs and one configuration file | `script/build-release.ps1`, `release/chat-user.jar`, `release/chat-admin.jar`, `release/chat-server.jar` and `release/chatproject.properties` | Built and both desktop login windows observed with `java -jar` |
| T7 | pp. 4–5, Version 2 report, group identity, assignment list and contributions totaling 100 | Version 1 report and Git history supply earlier evidence | Final student confirmation and contribution percentages pending |
| T8 | pp. 4–5, Version 2 report, standout features, system and database design | [Architecture below](#architecture) and [database design](database-design.md) | Documented |
| T9 | p. 5, illustrated usage instructions | [User walkthrough](version2-user-guide.md) and [Admin walkthrough](admin-run-guide.md) | Documented with running Swing captures |
| T10 | p. 5, GitHub reference | [ChatProject](https://github.com/thomasmarc25/ChatProject) | Repository identified, local merge only |
| T11 | p. 5, YouTube demo link | User and Admin walkthroughs and local captures | Publication pending |
| T12 | p. 5, self-assessment on supplied template | No self-assessment template was supplied with the located brief | Student submission pending |

## Architecture

The Swing entry points share a newline-delimited JSON TCP client. Spring Boot
authenticates against PostgreSQL, records login and app-open history, and binds
presence to a heartbeat channel. Each data request derives the actor from the
session token. Admin requests also check the current account role. Direct
messages are committed before the TCP activity notification is sent. Administrative
locking and deletion close the target account's login history and revoke its
sessions. Group members receive individually wrapped keys. The database sees
the ciphertext, nonce and key version for encrypted messages.

## Commands and test evidence

The final build used Temurin 21.0.13.1, Maven 3.10.1 and PostgreSQL 17.
PostgreSQL ran in a separate data directory on loopback port 55472. The SQL,
TCP, Swing, SMTP and LLM checks used independent test databases where the
fixtures modify state.

```powershell
git fetch origin
git merge origin/main
mvn --batch-mode -ntp -f src/chat-user/pom.xml clean install
mvn --batch-mode -ntp -f src/chat-server/pom.xml clean verify
mvn --batch-mode -ntp -f src/chat-admin/pom.xml clean verify
.\script\build-release.ps1
python script/verify-v2.py --port 19112 --llm unset
python script/verify-final.py --port 19113 --smtp-port 19099
python script/verify-v2.py --port 19114 --only-llm --llm fixture
python script/verify-v2.py --port 19117 --only-llm --llm real
javac --release 21 -encoding UTF-8 -cp release/chat-admin.jar -d $check script/VerifyFinalSwing.java
java -cp "$check;release/chat-admin.jar" com.chatsystem.user.VerifyFinalSwing 19115 $captures
git diff --check
git status --short --branch
git log --graph --oneline
```

The TCP SMTP harness reads the seeded test passwords from its process
environment. Set `CHAT_TEST_USER_PASSWORD` and `CHAT_TEST_ADMIN_PASSWORD` before
running the test harnesses. Use the dedicated fixture configuration described
in [the demo guide](version2-user-guide.md).

For the Swing Version 2 checks, compile `script/VerifyV2Swing.java` with Java 21
and the User runtime classpath, then run `com.chatsystem.user.VerifyV2Swing
19114`. Run it again with the group ID from its output for the encrypted-rejoin
and stale-plan cases. The first run already clears the private history. A
standalone `--clear-history` run needs its own fresh fixture.

SQL checks applied `01_schema.sql`, `02_seed.sql`, then `05_version2_client_requests.sql`
to the isolated databases. Applying `05` to seeded data and rerunning it retained
all baseline rows. Both `04_verify.sql` and `verify_person1.sql` passed. The ten reference query groups in `03_admin_queries.sql` also ran, including activity metric comparisons. The
Spring unit suite reported 20 tests, zero errors and zero failures.

```sql
SELECT key_version, content IS NULL AS no_plaintext,
       octet_length(ciphertext) > 16 AS has_ciphertext,
       octet_length(nonce) = 12 AS valid_nonce
FROM group_messages
WHERE group_id = :group_id AND key_version IS NOT NULL
ORDER BY key_version;

SELECT e.key_version, count(*) FILTER (WHERE k.user_id = :removed_user_id) AS removed_member_envelopes
FROM group_key_envelopes e
JOIN user_public_keys k ON k.id = e.user_public_key_id
WHERE e.group_id = :group_id
GROUP BY e.key_version
ORDER BY e.key_version;
```

For the isolated Swing run, encrypted messages at versions 1 and 2 passed all
three storage checks. The removed member had one envelope at version 1 and
zero at version 2. Rejoining created version 3 and a new envelope.

## External coverage

- SMTP delivery and rollback were verified on loopback. An external mailbox,
  provider credentials and provider TLS setup were outside the available configuration.
- Real model inference passed with [llama.cpp b12942](https://github.com/ggml-org/llama.cpp/releases/tag/b12942) and [SmolLM2-135M-Instruct Q4_K_M](https://huggingface.co/bartowski/SmolLM2-135M-Instruct-GGUF). A hosted provider account was unavailable.
- School submission requires the students to confirm contribution percentages
  and complete the self-assessment and video publication.
