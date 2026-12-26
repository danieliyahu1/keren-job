package com.akatsuki.keren_job.service;

import com.akatsuki.keren_job.opencode.OpenCodeAgentClient.Outcome;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Runs each search turn off the request thread and remembers its state for a
 * while, so the browser can poll a short request until the outcome is ready.
 * A running job never expires; a finished job is kept for {@link #RETENTION_MS}
 * from the moment it finished.
 */
@Slf4j
@Service
public class SearchJobs {

    static final long RETENTION_MS = Duration.ofMinutes(10).toMillis();

    /** A search job: still running, finished with an outcome, or failed. */
    public sealed interface State {
        record Running() implements State {}
        record Done(Outcome outcome) implements State {}
        record Failed(Throwable error) implements State {}
    }

    private static final class Job {
        final String browserId;
        volatile State state = new State.Running();
        volatile long finishedAt;

        Job(String browserId) {
            this.browserId = browserId;
        }
    }

    private final OpenCodeService openCodeService;
    private final LongSupplier clock;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final ConcurrentHashMap<String, Job> jobs = new ConcurrentHashMap<>();

    @Autowired
    public SearchJobs(OpenCodeService openCodeService) {
        this(openCodeService, System::currentTimeMillis);
    }

    SearchJobs(OpenCodeService openCodeService, LongSupplier clock) {
        this.openCodeService = openCodeService;
        this.clock = clock;
    }

    /** Starts a search for the browser and returns the id the caller polls with. */
    public String startSearch(String browserId, String query) {
        return start(browserId, () -> openCodeService.search(browserId, query));
    }

    /** Starts the turn that answers the agent's question and returns the id to poll with. */
    public String startAnswer(String browserId, Map<String, Object> values) {
        return start(browserId, () -> openCodeService.answer(browserId, values));
    }

    /** The job's current state, or empty when the id is unknown or its result has expired. */
    public Optional<State> state(String id) {
        Job job = jobs.get(id);
        if (job == null || expired(job)) {
            return Optional.empty();
        }
        return Optional.of(job.state);
    }

    /** Looks up the selected card in the requesting browser's retained result. */
    public Optional<JobMatches.Job> matchedJob(String browserId, String searchId, int matchIndex) {
        if (searchId == null || matchIndex < 0) {
            return Optional.empty();
        }
        Job job = jobs.get(searchId);
        if (job == null || !job.browserId.equals(browserId) || expired(job)
                || !(job.state instanceof State.Done done) || !(done.outcome() instanceof Outcome.Answer answer)) {
            return Optional.empty();
        }
        var matches = JobMatches.fromAnswer(answer.text()).jobs();
        return matchIndex < matches.size() ? Optional.of(matches.get(matchIndex)) : Optional.empty();
    }

    private String start(String browserId, Supplier<Outcome> turn) {
        purgeExpired();
        String id = UUID.randomUUID().toString();
        Job job = new Job(browserId);
        jobs.put(id, job);
        log.info("Search job '{}' started", id);
        executor.execute(() -> run(id, job, turn));
        return id;
    }

    private void run(String id, Job job, Supplier<Outcome> turn) {
        try {
            job.state = new State.Done(turn.get());
        } catch (Throwable error) {
            log.warn("Search job '{}' failed: {}", id, error.getMessage());
            job.state = new State.Failed(error);
        } finally {
            job.finishedAt = clock.getAsLong();
        }
    }

    private boolean expired(Job job) {
        long finishedAt = job.finishedAt;
        return finishedAt != 0 && clock.getAsLong() - finishedAt > RETENTION_MS;
    }

    private void purgeExpired() {
        jobs.values().removeIf(this::expired);
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}
