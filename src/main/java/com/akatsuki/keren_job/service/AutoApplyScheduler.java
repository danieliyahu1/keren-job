package com.akatsuki.keren_job.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Fires the auto-apply worker once an hour (UTC) when enabled. */
@Slf4j
@Component
@ConditionalOnProperty(name = "app.auto-apply.enabled", havingValue = "true")
public class AutoApplyScheduler {

    private final AutoApplyService autoApplyService;

    public AutoApplyScheduler(AutoApplyService autoApplyService) {
        this.autoApplyService = autoApplyService;
    }

    @Scheduled(cron = "${app.auto-apply.cron:0 0 * * * *}", zone = "UTC")
    public void runHourly() {
        log.info("Auto-apply hour started");
        autoApplyService.runDue();
    }
}
