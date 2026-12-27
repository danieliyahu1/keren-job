package com.akatsuki.keren_job.service;

import com.akatsuki.keren_job.domain.Account;
import com.akatsuki.keren_job.store.AppStore;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Email/password accounts without a filter chain: first sign-in creates the
 * account, later sign-ins verify the stored hash.
 */
@Service
public class AuthService {

    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final int MIN_PASSWORD_LENGTH = 8;

    private final AppStore store;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    public AuthService(AppStore store) {
        this.store = store;
    }

    public Account loginOrRegister(String email, String password) {
        String normalized = verifyInput(email, password);
        return store.findAccountByEmail(normalized)
                .map(account -> verifyPassword(account, password))
                .orElseGet(() -> store.createAccount(
                        UUID.randomUUID().toString(), normalized, encoder.encode(password), Instant.now()));
    }

    private String verifyInput(String email, String password) {
        String normalized = email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
        if (!EMAIL.matcher(normalized).matches()) {
            throw new UserMessageException("Enter a valid email.");
        }
        if (password == null || password.length() < MIN_PASSWORD_LENGTH) {
            throw new UserMessageException("Use at least " + MIN_PASSWORD_LENGTH + " characters for the password.");
        }
        return normalized;
    }

    private Account verifyPassword(Account account, String password) {
        if (!encoder.matches(password, account.passwordHash())) {
            throw new UserMessageException("Wrong email or password.");
        }
        return account;
    }
}
