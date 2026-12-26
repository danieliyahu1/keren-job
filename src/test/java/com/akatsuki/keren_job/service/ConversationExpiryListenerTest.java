package com.akatsuki.keren_job.service;

import jakarta.servlet.http.HttpSessionEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpSession;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class ConversationExpiryListenerTest {

    @Mock
    private OpenCodeService openCodeService;

    private ConversationExpiryListener listener;

    @BeforeEach
    void setUp() {
        listener = new ConversationExpiryListener(openCodeService);
    }

    @Test
    @DisplayName("an expired HTTP session closes that browser's conversation")
    void sessionDestroyedClosesTheConversation() {
        MockHttpSession session = new MockHttpSession();

        listener.sessionDestroyed(new HttpSessionEvent(session));

        verify(openCodeService).close(session.getId());
    }

    @Test
    @DisplayName("a new HTTP session touches no conversation")
    void sessionCreatedDoesNothing() {
        listener.sessionCreated(new HttpSessionEvent(new MockHttpSession()));

        verifyNoInteractions(openCodeService);
    }
}
