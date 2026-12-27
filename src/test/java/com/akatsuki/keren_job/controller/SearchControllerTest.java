package com.akatsuki.keren_job.controller;

import com.akatsuki.keren_job.opencode.OpenCodeAgentClient.Field;
import com.akatsuki.keren_job.opencode.OpenCodeAgentClient.Form;
import com.akatsuki.keren_job.opencode.OpenCodeAgentClient.Option;
import com.akatsuki.keren_job.opencode.OpenCodeAgentClient.Outcome;
import com.akatsuki.keren_job.service.OpenCodeService;
import com.akatsuki.keren_job.service.SearchJobs;
import com.akatsuki.keren_job.service.UserMessageException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

@ExtendWith(MockitoExtension.class)
class SearchControllerTest {

    @Mock
    private SearchJobs searchJobs;

    @Mock
    private OpenCodeService openCodeService;

    private MockHttpSession session;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        session = new MockHttpSession();
        mockMvc = MockMvcBuilders.standaloneSetup(new SearchController(searchJobs, openCodeService)).build();
    }

    private static Form form() {
        return new Form("form_1", "Which role?", List.of(
                new Field("role", "Role", "Pick one", "string",
                        List.of(new Option("dev", "Developer")), true, false)));
    }

    @Nested
    @DisplayName("POST /api/search")
    class PostSearch {

        @Test
        @DisplayName("starts a job for the browser session and returns the pending fragment")
        void startsJobAndReturnsPendingFragment() throws Exception {
            when(searchJobs.startSearch(session.getId(), "senior developer")).thenReturn("job-1");

            mockMvc.perform(post("/api/search").session(session).param("query", "senior developer"))
                    .andExpect(status().isOk())
                    .andExpect(view().name("fragments/pending :: pending"))
                    .andExpect(model().attribute("pollUrl", "/api/search/job-1"));

            verify(searchJobs).startSearch(session.getId(), "senior developer");
        }

        @Test
        @DisplayName("returns the error fragment when the query is blank")
        void blankQueryReturnsErrorFragment() throws Exception {
            mockMvc.perform(post("/api/search").session(session).param("query", ""))
                    .andExpect(status().isOk())
                    .andExpect(view().name("fragments/error :: error"))
                    .andExpect(model().attributeExists("message"));

            verifyNoInteractions(searchJobs, openCodeService);
        }
    }

    @Nested
    @DisplayName("POST /api/search/answer")
    class PostAnswer {

        @Test
        @DisplayName("starts an answer job from the form values and returns the pending fragment")
        void answerStartsJobAndReturnsPendingFragment() throws Exception {
            when(searchJobs.startAnswer(session.getId(), Map.of("role", "dev", "remote", true)))
                    .thenReturn("job-2");

            mockMvc.perform(post("/api/search/answer")
                            .session(session)
                            .param("__formId", "form_1")
                            .param("role", "dev")
                            .param("remote", "on"))
                    .andExpect(status().isOk())
                    .andExpect(view().name("fragments/pending :: pending"))
                    .andExpect(model().attribute("pollUrl", "/api/search/job-2"));
        }

        @Test
        @DisplayName("a custom answer overrides the selected option and is not sent as a field")
        @SuppressWarnings("unchecked")
        void customAnswerOverridesSelectedOption() throws Exception {
            Form form = new Form("form_1", "Which role?", List.of(
                    new Field("role", "Role", null, "string",
                            List.of(new Option("dev", "Developer")), false, true)));
            when(openCodeService.pendingForm(session.getId())).thenReturn(form);
            when(searchJobs.startAnswer(any(), any())).thenReturn("job-2");

            mockMvc.perform(post("/api/search/answer")
                            .session(session)
                            .param("__formId", "form_1")
                            .param("role", "dev")
                            .param("__custom_role", "DevOps engineer"))
                    .andExpect(status().isOk());

            ArgumentCaptor<Map<String, Object>> captor = ArgumentCaptor.forClass(Map.class);
            verify(searchJobs).startAnswer(any(), captor.capture());
            assertThat(captor.getValue())
                    .containsEntry("role", "DevOps engineer")
                    .doesNotContainKey("__custom_role");
        }

        @Test
        @DisplayName("a custom answer on a multiselect field is appended to the selected options")
        @SuppressWarnings("unchecked")
        void customAnswerIsAppendedToMultiselectOptions() throws Exception {
            Form form = new Form("form_1", "Which stack?", List.of(
                    new Field("skills", "Skills", null, "multiselect",
                            List.of(new Option("java", "Java"), new Option("kotlin", "Kotlin")), false, true)));
            when(openCodeService.pendingForm(session.getId())).thenReturn(form);
            when(searchJobs.startAnswer(any(), any())).thenReturn("job-2");

            mockMvc.perform(post("/api/search/answer")
                            .session(session)
                            .param("__formId", "form_1")
                            .param("skills", "java", "kotlin")
                            .param("__custom_skills", "rust"))
                    .andExpect(status().isOk());

            ArgumentCaptor<Map<String, Object>> captor = ArgumentCaptor.forClass(Map.class);
            verify(searchJobs).startAnswer(any(), captor.capture());
            assertThat(captor.getValue()).containsEntry("skills", List.of("java", "kotlin", "rust"));
        }
    }

    @Nested
    @DisplayName("GET /api/search/{jobId}")
    class PollSearch {

        @Test
        @DisplayName("a running job confirms the status check without replacing the bubble or caching the response")
        void runningReturnsNoContent() throws Exception {
            when(searchJobs.state("job-1")).thenReturn(Optional.of(new SearchJobs.State.Running()));

            mockMvc.perform(get("/api/search/job-1"))
                    .andExpect(status().isNoContent())
                    .andExpect(header().string("Cache-Control", "no-store"))
                    .andExpect(content().string(""));
        }

        @Test
        @DisplayName("legacy text stays plain and gets no structured job cards")
        void doneAnswerPreservesLegacyText() throws Exception {
            String answer = "**Backend Engineer** - Acme\nhttps://hiremetech.com/job/123";
            when(searchJobs.state("job-1"))
                    .thenReturn(Optional.of(new SearchJobs.State.Done(new Outcome.Answer(answer))));
            when(searchJobs.state("job-2"))
                    .thenReturn(Optional.of(new SearchJobs.State.Done(new Outcome.Answer("Which location?"))));

            mockMvc.perform(get("/api/search/job-1"))
                    .andExpect(status().isOk())
                    .andExpect(view().name("fragments/response :: response"))
                    .andExpect(model().attribute("responseText", answer))
                    .andExpect(model().attribute("jobs", List.of()));
            mockMvc.perform(get("/api/search/job-2"))
                    .andExpect(status().isOk())
                    .andExpect(view().name("fragments/response :: response"))
                    .andExpect(model().attribute("jobs", List.of()));
        }

        @Test
        @DisplayName("returns the question fragment with the form model attribute")
        void doneQuestionReturnsQuestionFragment() throws Exception {
            Form form = form();
            when(searchJobs.state("job-1"))
                    .thenReturn(Optional.of(new SearchJobs.State.Done(new Outcome.Question(form))));

            mockMvc.perform(get("/api/search/job-1"))
                    .andExpect(status().isOk())
                    .andExpect(view().name("fragments/question :: question"))
                    .andExpect(model().attribute("form", form));
        }

        @Test
        @DisplayName("a failed turn shows the raw error and tells the user to reach Daniel")
        void errorOutcomeReturnsRawErrorAndContactHint() throws Exception {
            String raw = "{\"type\":\"provider.quota\",\"status\":402,"
                    + "\"message\":\"Insufficient balance.\"}";
            when(searchJobs.state("job-1"))
                    .thenReturn(Optional.of(new SearchJobs.State.Done(new Outcome.Error(raw))));

            mockMvc.perform(get("/api/search/job-1"))
                    .andExpect(status().isOk())
                    .andExpect(view().name("fragments/error :: error"))
                    .andExpect(model().attribute("message", raw + "\n\nPlease reach Daniel."));
        }

        @Test
        @DisplayName("an unexpected exception shows its message and tells the user to reach Daniel")
        void failedJobReturnsMessageAndContactHint() throws Exception {
            when(searchJobs.state("job-1")).thenReturn(Optional.of(
                    new SearchJobs.State.Failed(new RuntimeException("OpenCode prompt returned HTTP 502"))));

            mockMvc.perform(get("/api/search/job-1"))
                    .andExpect(status().isOk())
                    .andExpect(view().name("fragments/error :: error"))
                    .andExpect(model().attribute("message",
                            "OpenCode prompt returned HTTP 502\n\nPlease reach Daniel."));
        }

        @Test
        @DisplayName("a user-facing failure keeps its plain message")
        void failedJobWithUserMessageHasNoContactHint() throws Exception {
            when(searchJobs.state("job-1")).thenReturn(Optional.of(
                    new SearchJobs.State.Failed(new UserMessageException("There is no question to answer."))));

            mockMvc.perform(get("/api/search/job-1"))
                    .andExpect(status().isOk())
                    .andExpect(view().name("fragments/error :: error"))
                    .andExpect(model().attribute("message", "There is no question to answer."));
        }

        @Test
        @DisplayName("an unknown or expired job returns a plain error message")
        void unknownJobReturnsGoneMessage() throws Exception {
            when(searchJobs.state("gone")).thenReturn(Optional.empty());

            mockMvc.perform(get("/api/search/gone"))
                    .andExpect(status().isOk())
                    .andExpect(view().name("fragments/error :: error"))
                    .andExpect(model().attribute("message", SearchController.GONE_MESSAGE));
        }
    }
}
