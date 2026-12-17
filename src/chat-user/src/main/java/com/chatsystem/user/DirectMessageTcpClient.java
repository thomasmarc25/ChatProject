package com.chatsystem.user;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.awt.Color;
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
import java.util.function.Consumer;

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

    public record DirectConversationPayload(
            long peerUserId,
            String peerUsername,
            String peerFullName,
            long lastMessageId,
            String lastMessageContent,
            String lastMessageSentAt,
            boolean lastMessageOutgoing,
            boolean online
    ) {
        private static final Color[] AVATAR_PALETTE = {
                Ui.BLUE,
                new Color(0x7C3AED),
                new Color(0x0F766E),
                new Color(0xEA580C),
                new Color(0x0284C7),
                new Color(0x4F46E5),
                new Color(0x059669),
                new Color(0xDC2626)
        };

        public ChatData.Conversation toChatConversation() {
            String safeUsername = peerUsername == null ? "" : peerUsername.strip();
            String displayName = (peerFullName == null || peerFullName.isBlank()) ? safeUsername : peerFullName.strip();
            String safeContent = lastMessageContent == null ? "" : lastMessageContent.strip();
            String preview = safeContent.isEmpty()
                    ? "Chưa có tin nhắn"
                    : (lastMessageOutgoing ? "Bạn: " + safeContent : safeContent);
            return new ChatData.Conversation(
                    safeUsername,
                    displayName,
                    deriveInitial(displayName, safeUsername),
                    deriveAvatarColor(safeUsername),
                    preview,
                    formatDisplayTime(lastMessageSentAt),
                    online,
                    false,
                    false,
                    List.of()
            );
        }

        static String deriveInitial(String displayName, String fallbackUsername) {
            String source = (displayName != null && !displayName.isBlank()) ? displayName.strip() : fallbackUsername;
            if (source == null || source.isBlank()) {
                return "?";
            }
            String[] parts = source.split("\\s+");
            String token = parts[parts.length - 1];
            if (token.isEmpty()) {
                token = source;
            }
            return token.substring(0, 1).toUpperCase(java.util.Locale.ROOT);
        }

        static Color deriveAvatarColor(String username) {
            if (username == null || username.isBlank()) {
                return Ui.BLUE;
            }
            int hash = Math.abs(username.toLowerCase(java.util.Locale.ROOT).hashCode());
            return AVATAR_PALETTE[hash % AVATAR_PALETTE.length];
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

    public record AdminUserItemPayload(
            long id,
            String username,
            String fullName,
            String address,
            String dateOfBirth,
            String gender,
            String email,
            String role,
            boolean locked,
            boolean online,
            String accountStatus,
            String createdAt
    ) {
    }

    public record AdminUserListPayload(
            List<AdminUserItemPayload> users,
            int totalMatched,
            int systemTotal,
            int systemOnline,
            int systemOffline,
            int systemLocked,
            int page,
            int pageSize,
            int totalPages
    ) {
    }

    /**
     * Persistent full-duplex TCP channel sending {@code ATTACH_PRESENCE} followed by periodic
     * {@code HEARTBEAT} frames while continuously reading server-pushed events such as
     * {@code DIRECT_MESSAGE_RECEIVED}. Closing this channel (or terminating the client process)
     * closes the underlying socket so the server immediately ends that session's presence.
     */
    public final class PresenceConnection implements AutoCloseable {
        private static final long HEARTBEAT_INTERVAL_MS = 5_000L;
        private static final int LIVE_READ_TIMEOUT_MS = 15_000;

        private final String token;
        private final AtomicBoolean closed = new AtomicBoolean(false);
        private final CountDownLatch attachedLatch = new CountDownLatch(1);
        private final Object writeLock = new Object();
        private volatile boolean attached;
        private volatile Socket activeSocket;
        private volatile Thread heartbeatThread;
        private volatile Consumer<DirectMessagePayload> directMessageListener;
        private final Thread worker;

        private PresenceConnection(String token, Consumer<DirectMessagePayload> initialListener) {
            this.token = token;
            this.directMessageListener = initialListener;
            this.worker = new Thread(this::runLoop, "chat-presence-" + endpoint());
            this.worker.setDaemon(true);
            this.worker.start();
        }

        public void setDirectMessageListener(Consumer<DirectMessagePayload> listener) {
            this.directMessageListener = listener;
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
                writeFrame(writer, attachReq);

                String attachLine = reader.readLine();
                if (attachLine == null || !objectMapper.readTree(attachLine).path("ok").asBoolean(false)) {
                    return;
                }
                socket.setSoTimeout(LIVE_READ_TIMEOUT_MS);
                this.attached = true;
                this.attachedLatch.countDown();

                Thread hb = new Thread(() -> heartbeatLoop(socket, writer), "chat-presence-hb-" + endpoint());
                hb.setDaemon(true);
                this.heartbeatThread = hb;
                hb.start();

                String line;
                while (!closed.get() && !socket.isClosed() && (line = reader.readLine()) != null) {
                    if (line.isBlank()) {
                        continue;
                    }
                    JsonNode frame = objectMapper.readTree(line);
                    String type = frame.path("type").asText("");
                    if ("DIRECT_MESSAGE_RECEIVED".equals(type)) {
                        JsonNode msgNode = frame.path("message");
                        Consumer<DirectMessagePayload> listener = this.directMessageListener;
                        if (listener != null && !msgNode.isMissingNode() && !msgNode.isNull()) {
                            DirectMessagePayload payload = parsePayload(msgNode);
                            try {
                                listener.accept(payload);
                            } catch (Exception ignored) {
                                // Listener failures must never tear down the live presence socket
                            }
                        }
                    } else if ("HEARTBEAT_RESULT".equals(type) && !frame.path("ok").asBoolean(false)) {
                        break;
                    }
                }
            } catch (IOException ignored) {
                // Socket closed or server unavailable
            } finally {
                this.attached = false;
                this.attachedLatch.countDown();
                Thread hb = this.heartbeatThread;
                this.heartbeatThread = null;
                if (hb != null) {
                    hb.interrupt();
                }
                this.activeSocket = null;
            }
        }

        private void heartbeatLoop(Socket socket, BufferedWriter writer) {
            while (!closed.get() && !socket.isClosed()) {
                try {
                    Thread.sleep(HEARTBEAT_INTERVAL_MS);
                } catch (InterruptedException ex) {
                    break;
                }
                if (closed.get() || socket.isClosed()) {
                    break;
                }
                try {
                    Map<String, Object> hbReq = new LinkedHashMap<>();
                    hbReq.put("type", "HEARTBEAT");
                    hbReq.put("sessionToken", token);
                    writeFrame(writer, hbReq);
                } catch (IOException ex) {
                    break;
                }
            }
        }

        private void writeFrame(BufferedWriter writer, Map<String, Object> payload) throws IOException {
            String json = objectMapper.writeValueAsString(payload);
            synchronized (writeLock) {
                writer.write(json);
                writer.newLine();
                writer.flush();
            }
        }

        @Override
        public void close() {
            if (!closed.compareAndSet(false, true)) {
                return;
            }
            this.attached = false;
            Thread hb = this.heartbeatThread;
            if (hb != null) {
                hb.interrupt();
            }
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
     * Queries the Admin User Management directory from PostgreSQL via the Admin-only
     * TCP operation {@code ADMIN_LIST_USERS}, preserving search, account-status filter,
     * live presence filter, sorting, and pagination.
     */
    public AdminUserListPayload fetchAdminUsers(
            String search,
            String statusFilter,
            String presenceFilter,
            String sortBy,
            int page,
            int pageSize
    ) throws IOException {
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("type", "ADMIN_LIST_USERS");
        attachSessionToken(req);
        req.put("search", search == null ? "" : search.strip());
        req.put("statusFilter", (statusFilter == null || statusFilter.isBlank()) ? "ALL" : statusFilter);
        req.put("presenceFilter", (presenceFilter == null || presenceFilter.isBlank()) ? "ALL" : presenceFilter);
        req.put("sortBy", (sortBy == null || sortBy.isBlank()) ? "CREATED_ASC" : sortBy);
        req.put("page", Math.max(1, page));
        req.put("pageSize", pageSize > 0 ? pageSize : 10);

        JsonNode resp = sendJsonRequest(req);
        if (!resp.path("ok").asBoolean(false)) {
            String err = resp.path("error").asText("Không thể tải danh sách người dùng từ máy chủ.");
            throw new IOException(err);
        }
        List<AdminUserItemPayload> items = new ArrayList<>();
        JsonNode arr = resp.path("users");
        if (arr.isArray()) {
            for (JsonNode item : arr) {
                items.add(new AdminUserItemPayload(
                        item.path("id").asLong(),
                        item.path("username").asText(""),
                        item.path("fullName").asText(""),
                        item.path("address").isNull() ? "" : item.path("address").asText(""),
                        item.path("dateOfBirth").isNull() ? null : item.path("dateOfBirth").asText(null),
                        item.path("gender").asText("OTHER"),
                        item.path("email").asText(""),
                        item.path("role").asText("USER"),
                        item.path("locked").asBoolean(false),
                        item.path("online").asBoolean(false),
                        item.path("accountStatus").asText("ACTIVE"),
                        item.path("createdAt").asText("")
                ));
            }
        }
        return new AdminUserListPayload(
                items,
                resp.path("totalMatched").asInt(items.size()),
                resp.path("systemTotal").asInt(items.size()),
                resp.path("systemOnline").asInt(0),
                resp.path("systemOffline").asInt(0),
                resp.path("systemLocked").asInt(0),
                resp.path("page").asInt(1),
                resp.path("pageSize").asInt(pageSize > 0 ? pageSize : 10),
                resp.path("totalPages").asInt(1)
        );
    }

    /**
     * Creates a new user account in PostgreSQL via the Admin-only TCP operation
     * {@code ADMIN_CREATE_USER}, reusing server-side registration validation and PBKDF2 hashing.
     */
    public RegisteredAccountPayload createAdminUser(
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
        req.put("type", "ADMIN_CREATE_USER");
        attachSessionToken(req);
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
            String err = resp.path("error").asText("Máy chủ từ chối yêu cầu thêm người dùng mới.");
            throw new IOException(err);
        }
        JsonNode user = resp.path("user");
        if (user.isMissingNode() || user.isNull()) {
            throw new IOException("Phản hồi từ máy chủ thiếu thông tin tài khoản vừa tạo.");
        }
        return parseRegisteredUser(user);
    }

    /**
     * Updates permitted profile fields for a specific user account identified strictly by its
     * persistent database {@code userId} via the Admin-only TCP operation {@code ADMIN_UPDATE_USER}.
     */
    public RegisteredAccountPayload updateAdminUser(
            long userId,
            String fullName,
            String email,
            String address,
            String dateOfBirth,
            String gender
    ) throws IOException {
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("type", "ADMIN_UPDATE_USER");
        attachSessionToken(req);
        req.put("userId", userId);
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
            String err = resp.path("error").asText("Máy chủ từ chối yêu cầu cập nhật thông tin người dùng.");
            throw new IOException(err);
        }
        JsonNode user = resp.path("user");
        if (user.isMissingNode() || user.isNull()) {
            throw new IOException("Phản hồi từ máy chủ thiếu thông tin tài khoản đã cập nhật.");
        }
        return parseRegisteredUser(user);
    }

    public record AdminDeleteUserPayload(
            long userId,
            String username,
            String fullName,
            String email,
            String deletionMode,
            String deletedAt,
            String message
    ) {
    }

    /**
     * Soft-deletes a target user account identified strictly by its persistent database
     * {@code userId} via the Admin-only TCP operation {@code ADMIN_DELETE_USER}.
     * Returns clear Vietnamese error messages via {@link IOException} if deletion is restricted.
     */
    public AdminDeleteUserPayload deleteAdminUser(long userId) throws IOException {
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("type", "ADMIN_DELETE_USER");
        attachSessionToken(req);
        req.put("userId", userId);

        JsonNode resp = sendJsonRequest(req);
        if (!resp.path("ok").asBoolean(false)) {
            String err = resp.path("error").asText("Máy chủ từ chối yêu cầu xóa người dùng.");
            throw new IOException(err);
        }
        return new AdminDeleteUserPayload(
                resp.path("userId").asLong(userId),
                resp.path("username").asText(""),
                resp.path("fullName").asText(""),
                resp.path("email").asText(""),
                resp.path("deletionMode").asText("SOFT_DELETE"),
                resp.path("deletedAt").asText(""),
                resp.path("message").asText("Đã xóa mềm tài khoản người dùng.")
        );
    }

    public record AdminLockUserPayload(
            long userId,
            String username,
            String fullName,
            String email,
            boolean locked,
            String accountStatus,
            String updatedAt,
            String message
    ) {
    }

    /**
     * Persists the lock/unlock status ({@code users.is_locked}) for a specific user account
     * via the Admin-only TCP operation {@code ADMIN_SET_USER_LOCK}.
     */
    public AdminLockUserPayload setAdminUserLocked(long userId, boolean locked) throws IOException {
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("type", "ADMIN_SET_USER_LOCK");
        attachSessionToken(req);
        req.put("userId", userId);
        req.put("locked", locked);

        JsonNode resp = sendJsonRequest(req);
        if (!resp.path("ok").asBoolean(false)) {
            String err = resp.path("error").asText(
                    locked ? "Máy chủ từ chối yêu cầu khóa tài khoản."
                           : "Máy chủ từ chối yêu cầu mở khóa tài khoản."
            );
            throw new IOException(err);
        }
        boolean resultingLocked = resp.path("locked").asBoolean(locked);
        return new AdminLockUserPayload(
                resp.path("userId").asLong(userId),
                resp.path("username").asText(""),
                resp.path("fullName").asText(""),
                resp.path("email").asText(""),
                resultingLocked,
                resp.path("accountStatus").asText(resultingLocked ? "LOCKED" : "ACTIVE"),
                resp.path("updatedAt").asText(""),
                resp.path("message").asText(
                        resultingLocked ? "Đã khóa tài khoản người dùng." : "Đã mở khóa tài khoản người dùng."
                )
        );
    }

    /**
     * Updates {@code password_hash} for a specific user account via the Admin-only TCP operation
     * {@code ADMIN_UPDATE_PASSWORD}. Never logs or returns plaintext passwords or hashes.
     */
    public String updateAdminUserPassword(long userId, String newPassword, String confirmNewPassword)
            throws IOException {
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("type", "ADMIN_UPDATE_PASSWORD");
        attachSessionToken(req);
        req.put("userId", userId);
        req.put("newPassword", newPassword);
        req.put("confirmNewPassword", confirmNewPassword);

        JsonNode resp = sendJsonRequest(req);
        if (!resp.path("ok").asBoolean(false)) {
            String err = resp.path("error").asText("Máy chủ từ chối yêu cầu cập nhật mật khẩu.");
            throw new IOException(err);
        }
        return resp.path("message").asText("Đã cập nhật mật khẩu mới cho tài khoản người dùng.");
    }

    /**
     * Admin 1.5 ({@code ADMIN_RESET_PASSWORD}): requests the server to generate a random temporary
     * password, persist its PBKDF2 hash, and send it to the target user's registered email via SMTP.
     */
    public String resetAdminUserPassword(long userId) throws IOException {
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("type", "ADMIN_RESET_PASSWORD");
        attachSessionToken(req);
        req.put("userId", userId);

        JsonNode resp = sendJsonRequest(req);
        if (!resp.path("ok").asBoolean(false)) {
            String err = resp.path("error").asText("Máy chủ từ chối yêu cầu khởi tạo lại mật khẩu qua email.");
            throw new IOException(err);
        }
        return resp.path("message").asText("Đã khởi tạo mật khẩu ngẫu nhiên mới và gửi qua email cho người dùng.");
    }

    public record AdminLoginHistoryItemPayload(
            long loginId,
            long userId,
            String username,
            String fullName,
            String loginAt,
            String logoutAt,
            String ipAddress,
            boolean userSoftDeleted,
            String sessionNote
    ) {
    }

    public record AdminLoginHistoryListPayload(
            List<AdminLoginHistoryItemPayload> records,
            int totalMatched,
            int systemTotalLogins,
            int systemUniqueUsers,
            int systemOpenSessions
    ) {
    }

    /**
     * Fetches real {@code login_history} records from PostgreSQL via {@code ADMIN_LIST_LOGIN_HISTORY}.
     * Pass {@code userId == null} for the system-wide login history view, or a positive {@code userId}
     * to filter strictly to one selected account.
     */
    public AdminLoginHistoryListPayload fetchAdminLoginHistory(
            Long userId,
            String search,
            String fromDate,
            String toDate,
            String sortOrder
    ) throws IOException {
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("type", "ADMIN_LIST_LOGIN_HISTORY");
        attachSessionToken(req);
        if (userId != null) {
            req.put("userId", userId);
        }
        req.put("search", search == null ? "" : search);
        if (fromDate != null && !fromDate.isBlank()) {
            req.put("fromDate", fromDate.strip());
        }
        if (toDate != null && !toDate.isBlank()) {
            req.put("toDate", toDate.strip());
        }
        req.put("sortOrder", sortOrder == null || sortOrder.isBlank() ? "DESC" : sortOrder.strip());

        JsonNode resp = sendJsonRequest(req);
        if (!resp.path("ok").asBoolean(false)) {
            String err = resp.path("error").asText("Không thể tải lịch sử đăng nhập từ máy chủ.");
            throw new IOException(err);
        }
        List<AdminLoginHistoryItemPayload> items = new ArrayList<>();
        JsonNode arr = resp.path("records");
        if (arr.isArray()) {
            for (JsonNode item : arr) {
                items.add(new AdminLoginHistoryItemPayload(
                        item.path("loginId").asLong(),
                        item.path("userId").asLong(),
                        item.path("username").asText(""),
                        item.path("fullName").asText(""),
                        item.path("loginAt").isNull() ? null : item.path("loginAt").asText(null),
                        item.path("logoutAt").isNull() ? null : item.path("logoutAt").asText(null),
                        item.path("ipAddress").isNull() ? null : item.path("ipAddress").asText(null),
                        item.path("userSoftDeleted").asBoolean(false),
                        item.path("sessionNote").asText("")
                ));
            }
        }
        return new AdminLoginHistoryListPayload(
                items,
                resp.path("totalMatched").asInt(items.size()),
                resp.path("systemTotalLogins").asInt(items.size()),
                resp.path("systemUniqueUsers").asInt(0),
                resp.path("systemOpenSessions").asInt(0)
        );
    }

    public record AdminUserFriendPayload(
            long friendUserId,
            String friendUsername,
            String friendFullName,
            String friendEmail,
            boolean friendLocked,
            boolean friendOnline,
            String friendshipCreatedAt
    ) {
    }

    /**
     * Fetches accepted direct friendships ({@code friendships} table only, excluding soft-deleted
     * users and never including pending/rejected requests) for a selected user via
     * {@code ADMIN_LIST_USER_FRIENDS}.
     */
    public List<AdminUserFriendPayload> fetchAdminUserFriends(long userId) throws IOException {
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("type", "ADMIN_LIST_USER_FRIENDS");
        attachSessionToken(req);
        req.put("userId", userId);

        JsonNode resp = sendJsonRequest(req);
        if (!resp.path("ok").asBoolean(false)) {
            String err = resp.path("error").asText("Không thể tải danh sách bạn bè từ máy chủ.");
            throw new IOException(err);
        }
        List<AdminUserFriendPayload> result = new ArrayList<>();
        JsonNode arr = resp.path("friends");
        if (arr.isArray()) {
            for (JsonNode item : arr) {
                result.add(new AdminUserFriendPayload(
                        item.path("friendUserId").asLong(),
                        item.path("friendUsername").asText(""),
                        item.path("friendFullName").asText(""),
                        item.path("friendEmail").asText(""),
                        item.path("friendLocked").asBoolean(false),
                        item.path("friendOnline").asBoolean(false),
                        item.path("friendshipCreatedAt").asText("")
                ));
            }
        }
        return result;
    }

    public record AdminChatGroupItemPayload(
            long groupId,
            String groupName,
            long creatorUserId,
            String creatorUsername,
            String creatorFullName,
            boolean encrypted,
            int activeMemberCount,
            int activeAdminCount,
            int departedMemberCount,
            String createdAt
    ) {
    }

    public record AdminChatGroupListPayload(
            List<AdminChatGroupItemPayload> groups,
            int totalMatched,
            int systemTotalGroups,
            int systemEncryptedGroups,
            int systemStandardGroups,
            int systemActiveMemberships
    ) {
    }

    public record AdminGroupMemberPayload(
            long groupId,
            long userId,
            String username,
            String fullName,
            String email,
            String groupRole,
            String systemRole,
            boolean accountLocked,
            boolean online,
            String joinedAt
    ) {
    }

    /**
     * Fetches real chat groups from PostgreSQL via {@code ADMIN_LIST_CHAT_GROUPS}
     * (read-only Query 4A), preserving name filtering and sorting.
     */
    public AdminChatGroupListPayload fetchAdminChatGroups(String search, String sortBy) throws IOException {
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("type", "ADMIN_LIST_CHAT_GROUPS");
        attachSessionToken(req);
        req.put("search", search == null ? "" : search);
        req.put("sortBy", sortBy == null || sortBy.isBlank() ? "CREATED_ASC" : sortBy);

        JsonNode resp = sendJsonRequest(req);
        if (!resp.path("ok").asBoolean(false)) {
            String err = resp.path("error").asText("Không thể tải danh sách nhóm chat từ máy chủ.");
            throw new IOException(err);
        }
        List<AdminChatGroupItemPayload> groups = new ArrayList<>();
        JsonNode arr = resp.path("groups");
        if (arr.isArray()) {
            for (JsonNode item : arr) {
                groups.add(new AdminChatGroupItemPayload(
                        item.path("groupId").asLong(),
                        item.path("groupName").asText(""),
                        item.path("creatorUserId").asLong(),
                        item.path("creatorUsername").asText(""),
                        item.path("creatorFullName").asText(""),
                        item.path("encrypted").asBoolean(false),
                        item.path("activeMemberCount").asInt(0),
                        item.path("activeAdminCount").asInt(0),
                        item.path("departedMemberCount").asInt(0),
                        item.path("createdAt").asText("")
                ));
            }
        }
        return new AdminChatGroupListPayload(
                groups,
                resp.path("totalMatched").asInt(groups.size()),
                resp.path("systemTotalGroups").asInt(groups.size()),
                resp.path("systemEncryptedGroups").asInt(0),
                resp.path("systemStandardGroups").asInt(0),
                resp.path("systemActiveMemberships").asInt(0)
        );
    }

    /**
     * Fetches active members ({@code adminsOnly == false}, Query 4B) or active group admins
     * ({@code adminsOnly == true}, Query 4C) for a selected chat group via {@code ADMIN_LIST_GROUP_MEMBERS}.
     */
    public List<AdminGroupMemberPayload> fetchAdminGroupMembers(long groupId, boolean adminsOnly) throws IOException {
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("type", "ADMIN_LIST_GROUP_MEMBERS");
        attachSessionToken(req);
        req.put("groupId", groupId);
        req.put("adminsOnly", adminsOnly);

        JsonNode resp = sendJsonRequest(req);
        if (!resp.path("ok").asBoolean(false)) {
            String err = resp.path("error").asText("Không thể tải danh sách thành viên nhóm từ máy chủ.");
            throw new IOException(err);
        }
        List<AdminGroupMemberPayload> members = new ArrayList<>();
        JsonNode arr = resp.path("members");
        if (arr.isArray()) {
            for (JsonNode item : arr) {
                members.add(new AdminGroupMemberPayload(
                        item.path("groupId").asLong(groupId),
                        item.path("userId").asLong(),
                        item.path("username").asText(""),
                        item.path("fullName").asText(""),
                        item.path("email").asText(""),
                        item.path("groupRole").asText("MEMBER"),
                        item.path("systemRole").asText("USER"),
                        item.path("accountLocked").asBoolean(false),
                        item.path("online").asBoolean(false),
                        item.path("joinedAt").asText("")
                ));
            }
        }
        return members;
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
        return openPresenceChannel(null);
    }

    public PresenceConnection openPresenceChannel(Consumer<DirectMessagePayload> onDirectMessage) {
        String token = this.sessionToken;
        if (token == null || token.isBlank()) {
            return null;
        }
        return new PresenceConnection(token, onDirectMessage);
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

    /**
     * Fetches the authenticated user's persisted 1-to-1 direct conversations from PostgreSQL via TCP.
     * Ordered newest-activity-first, enriched with live server-side online status.
     */
    public List<DirectConversationPayload> fetchDirectConversations() throws IOException {
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("type", "GET_DIRECT_CONVERSATIONS");
        attachSessionToken(req);

        JsonNode resp = sendJsonRequest(req);
        if (!resp.path("ok").asBoolean(false)) {
            String err = resp.path("error").asText("Không thể tải danh sách cuộc trò chuyện từ máy chủ.");
            throw new IOException(err);
        }
        List<DirectConversationPayload> result = new ArrayList<>();
        JsonNode arr = resp.path("conversations");
        if (arr.isArray()) {
            for (JsonNode item : arr) {
                result.add(parseDirectConversation(item));
            }
        }
        return result;
    }

    /**
     * Requests the TCP server to validate and open a 1-to-1 private conversation with
     * {@code peerUsername} (including a first conversation absent from the current list).
     * Enforces server-side block, lock, and friendship messaging rules without writing
     * any placeholder message row.
     */
    public DirectConversationPayload openDirectConversation(String peerUsername) throws IOException {
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("type", "OPEN_DIRECT_CONVERSATION");
        attachSessionToken(req);
        req.put("peerUsername", peerUsername == null ? "" : peerUsername.strip().replace("@", ""));

        JsonNode resp = sendJsonRequest(req);
        if (!resp.path("ok").asBoolean(false)) {
            String err = resp.path("error").asText("Không thể mở cuộc trò chuyện riêng với người dùng này.");
            throw new IOException(err);
        }
        JsonNode conv = resp.path("conversation");
        if (conv.isMissingNode() || conv.isNull()) {
            throw new IOException("Phản hồi từ máy chủ thiếu thông tin cuộc trò chuyện.");
        }
        return parseDirectConversation(conv);
    }

    public record SpamReportPayload(
            long id,
            long reporterId,
            String reporterUsername,
            String reporterFullName,
            long reportedUserId,
            String reportedUsername,
            String reportedFullName,
            Long directMessageId,
            String reason,
            String messageSnapshot,
            String status,
            String createdAt
    ) {
    }

    /**
     * Submits a spam report to PostgreSQL via {@code SUBMIT_SPAM_REPORT}.
     * The server derives {@code reporter_id} strictly from the authenticated session token.
     */
    public SpamReportPayload submitSpamReport(
            String reportedUsername,
            Long directMessageId,
            String reason,
            String messageSnapshot
    ) throws IOException {
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("type", "SUBMIT_SPAM_REPORT");
        attachSessionToken(req);
        req.put("reportedUsername", reportedUsername);
        if (directMessageId != null && directMessageId > 0) {
            req.put("directMessageId", directMessageId);
        }
        req.put("reason", reason);
        if (messageSnapshot != null && !messageSnapshot.isBlank()) {
            req.put("messageSnapshot", messageSnapshot.strip());
        }

        JsonNode resp = sendJsonRequest(req);
        if (!resp.path("ok").asBoolean(false)) {
            String err = resp.path("error").asText("Máy chủ từ chối lưu báo cáo spam.");
            throw new IOException(err);
        }
        JsonNode r = resp.path("report");
        if (r.isMissingNode() || r.isNull()) {
            throw new IOException("Phản hồi từ máy chủ thiếu thông tin báo cáo spam đã lưu.");
        }
        Long dmId = (r.has("directMessageId") && !r.get("directMessageId").isNull())
                ? r.get("directMessageId").asLong()
                : null;
        return new SpamReportPayload(
                r.path("id").asLong(),
                r.path("reporterId").asLong(),
                r.path("reporterUsername").asText(""),
                r.path("reporterFullName").asText(""),
                r.path("reportedUserId").asLong(),
                r.path("reportedUsername").asText(""),
                r.path("reportedFullName").asText(""),
                dmId,
                r.path("reason").asText(""),
                r.path("messageSnapshot").isNull() ? null : r.path("messageSnapshot").asText(null),
                r.path("status").asText("PENDING"),
                r.path("createdAt").asText("")
        );
    }

    public record AdminSpamReportItemPayload(
            long reportId,
            String createdAtVn,
            long reporterUserId,
            String reporterUsername,
            String reporterFullName,
            String reporterEmail,
            long reportedUserId,
            String reportedUsername,
            String reportedFullName,
            String reportedEmail,
            boolean reportedUserLocked,
            boolean reportedUserSoftDeleted,
            Long directMessageId,
            String messageSentAtVn,
            String reason,
            String messageSnapshot,
            String status,
            String resolvedByUsername,
            String resolvedAtVn
    ) {
    }

    public record AdminSpamReportListPayload(
            List<AdminSpamReportItemPayload> reports,
            int totalMatched,
            int systemTotalReports,
            int systemPendingReports,
            int systemResolvedReports,
            int systemLockedReportedUsers
    ) {
    }

    /**
     * Admin-only query ({@code ADMIN_LIST_SPAM_REPORTS}) backed by Query 5 in
     * {@code script/03_admin_queries.sql}.
     */
    public AdminSpamReportListPayload fetchAdminSpamReports(
            String fromDate,
            String toDate,
            String reportedUsername,
            String sortBy
    ) throws IOException {
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("type", "ADMIN_LIST_SPAM_REPORTS");
        attachSessionToken(req);
        if (fromDate != null && !fromDate.isBlank()) {
            req.put("fromDate", fromDate.strip());
        }
        if (toDate != null && !toDate.isBlank()) {
            req.put("toDate", toDate.strip());
        }
        req.put("reportedUsername", reportedUsername == null ? "" : reportedUsername.strip());
        req.put("sortBy", (sortBy == null || sortBy.isBlank()) ? "TIME_DESC" : sortBy.strip());

        JsonNode resp = sendJsonRequest(req);
        if (!resp.path("ok").asBoolean(false)) {
            String err = resp.path("error").asText("Máy chủ từ chối tải danh sách báo cáo spam.");
            throw new IOException(err);
        }
        List<AdminSpamReportItemPayload> items = new ArrayList<>();
        JsonNode array = resp.path("reports");
        if (array.isArray()) {
            for (JsonNode item : array) {
                items.add(parseAdminSpamReportItem(item));
            }
        }
        return new AdminSpamReportListPayload(
                List.copyOf(items),
                resp.path("totalMatched").asInt(items.size()),
                resp.path("systemTotalReports").asInt(items.size()),
                resp.path("systemPendingReports").asInt(0),
                resp.path("systemResolvedReports").asInt(0),
                resp.path("systemLockedReportedUsers").asInt(0)
        );
    }

    /**
     * Admin-only detail lookup ({@code ADMIN_GET_SPAM_REPORT_DETAIL}) for one persisted report.
     */
    public AdminSpamReportItemPayload fetchAdminSpamReportDetail(long reportId) throws IOException {
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("type", "ADMIN_GET_SPAM_REPORT_DETAIL");
        attachSessionToken(req);
        req.put("reportId", reportId);

        JsonNode resp = sendJsonRequest(req);
        if (!resp.path("ok").asBoolean(false)) {
            String err = resp.path("error").asText("Máy chủ từ chối tải chi tiết báo cáo spam.");
            throw new IOException(err);
        }
        JsonNode report = resp.path("report");
        if (report.isMissingNode() || report.isNull()) {
            throw new IOException("Phản hồi từ máy chủ thiếu thông tin chi tiết báo cáo spam.");
        }
        return parseAdminSpamReportItem(report);
    }

    public record ResolvedSpamReportPayload(
            AdminSpamReportItemPayload report,
            boolean accountLockChanged,
            boolean reportedUserLocked,
            String message
    ) {
    }

    /**
     * Admin-only atomic resolution ({@code ADMIN_RESOLVE_SPAM_REPORT}) persisting
     * {@code spam_reports.status = 'RESOLVED'} and optionally locking or unlocking the
     * reported account via the shared server-side account-lock operation.
     *
     * @param reportId   primary key of the spam report to resolve
     * @param lockAction {@code "LOCK"}, {@code "UNLOCK"}, or {@code "NONE"}
     */
    public ResolvedSpamReportPayload resolveAdminSpamReport(long reportId, String lockAction) throws IOException {
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("type", "ADMIN_RESOLVE_SPAM_REPORT");
        attachSessionToken(req);
        req.put("reportId", reportId);
        req.put("lockAction", (lockAction == null || lockAction.isBlank()) ? "NONE" : lockAction.strip());

        JsonNode resp = sendJsonRequest(req);
        if (!resp.path("ok").asBoolean(false)) {
            String err = resp.path("error").asText("Máy chủ từ chối xử lý báo cáo spam.");
            throw new IOException(err);
        }
        JsonNode report = resp.path("report");
        if (report.isMissingNode() || report.isNull()) {
            throw new IOException("Phản hồi từ máy chủ thiếu thông tin báo cáo spam sau khi xử lý.");
        }
        return new ResolvedSpamReportPayload(
                parseAdminSpamReportItem(report),
                resp.path("accountLockChanged").asBoolean(false),
                resp.path("reportedUserLocked").asBoolean(false),
                resp.path("message").asText("Đã xử lý báo cáo spam thành công.")
        );
    }

    public record AdminNewRegistrationItemPayload(
            long userId,
            String username,
            String fullName,
            String email,
            String gender,
            String role,
            String createdAtVn,
            boolean locked,
            boolean softDeleted
    ) {
    }

    public record AdminNewRegistrationsPayload(
            List<AdminNewRegistrationItemPayload> records,
            int totalMatched,
            int systemTotalRegistrations,
            int matchedActiveCount,
            int matchedSoftDeletedCount
    ) {
    }

    /**
     * Admin-only query ({@code ADMIN_LIST_NEW_REGISTRATIONS}) backed by Query 6 in
     * {@code script/03_admin_queries.sql}.
     */
    public AdminNewRegistrationsPayload fetchAdminNewRegistrations(
            String fromDate,
            String toDate,
            String nameFilter,
            String sortBy
    ) throws IOException {
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("type", "ADMIN_LIST_NEW_REGISTRATIONS");
        attachSessionToken(req);
        if (fromDate != null && !fromDate.isBlank()) {
            req.put("fromDate", fromDate.strip());
        }
        if (toDate != null && !toDate.isBlank()) {
            req.put("toDate", toDate.strip());
        }
        req.put("nameFilter", nameFilter == null ? "" : nameFilter.strip());
        req.put("sortBy", (sortBy == null || sortBy.isBlank()) ? "CREATED_ASC" : sortBy.strip());

        JsonNode resp = sendJsonRequest(req);
        if (!resp.path("ok").asBoolean(false)) {
            String err = resp.path("error").asText("Máy chủ từ chối tải danh sách người dùng đăng ký mới.");
            throw new IOException(err);
        }
        List<AdminNewRegistrationItemPayload> items = new ArrayList<>();
        JsonNode array = resp.path("records");
        if (array.isArray()) {
            for (JsonNode item : array) {
                items.add(new AdminNewRegistrationItemPayload(
                        item.path("userId").asLong(),
                        item.path("username").asText(""),
                        item.path("fullName").asText(""),
                        item.path("email").asText(""),
                        item.path("gender").asText(""),
                        item.path("role").asText("USER"),
                        item.path("createdAtVn").asText(""),
                        item.path("locked").asBoolean(false),
                        item.path("softDeleted").asBoolean(false)
                ));
            }
        }
        return new AdminNewRegistrationsPayload(
                List.copyOf(items),
                resp.path("totalMatched").asInt(items.size()),
                resp.path("systemTotalRegistrations").asInt(items.size()),
                resp.path("matchedActiveCount").asInt(0),
                resp.path("matchedSoftDeletedCount").asInt(0)
        );
    }

    public record YearlyRegistrationChartPayload(
            int year,
            int[] monthlyCounts,
            int totalInYear,
            int peakMonthCount,
            int activeMonthsCount,
            int zeroMonthsCount
    ) {
    }

    /**
     * Admin-only query ({@code ADMIN_GET_YEARLY_REGISTRATION_CHART}) backed by Query 7
     * in {@code script/03_admin_queries.sql}. Always returns a 12-element array (months 1..12).
     */
    public YearlyRegistrationChartPayload fetchAdminYearlyRegistrationChart(int year) throws IOException {
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("type", "ADMIN_GET_YEARLY_REGISTRATION_CHART");
        attachSessionToken(req);
        req.put("year", year);

        JsonNode resp = sendJsonRequest(req);
        if (!resp.path("ok").asBoolean(false)) {
            String err = resp.path("error").asText("Máy chủ từ chối tải biểu đồ đăng ký theo năm.");
            throw new IOException(err);
        }
        int[] counts = new int[12];
        JsonNode months = resp.path("months");
        if (months.isArray()) {
            for (JsonNode item : months) {
                int m = item.path("month").asInt(0);
                if (m >= 1 && m <= 12) {
                    counts[m - 1] = Math.max(0, item.path("count").asInt(0));
                }
            }
        }
        return new YearlyRegistrationChartPayload(
                resp.path("year").asInt(year),
                counts,
                resp.path("totalInYear").asInt(0),
                resp.path("peakMonthCount").asInt(0),
                resp.path("activeMonthsCount").asInt(0),
                resp.path("zeroMonthsCount").asInt(12)
        );
    }

    public record AdminFriendStatItemPayload(
            long userId,
            String username,
            String fullName,
            String createdAtVn,
            boolean locked,
            int directFriendsCount,
            int distinctFriendsWithFofCount,
            String reachableUsernamesSummary
    ) {
    }

    public record AdminFriendStatsPayload(
            List<AdminFriendStatItemPayload> records,
            int totalMatched,
            int systemTotalUsers,
            int systemUsersWithFriends,
            int systemMaxDirectFriends,
            int systemMaxFofFriends
    ) {
    }

    /**
     * Admin-only query ({@code ADMIN_LIST_FRIEND_STATISTICS}) backed by Query 8
     * in {@code script/03_admin_queries.sql}.
     */
    public AdminFriendStatsPayload fetchAdminFriendStatistics(
            String nameFilter,
            String comparisonOp,
            Integer comparisonVal,
            String sortBy
    ) throws IOException {
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("type", "ADMIN_LIST_FRIEND_STATISTICS");
        attachSessionToken(req);
        req.put("nameFilter", nameFilter == null ? "" : nameFilter.strip());
        req.put("comparisonOp", (comparisonOp == null || comparisonOp.isBlank()) ? "ALL" : comparisonOp.strip());
        if (comparisonVal != null) {
            req.put("comparisonVal", comparisonVal);
        }
        req.put("sortBy", (sortBy == null || sortBy.isBlank()) ? "CREATED_ASC" : sortBy.strip());

        JsonNode resp = sendJsonRequest(req);
        if (!resp.path("ok").asBoolean(false)) {
            String err = resp.path("error").asText("Máy chủ từ chối tải thống kê bạn bè.");
            throw new IOException(err);
        }
        List<AdminFriendStatItemPayload> items = new ArrayList<>();
        JsonNode array = resp.path("records");
        if (array.isArray()) {
            for (JsonNode item : array) {
                items.add(new AdminFriendStatItemPayload(
                        item.path("userId").asLong(),
                        item.path("username").asText(""),
                        item.path("fullName").asText(""),
                        item.path("createdAtVn").asText(""),
                        item.path("locked").asBoolean(false),
                        item.path("directFriendsCount").asInt(0),
                        item.path("distinctFriendsWithFofCount").asInt(0),
                        item.path("reachableUsernamesSummary").asText("")
                ));
            }
        }
        return new AdminFriendStatsPayload(
                List.copyOf(items),
                resp.path("totalMatched").asInt(items.size()),
                resp.path("systemTotalUsers").asInt(items.size()),
                resp.path("systemUsersWithFriends").asInt(0),
                resp.path("systemMaxDirectFriends").asInt(0),
                resp.path("systemMaxFofFriends").asInt(0)
        );
    }

    public record AdminUserActivityItemPayload(
            long userId,
            String username,
            String fullName,
            String createdAtVn,
            boolean locked,
            boolean softDeleted,
            int appOpenCount,
            int distinctDirectRecipientsCount,
            int distinctGroupsMessagedCount
    ) {
    }

    public record AdminUserActivityPayload(
            List<AdminUserActivityItemPayload> records,
            int totalMatched,
            int totalActiveInPeriod,
            int sumAppOpens,
            int sumDirectRecipients,
            int sumGroupsMessaged
    ) {
    }

    /**
     * Fetches real Admin Active Users &amp; 3 Independent Activity Metrics from PostgreSQL via
     * {@code ADMIN_LIST_USER_ACTIVITY} (reusing Query 9A from {@code script/03_admin_queries.sql}).
     */
    public AdminUserActivityPayload fetchAdminUserActivity(
            String fromDate,
            String toDate,
            String nameFilter,
            String filterMetric,
            String comparisonOp,
            Integer comparisonVal,
            String sortBy
    ) throws IOException {
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("type", "ADMIN_LIST_USER_ACTIVITY");
        attachSessionToken(req);
        if (fromDate != null && !fromDate.isBlank()) {
            req.put("fromDate", fromDate.strip());
        }
        if (toDate != null && !toDate.isBlank()) {
            req.put("toDate", toDate.strip());
        }
        req.put("nameFilter", nameFilter == null ? "" : nameFilter.strip());
        req.put("filterMetric", (filterMetric == null || filterMetric.isBlank()) ? "APP_OPENS" : filterMetric.strip());
        req.put("comparisonOp", (comparisonOp == null || comparisonOp.isBlank()) ? "ALL" : comparisonOp.strip());
        if (comparisonVal != null) {
            req.put("comparisonVal", comparisonVal);
        }
        req.put("sortBy", (sortBy == null || sortBy.isBlank()) ? "CREATED_ASC" : sortBy);

        JsonNode resp = sendJsonRequest(req);
        if (!resp.path("ok").asBoolean(false)) {
            String err = resp.path("error").asText("Máy chủ từ chối tải danh sách người dùng hoạt động.");
            throw new IOException(err);
        }
        List<AdminUserActivityItemPayload> items = new ArrayList<>();
        JsonNode array = resp.path("records");
        if (array.isArray()) {
            for (JsonNode item : array) {
                items.add(new AdminUserActivityItemPayload(
                        item.path("userId").asLong(),
                        item.path("username").asText(""),
                        item.path("fullName").asText(""),
                        item.path("createdAtVn").asText(""),
                        item.path("locked").asBoolean(false),
                        item.path("softDeleted").asBoolean(false),
                        item.path("appOpenCount").asInt(0),
                        item.path("distinctDirectRecipientsCount").asInt(0),
                        item.path("distinctGroupsMessagedCount").asInt(0)
                ));
            }
        }
        return new AdminUserActivityPayload(
                List.copyOf(items),
                resp.path("totalMatched").asInt(items.size()),
                resp.path("totalActiveInPeriod").asInt(items.size()),
                resp.path("sumAppOpens").asInt(0),
                resp.path("sumDirectRecipients").asInt(0),
                resp.path("sumGroupsMessaged").asInt(0)
        );
    }

    public record YearlyActivityChartPayload(
            int year,
            int[] monthlyCounts,
            int sumUserMonths,
            int peakMonthCount,
            int activeMonthsCount,
            int zeroMonthsCount
    ) {
    }

    /**
     * Fetches all 12 calendar months of distinct app-opening users for {@code year} from
     * PostgreSQL via {@code ADMIN_GET_YEARLY_ACTIVITY_CHART} (reusing Query 10 in
     * {@code script/03_admin_queries.sql}).
     */
    public YearlyActivityChartPayload fetchAdminYearlyActivityChart(int year) throws IOException {
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("type", "ADMIN_GET_YEARLY_ACTIVITY_CHART");
        attachSessionToken(req);
        req.put("year", year);

        JsonNode resp = sendJsonRequest(req);
        if (!resp.path("ok").asBoolean(false)) {
            String err = resp.path("error").asText("Máy chủ từ chối tải biểu đồ hoạt động theo năm.");
            throw new IOException(err);
        }
        int[] counts = new int[12];
        JsonNode monthsNode = resp.path("months");
        if (monthsNode.isArray()) {
            for (JsonNode point : monthsNode) {
                int m = point.path("month").asInt(0);
                if (m >= 1 && m <= 12) {
                    counts[m - 1] = Math.max(0, point.path("count").asInt(0));
                }
            }
        }
        return new YearlyActivityChartPayload(
                resp.path("year").asInt(year),
                counts,
                resp.path("sumUserMonths").asInt(0),
                resp.path("peakMonthCount").asInt(0),
                resp.path("activeMonthsCount").asInt(0),
                resp.path("zeroMonthsCount").asInt(12)
        );
    }

    private static AdminSpamReportItemPayload parseAdminSpamReportItem(JsonNode item) {
        Long dmId = (item.has("directMessageId") && !item.get("directMessageId").isNull())
                ? item.get("directMessageId").asLong()
                : null;
        return new AdminSpamReportItemPayload(
                item.path("reportId").asLong(),
                item.path("createdAtVn").asText(""),
                item.path("reporterUserId").asLong(),
                item.path("reporterUsername").asText(""),
                item.path("reporterFullName").asText(""),
                item.path("reporterEmail").asText(""),
                item.path("reportedUserId").asLong(),
                item.path("reportedUsername").asText(""),
                item.path("reportedFullName").asText(""),
                item.path("reportedEmail").asText(""),
                item.path("reportedUserLocked").asBoolean(false),
                item.path("reportedUserSoftDeleted").asBoolean(false),
                dmId,
                item.path("messageSentAtVn").isNull() ? null : item.path("messageSentAtVn").asText(null),
                item.path("reason").asText(""),
                item.path("messageSnapshot").isNull() ? null : item.path("messageSnapshot").asText(null),
                item.path("status").asText("PENDING"),
                item.path("resolvedByUsername").isNull() ? null : item.path("resolvedByUsername").asText(null),
                item.path("resolvedAtVn").isNull() ? null : item.path("resolvedAtVn").asText(null)
        );
    }

    private static DirectConversationPayload parseDirectConversation(JsonNode item) {
        return new DirectConversationPayload(
                item.path("peerUserId").asLong(),
                item.path("peerUsername").asText(""),
                item.path("peerFullName").asText(""),
                item.path("lastMessageId").asLong(),
                item.path("lastMessageContent").asText(""),
                item.path("lastMessageSentAt").asText(""),
                item.path("lastMessageOutgoing").asBoolean(false),
                item.path("online").asBoolean(false)
        );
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
