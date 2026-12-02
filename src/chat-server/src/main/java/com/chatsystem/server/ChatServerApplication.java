package com.chatsystem.server;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

/**
 * Spring Boot entry point for the ChatSystem TCP + JSON server.
 * Runs without an embedded HTTP/WebSocket container ({@code spring.main.web-application-type=none})
 * and serves Swing desktop clients over regular TCP sockets backed by PostgreSQL via JdbcTemplate.
 */
@SpringBootApplication
public class ChatServerApplication {

    @Bean
    public ObjectMapper objectMapper() {
        return new ObjectMapper();
    }

    public static void main(String[] args) {
        SpringApplication.run(ChatServerApplication.class, args);
    }
}
