package com.akatsuki.keren_job.service;

import com.akatsuki.keren_job.domain.Account;
import com.akatsuki.keren_job.store.InMemoryAppStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AuthServiceTest {

    private InMemoryAppStore store;
    private AuthService authService;

    @BeforeEach
    void setUp() {
        store = new InMemoryAppStore();
        authService = new AuthService(store);
    }

    @Test
    @DisplayName("first login creates an account with a normalized email and a hashed password")
    void firstLoginRegisters() {
        Account account = authService.loginOrRegister("  User@Example.COM ", "password123");

        assertThat(account.email()).isEqualTo("user@example.com");
        assertThat(account.autoApply()).isFalse();
        assertThat(account.passwordHash()).isNotEqualTo("password123").startsWith("$2");
        assertThat(store.findAccountByEmail("user@example.com")).contains(account);
    }

    @Test
    @DisplayName("a returning user signs in to the same account")
    void returningUserLogsIn() {
        Account first = authService.loginOrRegister("user@example.com", "password123");

        Account second = authService.loginOrRegister("USER@example.com", "password123");

        assertThat(second.id()).isEqualTo(first.id());
    }

    @Test
    @DisplayName("a wrong password is rejected")
    void wrongPasswordIsRejected() {
        authService.loginOrRegister("user@example.com", "password123");

        assertRejected("user@example.com", "different123", "Wrong email or password.");
    }

    @Test
    @DisplayName("invalid email and short password get clear messages")
    void inputValidation() {
        assertRejected("not-an-email", "password123", "Enter a valid email.");
        assertRejected("user@example.com", "short", "Use at least 8 characters for the password.");
        assertRejected(null, null, "Enter a valid email.");
    }

    private void assertRejected(String email, String password, String message) {
        assertThatThrownBy(() -> authService.loginOrRegister(email, password))
                .isInstanceOf(UserMessageException.class)
                .hasMessage(message);
    }
}
