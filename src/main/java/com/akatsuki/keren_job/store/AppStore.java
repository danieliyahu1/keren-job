package com.akatsuki.keren_job.store;

import com.akatsuki.keren_job.domain.Account;
import com.akatsuki.keren_job.domain.CvFile;
import com.akatsuki.keren_job.domain.Job;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Persistence boundary for accounts, their master CV and their job board. */
public interface AppStore {

    Optional<Account> findAccountByEmail(String email);

    Optional<Account> findAccountById(String id);

    Account createAccount(String id, String email, String passwordHash, Instant now);

    void saveCv(String userId, String filename, byte[] content, Instant now);

    Optional<CvFile> findCv(String userId);

    void setAutoApply(String userId, boolean enabled);

    /** The pause token stored for this user, when one has been created. */
    Optional<String> findPauseToken(String userId);

    /** Stores a pause token for the user, keeping the token already stored for them. */
    void savePauseToken(String userId, String token);

    /** Turns auto-apply off for the account that owns this token. True when the token matched. */
    boolean pauseAutoApplyByToken(String token);

    /** Accounts with auto-apply on that also have a saved CV, ordered by email. */
    List<Account> autoApplyAccounts();

    void saveJob(Job job);

    List<Job> jobsForUser(String userId);
}
