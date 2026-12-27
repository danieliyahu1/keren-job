package com.akatsuki.keren_job.service;

import com.akatsuki.keren_job.domain.JobStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ApplicationResultTest {

    @Test
    @DisplayName("parses the last APPLICATION_RESULT line from agent narration")
    void parsesAppliedResult() {
        String answer = """
                I searched HireMe and applied.

                APPLICATION_RESULT {"status":"applied","title":"Backend Engineer","company":"Acme","url":"https://hiremetech.com/job/1","reason":"Confirmation page shown"}
                """;

        ApplicationResult result = ApplicationResult.parse(answer);

        assertThat(result.status()).isEqualTo(JobStatus.APPLIED);
        assertThat(result.title()).isEqualTo("Backend Engineer");
        assertThat(result.company()).isEqualTo("Acme");
        assertThat(result.url()).isEqualTo("https://hiremetech.com/job/1");
        assertThat(result.reason()).isEqualTo("Confirmation page shown");
    }

    @Test
    @DisplayName("parses a blocked result with its reason")
    void parsesBlockedResult() {
        ApplicationResult result = ApplicationResult.parse(
                "APPLICATION_RESULT {\"status\":\"blocked\",\"title\":\"SWE\",\"reason\":\"Greenhouse - excluded by user rule\"}");

        assertThat(result.status()).isEqualTo(JobStatus.BLOCKED);
        assertThat(result.title()).isEqualTo("SWE");
        assertThat(result.reason()).isEqualTo("Greenhouse - excluded by user rule");
    }

    @Test
    @DisplayName("fills a default reason when the agent leaves it blank")
    void defaultsBlankReason() {
        assertThat(ApplicationResult.parse("APPLICATION_RESULT {\"status\":\"applied\"}").reason())
                .isEqualTo("Application submitted.");
        assertThat(ApplicationResult.parse("APPLICATION_RESULT {\"status\":\"blocked\"}").reason())
                .isEqualTo("Application blocked.");
    }

    @Test
    @DisplayName("missing, malformed or unknown results become a blocked result")
    void invalidResultsBecomeBlocked() {
        assertThat(ApplicationResult.parse(null).reason())
                .isEqualTo("Agent returned no application result.");
        assertThat(ApplicationResult.parse("no structured ending here").reason())
                .isEqualTo("Agent returned no application result.");
        assertThat(ApplicationResult.parse("APPLICATION_RESULT not json").reason())
                .isEqualTo("Agent returned an unreadable application result.");
        assertThat(ApplicationResult.parse("APPLICATION_RESULT {\"status\":\"maybe\"}").reason())
                .isEqualTo("Agent returned an unknown application status.");
        assertThat(ApplicationResult.parse("APPLICATION_RESULT {\"status\":\"blocked\"}").status())
                .isEqualTo(JobStatus.BLOCKED);
    }

    @Test
    @DisplayName("truncates very long fields so a chatty agent cannot bloat the board")
    void truncatesLongFields() {
        String longReason = "x".repeat(600);

        ApplicationResult result = ApplicationResult.parse(
                "APPLICATION_RESULT {\"status\":\"blocked\",\"reason\":\"" + longReason + "\"}");

        assertThat(result.reason()).hasSize(500);
    }
}
