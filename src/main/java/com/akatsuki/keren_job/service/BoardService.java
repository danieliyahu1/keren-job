package com.akatsuki.keren_job.service;

import com.akatsuki.keren_job.domain.CvFile;
import com.akatsuki.keren_job.domain.Job;
import com.akatsuki.keren_job.store.AppStore;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/** What a signed-in user sees and changes on their board. */
@Service
public class BoardService {

    public static final int MAX_CV_BYTES = 10 * 1024 * 1024;
    public static final String CV_TOO_LARGE = "The CV is too large (max 10 MB).";

    private final AppStore store;

    public BoardService(AppStore store) {
        this.store = store;
    }

    public record Board(String email, String cvFilename, boolean autoApply, List<Job> jobs) {
    }

    public Optional<Board> board(String userId) {
        if (userId == null) {
            return Optional.empty();
        }
        return store.findAccountById(userId).map(account -> new Board(
                account.email(),
                store.findCv(userId).map(CvFile::filename).orElse(null),
                account.autoApply(),
                store.jobsForUser(userId)));
    }

    public void uploadCv(String userId, String originalFilename, byte[] content) {
        String filename = safeFilename(originalFilename);
        validateCv(filename, content);
        store.saveCv(userId, filename, content, Instant.now());
    }

    public void setAutoApply(String userId, boolean enabled) {
        store.setAutoApply(userId, enabled);
    }

    private static String safeFilename(String originalFilename) {
        if (originalFilename == null) {
            return "";
        }
        String slashes = originalFilename.replace('\\', '/');
        return slashes.substring(slashes.lastIndexOf('/') + 1).trim();
    }

    private static void validateCv(String filename, byte[] content) {
        requirePresent(filename, content);
        requireDocxExtension(filename);
        requireAllowedSize(content);
        requireDocxMagic(content);
    }

    private static void requirePresent(String filename, byte[] content) {
        if (filename == null || filename.isBlank() || content == null || content.length == 0) {
            throw new UserMessageException("Choose a DOCX file to upload.");
        }
    }

    private static void requireDocxExtension(String filename) {
        if (!filename.toLowerCase(Locale.ROOT).endsWith(".docx")) {
            throw new UserMessageException("Upload your CV as a .docx file.");
        }
    }

    private static void requireAllowedSize(byte[] content) {
        if (content.length > MAX_CV_BYTES) {
            throw new UserMessageException(CV_TOO_LARGE);
        }
    }

    private static void requireDocxMagic(byte[] content) {
        if (content.length < 2 || content[0] != 'P' || content[1] != 'K') {
            throw new UserMessageException("This DOCX file could not be read. Try another file.");
        }
    }
}
