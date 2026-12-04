package de.openvalue.kimai.mcp.day;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import de.openvalue.kimai.mcp.day.DayTimesheets.Day;
import de.openvalue.kimai.mcp.gaps.KimaiClient.DetailedTimesheet;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.Test;

class DayTimesheetsTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

    private static DetailedTimesheet sheet(long id, String begin, String end) {
        return new DetailedTimesheet(id, OffsetDateTime.parse(begin), end == null ? null : OffsetDateTime.parse(end),
                null, "Website Relaunch", "ACME", "Development");
    }

    @Test
    void entrySpanningTheWholeDayCountsOnly24Hours() {
        Day day = DayTimesheets.of(LocalDate.of(2026, 11, 4), BERLIN,
                List.of(sheet(1, "2026-11-03T20:00+01:00", "2026-11-05T02:00+01:00")));

        assertEquals(new BigDecimal("24.00"), day.totalHours());
        assertEquals(LocalDateTime.of(2026, 11, 3, 20, 0), day.entries().get(0).begin());
    }

    @Test
    void entryBeginningAtNextMidnightIsNotListed() {
        Day day = DayTimesheets.of(LocalDate.of(2026, 11, 3), BERLIN,
                List.of(sheet(1, "2026-11-04T00:00+01:00", "2026-11-04T01:00+01:00")));

        assertTrue(day.entries().isEmpty());
        assertFalse(day.runningEntry());
    }

    @Test
    void runningEntryStartingTomorrowIsNotListed() {
        Day day = DayTimesheets.of(LocalDate.of(2026, 11, 3), BERLIN,
                List.of(sheet(1, "2026-11-04T08:00+01:00", null)));

        assertTrue(day.entries().isEmpty());
        assertFalse(day.runningEntry());
    }

    @Test
    void runningEntryHasNoEndAndZeroHours() {
        Day day = DayTimesheets.of(LocalDate.of(2026, 11, 3), BERLIN,
                List.of(sheet(1, "2026-11-02T22:00+01:00", null)));

        assertTrue(day.runningEntry());
        assertNull(day.entries().get(0).end());
        assertEquals(0, day.totalHours().signum());
        assertEquals("Website Relaunch (ACME)", day.entries().get(0).project());
    }

    @Test
    void dstStartDayHas23Hours() {
        Day day = DayTimesheets.of(LocalDate.of(2026, 3, 29), BERLIN,
                List.of(sheet(1, "2026-03-28T23:00+01:00", "2026-03-30T01:00+02:00")));

        assertEquals(new BigDecimal("23.00"), day.totalHours());
    }
}
