package de.openvalue.kimai.mcp.acceptance;

import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.tomakehurst.wiremock.stubbing.ServeEvent;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Acceptance tests for spec 003 with the default configuration: daily target 8, holiday
 * state not set, Kimai URL and API token set. Today is Wednesday 2026-12-02 10:00 unless a
 * test says otherwise.
 */
@QuarkusTest
@WithTestResource(Spec003WireMockResource.class)
class Spec003PreviousMonthGapsTest extends Spec003AcceptanceSupport {

    private static final List<String> NOVEMBER_WORKDAYS = List.of(
            "2026-11-02", "2026-11-03", "2026-11-04", "2026-11-05", "2026-11-06",
            "2026-11-09", "2026-11-10", "2026-11-11", "2026-11-12", "2026-11-13",
            "2026-11-16", "2026-11-17", "2026-11-18", "2026-11-19", "2026-11-20",
            "2026-11-23", "2026-11-24", "2026-11-25", "2026-11-26", "2026-11-27",
            "2026-11-30");

    @Test
    @DisplayName("AC-1: No entries – every workday of the previous month is a gap")
    void ac01_noEntriesEveryWorkdayOfThePreviousMonthIsAGap() {
        kimaiReturns();

        JsonObject result = callTool().json();

        assertEquals("2026-11-01", result.getString("from"));
        assertEquals("2026-11-30", result.getString("to"));
        assertEquals(NOVEMBER_WORKDAYS, gapDates(result));
        for (String date : NOVEMBER_WORKDAYS) {
            assertGap(result, date, 0.0, 8.0);
        }
        assertEquals(168.0, result.getDouble("totalMissingHours"), DELTA);
    }

    @Test
    @DisplayName("AC-2: Only gaps in the allowed period are bookable")
    void ac02_onlyGapsInTheAllowedPeriodAreBookable() {
        kimaiReturns();

        JsonObject result = callTool().json();

        assertBookable(result, "2026-11-30", true);
        assertBookable(result, "2026-11-27", false);
        for (String date : gapDates(result)) {
            if (!"2026-11-30".equals(date)) {
                assertBookable(result, date, false);
            }
        }
        assertEquals(8.0, result.getDouble("bookableMissingHours"), DELTA);
    }

    @Test
    @DisplayName("AC-3: Several bookable gaps on the 3rd")
    void ac03_severalBookableGapsOnThe3rd() {
        today(LocalDateTime.of(2026, 11, 3, 10, 0));
        kimaiReturns(timesheet("2026-10-29T09:00:00+0100", "2026-10-29T14:00:00+0100"));

        JsonObject result = callTool().json();

        assertEquals("2026-10-01", result.getString("from"));
        assertEquals("2026-10-31", result.getString("to"));
        assertGap(result, "2026-10-29", 5.0, 3.0, true);
        assertGap(result, "2026-10-30", 0.0, 8.0, true);
        assertGap(result, "2026-10-28", 0.0, 8.0, false);
        assertEquals(11.0, result.getDouble("bookableMissingHours"), DELTA);
    }

    @Test
    @DisplayName("AC-4: Nothing bookable after the grace window")
    void ac04_nothingBookableAfterTheGraceWindow() {
        today(LocalDateTime.of(2026, 12, 15, 10, 0));
        kimaiReturns();

        JsonObject result = callTool().json();

        assertEquals("2026-11-01", result.getString("from"));
        assertEquals("2026-11-30", result.getString("to"));
        assertBookable(result, "2026-11-30", false);
        for (String date : gapDates(result)) {
            assertBookable(result, date, false);
        }
        assertEquals(0.0, result.getDouble("bookableMissingHours"), DELTA);
        assertEquals(168.0, result.getDouble("totalMissingHours"), DELTA);
    }

    @Test
    @DisplayName("AC-5: Previous month is checked on the 1st")
    void ac05_previousMonthIsCheckedOnThe1st() {
        today(LocalDateTime.of(2026, 12, 1, 10, 0));
        kimaiReturns();

        JsonObject result = callTool().json();

        assertEquals("2026-11-30", result.getString("to"));
        assertBookable(result, "2026-11-30", true);
        assertBookable(result, "2026-11-27", false);
    }

    @Test
    @DisplayName("AC-6: Partially tracked day")
    void ac06_partiallyTrackedDay() {
        kimaiReturns(
                timesheet("2026-11-03T09:00:00+0100", "2026-11-03T12:00:00+0100"),
                timesheet("2026-11-03T13:00:00+0100", "2026-11-03T16:30:00+0100"));

        JsonObject result = callTool().json();

        assertGap(result, "2026-11-03", 6.5, 1.5, false);
    }

    @Test
    @DisplayName("AC-7: Day meeting or exceeding the target is not a gap")
    void ac07_dayMeetingOrExceedingTheTargetIsNotAGap() {
        kimaiReturns(
                timesheet("2026-11-04T08:00:00+0100", "2026-11-04T16:00:00+0100"),
                timesheet("2026-11-05T08:00:00+0100", "2026-11-05T17:00:00+0100"));

        JsonObject result = callTool().json();

        assertNoGap(result, "2026-11-04");
        assertNoGap(result, "2026-11-05");
    }

    @Test
    @DisplayName("AC-8: Entry crossing into the current month is split")
    void ac08_entryCrossingIntoTheCurrentMonthIsSplit() {
        kimaiReturns(timesheet("2026-11-30T22:00:00+0100", "2026-12-01T02:00:00+0100"));

        ToolResult toolResult = callTool();
        JsonObject result = toolResult.json();

        assertGap(result, "2026-11-30", 2.0, 6.0, true);
        assertNoGap(result, "2026-12-01");
        assertFalse(toolResult.text().contains("2026-12-01"), "2026-12-01 must not appear in the output");
    }

    @Test
    @DisplayName("AC-9: Entry starting before the previous month is split")
    void ac09_entryStartingBeforeThePreviousMonthIsSplit() {
        today(LocalDateTime.of(2027, 1, 4, 10, 0));
        kimaiReturns(timesheet("2026-11-30T22:00:00+0100", "2026-12-01T02:00:00+0100"));

        ToolResult toolResult = callTool();
        JsonObject result = toolResult.json();

        assertEquals("2026-12-01", result.getString("from"));
        assertEquals("2026-12-31", result.getString("to"));
        assertGap(result, "2026-12-01", 2.0, 6.0, false);
        assertNoGap(result, "2026-11-30");
        assertFalse(toolResult.text().contains("2026-11-30"), "2026-11-30 must not appear in the output");
    }

    @Test
    @DisplayName("AC-10: Kimai request carries token and period")
    void ac10_kimaiRequestCarriesTokenAndPeriod() {
        kimaiReturns();

        callTool().json();

        kimai.verify(getRequestedFor(urlPathEqualTo("/api/timesheets"))
                .withHeader("Authorization", equalTo("Bearer " + Spec003WireMockResource.API_TOKEN))
                .withQueryParam("begin", equalTo("2026-10-31T00:00:00"))
                .withQueryParam("end", equalTo("2026-12-01T00:00:00")));
    }

    @Test
    @DisplayName("AC-11: Kimai period across the year boundary")
    void ac11_kimaiPeriodAcrossTheYearBoundary() {
        today(LocalDateTime.of(2027, 1, 4, 10, 0));

        callTool().json();

        kimai.verify(getRequestedFor(urlPathEqualTo("/api/timesheets"))
                .withQueryParam("begin", equalTo("2026-11-30T00:00:00"))
                .withQueryParam("end", equalTo("2027-01-01T00:00:00")));
    }

    @Test
    @DisplayName("AC-12: Holidays are fetched for the previous month's year")
    void ac12_holidaysAreFetchedForThePreviousMonthsYear() {
        today(LocalDateTime.of(2027, 1, 4, 10, 0));

        callTool().json();

        holidayApi.verify(getRequestedFor(anyUrl())
                .withQueryParam("years", equalTo("2026"))
                .withQueryParam("states", equalTo("nw")));
    }

    @Test
    @DisplayName("AC-14: Public holiday in the previous month is not a gap")
    void ac14_publicHolidayInThePreviousMonthIsNotAGap() {
        today(LocalDateTime.of(2027, 1, 4, 10, 0));
        kimaiReturns();
        holidaysRespond(200, "{\"status\":\"success\",\"feiertage\":["
                + "{\"date\":\"2026-01-01\",\"fname\":\"Neujahr\"},"
                + "{\"date\":\"2026-12-25\",\"fname\":\"1. Weihnachtstag\"},"
                + "{\"date\":\"2026-12-26\",\"fname\":\"2. Weihnachtstag\"}]}");

        JsonObject result = callTool().json();

        assertNoGap(result, "2026-12-25");
        JsonArray holidays = result.getJsonArray("holidays");
        assertEquals(1, holidays.size(), "holidays: " + holidays);
        JsonObject holiday = holidays.getJsonObject(0);
        assertEquals(java.util.Set.of("date", "name"), holiday.fieldNames(), "holiday: " + holiday);
        assertEquals("2026-12-25", holiday.getString("date"));
        assertEquals("1. Weihnachtstag", holiday.getString("name"));
    }

    @Test
    @DisplayName("AC-15: Holiday API failure falls back to weekdays with warning")
    void ac15_holidayApiFailureFallsBackToWeekdaysWithWarning() {
        today(LocalDateTime.of(2027, 1, 4, 10, 0));
        kimaiReturns();
        holidaysRespond(500, "{\"error\":\"internal\"}");

        JsonObject result = callTool().json();

        assertGap(result, "2026-12-25", 0.0, 8.0, false);
        assertTrue(result.getJsonArray("holidays").isEmpty(), "holidays must be empty");
        assertEquals(
                new JsonArray().add("Public holidays could not be determined; all weekdays were treated as workdays."),
                result.getJsonArray("warnings"));
    }

    @Test
    @DisplayName("AC-16: Running entry is ignored but reported")
    void ac16_runningEntryIsIgnoredButReported() {
        kimaiReturns(runningTimesheet("2026-11-27T09:00:00+0100"));

        JsonObject result = callTool().json();

        assertGap(result, "2026-11-27", 0.0, 8.0, false);
        assertEquals(Boolean.TRUE, result.getBoolean("runningEntry"));
    }

    @Test
    @DisplayName("AC-17: No running entry")
    void ac17_noRunningEntry() {
        kimaiReturns(timesheet("2026-11-03T09:00:00+0100", "2026-11-03T12:00:00+0100"));

        JsonObject result = callTool().json();

        assertEquals(Boolean.FALSE, result.getBoolean("runningEntry"));
    }

    @Test
    @DisplayName("AC-20: Rounding")
    void ac20_rounding() {
        kimaiReturns(timesheet("2026-11-30T09:00:00+0100", "2026-11-30T09:20:00+0100"));

        JsonObject result = callTool().json();

        assertGap(result, "2026-11-30", 0.33, 7.67, true);
        assertEquals(7.67, result.getDouble("bookableMissingHours"), DELTA);
    }

    @Test
    @DisplayName("AC-21: All result pages are read")
    void ac21_allResultPagesAreRead() {
        kimai.resetAll();
        kimaiReturnsPage(1, 2, timesheet("2026-11-03T08:00:00+0100", "2026-11-03T16:00:00+0100"));
        kimaiReturnsPage(2, 2, timesheet("2026-11-04T08:00:00+0100", "2026-11-04T16:00:00+0100"));

        JsonObject result = callTool().json();

        assertNoGap(result, "2026-11-03");
        assertNoGap(result, "2026-11-04");
    }

    @Test
    @DisplayName("AC-23: Rejected token does not leak")
    void ac23_rejectedTokenDoesNotLeak() {
        kimaiResponds(401);

        ToolResult result = callTool();

        assertTrue(result.isError(), "Expected isError: true");
        assertEquals("Kimai rejected the API token (HTTP 401).", result.text());
        assertFalse(result.text().contains(Spec003WireMockResource.API_TOKEN), "Token must not leak");
    }

    @Test
    @DisplayName("AC-24: Kimai server error")
    void ac24_kimaiServerError() {
        kimaiResponds(503);

        ToolResult result = callTool();

        assertTrue(result.isError(), "Expected isError: true");
        assertEquals("Kimai request failed: HTTP 503.", result.text());
    }

    @Test
    @DisplayName("AC-25: Tool only reads")
    void ac25_toolOnlyReads() {
        // Setup of AC-6.
        kimaiReturns(
                timesheet("2026-11-03T09:00:00+0100", "2026-11-03T12:00:00+0100"),
                timesheet("2026-11-03T13:00:00+0100", "2026-11-03T16:30:00+0100"));

        callTool().json();

        List<ServeEvent> events = kimai.getAllServeEvents();
        assertFalse(events.isEmpty(), "Kimai must receive at least one request");
        List<ServeEvent> nonGet = events.stream()
                .filter(e -> !"GET".equals(e.getRequest().getMethod().getName()))
                .toList();
        assertTrue(nonGet.isEmpty(), "Every Kimai request must use GET, but got: " + nonGet);
    }

    @Test
    @DisplayName("AC-26: Tool has no arguments")
    void ac26_toolHasNoArguments() {
        JsonArray tools = listTools().getJsonArray("tools");
        JsonObject previousMonthTool = null;
        boolean currentMonthToolListed = false;
        for (int i = 0; i < tools.size(); i++) {
            JsonObject tool = tools.getJsonObject(i);
            if (TOOL.equals(tool.getString("name"))) {
                previousMonthTool = tool;
            }
            if ("summarize_current_month_gaps".equals(tool.getString("name"))) {
                currentMonthToolListed = true;
            }
        }
        assertNotNull(previousMonthTool, "Tool " + TOOL + " must be listed, tools: " + tools);
        JsonObject properties = previousMonthTool.getJsonObject("inputSchema", new JsonObject())
                .getJsonObject("properties", new JsonObject());
        assertTrue(properties.isEmpty(), "Tool must have no arguments: " + previousMonthTool);
        assertTrue(currentMonthToolListed, "summarize_current_month_gaps must still be listed, tools: " + tools);
    }
}
