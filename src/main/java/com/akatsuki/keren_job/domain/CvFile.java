package com.akatsuki.keren_job.domain;

import java.util.Arrays;
import java.util.Objects;

/** The user's master CV as uploaded; the agent works on a tailored copy. */
public record CvFile(String filename, byte[] content) {

    @Override
    public boolean equals(Object other) {
        return other instanceof CvFile that
                && Objects.equals(filename, that.filename)
                && Arrays.equals(content, that.content);
    }

    @Override
    public int hashCode() {
        return 31 * Objects.hashCode(filename) + Arrays.hashCode(content);
    }

    @Override
    public String toString() {
        return "CvFile[filename=" + filename + ", bytes=" + (content == null ? 0 : content.length) + "]";
    }
}
