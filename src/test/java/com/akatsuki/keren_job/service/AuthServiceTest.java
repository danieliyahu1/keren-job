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
    @DisplayName("registration creates an account with a normalized email and a hashed password")
    void registrationCreatesAccount() {
        Account account = authService.register("  User@Example.COM ", "password123");

        assertThat(account.email()).isEqualTo("user@example.com");
        assertThat(account.autoApply()).isFalse();
        assertThat(account.passwordHash()).isNotEqualTo("password123").startsWith("$2");
        assertThat(store.findAccountByEmail("user@example.com")).contains(account);
    }

    @Test
    @DisplayName("registering an existing email is rejected instead of overwriting it")
    void duplicateRegistrationIsRejected() {
        authService.register("user@example.com", "password123");

        assertThatThrownBy(() -> authService.register("USER@example.com", "password456"))
                .isInstanceOf(UserMessageException.class)
                .hasMessage("An account with this email already exists. Sign in instead.");
    }

    @Test
    @DisplayName("a returning user signs in to the same account")
    void returningUserSignsIn() {
        Account first = authService.register("user@example.com", "password123");

        Account second = authService.login("USER@example.com", "password123");

        assertThat(second.id()).isEqualTo(first.id());
    }

    @Test
    @DisplayName("a wrong password or unknown email gets the same rejection")
    void wrongCredentialsAreRejected() {
        authService.register("user@example.com", "password123");

        assertThatThrownBy(() -> authService.login("user@example.com", "different123"))
                .isInstanceOf(UserMessageException.class)
                .hasMessage("Wrong email or password.");
        assertThatThrownBy(() -> authService.login("other@example.com", "password123"))
                .isInstanceOf(UserMessageException.class)
                .hasMessage("Wrong email or password.");
    }

    @Test
    @DisplayName("invalid email shapes and short passwords get clear messages")
    void inputValidation() {
        assertRejected("not-an-email", "password123", "Enter a valid email.");
        assertRejected("a@b", "password123", "Enter a valid email.");
        assertRejected("a@b.", "password123", "Enter a valid email.");
        assertRejected("a b@c.d", "password123", "Enter a valid email.");
        assertRejected("user@example.com", "short", "Use at least 8 characters for the password.");
        assertRejected(null, null, "Enter a valid email.");
    }

    private void assertRejected(String email, String password, String message) {
        assertThatThrownBy(() -> authService.register(email, password))
                .isInstanceOf(UserMessageException.class)
                .hasMessage(message);
    }
}
