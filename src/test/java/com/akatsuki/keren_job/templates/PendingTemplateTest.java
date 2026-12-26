package com.akatsuki.keren_job.templates;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

/**
 * Renders the pending fragment. MockMvc never executes templates, so without
 * this the poll attributes the browser depends on would only be checked at runtime.
 */
class PendingTemplateTest {

    @Test
    @DisplayName("the pending fragment polls its own job url and replaces itself with the result")
    void rendersThePollingBubble() {
        Templates.assertContains("fragments/pending", Map.of("pollUrl", "/api/search/job-1"),
                "hx-get=\"/api/search/job-1\"",
                "hx-trigger=\"load delay:1s\"",
                "hx-target=\"this\"",
                "hx-swap=\"outerHTML\"",
                "Looking for your next job");
    }
}
