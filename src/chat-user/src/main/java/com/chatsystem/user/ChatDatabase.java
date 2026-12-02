package com.chatsystem.user;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Map;
import java.util.Properties;

final class ChatDatabase {
    private final String url;
    private final Properties connectionProperties = new Properties();

    ChatDatabase() {
        Map<String, String> environment = System.getenv();
        url = environment.getOrDefault("CHATSYSTEM_DB_URL", "").strip();
        connectionProperties.setProperty("user", environment.getOrDefault("CHATSYSTEM_DB_USER", "postgres"));
        connectionProperties.setProperty("password", environment.getOrDefault("CHATSYSTEM_DB_PASSWORD", ""));
        connectionProperties.setProperty("connectTimeout", "5");
        connectionProperties.setProperty("socketTimeout", "10");
    }

    boolean isConfigured() {
        return url.startsWith("jdbc:postgresql:");
    }

    Connection openConnection() throws SQLException {
        return DriverManager.getConnection(url, connectionProperties);
    }
}
