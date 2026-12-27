package com.akatsuki.keren_job.domain;

/** The board columns a saved user can see. */
public enum JobStatus {
    FOUND("Found"),
    APPLIED("Applied"),
    BLOCKED("Blocked");

    private final String label;

    JobStatus(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
