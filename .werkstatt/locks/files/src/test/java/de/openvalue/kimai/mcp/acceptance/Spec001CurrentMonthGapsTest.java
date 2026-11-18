package de.openvalue.kimai.mcp.acceptance;

import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Acceptance tests for spec 001 with the default configuration: daily target 8, holiday
 * state not set, Kimai URL and API token set.
 */
@QuarkusTest
@WithTestResource(Spec001WireMockResource.class)
class Spec001CurrentMonthGapsTest extends Spec001AcceptanceSupport {

    @Test
    @DisplayName("AC-1: No entries – every workday is a gap")
    void ac01_noEntriesEveryWorkdayIsAGap() {
        kimaiReturns();

        JsonObject result = callTool().json();

        assertEquals("2026-11-01", result.getString("from"));
        assertEquals("2026-11-17", result.getString("to"));
        List<String> expectedDates = List.of(
                "2026-11-02", "2026-11-03", "2026-11-04", "2026-11-05", "2026-11-06",
                "2026-11-09", "2026-11-10", "2026-11-11", "2026-11-12", "2026-11-13",
                "2026-11-16", "2026-11-17");
        assertEquals(expectedDates, gapDates(result));
        for (String date : expectedDates) {
            assertGap(result, date, 0.0, 8.0);
        }
        assertEquals(96.0, result.getDouble("totalMissingHours"), DELTA);
    }

    @Test
    @DisplayName("AC-2: Partially tracked day")
    void ac02_partiallyTrackedDay() {
        kimaiReturns(
                timesheet("2026-11-03T09:00:00+0100", "2026-11-03T12:00:00+0100"),
                timesheet("2026-11-03T13:00:00+0100", "2026-11-03T16:30:00+0100"));

        JsonObject result = callTool().json();

        assertGap(result, "2026-11-03", 6.5, 1.5);
    }

    @Test
    @DisplayName("AC-3: Day meeting or exceeding the target is not a gap")
    void ac03_dayMeetingOrExceedingTargetIsNotAGap() {
        kimaiReturns(
                timesheet("2026-11-04T08:00:00+0100", "2026-11-04T16:00:00+0100"),
                timesheet("2026-11-05T08:00:00+0100", "2026-11-05T17:00:00+0100"));

        JsonObject result = callTool().json();

        assertNoGap(result, "2026-11-04");
        assertNoGap(result, "2026-11-05");
    }

    @Test
    @DisplayName("AC-4: Weekends are ignored")
    void ac04_weekendsAreIgnored() {
        kimaiReturns(timesheet("2026-11-07T10:00:00+0100", "2026-11-07T12:00:00+0100"));

        JsonObject result = callTool().json();

        assertNoGap(result, "2026-11-07");
        assertNoGap(result, "2026-11-08");
        assertEquals(0.0, gap(result, "2026-11-06").getDouble("trackedHours"), DELTA);
        assertEquals(0.0, gap(result, "2026-11-09").getDouble("trackedHours"), DELTA);
    }

    @Test
    @DisplayName("AC-5: Today is not checked")
    void ac05_todayIsNotChecked() {
        kimaiReturns(timesheet("2026-11-18T08:00:00+0100", "2026-11-18T09:00:00+0100"));

        JsonObject result = callTool().json();

        assertEquals("2026-11-17", result.getString("to"));
        assertNoGap(result, "2026-11-18");
    }

    @Test
    @DisplayName("AC-6: Entry crossing midnight is split")
    void ac06_entryCrossingMidnightIsSplit() {
        kimaiReturns(
                timesheet("2026-11-03T22:00:00+0100", "2026-11-04T02:00:00+0100"),
                timesheet("2026-11-04T08:00:00+0100", "2026-11-04T14:00:00+0100"));

        JsonObject result = callTool().json();

        assertGap(result, "2026-11-03", 2.0, 6.0);
        assertNoGap(result, "2026-11-04");
    }

    @Test
    @DisplayName("AC-7: Running entry is ignored but reported")
    void ac07_runningEntryIsIgnoredButReported() {
        kimaiReturns(runningTimesheet("2026-11-17T09:00:00+0100"));

        JsonObject result = callTool().json();

        assertGap(result, "2026-11-17", 0.0, 8.0);
        assertEquals(Boolean.TRUE, result.getBoolean("runningEntry"));
    }

    @Test
    @DisplayName("AC-8: No running entry")
    void ac08_noRunningEntry() {
        kimaiReturns(timesheet("2026-11-03T09:00:00+0100", "2026-11-03T12:00:00+0100"));

        JsonObject result = callTool().json();

        assertEquals(Boolean.FALSE, result.getBoolean("runningEntry"));
    }

    @Test
    @DisplayName("AC-9: Public holiday is not a gap")
    void ac09_publicHolidayIsNotAGap() {
        today(LocalDateTime.of(2026, 6, 10, 10, 0));
        kimaiReturns();
        holidaysRespond(200,
                "{\"status\":\"success\",\"feiertage\":[{\"date\":\"2026-06-04\",\"fname\":\"Fronleichnam\"}]}");

        JsonObject result = callTool().json();

        assertNoGap(result, "2026-06-04");
        JsonArray holidays = result.getJsonArray("holidays");
        assertEquals(1, holidays.size(), "holidays: " + holidays);
        assertEquals("2026-06-04", holidays.getJsonObject(0).getString("date"));
        assertEquals("Fronleichnam", holidays.getJsonObject(0).getString("name"));
    }

    @Test
    @DisplayName("AC-10: Holiday API failure falls back to weekdays with warning")
    void ac10_holidayApiFailureFallsBackToWeekdaysWithWarning() {
        today(LocalDateTime.of(2026, 6, 10, 10, 0));
        kimaiReturns();
        holidaysRespond(500, "{\"error\":\"internal\"}");

        JsonObject result = callTool().json();

        assertGap(result, "2026-06-04", 0.0, 8.0);
        assertTrue(result.getJsonArray("holidays").isEmpty(), "holidays must be empty");
        assertEquals(
                new JsonArray().add("Public holidays could not be determined; all weekdays were treated as workdays."),
                result.getJsonArray("warnings"));
    }

    @Test
    @DisplayName("AC-11: Holiday API is queried for the default state")
    void ac11_holidayApiIsQueriedForDefaultState() {
        callTool().json();

        holidayApi.verify(getRequestedFor(anyUrl())
                .withQueryParam("years", equalTo("2026"))
                .withQueryParam("states", equalTo("nw")));
    }

    @Test
    @DisplayName("AC-15: Rounding")
    void ac15_rounding() {
        kimaiReturns(timesheet("2026-11-03T09:00:00+0100", "2026-11-03T09:20:00+0100"));

        JsonObject result = callTool().json();

        assertGap(result, "2026-11-03", 0.33, 7.67);
    }

    @Test
    @DisplayName("AC-16: All result pages are read")
    void ac16_allResultPagesAreRead() {
        kimai.resetAll();
        kimaiReturnsPage(1, 2, timesheet("2026-11-03T08:00:00+0100", "2026-11-03T16:00:00+0100"));
        kimaiReturnsPage(2, 2, timesheet("2026-11-04T08:00:00+0100", "2026-11-04T16:00:00+0100"));

        JsonObject result = callTool().json();

        assertNoGap(result, "2026-11-03");
        assertNoGap(result, "2026-11-04");
    }

    @Test
    @DisplayName("AC-17: Kimai request carries token and period")
    void ac17_kimaiRequestCarriesTokenAndPeriod() {
        callTool().json();

        kimai.verify(getRequestedFor(urlPathEqualTo("/api/timesheets"))
                .withHeader("Authorization", equalTo("Bearer " + Spec001WireMockResource.API_TOKEN))
                .withQueryParam("begin", equalTo("2026-10-31T00:00:00"))
                .withQueryParam("end", equalTo("2026-11-18T00:00:00")));
    }

    @Test
    @DisplayName("AC-18: First day of the month")
    void ac18_firstDayOfTheMonth() {
        today(LocalDateTime.of(2026, 12, 1, 10, 0));

        JsonObject result = callTool().json();

        assertEquals("2026-12-01", result.getString("from"));
        assertTrue(result.containsKey("to"), "to must be present with value null");
        assertNull(result.getValue("to"));
        assertTrue(result.getJsonArray("gaps").isEmpty(), "gaps must be empty");
        assertEquals(0.0, result.getDouble("totalMissingHours"), DELTA);
        assertTrue(kimai.getAllServeEvents().isEmpty(), "Kimai must not receive a request");
        assertTrue(holidayApi.getAllServeEvents().isEmpty(), "Holiday API must not receive a request");
    }

    @Test
    @DisplayName("AC-20: Rejected token does not leak")
    void ac20_rejectedTokenDoesNotLeak() {
        kimaiResponds(401);

        ToolResult result = callTool();

        assertTrue(result.isError(), "Expected isError: true");
        assertEquals("Kimai rejected the API token (HTTP 401).", result.text());
        assertFalse(result.text().contains(Spec001WireMockResource.API_TOKEN));
    }

    @Test
    @DisplayName("AC-21: Kimai server error")
    void ac21_kimaiServerError() {
        kimaiResponds(503);

        ToolResult result = callTool();

        assertTrue(result.isError(), "Expected isError: true");
        assertEquals("Kimai request failed: HTTP 503.", result.text());
    }

    @Test
    @DisplayName("AC-22: Entry starting before the 1st is split")
    void ac22_entryStartingBeforeTheFirstIsSplit() {
        today(LocalDateTime.of(2026, 6, 10, 10, 0));
        kimaiReturns(timesheet("2026-05-31T22:00:00+0200", "2026-06-01T02:00:00+0200"));

        ToolResult toolResult = callTool();
        JsonObject result = toolResult.json();

        assertGap(result, "2026-06-01", 2.0, 6.0);
        assertFalse(toolResult.text().contains("2026-05-31"), "2026-05-31 must not appear in the output");
    }
}
