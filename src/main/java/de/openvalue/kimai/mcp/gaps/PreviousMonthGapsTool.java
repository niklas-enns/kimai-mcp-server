package de.openvalue.kimai.mcp.gaps;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import de.openvalue.kimai.mcp.gaps.GapCalculator.Gap;
import de.openvalue.kimai.mcp.gaps.GapCalculator.Result;
import de.openvalue.kimai.mcp.gaps.GapCalculator.Timesheet;
import de.openvalue.kimai.mcp.gaps.KimaiClient.KimaiException;
import de.openvalue.kimai.mcp.timesheet.AllowedPeriod;
import io.quarkiverse.mcp.server.Tool;
import io.quarkiverse.mcp.server.ToolResponse;
import jakarta.inject.Inject;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/**
 * Spec 003: summarizes the time-tracking gaps of the whole previous month and marks which of
 * them can still be booked with {@code create_timesheet_entry}. Read-only.
 */
public class PreviousMonthGapsTool {

    @Inject
    Clock clock;

    @Inject
    KimaiClient kimaiClient;

    @Inject
    HolidayClient holidayClient;

    @Inject
    ObjectMapper objectMapper;

    @ConfigProperty(name = "kimai.url")
    Optional<String> kimaiUrl;

    @ConfigProperty(name = "kimai.api-token")
    Optional<String> apiToken;

    // Read as text so that an invalid value never prevents startup; validated per call.
    @ConfigProperty(name = "kimai.daily-target-hours", defaultValue = "8")
    String dailyTargetHours;

    @ConfigProperty(name = "kimai.holiday-state", defaultValue = "nw")
    String holidayState;

    @ConfigProperty(name = "kimai.holiday-api-url", defaultValue = "https://get.api-feiertage.de")
    String holidayApiUrl;

    @Tool(name = "summarize_previous_month_gaps", description = """
            Lists the previous month's gaps: every workday (Monday to Friday, excluding public \
            holidays) from the 1st to the last day of the previous month on which the Kimai user \
            owning the API token tracked less than the daily target. Returns JSON with the checked \
            period (from, to), dailyTargetHours, totalMissingHours, bookableMissingHours, gaps (date, \
            trackedHours, missingHours, bookable), holidays (date, name), runningEntry (true if a \
            timer is still running) and warnings. Only gaps with bookable: true can currently be \
            filled with create_timesheet_entry.""")
    ToolResponse summarizePreviousMonthGaps() {
        if (kimaiUrl.filter(s -> !s.isBlank()).isEmpty() || apiToken.filter(s -> !s.isBlank()).isEmpty()) {
            return ToolResponse.error(CurrentMonthGapsTool.NOT_CONFIGURED);
        }
        Optional<BigDecimal> target = CurrentMonthGapsTool.parseDailyTarget(dailyTargetHours);
        if (target.isEmpty()) {
            return ToolResponse.error(CurrentMonthGapsTool.INVALID_TARGET);
        }

        ZoneId zone = clock.getZone();
        LocalDate today = LocalDate.now(clock);
        LocalDate firstOfCurrentMonth = today.withDayOfMonth(1);
        LocalDate from = firstOfCurrentMonth.minusMonths(1);
        LocalDate to = firstOfCurrentMonth.minusDays(1);

        List<Timesheet> timesheets;
        try {
            timesheets = kimaiClient.fetchTimesheets(kimaiUrl.get(), apiToken.get(),
                    from.minusDays(1).atStartOfDay(), firstOfCurrentMonth.atStartOfDay());
        } catch (KimaiException e) {
            return ToolResponse.error(e.getMessage());
        }
        boolean runningEntry = timesheets.stream().anyMatch(t -> t.end() == null);

        List<String> warnings = new ArrayList<>();
        Map<LocalDate, String> holidays = new TreeMap<>();
        Optional<Map<LocalDate, String>> fetched = holidayClient.fetchHolidays(holidayApiUrl, from.getYear(),
                holidayState);
        if (fetched.isPresent()) {
            holidays.putAll(CurrentMonthGapsTool.weekdayHolidaysWithin(fetched.get(), from, to));
        } else {
            warnings.add(CurrentMonthGapsTool.HOLIDAYS_UNKNOWN);
        }

        Result result = GapCalculator.calculate(from, to, zone, target.get(), timesheets, holidays.keySet());
        LocalDate bookableFrom = bookableFrom(today, from);
        // Bookable gaps form the tail of the checked period, so calculating that tail alone yields
        // the rounded sum of their exact missing durations.
        BigDecimal bookableMissingHours = bookableFrom.isAfter(to) ? BigDecimal.ZERO
                : GapCalculator.calculate(bookableFrom, to, zone, target.get(), timesheets, holidays.keySet())
                        .totalMissingHours();
        return ToolResponse.success(toJson(from, to, target.get(), result, bookableFrom, bookableMissingHours,
                holidays, runningEntry, warnings));
    }

    /**
     * The first date of the checked period (starting at {@code from}) that lies in spec 002's
     * allowed period. The checked period never contains today, so every gap on or after this
     * date is bookable.
     */
    static LocalDate bookableFrom(LocalDate today, LocalDate from) {
        LocalDate allowedStart = AllowedPeriod.start(today);
        return allowedStart.isAfter(from) ? allowedStart : from;
    }

    private String toJson(LocalDate from, LocalDate to, BigDecimal target, Result result, LocalDate bookableFrom,
            BigDecimal bookableMissingHours, Map<LocalDate, String> holidays, boolean runningEntry,
            List<String> warnings) {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("from", from.toString());
        root.put("to", to.toString());
        root.put("dailyTargetHours", target.doubleValue());
        root.put("totalMissingHours", result.totalMissingHours().doubleValue());
        root.put("bookableMissingHours", bookableMissingHours.doubleValue());
        ArrayNode gaps = root.putArray("gaps");
        for (Gap gap : result.gaps()) {
            gaps.addObject()
                    .put("date", gap.date().toString())
                    .put("trackedHours", gap.trackedHours().doubleValue())
                    .put("missingHours", gap.missingHours().doubleValue())
                    .put("bookable", !gap.date().isBefore(bookableFrom));
        }
        ArrayNode holidayArray = root.putArray("holidays");
        holidays.forEach((date, name) -> holidayArray.addObject()
                .put("date", date.toString())
                .put("name", name));
        root.put("runningEntry", runningEntry);
        ArrayNode warningArray = root.putArray("warnings");
        warnings.forEach(warningArray::add);
        try {
            return objectMapper.writeValueAsString(root);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize the gap summary", e);
        }
    }
}
