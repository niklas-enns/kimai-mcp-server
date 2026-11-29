package de.openvalue.kimai.mcp.acceptance;

import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import io.quarkiverse.mcp.server.test.McpAssured;
import io.quarkiverse.mcp.server.test.McpAssured.McpStreamableTestClient;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Acceptance tests for spec 002, rules 14b–14f: prompts over Multi Round-Trip Requests with
 * the stateless protocol version {@code 2026-07-28}. Same defaults as
 * {@link Spec002CreateTimesheetEntryTest}; the client sends its capabilities in each
 * request's {@code _meta} and retries the call with {@code inputResponses} and the echoed
 * {@code requestState}.
 */
@QuarkusTest
@WithTestResource(Spec002WireMockResource.class)
class Spec002StatelessElicitationTest extends Spec002AcceptanceSupport {

    private static final String STATELESS = "2026-07-28";
    private static final String DEFAULT_BODY = "{\"begin\":\"2026-11-03T09:00:00\",\"end\":\"2026-11-03T12:30:00\","
            + "\"project\":12,\"activity\":7,\"description\":\"Fix login bug\"}";
    private static final String PROJECT_MESSAGE = "Which project should this entry be booked on?\nDate: 2026-11-03\n"
            + "Time: 09:00-12:30 (3.5 h)\nDescription: Fix login bug";
    private static final String ACTIVITY_MESSAGE = "Create this Kimai timesheet entry?\nDate: 2026-11-03\n"
            + "Time: 09:00-12:30 (3.5 h)\nProject: Website Relaunch (ACME)\nDescription: Fix login bug\n"
            + "Pick the activity and accept to create it.";
    private static final String DECLINED = "Not created: the user declined the entry.";
    private static final String CANCELLED = "Not created: the confirmation was cancelled.";

    private McpStreamableTestClient statelessClient;

    @AfterEach
    void disconnectStatelessClient() {
        if (statelessClient != null) {
            statelessClient.disconnect();
            statelessClient = null;
        }
    }

    @Test
    @DisplayName("AC-48: Stateless – first round asks for the project")
    void ac48_firstRoundAsksForTheProject() {
        JsonObject result = round(defaultArgs(), null, null);

        assertEquals("input_required", result.getString("resultType"), "Result: " + result);
        assertFalse(result.getString("requestState", "").isEmpty(), "requestState must be set: " + result);
        JsonObject inputRequests = result.getJsonObject("inputRequests");
        assertEquals(1, inputRequests.size(), "Exactly one input request expected: " + inputRequests);
        JsonObject request = inputRequests.getJsonObject("project");
        assertNotNull(request, "Input request under key 'project' expected: " + inputRequests);
        assertEquals("elicitation/create", request.getString("method"));
        assertEquals(PROJECT_MESSAGE, request.getJsonObject("params").getString("message"));
        assertEquals(new JsonArray().add(option("12", "Website Relaunch (ACME)")), oneOfOf(request, "project"));
        assertNoElicitation();
        assertNoNonGetRequest();
    }

    @Test
    @DisplayName("AC-49: Stateless – project answer leads to the activity prompt")
    void ac49_projectAnswerLeadsToTheActivityPrompt() {
        JsonObject first = round(defaultArgs(), null, null);
        JsonObject second = round(defaultArgs(), first.getString("requestState"), answer("project", accept("project", "12")));

        assertEquals("input_required", second.getString("resultType"), "Result: " + second);
        JsonObject inputRequests = second.getJsonObject("inputRequests");
        assertEquals(1, inputRequests.size(), "Exactly one input request expected: " + inputRequests);
        JsonObject request = inputRequests.getJsonObject("activity");
        assertNotNull(request, "Input request under key 'activity' expected: " + inputRequests);
        assertEquals("elicitation/create", request.getString("method"));
        assertEquals(ACTIVITY_MESSAGE, request.getJsonObject("params").getString("message"));
        assertEquals(new JsonArray().add(option("7", "Development")), oneOfOf(request, "activity"));
        assertNoNonGetRequest();
    }

    @Test
    @DisplayName("AC-50: Stateless – accepted entry is written")
    void ac50_acceptedEntryIsWritten() {
        JsonObject last = acceptProjectThen(defaultArgs(), answer("activity", accept("activity", "7")));

        kimai.verify(1, postRequestedFor(urlPathEqualTo("/api/timesheets")).withRequestBody(equalToJson(DEFAULT_BODY)));
        assertEquals(1, nonGetRequests().size(), "Exactly one non-GET request expected: " + nonGetRequests());
        assertSuccess(toolResult(last), "Created timesheet 4711 on 2026-11-03 09:00-12:30 (3.5 h), "
                + "project \"Website Relaunch\", activity \"Development\".");
    }

    @Test
    @DisplayName("AC-51: Stateless – decline at the project prompt writes nothing")
    void ac51_declineAtTheProjectPrompt() {
        JsonObject first = round(defaultArgs(), null, null);
        JsonObject second = round(defaultArgs(), first.getString("requestState"), answer("project", decline()));

        assertSuccess(toolResult(second), DECLINED);
        assertNoNonGetRequest();
    }

    @Test
    @DisplayName("AC-52: Stateless – cancel at the activity prompt writes nothing")
    void ac52_cancelAtTheActivityPrompt() {
        JsonObject last = acceptProjectThen(defaultArgs(), answer("activity", cancel()));

        assertSuccess(toolResult(last), CANCELLED);
        assertNoNonGetRequest();
    }

    @Test
    @DisplayName("AC-53: Stateless – changed arguments invalidate the request state")
    void ac53_changedArgumentsInvalidateTheRequestState() {
        JsonObject first = round(defaultArgs(), null, null);
        JsonObject second = round(defaultArgs(), first.getString("requestState"), answer("project", accept("project", "12")));
        JsonObject third = round(defaultArgsWith("end", "12:00"), second.getString("requestState"),
                answer("activity", accept("activity", "7")));

        assertSuccess(toolResult(third), CANCELLED);
        assertNoNonGetRequest();
    }

    @Test
    @DisplayName("AC-54: Stateless – tampered request state writes nothing")
    void ac54_tamperedRequestStateWritesNothing() {
        JsonObject result = round(defaultArgs(), "forged", answer("activity", accept("activity", "7")));

        assertSuccess(toolResult(result), CANCELLED);
        assertNoNonGetRequest();
    }

    @Test
    @DisplayName("AC-55: Stateless – missing answer writes nothing")
    void ac55_missingAnswerWritesNothing() {
        JsonObject last = acceptProjectThen(defaultArgs(), new JsonObject());

        assertSuccess(toolResult(last), CANCELLED);
        assertNoNonGetRequest();
    }

    @Test
    @DisplayName("AC-56: Stateless – overlap appearing between rounds writes nothing")
    void ac56_overlapAppearingBetweenRoundsWritesNothing() {
        JsonObject first = round(defaultArgs(), null, null);
        JsonObject second = round(defaultArgs(), first.getString("requestState"), answer("project", accept("project", "12")));
        kimaiReturnsForOverlapQuery(
                "{\"id\":500,\"project\":12,\"begin\":\"2026-11-03T11:00:00+0100\",\"end\":\"2026-11-03T13:00:00+0100\"}");
        JsonObject third = round(defaultArgs(), second.getString("requestState"),
                answer("activity", accept("activity", "7")));

        assertError(toolResult(third), "Overlaps existing timesheet 500 (2026-11-03 11:00-13:00). Nothing was created.");
        assertNoNonGetRequest();
    }

    @Test
    @DisplayName("AC-57: Stateless – client without elicitation fails closed")
    void ac57_clientWithoutElicitationFailsClosed() {
        JsonObject result = round(defaultArgs(), null, null, false);

        assertError(toolResult(result), "The MCP client does not support elicitation, so the entry cannot be "
                + "confirmed. Nothing was created.");
        assertNoKimaiRequest();
    }

    // ---------------------------------------------------------------- helpers

    /** Runs the first two rounds (project accepted with 12), then a third round with the given answers. */
    private JsonObject acceptProjectThen(Map<String, Object> args, JsonObject inputResponses) {
        JsonObject first = round(args, null, null);
        JsonObject second = round(args, first.getString("requestState"), answer("project", accept("project", "12")));
        assertEquals("input_required", second.getString("resultType"), "Second round: " + second);
        return round(args, second.getString("requestState"), inputResponses);
    }

    private static JsonObject answer(String key, Answer answer) {
        return new JsonObject().put(key, answer.toResult());
    }

    private static JsonArray oneOfOf(JsonObject inputRequest, String property) {
        JsonObject schema = inputRequest.getJsonObject("params").getJsonObject("requestedSchema");
        assertTrue(schema.getJsonArray("required", new JsonArray()).contains(property),
                "Property '" + property + "' must be required: " + schema);
        return schema.getJsonObject("properties").getJsonObject(property).getJsonArray("oneOf");
    }

    private static ToolResult toolResult(JsonObject result) {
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

    private JsonObject round(Map<String, Object> args, String requestState, JsonObject inputResponses) {
        return round(args, requestState, inputResponses, true);
    }

    /** One stateless {@code tools/call} round; returns its {@code result}. */
    private JsonObject round(Map<String, Object> args, String requestState, JsonObject inputResponses,
            boolean elicitationCapability) {
        McpStreamableTestClient c = statelessClient();
        JsonObject params = new JsonObject()
                .put("name", TOOL)
                .put("arguments", new JsonObject(new LinkedHashMap<>(args)));
        if (requestState != null) {
            params.put("requestState", requestState);
        }
        if (inputResponses != null) {
            params.put("inputResponses", inputResponses);
        }
        JsonObject request = c.newRequest("tools/call").put("params", params);
        JsonObject capabilities = new JsonObject();
        if (elicitationCapability) {
            capabilities.put("elicitation", new JsonObject());
        }
        McpAssured.injectStatelessMeta(request, capabilities);
        c.sendAndForget(request);

        Object id = request.getValue("id");
        long deadline = System.currentTimeMillis() + TIMEOUT_MILLIS;
        while (System.currentTimeMillis() < deadline) {
            McpAssured.Snapshot snapshot = c.snapshot();
            for (JsonObject serverRequest : snapshot.requests()) {
                if ("elicitation/create".equals(serverRequest.getString("method"))) {
                    elicitations.add(serverRequest);
                }
            }
            for (JsonObject response : snapshot.responses()) {
                if (Objects.equals(String.valueOf(id), String.valueOf(response.getValue("id")))) {
                    JsonObject result = response.getJsonObject("result");
                    if (result == null) {
                        fail("Expected a result but got: " + response);
                    }
                    return result;
                }
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                fail("Interrupted while waiting for the response");
            }
        }
        fail("No response to tools/call within " + TIMEOUT_MILLIS + " ms");
        return null;
    }

    private McpStreamableTestClient statelessClient() {
        if (statelessClient == null) {
            McpAssured.baseUri = testUri;
            statelessClient = McpAssured.newStreamableClient()
                    .setProtocolVersion(STATELESS)
                    .build()
                    .connect();
        }
        return statelessClient;
    }
}
