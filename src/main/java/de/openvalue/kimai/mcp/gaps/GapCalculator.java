package de.openvalue.kimai.mcp.gaps;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pure calculation of time-tracking gaps for a checked period (spec 001). Works on exact
 * durations in seconds and rounds hour values half-up to 2 decimal places only for output.
 */
public final class GapCalculator {

    private static final BigDecimal SECONDS_PER_HOUR = BigDecimal.valueOf(3600);

    private GapCalculator() {
    }

    /** A timesheet as returned by Kimai; {@code end} is {@code null} for running entries. */
    public record Timesheet(OffsetDateTime begin, OffsetDateTime end) {
    }

    public record Gap(LocalDate date, BigDecimal trackedHours, BigDecimal missingHours) {
    }

    public record Result(List<Gap> gaps, BigDecimal totalMissingHours) {
    }

    /**
     * Calculates the gaps between {@code from} and {@code to} (both inclusive).
     *
     * @param holidays public holidays; these days are never gaps
     */
    public static Result calculate(LocalDate from, LocalDate to, ZoneId zone, BigDecimal dailyTargetHours,
            List<Timesheet> timesheets, Set<LocalDate> holidays) {
        Map<LocalDate, Long> trackedSeconds = trackedSecondsPerDay(timesheets, zone);
        BigDecimal targetSeconds = dailyTargetHours.multiply(SECONDS_PER_HOUR);

        List<Gap> gaps = new ArrayList<>();
        BigDecimal totalMissingSeconds = BigDecimal.ZERO;
        for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) {
            if (!isWeekday(day) || holidays.contains(day)) {
                continue;
            }
            BigDecimal tracked = BigDecimal.valueOf(trackedSeconds.getOrDefault(day, 0L));
            if (tracked.compareTo(targetSeconds) >= 0) {
                continue;
            }
            BigDecimal missing = targetSeconds.subtract(tracked);
            totalMissingSeconds = totalMissingSeconds.add(missing);
            gaps.add(new Gap(day, toHours(tracked), toHours(missing)));
        }
        return new Result(gaps, toHours(totalMissingSeconds));
    }

    public static boolean isWeekday(LocalDate day) {
        DayOfWeek dow = day.getDayOfWeek();
        return dow != DayOfWeek.SATURDAY && dow != DayOfWeek.SUNDAY;
    }

    /** Splits finished timesheets at local midnight and sums the seconds per local day. */
    static Map<LocalDate, Long> trackedSecondsPerDay(List<Timesheet> timesheets, ZoneId zone) {
        Map<LocalDate, Long> perDay = new HashMap<>();
        for (Timesheet timesheet : timesheets) {
            if (timesheet.end() == null) {
                continue;
            }
            ZonedDateTime cursor = timesheet.begin().atZoneSameInstant(zone);
            ZonedDateTime end = timesheet.end().atZoneSameInstant(zone);
            while (cursor.isBefore(end)) {
                LocalDate day = cursor.toLocalDate();
                ZonedDateTime nextMidnight = day.plusDays(1).atStartOfDay(zone);
                ZonedDateTime segmentEnd = end.isBefore(nextMidnight) ? end : nextMidnight;
                long seconds = Duration.between(cursor, segmentEnd).getSeconds();
                perDay.merge(day, seconds, Long::sum);
                cursor = segmentEnd;
            }
        }
        return perDay;
    }

    private static BigDecimal toHours(BigDecimal seconds) {
        return seconds.divide(SECONDS_PER_HOUR, 2, RoundingMode.HALF_UP);
    }
}
