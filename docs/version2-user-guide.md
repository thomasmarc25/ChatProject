# Version 2 demo and verification

## Database

Use PostgreSQL 15 or newer. In a PowerShell session with `createdb` and `psql` on
the path, create a separate database for seeded demonstrations or write tests.

```powershell
createdb -h 127.0.0.1 -U postgres -E UTF8 chatproject_demo
psql -h 127.0.0.1 -U postgres -d chatproject_demo -v ON_ERROR_STOP=1 -f script/01_schema.sql
psql -h 127.0.0.1 -U postgres -d chatproject_demo -v ON_ERROR_STOP=1 -f script/02_seed.sql
psql -h 127.0.0.1 -U postgres -d chatproject_demo -v ON_ERROR_STOP=1 -f script/05_version2_client_requests.sql
```

For an existing Version 1 database, apply only `05_version2_client_requests.sql`.
It keeps data and can be applied again. Seed data is optional, intended for
disposable databases, and described in [the seed file](../script/02_seed.sql).

## Run the release

Build from the root with Temurin JDK 21 or a compatible JDK 21 distribution
and Maven. Set `JAVA_HOME` to the JDK used by Maven.

```powershell
.\script\build-release.ps1
Set-Location release
```

Edit `chatproject.properties` with the connection URL and PostgreSQL user for
your own installation. On the server, set `CHAT_DB_PASSWORD` from the local
runtime environment when your database requires a password. Use the same
`CHAT_TCP_HOST` and `CHAT_TCP_PORT` on both desktops.

Run the following in separate terminals from `release`.

```powershell
java -jar chat-server.jar --spring.config.additional-location=file:./chatproject.properties
java -jar chat-user.jar
java -jar chat-admin.jar
```

The User JAR opens account registration, password recovery and User sign-in.
The Admin JAR also opens sign-in and routes Admin and User accounts by the
server-returned role. The normal entry points require account credentials. The
`--preview` option on the Admin JAR opens the historical UI preview.

For a seeded demo, use `nguyenvanan` and `tranthibich` as friends,
`lehoangnam` as a third User, and `admin` for the management application. Read
the test-only credentials from the comments in `script/02_seed.sql`. Credentials
for a real database or mail account belong in the runtime configuration.

## User walkthrough

1. Register from **Đăng ký tài khoản**, sign in, and edit the profile under
   **Cài đặt → Thông tin cá nhân**. Use **Đổi mật khẩu** and sign in again.
2. Open **Tìm kiếm** to search by username or full name, then invite someone
   or open chat and send a first message. Use **Yêu cầu kết bạn** to accept or reject an invitation.
   In **Bạn bè**, filter by name or **Trực tuyến**, unfriend or block someone.
3. Open the same chat in two User windows and send from one to the other.
   The recipient receives the update in the open window. Sign the recipient
   out, send again, and reopen the conversation after signing in.
4. Use **Tìm tin** for current-chat or all private history. **Đi tới tin nhắn**
   opens the selected message by ID. Select and hide individual bubbles or
   clear the conversation under **Chi tiết**. Hiding applies to the signed-in
   viewer.
5. From **Chi tiết → Báo cáo spam**, report an incoming private message.
   The server saves the latest visible incoming message as evidence. The
   report appears under the Admin **Báo cáo spam** screen.
6. Under **Nhóm chat**, create a group with at least one other username.
   Current members can rename and add members, while a group Admin can promote
   or remove members. Check permissions by signing in as a group member and
   as an account outside the group.
7. Before enabling group encryption, have every member sign in on the device
   they will use for the demo. Use a fresh group. The historical encrypted
   seed records do not have matching private keys on this installation.

![User direct chat](../screenshots/version2-final/user-live-chat.png)

## Group encryption

Each Swing installation stores a local RSA private key encrypted with
PBKDF2 and AES-GCM. Override the default key directory through
`CHAT_CLIENT_KEY_DIR` when setting up separate demo devices. An ordinary
self-service password change re-encrypts the open device key before the new
password is used on the next sign-in.

For a membership change, the initiating device wraps a new AES-256 key using
RSA-OAEP with SHA-256 and MGF1-SHA256. The server verifies the current membership,
version and exact recipient set before committing the update. The removed
member cannot fetch group history, and receives no new key envelope. The server
blocks encrypted sends using an obsolete version. New messages use AES-GCM with
the group ID, key version and sender ID as authenticated data.

If the old local password is unavailable after an email or Admin reset, the
existing key file still requires that password. With a new key directory or
device, sign in to register a new device key and have a group Admin rotate the
group key. Previously encrypted messages require their original device keys.
Use the sample TCP configuration on loopback. The application does not terminate TLS.

## LLM and SMTP

Set these variables in the TCP server process. A local OpenAI-compatible provider
can omit the bearer token.

| Variable | Value |
| --- | --- |
| `CHAT_LLM_ENDPOINT` | Complete Chat Completions URL ending in `/v1/chat/completions` |
| `CHAT_LLM_MODEL` | Model name or alias supported by the provider |
| `CHAT_LLM_API_KEY` | Bearer token when the provider requires one |
| `CHAT_SMTP_HOST`, `CHAT_SMTP_PORT` | SMTP endpoint |
| `CHAT_SMTP_FROM` | Authorized sender address |
| `CHAT_SMTP_USERNAME`, `CHAT_SMTP_PASSWORD` | SMTP credentials if required |
| `CHAT_SMTP_AUTH`, `CHAT_SMTP_STARTTLS`, `CHAT_SMTP_SSL` | Transport settings matching the provider |

In a private or group conversation, open **Chi tiết → Gợi ý soạn tin bằng LLM**.
Enter a prompt or select part of the existing draft for a rewrite, then place
the edited result into the composer. Sending the message remains a separate action.

Use **Quên mật khẩu** on the login screen to request a new random password at
the registered address. A failed email delivery leaves the old password usable.

## Reproduce verification

See the [requirement matrix](final-project-verification.md) for the exact tests.
Use separate fresh seeded databases for the write-heavy TCP, Swing and SMTP runs.

To run the SMTP regression, configure the TCP test server with
`CHAT_SMTP_HOST=127.0.0.1`, `CHAT_SMTP_PORT=19099`, `CHAT_SMTP_AUTH=false` and
`CHAT_SMTP_STARTTLS=false`. Start the TCP server on port 19113, then execute
`python script/verify-final.py --port 19113 --smtp-port 19099`. The Python
harness starts and stops its own loopback SMTP fixture.

For the LLM HTTP fixture, run
`python script/verify-v2.py --port 19098 --serve-llm-fixture`. Configure the
TCP test server with `CHAT_LLM_ENDPOINT=http://127.0.0.1:19098/v1/chat/completions`
and `CHAT_LLM_MODEL=verify-v2`, then run the fixture-only check against that server.
