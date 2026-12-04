package de.openvalue.kimai.mcp.acceptance;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.tomakehurst.wiremock.stubbing.ServeEvent;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Acceptance tests for spec 004 with the default configuration: Kimai URL and API token
 * ({@code secret-token}) set. Now is Wednesday 2026-11-18 10:00 in Europe/Berlin unless a
 * test says otherwise.
 */
@QuarkusTest
@WithTestResource(Spec004WireMockResource.class)
class Spec004DayTimesheetsTest extends Spec004AcceptanceSupport {

    private static final Set<String> ENTRY_FIELDS =
            Set.of("id", "begin", "end", "hours", "project", "activity", "description");

    /** Asserts that an output entry has exactly the given fields and values. */
    private static void assertEntry(JsonObject entry, long id, String begin, String end, double hours,
            String project, String activity, String description) {
        assertEquals(ENTRY_FIELDS, entry.fieldNames(), "fields of entry " + entry);
        assertEquals(Long.valueOf(id), entry.getLong("id"), "id of " + entry);
        assertEquals(begin, entry.getString("begin"), "begin of " + entry);
        assertEquals(end, entry.getString("end"), "end of " + entry);
        assertNotNull(entry.getValue("hours"), "hours of " + entry);
        assertEquals(hours, entry.getDouble("hours"), DELTA, "hours of " + entry);
        assertEquals(project, entry.getString("project"), "project of " + entry);
        assertEquals(activity, entry.getString("activity"), "activity of " + entry);
        assertEquals(description, entry.getString("description"), "description of " + entry);
    }

    private static void assertExplicitNull(JsonObject object, String key) {
        assertTrue(object.containsKey(key), key + " must be present (as null) in " + object);
        assertNull(object.getValue(key), key + " must be null in " + object);
    }

    @Test
    @DisplayName("AC-1: Entries of a past day")
    void ac01_entriesOfAPastDay() {
        kimaiReturns(
                timesheet(501, "2026-11-03T13:00:00+0100", "2026-11-03T16:30:00+0100", P20, A8, null),
                timesheet(500, "2026-11-03T09:00:00+0100", "2026-11-03T12:00:00+0100", P12, A7, "Fix login bug"));

        ToolResult toolResult = callToolForDate("2026-11-03");

        assertFalse(toolResult.isError(), "Expected isError: false, got: " + toolResult.text());
        JsonObject result = toolResult.json();
        assertEquals("2026-11-03", result.getString("date"));
        assertEquals(6.5, result.getDouble("totalHours"), DELTA);
        assertEquals(Boolean.FALSE, result.getBoolean("runningEntry"));
        JsonArray entries = result.getJsonArray("entries");
        assertNotNull(entries, "entries in " + result);
        assertEquals(2, entries.size(), "entries: " + entries);
        assertEntry(entries.getJsonObject(0), 500, "2026-11-03T09:00", "2026-11-03T12:00", 3.0,
                "Website Relaunch (ACME)", "Development", "Fix login bug");
        assertEntry(entries.getJsonObject(1), 501, "2026-11-03T13:00", "2026-11-03T16:30", 3.5,
                "Accounting (Internal)", "Meetings", null);
        assertExplicitNull(entries.getJsonObject(1), "description");
    }

    @Test
    @DisplayName("AC-2: Kimai request carries token, surrounding days and full flag")
    void ac02_kimaiRequestCarriesTokenSurroundingDaysAndFullFlag() {
        kimaiReturns();

        callToolForDate("2026-11-03");

        kimai.verify(getRequestedFor(urlPathEqualTo("/api/timesheets"))
                .withHeader("Authorization", equalTo("Bearer " + Spec004WireMockResource.API_TOKEN))
                .withQueryParam("begin", equalTo("2026-11-02T00:00:00"))
                .withQueryParam("end", equalTo("2026-11-04T00:00:00"))
                .withQueryParam("full", equalTo("true")));
    }

    @Test
    @DisplayName("AC-3: Date defaults to today")
    void ac03_dateDefaultsToToday() {
        kimaiReturns();

        JsonObject result = callTool().json();

        assertEquals("2026-11-18", result.getString("date"));
        kimai.verify(getRequestedFor(urlPathEqualTo("/api/timesheets"))
                .withQueryParam("begin", equalTo("2026-11-17T00:00:00"))
                .withQueryParam("end", equalTo("2026-11-19T00:00:00")));
    }

    @Test
    @DisplayName("AC-4: Blank date means today")
    void ac04_blankDateMeansToday() {
        kimaiReturns();

        JsonObject result = callToolForDate("  ").json();

        assertEquals("2026-11-18", result.getString("date"));
    }

    @Test
    @DisplayName("AC-5: Day without entries")
    void ac05_dayWithoutEntries() {
        kimaiReturns();

        ToolResult toolResult = callToolForDate("2026-11-07");

        assertFalse(toolResult.isError(), "Expected isError: false, got: " + toolResult.text());
        JsonObject result = toolResult.json();
        assertNotNull(result.getJsonArray("entries"), "entries in " + result);
        assertTrue(result.getJsonArray("entries").isEmpty(), "entries must be empty: " + result);
        assertEquals(0.0, result.getDouble("totalHours"), DELTA);
        assertEquals(Boolean.FALSE, result.getBoolean("runningEntry"));
    }

    @Test
    @DisplayName("AC-6: Future date is allowed")
    void ac06_futureDateIsAllowed() {
        kimaiReturns(timesheet(510, "2026-11-20T09:00:00+0100", "2026-11-20T10:00:00+0100"));

        ToolResult toolResult = callToolForDate("2026-11-20");

        assertFalse(toolResult.isError(), "Expected isError: false, got: " + toolResult.text());
        JsonObject result = toolResult.json();
        assertEquals(1.0, result.getDouble("totalHours"), DELTA);
        assertEquals(List.of(510L), entryIds(result));
    }

    @Test
    @DisplayName("AC-7: Entries of neighbouring days are not listed")
    void ac07_entriesOfNeighbouringDaysAreNotListed() {
        kimaiReturns(
                timesheet(520, "2026-11-02T09:00:00+0100", "2026-11-02T17:00:00+0100"),
                timesheet(521, "2026-11-03T09:00:00+0100", "2026-11-03T10:00:00+0100"),
                timesheet(522, "2026-11-04T09:00:00+0100", "2026-11-04T17:00:00+0100"));

        JsonObject result = callToolForDate("2026-11-03").json();

        assertEquals(List.of(521L), entryIds(result));
        assertEquals(1.0, result.getDouble("totalHours"), DELTA);
    }

    @Test
    @DisplayName("AC-8: Entry from the previous evening is listed with its day part")
    void ac08_entryFromThePreviousEveningIsListedWithItsDayPart() {
        kimaiReturns(timesheet(530, "2026-11-03T22:00:00+0100", "2026-11-04T02:00:00+0100"));

        JsonObject result = callToolForDate("2026-11-04").json();

        assertEquals(List.of(530L), entryIds(result));
        JsonObject entry = requireEntry(result, 530);
        assertEquals("2026-11-03T22:00", entry.getString("begin"));
        assertEquals("2026-11-04T02:00", entry.getString("end"));
        assertEquals(2.0, entry.getDouble("hours"), DELTA);
        assertEquals(2.0, result.getDouble("totalHours"), DELTA);
    }

    @Test
    @DisplayName("AC-9: Entry into the next day is listed with its day part")
    void ac09_entryIntoTheNextDayIsListedWithItsDayPart() {
        kimaiReturns(timesheet(530, "2026-11-03T22:00:00+0100", "2026-11-04T02:00:00+0100"));

        JsonObject result = callToolForDate("2026-11-03").json();

        assertEquals(List.of(530L), entryIds(result));
        JsonObject entry = requireEntry(result, 530);
        assertEquals("2026-11-03T22:00", entry.getString("begin"));
        assertEquals("2026-11-04T02:00", entry.getString("end"));
        assertEquals(2.0, entry.getDouble("hours"), DELTA);
    }

    @Test
    @DisplayName("AC-10: Entry ending exactly at midnight belongs to the previous day only")
    void ac10_entryEndingExactlyAtMidnightBelongsToThePreviousDayOnly() {
        kimaiReturns(timesheet(540, "2026-11-03T22:00:00+0100", "2026-11-04T00:00:00+0100"));

        JsonObject result = callToolForDate("2026-11-04").json();

        assertNotNull(result.getJsonArray("entries"), "entries in " + result);
        assertTrue(result.getJsonArray("entries").isEmpty(), "entries must be empty: " + result);
        assertEquals(0.0, result.getDouble("totalHours"), DELTA);
    }

    @Test
    @DisplayName("AC-11: Running entry is listed with 0 hours")
    void ac11_runningEntryIsListedWithZeroHours() {
        now(LocalDateTime.of(2026, 11, 18, 10, 0));
        kimaiReturns(
                runningTimesheet(550, "2026-11-18T08:00:00+0100"),
                timesheet(551, "2026-11-18T06:00:00+0100", "2026-11-18T07:30:00+0100"));

        JsonObject result = callTool().json();

        assertEquals(Boolean.TRUE, result.getBoolean("runningEntry"));
        assertEquals(1.5, result.getDouble("totalHours"), DELTA);
        assertEquals(List.of(551L, 550L), entryIds(result));
        JsonObject running = result.getJsonArray("entries").getJsonObject(1);
        assertEntry(running, 550, "2026-11-18T08:00", null, 0.0,
                "Website Relaunch (ACME)", "Development", null);
        assertExplicitNull(running, "end");
        assertExplicitNull(running, "description");
    }

    @Test
    @DisplayName("AC-12: Running entry from the previous day is listed")
    void ac12_runningEntryFromThePreviousDayIsListed() {
        kimaiReturns(runningTimesheet(560, "2026-11-17T22:00:00+0100"));

        JsonObject result = callTool().json();

        JsonObject entry = requireEntry(result, 560);
        assertExplicitNull(entry, "end");
        assertNotNull(entry.getValue("hours"), "hours of " + entry);
        assertEquals(0.0, entry.getDouble("hours"), DELTA);
        assertEquals(Boolean.TRUE, result.getBoolean("runningEntry"));
    }

    @Test
    @DisplayName("AC-13: Ties are sorted by id")
    void ac13_tiesAreSortedById() {
        kimaiReturns(
                timesheet(571, "2026-11-03T09:00:00+0100", "2026-11-03T10:00:00+0100"),
                timesheet(570, "2026-11-03T09:00:00+0100", "2026-11-03T09:30:00+0100"));

        JsonObject result = callToolForDate("2026-11-03").json();

        assertEquals(List.of(570L, 571L), entryIds(result));
    }

    @Test
    @DisplayName("AC-14: Rounding")
    void ac14_rounding() {
        kimaiReturns(
                timesheet(580, "2026-11-03T09:00:00+0100", "2026-11-03T09:20:00+0100"),
                timesheet(581, "2026-11-03T10:00:00+0100", "2026-11-03T10:20:00+0100"));

        JsonObject result = callToolForDate("2026-11-03").json();

        assertEquals(0.33, requireEntry(result, 580).getDouble("hours"), DELTA);
        assertEquals(0.33, requireEntry(result, 581).getDouble("hours"), DELTA);
        assertEquals(0.67, result.getDouble("totalHours"), DELTA);
    }

    @Test
    @DisplayName("AC-15: Real elapsed time on the DST end")
    void ac15_realElapsedTimeOnTheDstEnd() {
        now(LocalDateTime.of(2026, 10, 26, 10, 0));
        kimaiReturns(timesheet(590, "2026-10-25T01:00:00+0200", "2026-10-25T04:00:00+0100"));

        JsonObject result = callToolForDate("2026-10-25").json();

        JsonObject entry = requireEntry(result, 590);
        assertEquals("2026-10-25T01:00", entry.getString("begin"));
        assertEquals("2026-10-25T04:00", entry.getString("end"));
        assertEquals(4.0, entry.getDouble("hours"), DELTA);
    }

    @Test
    @DisplayName("AC-16: All result pages are read")
    void ac16_allResultPagesAreRead() {
        kimai.resetAll();
        kimaiReturnsPage(1, 2, timesheet(600, "2026-11-03T08:00:00+0100", "2026-11-03T12:00:00+0100"));
        kimaiReturnsPage(2, 2, timesheet(601, "2026-11-03T13:00:00+0100", "2026-11-03T17:00:00+0100"));

        JsonObject result = callToolForDate("2026-11-03").json();

        assertEquals(Set.of(600L, 601L), Set.copyOf(entryIds(result)));
        assertEquals(2, entryIds(result).size(), "entries: " + result.getJsonArray("entries"));
        assertEquals(8.0, result.getDouble("totalHours"), DELTA);
    }

    @Test
    @DisplayName("AC-17: Invalid date format")
    void ac17_invalidDateFormat() {
        ToolResult result = callToolForDate("03.11.2026");

        assertTrue(result.isError(), "Expected isError: true, got: " + result.text());
        assertEquals("Invalid date: expected YYYY-MM-DD.", result.text());
        assertNoKimaiRequest();
    }

    @Test
    @DisplayName("AC-18: Non-existent date")
    void ac18_nonExistentDate() {
        ToolResult result = callToolForDate("2026-02-30");

        assertTrue(result.isError(), "Expected isError: true, got: " + result.text());
        assertEquals("Invalid date: expected YYYY-MM-DD.", result.text());
        assertNoKimaiRequest();
    }

    @Test
    @DisplayName("AC-20: Rejected token does not leak")
    void ac20_rejectedTokenDoesNotLeak() {
        kimaiResponds(401);

        ToolResult result = callToolForDate("2026-11-03");

        assertTrue(result.isError(), "Expected isError: true, got: " + result.text());
        assertEquals("Kimai rejected the API token (HTTP 401).", result.text());
        assertFalse(result.text().contains(Spec004WireMockResource.API_TOKEN), "Token must not leak");
    }

    @Test
    @DisplayName("AC-21: Kimai server error")
    void ac21_kimaiServerError() {
        kimaiResponds(503);

        ToolResult result = callToolForDate("2026-11-03");

        assertTrue(result.isError(), "Expected isError: true, got: " + result.text());
        assertEquals("Kimai request failed: HTTP 503.", result.text());
    }

    @Test
    @DisplayName("AC-22: Tool only reads")
    void ac22_toolOnlyReads() {
        kimaiReturns(
                timesheet(501, "2026-11-03T13:00:00+0100", "2026-11-03T16:30:00+0100", P20, A8, null),
                timesheet(500, "2026-11-03T09:00:00+0100", "2026-11-03T12:00:00+0100", P12, A7, "Fix login bug"));

        ToolResult result = callToolForDate("2026-11-03");

        assertFalse(result.isError(), "Expected a successful result but got: " + result.text());
        List<ServeEvent> events = kimai.getAllServeEvents();
        assertFalse(events.isEmpty(), "Kimai must receive at least one request");
        List<ServeEvent> nonGet = events.stream()
                .filter(e -> !"GET".equals(e.getRequest().getMethod().getName()))
                .toList();
        assertTrue(nonGet.isEmpty(), "Every Kimai request must use GET, but got: " + nonGet);
    }

    @Test
    @DisplayName("AC-23: Tool listing")
    void ac23_toolListing() {
        JsonArray tools = listTools().getJsonArray("tools");
        JsonObject tool = null;
        for (int i = 0; i < tools.size(); i++) {
            if (TOOL.equals(tools.getJsonObject(i).getString("name"))) {
                tool = tools.getJsonObject(i);
            }
        }
        assertNotNull(tool, "Tool " + TOOL + " must be listed, tools: " + tools);
        JsonObject annotations = tool.getJsonObject("annotations");
        assertNotNull(annotations, "Tool must have annotations: " + tool);
        assertEquals(Boolean.TRUE, annotations.getBoolean("readOnlyHint"), "readOnlyHint in " + annotations);
        JsonObject schema = tool.getJsonObject("inputSchema", new JsonObject());
        JsonObject properties = schema.getJsonObject("properties", new JsonObject());
        assertEquals(Set.of("date"), properties.fieldNames(), "Tool arguments in " + tool);
        JsonArray required = schema.getJsonArray("required", new JsonArray());
        assertFalse(required.contains("date"), "date must be optional in " + schema);
    }
}
