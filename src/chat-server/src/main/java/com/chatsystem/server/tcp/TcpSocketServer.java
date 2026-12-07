package com.chatsystem.server.tcp;

import com.chatsystem.server.dto.DirectMessageDto;
import com.chatsystem.server.dto.FriendPresenceDto;
import com.chatsystem.server.dto.RegisteredUserDto;
import com.chatsystem.server.repository.AppOpenEventRepository.AppOpenRecord;
import com.chatsystem.server.service.AccountRegistrationService;
import com.chatsystem.server.service.AccountRegistrationService.RegistrationException;
import com.chatsystem.server.service.AdminService;
import com.chatsystem.server.service.AuthService;
import com.chatsystem.server.service.AuthService.AuthException;
import com.chatsystem.server.service.AuthService.LoginResult;
import com.chatsystem.server.service.CompositionService;
import com.chatsystem.server.service.DirectActivity;
import com.chatsystem.server.service.DirectMessageService;
import com.chatsystem.server.service.GroupsService;
import com.chatsystem.server.service.SocialService;
import com.chatsystem.server.service.SpamReportService;
import com.chatsystem.server.service.ForgotPasswordService;
import com.chatsystem.server.service.ForgotPasswordService.ForgotPasswordException;
import com.chatsystem.server.service.PresenceService;
import com.chatsystem.server.service.UserProfileService;
import com.chatsystem.server.service.UserProfileService.ProfileException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Line-delimited JSON TCP socket server (no WebSocket, no HTTP).
 * Supports public health checks ({@code PING}), account registration ({@code REGISTER}),
 * real username/password authentication ({@code LOGIN}, {@code LOGOUT}, {@code VALIDATE_SESSION}),
 * app-open tracking ({@code RECORD_APP_OPEN}), live presence channels and queries
 * ({@code ATTACH_PRESENCE}, {@code HEARTBEAT}, {@code GET_PRESENCE}, {@code GET_FRIENDS_PRESENCE}),
 * centralized admin authorization ({@code ADMIN_*}), and authenticated private direct messaging
 * ({@code SEND_DIRECT_MESSAGE}, {@code GET_DIRECT_MESSAGES}).
 */
@Component
public class TcpSocketServer implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(TcpSocketServer.class);
    private static final int DEFAULT_RPC_TIMEOUT_MS = 15_000;
    private static final int DEFAULT_PRESENCE_TIMEOUT_MS = 25_000;

    private static final class ConnectionContext {
        String sessionToken;
        String presenceSessionToken;
        String remoteIp;
        Socket socket;
    }

    private final DirectMessageService directMessageService;
    private final DirectActivity directActivity;
    private final SocialService social;
    private final AdminService admin;
    private final SpamReportService spam;
    private final CompositionService composition;
    private final GroupsService groups;
    private final AccountRegistrationService accountRegistrationService;
    private final AuthService authService;
    private final PresenceService presenceService;
    private final UserProfileService userProfileService;
    private final ForgotPasswordService forgotPasswordService;
    private final ObjectMapper objectMapper;
    private final String host;
    private final int configuredPort;
    private final boolean enabled;
    private final int presenceTimeoutMs;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final Map<String, ConnectionContext> presenceChannels = new ConcurrentHashMap<>();
    private volatile ServerSocket serverSocket;
    private volatile ExecutorService clientExecutor;
    private volatile Thread acceptThread;

    @Autowired
    public TcpSocketServer(
            DirectMessageService directMessageService,
            DirectActivity directActivity,
            SocialService social,
            AdminService admin,
            SpamReportService spam,
            CompositionService composition,
            GroupsService groups,
            AccountRegistrationService accountRegistrationService,
            AuthService authService,
            PresenceService presenceService,
            UserProfileService userProfileService,
            ForgotPasswordService forgotPasswordService,
            ObjectMapper objectMapper,
            @Value("${chat.tcp.host:127.0.0.1}") String host,
            @Value("${chat.tcp.port:9090}") int configuredPort,
            @Value("${chat.tcp.enabled:true}") boolean enabled,
            @Value("${chat.tcp.presence-timeout-ms:25000}") int presenceTimeoutMs
    ) {
        this.directMessageService = directMessageService;
        this.directActivity = directActivity;
        this.social = social;
        this.admin = admin;
        this.spam = spam;
        this.composition = composition;
        this.groups = groups;
        this.accountRegistrationService = accountRegistrationService;
        this.authService = authService;
        this.presenceService = presenceService;
        this.userProfileService = userProfileService;
        this.forgotPasswordService = forgotPasswordService;
        this.objectMapper = objectMapper;
        this.host = host;
        this.configuredPort = configuredPort;
        this.enabled = enabled;
        this.presenceTimeoutMs = presenceTimeoutMs > 0 ? presenceTimeoutMs : DEFAULT_PRESENCE_TIMEOUT_MS;
    }

    @Override
    public void start() {
        if (!enabled || !running.compareAndSet(false, true)) {
            return;
        }
        try {
            InetAddress bindAddr = InetAddress.getByName(host);
            ServerSocket ss = new ServerSocket(configuredPort, 50, bindAddr);
            this.serverSocket = ss;
            this.clientExecutor = Executors.newVirtualThreadPerTaskExecutor();
            this.acceptThread = new Thread(this::acceptLoop, "chat-tcp-accept");
            this.acceptThread.setDaemon(false);
            this.acceptThread.start();
            log.info("ChatSystem TCP socket server listening on {}:{}", host, ss.getLocalPort());
        } catch (IOException ex) {
            running.set(false);
            throw new IllegalStateException("Failed to start TCP socket server on " + host + ":" + configuredPort, ex);
        }
    }

    public int getBoundPort() {
        ServerSocket ss = this.serverSocket;
        return ss != null ? ss.getLocalPort() : -1;
    }

    private void acceptLoop() {
        ServerSocket ss = this.serverSocket;
        while (running.get() && ss != null && !ss.isClosed()) {
            try {
                Socket client = ss.accept();
                clientExecutor.submit(() -> handleClient(client));
            } catch (IOException ex) {
                if (running.get()) {
                    log.warn("TCP accept error: {}", ex.getMessage());
                }
            }
        }
    }

    private void handleClient(Socket socket) {
        ConnectionContext context = new ConnectionContext();
        context.socket = socket;
        context.remoteIp = socket.getInetAddress() != null ? socket.getInetAddress().getHostAddress() : null;
        try (socket;
             BufferedReader reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
             BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8))) {
            socket.setSoTimeout(DEFAULT_RPC_TIMEOUT_MS);
            String line;
            while ((line = readRequest(reader)) != null) {
                if (line.isBlank()) {
                    continue;
                }
                Map<String, Object> response = processJsonLine(line, context);
                writer.write(objectMapper.writeValueAsString(response));
                writer.newLine();
                writer.flush();
            }
        } catch (IOException ex) {
            log.debug("Client connection closed: {}", ex.getMessage());
        } finally {
            String disconnectedToken = context.presenceSessionToken;
            if (disconnectedToken != null && presenceChannels.remove(disconnectedToken, context)) {
                try {
                    authService.logout(disconnectedToken);
                } catch (Exception ex) {
                    log.debug("Error cleaning up disconnected presence session: {}", ex.getMessage());
                }
            }
        }
    }

    Map<String, Object> processJsonLine(String line) {
        return processJsonLine(line, new ConnectionContext());
    }

    Map<String, Object> processJsonLine(String line, ConnectionContext context) {
        String type = "";
        try {
            JsonNode root = objectMapper.readTree(line);
            type = root.path("type").asText("");
            if (type.startsWith("ADMIN_")) {
                return handleAdminRequest(type, root, context);
            }
            return switch (type) {
                case "PING" -> okResponse("PONG");
                case "REGISTER" -> handleRegister(root);
                case "LOGIN" -> handleLogin(root, context);
                case "FORGOT_PASSWORD" -> handleForgotPassword(root);
                case "LOGOUT" -> handleLogout(root, context);
                case "VALIDATE_SESSION" -> handleValidateSession(root, context);
                case "RECORD_APP_OPEN" -> handleRecordAppOpen(root, context);
                case "ATTACH_PRESENCE" -> handleAttachPresence(root, context);
                case "HEARTBEAT" -> handleHeartbeat(root, context);
                case "GET_PRESENCE" -> handleGetPresence(root, context);
                case "GET_FRIENDS_PRESENCE" -> handleGetFriendsPresence(root, context);
                case "GET_PROFILE" -> handleGetProfile(root, context);
                case "UPDATE_PROFILE" -> handleUpdateProfile(root, context);
                case "CHANGE_PASSWORD" -> handleChangePassword(root, context);
                case "SEND_DIRECT_MESSAGE" -> handleSendDirectMessage(root, context);
                case "GET_DIRECT_MESSAGES" -> handleGetDirectMessages(root, context);
                default -> handleChatRequest(type, root, context);
            };
        } catch (RegistrationException ex) {
            Map<String, Object> resp = errorResponse(resultTypeFor(type), ex.getMessage());
            resp.put("errorCode", ex.errorCode());
            return resp;
        } catch (ProfileException ex) {
            Map<String, Object> resp = errorResponse(resultTypeFor(type), ex.getMessage());
            resp.put("errorCode", ex.errorCode());
            return resp;
        } catch (ForgotPasswordException ex) {
            Map<String, Object> resp = errorResponse(resultTypeFor(type), ex.getMessage());
            resp.put("errorCode", ex.errorCode());
            return resp;
        } catch (AuthException ex) {
            Map<String, Object> resp = errorResponse(resultTypeFor(type), ex.getMessage());
            resp.put("errorCode", ex.errorCode());
            return resp;
        } catch (IllegalArgumentException | IllegalStateException ex) {
            String resultType = resultTypeFor(type);
            return errorResponse(resultType, ex.getMessage());
        } catch (Exception ex) {
            log.error("Unexpected error while handling TCP request type='{}'", type, ex);
            String resultType = resultTypeFor(type);
            return errorResponse(resultType, "Lỗi máy chủ khi xử lý yêu cầu: " + ex.getMessage());
        }
    }

    private Map<String, Object> handleChatRequest(String type, JsonNode root, ConnectionContext context) throws InterruptedException {
        RegisteredUserDto actor = authService.requireAuthenticatedUser(resolveSessionToken(root, context));
        Map<String, Object> response = okResponse(resultTypeFor(type));
        String peer = root.path("peerUsername").asText("");
        long groupId = root.path("groupId").asLong();
        return switch (type) {
            case "COMPOSE_SUGGESTION" -> with(response, "suggestion",
                    composition.suggest(root.path("content").asText(""), root.path("mode").asText("")));
            case "SEARCH_DIRECT_MESSAGES" -> with(response, "hits", directMessageService.search(actor.id(), peer,
                    root.path("query").asText(""), root.path("allHistory").asBoolean()));
            case "HIDE_DIRECT_MESSAGES" -> {
                List<Long> ids = new ArrayList<>();
                for (JsonNode id : root.path("messageIds")) {
                    ids.add(id.isIntegralNumber() && id.canConvertToLong() ? id.longValue() : 0);
                }
                yield with(response, "hidden", directMessageService.hide(actor.id(), peer,
                        root.path("allHistory").asBoolean(), ids));
            }
            case "WAIT_DIRECT_ACTIVITY" -> with(response, "revision",
                    directActivity.await(actor.username(), root.path("revision").asLong(-1)));
            case "REPORT_SPAM" -> with(response, "reportId",
                    spam.report(actor.id(), peer, root.path("messageId").asLong(), root.path("reason").asText("")));
            case "LIST_FRIENDS" -> with(response, "people", social.friends(actor.id()));
            case "LIST_DIRECT_PEERS" -> with(response, "people", social.directPeers(actor.id()));
            case "OPEN_DIRECT" -> with(response, "person", social.directPeer(actor.id(), peer));
            case "SEARCH_PEOPLE" -> with(response, "people", social.search(actor.id(), root.path("query").asText("")));
            case "LIST_FRIEND_REQUESTS" -> with(response, "requests", social.incoming(actor.id()));
            case "SEND_FRIEND_REQUEST" -> {
                social.invite(actor.id(), peer);
                yield response;
            }
            case "RESPOND_FRIEND_REQUEST" -> {
                String decision = root.path("decision").asText("");
                if (!decision.equals("ACCEPTED") && !decision.equals("REJECTED")) {
                    throw new IllegalArgumentException("Phản hồi lời mời không hợp lệ.");
                }
                yield with(response, "changed", social.respond(actor.id(), root.path("requestId").asLong(),
                        decision.equals("ACCEPTED")));
            }
            case "UNFRIEND" -> with(response, "changed", social.unfriend(actor.id(), peer));
            case "BLOCK_USER" -> {
                social.block(actor.id(), peer);
                yield response;
            }
            case "LIST_GROUPS" -> with(response, "groups", groups.list(actor.id()));
            case "CREATE_GROUP" -> with(response, "groupId", groups.create(actor.id(), root.path("name").asText(""),
                    usernames(root), requiredRequestId(root)));
            case "RENAME_GROUP" -> {
                groups.rename(actor.id(), groupId, root.path("name").asText(""));
                yield response;
            }
            case "PROMOTE_GROUP_MEMBER" -> {
                groups.promote(actor.id(), groupId, peer);
                yield response;
            }
            case "REGISTER_GROUP_PUBLIC_KEY" -> with(response, "publicKeyId",
                    groups.registerKey(actor.id(), root.path("publicKey").asText("")));
            case "GROUP_KEY_PLAN" -> with(response, "plan",
                    groups.plan(actor.id(), groupId, root.path("action").asText(""), usernames(root)));
            case "CHANGE_GROUP_MEMBERSHIP" -> with(response, "group", groups.changeMembership(actor.id(), groupId,
                    root.path("action").asText(""), usernames(root), root.path("expectedVersion").asInt(-1), envelopes(root)));
            case "GET_GROUP_HISTORY" -> with(response, "snapshot",
                    groups.history(actor.id(), groupId, root.path("publicKeyId").asLong()));
            case "SEND_GROUP_MESSAGE" -> with(response, "messageId", groups.send(actor.id(), groupId,
                    requiredRequestId(root), root.path("content").asText(null), binary(root.path("ciphertext")),
                    binary(root.path("nonce")), root.hasNonNull("keyVersion") ? root.path("keyVersion").asInt() : null));
            default -> errorResponse("ERROR", "Yêu cầu không được hỗ trợ: " + type);
        };
    }

    private static String readRequest(BufferedReader reader) throws IOException {
        StringBuilder line = new StringBuilder();
        int next;
        while ((next = reader.read()) != -1 && next != '\n') {
            if (line.length() >= 1_048_576) throw new IOException("TCP request exceeds size limit");
            line.append((char) next);
        }
        return next == -1 && line.isEmpty() ? null : line.toString();
    }

    private static List<String> usernames(JsonNode root) {
        List<String> names = new ArrayList<>();
        for (JsonNode value : root.path("usernames")) names.add(value.asText(""));
        return names;
    }

    private static List<GroupsService.WrappedKey> envelopes(JsonNode root) {
        List<GroupsService.WrappedKey> envelopes = new ArrayList<>();
        for (JsonNode row : root.path("envelopes")) {
            envelopes.add(new GroupsService.WrappedKey(row.path("publicKeyId").asLong(), binary(row.path("wrappedKey"))));
        }
        return envelopes;
    }

    private static byte[] binary(JsonNode value) {
        return value.isMissingNode() || value.isNull() ? null : Base64.getDecoder().decode(value.asText());
    }

    private static UUID requiredRequestId(JsonNode root) {
        return UUID.fromString(root.path("requestId").asText(""));
    }

    private Map<String, Object> handleRegister(JsonNode root) {
        String username = root.path("username").asText("");
        String fullName = root.path("fullName").asText("");
        String email = root.path("email").asText("");
        String password = root.path("password").asText("");
        String confirmPassword = root.has("confirmPassword") && !root.get("confirmPassword").isNull()
                ? root.get("confirmPassword").asText("")
                : null;
        String address = root.has("address") && !root.get("address").isNull()
                ? root.get("address").asText("")
                : null;
        String dateOfBirth = root.has("dateOfBirth") && !root.get("dateOfBirth").isNull()
                ? root.get("dateOfBirth").asText("")
                : null;
        String gender = root.has("gender") && !root.get("gender").isNull()
                ? root.get("gender").asText("")
                : null;

        RegisteredUserDto created = accountRegistrationService.register(
                username,
                fullName,
                email,
                password,
                confirmPassword,
                address,
                dateOfBirth,
                gender
        );
        Map<String, Object> resp = okResponse("REGISTER_RESULT");
        resp.put("user", created);
        return resp;
    }

    private Map<String, Object> handleLogin(JsonNode root, ConnectionContext context) {
        String username = root.path("username").asText("");
        String password = root.path("password").asText("");
        String launchId = root.has("launchId") && !root.get("launchId").isNull()
                ? root.get("launchId").asText("")
                : null;
        String remoteIp = context != null ? context.remoteIp : null;
        if (context != null && context.sessionToken != null) {
            throw new AuthException("FORBIDDEN", "Hãy mở kết nối mới để đăng nhập.");
        }
        LoginResult result = authService.login(username, password, remoteIp, launchId);
        String token = result.sessionToken();
        authService.awaitPresence(token);
        CompletableFuture.delayedExecutor(30, TimeUnit.SECONDS).execute(() -> {
            try {
                authService.expireUnattached(token);
            } catch (RuntimeException ex) {
                log.debug("Error closing unattached login history", ex);
            }
        });
        if (context != null) {
            context.sessionToken = result.sessionToken();
        }

        Map<String, Object> resp = okResponse("LOGIN_RESULT");
        resp.put("sessionToken", result.sessionToken());
        resp.put("loginHistoryId", result.loginHistoryId());
        if (result.appOpenEventId() != null) {
            resp.put("appOpenEventId", result.appOpenEventId());
            resp.put("appOpenCreated", result.appOpenCreated());
        }
        resp.put("user", result.user());
        return resp;
    }

    private Map<String, Object> handleRecordAppOpen(JsonNode root, ConnectionContext context) {
        String token = resolveSessionToken(root, context);
        String launchId = root.has("launchId") && !root.get("launchId").isNull()
                ? root.get("launchId").asText("")
                : null;
        AppOpenRecord record = authService.recordAppOpenForSession(token, launchId);
        Map<String, Object> resp = okResponse("RECORD_APP_OPEN_RESULT");
        resp.put("created", record.created());
        resp.put("event", record);
        return resp;
    }

    private Map<String, Object> handleAttachPresence(JsonNode root, ConnectionContext context) throws IOException {
        String token = resolveSessionToken(root, context);
        RegisteredUserDto actingUser = authService.requireAuthenticatedUser(token);
        if (context.presenceSessionToken != null && !context.presenceSessionToken.equals(token)) {
            throw new AuthException("FORBIDDEN", "Kết nối này đã gắn với một phiên khác.");
        }
        ConnectionContext owner = presenceChannels.putIfAbsent(token, context);
        if (owner != null && owner != context) {
            throw new AuthException("FORBIDDEN", "Phiên đã có kết nối trạng thái hoạt động.");
        }
        context.sessionToken = token;
        context.presenceSessionToken = token;
        if (context.socket != null) context.socket.setSoTimeout(presenceTimeoutMs);
        if (!authService.startPresence(token)) {
            presenceChannels.remove(token, context);
            throw new AuthException("UNAUTHENTICATED", "Phiên đăng nhập đã hết hạn.");
        }
        Map<String, Object> resp = okResponse("ATTACH_PRESENCE_RESULT");
        resp.put("username", actingUser.username());
        resp.put("online", true);
        return resp;
    }

    private Map<String, Object> handleHeartbeat(JsonNode root, ConnectionContext context) {
        String token = resolveSessionToken(root, context);
        RegisteredUserDto actingUser = authService.requireAuthenticatedUser(token);
        Map<String, Object> resp = okResponse("HEARTBEAT_RESULT");
        resp.put("username", actingUser.username());
        resp.put("online", true);
        return resp;
    }

    private Map<String, Object> handleGetPresence(JsonNode root, ConnectionContext context) {
        String token = resolveSessionToken(root, context);
        RegisteredUserDto actingUser = authService.requireAuthenticatedUser(token);

        List<String> requested = new ArrayList<>();
        JsonNode usernamesNode = root.path("usernames");
        if (usernamesNode.isArray()) {
            for (JsonNode item : usernamesNode) {
                if (item != null && !item.isNull()) {
                    String value = item.asText("");
                    if (!value.isBlank()) {
                        requested.add(value);
                    }
                }
            }
        }

        Map<String, Boolean> presence = new LinkedHashMap<>();
        var wanted = requested.stream().map(name -> name.strip().replaceFirst("^@", "")
                .toLowerCase(java.util.Locale.ROOT)).collect(java.util.stream.Collectors.toSet());
        for (FriendPresenceDto friend : presenceService.getFriendsPresence(actingUser.id())) {
            String username = friend.username().toLowerCase(java.util.Locale.ROOT);
            if (wanted.isEmpty() || wanted.contains(username)) presence.put(username, friend.online());
        }
        List<String> onlineUsernames = presence.entrySet().stream().filter(Map.Entry::getValue)
                .map(Map.Entry::getKey).toList();

        Map<String, Object> resp = okResponse("GET_PRESENCE_RESULT");
        resp.put("presence", presence);
        resp.put("onlineUsernames", onlineUsernames);
        return resp;
    }

    private Map<String, Object> handleGetFriendsPresence(JsonNode root, ConnectionContext context) {
        String token = resolveSessionToken(root, context);
        RegisteredUserDto actingUser = authService.requireAuthenticatedUser(token);
        List<FriendPresenceDto> friends = presenceService.getFriendsPresence(actingUser.id());
        Map<String, Object> resp = okResponse("GET_FRIENDS_PRESENCE_RESULT");
        resp.put("friends", friends);
        return resp;
    }

    private Map<String, Object> handleGetProfile(JsonNode root, ConnectionContext context) {
        String token = resolveSessionToken(root, context);
        RegisteredUserDto actingUser = authService.requireAuthenticatedUser(token);
        rejectCrossUserTargeting(root, actingUser);
        RegisteredUserDto profile = userProfileService.getProfile(actingUser.id());
        Map<String, Object> resp = okResponse("GET_PROFILE_RESULT");
        resp.put("user", profile);
        return resp;
    }

    private Map<String, Object> handleUpdateProfile(JsonNode root, ConnectionContext context) {
        String token = resolveSessionToken(root, context);
        RegisteredUserDto actingUser = authService.requireAuthenticatedUser(token);
        rejectCrossUserTargeting(root, actingUser);

        // Explicitly reject attempts to escalate role or toggle lock flag through self-profile update
        if (root.has("role") && !root.get("role").isNull()) {
            String requestedRole = root.get("role").asText("").strip();
            if (!requestedRole.isEmpty() && !requestedRole.equalsIgnoreCase(actingUser.role())) {
                throw new AuthException(
                        "FORBIDDEN",
                        "Không được phép thay đổi vai trò tài khoản qua chức năng cập nhật hồ sơ."
                );
            }
        }
        if ((root.has("locked") && !root.get("locked").isNull())
                || (root.has("isLocked") && !root.get("isLocked").isNull())) {
            throw new AuthException(
                    "FORBIDDEN",
                    "Không được phép thay đổi trạng thái khóa tài khoản qua chức năng cập nhật hồ sơ."
            );
        }

        String fullName = root.path("fullName").asText("");
        String email = root.path("email").asText("");
        String address = root.has("address") && !root.get("address").isNull()
                ? root.get("address").asText("")
                : null;
        String dateOfBirth = root.has("dateOfBirth") && !root.get("dateOfBirth").isNull()
                ? root.get("dateOfBirth").asText("")
                : null;
        String gender = root.has("gender") && !root.get("gender").isNull()
                ? root.get("gender").asText("")
                : null;

        RegisteredUserDto updated = userProfileService.updateProfile(
                actingUser.id(),
                fullName,
                email,
                address,
                dateOfBirth,
                gender
        );
        Map<String, Object> resp = okResponse("UPDATE_PROFILE_RESULT");
        resp.put("user", updated);
        return resp;
    }

    private Map<String, Object> handleChangePassword(JsonNode root, ConnectionContext context) {
        String token = resolveSessionToken(root, context);
        RegisteredUserDto actingUser = authService.requireAuthenticatedUser(token);
        rejectCrossUserTargeting(root, actingUser);

        String currentPassword = root.path("currentPassword").asText("");
        String newPassword = root.path("newPassword").asText("");
        String confirmNewPassword = root.has("confirmNewPassword") && !root.get("confirmNewPassword").isNull()
                ? root.get("confirmNewPassword").asText("")
                : null;

        authService.changePassword(token, currentPassword, newPassword, confirmNewPassword);
        Map<String, Object> resp = okResponse("CHANGE_PASSWORD_RESULT");
        resp.put("message", "Đổi mật khẩu thành công.");
        return resp;
    }

    private Map<String, Object> handleForgotPassword(JsonNode root) {
        String email = root.path("email").asText("");
        forgotPasswordService.resetPasswordByEmail(email);
        Map<String, Object> resp = okResponse("FORGOT_PASSWORD_RESULT");
        resp.put("message", "Đã tạo mật khẩu mới và gửi đến địa chỉ email đã đăng ký. Vui lòng kiểm tra hộp thư của bạn.");
        return resp;
    }

    private static void rejectCrossUserTargeting(JsonNode root, RegisteredUserDto actingUser) {
        if (root.has("userId") && !root.get("userId").isNull()) {
            long requestedId = root.get("userId").asLong(-1L);
            if (requestedId != actingUser.id()) {
                throw new AuthException(
                        "FORBIDDEN",
                        "Không được phép truy cập hoặc chỉnh sửa thông tin của tài khoản khác."
                );
            }
        }
        if (root.has("username") && !root.get("username").isNull()) {
            String requestedUsername = root.get("username").asText("").strip().replace("@", "");
            if (!requestedUsername.isEmpty() && !requestedUsername.equalsIgnoreCase(actingUser.username())) {
                throw new AuthException(
                        "FORBIDDEN",
                        "Không được phép truy cập hoặc chỉnh sửa thông tin của tài khoản khác."
                );
            }
        }
    }

    private Map<String, Object> handleLogout(JsonNode root, ConnectionContext context) {
        String token = resolveSessionToken(root, context);
        authService.logout(token);
        if (context != null && token != null && token.equals(context.sessionToken)) {
            presenceChannels.remove(token, context);
            context.sessionToken = null;
            context.presenceSessionToken = null;
        }
        return okResponse("LOGOUT_RESULT");
    }

    private Map<String, Object> handleValidateSession(JsonNode root, ConnectionContext context) {
        String token = resolveSessionToken(root, context);
        RegisteredUserDto actingUser = authService.requireAuthenticatedUser(token);
        Map<String, Object> resp = okResponse("SESSION_RESULT");
        resp.put("user", actingUser);
        return resp;
    }

    /**
     * Centralized gate for all administrative TCP operations ({@code ADMIN_*}).
     * Always enforces an active, unlocked server-side session with role {@code ADMIN}
     * before dispatching any administrative command.
     */
    private Map<String, Object> handleAdminRequest(String type, JsonNode root, ConnectionContext context) {
        RegisteredUserDto actingAdmin = authService.requireAdminUser(resolveSessionToken(root, context));
        long userId = root.path("userId").asLong();
        var response = okResponse(resultTypeFor(type));
        return switch (type) {
            case "ADMIN_SNAPSHOT" -> with(response, "snapshot", admin.snapshot());
            case "ADMIN_ACTIVITY" -> with(response, "rows",
                    admin.activity(root.path("from").asText(""), root.path("to").asText("")));
            case "ADMIN_ADD_USER" -> with(response, "user", handleRegister(root).get("user"));
            case "ADMIN_UPDATE_USER" -> {
                admin.updateUser(userId, root.path("username").asText(""), root.path("fullName").asText(""),
                        root.path("email").asText(""), root.path("address").asText(null),
                        root.path("dateOfBirth").asText(null), root.path("gender").asText(null));
                yield response;
            }
            case "ADMIN_LOCK_USER" -> {
                admin.setLocked(actingAdmin.id(), userId, requiredLockState(root), 0);
                yield response;
            }
            case "ADMIN_LOCK_REPORTED_USER" -> {
                admin.setReportedUserLocked(actingAdmin.id(), root.path("reportId").asLong(), requiredLockState(root));
                yield response;
            }
            case "ADMIN_DELETE_USER" -> {
                admin.deleteUser(actingAdmin.id(), userId);
                yield response;
            }
            case "ADMIN_SET_PASSWORD" -> {
                admin.setPassword(userId, root.path("password").asText(""));
                yield response;
            }
            case "ADMIN_VERIFY_ACCESS" -> {
                Map<String, Object> resp = okResponse("ADMIN_ACCESS_RESULT");
                resp.put("user", actingAdmin);
                yield resp;
            }
            default -> errorResponse("ERROR", "Yêu cầu quản trị không được hỗ trợ: " + type);
        };
    }

    private static boolean requiredLockState(JsonNode root) {
        JsonNode locked = root.path("locked");
        if (!locked.isBoolean()) throw new IllegalArgumentException("Trạng thái khóa không hợp lệ.");
        return locked.asBoolean();
    }

    private Map<String, Object> handleSendDirectMessage(JsonNode root, ConnectionContext context) {
        RegisteredUserDto actingUser = authService.requireAuthenticatedUser(resolveSessionToken(root, context));
        String requestedSender = root.path("senderUsername").asText("").strip().replace("@", "");
        if (!requestedSender.isEmpty() && !requestedSender.equalsIgnoreCase(actingUser.username())) {
            throw new AuthException("FORBIDDEN", "Không được phép gửi tin nhắn dưới danh nghĩa tài khoản khác.");
        }
        String receiverUsername = root.path("receiverUsername").asText("");
        String content = root.path("content").asText("");
        DirectMessageDto saved = directMessageService.sendDirectMessage(actingUser.id(), receiverUsername, content,
                root.hasNonNull("requestId") ? requiredRequestId(root) : null);
        directActivity.changed(saved.senderUsername());
        directActivity.changed(saved.receiverUsername());
        Map<String, Object> resp = okResponse("SEND_DIRECT_MESSAGE_RESULT");
        resp.put("message", saved);
        return resp;
    }

    private Map<String, Object> handleGetDirectMessages(JsonNode root, ConnectionContext context) {
        RegisteredUserDto actingUser = authService.requireAuthenticatedUser(resolveSessionToken(root, context));
        String requestedViewer = root.path("username").asText("").strip().replace("@", "");
        if (!requestedViewer.isEmpty() && !requestedViewer.equalsIgnoreCase(actingUser.username())) {
            throw new AuthException("FORBIDDEN", "Không được phép xem lịch sử trò chuyện của tài khoản khác.");
        }
        String peerUsername = root.path("peerUsername").asText("");
        List<DirectMessageDto> messages = directMessageService.getDirectMessages(actingUser.id(), peerUsername);
        Map<String, Object> resp = okResponse("GET_DIRECT_MESSAGES_RESULT");
        resp.put("messages", messages);
        return resp;
    }

    private static String resolveSessionToken(JsonNode root, ConnectionContext context) {
        if (root.has("sessionToken") && !root.get("sessionToken").isNull()) {
            String fromPayload = root.get("sessionToken").asText("");
            if (!fromPayload.isBlank()) {
                String token = fromPayload.strip();
                if (context != null && context.sessionToken != null && !context.sessionToken.equals(token)) {
                    throw new AuthException("FORBIDDEN", "Kết nối này đã gắn với một phiên khác.");
                }
                return token;
            }
        }
        return context != null ? context.sessionToken : null;
    }

    private static String resultTypeFor(String requestType) {
        if ("ADMIN_VERIFY_ACCESS".equals(requestType)) {
            return "ADMIN_ACCESS_RESULT";
        }
        if ("VALIDATE_SESSION".equals(requestType)) {
            return "SESSION_RESULT";
        }
        return requestType.isBlank() ? "ERROR" : requestType + "_RESULT";
    }

    private static Map<String, Object> with(Map<String, Object> response, String key, Object value) {
        response.put(key, value);
        return response;
    }

    private static Map<String, Object> okResponse(String type) {
        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("type", type);
        resp.put("ok", true);
        return resp;
    }

    private static Map<String, Object> errorResponse(String type, String error) {
        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("type", type);
        resp.put("ok", false);
        resp.put("error", error);
        return resp;
    }

    @Override
    public void stop() {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        ServerSocket ss = this.serverSocket;
        if (ss != null) {
            try {
                ss.close();
            } catch (IOException ex) {
                log.debug("Error closing server socket: {}", ex.getMessage());
            }
        }
        ExecutorService exec = this.clientExecutor;
        if (exec != null) {
            exec.shutdownNow();
        }
        log.info("ChatSystem TCP socket server stopped.");
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }

    @Override
    public boolean isAutoStartup() {
        return true;
    }
}
