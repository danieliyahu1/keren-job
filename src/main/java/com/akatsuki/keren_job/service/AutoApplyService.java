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
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Hourly worker: for each opted-in user with a saved CV, run one agent turn
 * that finds a new job, tailors the CV, applies, and records the outcome.
 * Turns run one at a time so the shared browser sidecar never contends.
 *
 * <p>A turn searches, tailors and applies, so it gets a longer budget than a
 * chat search. One that outlives its budget is cancelled before its session and
 * work directory are removed, and the user's board says so.</p>
 */
@Slf4j
@Service
public class AutoApplyService {

    private final AppStore store;
    private final OpenCodeAgentClient agent;
    private final Path cvDir;
    private final Clock clock;
    private final int turnTimeoutSeconds;
    private final AtomicBoolean running = new AtomicBoolean(false);

    /** Auto-apply's own turn budget: a search keeps the shorter {@code OPENCODE_TIMEOUT_SECONDS}. */
    static final int DEFAULT_TURN_TIMEOUT_SECONDS = 1800;
    /** How long an interrupted turn gets to stop before the session is deleted anyway. */
    static final int CANCEL_GRACE_SECONDS = 30;
    /** The budget of the one last read after a turn has stopped without an answer. */
    static final int LATE_READ_SECONDS = 5;

    @Autowired
    public AutoApplyService(AppStore store, OpenCodeAgentClient agent,
                            @Value("${app.cv-dir:${java.io.tmpdir}/kerenjob-cv}") String cvDir,
                            @Value("${app.auto-apply.timeout-seconds:1800}") int turnTimeoutSeconds) {
        this(store, agent, Path.of(cvDir), Clock.systemUTC(), turnTimeoutSeconds);
    }

    AutoApplyService(AppStore store, OpenCodeAgentClient agent, Path cvDir, Clock clock) {
        this(store, agent, cvDir, clock, DEFAULT_TURN_TIMEOUT_SECONDS);
    }

    AutoApplyService(AppStore store, OpenCodeAgentClient agent, Path cvDir, Clock clock,
                     int turnTimeoutSeconds) {
        this.store = store;
        this.agent = agent;
        this.cvDir = cvDir;
        this.clock = clock;
        this.turnTimeoutSeconds = turnTimeoutSeconds;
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
        String baseline = null;
        try {
            Path master = stageCv(dir, cv);
            sessionId = agent.createSession();
            baseline = agent.latestAssistantMessageId(sessionId);
            agent.prompt(sessionId, AutoApplyPrompts.prompt(master, appliedPostings(account.id())));
            return toResult(agent.await(sessionId, baseline, turnTimeoutSeconds));
        } catch (OpenCodeAgentClient.TurnTimeoutException e) {
            log.warn("Auto-apply turn for user {} outlived its {}s budget", account.id(), turnTimeoutSeconds);
            return afterTimeout(sessionId, baseline);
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

    /**
     * What a turn that ran out of budget becomes. A session that had already
     * stopped is asked once more for its final answer, so a turn that finished in
     * the last moments is recorded as what it did rather than as a timeout.
     * Otherwise the reason says only what the cancel confirmed: a cancel that could
     * not be sent, or an agent still running after the grace period, is not
     * reported as a clean stop.
     */
    private ApplicationResult afterTimeout(String sessionId, String baseline) {
        OpenCodeAgentClient.Interrupt interrupt = agent.interrupt(sessionId);
        if (interrupt == OpenCodeAgentClient.Interrupt.NOT_RUNNING) {
            Optional<Outcome> late = finalOutcome(sessionId, baseline);
            if (late.isPresent()) {
                return toResult(late.get());
            }
            return ApplicationResult.blocked(
                    "Agent run timed out after " + turnTimeoutSeconds + " s; the agent had already stopped.");
        }
        if (interrupt == OpenCodeAgentClient.Interrupt.UNKNOWN) {
            return ApplicationResult.blocked(
                    "Agent run timed out after " + turnTimeoutSeconds + " s; the cancel could not be confirmed.");
        }
        return ApplicationResult.blocked(agent.awaitIdle(sessionId, CANCEL_GRACE_SECONDS)
                ? "Agent run timed out after " + turnTimeoutSeconds + " s and was cancelled."
                : "Agent run timed out after " + turnTimeoutSeconds
                        + " s; the cancel was sent but the stop was not confirmed.");
    }

    /** One last look at a stopped session, in case the turn finished after the budget ran out. */
    private Optional<Outcome> finalOutcome(String sessionId, String baseline) {
        try {
            return Optional.of(agent.await(sessionId, baseline, LATE_READ_SECONDS));
        } catch (RuntimeException e) {
            // Best effort: a turn that is still unfinished, and a session that has
            // vanished or stopped answering, both leave the timeout as the reason.
            log.debug("No late answer from session '{}': {}", sessionId, e.getMessage());
            return Optional.empty();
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
