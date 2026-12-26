package com.akatsuki.keren_job;

import com.akatsuki.keren_job.opencode.OpenCodeAgentClient;
import com.akatsuki.keren_job.opencode.OpenCodeAgentClient.Field;
import com.akatsuki.keren_job.opencode.OpenCodeAgentClient.Form;
import com.akatsuki.keren_job.opencode.OpenCodeAgentClient.Option;
import com.akatsuki.keren_job.opencode.OpenCodeAgentClient.Outcome;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Boots the whole application and drives a search through its real HTTP entry
 * points. Only the OpenCode sidecar is mocked.
 */
@SpringBootTest
@AutoConfigureMockMvc
class SearchFlowComponentTest {

    private static final Pattern POLL_URL = Pattern.compile("hx-get=\"(/api/search/[^\"]+)\"");

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private OpenCodeAgentClient agent;

    @Test
    @DisplayName("a search returns at once, polls while the agent works, then swaps in the answer")
    void searchIsPolledUntilTheAgentAnswers() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        when(agent.createSession()).thenReturn("ses_1");
        when(agent.latestAssistantMessageId("ses_1")).thenReturn(null);
        when(agent.await("ses_1", null)).thenAnswer(invocation -> {
            release.await(5, TimeUnit.SECONDS);
            return new Outcome.Answer("**Backend Engineer** - Acme\nhttps://hiremetech.com/job/123");
        });

        MvcResult started = mockMvc.perform(post("/api/search").param("query", "backend"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Looking for your next job")))
                .andReturn();

        String pollUrl = pollUrl(started);
        mockMvc.perform(get(pollUrl))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("hx-get=\"" + pollUrl + "\"")));

        release.countDown();
        String answer = awaitContent(pollUrl, "Acme");
        assertThat(answer).doesNotContain("Tailor my CV for this job");
    }

    @Test
    @DisplayName("structured matches appear as individual linked cards, with the tailor action below")
    void structuredMatchesRenderCards() throws Exception {
        String answer = searchWithAnswer("""
                {"message":"Two matches for you.","jobs":[
                  {"title":"Backend Engineer","company":"Acme & Co","location":"Tel Aviv",
                   "workMode":"Hybrid","postedDate":"2026-12-26","url":"https://hiremetech.com/job/123",
                   "why":"Java and Spring experience"},
                  {"title":"Java Developer","company":"Example","url":"https://hiremetech.com/job/456"}
                ]}
                """, "Two matches for you.");
        assertThat(answer).containsSubsequence("Two matches for you.", "class=\"job-card\"", "Backend Engineer",
                        "Acme &amp; Co", "Tel Aviv", "Hybrid", "Posted 2026-12-26", "Java and Spring experience",
                        "href=\"https://hiremetech.com/job/123\"", "name=\"matchIndex\" value=\"0\"", "class=\"job-card\"", "Java Developer",
                        "href=\"https://hiremetech.com/job/456\"", "Tailor my CV for this job", "name=\"matchIndex\" value=\"1\"")
                .contains("name=\"searchId\"")
                .doesNotContain("{\"message\"", "Paste the job description");
    }

    @Test
    @DisplayName("valid matches survive bad entries and cards are capped at three")
    void partialMatchesShowTheFirstThreeValidCards() throws Exception {
        String answer = searchWithAnswer("""
                {"message":"Matches for you.","jobs":[
                  {"title":"Invalid match","company":"Example","url":"https://hiremetech.com.example.org/job/100"},
                  {"title":"First valid","company":"Example","url":"http://www.hiremetech.com/job/eng-101_A"},
                  {"title":"Second valid","company":"Example","url":"https://www.hiremetech.com/job/102"},
                  {"title":"Third valid","company":"Example","url":"https://hiremetech.com/job/103"},
                  {"title":"Fourth valid","company":"Example","url":"https://hiremetech.com/job/104"}
                ]}
                """, "Third valid");
        assertThat(answer).containsSubsequence("Matches for you.", "First valid",
                        "href=\"https://hiremetech.com/job/eng-101_A\"", "Second valid",
                        "href=\"https://hiremetech.com/job/102\"", "Third valid")
                .doesNotContain("Invalid match", "Fourth valid", "hiremetech.com.example.org", "{\"message\"");
    }

    @ParameterizedTest
    @CsvSource(value = {
            "Which location are you looking for? | Which location are you looking for?",
            "{\"message\":\"No jobs found today.\",\"jobs\":[]} | No jobs found today.",
            "{\"message\":\"No jobs found today.\"} | No jobs found today.",
            "{\"message\":\"No jobs found today.\",\"jobs\":null} | No jobs found today.",
            "{\"jobs\":[{\"url\":\"https://hiremetech.com/job/123\"}]} | No job matches could be displayed. Try searching again.",
            "{\"message\":\"I found two matches.\",\"jobs\":[null,{\"title\":\"Backend Engineer\"}]} | No job matches could be displayed. Try searching again.",
            "{incomplete <b>markup</b> | {incomplete &lt;b&gt;markup&lt;/b&gt;"
    }, delimiter = '|')
    @DisplayName("replies without displayable jobs fall back to an escaped text bubble")
    void answersWithoutJobsOfferNoTailoring(String agentAnswer, String message) throws Exception {
        String answer = searchWithAnswer(agentAnswer, message);
        assertThat(answer)
                .contains("class=\"response-body\">" + message + "</div>")
                .doesNotContain("class=\"job-card\"", "Tailor my CV for this job", "hx-post=\"/api/tailor\"");
    }

    @Test
    @DisplayName("a failed search is reported on the poll with the contact hint")
    void failedSearchIsReportedOnThePoll() throws Exception {
        when(agent.createSession()).thenThrow(new RuntimeException("OpenCode gateway unreachable"));

        MvcResult started = mockMvc.perform(post("/api/search").param("query", "backend"))
                .andExpect(status().isOk())
                .andReturn();

        awaitContent(pollUrl(started), "OpenCode gateway unreachable\n\nPlease reach Daniel.");
    }

    @Test
    @DisplayName("when the agent asks a question the poll shows the form and the answer is polled too")
    void questionFormIsPolledAndTheAnswerIsPolledToo() throws Exception {
        Form form = new Form("form_1", "Which role?", List.of(
                new Field("role", "Role", "Pick one", "string",
                        List.of(new Option("dev", "Developer")), true, false)));
        when(agent.createSession()).thenReturn("ses_1");
        when(agent.latestAssistantMessageId("ses_1")).thenReturn("msg_0");
        when(agent.await("ses_1", "msg_0"))
                .thenReturn(new Outcome.Question(form))
                .thenReturn(new Outcome.Answer("**Backend Engineer** - Acme\nhttps://hiremetech.com/job/123"));

        MockHttpSession session = new MockHttpSession();
        MvcResult started = mockMvc.perform(post("/api/search").session(session).param("query", "find me a job"))
                .andExpect(status().isOk())
                .andReturn();

        String questionPoll = pollUrl(started);
        String question = awaitContent(questionPoll, "Which role?");
        assertThat(question)
                .contains("hx-post=\"/api/search/answer\"")
                .contains("value=\"form_1\"");

        MvcResult answered = mockMvc.perform(post("/api/search/answer")
                        .session(session)
                        .param("__formId", "form_1")
                        .param("role", "dev"))
                .andExpect(status().isOk())
                .andReturn();

        String answerPoll = pollUrl(answered);
        assertThat(answerPoll).isNotEqualTo(questionPoll);
        assertThat(awaitContent(answerPoll, "Acme")).doesNotContain("Tailor my CV for this job");
        verify(agent).reply("ses_1", "form_1", Map.of("role", "dev"));
    }

    @Test
    @DisplayName("polling an unknown search returns a plain error fragment")
    void pollingAnUnknownSearchReturnsGoneMessage() throws Exception {
        mockMvc.perform(get("/api/search/does-not-exist"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("This search is no longer available. Please try again.")));
    }

    private String searchWithAnswer(String agentAnswer, String expected) throws Exception {
        when(agent.createSession()).thenReturn("ses_1");
        when(agent.await("ses_1", null)).thenReturn(new Outcome.Answer(agentAnswer));
        return awaitContent(pollUrl(mockMvc.perform(post("/api/search").param("query", "backend"))
                .andExpect(status().isOk()).andReturn()), expected);
    }

    private static String pollUrl(MvcResult result) throws Exception {
        Matcher matcher = POLL_URL.matcher(result.getResponse().getContentAsString());
        assertThat(matcher.find()).as("pending fragment carries a poll url").isTrue();
        return matcher.group(1);
    }

    private String awaitContent(String url, String expected) throws Exception {
        long deadline = System.currentTimeMillis() + 5_000;
        String body = "";
        while (System.currentTimeMillis() < deadline) {
            body = mockMvc.perform(get(url))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            if (body.contains(expected)) {
                return body;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("expected '" + expected + "' in poll response but got: " + body);
    }
}
