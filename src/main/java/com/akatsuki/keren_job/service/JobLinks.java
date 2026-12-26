package com.akatsuki.keren_job.service;

import java.util.regex.Pattern;

/** Recognizes a job result in the agent's answer: a link to a HireMe job posting. */
public final class JobLinks {

    private static final Pattern JOB_LINK =
            Pattern.compile("https?://(?:www\\.)?hiremetech\\.com/job/[A-Za-z0-9_-]+",
                    Pattern.CASE_INSENSITIVE);

    private JobLinks() {
    }

    public static boolean hasJob(String text) {
        return text != null && JOB_LINK.matcher(text).find();
    }
}
