package com.akatsuki.keren_job.service;

import com.akatsuki.keren_job.domain.Account;
import com.akatsuki.keren_job.domain.CvFile;
import com.akatsuki.keren_job.domain.Job;
import com.akatsuki.keren_job.domain.JobStatus;
import com.akatsuki.keren_job.opencode.OpenCodeAgentClient;
import com.akatsuki.keren_job.opencode.OpenCodeAgentClient.Interrupt;
import com.akatsuki.keren_job.opencode.OpenCodeAgentClient.SessionNotFoundException;
import com.akatsuki.keren_job.opencode.OpenCodeAgentClient.Outcome;
import com.akatsuki.keren_job.opencode.OpenCodeAgentClient.TurnTimeoutException;
import com.akatsuki.keren_job.store.AppStore;
import com.akatsuki.keren_job.store.InMemoryAppStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AutoApplyServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-27T10:00:00Z");
    private static final CvFile CV = new CvFile("Daniel CV.docx", new byte[]{'P', 'K', 3, 4});
    private static final String APPLIED_LINE = "Done.\nAPPLICATION_RESULT {\"status\":\"applied\","
            + "\"title\":\"Backend Engineer\",\"company\":\"Acme\","
            + "\"url\":\"https://hiremetech.com/job/1\",\"reason\":\"Confirmation shown\"}";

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

    @Test
    @DisplayName("an applied answer is recorded, the CV is staged writable for the sidecar then cleaned up, and the session is deleted")
    void appliedAnswerIsRecorded() throws Exception {
        Path workDir = tempDir.resolve("cv").resolve("u1");
        Path expectedMaster = workDir.resolve("Daniel CV.docx");
        when(agent.createSession()).thenReturn("ses_1");
        when(agent.latestAssistantMessageId("ses_1")).thenReturn("m0");
        when(agent.await("ses_1", "m0", 1800)).thenAnswer(invocation -> {
            assertThat(Files.readAllBytes(expectedMaster)).containsExactly(CV.content());
            assertThat(Files.isDirectory(workDir.resolve("tailored"))).isTrue();
            return new Outcome.Answer(APPLIED_LINE);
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
                .contains(workDir.resolve("tailored").toString())
                .contains("(none yet)")
                .contains("APPLICATION_RESULT");
        verify(agent).deleteSession("ses_1");
        assertThat(workDir).doesNotExist();
    }

    @Test
    @DisplayName("earlier applications are listed in the prompt and a duplicate applied URL becomes blocked")
    void alreadyAppliedPostingIsBlocked() {
        store.saveJob(new Job("old", "u1", "Backend Engineer", "Acme", "https://hiremetech.com/job/1",
                JobStatus.APPLIED, "Submitted", NOW, NOW));
        when(agent.createSession()).thenReturn("ses_1");
        when(agent.latestAssistantMessageId("ses_1")).thenReturn(null);
        when(agent.await("ses_1", null, 1800)).thenReturn(new Outcome.Answer(APPLIED_LINE));

        Job job = service.applyFor(account, CV);

        assertThat(job.status()).isEqualTo(JobStatus.BLOCKED);
        assertThat(job.reason()).isEqualTo("Already applied to this posting.");
        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(agent).prompt(eq("ses_1"), prompt.capture());
        assertThat(prompt.getValue())
                .contains("- Backend Engineer - https://hiremetech.com/job/1")
                .contains("never apply");
    }

    @Test
    @DisplayName("a question, an agent error and a thrown failure each become a blocked job")
    void nonAnswerOutcomesBecomeBlocked() {
        when(agent.createSession()).thenReturn("ses_1");
        when(agent.latestAssistantMessageId("ses_1")).thenReturn(null);
        when(agent.await("ses_1", null, 1800))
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

        Job job = broken.applyFor(account, CV);

        assertThat(job.status()).isEqualTo(JobStatus.BLOCKED);
        assertThat(job.reason()).startsWith("Could not prepare the CV:");
        verify(agent, never()).createSession();
    }

    @Test
    @DisplayName("a failed final save still leaves a blocked outcome instead of a stuck Found job")
    void saveFailureRecordsBlocked() {
        AppStore failingStore = mock(AppStore.class);
        when(failingStore.jobsForUser("u1")).thenReturn(List.of());
        doNothing().doThrow(new RuntimeException("db down")).doNothing()
                .when(failingStore).saveJob(any(Job.class));
        when(agent.createSession()).thenReturn("ses_1");
        when(agent.latestAssistantMessageId("ses_1")).thenReturn(null);
        when(agent.await("ses_1", null, 1800)).thenReturn(new Outcome.Answer(APPLIED_LINE));
        AutoApplyService failingService = new AutoApplyService(failingStore, agent, tempDir.resolve("cv2"),
                Clock.fixed(NOW, ZoneOffset.UTC));

        Job job = failingService.applyFor(account, CV);

        assertThat(job.status()).isEqualTo(JobStatus.BLOCKED);
        assertThat(job.reason()).isEqualTo("Auto-apply failed: db down");
        ArgumentCaptor<Job> saved = ArgumentCaptor.forClass(Job.class);
        verify(failingStore, times(3)).saveJob(saved.capture());
        assertThat(saved.getAllValues()).extracting(Job::status)
                .containsExactly(JobStatus.FOUND, JobStatus.APPLIED, JobStatus.BLOCKED);
    }

    @Test
    @DisplayName("runDue handles opted-in users one at a time and skips an hour while the previous run is still going")
    void runDueIsSequentialAndSkipsOverlap() throws Exception {
        store.saveCv("u1", CV.filename(), CV.content(), NOW);
        store.setAutoApply("u1", true);
        Account second = store.createAccount("u2", "second@example.com", "h", NOW);
        store.saveCv(second.id(), CV.filename(), CV.content(), NOW);
        store.setAutoApply(second.id(), true);
        Account off = store.createAccount("u3", "off@example.com", "h", NOW);
        store.saveCv(off.id(), CV.filename(), CV.content(), NOW);

        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(agent.createSession()).thenReturn("ses_a", "ses_b");
        when(agent.latestAssistantMessageId(anyString())).thenReturn(null);
        when(agent.await(anyString(), isNull(), anyInt())).thenAnswer(invocation -> {
            if (started.getCount() > 0) {
                started.countDown();
                release.await(3, TimeUnit.SECONDS);
            }
            return new Outcome.Answer("APPLICATION_RESULT {\"status\":\"blocked\",\"reason\":\"none today\"}");
        });

        Thread worker = new Thread(service::runDue);
        worker.start();
        assertThat(started.await(3, TimeUnit.SECONDS)).isTrue();

        service.runDue();
        verify(agent, times(1)).createSession();

        release.countDown();
        worker.join(3000);
        assertThat(worker.isAlive()).isFalse();
        assertThat(awaitJob("u1").status()).isEqualTo(JobStatus.BLOCKED);
        assertThat(awaitJob("u2").status()).isEqualTo(JobStatus.BLOCKED);
        assertThat(store.jobsForUser("u3")).isEmpty();
        verify(agent, times(2)).createSession();
    }

    @Test
    @DisplayName("runDue with no opted-in users does not touch the agent")
    void runDueWithNoUsers() {
        service.runDue();
        verifyNoInteractions(agent);
    }

    @Test
    @DisplayName("a turn that outlives its budget is interrupted and confirmed stopped before its session and CV directory go")
    void timedOutTurnIsCancelledBeforeCleanup() throws Exception {
        Path workDir = tempDir.resolve("cv").resolve("u1");
        when(agent.createSession()).thenReturn("ses_1");
        when(agent.latestAssistantMessageId("ses_1")).thenReturn(null);
        when(agent.await("ses_1", null, 1800)).thenThrow(new TurnTimeoutException("ses_1", 1800));
        when(agent.interrupt("ses_1")).thenReturn(Interrupt.STOPPED);
        when(agent.awaitIdle("ses_1", AutoApplyService.CANCEL_GRACE_SECONDS)).thenReturn(true);

        Job job = service.applyFor(account, CV);

        assertThat(job.status()).isEqualTo(JobStatus.BLOCKED);
        assertThat(job.reason()).isEqualTo("Agent run timed out after 1800 s and was cancelled.");
        InOrder order = inOrder(agent);
        order.verify(agent).interrupt("ses_1");
        order.verify(agent).awaitIdle("ses_1", AutoApplyService.CANCEL_GRACE_SECONDS);
        order.verify(agent).deleteSession("ses_1");
        assertThat(workDir).doesNotExist();
    }

    @Test
    @DisplayName("the blocked reason says only what the cancel confirmed, and an unconfirmed cancel is waited on")
    void timeoutReasonsSayOnlyWhatWasConfirmed() {
        assertThat(timeoutJob(Interrupt.STOPPED, false).reason()).isEqualTo(
                "Agent run timed out after 1800 s; the cancel was sent but the stop was not confirmed.");
        assertThat(timeoutJob(Interrupt.NOT_RUNNING).reason()).isEqualTo(
                "Agent run timed out after 1800 s; the agent had already stopped.");
        assertThat(timeoutJob(Interrupt.UNKNOWN).reason()).isEqualTo(
                "Agent run timed out after 1800 s; the cancel could not be confirmed.");

        verify(agent, times(1)).awaitIdle(anyString(), anyInt());
        verify(agent, times(3)).deleteSession("ses_1");
    }

    @Test
    @DisplayName("a turn that finished just after its budget is recorded as what it did, not as a timeout")
    void lateFinishedTurnIsRecorded() {
        when(agent.createSession()).thenReturn("ses_1");
        when(agent.latestAssistantMessageId("ses_1")).thenReturn(null);
        doThrow(new TurnTimeoutException("ses_1", 1800)).when(agent).await("ses_1", null, 1800);
        when(agent.interrupt("ses_1")).thenReturn(Interrupt.NOT_RUNNING);
        when(agent.await("ses_1", null, AutoApplyService.LATE_READ_SECONDS))
                .thenReturn(new Outcome.Answer(APPLIED_LINE));

        Job job = service.applyFor(account, CV);

        assertThat(job.status()).isEqualTo(JobStatus.APPLIED);
        assertThat(job.url()).isEqualTo("https://hiremetech.com/job/1");
    }

    @Test
    @DisplayName("a session that vanished before the last read keeps the timeout reason instead of a generic failure")
    void vanishedSessionKeepsTheTimeoutReason() {
        when(agent.createSession()).thenReturn("ses_1");
        when(agent.latestAssistantMessageId("ses_1")).thenReturn(null);
        doThrow(new TurnTimeoutException("ses_1", 1800)).when(agent).await("ses_1", null, 1800);
        when(agent.interrupt("ses_1")).thenReturn(Interrupt.NOT_RUNNING);
        doThrow(new SessionNotFoundException("session 'ses_1' is gone")).when(agent)
                .await("ses_1", null, AutoApplyService.LATE_READ_SECONDS);

        assertThat(service.applyFor(account, CV).reason())
                .isEqualTo("Agent run timed out after 1800 s; the agent had already stopped.");
    }

    /** Runs one timed-out turn with the given interrupt result and returns the recorded job. */
    private Job timeoutJob(Interrupt interrupt, boolean idleAfterGrace) {
        when(agent.createSession()).thenReturn("ses_1");
        when(agent.latestAssistantMessageId("ses_1")).thenReturn(null);
        doThrow(new TurnTimeoutException("ses_1", 1800)).when(agent).await("ses_1", null, 1800);
        when(agent.interrupt("ses_1")).thenReturn(interrupt);
        if (interrupt == Interrupt.STOPPED) {
            when(agent.awaitIdle("ses_1", AutoApplyService.CANCEL_GRACE_SECONDS)).thenReturn(idleAfterGrace);
        }
        if (interrupt == Interrupt.NOT_RUNNING) {
            doThrow(new TurnTimeoutException("ses_1", AutoApplyService.LATE_READ_SECONDS))
                    .when(agent).await("ses_1", null, AutoApplyService.LATE_READ_SECONDS);
        }
        return service.applyFor(account, CV);
    }

    private Job timeoutJob(Interrupt interrupt) {
        return timeoutJob(interrupt, true);
    }

    @Test
    @DisplayName("the configured auto-apply budget is the one the turn is given")
    void configuredBudgetReachesTheTurn() {
        AutoApplyService patient = new AutoApplyService(store, agent, tempDir.resolve("cv3"),
                Clock.fixed(NOW, ZoneOffset.UTC), 900);
        when(agent.createSession()).thenReturn("ses_9");
        when(agent.latestAssistantMessageId("ses_9")).thenReturn(null);
        when(agent.await("ses_9", null, 900)).thenReturn(new Outcome.Answer(APPLIED_LINE));

        assertThat(patient.applyFor(account, CV).status()).isEqualTo(JobStatus.APPLIED);
        verify(agent).await("ses_9", null, 900);
    }

    private Job awaitJob(String userId) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (System.nanoTime() < deadline) {
            List<Job> jobs = store.jobsForUser(userId);
            if (!jobs.isEmpty() && jobs.get(0).status() != JobStatus.FOUND) {
                return jobs.get(0);
            }
            Thread.sleep(20);
        }
        throw new AssertionError("no finished job recorded for " + userId);
    }
}
