package de.openvalue.kimai.mcp.acceptance;

import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.tomakehurst.wiremock.stubbing.ServeEvent;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Acceptance tests for spec 002 with the default setup: now is 2026-11-18 10:00
 * Europe/Berlin, Kimai URL and API token set, client declares elicitation (stateful
 * protocol version), Kimai returns projects 12 "Website Relaunch" (ACME) and 20
 * "Accounting" (Internal), activities 7 "Development" and 8 "Meetings" for both, no
 * timesheets, and answers the POST with id 4711.
 */
@QuarkusTest
@WithTestResource(Spec002WireMockResource.class)
class Spec002CreateTimesheetEntryTest extends Spec002AcceptanceSupport {

    private static final String OUTSIDE_PERIOD =
            "Entries can only be created from the 1st of the current month up to now.";
    private static final String PROJECTS_OF_AC_10 =
            "[{\"id\":13,\"name\":\"Website Relaunch\",\"parentTitle\":\"Globex\"},"
                    + "{\"id\":12,\"name\":\"Website Relaunch\",\"parentTitle\":\"ACME\"}]";

    @Test
    @DisplayName("AC-1: Project prompt")
    void ac01_projectPrompt() {
        call(defaultArgs(), cancel());

        assertEquals(PROJECT_MESSAGE, message(0));
        assertEquals(defaultProjectOptions(), oneOf(0, "project"));
    }

    @Test
    @DisplayName("AC-2: Activity prompt shows the entry")
    void ac02_activityPromptShowsTheEntry() {
        call(defaultArgs(), accept("project", "12"), cancel());

        kimai.verify(getRequestedFor(urlPathEqualTo("/api/activities"))
                .withQueryParam("project", equalTo("12"))
                .withQueryParam("visible", equalTo("1")));
        assertEquals(ACTIVITY_MESSAGE, message(1));
        assertEquals(defaultActivityOptions(), oneOf(1, "activity"));
    }

    @Test
    @DisplayName("AC-3: Accepted entry is written with exactly the expected body")
    void ac03_acceptedEntryIsWrittenWithExactlyTheExpectedBody() {
        call(defaultArgs(), userAccepts());

        kimai.verify(1, postRequestedFor(urlPathEqualTo("/api/timesheets"))
                .withHeader("Authorization", equalTo("Bearer " + Spec002WireMockResource.API_TOKEN))
                .withRequestBody(equalToJson(DEFAULT_BODY)));
        assertEquals(1, timesheetPosts().size(), "Expected exactly one POST /api/timesheets");
        List<String> otherWrites = kimai.getAllServeEvents().stream()
                .map(e -> e.getRequest().getMethod().getName())
                .filter(m -> Set.of("PUT", "PATCH", "DELETE").contains(m))
                .toList();
        assertTrue(otherWrites.isEmpty(), "Kimai must not receive PUT, PATCH or DELETE, but got: " + otherWrites);
    }

    @Test
    @DisplayName("AC-4: Success result with picked values")
    void ac04_successResultWithPickedValues() {
        ToolResult result = call(defaultArgs(), userAccepts());

        assertSuccess(result, "Created timesheet 4711 on 2026-11-03 09:00-12:30 (3.5 h), "
                + "project \"Website Relaunch (ACME)\", activity \"Development\".");
    }

    @Test
    @DisplayName("AC-5: Decline at the project prompt writes nothing")
    void ac05_declineAtTheProjectPromptWritesNothing() {
        ToolResult result = call(defaultArgs(), decline());

        assertEquals(1, elicitations.size(), "No further elicitation request expected: " + elicitations);
        assertNoNonGetRequest();
        assertSuccess(result, DECLINED);
    }

    @Test
    @DisplayName("AC-6: Decline at the activity prompt writes nothing")
    void ac06_declineAtTheActivityPromptWritesNothing() {
        ToolResult result = call(defaultArgs(), accept("project", "12"), decline());

        assertEquals(2, elicitations.size(), "Expected the project and the activity prompt: " + elicitations);
        assertNoNonGetRequest();
        assertSuccess(result, DECLINED);
    }

    @Test
    @DisplayName("AC-7: Cancel writes nothing")
    void ac07_cancelWritesNothing() {
        ToolResult result = call(defaultArgs(), accept("project", "12"), cancel());

        assertEquals(2, elicitations.size(), "Expected the project and the activity prompt: " + elicitations);
        assertNoNonGetRequest();
        assertSuccess(result, CANCELLED);
    }

    @Test
    @DisplayName("AC-8: A value that wasn't offered writes nothing")
    void ac08_aValueThatWasNotOfferedWritesNothing() {
        ToolResult result = call(defaultArgs(), accept("project", "12"), accept("activity", "99"));

        assertEquals(2, elicitations.size(), "Expected the project and the activity prompt: " + elicitations);
        assertNoNonGetRequest();
        assertSuccess(result, CANCELLED);
    }

    @Test
    @DisplayName("AC-9: Recently used projects come first")
    void ac09_recentlyUsedProjectsComeFirst() {
        kimaiReturnsProjects("[{\"id\":12,\"name\":\"Website Relaunch\",\"parentTitle\":\"ACME\"},"
                + "{\"id\":20,\"name\":\"Accounting\",\"parentTitle\":\"Internal\"},"
                + "{\"id\":30,\"name\":\"Zoo App\",\"parentTitle\":\"Beta\"},"
                + "{\"id\":40,\"name\":\"Backoffice\",\"parentTitle\":\"Internal\"}]");
        kimaiReturnsForMonthQuery(
                "{\"id\":1,\"project\":30,\"activity\":7,\"description\":null,"
                        + "\"begin\":\"2026-11-10T09:00:00+0100\",\"end\":\"2026-11-10T10:00:00+0100\"}",
                "{\"id\":2,\"project\":20,\"activity\":7,\"description\":null,"
                        + "\"begin\":\"2026-11-12T09:00:00+0100\",\"end\":\"2026-11-12T10:00:00+0100\"}");

        call(defaultArgs(), cancel());

        assertEquals(List.of("20", "30", "40", "12"), oneOfConsts(0, "project"));
    }

    @Test
    @DisplayName("AC-10: Same project name for two customers")
    void ac10_sameProjectNameForTwoCustomers() {
        kimaiReturnsProjects(PROJECTS_OF_AC_10);

        call(defaultArgs(), cancel());

        assertEquals(projectOptionsOfAc10(), oneOf(0, "project"));
    }

    @Test
    @DisplayName("AC-11: Activities are sorted by name")
    void ac11_activitiesAreSortedByName() {
        kimaiReturnsActivities(12, "[{\"id\":9,\"name\":\"meetings\"},{\"id\":7,\"name\":\"Development\"}]");

        call(defaultArgs(), accept("project", "12"), cancel());

        assertEquals(List.of("7", "9"), oneOfConsts(1, "activity"));
    }

    @Test
    @DisplayName("AC-12: No visible project")
    void ac12_noVisibleProject() {
        kimaiReturnsProjects("[]");

        ToolResult result = call(defaultArgs(), cancel());

        assertError(result, "No visible project found in Kimai. Nothing was created.");
        assertNoElicitation();
        assertNoNonGetRequest();
    }

    @Test
    @DisplayName("AC-13: No visible activity")
    void ac13_noVisibleActivity() {
        kimaiReturnsActivities(12, "[]");

        ToolResult result = call(defaultArgs(), accept("project", "12"), cancel());

        assertError(result, "No visible activity found in Kimai for project \"Website Relaunch\". Nothing was created.");
        assertNoNonGetRequest();
    }

    @Test
    @DisplayName("AC-14: Client without elicitation fails closed when a prompt is needed")
    void ac14_clientWithoutElicitationFailsClosedWhenAPromptIsNeeded() {
        ToolResult result = callWithoutElicitation(defaultArgs());

        assertError(result, NO_ELICITATION);
        assertNoNonGetRequest();
    }

    @Test
    @DisplayName("AC-15: Missing description")
    void ac15_missingDescription() {
        Map<String, Object> args = defaultArgs();
        args.remove("description");

        call(args, userAccepts());

        assertTrue(messageLines(1).contains("Description: (none)"),
                "Activity prompt must contain the line 'Description: (none)': " + message(1));
        kimai.verify(1, postRequestedFor(urlPathEqualTo("/api/timesheets"))
                .withRequestBody(equalToJson("{\"begin\":\"2026-11-03T09:00:00\",\"end\":\"2026-11-03T12:30:00\","
                        + "\"project\":12,\"activity\":7}")));
    }

    @Test
    @DisplayName("AC-16: Blank description is treated as absent")
    void ac16_blankDescriptionIsTreatedAsAbsent() {
        call(defaultArgsWith("description", "   "), userAccepts());

        JsonObject body = singlePostBody();
        assertFalse(body.containsKey("description"), "POST body must not contain description: " + body);
    }

    @Test
    @DisplayName("AC-17: Duration rounding")
    void ac17_durationRounding() {
        Map<String, Object> args = defaultArgs();
        args.put("begin", "09:00");
        args.put("end", "09:20");

        call(args, cancel());

        assertTrue(messageLines(0).contains("Time: 09:00-09:20 (0.33 h)"),
                "Project prompt must contain the line 'Time: 09:00-09:20 (0.33 h)': " + message(0));
    }

    @Test
    @DisplayName("AC-18: Whole hours shown with one decimal")
    void ac18_wholeHoursShownWithOneDecimal() {
        Map<String, Object> args = defaultArgs();
        args.put("begin", "09:00");
        args.put("end", "12:00");

        ToolResult result = call(args, userAccepts());

        assertEquals("Created timesheet 4711 on 2026-11-03 09:00-12:00 (3.0 h), "
                + "project \"Website Relaunch (ACME)\", activity \"Development\".", result.text());
    }

    @Test
    @DisplayName("AC-19: End not after begin")
    void ac19_endNotAfterBegin() {
        Map<String, Object> args = defaultArgs();
        args.put("begin", "12:00");
        args.put("end", "12:00");

        ToolResult result = call(args, cancel());

        assertError(result, "Invalid time range: end must be after begin.");
        assertNoElicitation();
        assertNoKimaiRequest();
    }

    @Test
    @DisplayName("AC-20: Invalid date format")
    void ac20_invalidDateFormat() {
        ToolResult result = call(defaultArgsWith("date", "03.11.2026"), cancel());

        assertError(result, "Invalid date: expected YYYY-MM-DD.");
        assertNoKimaiRequest();
    }

    @Test
    @DisplayName("AC-21: Invalid time format")
    void ac21_invalidTimeFormat() {
        ToolResult result = call(defaultArgsWith("begin", "9"), cancel());

        assertError(result, "Invalid time: begin and end must be HH:mm.");
        assertNoKimaiRequest();
    }

    @Test
    @DisplayName("AC-22: Date in a previous month is rejected")
    void ac22_dateInAPreviousMonthIsRejected() {
        ToolResult result = call(defaultArgsWith("date", "2026-10-30"), cancel());

        assertError(result, OUTSIDE_PERIOD);
        assertNoKimaiRequest();
    }

    @Test
    @DisplayName("AC-23: Future date is rejected")
    void ac23_futureDateIsRejected() {
        ToolResult result = call(defaultArgsWith("date", "2026-11-19"), cancel());

        assertError(result, OUTSIDE_PERIOD);
        assertNoKimaiRequest();
    }

    @Test
    @DisplayName("AC-24: Today with end in the future is rejected")
    void ac24_todayWithEndInTheFutureIsRejected() {
        Map<String, Object> args = defaultArgs();
        args.put("date", "2026-11-18");
        args.put("begin", "09:00");
        args.put("end", "10:30");

        ToolResult result = call(args, cancel());

        assertError(result, OUTSIDE_PERIOD);
        assertNoKimaiRequest();
    }

    @Test
    @DisplayName("AC-25: Today ending exactly now is allowed")
    void ac25_todayEndingExactlyNowIsAllowed() {
        Map<String, Object> args = defaultArgs();
        args.put("date", "2026-11-18");
        args.put("begin", "08:00");
        args.put("end", "10:00");

        call(args, userAccepts());

        JsonObject body = singlePostBody();
        assertEquals("2026-11-18T08:00:00", body.getValue("begin"), "begin in " + body);
        assertEquals("2026-11-18T10:00:00", body.getValue("end"), "end in " + body);
    }

    @Test
    @DisplayName("AC-26: First of the month is allowed")
    void ac26_firstOfTheMonthIsAllowed() {
        call(defaultArgsWith("date", "2026-11-01"), userAccepts());

        assertEquals(1, timesheetPosts().size(), "Expected exactly one POST /api/timesheets");
    }

    @Test
    @DisplayName("AC-27: Overlap check queries the surrounding days")
    void ac27_overlapCheckQueriesTheSurroundingDays() {
        call(defaultArgs(), cancel());

        kimai.verify(getRequestedFor(urlPathEqualTo("/api/timesheets"))
                .withQueryParam("begin", equalTo("2026-11-02T00:00:00"))
                .withQueryParam("end", equalTo("2026-11-04T00:00:00")));
    }

    @Test
    @DisplayName("AC-28: Overlapping entry is rejected")
    void ac28_overlappingEntryIsRejected() {
        kimaiReturnsForOverlapQuery(
                "{\"id\":500,\"project\":12,\"begin\":\"2026-11-03T11:00:00+0100\",\"end\":\"2026-11-03T13:00:00+0100\"}");

        ToolResult result = call(defaultArgs(), userAccepts());

        assertError(result, "Overlaps existing timesheet 500 (2026-11-03 11:00-13:00). Nothing was created.");
        assertNoElicitation();
        assertNoNonGetRequest();
    }

    @Test
    @DisplayName("AC-29: Touching entry is not an overlap")
    void ac29_touchingEntryIsNotAnOverlap() {
        kimaiReturnsForOverlapQuery(
                "{\"id\":501,\"project\":12,\"begin\":\"2026-11-03T12:30:00+0100\",\"end\":\"2026-11-03T14:00:00+0100\"}");

        call(defaultArgs(), userAccepts());

        assertEquals(1, timesheetPosts().size(), "Expected exactly one POST /api/timesheets");
    }

    @Test
    @DisplayName("AC-30: Entry from the previous evening overlapping is rejected")
    void ac30_entryFromThePreviousEveningOverlappingIsRejected() {
        kimaiReturnsForOverlapQuery(
                "{\"id\":502,\"project\":12,\"begin\":\"2026-11-02T22:00:00+0100\",\"end\":\"2026-11-03T09:30:00+0100\"}");

        ToolResult result = call(defaultArgs(), userAccepts());

        assertError(result,
                "Overlaps existing timesheet 502 (2026-11-02 22:00-2026-11-03 09:30). Nothing was created.");
    }

    @Test
    @DisplayName("AC-31: Running entry overlapping is rejected")
    void ac31_runningEntryOverlappingIsRejected() {
        kimaiReturnsForOverlapQuery(
                "{\"id\":503,\"project\":12,\"begin\":\"2026-11-03T08:00:00+0100\",\"end\":null}");

        ToolResult result = call(defaultArgs(), userAccepts());

        assertError(result, "Overlaps existing timesheet 503 (2026-11-03 08:00-running). Nothing was created.");
    }

    @Test
    @DisplayName("AC-32: Earliest overlapping entry is named")
    void ac32_earliestOverlappingEntryIsNamed() {
        kimaiReturnsForOverlapQuery(
                "{\"id\":601,\"project\":12,\"begin\":\"2026-11-03T11:00:00+0100\",\"end\":\"2026-11-03T12:00:00+0100\"}",
                "{\"id\":600,\"project\":12,\"begin\":\"2026-11-03T10:00:00+0100\",\"end\":\"2026-11-03T10:30:00+0100\"}");

        ToolResult result = call(defaultArgs(), userAccepts());

        assertEquals("Overlaps existing timesheet 600 (2026-11-03 10:00-10:30). Nothing was created.", result.text());
    }

    @Test
    @DisplayName("AC-33: Overlap check reads all pages")
    void ac33_overlapCheckReadsAllPages() {
        kimaiReturnsTimesheetsPageFor("2026-11-02T00:00:00", "2026-11-04T00:00:00", 1, 2);
        kimaiReturnsTimesheetsPageFor("2026-11-02T00:00:00", "2026-11-04T00:00:00", 2, 2,
                "{\"id\":504,\"project\":12,\"begin\":\"2026-11-03T10:00:00+0100\",\"end\":\"2026-11-03T11:00:00+0100\"}");

        ToolResult result = call(defaultArgs(), userAccepts());

        assertError(result, "Overlaps existing timesheet 504 (2026-11-03 10:00-11:00). Nothing was created.");
    }

    @Test
    @DisplayName("AC-34: Kimai validation error is passed through")
    void ac34_kimaiValidationErrorIsPassedThrough() {
        kimaiPostResponds(400, "{\"code\":400,\"message\":\"Validation Failed\",\"errors\":{\"children\":"
                + "{\"activity\":{\"errors\":[\"This activity is not allowed for the project.\"]}}}}");

        ToolResult result = call(defaultArgs(), userAccepts());

        assertError(result,
                "Kimai rejected the timesheet (HTTP 400): activity: This activity is not allowed for the project.");
    }

    @Test
    @DisplayName("AC-35: Unparseable 400 body")
    void ac35_unparseable400Body() {
        kimaiPostResponds(400, "oops");

        ToolResult result = call(defaultArgs(), userAccepts());

        assertError(result, "Kimai rejected the timesheet (HTTP 400).");
    }

    @Test
    @DisplayName("AC-36: Server error on POST is not retried")
    void ac36_serverErrorOnPostIsNotRetried() {
        kimaiPostResponds(503, "{\"code\":503,\"message\":\"error\"}");

        ToolResult result = call(defaultArgs(), userAccepts());

        assertError(result, "Kimai request failed: HTTP 503.");
        assertEquals(1, timesheetPosts().size(), "Expected exactly one POST /api/timesheets");
    }

    @Test
    @DisplayName("AC-37: Rejected token does not leak")
    void ac37_rejectedTokenDoesNotLeak() {
        kimai.stubFor(com.github.tomakehurst.wiremock.client.WireMock.get(urlPathEqualTo("/api/projects"))
                .willReturn(json(401, "{\"code\":401,\"message\":\"Unauthorized\"}")));

        ToolResult result = call(defaultArgs(), userAccepts());

        assertError(result, "Kimai rejected the API token (HTTP 401).");
        assertFalse(result.text().contains(Spec002WireMockResource.API_TOKEN), "Token must not leak");
    }

    @Test
    @DisplayName("AC-39: Tool annotations and arguments")
    void ac39_toolAnnotationsAndArguments() {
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
        JsonObject properties = tool.getJsonObject("inputSchema", new JsonObject())
                .getJsonObject("properties", new JsonObject());
        assertEquals(Set.of("date", "begin", "end", "description", "project", "activity"), properties.fieldNames(),
                "Tool arguments in " + tool);
    }

    @Test
    @DisplayName("AC-40: Read-only tool only reads")
    void ac40_readOnlyToolOnlyReads() {
        // Setup of spec 001's AC-2: timesheets on 2026-11-03.
        kimaiReturnsTimesheets(
                "{\"begin\":\"2026-11-03T09:00:00+0100\",\"end\":\"2026-11-03T12:00:00+0100\"}",
                "{\"begin\":\"2026-11-03T13:00:00+0100\",\"end\":\"2026-11-03T16:30:00+0100\"}");

        ToolResult result = callTool("summarize_current_month_gaps", Map.of(), true);

        assertFalse(result.isError(), "Expected a successful result but got: " + result.text());
        kimai.verify(anyRequestedFor(anyUrl()));
        List<ServeEvent> nonGet = nonGetRequests();
        assertTrue(nonGet.isEmpty(), "Every Kimai request must use GET, but got: " + nonGet);
    }

    @Test
    @DisplayName("AC-45: Time skipped by the DST start is rejected")
    void ac45_timeSkippedByTheDstStartIsRejected() {
        now(LocalDateTime.of(2027, 3, 29, 10, 0));
        Map<String, Object> args = defaultArgs();
        args.put("date", "2027-03-28");
        args.put("begin", "02:30");
        args.put("end", "04:00");

        ToolResult result = call(args, cancel());

        assertError(result, "Invalid time: 02:30 does not exist or is ambiguous on 2027-03-28 "
                + "because of a daylight saving time change.");
        assertNoKimaiRequest();
    }

    @Test
    @DisplayName("AC-46: Time repeated by the DST end is rejected")
    void ac46_timeRepeatedByTheDstEndIsRejected() {
        now(LocalDateTime.of(2026, 10, 26, 10, 0));
        Map<String, Object> args = defaultArgs();
        args.put("date", "2026-10-25");
        args.put("begin", "01:00");
        args.put("end", "02:30");

        ToolResult result = call(args, cancel());

        assertError(result, "Invalid time: 02:30 does not exist or is ambiguous on 2026-10-25 "
                + "because of a daylight saving time change.");
        assertNoKimaiRequest();
    }

    @Test
    @DisplayName("AC-47: Entry spanning the DST end counts real elapsed time")
    void ac47_entrySpanningTheDstEndCountsRealElapsedTime() {
        now(LocalDateTime.of(2026, 10, 26, 10, 0));
        Map<String, Object> args = defaultArgs();
        args.put("date", "2026-10-25");
        args.put("begin", "01:00");
        args.put("end", "04:00");

        call(args, cancel());

        assertTrue(messageLines(0).contains("Time: 01:00-04:00 (4.0 h)"),
                "Project prompt must contain the line 'Time: 01:00-04:00 (4.0 h)': " + message(0));
    }

    // ---------------------------------------------------------------- inference (rules 4a–4d)

    @Test
    @DisplayName("AC-58: Project inferred from a hint skips the project prompt")
    void ac58_projectInferredFromAHintSkipsTheProjectPrompt() {
        call(defaultArgsWith("project", "relaunch"), cancel());

        assertEquals(ACTIVITY_MESSAGE, message(0), "The first elicitation request must be the activity prompt");
    }

    @Test
    @DisplayName("AC-59: Inferred project and picked activity are reported")
    void ac59_inferredProjectAndPickedActivityAreReported() {
        ToolResult result = call(defaultArgsWith("project", "relaunch"), accept("activity", "7"));

        assertSinglePostWithDefaultBody();
        assertSuccess(result, "Created timesheet 4711 on 2026-11-03 09:00-12:30 (3.5 h), "
                + "project \"Website Relaunch (ACME)\" (inferred from hint), activity \"Development\".");
    }

    @Test
    @DisplayName("AC-60: Both inferred from hints are written without a prompt")
    void ac60_bothInferredFromHintsAreWrittenWithoutAPrompt() {
        ToolResult result = call(defaultArgsWithHints("Website Relaunch", "development"));

        assertNoElicitation();
        assertSinglePostWithDefaultBody();
        assertSuccess(result, "Created timesheet 4711 on 2026-11-03 09:00-12:30 (3.5 h), "
                + "project \"Website Relaunch (ACME)\" (inferred from hint), "
                + "activity \"Development\" (inferred from hint).");
    }

    @Test
    @DisplayName("AC-61: Project hint matching the customer")
    void ac61_projectHintMatchingTheCustomer() {
        call(defaultArgsWithHints("acme", "development"));

        assertNoElicitation();
        JsonObject body = singlePostBody();
        assertEquals(12, ((Number) body.getValue("project")).intValue(), "project in " + body);
    }

    @Test
    @DisplayName("AC-62: Exact name match wins over substring matches")
    void ac62_exactNameMatchWinsOverSubstringMatches() {
        kimaiReturnsActivities(12, "[{\"id\":7,\"name\":\"Development\"},{\"id\":9,\"name\":\"Development Support\"}]");

        call(defaultArgsWithHints("relaunch", "Development"));

        assertNoElicitation();
        JsonObject body = singlePostBody();
        assertEquals(7, ((Number) body.getValue("activity")).intValue(), "activity in " + body);
    }

    @Test
    @DisplayName("AC-63: Ambiguous project hint leads to the project prompt")
    void ac63_ambiguousProjectHintLeadsToTheProjectPrompt() {
        kimaiReturnsProjects(PROJECTS_OF_AC_10);

        call(defaultArgsWith("project", "website"), cancel());

        assertEquals(projectOptionsOfAc10(), oneOf(0, "project"));
    }

    @Test
    @DisplayName("AC-64: Project and activity inferred from earlier entries")
    void ac64_projectAndActivityInferredFromEarlierEntries() {
        history12_7();

        ToolResult result = call(defaultArgs());

        assertNoElicitation();
        assertSinglePostWithDefaultBody();
        assertSuccess(result, "Created timesheet 4711 on 2026-11-03 09:00-12:30 (3.5 h), "
                + "project \"Website Relaunch (ACME)\" (inferred from earlier entries), "
                + "activity \"Development\" (inferred from earlier entries).");
    }

    @Test
    @DisplayName("AC-65: History matching ignores case and surrounding blanks")
    void ac65_historyMatchingIgnoresCaseAndSurroundingBlanks() {
        history12_7();

        call(defaultArgsWith("description", " FIX LOGIN BUG "));

        assertNoElicitation();
        assertEquals(1, timesheetPosts().size(), "Expected exactly one POST /api/timesheets");
    }

    @Test
    @DisplayName("AC-66: Disagreeing history infers only the project")
    void ac66_disagreeingHistoryInfersOnlyTheProject() {
        kimaiReturnsForMonthQuery(
                "{\"id\":1,\"project\":12,\"activity\":7,\"description\":\"Fix login bug\","
                        + "\"begin\":\"2026-11-10T09:00:00+0100\",\"end\":\"2026-11-10T10:00:00+0100\"}",
                "{\"id\":2,\"project\":12,\"activity\":8,\"description\":\"Fix login bug\","
                        + "\"begin\":\"2026-11-12T09:00:00+0100\",\"end\":\"2026-11-12T10:00:00+0100\"}");

        call(defaultArgs(), cancel());

        assertEquals(ACTIVITY_MESSAGE, message(0), "The first elicitation request must be the activity prompt");
    }

    @Test
    @DisplayName("AC-67: Unmatched hint falls back to earlier entries")
    void ac67_unmatchedHintFallsBackToEarlierEntries() {
        history12_7();

        ToolResult result = call(defaultArgsWith("project", "Foo"));

        assertNoElicitation();
        assertTrue(result.text().contains("project \"Website Relaunch (ACME)\" (inferred from earlier entries)"),
                "Result text: " + result.text());
    }

    @Test
    @DisplayName("AC-68: Hint wins over earlier entries, and history of other projects is ignored")
    void ac68_hintWinsOverEarlierEntriesAndHistoryOfOtherProjectsIsIgnored() {
        history12_7();

        call(defaultArgsWith("project", "accounting"), cancel());

        oneOf(0, "activity");
        assertTrue(messageLines(0).contains("Project: Accounting (Internal)"),
                "Activity prompt must contain the line 'Project: Accounting (Internal)': " + message(0));
    }

    @Test
    @DisplayName("AC-69: History pointing to an invisible project is not used")
    void ac69_historyPointingToAnInvisibleProjectIsNotUsed() {
        kimaiReturnsForMonthQuery(
                "{\"id\":1,\"project\":99,\"activity\":7,\"description\":\"Fix login bug\","
                        + "\"begin\":\"2026-11-10T09:00:00+0100\",\"end\":\"2026-11-10T10:00:00+0100\"}");

        call(defaultArgs(), cancel());

        assertEquals(defaultProjectOptions(), oneOf(0, "project"));
    }

    @Test
    @DisplayName("AC-70: No history inference without description")
    void ac70_noHistoryInferenceWithoutDescription() {
        kimaiReturnsForMonthQuery(
                "{\"id\":1,\"project\":12,\"activity\":7,\"description\":null,"
                        + "\"begin\":\"2026-11-10T09:00:00+0100\",\"end\":\"2026-11-10T10:00:00+0100\"}");
        Map<String, Object> args = defaultArgs();
        args.remove("description");

        call(args, cancel());

        oneOf(0, "project");
    }

    @Test
    @DisplayName("AC-71: Single visible project is inferred")
    void ac71_singleVisibleProjectIsInferred() {
        kimaiReturnsProjects("[{\"id\":12,\"name\":\"Website Relaunch\",\"parentTitle\":\"ACME\"}]");

        call(defaultArgs(), cancel());

        assertEquals(ACTIVITY_MESSAGE, message(0), "The first elicitation request must be the activity prompt");
    }

    @Test
    @DisplayName("AC-72: Single visible activity after a picked project is written directly")
    void ac72_singleVisibleActivityAfterAPickedProjectIsWrittenDirectly() {
        kimaiReturnsActivities(12, "[{\"id\":7,\"name\":\"Development\"}]");

        ToolResult result = call(defaultArgs(), accept("project", "12"));

        assertEquals(1, elicitations.size(), "No second elicitation request expected: " + elicitations);
        assertSinglePostWithDefaultBody();
        assertSuccess(result, "Created timesheet 4711 on 2026-11-03 09:00-12:30 (3.5 h), "
                + "project \"Website Relaunch (ACME)\", activity \"Development\" (only option).");
    }

    @Test
    @DisplayName("AC-73: Fully inferred entry needs no elicitation capability")
    void ac73_fullyInferredEntryNeedsNoElicitationCapability() {
        ToolResult result = callWithoutElicitation(defaultArgsWithHints("relaunch", "development"));

        assertSinglePostWithDefaultBody();
        assertFalse(result.isError(), "Expected isError: false but got: " + result);
    }

    // ---------------------------------------------------------------- helpers

    /** The project {@code oneOf} entries of AC-10. */
    private static JsonArray projectOptionsOfAc10() {
        return new JsonArray()
                .add(option("12", "Website Relaunch (ACME)"))
                .add(option("13", "Website Relaunch (Globex)"));
    }
}
