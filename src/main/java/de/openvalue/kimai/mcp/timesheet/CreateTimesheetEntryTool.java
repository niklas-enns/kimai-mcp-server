package de.openvalue.kimai.mcp.timesheet;

import de.openvalue.kimai.mcp.gaps.KimaiClient;
import de.openvalue.kimai.mcp.gaps.KimaiClient.Activity;
import de.openvalue.kimai.mcp.gaps.KimaiClient.ExistingTimesheet;
import de.openvalue.kimai.mcp.gaps.KimaiClient.KimaiException;
import de.openvalue.kimai.mcp.gaps.KimaiClient.Project;
import de.openvalue.kimai.mcp.timesheet.TimesheetEntry.Validation;
import io.quarkiverse.mcp.server.Elicitation;
import io.quarkiverse.mcp.server.ElicitationRequest;
import io.quarkiverse.mcp.server.ElicitationRequest.SingleSelectEnumSchema;
import io.quarkiverse.mcp.server.ElicitationResponse;
import io.quarkiverse.mcp.server.Tool;
import io.quarkiverse.mcp.server.ToolArg;
import io.quarkiverse.mcp.server.ToolResponse;
import jakarta.inject.Inject;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/**
 * Spec 002: creates one finished timesheet entry. The user picks the project and the activity
 * via MCP elicitation; accepting the activity prompt is the confirmation. Fails closed: without
 * an explicit {@code accept} of an offered value, nothing is written.
 */
public class CreateTimesheetEntryTool {

    static final String NO_ELICITATION = "The MCP client does not support elicitation, so the entry cannot be "
            + "confirmed. Nothing was created.";
    static final String NOT_CONFIGURED = "Kimai is not configured: KIMAI_URL and KIMAI_API_TOKEN must be set.";
    static final String NO_PROJECT = "No visible project found in Kimai. Nothing was created.";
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

    /** The user's answer to one prompt: the picked value, or why nothing was picked. */
    private record Pick(String value, String notCreated) {
    }

    @Tool(name = "create_timesheet_entry",
            description = """
                    Creates one finished timesheet entry in Kimai for the user owning the API token. \
                    Project and activity are not arguments: the user picks both from lists and confirms \
                    the exact entry before anything is written; nothing is created unless the user accepts. \
                    The entry must lie between the 1st of the current month and now, must not cross \
                    midnight and must not overlap existing timesheets.""",
            annotations = @Tool.Annotations(readOnlyHint = false, destructiveHint = false, idempotentHint = false))
    ToolResponse createTimesheetEntry(
            @ToolArg(description = "Date of the entry, YYYY-MM-DD") String date,
            @ToolArg(description = "Local begin time, HH:mm (24 h)") String begin,
            @ToolArg(description = "Local end time, HH:mm (24 h), after begin on the same date") String end,
            @ToolArg(description = "Optional description of the work") Optional<String> description,
            Elicitation elicitation) {
        // 1. Elicitation capability: without it, the entry cannot be confirmed (fail closed).
        if (elicitation == null || !elicitation.isFormModeSupported()) {
            return ToolResponse.error(NO_ELICITATION);
        }
        // 2. Configuration.
        String url = kimaiUrl.filter(s -> !s.isBlank()).orElse(null);
        String token = apiToken.filter(s -> !s.isBlank()).orElse(null);
        if (url == null || token == null) {
            return ToolResponse.error(NOT_CONFIGURED);
        }
        // 3. Arguments.
        Validation validation = TimesheetEntry.validate(date, begin, end, clock);
        if (validation.error() != null) {
            return ToolResponse.error(validation.error());
        }
        TimesheetEntry entry = validation.entry();
        Optional<String> text = description == null ? Optional.empty() : description.filter(d -> !d.isBlank());
        String descriptionLine = "\nDescription: " + text.orElse("(none)");

        try {
            // 4. Overlap check over the surrounding days.
            List<ExistingTimesheet> existing = kimaiClient.fetchExistingTimesheets(url, token,
                    entry.date().minusDays(1).atStartOfDay(), entry.date().plusDays(1).atStartOfDay());
            Optional<ExistingTimesheet> overlap = entry.earliestOverlap(existing);
            if (overlap.isPresent()) {
                return ToolResponse.error("Overlaps existing timesheet " + overlap.get().id() + " ("
                        + TimesheetEntry.describe(overlap.get(), clock.getZone()) + "). Nothing was created.");
            }

            // 5. Visible projects, ordered by this month's use.
            List<Project> projects = kimaiClient.fetchVisibleProjects(url, token);
            LocalDateTime now = LocalDateTime.now(clock).truncatedTo(ChronoUnit.SECONDS);
            List<ExistingTimesheet> thisMonth = kimaiClient.fetchExistingTimesheets(url, token,
                    LocalDate.now(clock).withDayOfMonth(1).atStartOfDay(), now);
            if (projects.isEmpty()) {
                return ToolResponse.error(NO_PROJECT);
            }
            Map<String, Project> projectOptions = new LinkedHashMap<>();
            for (Project project : PickLists.orderProjects(projects, thisMonth)) {
                projectOptions.put(String.valueOf(project.id()), project);
            }

            // 6. Project prompt.
            String header = "\nDate: " + entry.date() + "\nTime: " + entry.timeRange();
            Map<String, String> projectTitles = new LinkedHashMap<>();
            projectOptions.forEach((id, project) -> projectTitles.put(id, title(project)));
            Pick projectPick = ask(elicitation, "Which project should this entry be booked on?" + header
                    + descriptionLine, "project", projectTitles);
            if (projectPick.notCreated() != null) {
                return ToolResponse.success(projectPick.notCreated());
            }
            Project project = projectOptions.get(projectPick.value());

            // 7. Visible activities of the picked project.
            List<Activity> activities = PickLists.orderActivities(
                    kimaiClient.fetchVisibleActivities(url, token, project.id()));
            if (activities.isEmpty()) {
                return ToolResponse.error("No visible activity found in Kimai for project \"" + project.name()
                        + "\". Nothing was created.");
            }
            Map<String, Activity> activityOptions = new LinkedHashMap<>();
            Map<String, String> activityTitles = new LinkedHashMap<>();
            for (Activity activity : activities) {
                activityOptions.put(String.valueOf(activity.id()), activity);
                activityTitles.put(String.valueOf(activity.id()), activity.name());
            }

            // 8. Activity prompt; accepting it is the confirmation.
            Pick activityPick = ask(elicitation, "Create this Kimai timesheet entry?" + header
                    + "\nProject: " + title(project) + descriptionLine
                    + "\nPick the activity and accept to create it.", "activity", activityTitles);
            if (activityPick.notCreated() != null) {
                return ToolResponse.success(activityPick.notCreated());
            }
            Activity activity = activityOptions.get(activityPick.value());

            // 9. The single write.
            long id = kimaiWriteClient.createTimesheet(entry.beginLocal(), entry.endLocal(), project.id(),
                    activity.id(), text);
            return ToolResponse.success("Created timesheet " + id + " on " + entry.date() + " " + entry.timeRange()
                    + ", project \"" + project.name() + "\", activity \"" + activity.name() + "\".");
        } catch (KimaiException e) {
            return ToolResponse.error(e.getMessage());
        }
    }

    private static String title(Project project) {
        return project.name() + " (" + project.customer() + ")";
    }

    /**
     * Asks the user to pick one of {@code options} (value to title, in display order). Only
     * {@code accept} with an offered value yields a pick; {@code decline} yields "declined";
     * {@code cancel}, a timeout, any failure or a value that wasn't offered yield "cancelled".
     */
    private static Pick ask(Elicitation elicitation, String message, String property, Map<String, String> options) {
        try {
            ElicitationRequest request = elicitation.requestBuilder()
                    .setMessage(message)
                    .addSchemaProperty(property, new SingleSelectEnumSchema(null, null,
                            List.copyOf(options.keySet()), List.copyOf(options.values()), true, null))
                    .build();
            ElicitationResponse response = request.sendAndAwait();
            if (response.action() == ElicitationResponse.Action.DECLINE) {
                return new Pick(null, DECLINED);
            }
            if (response.action() != ElicitationResponse.Action.ACCEPT || response.content() == null) {
                return new Pick(null, CANCELLED);
            }
            String value = response.content().getString(property);
            if (value == null || !options.containsKey(value)) {
                return new Pick(null, CANCELLED);
            }
            return new Pick(value, null);
        } catch (Exception e) {
            return new Pick(null, CANCELLED);
        }
    }
}
