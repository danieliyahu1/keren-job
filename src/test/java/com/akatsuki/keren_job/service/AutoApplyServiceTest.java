package com.akatsuki.keren_job.service;

import com.akatsuki.keren_job.domain.Account;
import com.akatsuki.keren_job.domain.CvFile;
import com.akatsuki.keren_job.domain.Job;
import com.akatsuki.keren_job.domain.JobStatus;
import com.akatsuki.keren_job.opencode.OpenCodeAgentClient;
import com.akatsuki.keren_job.opencode.OpenCodeAgentClient.Outcome;
import com.akatsuki.keren_job.store.InMemoryAppStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AutoApplyServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-27T10:00:00Z");
    private static final CvFile CV = new CvFile("Daniel CV.docx", new byte[]{'P', 'K', 3, 4});

    @Mock
    private OpenCodeAgentClient agent;

    @TempDir
    Path tempDir;

    private InMemoryAppStore store;
    private Account account;
    private AutoApplyService service;

    @BeforeEach
    void setUp() {
        store = new InMemoryAppStore();
        account = store.createAccount("u1", "user@example.com", "hash", NOW);
        service = new AutoApplyService(store, agent, tempDir.resolve("cv"),
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @AfterEach
    void tearDown() {
        service.shutdown();
    }

    @Test
    @DisplayName("an applied answer is recorded on the board, the CV is staged then cleaned up, and the session is deleted")
    void appliedAnswerIsRecorded() throws Exception {
        Path expectedMaster = tempDir.resolve("cv").resolve("u1").resolve("Daniel CV.docx");
        when(agent.createSession()).thenReturn("ses_1");
        when(agent.latestAssistantMessageId("ses_1")).thenReturn("m0");
        when(agent.await("ses_1", "m0")).thenAnswer(invocation -> {
            assertThat(Files.readAllBytes(expectedMaster)).containsExactly(CV.content());
            return new Outcome.Answer("Done.\nAPPLICATION_RESULT {\"status\":\"applied\","
                    + "\"title\":\"Backend Engineer\",\"company\":\"Acme\","
                    + "\"url\":\"https://hiremetech.com/job/1\",\"reason\":\"Confirmation shown\"}");
        });

        Job job = service.applyFor(account, CV);

        assertThat(job.status()).isEqualTo(JobStatus.APPLIED);
        assertThat(job.title()).isEqualTo("Backend Engineer");
        assertThat(job.company()).isEqualTo("Acme");
        assertThat(job.url()).isEqualTo("https://hiremetech.com/job/1");
        assertThat(job.reason()).isEqualTo("Confirmation shown");
        assertThat(job.createdAt()).isEqualTo(NOW);
        assertThat(store.jobsForUser("u1")).containsExactly(job);

        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(agent).prompt(eq("ses_1"), prompt.capture());
        assertThat(prompt.getValue())
                .startsWith("AUTO_APPLY")
                .contains(expectedMaster.toString())
                .contains("APPLICATION_RESULT");
        verify(agent).deleteSession("ses_1");
        assertThat(tempDir.resolve("cv").resolve("u1")).doesNotExist();
    }

    @Test
    @DisplayName("a question, an agent error and a thrown failure each become a blocked job")
    void nonAnswerOutcomesBecomeBlocked() {
        when(agent.createSession()).thenReturn("ses_1");
        when(agent.latestAssistantMessageId("ses_1")).thenReturn(null);
        when(agent.await("ses_1", null))
                .thenReturn(new Outcome.Question(null))
                .thenReturn(new Outcome.Error("model exploded"))
                .thenThrow(new RuntimeException("gateway down"));

        assertThat(service.applyFor(account, CV).reason())
                .isEqualTo("Agent asked a question instead of applying.");
        assertThat(service.applyFor(account, CV).reason())
                .isEqualTo("Agent failed: model exploded");
        Job failed = service.applyFor(account, CV);
        assertThat(failed.status()).isEqualTo(JobStatus.BLOCKED);
        assertThat(failed.reason()).isEqualTo("Agent run failed: gateway down");
        assertThat(store.jobsForUser("u1")).hasSize(3);
    }

    @Test
    @DisplayName("a CV that cannot be staged becomes a blocked job without starting a session")
    void stagingFailureBecomesBlocked() throws Exception {
        Path cvRoot = tempDir.resolve("cv");
        Files.writeString(cvRoot, "not a directory");
        AutoApplyService broken = new AutoApplyService(store, agent, cvRoot,
                Clock.fixed(NOW, ZoneOffset.UTC));
        try {
            Job job = broken.applyFor(account, CV);
            assertThat(job.status()).isEqualTo(JobStatus.BLOCKED);
            assertThat(job.reason()).startsWith("Could not prepare the CV:");
            verify(agent, never()).createSession();
        } finally {
            broken.shutdown();
        }
    }

    @Test
    @DisplayName("runDue only starts opted-in users with a CV, and skips a user whose previous run is still going")
    void runDueStartsDueUsersAndSkipsRunningOnes() throws Exception {
        store.saveCv("u1", CV.filename(), CV.content(), NOW);
        store.setAutoApply("u1", true);
        store.createAccount("u2", "nocv@example.com", "h", NOW);
        store.setAutoApply("u2", true);
        Account off = store.createAccount("u3", "off@example.com", "h", NOW);
        store.saveCv(off.id(), CV.filename(), CV.content(), NOW);

        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(agent.createSession()).thenAnswer(invocation -> {
            started.countDown();
            return "ses_run";
        });
        when(agent.latestAssistantMessageId("ses_run")).thenReturn(null);
        when(agent.await("ses_run", null)).thenAnswer(invocation -> {
            release.await(3, TimeUnit.SECONDS);
            return new Outcome.Answer("APPLICATION_RESULT {\"status\":\"blocked\",\"reason\":\"none today\"}");
        });

        service.runDue();
        assertThat(started.await(3, TimeUnit.SECONDS)).isTrue();
        service.runDue();
        verify(agent, times(1)).createSession();

        release.countDown();
        Job job = awaitJob("u1");
        assertThat(job.status()).isEqualTo(JobStatus.BLOCKED);
        assertThat(store.jobsForUser("u2")).isEmpty();
        assertThat(store.jobsForUser("u3")).isEmpty();
    }

    @Test
    @DisplayName("runDue with no opted-in users touches the agent at all")
    void runDueWithNoUsers() {
        service.runDue();
        verifyNoInteractions(agent);
    }

    private Job awaitJob(String userId) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (System.nanoTime() < deadline) {
            var jobs = store.jobsForUser(userId);
            if (!jobs.isEmpty() && jobs.get(0).status() != JobStatus.FOUND) {
                return jobs.get(0);
            }
            Thread.sleep(20);
        }
        throw new AssertionError("no finished job recorded for " + userId);
    }
}
