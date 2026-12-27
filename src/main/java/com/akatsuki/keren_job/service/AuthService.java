package com.akatsuki.keren_job.service;

import com.akatsuki.keren_job.domain.Account;
import com.akatsuki.keren_job.store.AppStore;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;

/** Email/password accounts with an explicit register and login path. */
@Service
public class AuthService {

    private static final int MIN_PASSWORD_LENGTH = 8;
    private static final int MAX_EMAIL_LENGTH = 254;

    /** Five wrong passwords for one email, or twenty from one address, in a quarter of an hour. */
    private static final int FAILED_SIGN_INS_PER_EMAIL = 5;
    private static final int FAILED_SIGN_INS_PER_ADDRESS = 20;
    private static final Duration SIGN_IN_WINDOW = Duration.ofMinutes(15);
    /** Ten new accounts from one address in an hour. */
    private static final int REGISTRATIONS_PER_ADDRESS = 10;
    private static final Duration REGISTRATION_WINDOW = Duration.ofHours(1);

    public static final String TOO_MANY_SIGN_INS = "Too many sign-in attempts. Try again in 15 minutes.";
    public static final String TOO_MANY_ACCOUNTS = "Too many new accounts from here. Try again later.";

    private final AppStore store;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
    private final AttemptLimiter failedByEmail = new AttemptLimiter(FAILED_SIGN_INS_PER_EMAIL, SIGN_IN_WINDOW);
    private final AttemptLimiter failedByAddress = new AttemptLimiter(FAILED_SIGN_INS_PER_ADDRESS, SIGN_IN_WINDOW);
    private final AttemptLimiter registrationsByAddress =
            new AttemptLimiter(REGISTRATIONS_PER_ADDRESS, REGISTRATION_WINDOW);

    public AuthService(AppStore store) {
        this.store = store;
    }

    public Account register(String email, String password, String clientAddress) {
        String address = addressKey(clientAddress);
        long slot = address == null ? AttemptLimiter.REFUSED : registrationsByAddress.tryRecord(address);
        if (address != null && slot == AttemptLimiter.REFUSED) {
            throw new UserMessageException(TOO_MANY_ACCOUNTS);
        }
        try {
            String normalized = verifyInput(email, password);
            if (store.findAccountByEmail(normalized).isPresent()) {
                throw new UserMessageException("An account with this email already exists. Sign in instead.");
            }
            return store.createAccount(
                    UUID.randomUUID().toString(), normalized, encoder.encode(password), Instant.now());
        } catch (RuntimeException e) {
            // The slot is taken before the work so a burst cannot race past the quota. A sign-up that
            // creates nothing hands it back: a fumbled email, one that already has an account, or a
            // store that failed.
            registrationsByAddress.release(address, slot);
            throw e;
        }
    }

    /**
     * Signs in. A real credential failure keeps the slots it took against the email and, when the
     * visitor can be named, their address; anything else hands them back, and a successful sign-in
     * clears the email's count. The email is checked first, so a sign-in refused there never spends
     * the address's budget.
     */
    public Account login(String email, String password, String clientAddress) {
        String normalized = normalize(email);
        String address = addressKey(clientAddress);
        long emailSlot = failedByEmail.tryRecord(normalized);
        if (emailSlot == AttemptLimiter.REFUSED) {
            throw new UserMessageException(TOO_MANY_SIGN_INS);
        }
        long addressSlot = address == null ? AttemptLimiter.REFUSED : failedByAddress.tryRecord(address);
        if (address != null && addressSlot == AttemptLimiter.REFUSED) {
            failedByEmail.release(normalized, emailSlot);
            throw new UserMessageException(TOO_MANY_SIGN_INS);
        }
        try {
            Account account = signIn(email, password);
            failedByEmail.clear(normalized);
            failedByAddress.release(address, addressSlot);
            return account;
        } catch (WrongCredentials e) {
            throw e;
        } catch (RuntimeException e) {
            failedByEmail.release(normalized, emailSlot);
            failedByAddress.release(address, addressSlot);
            throw e;
        }
    }

    private Account signIn(String email, String password) {
        String normalized = verifyInput(email, password);
        Account account = store.findAccountByEmail(normalized)
                .orElseThrow(AuthService::wrongCredentials);
        if (!encoder.matches(password, account.passwordHash())) {
            throw wrongCredentials();
        }
        return account;
    }

    private static WrongCredentials wrongCredentials() {
        return new WrongCredentials();
    }

    /** The one failure that says the credentials are wrong, and the one that counts as an attempt. */
    private static final class WrongCredentials extends UserMessageException {

        private WrongCredentials() {
            super("Wrong email or password.");
        }
    }

    /**
     * The visitor address to count against, or null when the request could not name one. A null
     * address is left out of the address limits on purpose: putting every unnamed visitor under one
     * shared key would let anyone lock the whole site out by failing twenty times.
     */
    private static String addressKey(String clientAddress) {
        return clientAddress == null || clientAddress.isBlank() ? null : clientAddress.trim();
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
