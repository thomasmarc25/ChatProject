package com.chatsystem.server.tcp;

import com.chatsystem.server.dto.DirectMessageDto;
import com.chatsystem.server.service.DirectMessageService;
import com.chatsystem.server.service.SocialService;
import com.chatsystem.server.service.TcpSessions;
import com.chatsystem.server.service.CompositionService;
import com.chatsystem.server.service.GroupsService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Line-delimited JSON TCP server for authenticated chat and social commands.
 */
@Component
public class TcpSocketServer implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(TcpSocketServer.class);

    private final DirectMessageService directMessageService;
    private final SocialService social;
    private final TcpSessions sessions;
    private final CompositionService composition;
    private final GroupsService groups;
    private final ObjectMapper objectMapper;
    private final String host;
    private final int configuredPort;
    private final boolean enabled;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile ServerSocket serverSocket;
    private volatile ExecutorService clientExecutor;
    private volatile Thread acceptThread;

    public TcpSocketServer(
            DirectMessageService directMessageService,
            SocialService social,
            TcpSessions sessions,
            CompositionService composition,
            GroupsService groups,
            ObjectMapper objectMapper,
            @Value("${chat.tcp.host:127.0.0.1}") String host,
            @Value("${chat.tcp.port:9090}") int configuredPort,
            @Value("${chat.tcp.enabled:true}") boolean enabled
    ) {
        this.directMessageService = directMessageService;
        this.social = social;
        this.sessions = sessions;
        this.composition = composition;
        this.groups = groups;
        this.objectMapper = objectMapper;
        this.host = host;
        this.configuredPort = configuredPort;
        this.enabled = enabled;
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
        String presenceToken = null;
        try (socket;
             BufferedReader reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
             BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8))) {
            socket.setSoTimeout(15_000);
            String line;
            while ((line = readRequest(reader)) != null) {
                if (line.isBlank()) {
                    continue;
                }
                Map<String, Object> response;
                JsonNode root = objectMapper.readTree(line);
                String type = root.path("type").asText("");
                if (type.equals("LOGIN") && presenceToken == null) {
                    try {
                        presenceToken = sessions.login(root.path("username").asText(""), root.path("password").asText(""));
                        response = okResponse("LOGIN_RESULT");
                        response.put("token", presenceToken);
                        response.put("account", sessions.require(presenceToken));
                    } catch (IllegalArgumentException | IllegalStateException ex) {
                        response = errorResponse("LOGIN_RESULT", ex.getMessage());
                    }
                } else if (type.equals("HEARTBEAT") && presenceToken != null) {
                    try {
                        sessions.require(presenceToken);
                        response = okResponse("HEARTBEAT_RESULT");
                    } catch (IllegalStateException ex) {
                        sessions.logout(presenceToken);
                        response = errorResponse("HEARTBEAT_RESULT", ex.getMessage());
                    }
                } else {
                    response = processRequest(root);
                }
                writer.write(objectMapper.writeValueAsString(response));
                writer.newLine();
                writer.flush();
            }
        } catch (IOException ex) {
            log.debug("Client connection closed: {}", ex.getMessage());
        } finally {
            sessions.logout(presenceToken);
        }
    }

    private Map<String, Object> processRequest(JsonNode root) {
        String type = root.path("type").asText("");
        try {
            if (type.equals("PING")) return okResponse("PONG");
            TcpSessions.Account actor = sessions.require(root.path("token").asText(""));
            Map<String, Object> response = okResponse(resultTypeFor(type));
            String peer = root.path("peerUsername").asText("");
            long groupId = root.path("groupId").asLong();
            return switch (type) {
                case "SEND_DIRECT_MESSAGE" -> handleSendDirectMessage(root, actor.id());
                case "GET_DIRECT_MESSAGES" -> handleGetDirectMessages(root, actor.id());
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
        } catch (IllegalArgumentException | IllegalStateException ex) {
            String resultType = resultTypeFor(type);
            return errorResponse(resultType, ex.getMessage());
        } catch (Exception ex) {
            log.error("Unexpected error while handling TCP request type='{}'", type, ex);
            String resultType = resultTypeFor(type);
            return errorResponse(resultType, "Lỗi máy chủ khi xử lý yêu cầu.");
        }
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

    private Map<String, Object> handleSendDirectMessage(JsonNode root, long senderId) {
        String receiverUsername = root.path("receiverUsername").asText("");
        String content = root.path("content").asText("");
        UUID requestId = root.hasNonNull("requestId") ? requiredRequestId(root) : null;
        DirectMessageDto saved = directMessageService.sendDirectMessage(senderId, receiverUsername, content, requestId);
        Map<String, Object> resp = okResponse("SEND_DIRECT_MESSAGE_RESULT");
        resp.put("message", saved);
        return resp;
    }

    private Map<String, Object> handleGetDirectMessages(JsonNode root, long viewerId) {
        String peerUsername = root.path("peerUsername").asText("");
        List<DirectMessageDto> messages = directMessageService.getDirectMessages(viewerId, peerUsername);
        Map<String, Object> resp = okResponse("GET_DIRECT_MESSAGES_RESULT");
        resp.put("messages", messages);
        return resp;
    }

    private static String resultTypeFor(String requestType) {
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
