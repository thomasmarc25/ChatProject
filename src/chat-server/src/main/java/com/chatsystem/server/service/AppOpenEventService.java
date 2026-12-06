package com.chatsystem.server.service;

import com.chatsystem.server.repository.AppOpenEventRepository;
import com.chatsystem.server.repository.AppOpenEventRepository.AppOpenRecord;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * Validates client process {@code launch_id} UUIDs and records at most one
 * {@code app_open_events} row per {@code (launch_id, user_id)} in PostgreSQL.
 */
@Service
public class AppOpenEventService {

    private final AppOpenEventRepository repository;

    public AppOpenEventService(AppOpenEventRepository repository) {
        this.repository = repository;
    }

    @Transactional
    public AppOpenRecord recordAppOpen(long userId, String rawLaunchId) {
        UUID launchUuid = parseLaunchId(rawLaunchId);
        return repository.recordIfAbsent(launchUuid, userId);
    }

    public static UUID parseLaunchId(String rawLaunchId) {
        if (rawLaunchId == null || rawLaunchId.isBlank()) {
            throw new IllegalArgumentException("Thiếu mã khởi chạy ứng dụng (launchId).");
        }
        try {
            return UUID.fromString(rawLaunchId.strip());
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Mã khởi chạy ứng dụng (launchId) không đúng định dạng UUID.");
        }
    }
}
