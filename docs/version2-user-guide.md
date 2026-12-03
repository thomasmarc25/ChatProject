# Version 2 User setup and demo

## PostgreSQL

Use Java 21, Maven and PostgreSQL 15 or newer. Run commands from the repository root
with PostgreSQL's `createdb` and `psql` on PATH.

```powershell
createdb -h 127.0.0.1 -p 5432 -U postgres -E UTF8 chatproject_v2_demo
psql -h 127.0.0.1 -p 5432 -U postgres -d chatproject_v2_demo -v ON_ERROR_STOP=1 -f script/01_schema.sql -f script/02_seed.sql -f script/05_version2_client_requests.sql
```

For an existing database, run only `05_version2_client_requests.sql` against it. It
adds nullable request IDs and unique indexes. It can be rerun. Keep existing data
and apply the seed script only to an empty demo database after the base schema.

## Build and start

```powershell
mvn -f src/chat-server/pom.xml clean verify
mvn -f src/chat-user/pom.xml clean install
mvn -f src/chat-admin/pom.xml clean verify
```

In the server terminal, set the PostgreSQL settings and start the TCP server.

```powershell
$env:CHAT_DB_URL = 'jdbc:postgresql://127.0.0.1:5432/chatproject_v2_demo'
$env:CHAT_DB_USERNAME = 'postgres'
$dbPassword = Read-Host 'PostgreSQL password' -AsSecureString
$env:CHAT_DB_PASSWORD = [System.Net.NetworkCredential]::new('', $dbPassword).Password
$env:CHAT_TCP_HOST = '127.0.0.1'
$env:CHAT_TCP_PORT = '9090'
& "$env:JAVA_HOME/bin/java.exe" -jar src/chat-server/target/chat-server-1.0.0-SNAPSHOT.jar
```

Start two Swing clients in separate terminals.

```powershell
$env:CHAT_SERVER_HOST = '127.0.0.1'
$env:CHAT_SERVER_PORT = '9090'
mvn -f src/chat-user/pom.xml exec:java
```

Use `nguyenvanan`, `tranthibich` and `lehoangnam` with the test-only password
`UserDemo#2026`. The first two accounts are already friends. The `--user=<name>`
argument fills the username on the login form. Keep this plaintext TCP demo on
loopback. Remote deployment requires authenticated transport for login credentials,
session tokens and the public-key directory.

The User client authenticates using the PBKDF2 hashes in the shared schema.
A persistent authenticated TCP connection and server heartbeats determine presence.
Short-lived command sockets use a server-issued token associated with that
connection. The server derives every command's actor from that session. Requests
from Swing access PostgreSQL through Spring Boot. The account management screens,
the integrated Admin preview and the final teammate-owned login/presence integration
are separate from this demo contract.

## Walkthrough

- In **Tìm kiếm**, find a user by username or full name and send an invitation.
  Use **Yêu cầu kết bạn** on the recipient to accept or decline. **Bạn bè**
  supports name and username filtering, **Trực tuyến**, unfriend and block.
  Open chat or create a group with the selected username.
- Sign B out, send a private message as A and then open A's conversation as B.
  In **Tìm tin**, search the current private chat or all private history.
  **Đi tới tin nhắn** opens the result by its message ID. Click message bubbles
  and use **Ẩn/Xóa** for selected messages, or use **Chi tiết → Xóa lịch sử
  trò chuyện**. The other participant retains their view.
- Create a group with at least one other username. Active members can rename
  and add users. Group admins can promote and remove members. At least one
  active admin must remain. Receive group updates through the regular history
  refresh and reopen the group to see persisted messages.
- Have each group member sign in on their device so their public key is
  registered before an admin enables encryption or adds them to an encrypted
  group. Fresh groups are the recommended demo for encryption. Version 1 seed
  ciphertext and synthetic envelopes have no live private keys.

## Group key handling

The Swing client creates an RSA key pair and stores its private key locally in a file
protected with PBKDF2 and AES-GCM using the login password. The default location is
`.chatsystem/keys` under the user's home directory. Set `CHAT_CLIENT_KEY_DIR` to
use a different directory or separate demo devices. The key file belongs to the
server endpoint and username combination. A new device key needs a fresh group
key version. Password reset and key recovery are outside this User slice.

The client applying the group change wraps a new AES-256 group key with RSA-OAEP using SHA-256 and
MGF1-SHA256 for each registered active device key. The server checks the version
and exact recipient set before atomically saving the membership change and the
envelopes. A removed member loses access to group history and receives no envelope
for the next version. Swing uses AES-GCM with the group ID, version and sender ID
as authenticated data. Messages sent before encryption keep their original format.
The server acts as the trusted public-key directory. [Java cryptography API](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/javax/crypto/Cipher.html)

## LLM composition

Set these variables in the server process. Use an OpenAI-compatible Chat Completions
endpoint and a model available at that endpoint. [Chat Completions API](https://developers.openai.com/api/reference/resources/chat/subresources/completions/methods/create)

| Variable | Value |
| --- | --- |
| `CHAT_LLM_ENDPOINT` | Full endpoint URL, for example `https://api.openai.com/v1/chat/completions` or a local provider's `http://127.0.0.1:<port>/v1/chat/completions`. |
| `CHAT_LLM_MODEL` | Provider model ID or local alias. |
| `CHAT_LLM_API_KEY` | Bearer key from the provider. Local providers may leave it unset. |

Open **Chi tiết → Gợi ý soạn tin bằng LLM**. Select part of the draft first for a
rewrite, or enter a prompt in the dialog. Only the content in the dialog is sent
with the selected mode. Edit the result and click **Đưa vào ô soạn tin**. Use
**Gửi** in the chat when ready.

## Repeat verification

Use separate fresh seeded test databases for each non-LLM test below. Both checks
modify the seed data of the database connected to the test server.

```powershell
python script/verify-v2.py --port 9090 --llm unset
```

To check HTTP success, a provider error and a timeout, run the loopback fixture
in a separate terminal and configure a test server with the endpoint
`http://127.0.0.1:19098/v1/chat/completions` and model `verify-v2`.

```powershell
python script/verify-v2.py --port 19098 --serve-llm-fixture
python script/verify-v2.py --port 9090 --only-llm --llm fixture
```

With a real provider configured, run
`python script/verify-v2.py --port 9090 --only-llm --llm real`.

For the Swing end-to-end check, leave the fixture running, use the fresh Swing test
database and a test key directory, then compile and run the harness from a desktop
session. The commands below use the default Maven local repository.

```powershell
$cache = Join-Path $env:USERPROFILE '.m2/repository'
$runtime = @('src/chat-user/target/classes', "$cache/com/formdev/flatlaf/3.7.2/flatlaf-3.7.2.jar")
foreach ($jar in @('core', 'annotations', 'databind')) {
    $runtime += "$cache/com/fasterxml/jackson/core/jackson-$jar/2.18.3/jackson-$jar-2.18.3.jar"
}
$classPath = $runtime -join ';'
New-Item -ItemType Directory -Force 'src/chat-user/target/swing-check' | Out-Null
$env:CHAT_CLIENT_KEY_DIR = Join-Path (Resolve-Path 'src/chat-user/target') 'swing-check/keys'
& "$env:JAVA_HOME/bin/javac.exe" --release 21 -encoding UTF-8 -cp $classPath -d src/chat-user/target/swing-check script/VerifyV2Swing.java
& "$env:JAVA_HOME/bin/java.exe" -cp "src/chat-user/target/swing-check;$classPath" com.chatsystem.user.VerifyV2Swing 9090
```

Take the `SWING_GROUP_ID` from the harness output. For the two encrypted messages
in that group, the PostgreSQL query below must return two rows with all three
boolean columns true and two distinct key versions.

```sql
SELECT key_version, content IS NULL AS no_plaintext,
       octet_length(ciphertext) > 16 AS has_ciphertext,
       octet_length(nonce) = 12 AS valid_nonce
FROM group_messages
WHERE group_id = :group_id AND key_version IS NOT NULL
ORDER BY key_version, id;
```

With the same Swing test database and key directory, supply the printed group ID as a
second argument to `VerifyV2Swing` to exercise encrypted rejoining, stale key plans,
and the people-search actions.
