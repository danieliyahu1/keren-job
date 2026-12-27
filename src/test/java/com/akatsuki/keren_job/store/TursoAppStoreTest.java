package com.akatsuki.keren_job.store;

import com.akatsuki.keren_job.domain.Account;
import com.akatsuki.keren_job.domain.CvFile;
import com.akatsuki.keren_job.domain.Job;
import com.akatsuki.keren_job.domain.JobStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class TursoAppStoreTest {

    private record Query(String sql, List<Object> args) {
    }

    private static final class FakeSql implements SqlExecutor {
        final List<Query> queries = new ArrayList<>();
        List<List<Object>> result = List.of();

        @Override
        public List<List<Object>> execute(String sql, List<Object> args) {
            queries.add(new Query(sql, args));
            if (sql.startsWith("CREATE TABLE")) {
                return List.of();
            }
            return result;
        }

        Query lastNonSchema() {
            return queries.stream().filter(q -> !q.sql().startsWith("CREATE TABLE"))
                    .reduce((first, second) -> second).orElseThrow();
        }
    }

    @Test
    @DisplayName("creates the schema once then inserts an account and reads it back")
    void accountRoundTrip() {
        FakeSql sql = new FakeSql();
        TursoAppStore store = new TursoAppStore(sql);
        Instant now = Instant.parse("2026-12-27T10:00:00Z");

        Account created = store.createAccount("u1", "a@b.c", "hash", now);
        assertThat(created.autoApply()).isFalse();
        assertThat(sql.queries.stream().filter(q -> q.sql().startsWith("CREATE ")).count()).isEqualTo(5);

        sql.result = List.of(List.of("u1", "a@b.c", "hash", 1L));
        Optional<Account> found = store.findAccountByEmail("a@b.c");

        assertThat(found).contains(new Account("u1", "a@b.c", "hash", true));
        Query query = sql.lastNonSchema();
        assertThat(query.sql()).contains("WHERE email = ?");
        assertThat(query.args()).containsExactly("a@b.c");
        // schema is not recreated on later calls
        assertThat(sql.queries.stream().filter(q -> q.sql().startsWith("CREATE ")).count()).isEqualTo(5);
    }

    @Test
    @DisplayName("saves the CV blob and reads it back")
    void cvRoundTrip() {
        FakeSql sql = new FakeSql();
        TursoAppStore store = new TursoAppStore(sql);
        Instant now = Instant.parse("2026-12-27T10:00:00Z");
        byte[] content = {0x50, 0x4B, 0x03, 0x04};

        store.saveCv("u1", "cv.docx", content, now);
        Query save = sql.lastNonSchema();
        assertThat(save.sql()).contains("INSERT INTO cvs").contains("ON CONFLICT(user_id)");
        assertThat(save.args()).containsExactly("u1", "cv.docx", content, now.toString());

        sql.result = List.of(List.of("cv.docx", content));
        Optional<CvFile> cv = store.findCv("u1");
        assertThat(cv).isPresent();
        assertThat(cv.get().filename()).isEqualTo("cv.docx");
        assertThat(cv.get().content()).containsExactly(content);
    }

    @Test
    @DisplayName("sets auto-apply and lists only opted-in users with a saved CV")
    void autoApplyAccounts() {
        FakeSql sql = new FakeSql();
        TursoAppStore store = new TursoAppStore(sql);

        store.setAutoApply("u1", true);
        assertThat(sql.lastNonSchema().args()).containsExactly(1, "u1");

        sql.result = List.of(
                List.of("u1", "a@b.c", "h1", 1L),
                List.of("u2", "d@e.f", "h2", 1L));
        List<Account> accounts = store.autoApplyAccounts();

        assertThat(accounts).extracting(Account::id).containsExactly("u1", "u2");
        assertThat(sql.lastNonSchema().sql())
                .contains("JOIN cvs").contains("auto_apply = 1").contains("ORDER BY a.email");
    }

    @Test
    @DisplayName("stores one pause token per user and pauses the account that owns it")
    void pauseTokens() {
        FakeSql sql = new FakeSql();
        TursoAppStore store = new TursoAppStore(sql);

        store.savePauseToken("u1", "tok");
        Query save = sql.lastNonSchema();
        assertThat(save.sql()).contains("INSERT INTO pause_tokens").contains("ON CONFLICT(user_id) DO NOTHING");
        assertThat(save.args()).containsExactly("u1", "tok");

        sql.result = List.of(List.of("tok"));
        assertThat(store.findPauseToken("u1")).contains("tok");
        assertThat(sql.lastNonSchema().sql()).contains("FROM pause_tokens WHERE user_id = ?");
        assertThat(store.findPauseToken(" ")).isEmpty();

        sql.result = List.of(List.of("u1"));
        assertThat(store.pauseAutoApplyByToken("tok")).isTrue();
        assertThat(sql.lastNonSchema().sql()).contains("UPDATE accounts SET auto_apply = 0 WHERE id = ?");
        assertThat(sql.lastNonSchema().args()).containsExactly("u1");

        sql.result = List.of();
        assertThat(store.pauseAutoApplyByToken("nope")).isFalse();
        assertThat(store.pauseAutoApplyByToken(null)).isFalse();
    }

    @Test
    @DisplayName("finds accounts by id, ignoring blank ids")
    void findAccountById() {
        FakeSql sql = new FakeSql();
        TursoAppStore store = new TursoAppStore(sql);

        assertThat(store.findAccountById(" ")).isEmpty();
        assertThat(store.findAccountById(null)).isEmpty();
        assertThat(sql.queries).isEmpty();

        sql.result = List.of(List.of("u1", "a@b.c", "hash", 0L));
        Optional<Account> found = store.findAccountById("u1");

        assertThat(found).contains(new Account("u1", "a@b.c", "hash", false));
        assertThat(sql.lastNonSchema().sql()).contains("WHERE id = ?");
        assertThat(sql.lastNonSchema().args()).containsExactly("u1");
    }

    @Test
    @DisplayName("saves jobs with an upsert and lists them newest first with all fields mapped")
    void jobRoundTrip() {
        FakeSql sql = new FakeSql();
        TursoAppStore store = new TursoAppStore(sql);
        Instant created = Instant.parse("2026-12-27T10:00:00Z");
        Instant updated = Instant.parse("2026-12-27T10:05:00Z");
        Job pending = new Job("j1", "u1", "", "", "", JobStatus.FOUND, "", created, created);

        store.saveJob(pending);
        assertThat(sql.lastNonSchema().sql())
                .contains("INSERT INTO jobs")
                .contains("ON CONFLICT(id) DO UPDATE");
        assertThat(sql.lastNonSchema().args()).hasSize(9);
        assertThat(sql.lastNonSchema().args().get(5)).isEqualTo("FOUND");

        Job done = new Job("j1", "u1", "Backend Engineer", "Acme", "https://x.test/1",
                JobStatus.APPLIED, "Submitted", created, updated);
        store.saveJob(done);
        assertThat(sql.lastNonSchema().sql()).contains("ON CONFLICT(id) DO UPDATE");
        assertThat(sql.lastNonSchema().args()).containsExactly(
                "j1", "u1", "Backend Engineer", "Acme", "https://x.test/1", "APPLIED", "Submitted",
                created.toString(), updated.toString());

        sql.result = List.of(List.of(
                "j1", "u1", "Backend Engineer", "Acme", "https://x.test/1", "APPLIED", "Submitted",
                created.toString(), updated.toString()));
        List<Job> jobs = store.jobsForUser("u1");

        assertThat(jobs).containsExactly(done);
        assertThat(sql.lastNonSchema().sql()).contains("WHERE user_id = ?").contains("ORDER BY updated_at DESC");
    }
}
