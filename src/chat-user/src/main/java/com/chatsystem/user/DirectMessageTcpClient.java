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
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.security.GeneralSecurityException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Regular TCP socket + UTF-8 JSON client for private offline messaging (Requirement 11b).
 * The Spring Boot server handles database access for private messages.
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

    private final String host;
    private final int port;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private volatile String token;
    private Socket presenceSocket;
    private ScheduledExecutorService heartbeat;
    private GroupChatClient groups;

    record Login(UserSessionProfile profile, DirectMessageTcpClient client) {}

    public DirectMessageTcpClient(String host, int port) {
        this.host = (host == null || host.isBlank()) ? DEFAULT_HOST : host.strip();
        this.port = port > 0 ? port : DEFAULT_PORT;
    }

    public static DirectMessageTcpClient fromEnvironment() {
        String host = System.getProperty("chatsystem.server.host");
        if (host == null || host.isBlank()) {
            host = System.getenv("CHAT_SERVER_HOST");
        }
        String portRaw = System.getProperty("chatsystem.server.port");
        if (portRaw == null || portRaw.isBlank()) {
            portRaw = System.getenv("CHAT_SERVER_PORT");
        }
        int port = DEFAULT_PORT;
        if (portRaw != null && !portRaw.isBlank()) {
            try {
                port = Integer.parseInt(portRaw.strip());
            } catch (NumberFormatException ignored) {
                port = DEFAULT_PORT;
            }
        }
        return new DirectMessageTcpClient(host, port);
    }

    public String endpoint() {
        return host + ":" + port;
    }

    boolean authenticated() {
        return token != null;
    }

    DirectMessageTcpClient endpointClient() {
        return new DirectMessageTcpClient(host, port);
    }

    Login login(String username, char[] password) throws IOException {
        DirectMessageTcpClient session = endpointClient();
        try {
            session.presenceSocket = session.connect(READ_TIMEOUT_MS);
            BufferedReader reader = reader(session.presenceSocket);
            BufferedWriter writer = writer(session.presenceSocket);
            JsonNode response = exchange(reader, writer, Map.of("type", "LOGIN", "username", username,
                    "password", new String(password)));
            JsonNode account = response.path("account");
            UserSessionProfile profile = UserSessionProfile.forUsername(account.path("username").asText());
            session.token = response.path("token").asText();
            session.heartbeat = Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().factory());
            session.heartbeat.scheduleWithFixedDelay(() -> {
                try {
                    exchange(reader, writer, Map.of("type", "HEARTBEAT"));
                } catch (IOException ex) {
                    session.close();
                }
            }, 4, 4, TimeUnit.SECONDS);
            session.groups = new GroupChatClient(session, account.path("id").asLong());
            if (!account.path("role").asText().equals("ADMIN")) {
                try {
                    session.groups.register(profile.username(), password);
                } catch (IOException | GeneralSecurityException ex) {
                    // Plain chat is available even when this device's encrypted key store cannot be opened.
                }
            }
            return new Login(new UserSessionProfile(profile.username(), account.path("fullName").asText(),
                    profile.email(), profile.address(), profile.dateOfBirth(), profile.gender(),
                    account.path("role").asText().equals("ADMIN")), session);
        } catch (IOException | RuntimeException ex) {
            session.close();
            throw ex;
        }
    }

    GroupChatClient groups() {
        return groups;
    }

    @Override
    public synchronized void close() {
        token = null;
        if (heartbeat != null) heartbeat.shutdownNow();
        if (presenceSocket != null) {
            try {
                presenceSocket.close();
            } catch (IOException ignored) {
                // Closing the TCP connection releases the server session.
            }
        }
    }

    JsonNode request(String type, Map<String, ?> fields) throws IOException {
        String currentToken = token;
        if (currentToken == null) throw new IOException("Vui lòng đăng nhập lại để kết nối máy chủ.");
        Map<String, Object> payload = new LinkedHashMap<>(fields);
        payload.put("type", type);
        payload.put("token", currentToken);
        int timeout = type.equals("COMPOSE_SUGGESTION") ? 24_000 : READ_TIMEOUT_MS;
        try (Socket socket = connect(timeout)) {
            return exchange(reader(socket), writer(socket), payload);
        }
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

    private Socket connect(int timeout) throws IOException {
        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MS);
            socket.setSoTimeout(timeout);
            return socket;
        } catch (IOException ex) {
            socket.close();
            throw new IOException("Không thể kết nối máy chủ TCP tại " + endpoint(), ex);
        }
    }

    private static BufferedReader reader(Socket socket) throws IOException {
        return new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
    }

    private static BufferedWriter writer(Socket socket) throws IOException {
        return new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
    }

    private JsonNode exchange(BufferedReader reader, BufferedWriter writer, Map<String, ?> payload) throws IOException {
        writer.write(objectMapper.writeValueAsString(payload));
        writer.newLine();
        writer.flush();
        String line = reader.readLine();
        if (line == null || line.isBlank()) throw new IOException("Máy chủ đóng kết nối trước khi gửi phản hồi.");
        JsonNode response = objectMapper.readTree(line);
        if (!response.path("ok").asBoolean()) {
            throw new IOException(response.path("error").asText("Máy chủ từ chối yêu cầu."));
        }
        return response;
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
