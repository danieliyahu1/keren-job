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

        assertThatThrownBy(() -> authService.loginOrRegister("user@example.com", "different123"))
                .isInstanceOf(UserMessageException.class)
                .hasMessage("Wrong email or password.");
    }

    @Test
    @DisplayName("invalid email and short password get clear messages")
    void inputValidation() {
        assertThatThrownBy(() -> authService.loginOrRegister("not-an-email", "password123"))
                .isInstanceOf(UserMessageException.class)
                .hasMessage("Enter a valid email.");
        assertThatThrownBy(() -> authService.loginOrRegister("user@example.com", "short"))
                .isInstanceOf(UserMessageException.class)
                .hasMessage("Use at least 8 characters for the password.");
        assertThatThrownBy(() -> authService.loginOrRegister(null, null))
                .isInstanceOf(UserMessageException.class)
                .hasMessage("Enter a valid email.");
    }
}
