package com.chatsystem.server.service;

import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

@Component
public class DirectActivity {
    private static final long WAIT_NANOS = Duration.ofSeconds(10).toNanos();

    private static final class Inbox {
        long revision;
    }

    private final ConcurrentHashMap<String, Inbox> inboxes = new ConcurrentHashMap<>();

    public void changed(String username) {
        var inbox = inbox(username);
        synchronized (inbox) {
            inbox.revision++;
            inbox.notifyAll();
        }
    }

    public long await(String username, long previousRevision) throws InterruptedException {
        var inbox = inbox(username);
        synchronized (inbox) {
            long deadline = System.nanoTime() + WAIT_NANOS;
            long remaining;
            while (inbox.revision == previousRevision && (remaining = deadline - System.nanoTime()) > 0) {
                TimeUnit.NANOSECONDS.timedWait(inbox, remaining);
            }
            return inbox.revision;
        }
    }

    private Inbox inbox(String username) {
        return inboxes.computeIfAbsent(username.toLowerCase(java.util.Locale.ROOT), ignored -> new Inbox());
    }
}
