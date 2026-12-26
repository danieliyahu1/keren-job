package com.akatsuki.keren_job.templates;

import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Renders fragments with the same engine Spring Boot uses. */
final class Templates {

    private static final SpringTemplateEngine ENGINE = engine();

    private Templates() {
    }

    /** Renders the template and asserts that the HTML contains every fragment. */
    static void assertContains(String template, Map<String, Object> variables, String... fragments) {
        assertThat(render(template, variables)).contains(fragments);
    }

    /** Renders the template with the given variables and returns the HTML. */
    static String render(String template, Map<String, Object> variables) {
        Context context = new Context();
        variables.forEach(context::setVariable);
        return ENGINE.process(template, context);
    }

    private static SpringTemplateEngine engine() {
        ClassLoaderTemplateResolver resolver = new ClassLoaderTemplateResolver();
        resolver.setPrefix("templates/");
        resolver.setSuffix(".html");
        resolver.setCharacterEncoding("UTF-8");

        SpringTemplateEngine engine = new SpringTemplateEngine();
        engine.setTemplateResolver(resolver);
        return engine;
    }
}
