package de.openvalue.kimai.mcp.timesheet;

import de.openvalue.kimai.mcp.gaps.KimaiClient.ExistingTimesheet;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Spec 002: a validated timesheet entry to create (rules 2–6a) and the texts derived from it.
 * Pure logic without I/O; "now" and the time zone come from the given {@link Clock}.
 */
record TimesheetEntry(LocalDate date, LocalTime begin, LocalTime end, ZonedDateTime beginAt, ZonedDateTime endAt) {

    static final String INVALID_DATE = "Invalid date: expected YYYY-MM-DD.";
    static final String INVALID_TIME = "Invalid time: begin and end must be HH:mm.";
    static final String INVALID_RANGE = "Invalid time range: end must be after begin.";

    /** Length of the grace window and number of previous-month days it allows (rule 3). */
    private static final int GRACE_DAYS = 3;

    private static final Pattern DATE_PATTERN = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");
    private static final Pattern TIME_PATTERN = Pattern.compile("([01]\\d|2[0-3]):[0-5]\\d");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("uuuu-MM-dd")
            .withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    /** Either a valid entry or the error text to return. */
    record Validation(TimesheetEntry entry, String error) {
    }

    /** Validates the tool arguments in a fixed order and stops at the first violated rule. */
    static Validation validate(String date, String begin, String end, Clock clock) {
        if (date == null || !DATE_PATTERN.matcher(date).matches()) {
            return invalid(INVALID_DATE);
        }
        LocalDate day;
        try {
            day = LocalDate.parse(date, DATE);
        } catch (DateTimeException e) {
            return invalid(INVALID_DATE);
        }
        if (begin == null || end == null || !TIME_PATTERN.matcher(begin).matches()
                || !TIME_PATTERN.matcher(end).matches()) {
            return invalid(INVALID_TIME);
        }
        LocalTime beginTime = LocalTime.parse(begin, TIME);
        LocalTime endTime = LocalTime.parse(end, TIME);
        if (!endTime.isAfter(beginTime)) {
            return invalid(INVALID_RANGE);
        }
        ZoneId zone = clock.getZone();
        for (LocalTime time : List.of(beginTime, endTime)) {
            if (zone.getRules().getValidOffsets(day.atTime(time)).size() != 1) {
                return invalid("Invalid time: " + TIME.format(time) + " does not exist or is ambiguous on " + day
                        + " because of a daylight saving time change.");
            }
        }
        ZonedDateTime beginAt = day.atTime(beginTime).atZone(zone);
        ZonedDateTime endAt = day.atTime(endTime).atZone(zone);
        LocalDate today = LocalDate.now(clock);
        LocalDate periodStart = periodStart(today);
        if (day.isBefore(periodStart) || day.isAfter(today) || endAt.toInstant().isAfter(clock.instant())) {
            return invalid("Entries can only be created from " + periodStart + " up to now.");
        }
        return new Validation(new TimesheetEntry(day, beginTime, endTime, beginAt, endAt), null);
    }

    /**
     * The first day of the allowed period: the third-to-last day of the previous month while
     * {@code today} is in the grace window (1st–3rd of the month), otherwise the 1st of the month.
     */
    static LocalDate periodStart(LocalDate today) {
        LocalDate firstOfMonth = today.withDayOfMonth(1);
        return today.getDayOfMonth() <= GRACE_DAYS ? firstOfMonth.minusDays(GRACE_DAYS) : firstOfMonth;
    }

    private static Validation invalid(String error) {
        return new Validation(null, error);
    }

    LocalDateTime beginLocal() {
        return date.atTime(begin);
    }

    LocalDateTime endLocal() {
        return date.atTime(end);
    }

    /** {@code 09:00-12:30 (3.5 h)}: wall-clock times and the real elapsed hours. */
    String timeRange() {
        return TIME.format(begin) + "-" + TIME.format(end) + " (" + formatHours(Duration.between(beginAt, endAt))
                + " h)";
    }

    /** Hours rounded half-up to 2 decimal places, with at least one decimal place. */
    static String formatHours(Duration duration) {
        BigDecimal hours = BigDecimal.valueOf(duration.toMinutes())
                .divide(BigDecimal.valueOf(60), 2, RoundingMode.HALF_UP)
                .stripTrailingZeros();
        if (hours.scale() < 1) {
            hours = hours.setScale(1, RoundingMode.UNNECESSARY);
        }
        return hours.toPlainString();
    }

    /**
     * The overlapping timesheet with the earliest begin, if any. Intervals are half-open; a
     * running timesheet ends infinitely late.
     */
    Optional<ExistingTimesheet> earliestOverlap(List<ExistingTimesheet> timesheets) {
        return timesheets.stream()
                .filter(t -> t.begin().toInstant().isBefore(endAt.toInstant()))
                .filter(t -> t.end() == null || t.end().toInstant().isAfter(beginAt.toInstant()))
                .min(Comparator.comparing(t -> t.begin().toInstant()));
    }

    /** {@code 2026-11-03 11:00-13:00}, with the end date if it is on another day, or {@code -running}. */
    static String describe(ExistingTimesheet timesheet, ZoneId zone) {
        ZonedDateTime begin = timesheet.begin().atZoneSameInstant(zone);
        String text = DATE_TIME.format(begin) + "-";
        if (timesheet.end() == null) {
            return text + "running";
        }
        ZonedDateTime end = timesheet.end().atZoneSameInstant(zone);
        return text + (end.toLocalDate().equals(begin.toLocalDate()) ? TIME.format(end) : DATE_TIME.format(end));
    }
}
