package com.akatsuki.keren_job.store;

import com.akatsuki.keren_job.domain.Account;
import com.akatsuki.keren_job.domain.CvFile;
import com.akatsuki.keren_job.domain.Job;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Local/test fallback when no Turso database is configured. */
public class InMemoryAppStore implements AppStore {

    private final Map<String, Account> accounts = new ConcurrentHashMap<>();
    private final Map<String, CvFile> cvs = new ConcurrentHashMap<>();
    private final Map<String, Job> jobs = new ConcurrentHashMap<>();

    @Override
    public Optional<Account> findAccountByEmail(String email) {
        return accounts.values().stream()
                .filter(account -> account.email().equals(email))
                .findFirst();
    }

    @Override
    public Optional<Account> findAccountById(String id) {
        return Optional.ofNullable(accounts.get(id));
    }

    @Override
    public Account createAccount(String id, String email, String passwordHash, Instant now) {
        Account account = new Account(id, email, passwordHash, false);
        accounts.put(id, account);
        return account;
    }

    @Override
    public void saveCv(String userId, String filename, byte[] content, Instant now) {
        cvs.put(userId, new CvFile(filename, content.clone()));
    }

    @Override
    public Optional<CvFile> findCv(String userId) {
        CvFile cv = cvs.get(userId);
        return cv == null ? Optional.empty() : Optional.of(new CvFile(cv.filename(), cv.content().clone()));
    }

    @Override
    public void setAutoApply(String userId, boolean enabled) {
        accounts.computeIfPresent(userId,
                (id, account) -> new Account(id, account.email(), account.passwordHash(), enabled));
    }

    @Override
    public List<Account> autoApplyAccounts() {
        return accounts.values().stream()
                .filter(account -> account.autoApply() && cvs.containsKey(account.id()))
                .sorted(Comparator.comparing(Account::email))
                .toList();
    }

    @Override
    public void saveJob(Job job) {
        jobs.put(job.id(), job);
    }

    @Override
    public List<Job> jobsForUser(String userId) {
        return jobs.values().stream()
                .filter(job -> job.userId().equals(userId))
                .sorted(Comparator.comparing(Job::updatedAt).reversed().thenComparing(Job::id))
                .toList();
    }
}
