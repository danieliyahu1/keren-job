package com.akatsuki.keren_job.controller;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.spring6.view.ThymeleafViewResolver;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

class HomeControllerTest {

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        ThymeleafViewResolver viewResolver = new ThymeleafViewResolver();
        viewResolver.setTemplateEngine(thymeleafTemplateEngine());
        viewResolver.setCharacterEncoding("UTF-8");

        mockMvc = MockMvcBuilders.standaloneSetup(new HomeController())
                .setViewResolvers(viewResolver)
                .build();
    }

    private SpringTemplateEngine thymeleafTemplateEngine() {
        ClassLoaderTemplateResolver templateResolver = new ClassLoaderTemplateResolver();
        templateResolver.setPrefix("/templates/");
        templateResolver.setSuffix(".html");
        templateResolver.setTemplateMode("HTML");

        SpringTemplateEngine engine = new SpringTemplateEngine();
        engine.setTemplateResolver(templateResolver);
        return engine;
    }

    @Test
    @DisplayName("GET / returns HTTP 200 and index view")
    void getIndexReturns200AndIndexView() throws Exception {
        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(view().name("index"));
    }

    @Test
    @DisplayName("GET / renders the empty state, conversation shell, composer and search form wired with htmx")
    void getIndexRendersShellAndComposer() throws Exception {
        assertIndexContains(
                "id=\"empty-state\"",
                "id=\"conversation\"",
                "id=\"validation-message\"",
                "id=\"composer\"",
                "class=\"composer\"",
                ">Send</button>",
                "name=\"query\"",
                "hx-post=\"/api/search\"",
                "hx-target=\"#conversation\"",
                "hx-swap=\"beforeend\"");
    }

    @Test
    @DisplayName("GET / presents one offer: one promise, autofocus on the search box, no CV tailor form")
    void getIndexPresentsOneOffer() throws Exception {
        String html = indexHtml();

        assertThat(html)
                .contains("Tell us the job. See who's hiring.")
                .contains("autofocus")
                .contains("id=\"tailoring\"")
                .doesNotContain("I'll search for matches")
                .doesNotContain("hx-post=\"/api/tailor\"");
    }

    @Test
    @DisplayName("GET / renders client-side validation and request-state scripts")
    void rendersInlineScripts() throws Exception {
        String html = indexHtml();

        assertThat(html).contains(
                "htmx:beforeRequest",
                "htmx:afterRequest",
                "validation-message");
    }

    private String indexHtml() throws Exception {
        return mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    private void assertIndexContains(String... fragments) throws Exception {
        ResultActions actions = mockMvc.perform(get("/")).andExpect(status().isOk());
        for (String fragment : fragments) {
            actions.andExpect(content().string(containsString(fragment)));
        }
    }
}
