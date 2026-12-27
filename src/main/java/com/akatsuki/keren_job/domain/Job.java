package com.akatsuki.keren_job.domain;

import java.time.Instant;

/** One application attempt on a user's board. */
public record Job(
        String id,
        String userId,
        String title,
        String company,
        String url,
        JobStatus status,
        String reason,
        Instant createdAt,
        Instant updatedAt) {
}
