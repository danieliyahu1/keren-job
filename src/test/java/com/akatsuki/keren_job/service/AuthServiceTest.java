package com.akatsuki.keren_job.service;

import com.akatsuki.keren_job.domain.Account;
import com.akatsuki.keren_job.store.InMemoryAppStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AuthServiceTest {

    private static final String ADDRESS = "203.0.113.7";
    private static final String WRONG_PASSWORD = "wrong-password";
    private static final String RIGHT_PASSWORD = "password123";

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
        Account account = authService.register("  User@Example.COM ", RIGHT_PASSWORD, ADDRESS);

        assertThat(account.email()).isEqualTo("user@example.com");
        assertThat(account.autoApply()).isFalse();
        assertThat(account.passwordHash()).isNotEqualTo(RIGHT_PASSWORD).startsWith("$2");
        assertThat(store.findAccountByEmail("user@example.com")).contains(account);
    }

    @Test
    @DisplayName("registering an existing email is rejected instead of overwriting it")
    void duplicateRegistrationIsRejected() {
        authService.register("user@example.com", RIGHT_PASSWORD, ADDRESS);

        assertThatThrownBy(() -> authService.register("USER@example.com", "password456", ADDRESS))
                .isInstanceOf(UserMessageException.class)
                .hasMessage("An account with this email already exists. Sign in instead.");
    }

    @Test
    @DisplayName("a returning user signs in to the same account")
    void returningUserSignsIn() {
        Account first = authService.register("user@example.com", RIGHT_PASSWORD, ADDRESS);

        Account second = authService.login("USER@example.com", RIGHT_PASSWORD, ADDRESS);

        assertThat(second.id()).isEqualTo(first.id());
    }

    @Test
    @DisplayName("a wrong password or unknown email gets the same rejection")
    void wrongCredentialsAreRejected() {
        authService.register("user@example.com", RIGHT_PASSWORD, ADDRESS);

        assertThat(failedSignIns("user@example.com", WRONG_PASSWORD, ADDRESS, 1))
                .containsExactly("Wrong email or password.");
        assertThat(failedSignIns("nobody@example.com", RIGHT_PASSWORD, ADDRESS, 1))
                .containsExactly("Wrong email or password.");
    }

    @Test
    @DisplayName("invalid email shapes and short passwords get clear messages")
    void inputValidation() {
        assertRejected("not-an-email", RIGHT_PASSWORD, "Enter a valid email.");
        assertRejected("a@b", RIGHT_PASSWORD, "Enter a valid email.");
        assertRejected("a@b.", RIGHT_PASSWORD, "Enter a valid email.");
        assertRejected("a b@c.d", RIGHT_PASSWORD, "Enter a valid email.");
        assertRejected("user@example.com", "short", "Use at least 8 characters for the password.");
        assertRejected(null, null, "Enter a valid email.");
    }

    @Test
    @DisplayName("a successful sign-in clears the email's failures, and five in a row lock it")
    void failuresCountUntilASignInSucceeds() {
        authService.register("user@example.com", RIGHT_PASSWORD, ADDRESS);
        failedSignIns("user@example.com", WRONG_PASSWORD, ADDRESS, 4);

        assertThat(authService.login("user@example.com", RIGHT_PASSWORD, ADDRESS).email())
                .isEqualTo("user@example.com");

        assertThat(failedSignIns("user@example.com", WRONG_PASSWORD, ADDRESS, 5)).hasSize(5);
        assertThat(failedSignIns("user@example.com", RIGHT_PASSWORD, ADDRESS, 1))
                .containsExactly(AuthService.TOO_MANY_SIGN_INS);
    }

    @Test
    @DisplayName("one email being throttled leaves the other accounts alone")
    void throttleIsPerEmail() {
        authService.register("user@example.com", RIGHT_PASSWORD, ADDRESS);
        authService.register("other@example.com", RIGHT_PASSWORD, ADDRESS);
        failedSignIns("user@example.com", WRONG_PASSWORD, ADDRESS, 5);

        assertThat(authService.login("other@example.com", RIGHT_PASSWORD, ADDRESS).email())
                .isEqualTo("other@example.com");
    }

    @Test
    @DisplayName("twenty failed sign-ins from one address stop it for any email")
    void throttleIsPerAddress() {
        authService.register("user@example.com", RIGHT_PASSWORD, ADDRESS);

        for (int attempt = 0; attempt < 20; attempt++) {
            String unknown = "nobody" + attempt + "@example.com";
            failedSignIns(unknown, WRONG_PASSWORD, ADDRESS, 1);
        }

        assertThat(failedSignIns("user@example.com", RIGHT_PASSWORD, ADDRESS, 1))
                .containsExactly(AuthService.TOO_MANY_SIGN_INS);
    }

    @Test
    @DisplayName("a fumbled form does not count toward the sign-in lockout")
    void malformedSignInsDoNotCount() {
        authService.register("user@example.com", RIGHT_PASSWORD, ADDRESS);

        assertThat(failedSignIns("user@example.com", "short", ADDRESS, 8))
                .containsOnly("Use at least 8 characters for the password.");
        assertThat(failedSignIns("not-an-email", RIGHT_PASSWORD, ADDRESS, 8))
                .containsOnly("Enter a valid email.");

        assertThat(authService.login("user@example.com", RIGHT_PASSWORD, ADDRESS).email())
                .isEqualTo("user@example.com");
    }

    @Test
    @DisplayName("a visitor with no address is counted per email and never shares one bucket")
    void unnamedVisitorsAreCountedPerEmailOnly() {
        authService.register("user@example.com", RIGHT_PASSWORD, ADDRESS);

        for (int attempt = 0; attempt < 20; attempt++) {
            String unknown = "nobody" + attempt + "@example.com";
            failedSignIns(unknown, WRONG_PASSWORD, null, 1);
        }

        assertThat(authService.login("user@example.com", RIGHT_PASSWORD, null).email())
                .as("no address was shared, so the account is not locked by other visitors")
                .isEqualTo("user@example.com");
        assertThat(failedSignIns("user@example.com", WRONG_PASSWORD, null, 5)).hasSize(5);
        assertThat(failedSignIns("user@example.com", RIGHT_PASSWORD, null, 1))
                .containsExactly(AuthService.TOO_MANY_SIGN_INS);
    }

    @Test
    @DisplayName("ten new accounts from one address are the limit for the hour")
    void registrationIsLimitedPerAddress() {
        for (int account = 0; account < 10; account++) {
            authService.register("user" + account + "@example.com", RIGHT_PASSWORD, ADDRESS);
        }

        assertThatThrownBy(() -> authService.register("one-more@example.com", RIGHT_PASSWORD, ADDRESS))
                .isInstanceOf(UserMessageException.class)
                .hasMessage(AuthService.TOO_MANY_ACCOUNTS);
        assertThat(authService.register("elsewhere@example.com", RIGHT_PASSWORD, "198.51.100.9").email())
                .isEqualTo("elsewhere@example.com");
    }

    @Test
    @DisplayName("a fumbled sign-up form does not spend the address's quota")
    void malformedSignUpsDoNotCount() {
        for (int attempt = 0; attempt < 10; attempt++) {
            assertRejected("not-an-email-" + attempt, RIGHT_PASSWORD, "Enter a valid email.");
        }

        assertThat(authService.register("user@example.com", RIGHT_PASSWORD, ADDRESS).email())
                .isEqualTo("user@example.com");
    }

    @Test
    @DisplayName("retrying an email that already has an account does not spend the address's quota")
    void duplicateSignUpsDoNotCount() {
        authService.register("taken@example.com", RIGHT_PASSWORD, ADDRESS);

        for (int attempt = 0; attempt < 10; attempt++) {
            assertRejected("taken@example.com", RIGHT_PASSWORD, "An account with this email already exists. Sign in instead.");
        }

        assertThat(authService.register("fresh@example.com", RIGHT_PASSWORD, ADDRESS).email())
                .isEqualTo("fresh@example.com");
    }

    @Test
    @DisplayName("a sign-in refused for its email does not spend the address's budget")
    void blockedEmailDoesNotSpendTheAddressBudget() {
        authService.register("user@example.com", RIGHT_PASSWORD, ADDRESS);
        authService.register("other@example.com", RIGHT_PASSWORD, ADDRESS);
        failedSignIns("user@example.com", WRONG_PASSWORD, "198.51.100.10", 5);

        for (int attempt = 0; attempt < 25; attempt++) {
            assertThat(failedSignIns("user@example.com", WRONG_PASSWORD, "198.51.100.20", 1))
                    .containsExactly(AuthService.TOO_MANY_SIGN_INS);
        }

        assertThat(authService.login("other@example.com", RIGHT_PASSWORD, "198.51.100.20").email())
                .as("the address was never charged for the refused attempts")
                .isEqualTo("other@example.com");
    }

    @Test
    @DisplayName("a store that fails does not spend the sign-up quota")
    void failedWritesDoNotSpendTheQuota() {
        InMemoryAppStore broken = new InMemoryAppStore() {
            @Override
            public Account createAccount(String id, String email, String passwordHash, java.time.Instant now) {
                throw new IllegalStateException("database is down");
            }
        };
        AuthService brokenService = new AuthService(broken);

        for (int attempt = 0; attempt < 12; attempt++) {
            String email = "user" + attempt + "@example.com";
            assertThatThrownBy(() -> brokenService.register(email, RIGHT_PASSWORD, ADDRESS))
                    .isInstanceOf(IllegalStateException.class);
        }

        assertThatThrownBy(() -> brokenService.register("after@example.com", RIGHT_PASSWORD, ADDRESS))
                .as("the store is reached again, so the failed writes spent no quota")
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("a burst of wrong passwords cannot exceed the per-email limit")
    void concurrentFailuresCannotExceedTheLimit() {
        authService.register("user@example.com", RIGHT_PASSWORD, ADDRESS);

        long wrongPasswordAnswers = java.util.stream.IntStream.range(0, 24).parallel()
                .mapToObj(attempt -> {
                    try {
                        authService.login("user@example.com", WRONG_PASSWORD, "198.51.100." + attempt);
                        return "signed in";
                    } catch (UserMessageException e) {
                        return e.getMessage();
                    }
                })
                .filter("Wrong email or password."::equals)
                .count();

        assertThat(wrongPasswordAnswers).isLessThanOrEqualTo(5);
    }

    @Test
    @DisplayName("a burst of sign-ups cannot exceed the per-address quota")
    void concurrentSignUpsCannotExceedTheQuota() {
        long created = java.util.stream.IntStream.range(0, 24).parallel()
                .filter(attempt -> {
                    try {
                        authService.register("burst" + attempt + "@example.com", RIGHT_PASSWORD, ADDRESS);
                        return true;
                    } catch (UserMessageException e) {
                        return false;
                    }
                })
                .count();

        assertThat(created).isEqualTo(10);
    }

    /** Tries to sign in {@code times} times and returns the messages it got instead of an account. */
    private List<String> failedSignIns(String email, String password, String address, int times) {
        List<String> messages = new ArrayList<>();
        for (int attempt = 0; attempt < times; attempt++) {
            try {
                authService.login(email, password, address);
                messages.add("signed in");
            } catch (UserMessageException e) {
                messages.add(e.getMessage());
            }
        }
        return messages;
    }

    private void assertRejected(String email, String password, String message) {
        assertThatThrownBy(() -> authService.register(email, password, ADDRESS))
                .isInstanceOf(UserMessageException.class)
                .hasMessage(message);
    }
}
