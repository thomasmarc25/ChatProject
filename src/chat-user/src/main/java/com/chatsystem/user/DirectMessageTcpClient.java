package com.chatsystem.user;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.security.GeneralSecurityException;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Regular TCP socket + UTF-8 JSON client communicating with the Spring Boot server.
 * Carries an opaque server-issued {@code sessionToken} after real login; unauthenticated
 * preview/demo instances carry {@code null} and cannot invoke protected server operations.
 */
public final class DirectMessageTcpClient implements AutoCloseable {

    public static final String DEFAULT_HOST = "127.0.0.1";
    public static final int DEFAULT_PORT = 9090;
    private static final int CONNECT_TIMEOUT_MS = 2_500;
    private static final int READ_TIMEOUT_MS = 5_000;
    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter TIME_ONLY = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("dd/MM HH:mm");

    public record DirectMessagePayload(
            long id,
            String senderUsername,
            String senderFullName,
            String receiverUsername,
            String content,
            String sentAt
    ) {
        public ChatData.Message toChatMessage(String viewerUsername) {
            boolean outgoing = senderUsername != null && senderUsername.equalsIgnoreCase(viewerUsername);
            return new ChatData.Message("db-" + id, content, formatDisplayTime(sentAt), outgoing);
        }
    }

    public record RegisteredAccountPayload(
            long id,
            String username,
            String fullName,
            String email,
            String address,
            String dateOfBirth,
            String gender,
            String role,
            String createdAt
    ) {
    }

    public record AuthenticatedAccountPayload(
            String sessionToken,
            long id,
            String username,
            String fullName,
            String email,
            String address,
            String dateOfBirth,
            String gender,
            String role,
            String createdAt
    ) {
    }

    public record AppOpenEventPayload(
            long id,
            String launchId,
            long userId,
            String openedAt,
            boolean created
    ) {
    }

    public record FriendPresencePayload(
            long userId,
            String username,
            String fullName,
            boolean online
    ) {
    }

    /**
     * Persistent TCP presence channel sending {@code ATTACH_PRESENCE} followed by periodic
     * {@code HEARTBEAT} frames. Closing this channel (or terminating the client process)
     * closes the underlying socket so the server immediately ends that session's presence.
     */
    public final class PresenceConnection implements AutoCloseable {
        private static final long HEARTBEAT_INTERVAL_MS = 5_000L;

        private final String token;
        private final AtomicBoolean closed = new AtomicBoolean(false);
        private final CountDownLatch attachedLatch = new CountDownLatch(1);
        private volatile boolean attached;
        private volatile Socket activeSocket;
        private final Thread worker;

        private PresenceConnection(String token) {
            this.token = token;
            this.worker = new Thread(this::runLoop, "chat-presence-" + endpoint());
            this.worker.setDaemon(true);
            this.worker.start();
        }

        public boolean isAttached() {
            return attached && !closed.get();
        }

        public boolean awaitAttached(long timeoutMs) throws InterruptedException {
            return attachedLatch.await(timeoutMs, TimeUnit.MILLISECONDS) && attached;
        }

        private void runLoop() {
            try (Socket socket = new Socket()) {
                this.activeSocket = socket;
                socket.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MS);
                socket.setSoTimeout(READ_TIMEOUT_MS);

                BufferedWriter writer = new BufferedWriter(
                        new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
                BufferedReader reader = new BufferedReader(
                        new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));

                Map<String, Object> attachReq = new LinkedHashMap<>();
                attachReq.put("type", "ATTACH_PRESENCE");
                attachReq.put("sessionToken", token);
                writer.write(objectMapper.writeValueAsString(attachReq));
                writer.newLine();
                writer.flush();

                String attachLine = reader.readLine();
                if (attachLine == null || !objectMapper.readTree(attachLine).path("ok").asBoolean(false)) {
                    return;
                }
                this.attached = true;
                this.attachedLatch.countDown();

                while (!closed.get() && !socket.isClosed()) {
                    try {
                        Thread.sleep(HEARTBEAT_INTERVAL_MS);
                    } catch (InterruptedException ex) {
                        break;
                    }
                    if (closed.get() || socket.isClosed()) {
                        break;
                    }
                    Map<String, Object> hbReq = new LinkedHashMap<>();
                    hbReq.put("type", "HEARTBEAT");
                    hbReq.put("sessionToken", token);
                    writer.write(objectMapper.writeValueAsString(hbReq));
                    writer.newLine();
                    writer.flush();

                    String hbResp = reader.readLine();
                    if (hbResp == null || !objectMapper.readTree(hbResp).path("ok").asBoolean(false)) {
                        break;
                    }
                }
            } catch (IOException ignored) {
                // Socket closed or server unavailable
            } finally {
                this.attached = false;
                this.attachedLatch.countDown();
                this.activeSocket = null;
            }
        }

        @Override
        public void close() {
            if (!closed.compareAndSet(false, true)) {
                return;
            }
            this.attached = false;
            Socket socket = this.activeSocket;
            if (socket != null) {
                try {
                    socket.close();
                } catch (IOException ignored) {
                    // Best-effort close
                }
            }
            this.worker.interrupt();
        }
    }

    private final String host;
    private final int port;
    private final String launchId;
    private volatile String sessionToken;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private GroupChatClient groups;
    private PresenceConnection standalonePresence;

    record Login(UserSessionProfile profile, DirectMessageTcpClient client) {}

    public DirectMessageTcpClient(String host, int port) {
        this(host, port, null, AppLaunchContext.currentLaunchId());
    }

    public DirectMessageTcpClient(String host, int port, String sessionToken) {
        this(host, port, sessionToken, AppLaunchContext.currentLaunchId());
    }

    public DirectMessageTcpClient(String host, int port, String sessionToken, String launchId) {
        this.host = (host == null || host.isBlank()) ? DEFAULT_HOST : host.strip();
        this.port = port > 0 ? port : DEFAULT_PORT;
        this.sessionToken = (sessionToken == null || sessionToken.isBlank()) ? null : sessionToken.strip();
        this.launchId = (launchId == null || launchId.isBlank()) ? AppLaunchContext.currentLaunchId() : launchId.strip();
    }

    public static DirectMessageTcpClient fromEnvironment() {
        return forEndpoint(null, -1);
    }

    public static DirectMessageTcpClient forEndpoint(String host, int port) {
        if (host != null && !host.isBlank() && port > 0) return new DirectMessageTcpClient(host, port);
        Properties configuration = new Properties();
        Path file = Path.of(System.getProperty("chatsystem.config", "chatproject.properties"));
        if (Files.exists(file)) {
            try (var reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                configuration.load(reader);
            } catch (IOException ex) {
                throw new IllegalStateException("Không thể đọc tệp cấu hình ChatSystem.", ex);
            }
        }
        if (host == null || host.isBlank()) {
            host = setting("chatsystem.server.host", "CHAT_SERVER_HOST", "CHAT_TCP_HOST", configuration, DEFAULT_HOST);
        }
        if (port <= 0) {
            String raw = setting("chatsystem.server.port", "CHAT_SERVER_PORT", "CHAT_TCP_PORT",
                    configuration, Integer.toString(DEFAULT_PORT));
            try {
                port = Integer.parseInt(raw.strip());
                if (port < 1 || port > 65535) throw new NumberFormatException();
            } catch (NumberFormatException ex) {
                throw new IllegalArgumentException("Cổng TCP trong tệp cấu hình không hợp lệ.", ex);
            }
        }
        return new DirectMessageTcpClient(host, port);
    }

    private static String setting(String property, String override, String shared, Properties config, String fallback) {
        for (String value : new String[]{System.getProperty(property), System.getenv(override),
                System.getenv(shared), config.getProperty(shared)}) {
            if (value != null && !value.isBlank()) return value.strip();
        }
        return fallback;
    }

    public DirectMessageTcpClient withSessionToken(String token) {
        return new DirectMessageTcpClient(this.host, this.port, token, this.launchId);
    }

    public DirectMessageTcpClient withoutSession() {
        return new DirectMessageTcpClient(this.host, this.port, null, this.launchId);
    }

    public DirectMessageTcpClient withLaunchId(String customLaunchId) {
        return new DirectMessageTcpClient(this.host, this.port, this.sessionToken, customLaunchId);
    }

    public String launchId() {
        return this.launchId;
    }

    public boolean isAuthenticated() {
        String token = this.sessionToken;
        return token != null && !token.isBlank();
    }

    public String sessionToken() {
        return this.sessionToken;
    }

    public String endpoint() {
        return host + ":" + port;
    }

    public RegisteredAccountPayload registerAccount(
            String username,
            String fullName,
            String email,
            String password,
            String confirmPassword,
            String address,
            String dateOfBirth,
            String gender
    ) throws IOException {
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("type", "REGISTER");
        req.put("username", username);
        req.put("fullName", fullName);
        req.put("email", email);
        req.put("password", password);
        req.put("confirmPassword", confirmPassword);
        if (address != null && !address.isBlank()) {
            req.put("address", address);
        }
        if (dateOfBirth != null && !dateOfBirth.isBlank()) {
            req.put("dateOfBirth", dateOfBirth);
        }
        if (gender != null && !gender.isBlank()) {
            req.put("gender", gender);
        }

        JsonNode resp = sendJsonRequest(req);
        if (!resp.path("ok").asBoolean(false)) {
            String err = resp.path("error").asText("Máy chủ từ chối yêu cầu đăng ký tài khoản.");
            throw new IOException(err);
        }
        JsonNode user = resp.path("user");
        if (user.isMissingNode() || user.isNull()) {
            throw new IOException("Phản hồi từ máy chủ thiếu thông tin tài khoản vừa tạo.");
        }
        return parseRegisteredUser(user);
    }

    public AuthenticatedAccountPayload login(String username, String password) throws IOException {
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("type", "LOGIN");
        req.put("username", username);
        req.put("password", password);
        req.put("launchId", this.launchId);

        JsonNode resp = sendJsonRequest(req);
        if (!resp.path("ok").asBoolean(false)) {
            String err = resp.path("error").asText("Đăng nhập thất bại.");
            throw new IOException(err);
        }
        String token = resp.path("sessionToken").asText("");
        JsonNode user = resp.path("user");
        if (token.isBlank() || user.isMissingNode() || user.isNull()) {
            throw new IOException("Phản hồi đăng nhập từ máy chủ không đầy đủ.");
        }
        RegisteredAccountPayload parsed = parseRegisteredUser(user);
        return new AuthenticatedAccountPayload(
                token,
                parsed.id(),
                parsed.username(),
                parsed.fullName(),
                parsed.email(),
                parsed.address(),
                parsed.dateOfBirth(),
                parsed.gender(),
                parsed.role(),
                parsed.createdAt()
        );
    }

    public RegisteredAccountPayload validateSession() throws IOException {
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("type", "VALIDATE_SESSION");
        attachSessionToken(req);

        JsonNode resp = sendJsonRequest(req);
        if (!resp.path("ok").asBoolean(false)) {
            String err = resp.path("error").asText("Phiên đăng nhập chưa được xác thực.");
            throw new IOException(err);
        }
        JsonNode user = resp.path("user");
        if (user.isMissingNode() || user.isNull()) {
            throw new IOException("Phản hồi kiểm tra phiên thiếu thông tin người dùng.");
        }
        return parseRegisteredUser(user);
    }

    public AppOpenEventPayload recordAppOpen() throws IOException {
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("type", "RECORD_APP_OPEN");
        attachSessionToken(req);
        req.put("launchId", this.launchId);

        JsonNode resp = sendJsonRequest(req);
        if (!resp.path("ok").asBoolean(false)) {
            String err = resp.path("error").asText("Không thể ghi nhận sự kiện mở ứng dụng.");
            throw new IOException(err);
        }
        JsonNode event = resp.path("event");
        if (event.isMissingNode() || event.isNull()) {
            throw new IOException("Phản hồi ghi nhận mở ứng dụng thiếu dữ liệu sự kiện.");
        }
        return new AppOpenEventPayload(
                event.path("id").asLong(),
                event.path("launchId").asText(this.launchId),
                event.path("userId").asLong(),
                event.path("openedAt").asText(""),
                resp.path("created").asBoolean(event.path("created").asBoolean(false))
        );
    }

    public RegisteredAccountPayload verifyAdminAccess() throws IOException {
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("type", "ADMIN_VERIFY_ACCESS");
        attachSessionToken(req);

        JsonNode resp = sendJsonRequest(req);
        if (!resp.path("ok").asBoolean(false)) {
            String err = resp.path("error").asText("Bạn không có quyền quản trị viên để thực hiện thao tác này.");
            throw new IOException(err);
        }
        JsonNode user = resp.path("user");
        if (user.isMissingNode() || user.isNull()) {
            throw new IOException("Phản hồi xác thực quyền quản trị thiếu thông tin tài khoản.");
        }
        return parseRegisteredUser(user);
    }

    /**
     * Queries live server-side online presence for the given usernames (normalized lowercase keys).
     * Pass {@code null} or an empty collection to retrieve accepted friends' presence.
     * Intended for coordination with the Friends list UI.
     */
    public Map<String, Boolean> fetchPresence(Collection<String> usernames) throws IOException {
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("type", "GET_PRESENCE");
        attachSessionToken(req);
        if (usernames != null && !usernames.isEmpty()) {
            req.put("usernames", new ArrayList<>(usernames));
        }

        JsonNode resp = sendJsonRequest(req);
        if (!resp.path("ok").asBoolean(false)) {
            String err = resp.path("error").asText("Không thể lấy trạng thái trực tuyến từ máy chủ.");
            throw new IOException(err);
        }
        Map<String, Boolean> result = new LinkedHashMap<>();
        JsonNode presenceNode = resp.path("presence");
        if (presenceNode.isObject()) {
            var fields = presenceNode.fields();
            while (fields.hasNext()) {
                var entry = fields.next();
                result.put(entry.getKey(), entry.getValue().asBoolean(false));
            }
        }
        return result;
    }

    /**
     * Fetches the authenticated user's accepted friends along with live server-side online status.
     */
    public List<FriendPresencePayload> fetchFriendsPresence() throws IOException {
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("type", "GET_FRIENDS_PRESENCE");
        attachSessionToken(req);

        JsonNode resp = sendJsonRequest(req);
        if (!resp.path("ok").asBoolean(false)) {
            String err = resp.path("error").asText("Không thể lấy trạng thái trực tuyến danh sách bạn bè.");
            throw new IOException(err);
        }
        List<FriendPresencePayload> result = new ArrayList<>();
        JsonNode arr = resp.path("friends");
        if (arr.isArray()) {
            for (JsonNode item : arr) {
                result.add(new FriendPresencePayload(
                        item.path("userId").asLong(),
                        item.path("username").asText(""),
                        item.path("fullName").asText(""),
                        item.path("online").asBoolean(false)
                ));
            }
        }
        return result;
    }

    /**
     * Opens a background live TCP presence channel for the current authenticated session.
     * Returns {@code null} if this client does not hold a server session token.
     */
    public PresenceConnection openPresenceChannel() {
        String token = this.sessionToken;
        if (token == null || token.isBlank()) {
            return null;
        }
        return new PresenceConnection(token);
    }

    public void logout() throws IOException {
        String token = this.sessionToken;
        this.sessionToken = null;
        if (token == null || token.isBlank()) {
            return;
        }
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("type", "LOGOUT");
        req.put("sessionToken", token);
        sendJsonRequest(req);
    }

    /**
     * Loads the signed-in user's real profile from PostgreSQL via the authenticated TCP session.
     */
    public RegisteredAccountPayload fetchProfile() throws IOException {
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("type", "GET_PROFILE");
        attachSessionToken(req);

        JsonNode resp = sendJsonRequest(req);
        if (!resp.path("ok").asBoolean(false)) {
            String err = resp.path("error").asText("Không thể tải thông tin cá nhân từ máy chủ.");
            throw new IOException(err);
        }
        JsonNode user = resp.path("user");
        if (user.isMissingNode() || user.isNull()) {
            throw new IOException("Phản hồi tải hồ sơ từ máy chủ thiếu thông tin người dùng.");
        }
        return parseRegisteredUser(user);
    }

    /**
     * Updates ONLY the signed-in user's permitted profile fields in PostgreSQL via TCP.
     */
    public RegisteredAccountPayload updateProfile(
            String fullName,
            String email,
            String address,
            String dateOfBirth,
            String gender
    ) throws IOException {
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("type", "UPDATE_PROFILE");
        attachSessionToken(req);
        req.put("fullName", fullName);
        req.put("email", email);
        if (address != null && !address.isBlank()) {
            req.put("address", address);
        }
        if (dateOfBirth != null && !dateOfBirth.isBlank()) {
            req.put("dateOfBirth", dateOfBirth);
        }
        if (gender != null && !gender.isBlank()) {
            req.put("gender", gender);
        }

        JsonNode resp = sendJsonRequest(req);
        if (!resp.path("ok").asBoolean(false)) {
            String err = resp.path("error").asText("Không thể lưu thông tin cá nhân.");
            throw new IOException(err);
        }
        JsonNode user = resp.path("user");
        if (user.isMissingNode() || user.isNull()) {
            throw new IOException("Phản hồi cập nhật hồ sơ từ máy chủ thiếu thông tin người dùng.");
        }
        return parseRegisteredUser(user);
    }

    /**
     * Changes the signed-in user's password after server-side current-password verification.
     */
    public void changePassword(String currentPassword, String newPassword, String confirmNewPassword)
            throws IOException {
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("type", "CHANGE_PASSWORD");
        attachSessionToken(req);
        req.put("currentPassword", currentPassword);
        req.put("newPassword", newPassword);
        req.put("confirmNewPassword", confirmNewPassword);

        GroupCrypto.PasswordChange change = () -> {
            JsonNode resp = sendJsonRequest(req);
            if (!resp.path("ok").asBoolean(false)) {
                throw new IOException(resp.path("error").asText("Không thể đổi mật khẩu."));
            }
        };
        if (groups == null) {
            change.send();
        } else {
            char[] current = currentPassword.toCharArray();
            char[] next = newPassword.toCharArray();
            try {
                groups.changePassword(current, next, change);
            } finally {
                Arrays.fill(current, '\0');
                Arrays.fill(next, '\0');
            }
        }
    }

    /**
     * Triggers server-side random password generation and SMTP delivery to the registered email.
     * Uses a longer socket read timeout (15s) to accommodate external SMTP handshakes.
     */
    public String forgotPassword(String email) throws IOException {
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("type", "FORGOT_PASSWORD");
        req.put("email", email);

        JsonNode resp = sendJsonRequest(req, 15_000);
        if (!resp.path("ok").asBoolean(false)) {
            String err = resp.path("error").asText("Không thể khôi phục mật khẩu.");
            throw new IOException(err);
        }
        return resp.path("message").asText("Đã tạo mật khẩu mới và gửi đến địa chỉ email đã đăng ký.");
    }

    DirectMessageTcpClient prepareWorkspace(AuthenticatedAccountPayload payload, char[] password) {
        DirectMessageTcpClient client = withSessionToken(payload.sessionToken());
        client.groups = new GroupChatClient(client, payload.id());
        try {
            client.groups.register(payload.username(), password);
        } catch (IOException | GeneralSecurityException ex) {
            // Plain chat remains available when the local encrypted key cannot be unlocked.
        }
        return client;
    }

    Login login(String username, char[] password) throws IOException {
        AuthenticatedAccountPayload payload = login(username, new String(password));
        DirectMessageTcpClient client = prepareWorkspace(payload, password);
        client.standalonePresence = client.openPresenceChannel();
        return new Login(UserSessionProfile.fromAuthenticatedPayload(payload), client);
    }

    GroupChatClient groups() {
        return groups;
    }

    @Override
    public void close() {
        if (standalonePresence != null) standalonePresence.close();
        try {
            logout();
        } catch (IOException ignored) {
            // The presence connection also releases its session on disconnect.
        }
    }

    public JsonNode request(String type, Map<String, ?> fields) throws IOException {
        if (!isAuthenticated()) throw new IOException("Vui lòng đăng nhập lại để kết nối máy chủ.");
        Map<String, Object> payload = new LinkedHashMap<>(fields);
        payload.put("type", type);
        attachSessionToken(payload);
        int timeout = switch (type) {
            case "COMPOSE_SUGGESTION" -> 24_000;
            case "WAIT_DIRECT_ACTIVITY" -> 15_000;
            default -> READ_TIMEOUT_MS;
        };
        JsonNode response = sendJsonRequest(payload, timeout);
        if (!response.path("ok").asBoolean()) {
            throw new IOException(response.path("error").asText("Máy chủ từ chối yêu cầu."));
        }
        return response;
    }

    public DirectMessagePayload sendDirectMessage(String receiverUsername, String content, UUID requestId)
            throws IOException {
        JsonNode resp = request("SEND_DIRECT_MESSAGE", Map.of("receiverUsername", receiverUsername, "content", content,
                "requestId", requestId.toString()));
        JsonNode msg = resp.path("message");
        if (msg.isMissingNode() || msg.isNull()) {
            throw new IOException("Phản hồi từ máy chủ thiếu thông tin tin nhắn đã lưu.");
        }
        return parsePayload(msg);
    }

    public List<DirectMessagePayload> fetchDirectMessages(String peerUsername)
            throws IOException {
        JsonNode resp = request("GET_DIRECT_MESSAGES", Map.of("peerUsername", peerUsername));
        List<DirectMessagePayload> result = new ArrayList<>();
        JsonNode arr = resp.path("messages");
        if (arr.isArray()) {
            for (JsonNode item : arr) {
                result.add(parsePayload(item));
            }
        }
        return result;
    }

    private void attachSessionToken(Map<String, Object> req) {
        String token = this.sessionToken;
        if (token != null && !token.isBlank()) {
            req.put("sessionToken", token);
        }
    }

    private JsonNode sendJsonRequest(Map<String, Object> payload) throws IOException {
        return sendJsonRequest(payload, READ_TIMEOUT_MS);
    }

    private JsonNode sendJsonRequest(Map<String, Object> payload, int readTimeoutMs) throws IOException {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MS);
            socket.setSoTimeout(readTimeoutMs > 0 ? readTimeoutMs : READ_TIMEOUT_MS);

            BufferedWriter writer = new BufferedWriter(
                    new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));

            writer.write(objectMapper.writeValueAsString(payload));
            writer.newLine();
            writer.flush();

            String responseLine = reader.readLine();
            if (responseLine == null || responseLine.isBlank()) {
                throw new IOException("Máy chủ đóng kết nối trước khi gửi phản hồi.");
            }
            return objectMapper.readTree(responseLine);
        } catch (IOException ex) {
            if (ex.getMessage() != null && !ex.getMessage().isBlank() && ex.getMessage().contains("Máy chủ")) {
                throw ex;
            }
            throw new IOException("Không thể kết nối máy chủ TCP tại " + endpoint() + " (" + ex.getMessage() + ")", ex);
        }
    }

    private static RegisteredAccountPayload parseRegisteredUser(JsonNode user) {
        return new RegisteredAccountPayload(
                user.path("id").asLong(),
                user.path("username").asText(""),
                user.path("fullName").asText(""),
                user.path("email").asText(""),
                user.path("address").isNull() ? null : user.path("address").asText(null),
                user.path("dateOfBirth").isNull() ? null : user.path("dateOfBirth").asText(null),
                user.path("gender").asText("OTHER"),
                user.path("role").asText("USER"),
                user.path("createdAt").asText("")
        );
    }

    static DirectMessagePayload parsePayload(JsonNode node) {
        return new DirectMessagePayload(
                node.path("id").asLong(),
                node.path("senderUsername").asText(""),
                node.path("senderFullName").asText(""),
                node.path("receiverUsername").asText(""),
                node.path("content").asText(""),
                node.path("sentAt").asText("")
        );
    }

    static String formatDisplayTime(String isoSentAt) {
        if (isoSentAt == null || isoSentAt.isBlank()) {
            return "";
        }
        try {
            OffsetDateTime odt = OffsetDateTime.parse(isoSentAt).atZoneSameInstant(VN_ZONE).toOffsetDateTime();
            LocalDate today = LocalDate.now(VN_ZONE);
            return odt.toLocalDate().equals(today) ? odt.format(TIME_ONLY) : odt.format(DATE_TIME);
        } catch (Exception ignored) {
            return isoSentAt.length() >= 16 ? isoSentAt.substring(11, 16) : isoSentAt;
        }
    }
}
