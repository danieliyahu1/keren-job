package com.akatsuki.keren_job.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

class AttemptLimiterTest {

    private static final Duration WINDOW = Duration.ofMinutes(15);

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-27T10:00:00Z"));

    @Test
    @DisplayName("a key gets its attempts, and the block lifts once the window has passed")
    void blocksAtTheLimitAndLiftsAfterTheWindow() {
        AttemptLimiter limiter = limiter(2);

        assertThat(taken(limiter, "a@b.c", 2)).hasSize(2).allMatch(id -> id >= 0);
        assertThat(limiter.tryRecord("a@b.c")).isEqualTo(AttemptLimiter.REFUSED);

        clock.advance(Duration.ofMinutes(14));
        assertThat(limiter.tryRecord("a@b.c")).isEqualTo(AttemptLimiter.REFUSED);
        clock.advance(Duration.ofMinutes(2));
        assertThat(limiter.tryRecord("a@b.c")).isNotEqualTo(AttemptLimiter.REFUSED);
    }

    @Test
    @DisplayName("attempts that fall out of the window stop counting")
    void oldAttemptsDoNotCount() {
        AttemptLimiter limiter = limiter(2);
        assertThat(limiter.tryRecord("a@b.c")).isNotEqualTo(AttemptLimiter.REFUSED);

        clock.advance(Duration.ofMinutes(10));
        assertThat(limiter.tryRecord("a@b.c")).isNotEqualTo(AttemptLimiter.REFUSED);
        assertThat(limiter.tryRecord("a@b.c")).isEqualTo(AttemptLimiter.REFUSED);

        clock.advance(Duration.ofMinutes(6));
        assertThat(limiter.tryRecord("a@b.c")).as("the first attempt is now out of the window")
                .isNotEqualTo(AttemptLimiter.REFUSED);
    }

    @Test
    @DisplayName("handing back a slot frees exactly that one, and a refused slot frees nothing")
    void releaseFreesOnlyItsOwnSlot() {
        AttemptLimiter limiter = limiter(2);
        long first = limiter.tryRecord("a@b.c");
        long second = limiter.tryRecord("a@b.c");
        assertThat(limiter.tryRecord("a@b.c")).isEqualTo(AttemptLimiter.REFUSED);

        limiter.release("a@b.c", first);
        assertThat(limiter.tryRecord("a@b.c")).isNotEqualTo(AttemptLimiter.REFUSED);

        limiter.release("a@b.c", second);
        limiter.release("a@b.c", AttemptLimiter.REFUSED);
        assertThat(limiter.tryRecord("a@b.c")).isNotEqualTo(AttemptLimiter.REFUSED);
        assertThat(limiter.tryRecord("a@b.c")).as("one slot is still held").isEqualTo(AttemptLimiter.REFUSED);
    }

    @Test
    @DisplayName("clearing forgets the key, and keys are counted apart")
    void clearAndIndependentKeys() {
        AttemptLimiter limiter = limiter(1);
        assertThat(limiter.tryRecord("a@b.c")).isNotEqualTo(AttemptLimiter.REFUSED);
        assertThat(limiter.tryRecord("other@b.c")).isNotEqualTo(AttemptLimiter.REFUSED);
        assertThat(limiter.tryRecord(null)).isNotEqualTo(AttemptLimiter.REFUSED);
        assertThat(limiter.tryRecord("a@b.c")).isEqualTo(AttemptLimiter.REFUSED);

        limiter.clear("a@b.c");
        assertThat(limiter.tryRecord("a@b.c")).isNotEqualTo(AttemptLimiter.REFUSED);
    }

    @Test
    @DisplayName("racing requests cannot take more slots than the key has")
    void concurrentRequestsRespectTheLimit() throws Exception {
        AttemptLimiter limiter = limiter(5);
        List<Long> slots = race(24, () -> limiter.tryRecord("a@b.c"));

        assertThat(slots.stream().filter(id -> id != AttemptLimiter.REFUSED)).hasSize(5);
    }

    @Test
    @DisplayName("the map is capped: the oldest keys go first once it is full")
    void evictsTheOldestKeys() {
        AttemptLimiter limiter = limiter(1);
        assertThat(limiter.tryRecord("first")).isNotEqualTo(AttemptLimiter.REFUSED);
        clock.advance(Duration.ofSeconds(1));

        for (int key = 0; key <= AttemptLimiter.MAX_KEYS; key++) {
            limiter.tryRecord("key-" + key);
        }

        assertThat(limiter.tryRecord("first")).as("the oldest key was evicted, so it starts fresh")
                .isNotEqualTo(AttemptLimiter.REFUSED);
        assertThat(limiter.tryRecord("key-" + AttemptLimiter.MAX_KEYS)).as("the newest key is still there")
                .isEqualTo(AttemptLimiter.REFUSED);
    }

    private AttemptLimiter limiter(int maxAttempts) {
        return new AttemptLimiter(maxAttempts, WINDOW, clock);
    }

    private static List<Long> taken(AttemptLimiter limiter, String key, int times) {
        List<Long> slots = new ArrayList<>();
        for (int attempt = 0; attempt < times; attempt++) {
            slots.add(limiter.tryRecord(key));
        }
        return slots;
    }

    /** Runs the task on several threads at once and returns what each call produced. */
    static <T> List<T> race(int threads, Callable<T> task) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Callable<T>> calls = new ArrayList<>();
            for (int thread = 0; thread < threads; thread++) {
                calls.add(task);
            }
            List<T> results = new ArrayList<>();
            for (Future<T> future : pool.invokeAll(calls)) {
                results.add(future.get());
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    /** A clock the test moves forward by hand. */
    private static final class MutableClock extends Clock {

        private Instant instant;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        private void advance(Duration duration) {
            instant = instant.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}
