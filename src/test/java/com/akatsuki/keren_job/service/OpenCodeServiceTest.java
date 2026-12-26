package com.akatsuki.keren_job.service;

import com.akatsuki.keren_job.opencode.OpenCodeAgentClient;
import com.akatsuki.keren_job.opencode.OpenCodeAgentClient.Field;
import com.akatsuki.keren_job.opencode.OpenCodeAgentClient.Form;
import com.akatsuki.keren_job.opencode.OpenCodeAgentClient.Option;
import com.akatsuki.keren_job.opencode.OpenCodeAgentClient.Outcome;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OpenCodeServiceTest {

    private static final String BROWSER = "browser-1";
    private static final long TWENTY_NINE_MINUTES_MS = TimeUnit.MINUTES.toMillis(29);
    private static final long THIRTY_ONE_MINUTES_MS = TimeUnit.MINUTES.toMillis(31);

    @Mock
    private OpenCodeAgentClient agent;

    private final AtomicLong now = new AtomicLong(1_000_000L);
    private OpenCodeService openCodeService;

    @BeforeEach
    void setUp() {
        openCodeService = new OpenCodeService(agent, now::get);
    }

    @Test
    @DisplayName("search sends the user text verbatim on a new OpenCode session")
    void searchSendsRawText() {
        when(agent.createSession()).thenReturn("ses_1");
        when(agent.latestAssistantMessageId("ses_1")).thenReturn("msg_0");
        when(agent.await("ses_1", "msg_0")).thenReturn(new Outcome.Answer("some agent response text"));

        String raw = "  Find me \"java\" jobs\nin Tel Aviv  ";
        Outcome outcome = openCodeService.search(BROWSER, raw);

        assertThat(outcome).isEqualTo(new Outcome.Answer("some agent response text"));

        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(agent).prompt(eq("ses_1"), prompt.capture());
        assertThat(prompt.getValue()).isEqualTo(raw);
    }

    @Test
    @DisplayName("a Question outcome keeps the form in memory without asking the sidecar again")
    void questionStoresPendingForm() {
        Form form = form("form_1");
        when(agent.createSession()).thenReturn("ses_1");
        when(agent.latestAssistantMessageId("ses_1")).thenReturn(null);
        when(agent.await("ses_1", null)).thenReturn(new Outcome.Question(form));

        Outcome outcome = openCodeService.search(BROWSER, "find jobs");

        assertThat(outcome).isEqualTo(new Outcome.Question(form));
        assertThat(openCodeService.pendingForm(BROWSER)).isEqualTo(form);
        verify(agent, never()).form(anyString(), anyString());
    }

    @Test
    @DisplayName("the baseline is kept while answering the agent's question")
    void baselineIsKeptAfterAQuestion() {
        Form form = form("form_1");
        when(agent.createSession()).thenReturn("ses_1");
        when(agent.latestAssistantMessageId("ses_1")).thenReturn("msg_0");
        when(agent.await("ses_1", "msg_0"))
                .thenReturn(new Outcome.Question(form))
                .thenReturn(new Outcome.Answer("here are jobs"));

        openCodeService.search(BROWSER, "find jobs");
        Outcome outcome = openCodeService.answer(BROWSER, Map.of("role", "dev"));

        assertThat(outcome).isEqualTo(new Outcome.Answer("here are jobs"));
        verify(agent).reply("ses_1", "form_1", Map.of("role", "dev"));
        verify(agent, times(1)).latestAssistantMessageId("ses_1");
        verify(agent, times(2)).await("ses_1", "msg_0");
    }

    @Test
    @DisplayName("answering without a pending question is rejected")
    void answerWithoutPendingFormIsRejected() {
        assertThatThrownBy(() -> openCodeService.answer(BROWSER, Map.of()))
                .isInstanceOf(UserMessageException.class)
                .hasMessage("There is no question to answer.");

        verifyNoInteractions(agent);
    }

    @Test
    @DisplayName("pendingForm answers from memory while another search holds the browser lock")
    void pendingFormDoesNotWaitForARunningSearch() throws Exception {
        when(agent.createSession()).thenReturn("ses_1");
        when(agent.latestAssistantMessageId("ses_1")).thenReturn(null);
        Form form = form("form_1");
        CountDownLatch secondSearchStarted = new CountDownLatch(1);
        CountDownLatch releaseSecondSearch = new CountDownLatch(1);
        AtomicInteger awaits = new AtomicInteger();
        when(agent.await("ses_1", null)).thenAnswer(invocation -> {
            if (awaits.getAndIncrement() == 0) {
                return new Outcome.Question(form);
            }
            secondSearchStarted.countDown();
            releaseSecondSearch.await(5, TimeUnit.SECONDS);
            return new Outcome.Answer("done");
        });

        openCodeService.search(BROWSER, "first");
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Outcome> running = pool.submit(() -> openCodeService.search(BROWSER, "second"));
            assertThat(secondSearchStarted.await(5, TimeUnit.SECONDS)).isTrue();

            Form pending = openCodeService.pendingForm(BROWSER);

            assertThat(pending).isNull();
            assertThat(running.isDone()).as("pendingForm returned while the search still holds the lock").isFalse();
            verify(agent, never()).form(anyString(), anyString());

            releaseSecondSearch.countDown();
            assertThat(running.get(5, TimeUnit.SECONDS)).isEqualTo(new Outcome.Answer("done"));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("an answer turn whose session vanished reports that there is no question to answer")
    void answerAfterVanishedSessionReportsNoQuestion() {
        when(agent.createSession()).thenReturn("ses_1");
        when(agent.latestAssistantMessageId("ses_1")).thenReturn(null);
        when(agent.await("ses_1", null)).thenReturn(new Outcome.Question(form("form_1")));
        doThrow(new OpenCodeAgentClient.SessionNotFoundException("gone"))
                .when(agent).reply(eq("ses_1"), eq("form_1"), any());

        openCodeService.search(BROWSER, "find jobs");

        assertThatThrownBy(() -> openCodeService.answer(BROWSER, Map.of("role", "dev")))
                .isInstanceOf(UserMessageException.class)
                .hasMessage("There is no question to answer.");
        verify(agent, times(1)).createSession();
        assertThat(openCodeService.pendingForm(BROWSER)).isNull();
    }

    @Test
    @DisplayName("a new search dismisses the pending question instead of blocking")
    void pendingQuestionIsDismissedForANewSearch() {
        when(agent.createSession()).thenReturn("ses_1");
        when(agent.latestAssistantMessageId("ses_1")).thenReturn("msg_0");
        when(agent.await("ses_1", "msg_0"))
                .thenReturn(new Outcome.Question(form("form_1")))
                .thenReturn(new Outcome.Answer("fresh results"));

        openCodeService.search(BROWSER, "first");
        Outcome outcome = openCodeService.search(BROWSER, "find jobs");

        assertThat(outcome).isEqualTo(new Outcome.Answer("fresh results"));
        verify(agent).cancelForm("ses_1", "form_1");
        verify(agent).prompt("ses_1", "find jobs");
        assertThat(openCodeService.pendingForm(BROWSER)).isNull();
    }

    @Test
    @DisplayName("answering a question after the conversation expired is rejected")
    void answeringAfterTheConversationExpiresIsRejected() {
        when(agent.createSession()).thenReturn("ses_1");
        when(agent.latestAssistantMessageId("ses_1")).thenReturn("msg_0");
        when(agent.await("ses_1", "msg_0")).thenReturn(new Outcome.Question(form("form_1")));

        openCodeService.search(BROWSER, "find jobs");
        now.addAndGet(THIRTY_ONE_MINUTES_MS);

        assertThatThrownBy(() -> openCodeService.answer(BROWSER, Map.of("role", "dev")))
                .isInstanceOf(UserMessageException.class)
                .hasMessage("There is no question to answer.");

        verify(agent).deleteSession("ses_1");
        verify(agent, never()).reply(anyString(), anyString(), any());
    }

    @Test
    @DisplayName("an expired conversation starts a new session without the old baseline or form")
    void expiredConversationStartsClean() {
        when(agent.createSession()).thenReturn("ses_1", "ses_2");
        when(agent.latestAssistantMessageId("ses_1")).thenReturn("msg_0");
        when(agent.await("ses_1", "msg_0")).thenReturn(new Outcome.Question(form("form_1")));
        when(agent.latestAssistantMessageId("ses_2")).thenReturn(null);
        when(agent.await("ses_2", null)).thenReturn(new Outcome.Answer("fresh"));

        openCodeService.search(BROWSER, "first");
        now.addAndGet(THIRTY_ONE_MINUTES_MS);

        Outcome outcome = openCodeService.search(BROWSER, "second");

        assertThat(outcome).isEqualTo(new Outcome.Answer("fresh"));
        verify(agent).deleteSession("ses_1");
        verify(agent).prompt("ses_2", "second");
        verify(agent, never()).cancelForm(anyString(), anyString());
        verify(agent, never()).await(eq("ses_2"), eq("msg_0"));
    }

    @Test
    @DisplayName("a pending question is gone once the conversation expired")
    void pendingFormIsNullAfterExpiry() {
        when(agent.createSession()).thenReturn("ses_1");
        when(agent.latestAssistantMessageId("ses_1")).thenReturn(null);
        when(agent.await("ses_1", null)).thenReturn(new Outcome.Question(form("form_1")));

        openCodeService.search(BROWSER, "find jobs");
        now.addAndGet(THIRTY_ONE_MINUTES_MS);

        assertThat(openCodeService.pendingForm(BROWSER)).isNull();
        verify(agent, never()).form(anyString(), anyString());
        verify(agent, never()).deleteSession(anyString());
    }

    @Test
    @DisplayName("a second search in the same browser waits for the first instead of failing")
    void secondSearchOnTheSameBrowserIsQueued() throws Exception {
        when(agent.createSession()).thenReturn("ses_1");
        when(agent.latestAssistantMessageId("ses_1")).thenReturn("msg_0");
        CountDownLatch firstStarted = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        when(agent.await("ses_1", "msg_0")).thenAnswer(invocation -> {
            if (calls.getAndIncrement() == 0) {
                firstStarted.countDown();
                releaseFirst.await(5, TimeUnit.SECONDS);
                return new Outcome.Answer("first");
            }
            return new Outcome.Answer("second");
        });

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Outcome> first = pool.submit(() -> openCodeService.search(BROWSER, "first query"));
            assertThat(firstStarted.await(5, TimeUnit.SECONDS)).isTrue();
            Future<Outcome> second = pool.submit(() -> openCodeService.search(BROWSER, "second query"));

            Thread.sleep(200);
            verify(agent, times(1)).prompt(anyString(), anyString());
            assertThat(second.isDone()).isFalse();

            releaseFirst.countDown();
            assertThat(first.get(5, TimeUnit.SECONDS)).isEqualTo(new Outcome.Answer("first"));
            assertThat(second.get(5, TimeUnit.SECONDS)).isEqualTo(new Outcome.Answer("second"));
            verify(agent).prompt("ses_1", "first query");
            verify(agent).prompt("ses_1", "second query");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("different browsers search without waiting for each other")
    void differentBrowsersDoNotWait() throws Exception {
        when(agent.createSession()).thenReturn("ses_a", "ses_b");
        when(agent.latestAssistantMessageId(anyString())).thenReturn(null);
        CountDownLatch otherStarted = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        when(agent.await("ses_a", null)).thenAnswer(invocation -> {
            otherStarted.countDown();
            releaseFirst.await(5, TimeUnit.SECONDS);
            return new Outcome.Answer("a");
        });
        when(agent.await("ses_b", null)).thenReturn(new Outcome.Answer("b"));

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Outcome> first = pool.submit(() -> openCodeService.search("browser-a", "q"));
            assertThat(otherStarted.await(5, TimeUnit.SECONDS)).isTrue();
            Future<Outcome> second = pool.submit(() -> openCodeService.search("browser-b", "q"));

            assertThat(second.get(5, TimeUnit.SECONDS)).isEqualTo(new Outcome.Answer("b"));
            assertThat(first.isDone()).isFalse();

            releaseFirst.countDown();
            assertThat(first.get(5, TimeUnit.SECONDS)).isEqualTo(new Outcome.Answer("a"));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("the same OpenCode session is reused within the idle window")
    void sessionIsReusedWithinTheIdleWindow() {
        when(agent.createSession()).thenReturn("ses_1");
        when(agent.latestAssistantMessageId("ses_1")).thenReturn(null);
        when(agent.await("ses_1", null)).thenReturn(new Outcome.Answer("ok"));

        openCodeService.search(BROWSER, "first");
        now.addAndGet(TWENTY_NINE_MINUTES_MS);
        openCodeService.search(BROWSER, "second");

        verify(agent, times(1)).createSession();
        verify(agent, times(2)).prompt(eq("ses_1"), anyString());
    }

    @Test
    @DisplayName("an expired session is replaced before the next prompt is sent")
    void expiredSessionIsReplaced() {
        when(agent.createSession()).thenReturn("ses_stale", "ses_new");
        when(agent.latestAssistantMessageId("ses_stale")).thenReturn(null);
        when(agent.latestAssistantMessageId("ses_new")).thenReturn(null);
        when(agent.await("ses_stale", null)).thenReturn(new Outcome.Answer("old"));
        when(agent.await("ses_new", null)).thenReturn(new Outcome.Answer("fresh"));

        openCodeService.search(BROWSER, "first");
        now.addAndGet(THIRTY_ONE_MINUTES_MS);
        Outcome outcome = openCodeService.search(BROWSER, "second");

        assertThat(outcome).isEqualTo(new Outcome.Answer("fresh"));
        verify(agent).deleteSession("ses_stale");
        verify(agent).prompt("ses_new", "second");
        verify(agent, never()).prompt(eq("ses_stale"), eq("second"));
    }

    @Test
    @DisplayName("a vanished OpenCode session is recreated and the turn retried once")
    void vanishedSessionIsRecreatedOnce() {
        when(agent.createSession()).thenReturn("ses_old", "ses_new");
        when(agent.latestAssistantMessageId("ses_old")).thenReturn("msg_0");
        when(agent.latestAssistantMessageId("ses_new")).thenReturn(null);
        when(agent.await("ses_new", null)).thenReturn(new Outcome.Answer("recovered"));
        doThrow(new OpenCodeAgentClient.SessionNotFoundException("gone"))
                .when(agent).prompt(eq("ses_old"), any());

        Outcome outcome = openCodeService.search(BROWSER, "find jobs");

        assertThat(outcome).isEqualTo(new Outcome.Answer("recovered"));
        verify(agent, times(2)).createSession();
        verify(agent).prompt("ses_new", "find jobs");
    }

    @Test
    @DisplayName("a session that keeps vanishing is not retried forever")
    void vanishedSessionFailsOnSecondAttempt() {
        when(agent.createSession()).thenReturn("ses_old", "ses_new");
        when(agent.latestAssistantMessageId(anyString())).thenReturn(null);
        doThrow(new OpenCodeAgentClient.SessionNotFoundException("gone"))
                .when(agent).prompt(anyString(), any());

        assertThatThrownBy(() -> openCodeService.search(BROWSER, "find jobs"))
                .isInstanceOf(OpenCodeAgentClient.SessionNotFoundException.class);
    }

    @Test
    @DisplayName("closing a browser conversation deletes its OpenCode session and forgets the pending form")
    void closeDeletesSessionAndForgetsConversation() {
        when(agent.createSession()).thenReturn("ses_1", "ses_2");
        when(agent.latestAssistantMessageId("ses_1")).thenReturn(null);
        when(agent.await("ses_1", null)).thenReturn(new Outcome.Question(form("form_1")));
        when(agent.latestAssistantMessageId("ses_2")).thenReturn(null);
        when(agent.await("ses_2", null)).thenReturn(new Outcome.Answer("fresh"));

        openCodeService.search(BROWSER, "find jobs");
        openCodeService.close(BROWSER);

        verify(agent).deleteSession("ses_1");
        assertThat(openCodeService.pendingForm(BROWSER)).isNull();

        Outcome outcome = openCodeService.search(BROWSER, "next");
        assertThat(outcome).isEqualTo(new Outcome.Answer("fresh"));
        verify(agent).prompt("ses_2", "next");
    }

    @Test
    @DisplayName("closing an unknown browser is harmless")
    void closeUnknownBrowserIsHarmless() {
        openCodeService.close("nobody");

        verifyNoInteractions(agent);
    }

    @Test
    @DisplayName("search throws IllegalArgumentException when the query is blank")
    void searchThrowsOnBlankQuery() {
        assertThatThrownBy(() -> openCodeService.search(BROWSER, "  "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("must not be blank");

        verifyNoInteractions(agent);
    }

    private static Form form(String id) {
        return new Form(id, "Which role?", List.of(
                new Field("role", "Role", "Pick one", "string",
                        List.of(new Option("dev", "Developer")), true, false)));
    }
}
