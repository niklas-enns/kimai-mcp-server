package de.openvalue.kimai.mcp.day;

import de.openvalue.kimai.mcp.gaps.KimaiClient.DetailedTimesheet;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Pure calculation for spec 004: which timesheets overlap a local day and how much of each lies
 * within it. Works on exact seconds; hour values are rounded half-up to 2 decimal places.
 */
public final class DayTimesheets {

    private static final BigDecimal SECONDS_PER_HOUR = BigDecimal.valueOf(3600);

    private DayTimesheets() {
    }

    /** A listed entry: local begin/end ({@code end} is {@code null} if running) and its rounded day part. */
    public record Entry(long id, LocalDateTime begin, LocalDateTime end, BigDecimal hours, String project,
            String activity, String description) {
    }

    /** The listed entries (sorted), the rounded sum of the exact day parts and whether one is running. */
    public record Day(LocalDate date, BigDecimal totalHours, boolean runningEntry, List<Entry> entries) {
    }

    /** Lists the timesheets overlapping {@code date} in {@code zone} (spec 004, rules 3–8). */
    public static Day of(LocalDate date, ZoneId zone, List<DetailedTimesheet> timesheets) {
        Instant dayStart = date.atStartOfDay(zone).toInstant();
        Instant dayEnd = date.plusDays(1).atStartOfDay(zone).toInstant();

        List<DetailedTimesheet> listed = new ArrayList<>();
        for (DetailedTimesheet timesheet : timesheets) {
            Instant begin = timesheet.begin().toInstant();
            Instant end = timesheet.end() == null ? null : timesheet.end().toInstant();
            if (begin.isBefore(dayEnd) && (end == null || end.isAfter(dayStart))) {
                listed.add(timesheet);
            }
        }
        listed.sort(Comparator.comparing((DetailedTimesheet t) -> t.begin().toInstant())
                .thenComparingLong(DetailedTimesheet::id));

        List<Entry> entries = new ArrayList<>();
        long totalSeconds = 0;
        boolean running = false;
        for (DetailedTimesheet timesheet : listed) {
            long seconds = 0;
            if (timesheet.end() == null) {
                running = true;
            } else {
                Instant begin = max(timesheet.begin().toInstant(), dayStart);
                Instant end = min(timesheet.end().toInstant(), dayEnd);
                seconds = Duration.between(begin, end).getSeconds();
            }
            totalSeconds += seconds;
            entries.add(new Entry(timesheet.id(),
                    LocalDateTime.ofInstant(timesheet.begin().toInstant(), zone),
                    timesheet.end() == null ? null : LocalDateTime.ofInstant(timesheet.end().toInstant(), zone),
                    toHours(seconds),
                    timesheet.projectName() + " (" + timesheet.customerName() + ")",
                    timesheet.activityName(),
                    timesheet.description()));
        }
        return new Day(date, toHours(totalSeconds), running, entries);
    }

    private static Instant max(Instant a, Instant b) {
        return a.isAfter(b) ? a : b;
    }

    private static Instant min(Instant a, Instant b) {
        return a.isBefore(b) ? a : b;
    }

    private static BigDecimal toHours(long seconds) {
        return BigDecimal.valueOf(seconds).divide(SECONDS_PER_HOUR, 2, RoundingMode.HALF_UP);
    }
}
