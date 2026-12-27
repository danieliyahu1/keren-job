package com.akatsuki.keren_job.domain;

/** One saved user. {@code passwordHash} is never shown to the browser. */
public record Account(String id, String email, String passwordHash, boolean autoApply) {
}
