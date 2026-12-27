package com.akatsuki.keren_job.service;

import com.akatsuki.keren_job.domain.Job;
import com.akatsuki.keren_job.domain.JobStatus;
import com.akatsuki.keren_job.store.InMemoryAppStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BoardServiceTest {

    private static final byte[] VALID_DOCX = {'P', 'K', 3, 4, 0, 0};

    private InMemoryAppStore store;
    private BoardService service;

    @BeforeEach
    void setUp() {
        store = new InMemoryAppStore();
        store.createAccount("u1", "user@example.com", "hash", Instant.now());
        service = new BoardService(store);
    }

    @Test
    @DisplayName("unknown or missing user has no board")
    void noBoardForUnknownUser() {
        assertThat(service.board(null)).isEmpty();
        assertThat(service.board("missing")).isEmpty();
    }

    @Test
    @DisplayName("a board shows the email, CV filename, auto-apply flag and saved jobs")
    void boardShowsAccountCvAndJobs() {
        service.uploadCv("u1", "C:\\fakepath\\Daniel CV.docx", VALID_DOCX);
        service.setAutoApply("u1", true);
        Job job = new Job("j1", "u1", "Backend Engineer", "Acme", "https://x.test/1",
                JobStatus.APPLIED, "Submitted", Instant.now(), Instant.now());
        store.createJob(job);

        BoardService.Board board = service.board("u1").orElseThrow();

        assertThat(board.email()).isEqualTo("user@example.com");
        assertThat(board.cvFilename()).isEqualTo("Daniel CV.docx");
        assertThat(board.autoApply()).isTrue();
        assertThat(board.jobs()).containsExactly(job);
        assertThat(store.findCv("u1").orElseThrow().content()).containsExactly(VALID_DOCX);
    }

    @Test
    @DisplayName("saved CVs must be a non-empty DOCX up to 10 MB")
    void rejectsInvalidCvUploads() {
        assertRejected(null, VALID_DOCX, "Choose a DOCX file to upload.");
        assertRejected("cv.docx", new byte[0], "Choose a DOCX file to upload.");
        assertRejected("cv.pdf", VALID_DOCX, "Upload your CV as a .docx file.");
        assertRejected("cv.docx", new byte[BoardService.MAX_CV_BYTES + 1],
                "The CV is too large (max 10 MB).");
        assertRejected("cv.docx", "not a zip".getBytes(), "This DOCX file could not be read. Try another file.");
    }

    @Test
    @DisplayName("setAutoApply stores the flag")
    void setAutoApply() {
        service.setAutoApply("u1", true);
        assertThat(store.findAccountById("u1").orElseThrow().autoApply()).isTrue();
        service.setAutoApply("u1", false);
        assertThat(store.findAccountById("u1").orElseThrow().autoApply()).isFalse();
    }

    private void assertRejected(String filename, byte[] content, String message) {
        assertThatThrownBy(() -> service.uploadCv("u1", filename, content))
                .isInstanceOf(UserMessageException.class)
                .hasMessage(message);
        assertThat(store.findCv("u1")).isEmpty();
    }
}
