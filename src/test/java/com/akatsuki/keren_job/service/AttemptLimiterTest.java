package com.akatsuki.keren_job.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AttemptLimiterTest {

    private static final Duration WINDOW = Duration.ofMinutes(15);

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-27T10:00:00Z"));

    @Test
    @DisplayName("an email gets its attempts, and the block lifts once the window has passed")
    void blocksAtTheLimitAndLiftsAfterTheWindow() {
        AttemptLimiter limiter = limiter(2);

        assertThat(useUp(limiter, "a@b.c", 1)).isFalse();
        assertThat(useUp(limiter, "a@b.c", 1)).isTrue();

        clock.advance(Duration.ofMinutes(14));
        assertThat(limiter.isBlocked("a@b.c")).isTrue();
        clock.advance(Duration.ofMinutes(2));
        assertThat(limiter.isBlocked("a@b.c")).isFalse();
    }

    @Test
    @DisplayName("attempts that fall out of the window stop counting")
    void oldAttemptsDoNotCount() {
        AttemptLimiter limiter = limiter(2);
        limiter.record("a@b.c");

        clock.advance(Duration.ofMinutes(10));
        assertThat(useUp(limiter, "a@b.c", 1)).isTrue();

        clock.advance(Duration.ofMinutes(6));
        assertThat(limiter.isBlocked("a@b.c")).as("the first attempt is now out of the window").isFalse();
        assertThat(useUp(limiter, "a@b.c", 1)).as("two attempts are inside it again").isTrue();
    }

    @Test
    @DisplayName("clearing one key forgets it, leaves the other keys alone, and tolerates a missing key")
    void clearingForgetsOneKey() {
        AttemptLimiter limiter = limiter(1);
        limiter.record("a@b.c");
        limiter.record("other@b.c");
        limiter.record(null);

        limiter.clear("a@b.c");
        limiter.clear(null);

        assertThat(List.of(limiter.isBlocked("a@b.c"), limiter.isBlocked("other@b.c"), limiter.isBlocked(null)))
                .containsExactly(false, true, false);
    }

    private AttemptLimiter limiter(int maxAttempts) {
        return new AttemptLimiter(maxAttempts, WINDOW, clock);
    }

    /** Records {@code times} attempts on the key and reports whether it is blocked after them. */
    private static boolean useUp(AttemptLimiter limiter, String key, int times) {
        for (int attempt = 0; attempt < times; attempt++) {
            limiter.record(key);
        }
        return limiter.isBlocked(key);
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
