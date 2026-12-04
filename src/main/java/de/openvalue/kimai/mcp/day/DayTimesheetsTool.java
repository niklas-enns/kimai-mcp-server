package de.openvalue.kimai.mcp.day;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import de.openvalue.kimai.mcp.day.DayTimesheets.Day;
import de.openvalue.kimai.mcp.day.DayTimesheets.Entry;
import de.openvalue.kimai.mcp.gaps.KimaiClient;
import de.openvalue.kimai.mcp.gaps.KimaiClient.DetailedTimesheet;
import de.openvalue.kimai.mcp.gaps.KimaiClient.KimaiException;
import io.quarkiverse.mcp.server.Tool;
import io.quarkiverse.mcp.server.ToolArg;
import io.quarkiverse.mcp.server.ToolResponse;
import jakarta.inject.Inject;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/** Spec 004: lists the token owner's timesheets of one day. Read-only. */
public class DayTimesheetsTool {

    static final String NOT_CONFIGURED = "Kimai is not configured: KIMAI_URL and KIMAI_API_TOKEN must be set.";
    static final String INVALID_DATE = "Invalid date: expected YYYY-MM-DD.";

    private static final Pattern DATE_FORMAT = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");
    private static final DateTimeFormatter LOCAL_DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm");

    @Inject
    Clock clock;

    @Inject
    KimaiClient kimaiClient;

    @Inject
    ObjectMapper objectMapper;

    @ConfigProperty(name = "kimai.url")
    Optional<String> kimaiUrl;

    @ConfigProperty(name = "kimai.api-token")
    Optional<String> apiToken;

    @Tool(name = "get_day_timesheets", description = """
            Lists the timesheets of one day for the Kimai user owning the API token, including entries \
            crossing midnight into or out of that day. `date` defaults to today. Returns JSON with date, \
            totalHours, runningEntry and entries (id, begin, end, hours within the day, project, activity, \
            description); a running entry has end null and 0 hours.""",
            annotations = @Tool.Annotations(readOnlyHint = true))
    ToolResponse getDayTimesheets(
            @ToolArg(description = "Optional day, YYYY-MM-DD; defaults to today") Optional<String> date) {
        // 1. Configuration.
        String url = kimaiUrl.filter(s -> !s.isBlank()).orElse(null);
        String token = apiToken.filter(s -> !s.isBlank()).orElse(null);
        if (url == null || token == null) {
            return ToolResponse.error(NOT_CONFIGURED);
        }
        // 2. Date.
        Optional<LocalDate> day = parseDate(date);
        if (day.isEmpty()) {
            return ToolResponse.error(INVALID_DATE);
        }
        // 3. Kimai query over the surrounding days.
        List<DetailedTimesheet> timesheets;
        try {
            timesheets = kimaiClient.fetchDetailedTimesheets(url, token,
                    day.get().minusDays(1).atStartOfDay(), day.get().plusDays(1).atStartOfDay());
        } catch (KimaiException e) {
            return ToolResponse.error(e.getMessage());
        }
        return ToolResponse.success(toJson(DayTimesheets.of(day.get(), clock.getZone(), timesheets)));
    }

    /** Missing, empty or blank-only means today; otherwise a real {@code YYYY-MM-DD} date, else empty. */
    private Optional<LocalDate> parseDate(Optional<String> date) {
        String value = date == null ? null : date.orElse(null);
        if (value == null || value.isBlank()) {
            return Optional.of(LocalDate.now(clock));
        }
        if (!DATE_FORMAT.matcher(value).matches()) {
            return Optional.empty();
        }
        try {
            // ISO_LOCAL_DATE resolves strictly, so e.g. 2026-02-30 is rejected.
            return Optional.of(LocalDate.parse(value, DateTimeFormatter.ISO_LOCAL_DATE));
        } catch (DateTimeParseException e) {
            return Optional.empty();
        }
    }

    private String toJson(Day day) {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("date", day.date().toString());
        root.put("totalHours", day.totalHours().doubleValue());
        root.put("runningEntry", day.runningEntry());
        ArrayNode entries = root.putArray("entries");
        for (Entry entry : day.entries()) {
            ObjectNode node = entries.addObject();
            node.put("id", entry.id());
            node.put("begin", LOCAL_DATE_TIME.format(entry.begin()));
            if (entry.end() == null) {
                node.putNull("end");
            } else {
                node.put("end", LOCAL_DATE_TIME.format(entry.end()));
            }
            node.put("hours", entry.hours().doubleValue());
            node.put("project", entry.project());
            node.put("activity", entry.activity());
            if (entry.description() == null) {
                node.putNull("description");
            } else {
                node.put("description", entry.description());
            }
        }
        try {
            return objectMapper.writeValueAsString(root);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize the day timesheets", e);
        }
    }
}
