package com.akatsuki.keren_job.templates;

import com.akatsuki.keren_job.service.JobMatches;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

/**
 * Renders the answer fragment, so the CV tailor action that lives under an
 * answer is checked where the user sees it.
 */
class ResponseTemplateTest {

    private static final JobMatches.Job MATCH = new JobMatches.Job("Backend Engineer", "Acme", "", "", "",
            "https://hiremetech.com/job/123", "", "");

    @Test
    @DisplayName("the answer fragment shows the answer and offers CV tailoring for that job")
    void rendersTheAnswerAndTheTailorAction() {
        Templates.assertContains("fragments/response",
                Map.of("responseText", "", "jobs", List.of(MATCH), "searchId", "search-1"),
                "Backend Engineer",
                "Tailor my CV for this job",
                "hx-post=\"/api/tailor\"",
                "hx-encoding=\"multipart/form-data\"",
                "hx-target=\"#conversation\"",
                "hx-indicator=\"#tailoring\"",
                "name=\"cvFile\"",
                "accept=\"application/pdf,.pdf\"",
                "name=\"searchId\" value=\"search-1\"",
                "name=\"matchIndex\" value=\"0\"");
    }

    @Test
    @DisplayName("the CV file input has a label and there is no job-description field")
    void uploadHasALabelAndNoJobDescription() {
        String html = Templates.render("fragments/response",
                Map.of("responseText", "", "jobs", List.of(MATCH), "searchId", "search-1"));
        org.assertj.core.api.Assertions.assertThat(html)
                .containsSubsequence("<label class=\"tailor-file\">", "CV (PDF)", "name=\"cvFile\"", "</label>")
                .doesNotContain("<textarea", "name=\"job\"");
    }

    @Test
    @DisplayName("an answer with no job hides the tailor action")
    void answerWithoutJobsHidesTheTailorAction() {
        String html = Templates.render("fragments/response",
                Map.of("responseText", "Which location?", "jobs", List.of()));

        org.assertj.core.api.Assertions.assertThat(html)
                .contains("Which location?")
                .doesNotContain("Tailor my CV for this job")
                .doesNotContain("hx-post=\"/api/tailor\"");
    }

    @Test
    @DisplayName("a tailored CV is shown without offering the tailor form again")
    void tailoredCvShowsOnlyTheText() {
        String html = Templates.render("fragments/tailored",
                Map.of("responseText", "**Tailored CV** - Backend Engineer"));

        org.assertj.core.api.Assertions.assertThat(html)
                .contains("**Tailored CV** - Backend Engineer")
                .doesNotContain("Tailor my CV for this job")
                .doesNotContain("hx-post=\"/api/tailor\"");
    }
}
