package com.akatsuki.keren_job.templates;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

/**
 * Renders the answer fragment, so the CV tailor action that lives under an
 * answer is checked where the user sees it.
 */
class ResponseTemplateTest {

    @Test
    @DisplayName("the answer fragment shows the answer and offers CV tailoring for that job")
    void rendersTheAnswerAndTheTailorAction() {
        Templates.assertContains("fragments/response",
                Map.of("responseText", "**Backend Engineer** - Acme", "hasJobs", true),
                "**Backend Engineer** - Acme",
                "Tailor my CV for this job",
                "hx-post=\"/api/tailor\"",
                "hx-encoding=\"multipart/form-data\"",
                "hx-target=\"#conversation\"",
                "hx-indicator=\"#tailoring\"",
                "name=\"cvFile\"",
                "accept=\"application/pdf,.pdf\"",
                "name=\"job\"");
    }

    @Test
    @DisplayName("the CV file input and the job description textarea are each associated with their label")
    void tailorFieldsAreAssociatedWithTheirLabels() {
        Templates.assertContains("fragments/response",
                Map.of("responseText", "answer", "hasJobs", true),
                "<label class=\"tailor-file\" for=\"cvFile\">",
                "<input id=\"cvFile\"",
                "<label class=\"tailor-file\" for=\"job\">",
                "<textarea id=\"job\"");
    }

    @Test
    @DisplayName("an answer with no job hides the tailor action")
    void answerWithoutJobsHidesTheTailorAction() {
        String html = Templates.render("fragments/response",
                Map.of("responseText", "Which location?", "hasJobs", false));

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
