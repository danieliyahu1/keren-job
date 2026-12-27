package com.akatsuki.keren_job.service;

import com.akatsuki.keren_job.domain.Account;
import com.akatsuki.keren_job.domain.CvFile;
import com.akatsuki.keren_job.domain.Job;
import com.akatsuki.keren_job.domain.JobStatus;
import com.akatsuki.keren_job.opencode.OpenCodeAgentClient;
import com.akatsuki.keren_job.opencode.OpenCodeAgentClient.Outcome;
import com.akatsuki.keren_job.store.AppStore;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.FileSystemUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Hourly worker: for each opted-in user with a saved CV, run one agent turn
 * that finds a new job, tailors the CV, applies, and records the outcome.
 * Turns run one at a time so the shared browser sidecar never contends.
 */
@Slf4j
@Service
public class AutoApplyService {

    private final AppStore store;
    private final OpenCodeAgentClient agent;
    private final Path cvDir;
    private final Clock clock;
    private final AtomicBoolean running = new AtomicBoolean(false);

    @Autowired
    public AutoApplyService(AppStore store, OpenCodeAgentClient agent,
                            @Value("${app.cv-dir:${java.io.tmpdir}/kerenjob-cv}") String cvDir) {
        this(store, agent, Path.of(cvDir), Clock.systemUTC());
    }

    AutoApplyService(AppStore store, OpenCodeAgentClient agent, Path cvDir, Clock clock) {
        this.store = store;
        this.agent = agent;
        this.cvDir = cvDir;
        this.clock = clock;
    }

    /** Runs this hour's turns; skips the hour when the previous run is still going. */
    public void runDue() {
        if (!running.compareAndSet(false, true)) {
            log.info("Auto-apply is still running from the previous hour, skipping this hour");
            return;
        }
        try {
            for (Account account : store.autoApplyAccounts()) {
                runOne(account);
            }
        } finally {
            running.set(false);
        }
    }

    /** Runs one application attempt for the account. Visible for tests. */
    public Job applyFor(Account account, CvFile cv) {
        Instant now = clock.instant();
        String jobId = UUID.randomUUID().toString();
        store.saveJob(new Job(jobId, account.id(), "", "", "", JobStatus.FOUND, "", now, now));
        try {
            ApplicationResult result = runAgent(account, cv);
            if (result.status() == JobStatus.APPLIED && alreadyApplied(account.id(), result.url())) {
                result = ApplicationResult.blocked("Already applied to this posting.");
            }
            Job finished = new Job(jobId, account.id(), result.title(), result.company(), result.url(),
                    result.status(), result.reason(), now, clock.instant());
            store.saveJob(finished);
            log.info("Auto-apply finished userId={} status={} title={}",
                    account.id(), result.status(), result.title());
            return finished;
        } catch (RuntimeException e) {
            log.error("Auto-apply crashed for user {}", account.id(), e);
            return recordBlocked(jobId, account.id(), "Auto-apply failed: " + e.getMessage(), now);
        }
    }

    private void runOne(Account account) {
        try {
            store.findCv(account.id()).ifPresent(cv -> applyFor(account, cv));
        } catch (RuntimeException e) {
            log.error("Auto-apply crashed for user {}", account.id(), e);
        }
    }

    private boolean alreadyApplied(String userId, String url) {
        if (url == null || url.isBlank()) {
            return false;
        }
        String target = url.trim();
        return appliedPostings(userId).stream().anyMatch(job -> job.url().trim().equals(target));
    }

    private List<Job> appliedPostings(String userId) {
        return store.jobsForUser(userId).stream()
                .filter(job -> job.status() == JobStatus.APPLIED && job.url() != null && !job.url().isBlank())
                .toList();
    }

    private Job recordBlocked(String jobId, String userId, String reason, Instant createdAt) {
        Job blocked = new Job(jobId, userId, "", "", "", JobStatus.BLOCKED, reason, createdAt, clock.instant());
        try {
            store.saveJob(blocked);
        } catch (RuntimeException saveError) {
            log.error("Could not record blocked job {} for user {}", jobId, userId, saveError);
        }
        return blocked;
    }

    private ApplicationResult runAgent(Account account, CvFile cv) {
        Path dir = cvDir.resolve(account.id());
        String sessionId = null;
        try {
            Path master = stageCv(dir, cv);
            sessionId = agent.createSession();
            String baseline = agent.latestAssistantMessageId(sessionId);
            agent.prompt(sessionId, AutoApplyPrompts.prompt(master, appliedPostings(account.id())));
            return toResult(agent.await(sessionId, baseline));
        } catch (IOException e) {
            return ApplicationResult.blocked("Could not prepare the CV: " + e.getMessage());
        } catch (RuntimeException e) {
            log.warn("Auto-apply agent failed for user {}: {}", account.id(), e.getMessage());
            return ApplicationResult.blocked("Agent run failed: " + e.getMessage());
        } finally {
            if (sessionId != null) {
                agent.deleteSession(sessionId);
            }
            cleanup(dir);
        }
    }

    private static Path stageCv(Path dir, CvFile cv) throws IOException {
        Files.createDirectories(dir);
        Path master = dir.resolve(cv.filename());
        Files.write(master, cv.content());
        openForSidecar(dir);
        openForSidecar(dir.resolve("tailored"));
        master.toFile().setReadable(true, false);
        return master;
    }

    /** The sidecar runs as a different uid, so it must be able to write tailored copies here. */
    private static void openForSidecar(Path dir) throws IOException {
        Files.createDirectories(dir);
        dir.toFile().setWritable(true, false);
        dir.toFile().setExecutable(true, false);
    }

    private static ApplicationResult toResult(Outcome outcome) {
        return switch (outcome) {
            case Outcome.Answer answer -> ApplicationResult.parse(answer.text());
            case Outcome.Question question -> ApplicationResult.blocked("Agent asked a question instead of applying.");
            case Outcome.Error error -> ApplicationResult.blocked("Agent failed: " + error.detail());
        };
    }

    private static void cleanup(Path dir) {
        if (Files.exists(dir) && !FileSystemUtils.deleteRecursively(dir.toFile())) {
            log.warn("Could not clean up CV work directory {}", dir);
        }
    }
}
