package com.chatsystem.user;

import java.util.UUID;

/**
 * Holds a single JVM-process-scoped launch identifier ({@link UUID}) generated once
 * when the Swing desktop application starts.
 * Used with {@code app_open_events(launch_id, user_id)} so each process launch is
 * counted at most once per authenticated account regardless of screen navigation,
 * refreshes, socket reconnects, or re-logins within the same process.
 */
public final class AppLaunchContext {

    private static final UUID PROCESS_LAUNCH_ID = UUID.randomUUID();

    private AppLaunchContext() {
    }

    public static String currentLaunchId() {
        return PROCESS_LAUNCH_ID.toString();
    }
}
