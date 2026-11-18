package de.openvalue.kimai.mcp.gaps;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import de.openvalue.kimai.mcp.gaps.GapCalculator.Gap;
import de.openvalue.kimai.mcp.gaps.GapCalculator.Result;
import de.openvalue.kimai.mcp.gaps.GapCalculator.Timesheet;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class GapCalculatorTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

    private static Timesheet ts(String begin, String end) {
        return new Timesheet(KimaiClient.parseDateTime(begin), end == null ? null : KimaiClient.parseDateTime(end));
    }

    private static Result calc(LocalDate from, LocalDate to, String target, List<Timesheet> timesheets) {
        return GapCalculator.calculate(from, to, BERLIN, new BigDecimal(target), timesheets, Set.of());
    }

    @Test
    void splitsAcrossDstChangeUsingLocalMidnight() {
        // 2026-10-25: clocks go back, the day has 25 hours.
        Map<LocalDate, Long> perDay = GapCalculator.trackedSecondsPerDay(
                List.of(ts("2026-10-24T23:00:00+0200", "2026-10-26T01:00:00+0100")), BERLIN);
        assertEquals(3600L, perDay.get(LocalDate.of(2026, 10, 24)));
        assertEquals(25 * 3600L, perDay.get(LocalDate.of(2026, 10, 25)));
        assertEquals(3600L, perDay.get(LocalDate.of(2026, 10, 26)));
    }

    @Test
    void convertsForeignOffsetsToLocalDays() {
        Map<LocalDate, Long> perDay = GapCalculator.trackedSecondsPerDay(
                List.of(ts("2026-11-03T22:30:00Z", "2026-11-03T23:30:00Z")), BERLIN);
        assertEquals(1800L, perDay.get(LocalDate.of(2026, 11, 3)));
        assertEquals(1800L, perDay.get(LocalDate.of(2026, 11, 4)));
    }

    @Test
    void acceptsOffsetWithColon() {
        assertEquals(OffsetDateTime.parse("2026-11-03T09:00:00+01:00"),
                KimaiClient.parseDateTime("2026-11-03T09:00:00+01:00"));
    }

    @Test
    void totalIsRoundedSumOfExactMissingDurations() {
        // Two days with 20 minutes tracked each: missing 7:40 each = 15.333... hours in total.
        Result result = calc(LocalDate.of(2026, 11, 2), LocalDate.of(2026, 11, 3), "8", List.of(
                ts("2026-11-02T09:00:00+0100", "2026-11-02T09:20:00+0100"),
                ts("2026-11-03T09:00:00+0100", "2026-11-03T09:20:00+0100")));
        assertEquals(new BigDecimal("15.33"), result.totalMissingHours());
    }

    @Test
    void halfUpRounding() {
        // 0.005 h = 18 s -> rounds up to 0.01.
        Result result = calc(LocalDate.of(2026, 11, 2), LocalDate.of(2026, 11, 2), "8", List.of(
                ts("2026-11-02T09:00:00+0100", "2026-11-02T09:00:18+0100")));
        Gap gap = result.gaps().get(0);
        assertEquals(new BigDecimal("0.01"), gap.trackedHours());
        assertEquals(new BigDecimal("8.00"), gap.missingHours());
    }

    @Test
    void holidaysAndRunningEntriesAreNotGapsOrCounted() {
        Result result = GapCalculator.calculate(LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 5), BERLIN,
                new BigDecimal("8"), List.of(ts("2026-06-02T09:00:00+0200", null)),
                Set.of(LocalDate.of(2026, 6, 4)));
        assertEquals(List.of(LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 2), LocalDate.of(2026, 6, 3),
                LocalDate.of(2026, 6, 5)), result.gaps().stream().map(Gap::date).toList());
        assertEquals(new BigDecimal("32.00"), result.totalMissingHours());
    }

    @Test
    void dailyTargetValidation() {
        assertEquals(Optional.of(new BigDecimal("7.5")), CurrentMonthGapsTool.parseDailyTarget("7.5"));
        assertEquals(Optional.of(new BigDecimal("24")), CurrentMonthGapsTool.parseDailyTarget("24"));
        assertTrue(CurrentMonthGapsTool.parseDailyTarget("0").isEmpty());
        assertTrue(CurrentMonthGapsTool.parseDailyTarget("-1").isEmpty());
        assertTrue(CurrentMonthGapsTool.parseDailyTarget("24.01").isEmpty());
        assertTrue(CurrentMonthGapsTool.parseDailyTarget("abc").isEmpty());
        assertTrue(CurrentMonthGapsTool.parseDailyTarget("NaN").isEmpty());
    }
}
