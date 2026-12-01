package de.openvalue.kimai.mcp.gaps;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import de.openvalue.kimai.mcp.gaps.GapCalculator.Gap;
import de.openvalue.kimai.mcp.gaps.GapCalculator.Result;
import de.openvalue.kimai.mcp.gaps.GapCalculator.Timesheet;
import de.openvalue.kimai.mcp.gaps.KimaiClient.KimaiException;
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

/** Spec 001: summarizes the time-tracking gaps of the current month. */
public class CurrentMonthGapsTool {

    static final String NOT_CONFIGURED = "Kimai is not configured: KIMAI_URL and KIMAI_API_TOKEN must be set.";
    static final String INVALID_TARGET =
            "Invalid KIMAI_DAILY_TARGET_HOURS: must be a number greater than 0 and at most 24.";
    static final String HOLIDAYS_UNKNOWN =
            "Public holidays could not be determined; all weekdays were treated as workdays.";

    private static final BigDecimal MAX_TARGET = BigDecimal.valueOf(24);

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

    @Tool(name = "summarize_current_month_gaps", description = """
            Lists every workday (Monday to Friday, excluding public holidays) from the 1st of the \
            current month up to and including yesterday on which the Kimai user owning the API token \
            tracked less than the daily target. Returns JSON with the checked period (from, to), \
            dailyTargetHours, totalMissingHours, gaps (date, trackedHours, missingHours), holidays \
            (date, name), runningEntry (true if a timer is still running) and warnings.""")
    ToolResponse summarizeCurrentMonthGaps() {
        if (kimaiUrl.filter(s -> !s.isBlank()).isEmpty() || apiToken.filter(s -> !s.isBlank()).isEmpty()) {
            return ToolResponse.error(NOT_CONFIGURED);
        }
        Optional<BigDecimal> target = parseDailyTarget(dailyTargetHours);
        if (target.isEmpty()) {
            return ToolResponse.error(INVALID_TARGET);
        }

        ZoneId zone = clock.getZone();
        LocalDate today = LocalDate.now(clock);
        LocalDate from = today.withDayOfMonth(1);
        LocalDate to = today.minusDays(1);

        if (to.isBefore(from)) {
            // First day of the month: nothing to check, no outgoing calls.
            return ToolResponse.success(toJson(from, null, target.get(),
                    new Result(List.of(), BigDecimal.ZERO), Map.of(), false, List.of()));
        }

        List<Timesheet> timesheets;
        try {
            timesheets = kimaiClient.fetchTimesheets(kimaiUrl.get(), apiToken.get(),
                    from.minusDays(1).atStartOfDay(), today.atStartOfDay());
        } catch (KimaiException e) {
            return ToolResponse.error(e.getMessage());
        }
        boolean runningEntry = timesheets.stream().anyMatch(t -> t.end() == null);

        List<String> warnings = new ArrayList<>();
        Map<LocalDate, String> holidays = new TreeMap<>();
        Optional<Map<LocalDate, String>> fetched = holidayClient.fetchHolidays(holidayApiUrl, from.getYear(),
                holidayState);
        if (fetched.isPresent()) {
            holidays.putAll(weekdayHolidaysWithin(fetched.get(), from, to));
        } else {
            warnings.add(HOLIDAYS_UNKNOWN);
        }

        Result result = GapCalculator.calculate(from, to, zone, target.get(), timesheets, holidays.keySet());
        return ToolResponse.success(toJson(from, to, target.get(), result, holidays, runningEntry, warnings));
    }

    /** The public holidays between {@code from} and {@code to} (inclusive) that fall on Monday to Friday. */
    static Map<LocalDate, String> weekdayHolidaysWithin(Map<LocalDate, String> holidays, LocalDate from,
            LocalDate to) {
        Map<LocalDate, String> within = new TreeMap<>();
        holidays.forEach((date, name) -> {
            if (!date.isBefore(from) && !date.isAfter(to) && GapCalculator.isWeekday(date)) {
                within.put(date, name);
            }
        });
        return within;
    }

    static Optional<BigDecimal> parseDailyTarget(String value) {
        try {
            BigDecimal target = new BigDecimal(value.trim());
            if (target.signum() <= 0 || target.compareTo(MAX_TARGET) > 0) {
                return Optional.empty();
            }
            return Optional.of(target);
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    private String toJson(LocalDate from, LocalDate to, BigDecimal target, Result result,
            Map<LocalDate, String> holidays, boolean runningEntry, List<String> warnings) {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("from", from.toString());
        if (to == null) {
            root.putNull("to");
        } else {
            root.put("to", to.toString());
        }
        root.put("dailyTargetHours", target.doubleValue());
        root.put("totalMissingHours", result.totalMissingHours().doubleValue());
        ArrayNode gaps = root.putArray("gaps");
        for (Gap gap : result.gaps()) {
            gaps.addObject()
                    .put("date", gap.date().toString())
                    .put("trackedHours", gap.trackedHours().doubleValue())
                    .put("missingHours", gap.missingHours().doubleValue());
        }
        ArrayNode holidayArray = root.putArray("holidays");
        new TreeMap<>(holidays).forEach((date, name) -> holidayArray.addObject()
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
