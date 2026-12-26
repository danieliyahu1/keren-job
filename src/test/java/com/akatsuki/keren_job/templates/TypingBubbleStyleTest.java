package com.akatsuki.keren_job.templates;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The waiting bubble must sit still: a looping opacity pulse is a headache
 * trigger for the person watching it.
 */
class TypingBubbleStyleTest {

    private static final Pattern TYPING_RULE =
            Pattern.compile("\\.bubble\\.typing\\s*\\{([^}]*)}");

    @Test
    @DisplayName("the waiting bubble shows its text without a looping animation")
    void waitingBubbleDoesNotAnimate() throws IOException {
        String css = readStylesheet();

        Matcher rule = TYPING_RULE.matcher(css);
        assertThat(rule.find()).as(".bubble.typing rule exists").isTrue();
        assertThat(rule.group(1))
                .as(".bubble.typing rule")
                .doesNotContain("animation")
                .doesNotContain("pulse");
    }

    private static String readStylesheet() throws IOException {
        try (InputStream stream = TypingBubbleStyleTest.class.getResourceAsStream("/static/css/app.css")) {
            assertThat(stream).as("app.css on the classpath").isNotNull();
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
