package com.akatsuki.keren_job.controller;

import com.akatsuki.keren_job.service.AutoApplyPauseService;
import com.akatsuki.keren_job.store.InMemoryAppStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.spring6.view.ThymeleafViewResolver;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

class PauseControllerTest {

    private InMemoryAppStore store;
    private AutoApplyPauseService pauseService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        store = new InMemoryAppStore();
        store.createAccount("u1", "a@x.com", "h", Instant.parse("2026-12-27T10:00:00Z"));
        store.setAutoApply("u1", true);
        pauseService = new AutoApplyPauseService(store);

        ClassLoaderTemplateResolver resolver = new ClassLoaderTemplateResolver();
        resolver.setPrefix("/templates/");
        resolver.setSuffix(".html");
        SpringTemplateEngine engine = new SpringTemplateEngine();
        engine.setTemplateResolver(resolver);
        ThymeleafViewResolver views = new ThymeleafViewResolver();
        views.setTemplateEngine(engine);
        views.setCharacterEncoding("UTF-8");
        mockMvc = MockMvcBuilders.standaloneSetup(new PauseController(pauseService))
                .setViewResolvers(views)
                .build();
    }

    @Test
    @DisplayName("opening the link asks first and leaves auto-apply alone")
    void linkAsksBeforePausing() throws Exception {
        String token = pauseService.tokenFor("u1");

        mockMvc.perform(get("/pause-auto-apply").param("token", token))
                .andExpect(status().isOk())
                .andExpect(view().name("pause"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Stop auto-apply?")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString(token)));

        assertThat(store.findAccountById("u1").orElseThrow().autoApply()).isTrue();
    }

    @Test
    @DisplayName("confirming the page turns auto-apply off")
    void confirmingPauses() throws Exception {
        String token = pauseService.tokenFor("u1");

        mockMvc.perform(post("/api/pause-auto-apply").param("token", token))
                .andExpect(status().isOk())
                .andExpect(view().name("pause"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Auto-apply is off")));

        assertThat(store.findAccountById("u1").orElseThrow().autoApply()).isFalse();
    }

    @Test
    @DisplayName("a wrong token says the link is not valid and changes nothing")
    void wrongTokenIsRejected() throws Exception {
        pauseService.tokenFor("u1");

        mockMvc.perform(post("/api/pause-auto-apply").param("token", "not-a-real-token"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("not valid")));

        assertThat(store.findAccountById("u1").orElseThrow().autoApply()).isTrue();
    }

    @Test
    @DisplayName("a link with no code explains what is missing")
    void missingTokenExplains() throws Exception {
        mockMvc.perform(get("/pause-auto-apply"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("This link is incomplete")));
    }
}
