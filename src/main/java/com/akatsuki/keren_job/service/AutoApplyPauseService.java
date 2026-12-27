package com.akatsuki.keren_job.service;

import com.akatsuki.keren_job.store.AppStore;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Optional;

/** The pause link: a way to stop hourly auto-apply for a user who cannot sign in. */
@Service
public class AutoApplyPauseService {

    private static final int TOKEN_BYTES = 32;

    private final SecureRandom random = new SecureRandom();
    private final AppStore store;

    public AutoApplyPauseService(AppStore store) {
        this.store = store;
    }

    /** The account's stable pause token, created the first time the board asks for it. */
    public String tokenFor(String userId) {
        if (userId == null || userId.isBlank()) {
            return "";
        }
        Optional<String> existing = store.findPauseToken(userId);
        if (existing.isPresent()) {
            return existing.get();
        }
        store.savePauseToken(userId, newToken());
        return store.findPauseToken(userId).orElse("");
    }

    /** Turns auto-apply off for the account that owns the token. False when no account matches. */
    public boolean pause(String token) {
        return token != null && !token.isBlank() && store.pauseAutoApplyByToken(token.trim());
    }

    private String newToken() {
        byte[] bytes = new byte[TOKEN_BYTES];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
