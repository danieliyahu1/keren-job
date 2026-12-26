package com.akatsuki.keren_job.templates;

import com.akatsuki.keren_job.opencode.OpenCodeAgentClient.Field;
import com.akatsuki.keren_job.opencode.OpenCodeAgentClient.Form;
import com.akatsuki.keren_job.opencode.OpenCodeAgentClient.Option;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

/**
 * Renders the question fragment, so the form the agent's question turns into is
 * checked where the user sees it.
 */
class QuestionTemplateTest {

    @Test
    @DisplayName("the question fragment renders the title, the fields and the answer action")
    void rendersTheQuestionForm() {
        Form form = new Form("form_1", "Which role?", List.of(
                new Field("role", "Role", "Pick one", "string",
                        List.of(new Option("backend", "Backend"), new Option("frontend", "Frontend")),
                        true, true),
                new Field("notes", "Notes", null, "string", List.of(), false, true)));

        Templates.assertContains("fragments/question", Map.of("form", form),
                "Which role?",
                "Pick one",
                "hx-post=\"/api/search/answer\"",
                "name=\"__formId\"",
                "value=\"form_1\"",
                "name=\"role\"",
                "value=\"backend\"",
                "name=\"__custom_role\"",
                "name=\"notes\"");
    }
}
