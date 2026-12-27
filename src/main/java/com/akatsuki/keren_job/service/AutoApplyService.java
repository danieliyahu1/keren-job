package com.akatsuki.keren_job.service;

import com.akatsuki.keren_job.domain.Account;
import com.akatsuki.keren_job.domain.CvFile;
import com.akatsuki.keren_job.domain.Job;
import com.akatsuki.keren_job.domain.JobStatus;
import com.akatsuki.keren_job.opencode.OpenCodeAgentClient;
import com.akatsuki.keren_job.opencode.OpenCodeAgentClient.Outcome;
import com.akatsuki.keren_job.store.AppStore;
import jakarta.annotation.PreDestroy;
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
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Hourly worker: for each opted-in user with a saved CV, run one agent turn
 * that finds a job, tailors the CV, applies, and records the outcome.
 */
@Slf4j
@Service
public class AutoApplyService {

    private final AppStore store;
    private final OpenCodeAgentClient agent;
    private final Path cvDir;
    private final Clock clock;
    private final Set<String> running = ConcurrentHashMap.newKeySet();
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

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

    /** Starts one turn per due user; a user whose previous turn is still running is skipped. */
    public void runDue() {
        for (Account account : store.autoApplyAccounts()) {
            if (!running.add(account.id())) {
                log.info("Auto-apply already running for user {}, skipping this hour", account.id());
                continue;
            }
            executor.execute(() -> runOne(account));
        }
    }

    /** Runs one application attempt for the account. Visible for tests. */
    public Job applyFor(Account account, CvFile cv) {
        Instant now = clock.instant();
        String jobId = UUID.randomUUID().toString();
        store.saveJob(new Job(jobId, account.id(), "", "", "", JobStatus.FOUND, "", now, now));
        ApplicationResult result = runAgent(account, cv);
        Job finished = new Job(jobId, account.id(), result.title(), result.company(), result.url(),
                result.status(), result.reason(), now, clock.instant());
        store.saveJob(finished);
        log.info("Auto-apply finished userId={} status={} title={}",
                account.id(), result.status(), result.title());
        return finished;
    }

    private void runOne(Account account) {
        try {
            store.findCv(account.id()).ifPresent(cv -> applyFor(account, cv));
        } catch (RuntimeException e) {
            log.error("Auto-apply crashed for user {}", account.id(), e);
        } finally {
            running.remove(account.id());
        }
    }

    private ApplicationResult runAgent(Account account, CvFile cv) {
        Path dir = cvDir.resolve(account.id());
        String sessionId = null;
        try {
            Files.createDirectories(dir);
            Path master = dir.resolve(cv.filename());
            Files.write(master, cv.content());
            sessionId = agent.createSession();
            String baseline = agent.latestAssistantMessageId(sessionId);
            agent.prompt(sessionId, AutoApplyPrompts.prompt(master));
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

    private static void cleanup(Path dir) {
        if (Files.exists(dir) && !FileSystemUtils.deleteRecursively(dir.toFile())) {
            log.warn("Could not clean up CV work directory {}", dir);
        }
    }

    private static ApplicationResult toResult(Outcome outcome) {
        return switch (outcome) {
            case Outcome.Answer answer -> ApplicationResult.parse(answer.text());
            case Outcome.Question question -> ApplicationResult.blocked("Agent asked a question instead of applying.");
            case Outcome.Error error -> ApplicationResult.blocked("Agent failed: " + error.detail());
        };
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
        running.clear();
    }
}
