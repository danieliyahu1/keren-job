package com.akatsuki.keren_job.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class AutoApplySchedulerTest {

    @Mock
    private AutoApplyService autoApplyService;

    @Test
    @DisplayName("the hourly trigger runs the auto-apply worker")
    void hourlyTriggerRunsWorker() {
        new AutoApplyScheduler(autoApplyService).runHourly();

        verify(autoApplyService).runDue();
    }
}
