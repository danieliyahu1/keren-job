package com.akatsuki.keren_job.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

class AttemptLimiterTest {

    private static final Duration WINDOW = Duration.ofMinutes(15);

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-27T10:00:00Z"));

    @Test
    @DisplayName("the key is free until its last attempt, then blocked")
    void blocksAtTheLimit() {
        AttemptLimiter limiter = new AttemptLimiter(3, WINDOW, clock);

        limiter.record("a@b.c");
        limiter.record("a@b.c");
        assertThat(limiter.isBlocked("a@b.c")).isFalse();

        limiter.record("a@b.c");
        assertThat(limiter.isBlocked("a@b.c")).isTrue();
    }

    @Test
    @DisplayName("the block lifts once the window has passed")
    void unblocksAfterTheWindow() {
        AttemptLimiter limiter = new AttemptLimiter(2, WINDOW, clock);
        limiter.record("a@b.c");
        limiter.record("a@b.c");
        assertThat(limiter.isBlocked("a@b.c")).isTrue();

        clock.advance(Duration.ofMinutes(14));
        assertThat(limiter.isBlocked("a@b.c")).isTrue();

        clock.advance(Duration.ofMinutes(2));
        assertThat(limiter.isBlocked("a@b.c")).isFalse();
    }

    @Test
    @DisplayName("attempts that fall out of the window stop counting")
    void oldAttemptsDoNotCount() {
        AttemptLimiter limiter = new AttemptLimiter(2, WINDOW, clock);
        limiter.record("a@b.c");
        clock.advance(Duration.ofMinutes(10));
        limiter.record("a@b.c");
        assertThat(limiter.isBlocked("a@b.c")).isTrue();

        clock.advance(Duration.ofMinutes(6));
        assertThat(limiter.isBlocked("a@b.c")).isFalse();
        limiter.record("a@b.c");
        assertThat(limiter.isBlocked("a@b.c")).isTrue();
    }

    @Test
    @DisplayName("clearing a key forgets its attempts, and keys are counted apart")
    void clearAndIndependentKeys() {
        AttemptLimiter limiter = new AttemptLimiter(1, WINDOW, clock);

        limiter.record("a@b.c");
        assertThat(limiter.isBlocked("a@b.c")).isTrue();
        assertThat(limiter.isBlocked("other@b.c")).isFalse();

        limiter.clear("a@b.c");
        assertThat(limiter.isBlocked("a@b.c")).isFalse();
    }

    @Test
    @DisplayName("a missing key is counted like any other instead of failing")
    void nullKeyIsUsable() {
        AttemptLimiter limiter = new AttemptLimiter(1, WINDOW, clock);

        limiter.record(null);
        assertThat(limiter.isBlocked(null)).isTrue();
        limiter.clear(null);
        assertThat(limiter.isBlocked(null)).isFalse();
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
