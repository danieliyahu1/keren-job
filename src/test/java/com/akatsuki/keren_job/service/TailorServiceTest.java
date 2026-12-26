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

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TailorServiceTest {

    @Mock
    private OpenCodeAgentClient agent;

    private TailorService service;

    @BeforeEach
    void setUp() {
        service = new TailorService(agent);
    }

    @Test
    @DisplayName("runs the turn in a fresh session, sends CV and job inside their delimiters, and deletes the session")
    void tailorsInAFreshSession() {
        when(agent.createSession()).thenReturn("ses_1");
        when(agent.latestAssistantMessageId("ses_1")).thenReturn("msg_0");
        when(agent.await("ses_1", "msg_0")).thenReturn(new Outcome.Answer("tailored cv"));

        String result = service.tailor("Java developer", "Backend engineer");

        assertThat(result).isEqualTo("tailored cv");
        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(agent).prompt(eq("ses_1"), prompt.capture());
        assertThat(prompt.getValue())
                .startsWith("TAILOR_CV")
                .contains("<JOB>\nBackend engineer\n</JOB>")
                .contains("<CV>\nJava developer\n</CV>");
        verify(agent).deleteSession("ses_1");
    }

    @Test
    @DisplayName("deletes the session even when the turn fails")
    void deletesTheSessionWhenTheTurnFails() {
        when(agent.createSession()).thenReturn("ses_1");
        when(agent.latestAssistantMessageId("ses_1")).thenReturn(null);
        when(agent.await("ses_1", null)).thenThrow(new RuntimeException("model down"));

        assertThatThrownBy(() -> service.tailor("cv", "job"))
                .isInstanceOf(RuntimeException.class)
                .hasMessage("model down");
        verify(agent).deleteSession("ses_1");
    }

    @Test
    @DisplayName("rejects a blank job description before touching OpenCode")
    void rejectsBlankJob() {
        assertThatThrownBy(() -> service.tailor("cv", "  "))
                .isInstanceOf(UserMessageException.class)
                .hasMessage("No matched job was provided.");

        verifyNoInteractions(agent);
    }

    @Test
    @DisplayName("turns a pending question into a user-facing error and cleans up")
    void questionBecomesAUserMessage() {
        when(agent.createSession()).thenReturn("ses_1");
        when(agent.latestAssistantMessageId("ses_1")).thenReturn(null);
        when(agent.await("ses_1", null))
                .thenReturn(new Outcome.Question(new Form("form_1", "Which role?", List.of())));

        assertThatThrownBy(() -> service.tailor("cv", "job"))
                .isInstanceOf(UserMessageException.class)
                .hasMessage("The CV could not be tailored. Try again.");
        verify(agent).deleteSession("ses_1");
    }

    @Test
    @DisplayName("turns a provider error into a user-facing error and cleans up")
    void errorBecomesAUserMessage() {
        when(agent.createSession()).thenReturn("ses_1");
        when(agent.latestAssistantMessageId("ses_1")).thenReturn(null);
        when(agent.await("ses_1", null))
                .thenReturn(new Outcome.Error("{\"type\":\"provider.quota\"}"));

        assertThatThrownBy(() -> service.tailor("cv", "job"))
                .isInstanceOf(UserMessageException.class)
                .hasMessage("The CV could not be tailored. Try again.");
        verify(agent).deleteSession("ses_1");
    }
}
