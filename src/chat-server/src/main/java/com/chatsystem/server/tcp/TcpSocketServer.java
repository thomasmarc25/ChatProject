package com.chatsystem.server.tcp;

import com.chatsystem.server.dto.DirectMessageDto;
import com.chatsystem.server.dto.RegisteredUserDto;
import com.chatsystem.server.service.AccountRegistrationService;
import com.chatsystem.server.service.AccountRegistrationService.RegistrationException;
import com.chatsystem.server.service.DirectMessageService;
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
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Line-delimited JSON TCP socket server (no WebSocket, no HTTP).
 * Supports sending private direct messages (persisted to PostgreSQL even when the
 * recipient is offline) and loading private conversation history.
 */
@Component
public class TcpSocketServer implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(TcpSocketServer.class);

    private final DirectMessageService directMessageService;
    private final AccountRegistrationService accountRegistrationService;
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
            AccountRegistrationService accountRegistrationService,
            ObjectMapper objectMapper,
            @Value("${chat.tcp.host:127.0.0.1}") String host,
            @Value("${chat.tcp.port:9090}") int configuredPort,
            @Value("${chat.tcp.enabled:true}") boolean enabled
    ) {
        this.directMessageService = directMessageService;
        this.accountRegistrationService = accountRegistrationService;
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
        try (socket;
             BufferedReader reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
             BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8))) {
            socket.setSoTimeout(15_000);
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                Map<String, Object> response = processJsonLine(line);
                writer.write(objectMapper.writeValueAsString(response));
                writer.newLine();
                writer.flush();
            }
        } catch (IOException ex) {
            log.debug("Client connection closed: {}", ex.getMessage());
        }
    }

    Map<String, Object> processJsonLine(String line) {
        String type = "";
        try {
            JsonNode root = objectMapper.readTree(line);
            type = root.path("type").asText("");
            return switch (type) {
                case "PING" -> okResponse("PONG");
                case "REGISTER" -> handleRegister(root);
                case "SEND_DIRECT_MESSAGE" -> handleSendDirectMessage(root);
                case "GET_DIRECT_MESSAGES" -> handleGetDirectMessages(root);
                default -> errorResponse("ERROR", "Yêu cầu không được hỗ trợ: " + type);
            };
        } catch (RegistrationException ex) {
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

    private Map<String, Object> handleSendDirectMessage(JsonNode root) {
        String senderUsername = root.path("senderUsername").asText("");
        String receiverUsername = root.path("receiverUsername").asText("");
        String content = root.path("content").asText("");
        DirectMessageDto saved = directMessageService.sendDirectMessage(senderUsername, receiverUsername, content);
        Map<String, Object> resp = okResponse("SEND_DIRECT_MESSAGE_RESULT");
        resp.put("message", saved);
        return resp;
    }

    private Map<String, Object> handleGetDirectMessages(JsonNode root) {
        String username = root.path("username").asText("");
        String peerUsername = root.path("peerUsername").asText("");
        List<DirectMessageDto> messages = directMessageService.getDirectMessages(username, peerUsername);
        Map<String, Object> resp = okResponse("GET_DIRECT_MESSAGES_RESULT");
        resp.put("messages", messages);
        return resp;
    }

    private static String resultTypeFor(String requestType) {
        return switch (requestType) {
            case "REGISTER" -> "REGISTER_RESULT";
            case "SEND_DIRECT_MESSAGE" -> "SEND_DIRECT_MESSAGE_RESULT";
            case "GET_DIRECT_MESSAGES" -> "GET_DIRECT_MESSAGES_RESULT";
            default -> "ERROR";
        };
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
