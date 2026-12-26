package com.akatsuki.keren_job.service;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Converts the agent's structured answer into cards, or preserves the original text. */
public record JobMatches(String message, List<JobMatches.Job> jobs) {

    private static final int MAX_CARDS = 3;
    private static final String NO_DISPLAYABLE_MATCHES = "No job matches could be displayed. Try searching again.";
    private static final ObjectMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private static final Pattern POSTING = Pattern.compile("https://hiremetech\\.com/job/[0-9]+");

    public record Job(String title, String company, String location, String workMode,
                      String postedDate, String url, String why) {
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
        String url = text(item, "url");
        if (title.isEmpty() || company.isEmpty() || !POSTING.matcher(url).matches()) {
            return null;
        }
        return new Job(title, company, text(item, "location"), text(item, "workMode"),
                text(item, "postedDate"), url, text(item, "why"));
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isString() ? value.asString().strip() : "";
    }
}
