package com.akatsuki.keren_job.service;

import com.akatsuki.keren_job.domain.Account;
import com.akatsuki.keren_job.store.AppStore;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Locale;
import java.util.UUID;

/** Email/password accounts with an explicit register and login path. */
@Service
public class AuthService {

    private static final int MIN_PASSWORD_LENGTH = 8;
    private static final int MAX_EMAIL_LENGTH = 254;

    private final AppStore store;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    public AuthService(AppStore store) {
        this.store = store;
    }

    public Account register(String email, String password) {
        String normalized = verifyInput(email, password);
        if (store.findAccountByEmail(normalized).isPresent()) {
            throw new UserMessageException("An account with this email already exists. Sign in instead.");
        }
        return store.createAccount(UUID.randomUUID().toString(), normalized, encoder.encode(password), Instant.now());
    }

    public Account login(String email, String password) {
        String normalized = verifyInput(email, password);
        Account account = store.findAccountByEmail(normalized)
                .orElseThrow(AuthService::wrongCredentials);
        if (!encoder.matches(password, account.passwordHash())) {
            throw wrongCredentials();
        }
        return account;
    }

    private static UserMessageException wrongCredentials() {
        return new UserMessageException("Wrong email or password.");
    }

    private String verifyInput(String email, String password) {
        String normalized = normalize(email);
        if (!validEmail(normalized)) {
            throw new UserMessageException("Enter a valid email.");
        }
        if (password == null || password.length() < MIN_PASSWORD_LENGTH) {
            throw new UserMessageException("Use at least " + MIN_PASSWORD_LENGTH + " characters for the password.");
        }
        return normalized;
    }

    private static String normalize(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }

    /** Linear checks only, so hostile input cannot backtrack. */
    private static boolean validEmail(String email) {
        if (email.isEmpty() || email.length() > MAX_EMAIL_LENGTH || email.chars().anyMatch(Character::isWhitespace)) {
            return false;
        }
        int at = email.indexOf('@');
        if (at <= 0 || at != email.lastIndexOf('@') || at == email.length() - 1) {
            return false;
        }
        String domain = email.substring(at + 1);
        int dot = domain.indexOf('.');
        return dot > 0 && dot < domain.length() - 1;
    }
}
