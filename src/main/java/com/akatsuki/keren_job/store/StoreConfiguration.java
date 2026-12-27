package com.akatsuki.keren_job.store;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Picks Turso when configured, otherwise an in-memory store for local/dev. */
@Slf4j
@Configuration
public class StoreConfiguration {

    @Bean
    AppStore appStore(@Value("${app.turso.database-url:}") String databaseUrl,
                      @Value("${app.turso.auth-token:}") String authToken) {
        if (databaseUrl == null || databaseUrl.isBlank()) {
            log.warn("TURSO_DATABASE_URL is empty - using the in-memory store; accounts and jobs are lost on restart");
            return new InMemoryAppStore();
        }
        log.info("Using Turso database at {}", databaseUrl);
        return new TursoAppStore(new TursoClient(databaseUrl, authToken));
    }
}
