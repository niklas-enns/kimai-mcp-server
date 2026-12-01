package de.openvalue.kimai.mcp.timesheet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import de.openvalue.kimai.mcp.gaps.KimaiClient.ExistingTimesheet;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.Test;

class TimesheetEntryTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final Clock NOW = Clock.fixed(LocalDateTime.of(2026, 11, 18, 10, 0).atZone(BERLIN).toInstant(),
            BERLIN);

    private static TimesheetEntry valid(String date, String begin, String end) {
        TimesheetEntry.Validation v = TimesheetEntry.validate(date, begin, end, NOW);
        assertNull(v.error(), "Unexpected error: " + v.error());
        return v.entry();
    }

    private static String error(String date, String begin, String end) {
        return TimesheetEntry.validate(date, begin, end, NOW).error();
    }

    @Test
    void rejectsImpossibleDates() {
        assertEquals(TimesheetEntry.INVALID_DATE, error("2026-11-31", "09:00", "10:00"));
        assertEquals(TimesheetEntry.INVALID_DATE, error("2026-1-03", "09:00", "10:00"));
    }

    @Test
    void rejectsMalformedTimes() {
        assertEquals(TimesheetEntry.INVALID_TIME, error("2026-11-03", "24:00", "10:00"));
        assertEquals(TimesheetEntry.INVALID_TIME, error("2026-11-03", "09:00", "9:30"));
    }

    @Test
    void rejectsEndBeforeBegin() {
        assertEquals(TimesheetEntry.INVALID_RANGE, error("2026-11-03", "10:00", "09:00"));
    }

    @Test
    void namesBeginIfBothTimesAreAffectedByDst() {
        Clock march = Clock.fixed(LocalDateTime.of(2027, 3, 29, 10, 0).atZone(BERLIN).toInstant(), BERLIN);
        String error = TimesheetEntry.validate("2027-03-28", "02:10", "02:40", march).error();
        assertEquals("Invalid time: 02:10 does not exist or is ambiguous on 2027-03-28 because of a daylight "
                + "saving time change.", error);
    }

    @Test
    void periodStartCoversTheLastThreeDaysOfThePreviousMonthInTheGraceWindow() {
        assertEquals(LocalDate.of(2026, 11, 28), TimesheetEntry.periodStart(LocalDate.of(2026, 12, 1)));
        assertEquals(LocalDate.of(2026, 11, 28), TimesheetEntry.periodStart(LocalDate.of(2026, 12, 3)));
        assertEquals(LocalDate.of(2026, 12, 1), TimesheetEntry.periodStart(LocalDate.of(2026, 12, 4)));
        assertEquals(LocalDate.of(2027, 2, 26), TimesheetEntry.periodStart(LocalDate.of(2027, 3, 1)));
        assertEquals(LocalDate.of(2028, 2, 27), TimesheetEntry.periodStart(LocalDate.of(2028, 3, 2)));
        assertEquals(LocalDate.of(2026, 12, 29), TimesheetEntry.periodStart(LocalDate.of(2027, 1, 2)));
    }

    @Test
    void outsidePeriodErrorNamesThePeriodStart() {
        assertEquals("Entries can only be created from 2026-11-01 up to now.", error("2026-10-31", "09:00", "10:00"));
    }

    @Test
    void formatsHours() {
        assertEquals("3.5", TimesheetEntry.formatHours(Duration.ofMinutes(210)));
        assertEquals("3.0", TimesheetEntry.formatHours(Duration.ofHours(3)));
        assertEquals("10.0", TimesheetEntry.formatHours(Duration.ofHours(10)));
        assertEquals("0.33", TimesheetEntry.formatHours(Duration.ofMinutes(20)));
        assertEquals("0.67", TimesheetEntry.formatHours(Duration.ofMinutes(40)));
        assertEquals("0.02", TimesheetEntry.formatHours(Duration.ofMinutes(1)));
    }

    @Test
    void entrySpanningDstStartCountsRealElapsedTime() {
        Clock march = Clock.fixed(LocalDateTime.of(2027, 3, 29, 10, 0).atZone(BERLIN).toInstant(), BERLIN);
        TimesheetEntry entry = TimesheetEntry.validate("2027-03-28", "01:00", "04:00", march).entry();
        assertEquals("01:00-04:00 (2.0 h)", entry.timeRange());
    }

    @Test
    void touchingAtTheBeginIsNoOverlap() {
        TimesheetEntry entry = valid("2026-11-03", "09:00", "12:30");
        ExistingTimesheet before = new ExistingTimesheet(1, 12, 7, null, OffsetDateTime.parse("2026-11-03T08:00:00+01:00"),
                OffsetDateTime.parse("2026-11-03T09:00:00+01:00"));
        assertTrue(entry.earliestOverlap(List.of(before)).isEmpty());
    }

    @Test
    void runningEntryStartedLaterDoesNotOverlap() {
        TimesheetEntry entry = valid("2026-11-03", "09:00", "12:30");
        ExistingTimesheet running = new ExistingTimesheet(1, 12, 7, null,
                OffsetDateTime.parse("2026-11-03T12:30:00+01:00"), null);
        assertTrue(entry.earliestOverlap(List.of(running)).isEmpty());
    }

    @Test
    void describesInClockZone() {
        ExistingTimesheet utc = new ExistingTimesheet(1, 12, 7, null, OffsetDateTime.parse("2026-11-03T10:00:00Z"),
                OffsetDateTime.parse("2026-11-03T11:00:00Z"));
        assertEquals("2026-11-03 11:00-12:00", TimesheetEntry.describe(utc, BERLIN));
    }
}
