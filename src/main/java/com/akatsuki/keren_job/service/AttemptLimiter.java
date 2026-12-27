package com.akatsuki.keren_job.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Counts attempts per key inside a sliding window, in memory.
 *
 * <p>The app runs as a single replica, so one map is enough. A restart forgets
 * the counts, which only hands an attacker back the window it already used.</p>
 */
public class AttemptLimiter {

    private final int maxAttempts;
    private final Duration window;
    private final Clock clock;
    private final Map<String, Deque<Instant>> attempts = new ConcurrentHashMap<>();

    public AttemptLimiter(int maxAttempts, Duration window) {
        this(maxAttempts, window, Clock.systemUTC());
    }

    AttemptLimiter(int maxAttempts, Duration window, Clock clock) {
        this.maxAttempts = maxAttempts;
        this.window = window;
        this.clock = clock;
    }

    /** True when the key has already used up its attempts inside the window. */
    public boolean isBlocked(String key) {
        Deque<Instant> recent = attempts.computeIfAbsent(key(key), k -> new ArrayDeque<>());
        synchronized (recent) {
            prune(recent);
            return recent.size() >= maxAttempts;
        }
    }

    /** Counts one more attempt for the key. */
    public void record(String key) {
        Deque<Instant> recent = attempts.computeIfAbsent(key(key), k -> new ArrayDeque<>());
        synchronized (recent) {
            prune(recent);
            recent.addLast(clock.instant());
        }
    }

    /** Forgets the key, so a successful sign-in starts its count again. */
    public void clear(String key) {
        attempts.remove(key(key));
    }

    private void prune(Deque<Instant> recent) {
        Instant cutoff = clock.instant().minus(window);
        while (!recent.isEmpty() && recent.peekFirst().isBefore(cutoff)) {
            recent.removeFirst();
        }
    }

    private static String key(String key) {
        return key == null ? "" : key;
    }
}
