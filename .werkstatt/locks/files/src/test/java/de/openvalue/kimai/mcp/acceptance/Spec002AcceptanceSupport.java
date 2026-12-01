package de.openvalue.kimai.mcp.acceptance;

import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.MappingBuilder;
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
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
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

    static final String DEFAULT_PROJECTS = "[{\"id\":12,\"name\":\"Website Relaunch\",\"parentTitle\":\"ACME\"},"
            + "{\"id\":20,\"name\":\"Accounting\",\"parentTitle\":\"Internal\"}]";
    static final String DEFAULT_ACTIVITIES = "[{\"id\":7,\"name\":\"Development\"},{\"id\":8,\"name\":\"Meetings\"}]";

    /** "Now" of the defaults as sent in the recent query's {@code end} parameter. */
    static final String DEFAULT_NOW = "2026-11-18T10:00:00";

    /** "History 12/7": two recent timesheets with the default description on project 12, activity 7. */
    static final String[] HISTORY_12_7 = {
        "{\"id\":2,\"project\":12,\"activity\":7,\"description\":\"Fix login bug\","
                + "\"begin\":\"2026-11-12T09:00:00+0100\",\"end\":\"2026-11-12T10:00:00+0100\"}",
        "{\"id\":1,\"project\":12,\"activity\":7,\"description\":\"Fix login bug\","
                + "\"begin\":\"2026-11-10T09:00:00+0100\",\"end\":\"2026-11-10T10:00:00+0100\"}"
    };

    /** The projects of AC-9 (also used by AC-88). */
    static final String PROJECTS_OF_AC_9 = "[{\"id\":12,\"name\":\"Website Relaunch\",\"parentTitle\":\"ACME\"},"
            + "{\"id\":20,\"name\":\"Accounting\",\"parentTitle\":\"Internal\"},"
            + "{\"id\":30,\"name\":\"Zoo App\",\"parentTitle\":\"Beta\"},"
            + "{\"id\":40,\"name\":\"Backoffice\",\"parentTitle\":\"Internal\"}]";

    /** The result text of AC-64 (also used by AC-86 and AC-87). */
    static final String RESULT_OF_AC_64 = "Created timesheet 4711 on 2026-11-03 09:00-12:30 (3.5 h), "
            + "project \"Website Relaunch (ACME)\" (inferred from earlier entries), "
            + "activity \"Development\" (inferred from earlier entries).";

    /** The POST body of the default call when the user accepts (AC-3). */
    static final String DEFAULT_BODY = "{\"begin\":\"2026-11-03T09:00:00\",\"end\":\"2026-11-03T12:30:00\","
            + "\"project\":12,\"activity\":7,\"description\":\"Fix login bug\"}";

    /** Project prompt message of the default call (AC-1). */
    static final String PROJECT_MESSAGE = "Which project should this entry be booked on?\nDate: 2026-11-03\n"
            + "Time: 09:00-12:30 (3.5 h)\nDescription: Fix login bug";

    /** Activity prompt message of the default call for project 12 (AC-2). */
    static final String ACTIVITY_MESSAGE = "Create this Kimai timesheet entry?\nDate: 2026-11-03\n"
            + "Time: 09:00-12:30 (3.5 h)\nProject: Website Relaunch (ACME)\nDescription: Fix login bug\n"
            + "Pick the activity and accept to create it.";

    static final String DECLINED = "Not created: the user declined the entry.";
    static final String CANCELLED = "Not created: the confirmation was cancelled.";
    static final String NO_ELICITATION = "The MCP client does not support elicitation, so the entry cannot be "
            + "confirmed. Nothing was created.";

    @Spec002WireMockResource.Kimai
    WireMockServer kimai;

    @Spec002WireMockResource.HolidayApi
    WireMockServer holidayApi;

    @TestHTTPResource
    URI testUri;

    /** Elicitation requests ({@code elicitation/create}) the client received during the test. */
    final List<JsonObject> elicitations = new ArrayList<>();

    private McpStreamableTestClient client;

    /** Result of a tool call: the isError flag and the text content. */
    record ToolResult(boolean isError, String text) {
    }

    /** The client's answer to one elicitation request. */
    record Answer(String action, JsonObject content) {
        JsonObject toResult() {
            JsonObject result = new JsonObject().put("action", action);
            if (content != null) {
                result.put("content", content);
            }
            return result;
        }
    }

    static Answer accept(String property, String value) {
        return new Answer("accept", new JsonObject().put(property, value));
    }

    static Answer decline() {
        return new Answer("decline", null);
    }

    static Answer cancel() {
        return new Answer("cancel", null);
    }

    /** "The user accepts": project prompt with {"project":"12"}, activity prompt with {"activity":"7"}. */
    static Answer[] userAccepts() {
        return new Answer[] {accept("project", "12"), accept("activity", "7")};
    }

    @BeforeEach
    void defaultGiven() {
        kimai.resetAll();
        holidayApi.resetAll();
        elicitations.clear();
        // Default: now is Wednesday 2026-11-18 10:00 in Europe/Berlin.
        now(LocalDateTime.of(2026, 11, 18, 10, 0));
        // Default: two visible projects, the same two visible activities for each of them.
        kimaiReturnsProjects(DEFAULT_PROJECTS);
        kimaiReturnsActivities(12, DEFAULT_ACTIVITIES);
        kimaiReturnsActivities(20, DEFAULT_ACTIVITIES);
        // Default: no timesheets (overlap and recent query), a single page.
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

    void kimaiReturnsProjects(String jsonArray) {
        kimai.stubFor(get(urlPathEqualTo("/api/projects")).willReturn(json(200, jsonArray)));
    }

    /** Kimai returns the given activities for the query of the given project. */
    void kimaiReturnsActivities(long projectId, String jsonArray) {
        kimai.stubFor(get(urlPathEqualTo("/api/activities"))
                .withQueryParam("project", equalTo(String.valueOf(projectId)))
                .willReturn(json(200, jsonArray)));
    }

    /** Kimai returns the given timesheets as a single page for every timesheet query. */
    void kimaiReturnsTimesheets(String... timesheets) {
        kimai.stubFor(get(urlPathEqualTo("/api/timesheets")).willReturn(page(1, timesheets)));
    }

    /** Kimai returns the given timesheets as a single page for the query with the given begin and end. */
    void kimaiReturnsTimesheetsFor(String begin, String end, String... timesheets) {
        kimai.stubFor(timesheetQuery(begin, end).willReturn(page(1, timesheets)));
    }

    /** Kimai returns the given timesheets as the given page of the query with the given begin and end. */
    void kimaiReturnsTimesheetsPageFor(String begin, String end, int page, int totalPages, String... timesheets) {
        kimai.stubFor(timesheetQuery(begin, end)
                .withQueryParam("page", equalTo(String.valueOf(page)))
                .willReturn(page(totalPages, timesheets)));
    }

    /** Kimai returns the given timesheets for the overlap query of the default call (2026-11-03). */
    void kimaiReturnsForOverlapQuery(String... timesheets) {
        kimaiReturnsTimesheetsFor("2026-11-02T00:00:00", "2026-11-04T00:00:00", timesheets);
    }

    /** Kimai returns the given timesheets, in this order, for the recent query of the defaults. */
    void kimaiReturnsForRecentQuery(String... timesheets) {
        kimaiReturnsForRecentQueryAt(DEFAULT_NOW, timesheets);
    }

    /**
     * Kimai returns the given timesheets, in this order, for the recent query sent at the given
     * "now" ({@code yyyy-MM-ddTHH:mm:ss}): {@code end=now}, {@code state=2}, {@code orderBy=begin},
     * {@code order=DESC}, {@code size=10}, {@code page=1}, no {@code begin}.
     */
    void kimaiReturnsForRecentQueryAt(String now, String... timesheets) {
        kimai.stubFor(get(urlPathEqualTo("/api/timesheets"))
                .withQueryParam("begin", absent())
                .withQueryParam("end", equalTo(now))
                .withQueryParam("state", equalTo("2"))
                .withQueryParam("orderBy", equalTo("begin"))
                .withQueryParam("order", equalTo("DESC"))
                .withQueryParam("size", equalTo("10"))
                .withQueryParam("page", equalTo("1"))
                .willReturn(page(1, timesheets)));
    }

    /** "History 12/7" for the recent query of the defaults. */
    void history12_7() {
        kimaiReturnsForRecentQuery(HISTORY_12_7);
    }

    void kimaiPostResponds(int status, String body) {
        kimai.stubFor(post(urlPathEqualTo("/api/timesheets")).willReturn(aResponse()
                .withStatus(status)
                .withHeader("Content-Type", "application/json")
                .withBody(body)));
    }

    private static MappingBuilder timesheetQuery(String begin, String end) {
        return get(urlPathEqualTo("/api/timesheets"))
                .withQueryParam("begin", equalTo(begin))
                .withQueryParam("end", equalTo(end));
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

    // ---------------------------------------------------------------- Kimai request checks

    /** All requests Kimai received that do not use the method GET. */
    List<ServeEvent> nonGetRequests() {
        return kimai.getAllServeEvents().stream()
                .filter(e -> !"GET".equals(e.getRequest().getMethod().getName()))
                .toList();
    }

    /** All POST requests to /api/timesheets Kimai received. */
    List<ServeEvent> timesheetPosts() {
        return kimai.getAllServeEvents().stream()
                .filter(e -> "POST".equals(e.getRequest().getMethod().getName()))
                .filter(e -> "/api/timesheets".equals(URI.create(e.getRequest().getUrl()).getPath()))
                .toList();
    }

    /** The query parameters (decoded, name to list of values) of every GET /api/timesheets Kimai received. */
    List<Map<String, List<String>>> timesheetGetQueries() {
        return kimai.getAllServeEvents().stream()
                .filter(e -> "GET".equals(e.getRequest().getMethod().getName()))
                .map(e -> URI.create(e.getRequest().getUrl()))
                .filter(u -> "/api/timesheets".equals(u.getPath()))
                .map(u -> queryParams(u.getRawQuery()))
                .toList();
    }

    private static Map<String, List<String>> queryParams(String rawQuery) {
        Map<String, List<String>> params = new LinkedHashMap<>();
        if (rawQuery == null || rawQuery.isEmpty()) {
            return params;
        }
        for (String pair : rawQuery.split("&")) {
            int eq = pair.indexOf('=');
            String name = URLDecoder.decode(eq < 0 ? pair : pair.substring(0, eq), StandardCharsets.UTF_8);
            String value = eq < 0 ? "" : URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
            params.computeIfAbsent(name, k -> new ArrayList<>()).add(value);
        }
        return params;
    }

    /** The body of the single POST /api/timesheets. */
    JsonObject singlePostBody() {
        List<ServeEvent> posts = timesheetPosts();
        assertEquals(1, posts.size(), "Expected exactly one POST /api/timesheets, but got: " + posts);
        return new JsonObject(posts.get(0).getRequest().getBodyAsString());
    }

    /** Kimai received exactly one POST /api/timesheets, and its body is the body of AC-3. */
    void assertSinglePostWithDefaultBody() {
        assertEquals(new JsonObject(DEFAULT_BODY), singlePostBody(), "POST body");
    }

    void assertNoKimaiRequest() {
        assertTrue(kimai.getAllServeEvents().isEmpty(),
                "Kimai must not receive a request, but got: " + kimai.getAllServeEvents());
    }

    void assertNoNonGetRequest() {
        assertTrue(nonGetRequests().isEmpty(),
                "Kimai must not receive a non-GET request, but got: " + nonGetRequests());
    }

    void assertNoElicitation() {
        assertTrue(elicitations.isEmpty(), "No elicitation request expected, but got: " + elicitations);
    }

    static void assertError(ToolResult result, String expectedText) {
        assertTrue(result.isError(), "Expected isError: true but got: " + result);
        assertEquals(expectedText, result.text());
    }

    static void assertSuccess(ToolResult result, String expectedText) {
        assertEquals(false, result.isError(), "Expected isError: false but got: " + result);
        assertEquals(expectedText, result.text());
    }

    // ---------------------------------------------------------------- tool arguments

    /** The default call: 2026-11-03 09:00-12:30, "Fix login bug", no project or activity hint. */
    static Map<String, Object> defaultArgs() {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("date", "2026-11-03");
        args.put("begin", "09:00");
        args.put("end", "12:30");
        args.put("description", "Fix login bug");
        return args;
    }

    /** The default call with the given argument replaced or added. */
    static Map<String, Object> defaultArgsWith(String key, Object value) {
        Map<String, Object> args = defaultArgs();
        args.put(key, value);
        return args;
    }

    /** The default call with the given project and activity hints. */
    static Map<String, Object> defaultArgsWithHints(String project, String activity) {
        Map<String, Object> args = defaultArgs();
        args.put("project", project);
        args.put("activity", activity);
        return args;
    }

    // ---------------------------------------------------------------- elicitation requests

    /** The params of the n-th (0-based) elicitation request of the test. */
    JsonObject elicitation(int index) {
        if (elicitations.size() <= index) {
            fail("Expected at least " + (index + 1) + " elicitation request(s) but got " + elicitations.size()
                    + ": " + elicitations);
        }
        return elicitations.get(index).getJsonObject("params");
    }

    String message(int index) {
        return elicitation(index).getString("message");
    }

    List<String> messageLines(int index) {
        String message = message(index);
        return message == null ? List.of() : Arrays.asList(message.split("\n", -1));
    }

    /** The {@code oneOf} entries of the given property in the n-th elicitation's requested schema. */
    JsonArray oneOf(int index, String property) {
        return requiredOneOf(elicitation(index).getJsonObject("requestedSchema"), property);
    }

    /** The {@code oneOf} entries of the given required property of a requested schema. */
    static JsonArray requiredOneOf(JsonObject schema, String property) {
        assertTrue(schema != null, "Elicitation request has no requestedSchema");
        JsonObject properties = schema.getJsonObject("properties");
        assertTrue(properties != null && properties.containsKey(property),
                "Requested schema has no property '" + property + "': " + schema);
        JsonArray required = schema.getJsonArray("required", new JsonArray());
        assertTrue(required.contains(property), "Property '" + property + "' must be required: " + schema);
        JsonArray oneOf = properties.getJsonObject(property).getJsonArray("oneOf");
        assertTrue(oneOf != null, "Property '" + property + "' has no oneOf: " + schema);
        return oneOf;
    }

    List<String> oneOfConsts(int index, String property) {
        JsonArray oneOf = oneOf(index, property);
        List<String> consts = new ArrayList<>();
        for (int i = 0; i < oneOf.size(); i++) {
            consts.add(String.valueOf(oneOf.getJsonObject(i).getValue("const")));
        }
        return consts;
    }

    static JsonObject option(String constValue, String title) {
        return new JsonObject().put("const", constValue).put("title", title);
    }

    /** The project {@code oneOf} entries of AC-1. */
    static JsonArray defaultProjectOptions() {
        return new JsonArray()
                .add(option("20", "Accounting (Internal)"))
                .add(option("12", "Website Relaunch (ACME)"));
    }

    /** The activity {@code oneOf} entries of AC-2. */
    static JsonArray defaultActivityOptions() {
        return new JsonArray()
                .add(option("7", "Development"))
                .add(option("8", "Meetings"));
    }

    // ---------------------------------------------------------------- MCP calls

    /**
     * Calls {@code create_timesheet_entry} with a client that declares the elicitation
     * capability. The n-th elicitation request is answered with the n-th answer; requests
     * beyond the given answers are answered with {@code cancel}.
     */
    ToolResult call(Map<String, Object> arguments, Answer... answers) {
        return callTool(TOOL, arguments, true, answers);
    }

    /** Calls {@code create_timesheet_entry} with a client that does not declare elicitation. */
    ToolResult callWithoutElicitation(Map<String, Object> arguments) {
        return callTool(TOOL, arguments, false);
    }

    ToolResult callTool(String tool, Map<String, Object> arguments, boolean elicitationCapability,
            Answer... answers) {
        McpStreamableTestClient c = connect(elicitationCapability);
        JsonObject request = c.newRequest("tools/call")
                .put("params", new JsonObject()
                        .put("name", tool)
                        .put("arguments", new JsonObject(new LinkedHashMap<>(arguments))));
        c.sendAndForget(request);
        JsonObject response = awaitResponse(c, request, answers);
        JsonObject result = response.getJsonObject("result");
        if (result == null) {
            fail("Expected a tool result but got: " + response);
        }
        return toolResult(result);
    }

    /** Extracts isError and the text content of a {@code tools/call} result. */
    static ToolResult toolResult(JsonObject result) {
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
        JsonObject response = awaitResponse(c, request);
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
    private JsonObject awaitResponse(McpStreamableTestClient c, JsonObject request, Answer... answers) {
        Object requestId = request.getValue("id");
        Set<String> answered = new HashSet<>();
        long deadline = System.currentTimeMillis() + TIMEOUT_MILLIS;
        while (System.currentTimeMillis() < deadline) {
            McpAssured.Snapshot snapshot = c.snapshot();
            for (JsonObject serverRequest : snapshot.requests()) {
                Object id = serverRequest.getValue("id");
                if ("elicitation/create".equals(serverRequest.getString("method"))
                        && answered.add(String.valueOf(id))) {
                    int index = elicitations.size();
                    elicitations.add(serverRequest);
                    Answer answer = index < answers.length ? answers[index] : cancel();
                    c.sendAndForget(new JsonObject()
                            .put("jsonrpc", "2.0")
                            .put("id", id)
                            .put("result", answer.toResult()));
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
}
