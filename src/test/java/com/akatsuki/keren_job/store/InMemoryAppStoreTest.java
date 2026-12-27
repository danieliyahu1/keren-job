package com.akatsuki.keren_job.store;

import com.akatsuki.keren_job.domain.Account;
import com.akatsuki.keren_job.domain.Job;
import com.akatsuki.keren_job.domain.JobStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class InMemoryAppStoreTest {

    @Test
    @DisplayName("accounts, CVs, auto-apply and jobs behave like the persistent store")
    void storesAccountsCvsAndJobs() {
        InMemoryAppStore store = new InMemoryAppStore();
        Instant t0 = Instant.parse("2026-12-27T10:00:00Z");
        store.createAccount("u1", "b@x.com", "h", t0);
        store.createAccount("u2", "a@x.com", "h", t0);

        assertThat(store.findAccountByEmail("b@x.com")).map(Account::id).contains("u1");
        assertThat(store.findAccountById("u2")).isPresent();

        store.saveCv("u1", "cv.docx", new byte[]{1}, t0);
        store.saveCv("u2", "cv.docx", new byte[]{2}, t0);
        store.setAutoApply("u1", true);
        store.setAutoApply("u2", true);
        store.setAutoApply("u2", false);

        assertThat(store.autoApplyAccounts()).extracting(Account::id).containsExactly("u1");
        assertThat(store.findCv("u1").orElseThrow().content()).containsExactly((byte) 1);

        Job first = new Job("j1", "u1", "", "", "", JobStatus.FOUND, "", t0, t0);
        store.saveJob(first);
        Job done = new Job("j1", "u1", "Engineer", "Acme", "https://x", JobStatus.APPLIED, "ok",
                t0, t0.plusSeconds(5));
        store.saveJob(done);
        store.saveJob(new Job("j2", "u2", "Other", "Co", "https://y", JobStatus.BLOCKED, "no", t0, t0));

        assertThat(store.jobsForUser("u1")).containsExactly(done);
        List<Job> u2Jobs = store.jobsForUser("u2");
        assertThat(u2Jobs).extracting(Job::id).containsExactly("j2");
    }

    @Test
    @DisplayName("one pause token per user pauses only that user's auto-apply")
    void pauseTokens() {
        InMemoryAppStore store = new InMemoryAppStore();
        Instant t0 = Instant.parse("2026-12-27T10:00:00Z");
        store.createAccount("u1", "a@x.com", "h", t0);
        store.createAccount("u2", "b@x.com", "h", t0);
        store.setAutoApply("u1", true);
        store.setAutoApply("u2", true);

        store.savePauseToken("u1", "tok1");
        store.savePauseToken("u1", "tok2");

        assertThat(store.findPauseToken("u1")).contains("tok1");
        assertThat(store.findPauseToken("u2")).isEmpty();
        assertThat(store.pauseAutoApplyByToken("missing")).isFalse();
        assertThat(store.pauseAutoApplyByToken("tok1")).isTrue();
        assertThat(store.findAccountById("u1").orElseThrow().autoApply()).isFalse();
        assertThat(store.findAccountById("u2").orElseThrow().autoApply()).isTrue();
    }
}
