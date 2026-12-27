package com.akatsuki.keren_job.service;

import java.nio.file.Path;

/** The fixed AUTO_APPLY request contract sent to the agent. */
final class AutoApplyPrompts {

    private AutoApplyPrompts() {
    }

    static String prompt(Path masterCv) {
        return """
                AUTO_APPLY
                Find ONE job that fits the candidate's CV, tailor the CV to it, and submit the application.

                Master CV (DOCX, never modify this file): %s
                Work directory for tailored copies: %s

                Use the hiremetech-jobs skill to search HireMe and the job-application skill to apply.
                Work fully autonomously: do not ask questions and do not wait for the user.
                If you cannot submit the application, report blocked with the exact reason.

                End your final message with exactly one line (no code fence):
                APPLICATION_RESULT {"status":"applied|blocked","title":"<job title>","company":"<company>","url":"<job url>","reason":"<one line>"}
                """.formatted(masterCv, masterCv.getParent());
    }
}
