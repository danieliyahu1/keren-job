package com.akatsuki.keren_job.service;

import jakarta.servlet.http.HttpSessionEvent;
import jakarta.servlet.http.HttpSessionListener;

/** Frees a browser's agent conversation when its HTTP session ends. */
public class ConversationExpiryListener implements HttpSessionListener {

    private final OpenCodeService openCodeService;

    public ConversationExpiryListener(OpenCodeService openCodeService) {
        this.openCodeService = openCodeService;
    }

    @Override
    public void sessionDestroyed(HttpSessionEvent event) {
        openCodeService.close(event.getSession().getId());
    }
}
