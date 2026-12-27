package com.akatsuki.keren_job.service;

import com.akatsuki.keren_job.domain.Account;
import com.akatsuki.keren_job.store.InMemoryAppStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AuthServiceTest {

    private static final String ADDRESS = "203.0.113.7";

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
        Account account = authService.register("  User@Example.COM ", "password123", ADDRESS);

        assertThat(account.email()).isEqualTo("user@example.com");
        assertThat(account.autoApply()).isFalse();
        assertThat(account.passwordHash()).isNotEqualTo("password123").startsWith("$2");
        assertThat(store.findAccountByEmail("user@example.com")).contains(account);
    }

    @Test
    @DisplayName("registering an existing email is rejected instead of overwriting it")
    void duplicateRegistrationIsRejected() {
        authService.register("user@example.com", "password123", ADDRESS);

        assertThatThrownBy(() -> authService.register("USER@example.com", "password456", ADDRESS))
                .isInstanceOf(UserMessageException.class)
                .hasMessage("An account with this email already exists. Sign in instead.");
    }

    @Test
    @DisplayName("a returning user signs in to the same account")
    void returningUserSignsIn() {
        Account first = authService.register("user@example.com", "password123", ADDRESS);

        Account second = authService.login("USER@example.com", "password123", ADDRESS);

        assertThat(second.id()).isEqualTo(first.id());
    }

    @Test
    @DisplayName("a wrong password or unknown email gets the same rejection")
    void wrongCredentialsAreRejected() {
        authService.register("user@example.com", "password123", ADDRESS);

        assertThatThrownBy(() -> authService.login("user@example.com", "different123", ADDRESS))
                .isInstanceOf(UserMessageException.class)
                .hasMessage("Wrong email or password.");
        assertThatThrownBy(() -> authService.login("other@example.com", "password123", ADDRESS))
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

    @Test
    @DisplayName("five wrong passwords for one email stop even the right password")
    void repeatedFailuresAreThrottled() {
        authService.register("user@example.com", "password123", ADDRESS);

        for (int attempt = 0; attempt < 5; attempt++) {
            assertThatThrownBy(() -> authService.login("user@example.com", "wrong-password", ADDRESS))
                    .isInstanceOf(UserMessageException.class)
                    .hasMessage("Wrong email or password.");
        }

        assertThatThrownBy(() -> authService.login("user@example.com", "password123", ADDRESS))
                .isInstanceOf(UserMessageException.class)
                .hasMessage(AuthService.TOO_MANY_SIGN_INS);
    }

    @Test
    @DisplayName("a sign-in that succeeds clears the email's failures")
    void successClearsFailures() {
        authService.register("user@example.com", "password123", ADDRESS);

        for (int attempt = 0; attempt < 4; attempt++) {
            assertThatThrownBy(() -> authService.login("user@example.com", "wrong-password", ADDRESS))
                    .isInstanceOf(UserMessageException.class);
        }
        assertThat(authService.login("user@example.com", "password123", ADDRESS).email())
                .isEqualTo("user@example.com");

        for (int attempt = 0; attempt < 4; attempt++) {
            assertThatThrownBy(() -> authService.login("user@example.com", "wrong-password", ADDRESS))
                    .isInstanceOf(UserMessageException.class)
                    .hasMessage("Wrong email or password.");
        }
    }

    @Test
    @DisplayName("one email being throttled leaves the other accounts alone")
    void throttleIsPerEmail() {
        authService.register("user@example.com", "password123", ADDRESS);
        authService.register("other@example.com", "password123", ADDRESS);

        for (int attempt = 0; attempt < 5; attempt++) {
            assertThatThrownBy(() -> authService.login("user@example.com", "wrong-password", ADDRESS))
                    .isInstanceOf(UserMessageException.class);
        }

        assertThat(authService.login("other@example.com", "password123", ADDRESS).email())
                .isEqualTo("other@example.com");
    }

    @Test
    @DisplayName("twenty failures from one address stop sign-ins for any email")
    void throttleIsPerAddress() {
        authService.register("user@example.com", "password123", ADDRESS);

        for (int attempt = 0; attempt < 20; attempt++) {
            String unknown = "nobody" + attempt + "@example.com";
            assertThatThrownBy(() -> authService.login(unknown, "wrong-password", ADDRESS))
                    .isInstanceOf(UserMessageException.class);
        }

        assertThatThrownBy(() -> authService.login("user@example.com", "password123", ADDRESS))
                .isInstanceOf(UserMessageException.class)
                .hasMessage(AuthService.TOO_MANY_SIGN_INS);
    }

    @Test
    @DisplayName("ten new accounts from one address are the limit for the hour")
    void registrationIsLimitedPerAddress() {
        for (int account = 0; account < 10; account++) {
            authService.register("user" + account + "@example.com", "password123", ADDRESS);
        }

        assertThatThrownBy(() -> authService.register("one-more@example.com", "password123", ADDRESS))
                .isInstanceOf(UserMessageException.class)
                .hasMessage(AuthService.TOO_MANY_ACCOUNTS);
        assertThat(authService.register("elsewhere@example.com", "password123", "198.51.100.9").email())
                .isEqualTo("elsewhere@example.com");
    }

    private void assertRejected(String email, String password, String message) {
        assertThatThrownBy(() -> authService.register(email, password, ADDRESS))
                .isInstanceOf(UserMessageException.class)
                .hasMessage(message);
    }
}
