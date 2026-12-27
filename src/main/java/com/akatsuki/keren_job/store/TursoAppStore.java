package com.akatsuki.keren_job.store;

import com.akatsuki.keren_job.domain.Account;
import com.akatsuki.keren_job.domain.CvFile;
import com.akatsuki.keren_job.domain.Job;
import com.akatsuki.keren_job.domain.JobStatus;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Turso-backed {@link AppStore}. Tables are created on first use. */
public class TursoAppStore implements AppStore {

    private static final String ACCOUNT_COLUMNS = "id, email, password_hash, auto_apply";
    private static final String JOB_COLUMNS =
            "id, user_id, title, company, url, status, reason, created_at, updated_at";

    private final SqlExecutor sql;
    private volatile boolean schemaReady;

    public TursoAppStore(SqlExecutor sql) {
        this.sql = sql;
    }

    @Override
    public Optional<Account> findAccountByEmail(String email) {
        return findAccount("email", email == null ? "" : email.trim().toLowerCase(java.util.Locale.ROOT));
    }

    @Override
    public Optional<Account> findAccountById(String id) {
        if (id == null || id.isBlank()) {
            return Optional.empty();
        }
        return findAccount("id", id);
    }

    private Optional<Account> findAccount(String column, String value) {
        ensureSchema();
        return first("SELECT " + ACCOUNT_COLUMNS + " FROM accounts WHERE " + column + " = ?", List.of(value))
                .map(TursoAppStore::toAccount);
    }

    @Override
    public Account createAccount(String id, String email, String passwordHash, Instant now) {
        ensureSchema();
        sql.execute("INSERT INTO accounts (id, email, password_hash, auto_apply, created_at) VALUES (?, ?, ?, 0, ?)",
                List.of(id, email, passwordHash, now.toString()));
        return new Account(id, email, passwordHash, false);
    }

    @Override
    public void saveCv(String userId, String filename, byte[] content, Instant now) {
        ensureSchema();
        sql.execute("INSERT INTO cvs (user_id, filename, content, updated_at) VALUES (?, ?, ?, ?) "
                        + "ON CONFLICT(user_id) DO UPDATE SET filename = excluded.filename, "
                        + "content = excluded.content, updated_at = excluded.updated_at",
                args(userId, filename, content, now.toString()));
    }

    @Override
    public Optional<CvFile> findCv(String userId) {
        ensureSchema();
        return first("SELECT filename, content FROM cvs WHERE user_id = ?", List.of(userId))
                .map(row -> new CvFile(text(row, 0), (byte[]) row.get(1)));
    }

    @Override
    public void setAutoApply(String userId, boolean enabled) {
        ensureSchema();
        sql.execute("UPDATE accounts SET auto_apply = ? WHERE id = ?", List.of(enabled ? 1 : 0, userId));
    }

    @Override
    public Optional<String> findPauseToken(String userId) {
        ensureSchema();
        if (userId == null || userId.isBlank()) {
            return Optional.empty();
        }
        return first("SELECT token FROM pause_tokens WHERE user_id = ?", List.of(userId))
                .map(row -> text(row, 0));
    }

    @Override
    public void savePauseToken(String userId, String token) {
        ensureSchema();
        sql.execute("INSERT INTO pause_tokens (user_id, token) VALUES (?, ?) ON CONFLICT(user_id) DO NOTHING",
                List.of(userId, token));
    }

    @Override
    public boolean pauseAutoApplyByToken(String token) {
        ensureSchema();
        if (token == null || token.isBlank()) {
            return false;
        }
        Optional<List<Object>> owner = first("SELECT user_id FROM pause_tokens WHERE token = ?", List.of(token));
        if (owner.isEmpty()) {
            return false;
        }
        sql.execute("UPDATE accounts SET auto_apply = 0 WHERE id = ?", List.of(text(owner.get(), 0)));
        return true;
    }

    @Override
    public List<Account> autoApplyAccounts() {
        ensureSchema();
        List<List<Object>> rows = sql.execute(
                "SELECT a.id, a.email, a.password_hash, a.auto_apply FROM accounts a "
                        + "JOIN cvs c ON c.user_id = a.id WHERE a.auto_apply = 1 ORDER BY a.email",
                List.of());
        return rows.stream().map(TursoAppStore::toAccount).toList();
    }

    @Override
    public void saveJob(Job job) {
        ensureSchema();
        sql.execute("INSERT INTO jobs (" + JOB_COLUMNS + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?) "
                        + "ON CONFLICT(id) DO UPDATE SET title = excluded.title, company = excluded.company, "
                        + "url = excluded.url, status = excluded.status, reason = excluded.reason, "
                        + "updated_at = excluded.updated_at",
                args(job.id(), job.userId(), nullable(job.title()), nullable(job.company()),
                        nullable(job.url()), job.status().name(), nullable(job.reason()),
                        job.createdAt().toString(), job.updatedAt().toString()));
    }

    @Override
    public List<Job> jobsForUser(String userId) {
        ensureSchema();
        List<List<Object>> rows = sql.execute(
                "SELECT " + JOB_COLUMNS + " FROM jobs WHERE user_id = ? ORDER BY updated_at DESC, id DESC",
                List.of(userId));
        return rows.stream().map(TursoAppStore::toJob).toList();
    }

    private void ensureSchema() {
        if (schemaReady) {
            return;
        }
        synchronized (this) {
            if (schemaReady) {
                return;
            }
            for (String statement : List.of(
                    "CREATE TABLE IF NOT EXISTS accounts (id TEXT PRIMARY KEY, email TEXT NOT NULL UNIQUE, "
                            + "password_hash TEXT NOT NULL, auto_apply INTEGER NOT NULL DEFAULT 0, "
                            + "created_at TEXT NOT NULL)",
                    "CREATE TABLE IF NOT EXISTS pause_tokens (user_id TEXT PRIMARY KEY, token TEXT NOT NULL UNIQUE)",
                    "CREATE TABLE IF NOT EXISTS cvs (user_id TEXT PRIMARY KEY, filename TEXT NOT NULL, "
                            + "content BLOB NOT NULL, updated_at TEXT NOT NULL)",
                    "CREATE TABLE IF NOT EXISTS jobs (id TEXT PRIMARY KEY, user_id TEXT NOT NULL, title TEXT, "
                            + "company TEXT, url TEXT, status TEXT NOT NULL, reason TEXT, created_at TEXT NOT NULL, "
                            + "updated_at TEXT NOT NULL)",
                    "CREATE UNIQUE INDEX IF NOT EXISTS idx_jobs_applied_url ON jobs(user_id, url) "
                            + "WHERE status = 'APPLIED' AND url IS NOT NULL")) {
                sql.execute(statement, List.of());
            }
            schemaReady = true;
        }
    }

    private Optional<List<Object>> first(String sqlText, List<Object> args) {
        List<List<Object>> rows = sql.execute(sqlText, args);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    private static Account toAccount(List<Object> row) {
        return new Account(text(row, 0), text(row, 1), text(row, 2), number(row.get(3)) != 0);
    }

    private static Job toJob(List<Object> row) {
        return new Job(
                text(row, 0),
                text(row, 1),
                text(row, 2),
                text(row, 3),
                text(row, 4),
                JobStatus.valueOf(text(row, 5)),
                text(row, 6),
                Instant.parse(text(row, 7)),
                Instant.parse(text(row, 8)));
    }

    private static String text(List<Object> row, int index) {
        Object value = row.get(index);
        return value == null ? "" : value.toString();
    }

    private static long number(Object value) {
        return value instanceof Number n ? n.longValue() : 0L;
    }

    private static String nullable(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private static List<Object> args(Object... values) {
        List<Object> list = new ArrayList<>();
        for (Object value : values) {
            list.add(value);
        }
        return list;
    }
}
