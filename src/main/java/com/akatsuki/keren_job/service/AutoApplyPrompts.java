package com.akatsuki.keren_job.service;

import com.akatsuki.keren_job.domain.Job;

import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;

/** The fixed AUTO_APPLY request contract sent to the agent. */
final class AutoApplyPrompts {

    private AutoApplyPrompts() {
    }

    static String prompt(Path masterCv, List<Job> applied) {
        return """
                AUTO_APPLY
                Find ONE new job that fits the candidate's CV, tailor the CV to it, and submit the application.

                Master CV (DOCX, never modify this file): %s
                Tailored copy goes under: %s/<job-slug>/<master filename>
                Work directory: %s

                Jobs already applied to (never apply to these or any reposting of them again):
                %s

                Use the hiremetech-jobs skill to search HireMe and the job-application skill to apply.
                Work fully autonomously: do not ask questions and do not wait for the user.
                If you cannot submit the application, report blocked with the exact reason.

                End your final message with exactly one line (no code fence):
                APPLICATION_RESULT {"status":"applied|blocked","title":"<job title>","company":"<company>","url":"<job url>","reason":"<one line>"}
                """.formatted(masterCv, masterCv.getParent().resolve("tailored"), masterCv.getParent(),
                history(applied));
    }

    private static String history(List<Job> applied) {
        if (applied.isEmpty()) {
            return "(none yet)";
        }
        return applied.stream()
                .map(job -> "- " + (job.title().isBlank() ? "Applied job" : job.title()) + " - " + job.url())
                .collect(Collectors.joining("\n"));
    }
}
