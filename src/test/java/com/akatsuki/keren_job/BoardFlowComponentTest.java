package com.akatsuki.keren_job;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Boots the whole app and drives the saved-user flow through its real HTTP
 * entry points: sign in, upload a CV, enable auto-apply, view the board.
 */
@SpringBootTest
@AutoConfigureMockMvc
class BoardFlowComponentTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    @DisplayName("a signed-in user can upload a CV, turn on auto-apply and see the saved board")
    void savedUserFlow() throws Exception {
        String email = "user-" + UUID.randomUUID() + "@example.com";
        MockHttpSession session = new MockHttpSession();

        mockMvc.perform(post("/api/auth/register").session(session)
                        .param("email", email).param("password", "password123"))
                .andExpect(redirectedUrl("/board"));

        mockMvc.perform(get("/board").session(session))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(email)))
                .andExpect(content().string(containsString("No jobs yet")));

        mockMvc.perform(multipart("/api/board/cv").session(session)
                        .file(new MockMultipartFile("cvFile", "master.docx",
                                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                                "PK..".getBytes())))
                .andExpect(redirectedUrl("/board"));
        mockMvc.perform(post("/api/board/auto-apply").session(session).param("enabled", "on"))
                .andExpect(redirectedUrl("/board"));

        MvcResult board = mockMvc.perform(get("/board").session(session))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Saved: master.docx")))
                .andReturn();
        assertThat(board.getResponse().getContentAsString())
                .contains("checked=\"checked\"");
    }
}
