package de.openvalue.kimai.mcp.timesheet;

import de.openvalue.kimai.mcp.gaps.KimaiClient;
import de.openvalue.kimai.mcp.gaps.KimaiClient.ExistingTimesheet;
import de.openvalue.kimai.mcp.gaps.KimaiClient.KimaiException;
import de.openvalue.kimai.mcp.timesheet.TimesheetEntry.Validation;
import io.quarkiverse.mcp.server.Elicitation;
import io.quarkiverse.mcp.server.ElicitationRequest;
import io.quarkiverse.mcp.server.ElicitationRequest.BooleanSchema;
import io.quarkiverse.mcp.server.ElicitationResponse;
import io.quarkiverse.mcp.server.Tool;
import io.quarkiverse.mcp.server.ToolArg;
import io.quarkiverse.mcp.server.ToolResponse;
import jakarta.inject.Inject;
import java.lang.reflect.Field;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/**
 * Spec 002: creates one finished timesheet entry after the user confirmed it via MCP
 * elicitation. Fails closed: without an explicit {@code accept}, nothing is written.
 */
public class CreateTimesheetEntryTool {

    static final String NO_ELICITATION = "The MCP client does not support elicitation, so the entry cannot be "
            + "confirmed. Nothing was created.";
    static final String NOT_CONFIGURED = "Kimai is not configured: KIMAI_URL and KIMAI_API_TOKEN must be set.";
    static final String DECLINED = "Not created: the user declined the entry.";
    static final String CANCELLED = "Not created: the confirmation was cancelled.";

    @Inject
    Clock clock;

    @Inject
    KimaiClient kimaiClient;

    @Inject
    KimaiWriteClient kimaiWriteClient;

    @ConfigProperty(name = "kimai.url")
    Optional<String> kimaiUrl;

    @ConfigProperty(name = "kimai.api-token")
    Optional<String> apiToken;

    @Tool(name = "create_timesheet_entry",
            description = """
                    Creates one finished timesheet entry in Kimai for the user owning the API token. \
                    Before anything is written, the user is asked to confirm the exact entry; nothing \
                    is created unless the user accepts. The entry must lie between the 1st of the current \
                    month and now, must not cross midnight and must not overlap existing timesheets.""",
            annotations = @Tool.Annotations(readOnlyHint = false, destructiveHint = false, idempotentHint = false))
    ToolResponse createTimesheetEntry(
            @ToolArg(description = "Date of the entry, YYYY-MM-DD") String date,
            @ToolArg(description = "Local begin time, HH:mm (24 h)") String begin,
            @ToolArg(description = "Local end time, HH:mm (24 h), after begin on the same date") String end,
            @ToolArg(description = "Kimai project ID") long projectId,
            @ToolArg(description = "Kimai activity ID") long activityId,
            @ToolArg(description = "Optional description of the work") Optional<String> description,
            Elicitation elicitation) {
        // 1. Elicitation capability: without it, the entry cannot be confirmed (fail closed).
        if (!elicitation.isFormModeSupported()) {
            return ToolResponse.error(NO_ELICITATION);
        }
        // 2. Configuration.
        String url = kimaiUrl.filter(s -> !s.isBlank()).orElse(null);
        String token = apiToken.filter(s -> !s.isBlank()).orElse(null);
        if (url == null || token == null) {
            return ToolResponse.error(NOT_CONFIGURED);
        }
        // 3. Arguments.
        Validation validation = TimesheetEntry.validate(date, begin, end, projectId, activityId, clock);
        if (validation.error() != null) {
            return ToolResponse.error(validation.error());
        }
        TimesheetEntry entry = validation.entry();
        Optional<String> text = description.filter(d -> !d.isBlank());

        try {
            // 4. Project and activity names.
            Optional<String> project = kimaiClient.fetchName(url, token, "projects", projectId);
            if (project.isEmpty()) {
                return ToolResponse.error("Project " + projectId + " not found in Kimai.");
            }
            Optional<String> activity = kimaiClient.fetchName(url, token, "activities", activityId);
            if (activity.isEmpty()) {
                return ToolResponse.error("Activity " + activityId + " not found in Kimai.");
            }

            // 5. Overlap check over the surrounding days.
            List<ExistingTimesheet> existing = kimaiClient.fetchExistingTimesheets(url, token,
                    entry.date().minusDays(1).atStartOfDay(), entry.date().plusDays(1).atStartOfDay());
            Optional<ExistingTimesheet> overlap = entry.earliestOverlap(existing);
            if (overlap.isPresent()) {
                return ToolResponse.error("Overlaps existing timesheet " + overlap.get().id() + " ("
                        + TimesheetEntry.describe(overlap.get(), clock.getZone()) + "). Nothing was created.");
            }

            // 6. Confirmation.
            String message = "Create this Kimai timesheet entry?"
                    + "\nDate: " + entry.date()
                    + "\nTime: " + entry.timeRange()
                    + "\nProject: " + project.get() + " (ID " + projectId + ")"
                    + "\nActivity: " + activity.get() + " (ID " + activityId + ")"
                    + "\nDescription: " + text.orElse("(none)");
            ElicitationResponse.Action action = confirm(elicitation, message);
            if (action != ElicitationResponse.Action.ACCEPT) {
                return ToolResponse.success(action == ElicitationResponse.Action.DECLINE ? DECLINED : CANCELLED);
            }

            // 7. The single write.
            long id = kimaiWriteClient.createTimesheet(entry.beginLocal(), entry.endLocal(), projectId, activityId,
                    text);
            return ToolResponse.success("Created timesheet " + id + " on " + entry.date() + " " + entry.timeRange()
                    + ", project \"" + project.get() + "\", activity \"" + activity.get() + "\".");
        } catch (KimaiException e) {
            return ToolResponse.error(e.getMessage());
        }
    }

    /**
     * Sends the confirmation request and waits for the answer. A timeout or any failure counts
     * as {@code CANCEL}, so it never leads to a write.
     */
    private static ElicitationResponse.Action confirm(Elicitation elicitation, String message) {
        try {
            ElicitationRequest request = elicitation.requestBuilder()
                    .setMessage(message)
                    // Placeholder only: the builder refuses an empty schema; removed below.
                    .addSchemaProperty("confirm", new BooleanSchema())
                    .build();
            withoutSchemaProperties(request);
            return request.sendAndAwait().action();
        } catch (Exception e) {
            return ElicitationResponse.Action.CANCEL;
        }
    }

    /**
     * Spec 002 requires a requested schema without properties (a pure yes/no confirmation), but
     * quarkus-mcp-server's {@code ElicitationRequest.Builder} refuses to build a request without
     * schema properties. This replaces the request's schema map with an empty one. If the library
     * internals change, this throws and the confirmation counts as cancelled (fail closed).
     */
    private static void withoutSchemaProperties(ElicitationRequest request) {
        try {
            Field field = request.getClass().getDeclaredField("requestedSchema");
            field.setAccessible(true);
            field.set(request, Map.of());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Cannot send an elicitation request without schema properties", e);
        }
        if (!request.requestedSchema().isEmpty()) {
            throw new IllegalStateException("Elicitation schema still has properties");
        }
    }
}
