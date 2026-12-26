package com.akatsuki.keren_job.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class JobLinksTest {

    @Test
    @DisplayName("an answer with a HireMe job link is a job result")
    void jobLinkIsAJob() {
        assertThat(JobLinks.hasJob("**Backend Engineer** - Acme\nhttps://hiremetech.com/job/123"))
                .isTrue();
    }

    @Test
    @DisplayName("text with no HireMe job link is not a job result")
    void textWithoutJobLinkIsNotAJob() {
        assertThat(JobLinks.hasJob("Which location are you looking for?\n\n1. **Remote**\n2. **Europe**"))
                .isFalse();
        assertThat(JobLinks.hasJob("https://example.com/job/123")).isFalse();
        assertThat(JobLinks.hasJob(null)).isFalse();
    }
}
