package com.akatsuki.keren_job.service;

import com.akatsuki.keren_job.opencode.OpenCodeAgentClient;
import com.akatsuki.keren_job.opencode.OpenCodeAgentClient.Form;
import com.akatsuki.keren_job.opencode.OpenCodeAgentClient.Outcome;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpSession;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OpenCodeServiceTest {

    @Mock
    private OpenCodeAgentClient agent;

    private MockHttpSession session;
    private OpenCodeService openCodeService;

    @BeforeEach
    void setUp() {
        session = new MockHttpSession();
        openCodeService = new OpenCodeService(agent);
    }

    @Test
    @DisplayName("search sends the user text verbatim and stores the session state")
    void searchSendsRawText() {
        when(agent.createSession()).thenReturn("ses_1");
        when(agent.latestAssistantMessageId("ses_1")).thenReturn("msg_0");
        when(agent.await("ses_1", "msg_0")).thenReturn(new Outcome.Answer("some agent response text"));

        String raw = "  Find me \"java\" jobs\nin Tel Aviv  ";
        Outcome outcome = openCodeService.search(session, raw);

        assertThat(outcome).isEqualTo(new Outcome.Answer("some agent response text"));

        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(agent).prompt(eq("ses_1"), prompt.capture());
        assertThat(prompt.getValue()).isEqualTo(raw);

        assertThat(session.getAttribute(OpenCodeService.ATTR_SESSION_ID)).isEqualTo("ses_1");
        assertThat(session.getAttribute(OpenCodeService.ATTR_BASELINE)).isEqualTo("msg_0");
        assertThat(session.getAttribute(OpenCodeService.ATTR_FORM_ID)).isNull();
        assertThat(OpenCodeService.isBusy(session)).isFalse();
    }

    @Test
    @DisplayName("a Question outcome stores the pending form id")
    void questionStoresPendingFormId() {
        Form form = form("form_1");
        when(agent.createSession()).thenReturn("ses_1");
        when(agent.latestAssistantMessageId("ses_1")).thenReturn(null);
        when(agent.await("ses_1", null)).thenReturn(new Outcome.Question(form));

        Outcome outcome = openCodeService.search(session, "find jobs");

        assertThat(outcome).isEqualTo(new Outcome.Question(form));
        assertThat(OpenCodeService.pendingFormId(session)).isEqualTo("form_1");
        assertThat(OpenCodeService.isBusy(session)).isFalse();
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

        openCodeService.search(session, "find jobs");
        assertThat(session.getAttribute(OpenCodeService.ATTR_BASELINE)).isEqualTo("msg_0");

        Outcome outcome = openCodeService.answer(session, Map.of("role", "dev"));

        assertThat(outcome).isEqualTo(new Outcome.Answer("here are jobs"));
        verify(agent).reply("ses_1", "form_1", Map.of("role", "dev"));
        verify(agent, times(1)).latestAssistantMessageId("ses_1");
        verify(agent, times(2)).await("ses_1", "msg_0");
        assertThat(session.getAttribute(OpenCodeService.ATTR_BASELINE)).isEqualTo("msg_0");
        assertThat(OpenCodeService.pendingFormId(session)).isNull();
    }

    @Test
    @DisplayName("the busy lock rejects a second search without touching the agent")
    void busyLockRejectsSecondSearch() {
        session.setAttribute(OpenCodeService.ATTR_BUSY, Boolean.TRUE);

        assertThatThrownBy(() -> openCodeService.search(session, "find jobs"))
                .isInstanceOf(UserMessageException.class)
                .hasMessage("A search is already running in another tab.");

        verifyNoInteractions(agent);
    }

    @Test
    @DisplayName("concurrent searches on one session: exactly one runs, the rest are rejected")
    void concurrentSearchesRunOnlyOnce() throws Exception {
        int callers = 8;
        when(agent.createSession()).thenReturn("ses_1");
        when(agent.latestAssistantMessageId("ses_1")).thenReturn("msg_0");
        when(agent.await("ses_1", "msg_0")).thenReturn(new Outcome.Answer("done"));

        CountDownLatch release = new CountDownLatch(1);
        doAnswer(invocation -> {
            release.await(10, TimeUnit.SECONDS);
            return null;
        }).when(agent).prompt(eq("ses_1"), any());

        AtomicInteger rejected = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(callers);
        try {
            List<Future<Outcome>> results = new ArrayList<>();
            for (int i = 0; i < callers; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    try {
                        return openCodeService.search(session, "find jobs");
                    } catch (UserMessageException e) {
                        rejected.incrementAndGet();
                        return null;
                    }
                }));
            }
            start.countDown();

            long deadline = System.currentTimeMillis() + 5000;
            while (rejected.get() < callers - 1 && System.currentTimeMillis() < deadline) {
                Thread.sleep(10);
            }
            release.countDown();

            int completed = 0;
            for (Future<Outcome> result : results) {
                if (result.get(10, TimeUnit.SECONDS) != null) {
                    completed++;
                }
            }
            assertThat(completed).isEqualTo(1);
            assertThat(rejected.get()).isEqualTo(callers - 1);
            verify(agent, times(1)).prompt(eq("ses_1"), any());
            assertThat(OpenCodeService.isBusy(session)).isFalse();
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("a new search dismisses the pending question instead of blocking")
    void pendingQuestionIsDismissedForANewSearch() {
        session.setAttribute(OpenCodeService.ATTR_SESSION_ID, "ses_1");
        session.setAttribute(OpenCodeService.ATTR_FORM_ID, "form_1");
        session.setAttribute(OpenCodeService.ATTR_LAST_USED, System.currentTimeMillis());

        when(agent.latestAssistantMessageId("ses_1")).thenReturn("msg_1");
        when(agent.await("ses_1", "msg_1")).thenReturn(new Outcome.Answer("fresh results"));

        Outcome outcome = openCodeService.search(session, "find jobs");

        assertThat(outcome).isEqualTo(new Outcome.Answer("fresh results"));
        verify(agent).cancelForm("ses_1", "form_1");
        verify(agent).prompt("ses_1", "find jobs");
        assertThat(OpenCodeService.pendingFormId(session)).isNull();
    }

    @Test
    @DisplayName("answering without a pending question is rejected")
    void answerWithoutPendingFormIsRejected() {
        assertThatThrownBy(() -> openCodeService.answer(session, Map.of()))
                .isInstanceOf(UserMessageException.class)
                .hasMessage("There is no question to answer.");

        verifyNoInteractions(agent);
    }

    @Test
    @DisplayName("a vanished OpenCode session is recreated and the turn retried once")
    void vanishedSessionIsRecreatedOnce() {
        when(agent.createSession()).thenReturn("ses_old", "ses_new");
        when(agent.latestAssistantMessageId("ses_old")).thenReturn("msg_0");
        when(agent.latestAssistantMessageId("ses_new")).thenReturn(null);
        when(agent.await("ses_new", null)).thenReturn(new Outcome.Answer("recovered"));

        org.mockito.Mockito.doThrow(new OpenCodeAgentClient.SessionNotFoundException("gone"))
                .when(agent).prompt(eq("ses_old"), any());

        Outcome outcome = openCodeService.search(session, "find jobs");

        assertThat(outcome).isEqualTo(new Outcome.Answer("recovered"));
        verify(agent, times(2)).createSession();
        verify(agent).prompt("ses_new", "find jobs");
        assertThat(session.getAttribute(OpenCodeService.ATTR_SESSION_ID)).isEqualTo("ses_new");
    }

    @Test
    @DisplayName("search throws IllegalArgumentException when the query is blank")
    void searchThrowsOnBlankQuery() {
        assertThatThrownBy(() -> openCodeService.search(session, "  "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("must not be blank");

        verifyNoInteractions(agent);
    }

    @Test
    @DisplayName("an expired session is replaced before the prompt is sent")
    void expiredSessionIsReplaced() {
        session.setAttribute(OpenCodeService.ATTR_SESSION_ID, "ses_stale");
        session.setAttribute(OpenCodeService.ATTR_LAST_USED, 0L);

        when(agent.createSession()).thenReturn("ses_new");
        when(agent.latestAssistantMessageId("ses_new")).thenReturn(null);
        when(agent.await("ses_new", null)).thenReturn(new Outcome.Answer("ok"));

        openCodeService.search(session, "find jobs");

        verify(agent).deleteSession("ses_stale");
        verify(agent).prompt("ses_new", "find jobs");
        verify(agent, never()).prompt(eq("ses_stale"), any());
    }

    private static Form form(String id) {
        return new Form(id, "Which role?", List.of(
                new OpenCodeAgentClient.Field("role", "Role", "Pick one", "string",
                        List.of(new OpenCodeAgentClient.Option("dev", "Developer")), true, false)));
    }
}
