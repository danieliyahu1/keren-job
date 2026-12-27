package com.akatsuki.keren_job.store;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TursoClientTest {

    private HttpServer server;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    @DisplayName("encodes typed arguments and decodes typed rows over the v2 pipeline")
    void encodesAndDecodesTypedValues() throws Exception {
        AtomicReference<String> capturedBody = new AtomicReference<>();
        AtomicReference<String> capturedAuth = new AtomicReference<>();
        AtomicReference<String> capturedPath = new AtomicReference<>();
        String response = """
                {"results":[{"type":"ok","response":{"type":"execute","result":{
                  "cols":[{"name":"a"},{"name":"b"},{"name":"c"},{"name":"d"}],
                  "rows":[
                    [{"type":"text","value":"hello"},{"type":"integer","value":"42"},
                     {"type":"blob","base64":"AQID"},{"type":"null"}]
                  ]}}}]}
                """;
        start(response, capturedBody, capturedAuth, capturedPath);

        TursoClient client = new TursoClient(localHttpUrl(), "secret-token");
        byte[] blob = {1, 2, 3};
        List<List<Object>> rows = client.execute("SELECT ?", List.of("hello", 42, blob, true));

        assertThat(capturedPath.get()).isEqualTo("/v2/pipeline");
        assertThat(capturedAuth.get()).isEqualTo("Bearer secret-token");
        tools.jackson.databind.JsonNode request =
                new tools.jackson.databind.ObjectMapper().readTree(capturedBody.get());
        tools.jackson.databind.JsonNode stmt = request.path("requests").get(0).path("stmt");
        assertThat(stmt.path("sql").asText()).isEqualTo("SELECT ?");
        assertThat(stmt.path("want_rows").asBoolean()).isTrue();
        tools.jackson.databind.JsonNode args = stmt.path("args");
        assertThat(args.get(0).path("type").asText()).isEqualTo("text");
        assertThat(args.get(0).path("value").asText()).isEqualTo("hello");
        assertThat(args.get(1).path("type").asText()).isEqualTo("integer");
        assertThat(args.get(1).path("value").asText()).isEqualTo("42");
        assertThat(args.get(2).path("type").asText()).isEqualTo("blob");
        assertThat(args.get(2).path("base64").asText())
                .isEqualTo(Base64.getEncoder().encodeToString(blob));
        assertThat(args.get(3).path("type").asText()).isEqualTo("integer");
        assertThat(args.get(3).path("value").asText()).isEqualTo("1");
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0)).containsExactly("hello", 42L, blob, null);
    }

    @Test
    @DisplayName("a write statement with no rows returns an empty list")
    void writeStatementReturnsNoRows() throws Exception {
        start("""
                {"results":[{"type":"ok","response":{"type":"execute","result":{
                  "cols":[],"rows":[],"affected_row_count":1}}}]}
                """, new AtomicReference<>(), new AtomicReference<>(), new AtomicReference<>());

        List<List<Object>> rows = new TursoClient(localHttpUrl(), "t")
                .execute("UPDATE accounts SET auto_apply = ? WHERE id = ?", List.of(1, "u1"));

        assertThat(rows).isEmpty();
    }

    @Test
    @DisplayName("a Turso statement error is surfaced with its message")
    void statementErrorIsSurfaced() throws Exception {
        start("""
                {"results":[{"type":"error","error":{"message":"SQLITE_CONSTRAINT_UNIQUE"}}]}
                """, new AtomicReference<>(), new AtomicReference<>(), new AtomicReference<>());

        TursoClient client = new TursoClient(localHttpUrl(), "t");
        assertThatThrownBy(() -> client.execute("INSERT INTO accounts VALUES (?)", List.of("x")))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("SQLITE_CONSTRAINT_UNIQUE");
    }

    @Test
    @DisplayName("a non-2xx response is surfaced with its status and body")
    void non2xxIsSurfaced() throws Exception {
        HttpServer failing = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        failing.createContext("/v2/pipeline", exchange -> {
            byte[] body = "unauthorized".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(401, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        failing.start();
        server = failing;

        TursoClient client = new TursoClient("http://127.0.0.1:" + failing.getAddress().getPort(), "bad");
        assertThatThrownBy(() -> client.execute("SELECT 1", List.of()))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("HTTP 401");
    }

    @Test
    @DisplayName("pipeline URL normalizes libsql and https URLs and rejects unknown schemes")
    void pipelineUrlNormalization() {
        assertThat(TursoClient.pipelineUri("libsql://db.turso.io"))
                .isEqualTo(URI.create("https://db.turso.io/v2/pipeline"));
        assertThat(TursoClient.pipelineUri("https://db.turso.io/"))
                .isEqualTo(URI.create("https://db.turso.io/v2/pipeline"));
        assertThat(TursoClient.pipelineUri("https://db.turso.io/custom/v2/pipeline"))
                .isEqualTo(URI.create("https://db.turso.io/custom/v2/pipeline"));
        assertThatThrownBy(() -> TursoClient.pipelineUri("postgres://db"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private String localHttpUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private void start(String response, AtomicReference<String> body, AtomicReference<String> auth,
                       AtomicReference<String> path) throws Exception {
        HttpServer http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        http.createContext("/", exchange -> {
            path.set(exchange.getRequestURI().getPath());
            auth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        http.start();
        server = http;
    }
}
