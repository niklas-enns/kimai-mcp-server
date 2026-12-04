package de.openvalue.kimai.mcp.acceptance;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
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
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;

/**
 * Spec 004 test helper: shared Given/When steps for the acceptance tests of
 * {@code get_day_timesheets}. Only uses the interface defined in the spec (Clock bean,
 * configuration, WireMock stubs, MCP tool call).
 */
abstract class Spec004AcceptanceSupport {

    static final String TOOL = "get_day_timesheets";
    static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    static final double DELTA = 1e-9;
    private static final long TIMEOUT_MILLIS = 10_000;

    /** Project and activity objects as named in the spec's acceptance criteria. */
    static final String P12 = "{\"id\":12,\"name\":\"Website Relaunch\",\"customer\":{\"id\":1,\"name\":\"ACME\"}}";
    static final String P20 = "{\"id\":20,\"name\":\"Accounting\",\"customer\":{\"id\":2,\"name\":\"Internal\"}}";
    static final String A7 = "{\"id\":7,\"name\":\"Development\"}";
    static final String A8 = "{\"id\":8,\"name\":\"Meetings\"}";

    @Spec004WireMockResource.Kimai
    WireMockServer kimai;

    @TestHTTPResource
    URI testUri;

    /** Result of a tool call: the isError flag and the text content. */
    record ToolResult(boolean isError, String text) {
        JsonObject json() {
            assertFalse(isError, "Expected a successful tool result but got an error: " + text);
            return new JsonObject(text);
        }
    }

    @BeforeEach
    void defaultGiven() {
        kimai.resetAll();
        // Default: now is Wednesday 2026-11-18 10:00 in Europe/Berlin.
        now(LocalDateTime.of(2026, 11, 18, 10, 0));
        // Default: Kimai returns a single empty page.
        kimaiReturns();
    }

    void now(LocalDateTime localNow) {
        Clock clock = Clock.fixed(localNow.atZone(BERLIN).toInstant(), BERLIN);
        QuarkusMock.installMockForType(clock, Clock.class);
    }

    /** Kimai returns the given timesheets as a single page. */
    void kimaiReturns(String... timesheets) {
        kimai.resetAll();
        kimai.stubFor(get(urlPathEqualTo("/api/timesheets")).willReturn(page(1, timesheets)));
    }

    /** Kimai returns the given timesheets for the given page number (does not reset other stubs). */
    void kimaiReturnsPage(int page, int totalPages, String... timesheets) {
        kimai.stubFor(get(urlPathEqualTo("/api/timesheets"))
                .withQueryParam("page", equalTo(String.valueOf(page)))
                .willReturn(page(totalPages, timesheets)));
    }

    void kimaiResponds(int status) {
        kimai.resetAll();
        kimai.stubFor(get(urlPathEqualTo("/api/timesheets")).willReturn(aResponse()
                .withStatus(status)
                .withHeader("Content-Type", "application/json")
                .withBody("{\"code\":" + status + ",\"message\":\"error\"}")));
    }

    private static ResponseDefinitionBuilder page(int totalPages, String... timesheets) {
        return aResponse()
                .withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withHeader("X-Total-Pages", String.valueOf(totalPages))
                .withBody("[" + String.join(",", timesheets) + "]");
    }

    /** A Kimai timesheet with the spec's defaults: project P12, activity A7, description null. */
    static String timesheet(int id, String begin, String end) {
        return timesheet(id, begin, end, P12, A7, null);
    }

    /** A running Kimai timesheet (end is null) with the spec's defaults. */
    static String runningTimesheet(int id, String begin) {
        return timesheet(id, begin, null, P12, A7, null);
    }

    static String timesheet(int id, String begin, String end, String project, String activity, String description) {
        return "{\"id\":" + id
                + ",\"begin\":\"" + begin + "\""
                + ",\"end\":" + (end == null ? "null" : "\"" + end + "\"")
                + ",\"description\":" + (description == null ? "null" : "\"" + description + "\"")
                + ",\"project\":" + project
                + ",\"activity\":" + activity
                + "}";
    }

    ToolResult callTool(Map<String, Object> args) {
        McpAssured.baseUri = testUri;
        McpStreamableTestClient client = McpAssured.newConnectedStreamableClient();
        AtomicReference<ToolResult> result = new AtomicReference<>();
        try {
            client.when()
                    .toolsCall(TOOL, args, response -> {
                        StringBuilder text = new StringBuilder();
                        response.content().forEach(c -> text.append(c.asText().text()));
                        result.set(new ToolResult(response.isError(), text.toString()));
                    })
                    .thenAssertResults();
        } finally {
            client.disconnect();
        }
        assertNotNull(result.get(), "Tool did not return a result");
        return result.get();
    }

    ToolResult callTool() {
        return callTool(Map.of());
    }

    ToolResult callToolForDate(String date) {
        return callTool(Map.of("date", date));
    }

    /** Sends {@code tools/list} and returns the JSON-RPC result object. */
    JsonObject listTools() {
        McpAssured.baseUri = testUri;
        McpStreamableTestClient client = McpAssured.newConnectedStreamableClient();
        try {
            JsonObject request = client.newRequest("tools/list").put("params", new JsonObject());
            client.sendAndForget(request);
            Object requestId = request.getValue("id");
            long deadline = System.currentTimeMillis() + TIMEOUT_MILLIS;
            while (System.currentTimeMillis() < deadline) {
                for (JsonObject response : client.snapshot().responses()) {
                    if (Objects.equals(String.valueOf(requestId), String.valueOf(response.getValue("id")))) {
                        JsonObject result = response.getJsonObject("result");
                        if (result == null) {
                            fail("Expected a tools/list result but got: " + response);
                        }
                        return result;
                    }
                }
                try {
                    Thread.sleep(50);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    fail("Interrupted while waiting for the tools/list response");
                }
            }
            fail("No response to tools/list within " + TIMEOUT_MILLIS + " ms");
            return null;
        } finally {
            client.disconnect();
        }
    }

    static List<Long> entryIds(JsonObject result) {
        JsonArray entries = result.getJsonArray("entries");
        assertNotNull(entries, "entries must be present in " + result);
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < entries.size(); i++) {
            ids.add(entries.getJsonObject(i).getLong("id"));
        }
        return ids;
    }

    static JsonObject requireEntry(JsonObject result, long id) {
        JsonArray entries = result.getJsonArray("entries");
        assertNotNull(entries, "entries must be present in " + result);
        for (int i = 0; i < entries.size(); i++) {
            JsonObject entry = entries.getJsonObject(i);
            if (Long.valueOf(id).equals(entry.getLong("id"))) {
                return entry;
            }
        }
        fail("Expected an entry with id " + id + " in " + entries);
        return null;
    }

    void assertNoKimaiRequest() {
        assertTrue(kimai.getAllServeEvents().isEmpty(),
                "Kimai must not receive a request, but got: " + kimai.getAllServeEvents());
    }
}
