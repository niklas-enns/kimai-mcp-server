package de.openvalue.kimai.mcp.acceptance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.vertx.core.json.JsonObject;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Acceptance tests for spec 002, revision of 2026-12-01: the grace window at the start of a
 * month (allowed period) and the recent query (the 10 latest timesheets that have ended by
 * now) used for the project order and history inference. Same defaults as
 * {@link Spec002CreateTimesheetEntryTest}.
 */
@QuarkusTest
@WithTestResource(Spec002WireMockResource.class)
class Spec002GraceWindowAndRecentEntriesTest extends Spec002AcceptanceSupport {

    @Test
    @DisplayName("AC-78: Recent query asks for the 10 latest timesheets")
    void ac78_recentQueryAsksForThe10LatestTimesheets() {
        call(defaultArgs(), cancel());

        Map<String, List<String>> expected = Map.of(
                "end", List.of("2026-11-18T10:00:00"),
                "state", List.of("2"),
                "orderBy", List.of("begin"),
                "order", List.of("DESC"),
                "size", List.of("10"),
                "page", List.of("1"));
        List<Map<String, List<String>>> queries = timesheetGetQueries();
        assertTrue(queries.contains(expected),
                "Expected a GET /api/timesheets with exactly the query parameters " + expected + ", but got: "
                        + queries);
    }

    @Test
    @DisplayName("AC-79: Last day of the previous month is allowed in the grace window")
    void ac79_lastDayOfThePreviousMonthIsAllowedInTheGraceWindow() {
        now(LocalDateTime.of(2026, 12, 2, 10, 0));

        call(defaultArgsWith("date", "2026-11-30"), userAccepts());

        JsonObject body = singlePostBody();
        assertEquals("2026-11-30T09:00:00", body.getValue("begin"), "begin in " + body);
        assertEquals("2026-11-30T12:30:00", body.getValue("end"), "end in " + body);
    }

    @Test
    @DisplayName("AC-80: Third-to-last day of the previous month is allowed on the 3rd")
    void ac80_thirdToLastDayOfThePreviousMonthIsAllowedOnThe3rd() {
        now(LocalDateTime.of(2026, 12, 3, 10, 0));

        call(defaultArgsWith("date", "2026-11-28"), userAccepts());

        assertEquals(1, timesheetPosts().size(), "Expected exactly one POST /api/timesheets");
    }

    @Test
    @DisplayName("AC-81: Earlier days of the previous month are rejected in the grace window")
    void ac81_earlierDaysOfThePreviousMonthAreRejectedInTheGraceWindow() {
        now(LocalDateTime.of(2026, 12, 2, 10, 0));

        ToolResult result = call(defaultArgsWith("date", "2026-11-27"), cancel());

        assertError(result, "Entries can only be created from 2026-11-28 up to now.");
        assertNoKimaiRequest();
    }

    @Test
    @DisplayName("AC-82: Previous month is rejected after the grace window")
    void ac82_previousMonthIsRejectedAfterTheGraceWindow() {
        now(LocalDateTime.of(2026, 12, 4, 8, 0));

        ToolResult result = call(defaultArgsWith("date", "2026-11-30"), cancel());

        assertError(result, "Entries can only be created from 2026-12-01 up to now.");
        assertNoKimaiRequest();
    }

    @Test
    @DisplayName("AC-83: Grace window in a leap-year February")
    void ac83_graceWindowInALeapYearFebruary() {
        now(LocalDateTime.of(2028, 3, 1, 10, 0));

        call(defaultArgsWith("date", "2028-02-27"), userAccepts());

        JsonObject body = singlePostBody();
        assertEquals("2028-02-27T09:00:00", body.getValue("begin"), "begin in " + body);
    }

    @Test
    @DisplayName("AC-84: Grace window in a common-year February")
    void ac84_graceWindowInACommonYearFebruary() {
        now(LocalDateTime.of(2027, 3, 1, 10, 0));

        ToolResult result = call(defaultArgsWith("date", "2027-02-25"), cancel());

        assertError(result, "Entries can only be created from 2027-02-26 up to now.");
        assertNoKimaiRequest();
    }

    @Test
    @DisplayName("AC-85: Earlier entries from the previous month are used for inference")
    void ac85_earlierEntriesFromThePreviousMonthAreUsedForInference() {
        now(LocalDateTime.of(2026, 12, 1, 10, 0));
        kimaiReturnsForRecentQueryAt("2026-12-01T10:00:00", HISTORY_12_7);
        Map<String, Object> args = defaultArgs();
        args.put("date", "2026-12-01");
        args.put("begin", "08:00");
        args.put("end", "09:00");
        args.put("description", "Fix login bug");

        ToolResult result = call(args);

        assertNoElicitation();
        JsonObject body = singlePostBody();
        assertEquals(12, ((Number) body.getValue("project")).intValue(), "project in " + body);
        assertEquals(7, ((Number) body.getValue("activity")).intValue(), "activity in " + body);
        assertSuccess(result, "Created timesheet 4711 on 2026-12-01 08:00-09:00 (1.0 h), "
                + "project \"Website Relaunch (ACME)\" (inferred from earlier entries), "
                + "activity \"Development\" (inferred from earlier entries).");
    }

    @Test
    @DisplayName("AC-86: Entries ending after now are ignored for inference")
    void ac86_entriesEndingAfterNowAreIgnoredForInference() {
        kimaiReturnsForRecentQuery(
                "{\"id\":3,\"project\":20,\"activity\":8,\"description\":\"Fix login bug\","
                        + "\"begin\":\"2026-11-18T09:00:00+0100\",\"end\":\"2026-11-18T11:00:00+0100\"}",
                HISTORY_12_7[0], HISTORY_12_7[1]);

        ToolResult result = call(defaultArgs());

        assertNoElicitation();
        assertSinglePostWithDefaultBody();
        assertSuccess(result, RESULT_OF_AC_64);
    }

    @Test
    @DisplayName("AC-87: Running entries are ignored for inference")
    void ac87_runningEntriesAreIgnoredForInference() {
        kimaiReturnsForRecentQuery(
                "{\"id\":4,\"project\":20,\"activity\":8,\"description\":\"Fix login bug\","
                        + "\"begin\":\"2026-11-18T08:00:00+0100\",\"end\":null}",
                HISTORY_12_7[0], HISTORY_12_7[1]);

        ToolResult result = call(defaultArgs());

        assertNoElicitation();
        assertSinglePostWithDefaultBody();
        assertSuccess(result, RESULT_OF_AC_64);
    }

    @Test
    @DisplayName("AC-88: Entries ending after now don't affect the project order")
    void ac88_entriesEndingAfterNowDoNotAffectTheProjectOrder() {
        kimaiReturnsProjects(PROJECTS_OF_AC_9);
        kimaiReturnsForRecentQuery(
                "{\"id\":3,\"project\":40,\"activity\":7,\"description\":null,"
                        + "\"begin\":\"2026-11-18T09:00:00+0100\",\"end\":\"2026-11-18T11:00:00+0100\"}",
                "{\"id\":2,\"project\":20,\"activity\":7,\"description\":null,"
                        + "\"begin\":\"2026-11-12T09:00:00+0100\",\"end\":\"2026-11-12T10:00:00+0100\"}");

        call(defaultArgs(), cancel());

        // Guard for the Given: the order below equals the plain alphabetical order, so the
        // test is only meaningful if the stubbed recent query was actually made.
        kimai.verify(com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor(
                        com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo("/api/timesheets"))
                .withQueryParam("begin", com.github.tomakehurst.wiremock.client.WireMock.absent())
                .withQueryParam("end", com.github.tomakehurst.wiremock.client.WireMock.equalTo(DEFAULT_NOW))
                .withQueryParam("state", com.github.tomakehurst.wiremock.client.WireMock.equalTo("2"))
                .withQueryParam("size", com.github.tomakehurst.wiremock.client.WireMock.equalTo("10")));
        assertEquals(List.of("20", "40", "12", "30"), oneOfConsts(0, "project"));
    }
}
