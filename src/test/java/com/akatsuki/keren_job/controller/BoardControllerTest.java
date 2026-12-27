package com.akatsuki.keren_job.controller;

import com.akatsuki.keren_job.service.AutoApplyPauseService;
import com.akatsuki.keren_job.service.BoardService;
import com.akatsuki.keren_job.service.UserMessageException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.spring6.view.ThymeleafViewResolver;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

@ExtendWith(MockitoExtension.class)
class BoardControllerTest {

    @Mock
    private BoardService boardService;

    @Mock
    private AutoApplyPauseService pauseService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        ClassLoaderTemplateResolver resolver = new ClassLoaderTemplateResolver();
        resolver.setPrefix("/templates/");
        resolver.setSuffix(".html");
        SpringTemplateEngine engine = new SpringTemplateEngine();
        engine.setTemplateResolver(resolver);
        ThymeleafViewResolver views = new ThymeleafViewResolver();
        views.setTemplateEngine(engine);
        views.setCharacterEncoding("UTF-8");
        mockMvc = MockMvcBuilders.standaloneSetup(new BoardController(boardService, pauseService))
                .setViewResolvers(views)
                .build();
    }

    @Test
    @DisplayName("a signed-in user sees their board")
    void boardShowsForSignedInUser() throws Exception {
        when(boardService.board("u1")).thenReturn(Optional.of(
                new BoardService.Board("user@example.com", "cv.docx", true, List.of())));
        when(pauseService.tokenFor("u1")).thenReturn("tok");

        mockMvc.perform(get("/board").session(session()))
                .andExpect(status().isOk())
                .andExpect(view().name("board"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("user@example.com")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("pause-auto-apply?token=tok")));
    }

    @Test
    @DisplayName("visitors without a session are sent to sign in")
    void boardRequiresSignIn() throws Exception {
        mockMvc.perform(get("/board"))
                .andExpect(redirectedUrl("/login"));
        mockMvc.perform(multipart("/api/board/cv").file(file()))
                .andExpect(redirectedUrl("/login"));
        mockMvc.perform(post("/api/board/auto-apply").param("enabled", "on"))
                .andExpect(redirectedUrl("/login"));
        verify(boardService, never()).uploadCv(anyString(), any(), any());
        verify(boardService, never()).setAutoApply(anyString(), anyBoolean());
    }

    @Test
    @DisplayName("a session for a deleted account is sent to sign in")
    void staleSessionIsSentToSignIn() throws Exception {
        when(boardService.board("u1")).thenReturn(Optional.empty());

        mockMvc.perform(get("/board").session(session()))
                .andExpect(redirectedUrl("/login"));
    }

    @Test
    @DisplayName("uploading a CV saves it and redirects back to the board")
    void uploadCvRedirects() throws Exception {
        mockMvc.perform(multipart("/api/board/cv").file(file()).session(session()))
                .andExpect(redirectedUrl("/board"));

        verify(boardService).uploadCv("u1", "cv.docx", "PK..".getBytes());
    }

    @Test
    @DisplayName("an invalid CV shows the error on the board")
    void invalidCvShowsError() throws Exception {
        when(boardService.board("u1")).thenReturn(Optional.of(
                new BoardService.Board("user@example.com", null, false, List.of())));
        when(pauseService.tokenFor("u1")).thenReturn("tok");
        doThrow(new UserMessageException("Upload your CV as a .docx file."))
                .when(boardService).uploadCv(eq("u1"), eq("cv.pdf"), any());

        mockMvc.perform(multipart("/api/board/cv")
                        .file(new MockMultipartFile("cvFile", "cv.pdf", "application/pdf", "x".getBytes()))
                        .session(session()))
                .andExpect(status().isOk())
                .andExpect(view().name("board"))
                .andExpect(model().attribute("error", "Upload your CV as a .docx file."));
    }

    @Test
    @DisplayName("a multipart upload over the framework limit shows the same friendly size error")
    void multipartTooLargeShowsError() throws Exception {
        when(boardService.board("u1")).thenReturn(Optional.of(
                new BoardService.Board("user@example.com", null, false, List.of())));
        when(pauseService.tokenFor("u1")).thenReturn("tok");
        org.springframework.mock.web.MockHttpServletRequest request =
                new org.springframework.mock.web.MockHttpServletRequest();
        request.getSession(true).setAttribute(AuthController.SESSION_USER, "u1");
        org.springframework.ui.ExtendedModelMap model = new org.springframework.ui.ExtendedModelMap();

        String view = new BoardController(boardService, pauseService).uploadTooLarge(request, model);

        assertThat(view).isEqualTo("board");
        assertThat(model.getAttribute("error")).isEqualTo(BoardService.CV_TOO_LARGE);
    }

    @Test
    @DisplayName("a blocked job with no title does not look like it is still running")
    void blockedJobWithoutTitleRendersBlocked() throws Exception {
        com.akatsuki.keren_job.domain.Job blocked = new com.akatsuki.keren_job.domain.Job(
                "j1", "u1", "", "", "", com.akatsuki.keren_job.domain.JobStatus.BLOCKED, "No title returned",
                java.time.Instant.now(), java.time.Instant.now());
        when(boardService.board("u1")).thenReturn(Optional.of(
                new BoardService.Board("user@example.com", "cv.docx", true, List.of(blocked))));
        when(pauseService.tokenFor("u1")).thenReturn("tok");

        mockMvc.perform(get("/board").session(session()))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Application blocked")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("No title returned")));
    }

    @Test
    @DisplayName("the auto-apply checkbox turns the flag on and off")
    void togglesAutoApply() throws Exception {
        mockMvc.perform(post("/api/board/auto-apply").session(session()).param("enabled", "on"))
                .andExpect(redirectedUrl("/board"));
        verify(boardService).setAutoApply("u1", true);

        mockMvc.perform(post("/api/board/auto-apply").session(session()))
                .andExpect(redirectedUrl("/board"));
        verify(boardService).setAutoApply("u1", false);
    }

    private static MockHttpSession session() {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(AuthController.SESSION_USER, "u1");
        return session;
    }

    private static MockMultipartFile file() {
        return new MockMultipartFile("cvFile", "cv.docx", "application/octet-stream", "PK..".getBytes());
    }
}
