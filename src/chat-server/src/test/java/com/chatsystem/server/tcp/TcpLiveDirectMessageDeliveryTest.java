package com.chatsystem.server.tcp;

import com.chatsystem.server.dto.DirectMessageDto;
import com.chatsystem.server.dto.RegisteredUserDto;
import com.chatsystem.server.service.AccountRegistrationService;
import com.chatsystem.server.service.AdminUserService;
import com.chatsystem.server.service.AuthService;
import com.chatsystem.server.service.DirectMessageService;
import com.chatsystem.server.service.ForgotPasswordService;
import com.chatsystem.server.service.PresenceService;
import com.chatsystem.server.service.UserProfileService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TcpLiveDirectMessageDeliveryTest {

    @Test
    void pushesDirectMessageAfterPersistenceAndDoesNotPushOnPersistFailure() throws Exception {
        DirectMessageService dmService = mock(DirectMessageService.class);
        AuthService authService = mock(AuthService.class);
        ObjectMapper mapper = new ObjectMapper();

        RegisteredUserDto alice = new RegisteredUserDto(
                10L, "alice", "Nguyễn Lan Anh", "alice@test.local",
                null, null, "FEMALE", "USER", "2026-12-06T10:00:00+07:00"
        );
        RegisteredUserDto bob = new RegisteredUserDto(
                20L, "bob", "Trần Gia Huy", "bob@test.local",
                null, null, "MALE", "USER", "2026-12-06T10:00:00+07:00"
        );

        when(authService.requireAuthenticatedUser("tok-alice")).thenReturn(alice);
        when(authService.requireAuthenticatedUser("tok-bob")).thenReturn(bob);
        when(authService.isSessionActive("tok-bob")).thenReturn(true);
        when(dmService.sendDirectMessage("alice", "bob", "Xin chào Huy!"))
                .thenReturn(new DirectMessageDto(
                        77L, "alice", "Nguyễn Lan Anh", "bob",
                        "Xin chào Huy!", "2026-12-06T20:45:00+07:00"
                ));
        when(dmService.sendDirectMessage("alice", "bob", "FAIL_PERSIST"))
                .thenThrow(new IllegalStateException("Không thể nhắn tin do tồn tại trạng thái chặn."));

        TcpSocketServer server = new TcpSocketServer(
                dmService,
                mock(AccountRegistrationService.class),
                authService,
                mock(PresenceService.class),
                mock(UserProfileService.class),
                mock(ForgotPasswordService.class),
                mock(AdminUserService.class),
                mapper,
                "127.0.0.1",
                0,
                true,
                15_000
        );
        server.start();
        try {
            int port = server.getBoundPort();
            assertTrue(port > 0);

            // 1. Bob opens live presence socket
            try (Socket bobSocket = new Socket("127.0.0.1", port)) {
                bobSocket.setSoTimeout(3_000);
                BufferedWriter bobOut = new BufferedWriter(new OutputStreamWriter(bobSocket.getOutputStream(), StandardCharsets.UTF_8));
                BufferedReader bobIn = new BufferedReader(new InputStreamReader(bobSocket.getInputStream(), StandardCharsets.UTF_8));

                bobOut.write("{\"type\":\"ATTACH_PRESENCE\",\"sessionToken\":\"tok-bob\"}\n");
                bobOut.flush();
                JsonNode attachResp = mapper.readTree(bobIn.readLine());
                assertTrue(attachResp.path("ok").asBoolean());
                assertEquals("ATTACH_PRESENCE_RESULT", attachResp.path("type").asText());

                // 2. Alice sends a message that FAILS persistence -> Bob must NOT receive any push
                try (Socket aliceFailSocket = new Socket("127.0.0.1", port)) {
                    aliceFailSocket.setSoTimeout(3_000);
                    BufferedWriter aOut = new BufferedWriter(new OutputStreamWriter(aliceFailSocket.getOutputStream(), StandardCharsets.UTF_8));
                    BufferedReader aIn = new BufferedReader(new InputStreamReader(aliceFailSocket.getInputStream(), StandardCharsets.UTF_8));
                    aOut.write("{\"type\":\"SEND_DIRECT_MESSAGE\",\"sessionToken\":\"tok-alice\",\"senderUsername\":\"alice\",\"receiverUsername\":\"bob\",\"content\":\"FAIL_PERSIST\"}\n");
                    aOut.flush();
                    JsonNode failResp = mapper.readTree(aIn.readLine());
                    assertFalse(failResp.path("ok").asBoolean());
                }
                bobSocket.setSoTimeout(350);
                assertThrows(SocketTimeoutException.class, bobIn::readLine);

                // 3. Alice sends a valid persisted message -> Bob receives DIRECT_MESSAGE_RECEIVED immediately
                bobSocket.setSoTimeout(3_000);
                try (Socket aliceOkSocket = new Socket("127.0.0.1", port)) {
                    aliceOkSocket.setSoTimeout(3_000);
                    BufferedWriter aOut = new BufferedWriter(new OutputStreamWriter(aliceOkSocket.getOutputStream(), StandardCharsets.UTF_8));
                    BufferedReader aIn = new BufferedReader(new InputStreamReader(aliceOkSocket.getInputStream(), StandardCharsets.UTF_8));
                    aOut.write("{\"type\":\"SEND_DIRECT_MESSAGE\",\"sessionToken\":\"tok-alice\",\"senderUsername\":\"alice\",\"receiverUsername\":\"bob\",\"content\":\"Xin chào Huy!\"}\n");
                    aOut.flush();
                    JsonNode okResp = mapper.readTree(aIn.readLine());
                    assertTrue(okResp.path("ok").asBoolean());
                    assertEquals(77L, okResp.path("message").path("id").asLong());
                }

                JsonNode pushed = mapper.readTree(bobIn.readLine());
                assertTrue(pushed.path("ok").asBoolean());
                assertEquals("DIRECT_MESSAGE_RECEIVED", pushed.path("type").asText());
                assertEquals(77L, pushed.path("message").path("id").asLong());
                assertEquals("alice", pushed.path("message").path("senderUsername").asText());
                assertEquals("Xin chào Huy!", pushed.path("message").path("content").asText());
            }
        } finally {
            server.stop();
        }
    }
}
