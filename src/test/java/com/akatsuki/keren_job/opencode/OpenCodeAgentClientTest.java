package com.akatsuki.keren_job.opencode;

import com.akatsuki.keren_job.opencode.OpenCodeAgentClient.Form;
import com.akatsuki.keren_job.opencode.OpenCodeAgentClient.Interrupt;
import com.akatsuki.keren_job.opencode.OpenCodeAgentClient.Outcome;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OpenCodeAgentClientTest {

    private HttpServer server;
    private OpenCodeAgentClient client;

    private final List<String> promptBodies = new CopyOnWriteArrayList<>();
    private final List<String> formReplyBodies = new CopyOnWriteArrayList<>();
    private final List<String> cancelledForms = new CopyOnWriteArrayList<>();
    private final List<String> authorizationHeaders = new CopyOnWriteArrayList<>();

    private volatile String createdSessionId = "ses_test";
    private volatile int promptStatus = 200;
    private volatile boolean messagesAvailable;
    private volatile boolean formPending;
    private volatile boolean toolMessageFirst;
    private volatile boolean narratedToolMessageFirst;
    private volatile String errorMessageJson;
    private volatile String formJson = "{}";
    private volatile boolean waitBlocks;
    private volatile int waitStatus = 204;
    private volatile int interruptStatus = 200;
    private volatile String interruptBody = "{\"interrupted\":true}";
    private final List<String> interruptedSessions = new CopyOnWriteArrayList<>();
    private final java.util.concurrent.atomic.AtomicInteger messageCalls =
            new java.util.concurrent.atomic.AtomicInteger();

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::handle);
        server.start();

        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        client = new OpenCodeAgentClient(baseUrl, 5, "testpass");
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    @DisplayName("createSession, prompt and a finished assistant message yield the answer text")
    void createPromptAndReadFinishedMessage() {
        String sessionId = client.createSession();

        String baseline = client.latestAssistantMessageId(sessionId);
        assertThat(baseline).isNull();

        client.prompt(sessionId, "hello");
        messagesAvailable = true;

        Outcome outcome = client.await(sessionId, baseline);

        assertThat(outcome).isInstanceOf(Outcome.Answer.class);
        assertThat(((Outcome.Answer) outcome).text()).isEqualTo("found jobs");
        assertThat(promptBodies).hasSize(1);
        assertThat(promptBodies.get(0)).contains("\"text\":\"hello\"");
        assertThat(authorizationHeaders).isNotEmpty().allMatch(this::isExpectedAuthorization);
    }

    @Test
    @DisplayName("a pending form surfaces as a Question with its fields and options")
    void pendingFormSurfacesAsQuestion() {
        formPending = true;
        formJson = """
                {"id":"form_1","title":"Which role?","fields":[
                  {"key":"role","title":"Role","description":"Pick one","type":"string",
                   "options":[{"value":"dev","label":"Developer"}],"required":true,"custom":false},
                  {"key":"remote","title":"Remote only","type":"boolean","required":false,"custom":false}
                ]}
                """;

        Outcome outcome = client.await("ses_test", null);

        assertThat(outcome).isInstanceOf(Outcome.Question.class);
        Form form = ((Outcome.Question) outcome).form();
        assertThat(form.id()).isEqualTo("form_1");
        assertThat(form.title()).isEqualTo("Which role?");
        assertThat(form.fields()).hasSize(2);

        var role = form.fields().get(0);
        assertThat(role.key()).isEqualTo("role");
        assertThat(role.type()).isEqualTo("string");
        assertThat(role.description()).isEqualTo("Pick one");
        assertThat(role.required()).isTrue();
        assertThat(role.custom()).isFalse();
        assertThat(role.options()).containsExactly(new OpenCodeAgentClient.Option("dev", "Developer"));

        assertThat(form.fields().get(1).type()).isEqualTo("boolean");
        assertThat(form.fields().get(1).options()).isEmpty();
    }

    @Test
    @DisplayName("a form reply is posted and the following finished message is returned")
    void replyThenFinishedMessage() {
        client.prompt("ses_test", "find jobs");
        client.reply("ses_test", "form_1", Map.of("role", "dev", "remote", true));

        assertThat(formReplyBodies).hasSize(1);
        assertThat(formReplyBodies.get(0))
                .contains("\"answer\"")
                .contains("\"role\":\"dev\"")
                .contains("\"remote\":true");

        messagesAvailable = true;

        assertThat(client.await("ses_test", null)).isInstanceOf(Outcome.Answer.class);
    }

    @Test
    @DisplayName("a finished step without text is skipped until the text step arrives")
    void finishedStepWithoutTextIsSkipped() {
        toolMessageFirst = true;
        messagesAvailable = true;

        Outcome outcome = client.await("ses_test", null);

        assertThat(outcome).isInstanceOf(Outcome.Answer.class);
        assertThat(((Outcome.Answer) outcome).text()).isEqualTo("found jobs");
        assertThat(messageCalls.get()).isEqualTo(2);
    }

    @Test
    @DisplayName("a narrated tool-call step is not returned as the answer")
    void narratedToolCallStepIsSkipped() {
        narratedToolMessageFirst = true;
        messagesAvailable = true;

        Outcome outcome = client.await("ses_test", null);

        assertThat(outcome).isInstanceOf(Outcome.Answer.class);
        assertThat(((Outcome.Answer) outcome).text()).isEqualTo("found jobs");
        assertThat(messageCalls.get()).isEqualTo(2);
    }

    @Test
    @DisplayName("a provider error on a finished message surfaces as an Error outcome with the raw detail")
    void providerErrorSurfacesAsErrorOutcome() {
        messagesAvailable = true;
        errorMessageJson = """
                {"id":"msg_err","type":"assistant","finish":"error",
                 "content":[],"time":{"completed":1},
                 "error":{"type":"provider.quota","status":402,
                          "message":"Insufficient balance."}}
                """;

        Outcome outcome = client.await("ses_test", null);

        assertThat(outcome).isInstanceOf(Outcome.Error.class);
        assertThat(((Outcome.Error) outcome).detail())
                .contains("\"type\":\"provider.quota\"")
                .contains("\"status\":402")
                .contains("Insufficient balance.");
    }

    @Test
    @DisplayName("a form can be read by id")
    void formLookup() {
        formJson = """
                {"id":"form_1","title":"Which role?","fields":[
                  {"key":"role","title":"Role","type":"string","options":[],"required":false,"custom":true}
                ]}
                """;

        Form form = client.form("ses_test", "form_1");

        assertThat(form).isNotNull();
        assertThat(form.id()).isEqualTo("form_1");
        assertThat(form.fields()).hasSize(1);
        assertThat(form.fields().get(0).custom()).isTrue();
    }

    @Test
    @DisplayName("a 404 on prompt signals that the session must be recreated")
    void prompt404SignalsRecreate() {
        promptStatus = 404;

        assertThatThrownBy(() -> client.prompt("ses_test", "hello"))
                .isInstanceOf(OpenCodeAgentClient.SessionNotFoundException.class);

        createdSessionId = "ses_new";
        promptStatus = 200;

        String sessionId = client.createSession();
        String baseline = client.latestAssistantMessageId(sessionId);
        client.prompt(sessionId, "hello again");
        messagesAvailable = true;

        assertThat(sessionId).isEqualTo("ses_new");
        assertThat(client.await(sessionId, baseline)).isInstanceOf(Outcome.Answer.class);
        assertThat(promptBodies).hasSize(2);
    }

    @Test
    @DisplayName("a turn that outlives the budget it was given throws a timeout naming that budget")
    void turnOutlivingItsBudgetTimesOut() {
        assertThatThrownBy(() -> client.await("ses_test", null, 1))
                .isInstanceOf(OpenCodeAgentClient.TurnTimeoutException.class)
                .hasMessageContaining("within 1s");
    }

    @Test
    @DisplayName("interrupt posts to the interrupt route and reports the running turn was stopped")
    void interruptStopsTheRunningTurn() {
        assertThat(client.interrupt("ses_test")).isEqualTo(Interrupt.STOPPED);
        assertThat(interruptedSessions).containsExactly("/api/session/ses_test/interrupt");
    }

    @Test
    @DisplayName("interrupt says what it knows: a gone session was not running, a failed call is unknown")
    void interruptReportsWhatItKnows() {
        interruptStatus = 404;
        assertThat(client.interrupt("ses_test")).isEqualTo(Interrupt.NOT_RUNNING);

        interruptStatus = 500;
        assertThat(client.interrupt("ses_test")).isEqualTo(Interrupt.UNKNOWN);
    }

    @Test
    @DisplayName("awaitIdle reports idle, still busy and a failed wait differently")
    void awaitIdleFollowsTheSession() {
        assertThat(client.awaitIdle("ses_test", 1)).isTrue();

        waitBlocks = true;
        assertThat(client.awaitIdle("ses_test", 1)).isFalse();

        waitBlocks = false;
        waitStatus = 500;
        assertThat(client.awaitIdle("ses_test", 1)).isFalse();
    }

    private boolean isExpectedAuthorization(String header) {        String expected = "Basic " + Base64.getEncoder()
                .encodeToString("opencode:testpass".getBytes(StandardCharsets.UTF_8));
        return expected.equals(header);
    }

    private void handle(HttpExchange exchange) throws IOException {
        authorizationHeaders.add(exchange.getRequestHeaders().getFirst("Authorization"));
        String path = exchange.getRequestURI().getPath();
        String method = exchange.getRequestMethod();

        if ("POST".equals(method) && path.equals("/api/session")) {
            send(exchange, 200, "{\"data\":{\"id\":\"" + createdSessionId + "\"}}");
            return;
        }
        if ("POST".equals(method) && path.endsWith("/prompt")) {
            promptBodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            send(exchange, promptStatus, promptStatus == 404 ? "{}" : "{\"data\":{}}");
            return;
        }
        if ("GET".equals(method) && path.endsWith("/form")) {
            if (formPending) {
                send(exchange, 200, "{\"data\":[" + formJson + "]}");
            } else {
                send(exchange, 200, "{\"data\":[]}");
            }
            return;
        }
        if ("GET".equals(method) && path.matches(".*/form/[^/]+$")) {
            send(exchange, 200, "{\"data\":" + formJson + "}");
            return;
        }
        if ("DELETE".equals(method) && path.matches(".*/form/[^/]+$")) {
            cancelledForms.add(path);
            send(exchange, 204, "");
            return;
        }
        if ("POST".equals(method) && path.contains("/form/") && path.endsWith("/reply")) {
            formReplyBodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            formPending = false;
            send(exchange, 204, "");
            return;
        }
        if ("GET".equals(method) && path.endsWith("/message")) {
            if (messagesAvailable) {
                if (errorMessageJson != null) {
                    send(exchange, 200, "{\"data\":[" + errorMessageJson
                            + "],\"cursor\":{\"previous\":null,\"next\":null}}");
                    return;
                }
                int call = messageCalls.getAndIncrement();
                if (narratedToolMessageFirst && call == 0) {
                    send(exchange, 200, """
                            {"data":[{"id":"msg_narration","type":"assistant","finish":"tool-calls",
                            "content":[{"type":"text","text":"I'll narrow the results."},
                            {"type":"tool","tool":"webfetch"}],
                            "time":{"completed":1}}],
                            "cursor":{"previous":null,"next":null}}
                            """);
                    return;
                }
                if (toolMessageFirst && call == 0) {
                    send(exchange, 200, """
                            {"data":[{"id":"msg_tool","type":"assistant","finish":"tool-calls",
                            "content":[{"type":"tool","tool":"question"}],"time":{"completed":1}}],
                            "cursor":{"previous":null,"next":null}}
                            """);
                    return;
                }
                send(exchange, 200, """
                        {"data":[{"id":"msg_1","type":"assistant","finish":"stop",
                        "content":[{"type":"reasoning","text":"hidden"},{"type":"text","text":"found "},
                        {"type":"text","text":"jobs"}],"time":{"completed":1}}],
                        "cursor":{"previous":null,"next":null}}
                        """);
            } else {
                send(exchange, 200, "{\"data\":[],\"cursor\":{\"previous\":null,\"next\":null}}");
            }
            return;
        }
        if ("POST".equals(method) && path.endsWith("/interrupt")) {
            interruptedSessions.add(path);
            send(exchange, interruptStatus, interruptStatus == 404 ? "{}" : interruptBody);
            return;
        }
        if ("POST".equals(method) && path.endsWith("/wait")) {
            if (waitBlocks) {
                sleep(2500);
            }
            send(exchange, waitStatus, waitStatus == 204 ? "" : "{}");
            return;
        }
        send(exchange, 404, "{}");
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void send(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        if (status == 204) {
            exchange.sendResponseHeaders(status, -1);
        } else {
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        }
        exchange.close();
    }
}
