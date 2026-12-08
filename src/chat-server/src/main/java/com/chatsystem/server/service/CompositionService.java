package com.chatsystem.server.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.List;
import java.util.Map;

@Service
public class CompositionService {
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final ObjectMapper json;
    private final String endpoint;
    private final String model;
    private final String apiKey;

    public CompositionService(ObjectMapper json, @Value("${CHAT_LLM_ENDPOINT:}") String endpoint,
                              @Value("${CHAT_LLM_MODEL:}") String model, @Value("${CHAT_LLM_API_KEY:}") String apiKey) {
        this.json = json;
        this.endpoint = endpoint.strip();
        this.model = model.strip();
        this.apiKey = apiKey.strip();
    }

    public String suggest(String selected, String mode) {
        String input = selected.strip();
        if (input.isEmpty() || input.length() > 8_000) {
            throw new IllegalArgumentException("Nội dung phải có từ 1 đến 8.000 ký tự.");
        }
        String instruction = switch (mode) {
            case "REWRITE" -> "Rewrite the selected draft clearly and naturally in its original language.";
            case "SUGGEST" -> "Draft a short chat message using the user's instructions.";
            default -> throw new IllegalArgumentException("Chế độ soạn tin không hợp lệ.");
        };
        if (endpoint.isEmpty() || model.isEmpty()) {
            throw new IllegalStateException("Máy chủ chưa cấu hình nhà cung cấp gợi ý.");
        }

        try {
            URI uri = URI.create(endpoint);
            boolean local = "127.0.0.1".equals(uri.getHost()) || "localhost".equalsIgnoreCase(uri.getHost());
            if (!"https".equalsIgnoreCase(uri.getScheme()) && !(local && "http".equalsIgnoreCase(uri.getScheme()))) {
                throw new IllegalStateException("Địa chỉ nhà cung cấp phải dùng HTTPS hoặc HTTP trên loopback.");
            }
            if (!local && apiKey.isEmpty()) throw new IllegalStateException("Máy chủ chưa cấu hình khóa LLM.");
            String body = json.writeValueAsString(Map.of("model", model, "max_tokens", 256, "messages", List.of(
                    Map.of("role", "system", "content", instruction + " Return only the proposed message."),
                    Map.of("role", "user", "content", input))));
            HttpRequest.Builder builder = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(18))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body));
            if (!apiKey.isEmpty()) builder.header("Authorization", "Bearer " + apiKey);

            HttpResponse<String> response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException("Nhà cung cấp gợi ý trả về HTTP " + response.statusCode() + ".");
            }
            String text = json.readTree(response.body()).path("choices").path(0).path("message").path("content").asText("").strip();
            if (text.isEmpty()) throw new IllegalStateException("Nhà cung cấp chưa trả về gợi ý.");
            return text;
        } catch (HttpTimeoutException ex) {
            throw new IllegalStateException("Nhà cung cấp gợi ý phản hồi quá chậm.");
        } catch (IOException | IllegalArgumentException ex) {
            throw new IllegalStateException("Không thể đọc phản hồi từ nhà cung cấp gợi ý.");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Yêu cầu gợi ý đã bị gián đoạn.");
        }
    }
}
