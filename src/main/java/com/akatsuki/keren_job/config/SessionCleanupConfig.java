package com.akatsuki.keren_job.config;

import com.akatsuki.keren_job.service.ConversationExpiryListener;
import com.akatsuki.keren_job.service.OpenCodeService;
import org.springframework.boot.web.servlet.ServletListenerRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class SessionCleanupConfig {

    @Bean
    ServletListenerRegistrationBean<ConversationExpiryListener> conversationExpiryListener(
            OpenCodeService openCodeService) {
        return new ServletListenerRegistrationBean<>(new ConversationExpiryListener(openCodeService));
    }
}
