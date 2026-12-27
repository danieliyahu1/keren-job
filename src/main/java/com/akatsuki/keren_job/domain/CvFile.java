package com.akatsuki.keren_job.domain;

/** The user's master CV as uploaded; the agent works on a tailored copy. */
public record CvFile(String filename, byte[] content) {
}
