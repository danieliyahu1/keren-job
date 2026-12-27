package com.akatsuki.keren_job.service;

import com.akatsuki.keren_job.store.InMemoryAppStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class AutoApplyPauseServiceTest {

    private InMemoryAppStore store;
    private AutoApplyPauseService pauseService;

    @BeforeEach
    void setUp() {
        store = new InMemoryAppStore();
        Instant now = Instant.parse("2026-12-27T10:00:00Z");
        store.createAccount("u1", "a@x.com", "h", now);
        store.createAccount("u2", "b@x.com", "h", now);
        store.setAutoApply("u1", true);
        store.setAutoApply("u2", true);
        pauseService = new AutoApplyPauseService(store);
    }

    @Test
    @DisplayName("the board's token is created once and stays the same for that account")
    void tokenIsStable() {
        String token = pauseService.tokenFor("u1");

        assertThat(token).hasSize(43).doesNotContain("+", "/", "=");
        assertThat(pauseService.tokenFor("u1")).isEqualTo(token);
        assertThat(pauseService.tokenFor("u2")).isNotEqualTo(token);
        assertThat(pauseService.tokenFor(null)).isEmpty();
    }

    @Test
    @DisplayName("the link turns auto-apply off for its own account only")
    void pauseStopsThatAccount() {
        String token = pauseService.tokenFor("u1");

        assertThat(pauseService.pause(token)).isTrue();

        assertThat(store.findAccountById("u1").orElseThrow().autoApply()).isFalse();
        assertThat(store.findAccountById("u2").orElseThrow().autoApply()).isTrue();
    }

    @Test
    @DisplayName("pausing twice still reports success, so a bookmarked link keeps working")
    void pauseIsRepeatable() {
        String token = pauseService.tokenFor("u1");

        assertThat(pauseService.pause(token)).isTrue();
        assertThat(pauseService.pause(token)).isTrue();
    }

    @Test
    @DisplayName("an unknown, empty or missing token changes nothing")
    void unknownTokenDoesNothing() {
        pauseService.tokenFor("u1");

        assertThat(pauseService.pause("not-a-real-token")).isFalse();
        assertThat(pauseService.pause("")).isFalse();
        assertThat(pauseService.pause(null)).isFalse();
        assertThat(store.findAccountById("u1").orElseThrow().autoApply()).isTrue();
    }
}
