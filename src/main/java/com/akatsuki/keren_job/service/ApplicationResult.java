package com.akatsuki.keren_job.service;

import com.akatsuki.keren_job.domain.JobStatus;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.Locale;

/** Parsed outcome of one auto-apply agent turn. */
public record ApplicationResult(JobStatus status, String title, String company, String url, String reason) {

    static final String MARKER = "APPLICATION_RESULT";
    private static final int MAX_FIELD_LENGTH = 500;
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** Parses the last {@code APPLICATION_RESULT {...}} line; never throws on agent chatter. */
    public static ApplicationResult parse(String answer) {
        String payload = resultPayload(answer);
        if (payload == null) {
            return blocked("Agent returned no application result.");
        }
        try {
            return fromNode(MAPPER.readTree(payload));
        } catch (RuntimeException e) {
            return blocked("Agent returned an unreadable application result.");
        }
    }

    static ApplicationResult blocked(String reason) {
        return new ApplicationResult(JobStatus.BLOCKED, "", "", "", reason);
    }

    private static String resultPayload(String answer) {
        if (answer == null) {
            return null;
        }
        String[] lines = answer.split("\\R");
        for (int i = lines.length - 1; i >= 0; i--) {
            String line = lines[i].trim();
            int marker = line.indexOf(MARKER);
            if (marker >= 0) {
                return line.substring(marker + MARKER.length()).trim();
            }
        }
        return null;
    }

    private static ApplicationResult fromNode(JsonNode node) {
        String status = node.path("status").asText("").toLowerCase(Locale.ROOT);
        JobStatus jobStatus = switch (status) {
            case "applied" -> JobStatus.APPLIED;
            case "blocked" -> JobStatus.BLOCKED;
            default -> null;
        };
        if (jobStatus == null) {
            return blocked("Agent returned an unknown application status.");
        }
        String reason = text(node, "reason");
        if (reason.isBlank()) {
            reason = jobStatus == JobStatus.APPLIED ? "Application submitted." : "Application blocked.";
        }
        return new ApplicationResult(jobStatus, text(node, "title"), text(node, "company"),
                text(node, "url"), reason);
    }

    private static String text(JsonNode node, String field) {
        String value = node.path(field).asText("");
        return value.length() > MAX_FIELD_LENGTH ? value.substring(0, MAX_FIELD_LENGTH) : value;
    }
}
