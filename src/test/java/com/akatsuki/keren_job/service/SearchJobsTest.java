package com.akatsuki.keren_job.service;

import com.akatsuki.keren_job.opencode.OpenCodeAgentClient.Outcome;
import com.akatsuki.keren_job.service.SearchJobs.State;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SearchJobsTest {

    @Mock
    private OpenCodeService openCodeService;

    private final AtomicLong now = new AtomicLong(1_000_000L);
    private SearchJobs searchJobs;

    @BeforeEach
    void setUp() {
        searchJobs = new SearchJobs(openCodeService, now::get);
    }

    @AfterEach
    void tearDown() {
        searchJobs.shutdown();
    }

    @Test
    @DisplayName("a started search reports Running, then holds the answer")
    void startedSearchReportsRunningThenDone() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        when(openCodeService.search("browser-1", "backend")).thenAnswer(invocation -> {
            release.await(5, TimeUnit.SECONDS);
            return new Outcome.Answer("matches");
        });

        String id = searchJobs.startSearch("browser-1", "backend");

        assertThat(searchJobs.state(id)).contains(new State.Running());

        release.countDown();
        awaitState(id, new State.Done(new Outcome.Answer("matches")));
    }

    @Test
    @DisplayName("a failed search holds its error")
    void failedSearchHoldsError() throws Exception {
        when(openCodeService.search("browser-1", "backend"))
                .thenThrow(new RuntimeException("model down"));

        String id = searchJobs.startSearch("browser-1", "backend");

        State state = awaitState(id, null);
        assertThat(state).isInstanceOf(State.Failed.class);
        assertThat(((State.Failed) state).error()).hasMessage("model down");
    }

    @Test
    @DisplayName("an answer job replies to the agent and holds the next answer")
    void answerJobHoldsTheNextOutcome() throws Exception {
        when(openCodeService.answer("browser-1", java.util.Map.of("role", "dev")))
                .thenReturn(new Outcome.Answer("here are jobs"));

        String id = searchJobs.startAnswer("browser-1", java.util.Map.of("role", "dev"));

        awaitState(id, new State.Done(new Outcome.Answer("here are jobs")));
    }

    @Test
    @DisplayName("an unknown job id has no state")
    void unknownJobIdIsEmpty() {
        assertThat(searchJobs.state("nope")).isEmpty();
    }

    @Test
    @DisplayName("a finished result expires after the retention window")
    void finishedResultExpires() throws Exception {
        String id = startFinishedJob("backend");

        now.addAndGet(SearchJobs.RETENTION_MS + 1);

        assertThat(searchJobs.state(id)).isEmpty();
    }

    @Test
    @DisplayName("starting a new job drops expired ones")
    void startingAJobPurgesExpiredOnes() throws Exception {
        String oldId = startFinishedJob("old");

        now.addAndGet(SearchJobs.RETENTION_MS + 1);
        String newId = startFinishedJob("new");

        assertThat(searchJobs.state(newId)).contains(new State.Done(new Outcome.Answer("new")));
        assertThat(searchJobs.state(oldId)).isEmpty();
    }

    private String startFinishedJob(String query) throws Exception {
        when(openCodeService.search("browser-1", query)).thenReturn(new Outcome.Answer(query));
        String id = searchJobs.startSearch("browser-1", query);
        awaitState(id, new State.Done(new Outcome.Answer(query)));
        return id;
    }

    private State awaitState(String id, State expected) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5_000;
        while (System.currentTimeMillis() < deadline) {
            State state = searchJobs.state(id).orElseThrow();
            if (!(state instanceof State.Running) && (expected == null || expected.equals(state))) {
                return state;
            }
            Thread.sleep(10);
        }
        throw new AssertionError("job '" + id + "' did not reach " + expected + " in time");
    }
}
