package com.akatsuki.keren_job.controller;

import com.akatsuki.keren_job.domain.Account;
import com.akatsuki.keren_job.service.AuthService;
import com.akatsuki.keren_job.service.UserMessageException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.spring6.view.ThymeleafViewResolver;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

@ExtendWith(MockitoExtension.class)
class AuthControllerTest {

    @Mock
    private AuthService authService;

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
        mockMvc = MockMvcBuilders.standaloneSetup(new AuthController(authService))
                .setViewResolvers(views)
                .build();
    }

    @Test
    @DisplayName("shows the sign-in page to visitors and sends signed-in users to the board")
    void loginPage() throws Exception {
        mockMvc.perform(get("/login"))
                .andExpect(status().isOk())
                .andExpect(view().name("login"))
                .andExpect(model().attributeDoesNotExist("error"));

        MockHttpSession signedIn = new MockHttpSession();
        signedIn.setAttribute(AuthController.SESSION_USER, "u1");
        mockMvc.perform(get("/login").session(signedIn))
                .andExpect(redirectedUrl("/board"));
    }

    @Test
    @DisplayName("signing in stores the account id in the session and goes to the board")
    void loginRedirectsToBoard() throws Exception {
        when(authService.login("a@b.c", "password123", (String) null))
                .thenReturn(new Account("u1", "a@b.c", "hash", false));
        MockHttpSession session = new MockHttpSession();

        mockMvc.perform(post("/api/auth/login").session(session)
                        .param("email", "a@b.c").param("password", "password123"))
                .andExpect(redirectedUrl("/board"));

        assertThat(session.getAttribute(AuthController.SESSION_USER)).isEqualTo("u1");
        verify(authService).login("a@b.c", "password123", (String) null);
    }

    @Test
    @DisplayName("creating an account signs the new user in and goes to the board")
    void registerRedirectsToBoard() throws Exception {
        when(authService.register("new@b.c", "password123", (String) null))
                .thenReturn(new Account("u2", "new@b.c", "hash", false));
        MockHttpSession session = new MockHttpSession();

        mockMvc.perform(post("/api/auth/register").session(session)
                        .param("email", "new@b.c").param("password", "password123"))
                .andExpect(redirectedUrl("/board"));

        assertThat(session.getAttribute(AuthController.SESSION_USER)).isEqualTo("u2");
        verify(authService).register("new@b.c", "password123", (String) null);
    }

    @Test
    @DisplayName("a failed sign-in re-renders the page with the error and keeps the email")
    void failedLoginShowsError() throws Exception {
        when(authService.login("a@b.c", "bad", (String) null))
                .thenThrow(new UserMessageException("Wrong email or password."));

        mockMvc.perform(post("/api/auth/login").param("email", "a@b.c").param("password", "bad"))
                .andExpect(status().isOk())
                .andExpect(view().name("login"))
                .andExpect(model().attribute("error", "Wrong email or password."))
                .andExpect(model().attribute("email", "a@b.c"));
    }

    @Test
    @DisplayName("the per-address limit uses the visitor address from the tunnel's header")
    void clientAddressComesFromTheForwardedHeader() throws Exception {
        when(authService.login("a@b.c", "password123", "198.51.100.4"))
                .thenReturn(new Account("u1", "a@b.c", "hash", false));

        mockMvc.perform(post("/api/auth/login")
                        .header("X-Forwarded-For", "198.51.100.4, 10.42.0.1")
                        .param("email", "a@b.c").param("password", "password123"))
                .andExpect(redirectedUrl("/board"));

        verify(authService).login("a@b.c", "password123", "198.51.100.4");
    }

    @Test
    @DisplayName("a forwarded address from outside the cluster is ignored, so a client cannot pick its own key")
    void forwardedAddressIsIgnoredForOutsideClients() throws Exception {
        when(authService.login("a@b.c", "password123", "198.51.100.9"))
                .thenReturn(new Account("u1", "a@b.c", "hash", false));

        mockMvc.perform(post("/api/auth/login")
                        .with(request -> {
                            request.setRemoteAddr("198.51.100.9");
                            return request;
                        })
                        .header("X-Forwarded-For", "203.0.113.55")
                        .param("email", "a@b.c").param("password", "password123"))
                .andExpect(redirectedUrl("/board"));

        verify(authService).login("a@b.c", "password123", "198.51.100.9");
    }

    @Test
    @DisplayName("a proxy peer with no forwarded address is not used as one shared key")
    void proxyPeerWithoutForwardedAddressIsNotShared() {
        org.springframework.mock.web.MockHttpServletRequest throughProxy =
                new org.springframework.mock.web.MockHttpServletRequest();
        throughProxy.setRemoteAddr("10.42.0.7");
        assertThat(AuthController.clientAddress(throughProxy)).isNull();

        throughProxy.addHeader("X-Forwarded-For", "198.51.100.4");
        assertThat(AuthController.clientAddress(throughProxy)).isEqualTo("198.51.100.4");

        org.springframework.mock.web.MockHttpServletRequest expandedIpv6 =
                new org.springframework.mock.web.MockHttpServletRequest();
        expandedIpv6.setRemoteAddr("0:0:0:0:0:0:0:1");
        expandedIpv6.addHeader("X-Forwarded-For", "198.51.100.6");
        assertThat(AuthController.clientAddress(expandedIpv6)).as("the expanded IPv6 loopback is a proxy too")
                .isEqualTo("198.51.100.6");

        org.springframework.mock.web.MockHttpServletRequest direct = new org.springframework.mock.web.MockHttpServletRequest();
        direct.setRemoteAddr("203.0.113.9");
        assertThat(AuthController.clientAddress(direct)).isEqualTo("203.0.113.9");
    }

    @Test
    @DisplayName("a throttled sign-in shows the throttle message instead of the credentials error")
    void throttledLoginShowsTheMessage() throws Exception {
        when(authService.login("a@b.c", "password123", (String) null))
                .thenThrow(new UserMessageException(AuthService.TOO_MANY_SIGN_INS));

        mockMvc.perform(post("/api/auth/login").param("email", "a@b.c").param("password", "password123"))
                .andExpect(status().isOk())
                .andExpect(view().name("login"))
                .andExpect(model().attribute("error", AuthService.TOO_MANY_SIGN_INS));
    }

    @Test
    @DisplayName("logout invalidates the session and returns to the search page")
    void logoutInvalidatesSession() throws Exception {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(AuthController.SESSION_USER, "u1");

        mockMvc.perform(post("/api/auth/logout").session(session))
                .andExpect(redirectedUrl("/"));

        assertThat(session.isInvalid()).isTrue();
    }
}
