package de.openvalue.kimai.mcp.acceptance;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.junit.jupiter.api.Assertions.fail;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;
import io.quarkiverse.mcp.server.ClientCapability;
import io.quarkiverse.mcp.server.test.McpAssured;
import io.quarkiverse.mcp.server.test.McpAssured.McpStreamableTestClient;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusMock;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import java.net.URI;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

/**
 * Spec 002 test helper: shared Given/When steps for the acceptance tests of
 * {@code create_timesheet_entry}. Only uses the interface defined in the spec (Clock bean,
 * configuration, WireMock stubs, MCP tool call, MCP elicitation).
 */
abstract class Spec002AcceptanceSupport {

    static final String TOOL = "create_timesheet_entry";
    static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    static final long TIMEOUT_MILLIS = 20_000;

    static final String ACCEPT = "accept";
    static final String DECLINE = "decline";
    static final String CANCEL = "cancel";

    @Spec002WireMockResource.Kimai
    WireMockServer kimai;

    @Spec002WireMockResource.HolidayApi
    WireMockServer holidayApi;

    @TestHTTPResource
    URI testUri;

    /** Elicitation requests the client received during the last call. */
    final List<JsonObject> elicitations = new ArrayList<>();

    private McpStreamableTestClient client;

    /** Result of a tool call: the isError flag and the text content. */
    record ToolResult(boolean isError, String text) {
    }

    @BeforeEach
    void defaultGiven() {
        kimai.resetAll();
        holidayApi.resetAll();
        elicitations.clear();
        // Default: now is Wednesday 2026-11-18 10:00 in Europe/Berlin.
        now(LocalDateTime.of(2026, 11, 18, 10, 0));
        // Default: project 12 and activity 7 exist.
        kimaiGet("/api/projects/12", 200, "{\"id\":12,\"name\":\"Website Relaunch\"}");
        kimaiGet("/api/activities/7", 200, "{\"id\":7,\"name\":\"Development\"}");
        // Default: no timesheets, a single page.
        kimaiReturnsTimesheets();
        // Default: the POST is answered with 200 and the new id 4711.
        kimaiPostResponds(200, "{\"id\":4711,\"begin\":\"2026-11-03T09:00:00+0100\","
                + "\"end\":\"2026-11-03T12:30:00+0100\",\"project\":12,\"activity\":7}");
        // Holiday API (only used by spec 001's read-only tool): no public holidays.
        holidayApi.stubFor(get(anyUrl()).willReturn(json(200, "{\"status\":\"success\",\"feiertage\":[]}")));
    }

    @AfterEach
    void disconnectClient() {
        if (client != null) {
            client.disconnect();
            client = null;
        }
    }

    void now(LocalDateTime localNow) {
        Clock clock = Clock.fixed(localNow.atZone(BERLIN).toInstant(), BERLIN);
        QuarkusMock.installMockForType(clock, Clock.class);
    }

    // ---------------------------------------------------------------- Kimai stubs

    void kimaiGet(String path, int status, String body) {
        kimai.stubFor(get(urlPathEqualTo(path)).willReturn(json(status, body)));
    }

    /** Kimai returns the given timesheets as a single page. */
    void kimaiReturnsTimesheets(String... timesheets) {
        kimai.stubFor(get(urlPathEqualTo("/api/timesheets")).willReturn(page(1, timesheets)));
    }

    /** Kimai returns the given timesheets for the given page number. */
    void kimaiReturnsTimesheetsPage(int page, int totalPages, String... timesheets) {
        kimai.stubFor(get(urlPathEqualTo("/api/timesheets"))
                .withQueryParam("page", equalTo(String.valueOf(page)))
                .willReturn(page(totalPages, timesheets)));
    }

    void kimaiPostResponds(int status, String body) {
        kimai.stubFor(post(urlPathEqualTo("/api/timesheets")).willReturn(json(status, body)));
    }

    static ResponseDefinitionBuilder json(int status, String body) {
        return aResponse()
                .withStatus(status)
                .withHeader("Content-Type", "application/json")
                .withBody(body);
    }

    private static ResponseDefinitionBuilder page(int totalPages, String... timesheets) {
        return json(200, "[" + String.join(",", timesheets) + "]")
                .withHeader("X-Total-Pages", String.valueOf(totalPages));
    }

    /** All requests Kimai received that do not use the method GET. */
    List<ServeEvent> nonGetRequests() {
        return kimai.getAllServeEvents().stream()
                .filter(e -> !"GET".equals(e.getRequest().getMethod().getName()))
                .toList();
    }

    // ---------------------------------------------------------------- tool arguments

    /** The default call: 2026-11-03 09:00-12:30, project 12, activity 7, "Fix login bug". */
    static Map<String, Object> defaultArgs() {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("date", "2026-11-03");
        args.put("begin", "09:00");
        args.put("end", "12:30");
        args.put("projectId", 12);
        args.put("activityId", 7);
        args.put("description", "Fix login bug");
        return args;
    }

    /** The default call with the given argument replaced. */
    static Map<String, Object> defaultArgsWith(String key, Object value) {
        Map<String, Object> args = defaultArgs();
        args.put(key, value);
        return args;
    }

    // ---------------------------------------------------------------- MCP calls

    /**
     * Calls the tool with a client that declares the elicitation capability. Every
     * elicitation request the server sends is recorded in {@link #elicitations} and
     * answered with {@code action}.
     */
    ToolResult call(Map<String, Object> arguments, String action) {
        return call(arguments, action, true);
    }

    ToolResult call(Map<String, Object> arguments, String action, boolean elicitationCapability) {
        return callTool(TOOL, arguments, action, elicitationCapability);
    }

    ToolResult callTool(String tool, Map<String, Object> arguments, String action, boolean elicitationCapability) {
        McpStreamableTestClient c = connect(elicitationCapability);
        JsonObject request = c.newRequest("tools/call")
                .put("params", new JsonObject()
                        .put("name", tool)
                        .put("arguments", new JsonObject(new LinkedHashMap<>(arguments))));
        c.sendAndForget(request);
        JsonObject response = awaitResponse(c, request, action);
        JsonObject result = response.getJsonObject("result");
        if (result == null) {
            fail("Expected a tool result but got: " + response);
        }
        StringBuilder text = new StringBuilder();
        JsonArray content = result.getJsonArray("content", new JsonArray());
        for (int i = 0; i < content.size(); i++) {
            JsonObject item = content.getJsonObject(i);
            if ("text".equals(item.getString("type"))) {
                text.append(item.getString("text"));
            }
        }
        return new ToolResult(result.getBoolean("isError", false), text.toString());
    }

    /** Lists the tools and returns the raw {@code tools/list} result. */
    JsonObject listTools() {
        McpStreamableTestClient c = connect(true);
        JsonObject request = c.newRequest("tools/list").put("params", new JsonObject());
        c.sendAndForget(request);
        JsonObject response = awaitResponse(c, request, CANCEL);
        JsonObject result = response.getJsonObject("result");
        if (result == null) {
            fail("Expected a tools/list result but got: " + response);
        }
        return result;
    }

    private McpStreamableTestClient connect(boolean elicitationCapability) {
        McpAssured.baseUri = testUri;
        McpAssured.McpStreamableTestClient.Builder builder = McpAssured.newStreamableClient();
        if (elicitationCapability) {
            builder.setClientCapabilities(new ClientCapability(ClientCapability.ELICITATION, Map.of()));
        }
        client = builder.build().connect();
        return client;
    }

    /** Waits for the response to {@code request}, answering elicitation requests on the way. */
    private JsonObject awaitResponse(McpStreamableTestClient c, JsonObject request, String action) {
        Object requestId = request.getValue("id");
        Set<Object> answered = new HashSet<>();
        long deadline = System.currentTimeMillis() + TIMEOUT_MILLIS;
        while (System.currentTimeMillis() < deadline) {
            McpAssured.Snapshot snapshot = c.snapshot();
            for (JsonObject serverRequest : snapshot.requests()) {
                Object id = serverRequest.getValue("id");
                if ("elicitation/create".equals(serverRequest.getString("method")) && answered.add(id)) {
                    elicitations.add(serverRequest);
                    JsonObject answer = new JsonObject().put("action", action);
                    if (ACCEPT.equals(action)) {
                        answer.put("content", new JsonObject());
                    }
                    c.sendAndForget(new JsonObject()
                            .put("jsonrpc", "2.0")
                            .put("id", id)
                            .put("result", answer));
                }
            }
            for (JsonObject response : snapshot.responses()) {
                if (Objects.equals(String.valueOf(requestId), String.valueOf(response.getValue("id")))) {
                    return response;
                }
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                fail("Interrupted while waiting for the response");
            }
        }
        fail("No response to " + request.getString("method") + " within " + TIMEOUT_MILLIS + " ms; "
                + "elicitation requests received: " + elicitations);
        return null;
    }

    /** The message of the single elicitation request of the last call. */
    String elicitationMessage() {
        if (elicitations.size() != 1) {
            fail("Expected exactly one elicitation request but got " + elicitations.size() + ": " + elicitations);
        }
        return elicitations.get(0).getJsonObject("params").getString("message");
    }
}
