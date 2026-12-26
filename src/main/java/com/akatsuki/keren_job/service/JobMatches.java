package com.akatsuki.keren_job.service;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Converts the agent's structured answer into cards, or preserves the original text. */
public record JobMatches(String message, List<JobMatches.Job> jobs) {

    private static final int MAX_CARDS = 3;
    private static final String NO_DISPLAYABLE_MATCHES = "No job matches could be displayed. Try searching again.";
    private static final ObjectMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private static final String CANONICAL_POSTING = "https://hiremetech.com/job/";
    private static final Pattern POSTING = Pattern.compile("https?://(?:www\\.)?hiremetech\\.com/job/([A-Za-z0-9_-]+)",
            Pattern.CASE_INSENSITIVE);

    public record Job(String title, String company, String location, String workMode,
                      String postedDate, String url, String why, String description) {

        public String tailoringContext() {
            String posting = title + " at " + company + "\nPosting: " + url;
            return description.isEmpty() ? posting : posting + "\n\n" + description;
        }
    }

    public static JobMatches fromAnswer(String answer) {
        JobMatches fallback = new JobMatches(answer, List.of());
        if (answer == null || !answer.stripLeading().startsWith("{")) {
            return fallback;
        }
        try {
            return readMatches(JSON.readTree(answer));
        } catch (JacksonException e) {
            return fallback;
        }
    }

    private static JobMatches readMatches(JsonNode root) {
        String message = text(root, "message");
        JsonNode results = root.path("jobs");
        List<Job> cards = readCards(results);
        if (cards.isEmpty() && (message.isEmpty() || hasRejectedMatches(results))) {
            message = NO_DISPLAYABLE_MATCHES;
        }
        return new JobMatches(message, cards);
    }

    private static boolean hasRejectedMatches(JsonNode results) {
        return results.isArray() && !results.isEmpty();
    }

    private static List<Job> readCards(JsonNode results) {
        if (!results.isArray()) {
            return List.of();
        }
        List<Job> cards = new ArrayList<>(MAX_CARDS);
        for (JsonNode item : results) {
            Job job = readJob(item);
            if (job != null) {
                cards.add(job);
                if (cards.size() == MAX_CARDS) {
                    break;
                }
            }
        }
        return List.copyOf(cards);
    }

    private static Job readJob(JsonNode item) {
        String title = text(item, "title");
        String company = text(item, "company");
        Matcher posting = POSTING.matcher(text(item, "url"));
        if (title.isEmpty() || company.isEmpty() || !posting.matches()) {
            return null;
        }
        return new Job(title, company, text(item, "location"), text(item, "workMode"),
                text(item, "postedDate"), CANONICAL_POSTING + posting.group(1), text(item, "why"),
                text(item, "description"));
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isString() ? value.asString().strip() : "";
    }
}
