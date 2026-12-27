package com.akatsuki.keren_job.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Counts attempts per key inside a sliding window, in memory.
 *
 * <p>The app runs as a single replica, so one map is enough. A restart forgets
 * the counts, which only hands an attacker back the window it already used.
 * Each value is an immutable list replaced through {@code compute}, so taking a
 * slot is one atomic step: two requests racing on the same key cannot both pass
 * a check the other has not yet recorded. Every slot carries an id, so handing
 * one back gives up exactly the slot that attempt took, not whichever is newest.</p>
 *
 * <p>The map is capped: a request that pushes it past {@link #MAX_KEYS} first
 * drops the keys whose attempts have all expired, then the keys whose newest
 * attempt is oldest, so a stream of made-up emails cannot grow it without bound.</p>
 */
public class AttemptLimiter {

    /** The most keys one limiter tracks before it starts evicting. */
    static final int MAX_KEYS = 10_000;

    private static final AtomicLong SEQUENCE = new AtomicLong();
    /** Returned by {@link #tryRecord} when the key had no slot left. */
    public static final long REFUSED = -1L;

    private record Slot(Instant at, long id) {
    }

    private final int maxAttempts;
    private final Duration window;
    private final Clock clock;
    private final Map<String, List<Slot>> attempts = new ConcurrentHashMap<>();

    public AttemptLimiter(int maxAttempts, Duration window) {
        this(maxAttempts, window, Clock.systemUTC());
    }

    AttemptLimiter(int maxAttempts, Duration window, Clock clock) {
        this.maxAttempts = maxAttempts;
        this.window = window;
        this.clock = clock;
    }

    /**
     * Takes one slot for the key and returns its id, or {@link #REFUSED} when the key had already
     * used its attempts inside the window. Nothing is recorded in the refused case.
     */
    public long tryRecord(String key) {
        AtomicLong taken = new AtomicLong(REFUSED);
        attempts.compute(key(key), (tracked, recent) -> {
            List<Slot> kept = new ArrayList<>(withinWindow(recent));
            if (kept.size() >= maxAttempts) {
                return List.copyOf(kept);
            }
            long id = SEQUENCE.incrementAndGet();
            kept.add(new Slot(clock.instant(), id));
            taken.set(id);
            return List.copyOf(kept);
        });
        if (taken.get() != REFUSED && attempts.size() > MAX_KEYS) {
            evict();
        }
        return taken.get();
    }

    /** Hands back one slot, for an attempt that turned out not to count. */
    public void release(String key, long slot) {
        if (slot == REFUSED) {
            return;
        }
        attempts.computeIfPresent(key(key), (tracked, recent) -> {
            List<Slot> kept = new ArrayList<>(withinWindow(recent));
            kept.removeIf(entry -> entry.id() == slot);
            return kept.isEmpty() ? null : List.copyOf(kept);
        });
    }

    /** Forgets the key, so a successful sign-in starts its count again. */
    public void clear(String key) {
        attempts.remove(key(key));
    }

    /** Drops expired keys, then the keys with the oldest attempts, until the map fits. */
    private void evict() {
        attempts.entrySet().removeIf(entry -> withinWindow(entry.getValue()).isEmpty());
        int excess = attempts.size() - MAX_KEYS;
        if (excess <= 0) {
            return;
        }
        List<String> oldest = attempts.entrySet().stream()
                .sorted(Comparator.comparing(entry -> newest(entry.getValue())))
                .limit(excess)
                .map(Map.Entry::getKey)
                .toList();
        oldest.forEach(attempts::remove);
    }

    /** The attempts still inside the window, oldest first. */
    private List<Slot> withinWindow(List<Slot> recent) {
        if (recent == null) {
            return List.of();
        }
        Instant cutoff = clock.instant().minus(window);
        return recent.stream().filter(slot -> !slot.at().isBefore(cutoff)).toList();
    }

    private static Instant newest(List<Slot> recent) {
        return recent.isEmpty() ? Instant.EPOCH : recent.get(recent.size() - 1).at();
    }

    private static String key(String key) {
        return key == null ? "" : key;
    }
}
