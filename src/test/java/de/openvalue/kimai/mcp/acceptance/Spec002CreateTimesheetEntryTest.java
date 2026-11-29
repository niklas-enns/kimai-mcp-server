package de.openvalue.kimai.mcp.acceptance;

import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.deleteRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.notContaining;
import static com.github.tomakehurst.wiremock.client.WireMock.patchRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Acceptance tests for spec 002 with the default setup: now is 2026-11-18 10:00
 * Europe/Berlin, Kimai URL and API token set, client declares elicitation.
 */
@QuarkusTest
@WithTestResource(Spec002WireMockResource.class)
class Spec002CreateTimesheetEntryTest extends Spec002AcceptanceSupport {

    private static final String DEFAULT_BODY = "{\"begin\":\"2026-11-03T09:00:00\",\"end\":\"2026-11-03T12:30:00\","
            + "\"project\":12,\"activity\":7,\"description\":\"Fix login bug\"}";
    private static final String OUTSIDE_PERIOD =
            "Entries can only be created from the 1st of the current month up to now.";

    private void assertError(ToolResult result, String expectedText) {
        assertTrue(result.isError(), "Expected isError: true but got: " + result.text());
        assertEquals(expectedText, result.text());
    }

    private void assertNoKimaiRequest() {
        assertTrue(kimai.getAllServeEvents().isEmpty(),
                "Kimai must not receive a request, but got: " + kimai.getAllServeEvents());
    }

    private void assertNoNonGetRequest() {
        assertTrue(nonGetRequests().isEmpty(), "Kimai must not receive a non-GET request, but got: " + nonGetRequests());
    }

    private void assertNoElicitation() {
        assertTrue(elicitations.isEmpty(), "No elicitation request expected, but got: " + elicitations);
    }

    private static String timesheet(int id, String begin, String end) {
        return "{\"id\":" + id + ",\"begin\":\"" + begin + "\",\"end\":" + (end == null ? "null" : "\"" + end + "\"") + "}";
    }

    @Test
    @DisplayName("AC-1: Confirmation shows a readable summary")
    void ac01_confirmationShowsReadableSummary() {
        call(defaultArgs(), CANCEL);

        assertEquals("Create this Kimai timesheet entry?\nDate: 2026-11-03\nTime: 09:00-12:30 (3.5 h)\n"
                + "Project: Website Relaunch (ID 12)\nActivity: Development (ID 7)\nDescription: Fix login bug",
                elicitationMessage());
        JsonObject schema = elicitations.get(0).getJsonObject("params").getJsonObject("requestedSchema");
        JsonObject properties = schema == null ? null : schema.getJsonObject("properties");
        assertTrue(properties == null || properties.isEmpty(),
                "Requested schema must have no properties but was: " + schema);
    }

    @Test
    @DisplayName("AC-2: Accepted entry is written with exactly the expected body")
    void ac02_acceptedEntryIsWrittenWithExactlyTheExpectedBody() {
        call(defaultArgs(), ACCEPT);

        kimai.verify(1, postRequestedFor(urlPathEqualTo("/api/timesheets")));
        kimai.verify(1, postRequestedFor(urlPathEqualTo("/api/timesheets"))
                .withHeader("Authorization", equalTo("Bearer " + Spec002WireMockResource.API_TOKEN))
                .withRequestBody(equalToJson(DEFAULT_BODY)));
        kimai.verify(0, putRequestedFor(anyUrl()));
        kimai.verify(0, patchRequestedFor(anyUrl()));
        kimai.verify(0, deleteRequestedFor(anyUrl()));
    }

    @Test
    @DisplayName("AC-3: Success result")
    void ac03_successResult() {
        ToolResult result = call(defaultArgs(), ACCEPT);

        assertFalse(result.isError(), "Expected isError: false but got: " + result.text());
        assertEquals("Created timesheet 4711 on 2026-11-03 09:00-12:30 (3.5 h), project \"Website Relaunch\", "
                + "activity \"Development\".", result.text());
    }

    @Test
    @DisplayName("AC-4: Decline writes nothing")
    void ac04_declineWritesNothing() {
        ToolResult result = call(defaultArgs(), DECLINE);

        assertEquals(1, elicitations.size(), "Expected one elicitation request");
        assertNoNonGetRequest();
        assertFalse(result.isError(), "Expected isError: false but got: " + result.text());
        assertEquals("Not created: the user declined the entry.", result.text());
    }

    @Test
    @DisplayName("AC-5: Cancel writes nothing")
    void ac05_cancelWritesNothing() {
        ToolResult result = call(defaultArgs(), CANCEL);

        assertEquals(1, elicitations.size(), "Expected one elicitation request");
        assertNoNonGetRequest();
        assertFalse(result.isError(), "Expected isError: false but got: " + result.text());
        assertEquals("Not created: the confirmation was cancelled.", result.text());
    }

    @Test
    @DisplayName("AC-6: Client without elicitation fails closed")
    void ac06_clientWithoutElicitationFailsClosed() {
        ToolResult result = call(defaultArgs(), ACCEPT, false);

        assertError(result, "The MCP client does not support elicitation, so the entry cannot be confirmed. "
                + "Nothing was created.");
        assertNoKimaiRequest();
    }

    @Test
    @DisplayName("AC-7: Missing description")
    void ac07_missingDescription() {
        Map<String, Object> args = defaultArgs();
        args.remove("description");

        call(args, ACCEPT);

        assertTrue(elicitationMessage().endsWith("Description: (none)"),
                "Elicitation message must end with 'Description: (none)' but was: " + elicitationMessage());
        kimai.verify(1, postRequestedFor(urlPathEqualTo("/api/timesheets"))
                .withRequestBody(equalToJson("{\"begin\":\"2026-11-03T09:00:00\",\"end\":\"2026-11-03T12:30:00\","
                        + "\"project\":12,\"activity\":7}")));
    }

    @Test
    @DisplayName("AC-8: Blank description is treated as absent")
    void ac08_blankDescriptionIsTreatedAsAbsent() {
        call(defaultArgsWith("description", "   "), ACCEPT);

        kimai.verify(1, postRequestedFor(urlPathEqualTo("/api/timesheets")));
        kimai.verify(1, postRequestedFor(urlPathEqualTo("/api/timesheets"))
                .withRequestBody(matchingJsonPath("$.begin"))
                .withRequestBody(notContaining("\"description\"")));
    }

    @Test
    @DisplayName("AC-9: Duration rounding")
    void ac09_durationRounding() {
        Map<String, Object> args = defaultArgs();
        args.put("begin", "09:00");
        args.put("end", "09:20");

        call(args, CANCEL);

        assertTrue(List.of(elicitationMessage().split("\n")).contains("Time: 09:00-09:20 (0.33 h)"),
                "Elicitation message must contain the line 'Time: 09:00-09:20 (0.33 h)' but was: "
                        + elicitationMessage());
    }

    @Test
    @DisplayName("AC-10: Whole hours shown with one decimal")
    void ac10_wholeHoursShownWithOneDecimal() {
        Map<String, Object> args = defaultArgs();
        args.put("begin", "09:00");
        args.put("end", "12:00");

        ToolResult result = call(args, ACCEPT);

        assertEquals("Created timesheet 4711 on 2026-11-03 09:00-12:00 (3.0 h), project \"Website Relaunch\", "
                + "activity \"Development\".", result.text());
    }

    @Test
    @DisplayName("AC-11: End not after begin")
    void ac11_endNotAfterBegin() {
        Map<String, Object> args = defaultArgs();
        args.put("begin", "12:00");
        args.put("end", "12:00");

        ToolResult result = call(args, CANCEL);

        assertError(result, "Invalid time range: end must be after begin.");
        assertNoElicitation();
        assertNoKimaiRequest();
    }

    @Test
    @DisplayName("AC-12: Invalid date format")
    void ac12_invalidDateFormat() {
        ToolResult result = call(defaultArgsWith("date", "03.11.2026"), CANCEL);

        assertError(result, "Invalid date: expected YYYY-MM-DD.");
        assertNoKimaiRequest();
    }

    @Test
    @DisplayName("AC-13: Invalid time format")
    void ac13_invalidTimeFormat() {
        ToolResult result = call(defaultArgsWith("begin", "9"), CANCEL);

        assertError(result, "Invalid time: begin and end must be HH:mm.");
        assertNoKimaiRequest();
    }

    @Test
    @DisplayName("AC-14: Date in a previous month is rejected")
    void ac14_dateInPreviousMonthIsRejected() {
        ToolResult result = call(defaultArgsWith("date", "2026-10-30"), CANCEL);

        assertError(result, OUTSIDE_PERIOD);
        assertNoKimaiRequest();
    }

    @Test
    @DisplayName("AC-15: Future date is rejected")
    void ac15_futureDateIsRejected() {
        ToolResult result = call(defaultArgsWith("date", "2026-11-19"), CANCEL);

        assertError(result, OUTSIDE_PERIOD);
        assertNoKimaiRequest();
    }

    @Test
    @DisplayName("AC-16: Today with end in the future is rejected")
    void ac16_todayWithEndInTheFutureIsRejected() {
        Map<String, Object> args = defaultArgs();
        args.put("date", "2026-11-18");
        args.put("begin", "09:00");
        args.put("end", "10:30");

        ToolResult result = call(args, CANCEL);

        assertError(result, OUTSIDE_PERIOD);
        assertNoKimaiRequest();
    }

    @Test
    @DisplayName("AC-17: Today ending exactly now is allowed")
    void ac17_todayEndingExactlyNowIsAllowed() {
        Map<String, Object> args = defaultArgs();
        args.put("date", "2026-11-18");
        args.put("begin", "08:00");
        args.put("end", "10:00");

        call(args, ACCEPT);

        kimai.verify(1, postRequestedFor(urlPathEqualTo("/api/timesheets")));
        kimai.verify(1, postRequestedFor(urlPathEqualTo("/api/timesheets"))
                .withRequestBody(matchingJsonPath("$.begin", equalTo("2026-11-18T08:00:00")))
                .withRequestBody(matchingJsonPath("$.end", equalTo("2026-11-18T10:00:00"))));
    }

    @Test
    @DisplayName("AC-18: First of the month is allowed")
    void ac18_firstOfTheMonthIsAllowed() {
        call(defaultArgsWith("date", "2026-11-01"), ACCEPT);

        kimai.verify(1, postRequestedFor(urlPathEqualTo("/api/timesheets")));
    }

    @Test
    @DisplayName("AC-19: Non-positive ID")
    void ac19_nonPositiveId() {
        ToolResult result = call(defaultArgsWith("projectId", 0), CANCEL);

        assertError(result, "projectId and activityId must be positive integers.");
        assertNoKimaiRequest();
    }

    @Test
    @DisplayName("AC-20: Unknown project")
    void ac20_unknownProject() {
        kimaiGet("/api/projects/99", 404, "{\"code\":404,\"message\":\"Not found\"}");

        ToolResult result = call(defaultArgsWith("projectId", 99), CANCEL);

        assertError(result, "Project 99 not found in Kimai.");
        assertNoElicitation();
        assertNoNonGetRequest();
    }

    @Test
    @DisplayName("AC-21: Unknown activity")
    void ac21_unknownActivity() {
        kimaiGet("/api/activities/98", 404, "{\"code\":404,\"message\":\"Not found\"}");

        ToolResult result = call(defaultArgsWith("activityId", 98), CANCEL);

        assertError(result, "Activity 98 not found in Kimai.");
        assertNoElicitation();
        assertNoNonGetRequest();
    }

    @Test
    @DisplayName("AC-22: Overlap check queries the surrounding days")
    void ac22_overlapCheckQueriesTheSurroundingDays() {
        call(defaultArgs(), CANCEL);

        kimai.verify(getRequestedFor(urlPathEqualTo("/api/timesheets"))
                .withQueryParam("begin", equalTo("2026-11-02T00:00:00"))
                .withQueryParam("end", equalTo("2026-11-04T00:00:00")));
    }

    @Test
    @DisplayName("AC-23: Overlapping entry is rejected")
    void ac23_overlappingEntryIsRejected() {
        kimaiReturnsTimesheets(timesheet(500, "2026-11-03T11:00:00+0100", "2026-11-03T13:00:00+0100"));

        ToolResult result = call(defaultArgs(), CANCEL);

        assertError(result, "Overlaps existing timesheet 500 (2026-11-03 11:00-13:00). Nothing was created.");
        assertNoElicitation();
        assertNoNonGetRequest();
    }

    @Test
    @DisplayName("AC-24: Touching entry is not an overlap")
    void ac24_touchingEntryIsNotAnOverlap() {
        kimaiReturnsTimesheets(timesheet(501, "2026-11-03T12:30:00+0100", "2026-11-03T14:00:00+0100"));

        call(defaultArgs(), ACCEPT);

        kimai.verify(1, postRequestedFor(urlPathEqualTo("/api/timesheets")));
    }

    @Test
    @DisplayName("AC-25: Entry from the previous evening overlapping is rejected")
    void ac25_entryFromThePreviousEveningOverlappingIsRejected() {
        kimaiReturnsTimesheets(timesheet(502, "2026-11-02T22:00:00+0100", "2026-11-03T09:30:00+0100"));

        ToolResult result = call(defaultArgs(), CANCEL);

        assertError(result,
                "Overlaps existing timesheet 502 (2026-11-02 22:00-2026-11-03 09:30). Nothing was created.");
    }

    @Test
    @DisplayName("AC-26: Running entry overlapping is rejected")
    void ac26_runningEntryOverlappingIsRejected() {
        kimaiReturnsTimesheets(timesheet(503, "2026-11-03T08:00:00+0100", null));

        ToolResult result = call(defaultArgs(), CANCEL);

        assertError(result, "Overlaps existing timesheet 503 (2026-11-03 08:00-running). Nothing was created.");
    }

    @Test
    @DisplayName("AC-27: Earliest overlapping entry is named")
    void ac27_earliestOverlappingEntryIsNamed() {
        kimaiReturnsTimesheets(
                timesheet(601, "2026-11-03T11:00:00+0100", "2026-11-03T12:00:00+0100"),
                timesheet(600, "2026-11-03T10:00:00+0100", "2026-11-03T10:30:00+0100"));

        ToolResult result = call(defaultArgs(), CANCEL);

        assertError(result, "Overlaps existing timesheet 600 (2026-11-03 10:00-10:30). Nothing was created.");
    }

    @Test
    @DisplayName("AC-28: Overlap check reads all pages")
    void ac28_overlapCheckReadsAllPages() {
        kimaiReturnsTimesheetsPage(1, 2);
        kimaiReturnsTimesheetsPage(2, 2, timesheet(504, "2026-11-03T10:00:00+0100", "2026-11-03T11:00:00+0100"));

        ToolResult result = call(defaultArgs(), CANCEL);

        assertError(result, "Overlaps existing timesheet 504 (2026-11-03 10:00-11:00). Nothing was created.");
    }

    @Test
    @DisplayName("AC-29: Kimai validation error is passed through")
    void ac29_kimaiValidationErrorIsPassedThrough() {
        kimaiPostResponds(400, "{\"code\":400,\"message\":\"Validation Failed\",\"errors\":{\"children\":"
                + "{\"activity\":{\"errors\":[\"This activity is not allowed for the project.\"]}}}}");

        ToolResult result = call(defaultArgs(), ACCEPT);

        assertError(result,
                "Kimai rejected the timesheet (HTTP 400): activity: This activity is not allowed for the project.");
    }

    @Test
    @DisplayName("AC-30: Unparseable 400 body")
    void ac30_unparseable400Body() {
        kimaiPostResponds(400, "oops");

        ToolResult result = call(defaultArgs(), ACCEPT);

        assertError(result, "Kimai rejected the timesheet (HTTP 400).");
    }

    @Test
    @DisplayName("AC-31: Server error on POST is not retried")
    void ac31_serverErrorOnPostIsNotRetried() {
        kimaiPostResponds(503, "{\"code\":503,\"message\":\"error\"}");

        ToolResult result = call(defaultArgs(), ACCEPT);

        assertError(result, "Kimai request failed: HTTP 503.");
        kimai.verify(1, postRequestedFor(anyUrl()));
    }

    @Test
    @DisplayName("AC-32: Rejected token does not leak")
    void ac32_rejectedTokenDoesNotLeak() {
        kimaiGet("/api/projects/12", 401, "{\"code\":401,\"message\":\"Unauthorized\"}");

        ToolResult result = call(defaultArgs(), CANCEL);

        assertError(result, "Kimai rejected the API token (HTTP 401).");
        assertFalse(result.text().contains(Spec002WireMockResource.API_TOKEN), "Result must not contain the token");
    }

    @Test
    @DisplayName("AC-34: Tool annotations")
    void ac34_toolAnnotations() {
        JsonArray tools = listTools().getJsonArray("tools");
        JsonObject tool = null;
        for (int i = 0; i < tools.size(); i++) {
            if (TOOL.equals(tools.getJsonObject(i).getString("name"))) {
                tool = tools.getJsonObject(i);
            }
        }
        assertTrue(tool != null, "Tool " + TOOL + " must be listed, tools: " + tools);
        JsonObject annotations = tool.getJsonObject("annotations");
        assertTrue(annotations != null, "Tool must have annotations: " + tool);
        assertEquals(Boolean.FALSE, annotations.getBoolean("readOnlyHint"), "readOnlyHint in " + annotations);
        assertEquals(Boolean.FALSE, annotations.getBoolean("destructiveHint"), "destructiveHint in " + annotations);
        assertEquals(Boolean.FALSE, annotations.getBoolean("idempotentHint"), "idempotentHint in " + annotations);
    }

    @Test
    @DisplayName("AC-35: Read-only tool only reads")
    void ac35_readOnlyToolOnlyReads() {
        // Setup of spec 001's AC-2: timesheets on 2026-11-03.
        kimaiReturnsTimesheets(
                timesheet(1, "2026-11-03T09:00:00+0100", "2026-11-03T12:00:00+0100"),
                timesheet(2, "2026-11-03T13:00:00+0100", "2026-11-03T16:30:00+0100"));

        ToolResult result = callTool("summarize_current_month_gaps", Map.of(), CANCEL, true);

        assertFalse(result.isError(), "Expected a successful result but got: " + result.text());
        kimai.verify(anyRequestedFor(anyUrl()));
        assertNoNonGetRequest();
    }

    @Test
    @DisplayName("AC-40: Time skipped by the DST start is rejected")
    void ac40_timeSkippedByDstStartIsRejected() {
        now(LocalDateTime.of(2027, 3, 29, 10, 0));
        Map<String, Object> args = defaultArgs();
        args.put("date", "2027-03-28");
        args.put("begin", "02:30");
        args.put("end", "04:00");

        ToolResult result = call(args, CANCEL);

        assertError(result, "Invalid time: 02:30 does not exist or is ambiguous on 2027-03-28 "
                + "because of a daylight saving time change.");
        assertNoKimaiRequest();
    }

    @Test
    @DisplayName("AC-41: Time repeated by the DST end is rejected")
    void ac41_timeRepeatedByDstEndIsRejected() {
        now(LocalDateTime.of(2026, 10, 26, 10, 0));
        Map<String, Object> args = defaultArgs();
        args.put("date", "2026-10-25");
        args.put("begin", "01:00");
        args.put("end", "02:30");

        ToolResult result = call(args, CANCEL);

        assertError(result, "Invalid time: 02:30 does not exist or is ambiguous on 2026-10-25 "
                + "because of a daylight saving time change.");
        assertNoKimaiRequest();
    }

    @Test
    @DisplayName("AC-42: Entry spanning the DST end counts real elapsed time")
    void ac42_entrySpanningDstEndCountsRealElapsedTime() {
        now(LocalDateTime.of(2026, 10, 26, 10, 0));
        Map<String, Object> args = defaultArgs();
        args.put("date", "2026-10-25");
        args.put("begin", "01:00");
        args.put("end", "04:00");

        call(args, CANCEL);

        assertTrue(List.of(elicitationMessage().split("\n")).contains("Time: 01:00-04:00 (4.0 h)"),
                "Elicitation message must contain the line 'Time: 01:00-04:00 (4.0 h)' but was: "
                        + elicitationMessage());
    }
}
