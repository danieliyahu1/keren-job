package com.akatsuki.keren_job.store;

import lombok.extern.slf4j.Slf4j;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Minimal Turso (libSQL) HTTP pipeline client.
 *
 * <p>Turso speaks the Hrana v2 JSON pipeline at {@code POST <db>/v2/pipeline}:
 * one request carries a list of statements and the response carries typed rows.
 * A JDBC driver is unnecessary for the few queries this app runs.</p>
 */
@Slf4j
public class TursoClient implements SqlExecutor {

    private final URI pipelineUri;
    private final String authToken;
    private final HttpClient httpClient;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public TursoClient(String databaseUrl, String authToken) {
        this.pipelineUri = pipelineUri(databaseUrl);
        this.authToken = authToken == null ? "" : authToken;
        this.httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    @Override
    public List<List<Object>> execute(String sql, List<Object> args) {
        HttpRequest request = HttpRequest.newBuilder(pipelineUri)
                .timeout(Duration.ofSeconds(20))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + authToken)
                .POST(HttpRequest.BodyPublishers.ofString(requestBody(sql, args), StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> response = send(request);
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new RuntimeException("Turso returned HTTP " + response.statusCode() + ": " + response.body());
        }
        return rows(response.body());
    }

    private HttpResponse<String> send(HttpRequest request) {
        try {
            return httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException("Turso request interrupted", e);
        } catch (IOException e) {
            throw new RuntimeException("Turso request failed: " + e.getMessage(), e);
        }
    }

    private String requestBody(String sql, List<Object> args) {
        List<Map<String, Object>> encodedArgs = new ArrayList<>();
        if (args != null) {
            for (Object arg : args) {
                encodedArgs.add(encodeArg(arg));
            }
        }
        Map<String, Object> stmt = new LinkedHashMap<>();
        stmt.put("sql", sql);
        stmt.put("args", encodedArgs);
        stmt.put("want_rows", true);
        Map<String, Object> execute = Map.of("type", "execute", "stmt", stmt);
        try {
            return objectMapper.writeValueAsString(Map.of("requests", List.of(execute)));
        } catch (JacksonException e) {
            throw new RuntimeException("Could not encode Turso request", e);
        }
    }

    private List<List<Object>> rows(String body) {
        JsonNode root;
        try {
            root = objectMapper.readTree(body);
        } catch (JacksonException e) {
            throw new RuntimeException("Turso returned invalid JSON: " + body, e);
        }
        JsonNode results = root.path("results");
        if (!results.isArray() || results.isEmpty()) {
            throw new RuntimeException("Turso response has no results: " + body);
        }
        return parseResult(results.get(0));
    }

    private List<List<Object>> parseResult(JsonNode result) {
        if ("error".equals(result.path("type").asText())) {
            throw new RuntimeException("Turso error: " + result.path("error").path("message").asText("unknown"));
        }
        JsonNode rows = result.path("response").path("result").path("rows");
        List<List<Object>> parsed = new ArrayList<>();
        if (!rows.isArray()) {
            return parsed;
        }
        for (JsonNode row : rows) {
            List<Object> values = new ArrayList<>();
            for (JsonNode value : row) {
                values.add(decodeValue(value));
            }
            parsed.add(values);
        }
        return parsed;
    }

    private Map<String, Object> encodeArg(Object arg) {
        if (arg == null) {
            return Map.of("type", "null");
        }
        if (arg instanceof byte[] bytes) {
            return Map.of("type", "blob", "base64", Base64.getEncoder().encodeToString(bytes));
        }
        if (arg instanceof Boolean bool) {
            return Map.of("type", "integer", "value", bool ? "1" : "0");
        }
        if (arg instanceof Number number) {
            return Map.of("type", "integer", "value", String.valueOf(number.longValue()));
        }
        return Map.of("type", "text", "value", arg.toString());
    }

    private Object decodeValue(JsonNode value) {
        String type = value.path("type").asText();
        return switch (type) {
            case "null" -> null;
            case "integer" -> Long.parseLong(value.path("value").asText());
            case "float" -> Double.parseDouble(value.path("value").asText());
            case "text" -> value.path("value").asText();
            case "blob" -> Base64.getDecoder().decode(value.path("base64").asText());
            default -> throw new RuntimeException("Turso returned an unknown value type: " + type);
        };
    }

    static URI pipelineUri(String databaseUrl) {
        if (databaseUrl == null || databaseUrl.isBlank()) {
            throw new IllegalArgumentException("Turso database URL is blank");
        }
        String url = databaseUrl.trim();
        if (url.startsWith("libsql://")) {
            url = "https://" + url.substring("libsql://".length());
        } else if (!url.startsWith("http://") && !url.startsWith("https://")) {
            throw new IllegalArgumentException("Unsupported Turso database URL: " + databaseUrl);
        }
        while (url.endsWith("/")) {
            url = url.substring(0, url.length() - 1);
        }
        if (!url.endsWith("/v2/pipeline")) {
            url = url + "/v2/pipeline";
        }
        return URI.create(url);
    }
}
