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
    @DisplayName("the pending bubble keeps checking its job and only swaps in a terminal result")
    void rendersThePollingBubble() {
        Templates.assertContains("fragments/pending", Map.of("pollUrl", "/api/search/job-1"),
                "hx-get=\"/api/search/job-1\"",
                "hx-trigger=\"every 1s\"",
                "hx-sync=\"this:drop\"",
                "style=\"animation: none\"",
                "data-search-status",
                "Last status check:",
                "Elapsed:",
                "hx-target=\"this\"",
                "hx-swap=\"outerHTML\"",
                "Looking for your next job");
    }
}
