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
import org.jboss.logging.Logger;

/**
 * Spec 002: creates one finished timesheet entry. The user picks the project and the activity
 * via MCP elicitation; accepting the activity prompt is the confirmation. Fails closed: without
 * an explicit {@code accept} of an offered value, nothing is written.
 *
 * <p>With a stateful protocol version the prompts are sent as {@code elicitation/create}
 * requests during the call. With a stateless one (MRTR) each prompt ends a round with an
 * {@code input_required} result, and the client retries the call with the answer and the
 * echoed {@link PromptState}.
 */
public class CreateTimesheetEntryTool {

    private static final Logger LOG = Logger.getLogger(CreateTimesheetEntryTool.class);

    static final String NO_ELICITATION = "The MCP client does not support elicitation, so the entry cannot be "
            + "confirmed. Nothing was created.";
    static final String NOT_CONFIGURED = "Kimai is not configured: KIMAI_URL and KIMAI_API_TOKEN must be set.";
    static final String NO_PROJECT = "No visible project found in Kimai. Nothing was created.";
    static final String DECLINED = "Not created: the user declined the entry.";
    static final String CANCELLED = "Not created: the confirmation was cancelled.";

    static final String PROJECT = "project";
    static final String ACTIVITY = "activity";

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

    /** What both prompts show, and the projects on offer (ID to project, in display order). */
    private record Context(String url, String token, TimesheetEntry entry, Optional<String> description,
            String header, String descriptionLine, Map<String, Project> projects) {

        String projectMessage() {
            return "Which project should this entry be booked on?" + header + descriptionLine;
        }

        String activityMessage(Project project) {
            return "Create this Kimai timesheet entry?" + header + "\nProject: " + title(project) + descriptionLine
                    + "\nPick the activity and accept to create it.";
        }

        Map<String, String> projectTitles() {
            Map<String, String> titles = new LinkedHashMap<>();
            projects.forEach((id, project) -> titles.put(id, title(project)));
            return titles;
        }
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
            Context context = new Context(url, token, entry, text,
                    "\nDate: " + entry.date() + "\nTime: " + entry.timeRange(),
                    "\nDescription: " + text.orElse("(none)"), projectOptions);

            if (elicitation.isServerInitiatedRequestSupported()) {
                return promptDuringCall(elicitation, context);
            }
            return promptOverRounds(elicitation, context, PromptState.of(date, begin, end, text));
        } catch (KimaiException e) {
            return ToolResponse.error(e.getMessage());
        }
    }

    /** Steps 6–9 with a stateful protocol version: both prompts are sent during this call. */
    private ToolResponse promptDuringCall(Elicitation elicitation, Context context) throws KimaiException {
        // 6. Project prompt.
        Pick projectPick = ask(elicitation, context.projectMessage(), PROJECT, context.projectTitles());
        if (projectPick.notCreated() != null) {
            return ToolResponse.success(projectPick.notCreated());
        }
        Project project = context.projects().get(projectPick.value());

        // 7. Visible activities of the picked project.
        Map<String, Activity> activities = activityOptions(context, project);
        if (activities.isEmpty()) {
            return noActivity(project);
        }

        // 8. Activity prompt; accepting it is the confirmation.
        Pick activityPick = ask(elicitation, context.activityMessage(project), ACTIVITY, activityTitles(activities));
        if (activityPick.notCreated() != null) {
            return ToolResponse.success(activityPick.notCreated());
        }

        // 9. The single write.
        return create(context, project, activities.get(activityPick.value()));
    }

    /**
     * Steps 6–9 with a stateless protocol version (spec 002, rules 14b–14f). Steps 1–5 already
     * ran again in this round; which prompt is answered follows from the echoed request state,
     * which is checked against this call's arguments and never trusted beyond that.
     */
    private ToolResponse promptOverRounds(Elicitation elicitation, Context context, PromptState expected)
            throws KimaiException {
        String rawState = elicitation.requestState();
        if (rawState == null) {
            // First round: ask for the project.
            throw elicitation.inputRequired()
                    .addElicitationRequest(PROJECT, request(elicitation, context.projectMessage(), PROJECT,
                            context.projectTitles()))
                    .setRequestState(expected.encode())
                    .build();
        }
        Optional<PromptState> state = PromptState.decode(rawState).filter(expected::sameEntry);
        if (state.isEmpty()) {
            return ToolResponse.success(CANCELLED);
        }

        if (state.get().project() == null) {
            // 6. The project prompt was answered.
            Pick projectPick = evaluate(elicitation, PROJECT, context.projectTitles());
            if (projectPick.notCreated() != null) {
                return ToolResponse.success(projectPick.notCreated());
            }
            Project project = context.projects().get(projectPick.value());
            // 7. Visible activities of the picked project, then 8. ask for the activity.
            Map<String, Activity> activities = activityOptions(context, project);
            if (activities.isEmpty()) {
                return noActivity(project);
            }
            throw elicitation.inputRequired()
                    .addElicitationRequest(ACTIVITY, request(elicitation, context.activityMessage(project), ACTIVITY,
                            activityTitles(activities)))
                    .setRequestState(expected.withProject(projectPick.value()).encode())
                    .build();
        }

        // 8. The activity prompt was answered; the picked project must still be on offer.
        Project project = context.projects().get(state.get().project());
        if (project == null) {
            return ToolResponse.success(CANCELLED);
        }
        Map<String, Activity> activities = activityOptions(context, project);
        if (activities.isEmpty()) {
            return noActivity(project);
        }
        Pick activityPick = evaluate(elicitation, ACTIVITY, activityTitles(activities));
        if (activityPick.notCreated() != null) {
            return ToolResponse.success(activityPick.notCreated());
        }

        // 9. The single write.
        return create(context, project, activities.get(activityPick.value()));
    }

    private Map<String, Activity> activityOptions(Context context, Project project) throws KimaiException {
        Map<String, Activity> options = new LinkedHashMap<>();
        for (Activity activity : PickLists.orderActivities(
                kimaiClient.fetchVisibleActivities(context.url(), context.token(), project.id()))) {
            options.put(String.valueOf(activity.id()), activity);
        }
        return options;
    }

    private static Map<String, String> activityTitles(Map<String, Activity> activities) {
        Map<String, String> titles = new LinkedHashMap<>();
        activities.forEach((id, activity) -> titles.put(id, activity.name()));
        return titles;
    }

    private static ToolResponse noActivity(Project project) {
        return ToolResponse.error("No visible activity found in Kimai for project \"" + project.name()
                + "\". Nothing was created.");
    }

    private ToolResponse create(Context context, Project project, Activity activity) throws KimaiException {
        TimesheetEntry entry = context.entry();
        long id = kimaiWriteClient.createTimesheet(entry.beginLocal(), entry.endLocal(), project.id(),
                activity.id(), context.description());
        return ToolResponse.success("Created timesheet " + id + " on " + entry.date() + " " + entry.timeRange()
                + ", project \"" + project.name() + "\", activity \"" + activity.name() + "\".");
    }

    private static String title(Project project) {
        return project.name() + " (" + project.customer() + ")";
    }

    /** A single-select prompt for {@code property} over {@code options} (value to title, in display order). */
    private static ElicitationRequest request(Elicitation elicitation, String message, String property,
            Map<String, String> options) {
        return elicitation.requestBuilder()
                .setMessage(message)
                .addSchemaProperty(property, new SingleSelectEnumSchema(null, null,
                        List.copyOf(options.keySet()), List.copyOf(options.values()), true, null))
                .build();
    }

    /** Sends the prompt during the call (stateful protocol versions) and evaluates the answer. */
    private static Pick ask(Elicitation elicitation, String message, String property, Map<String, String> options) {
        try {
            return pick(request(elicitation, message, property, options).sendAndAwait(), property, options);
        } catch (Exception e) {
            return failed(property, e);
        }
    }

    /** Evaluates the answer under {@code property} in this round's {@code inputResponses} (stateless versions). */
    private static Pick evaluate(Elicitation elicitation, String property, Map<String, String> options) {
        try {
            return pick(elicitation.inputResponses().getElicitationResponse(property), property, options);
        } catch (Exception e) {
            return failed(property, e);
        }
    }

    /**
     * Only {@code accept} with an offered value yields a pick; {@code decline} yields "declined";
     * {@code cancel}, a missing answer or a value that wasn't offered yield "cancelled".
     */
    private static Pick pick(ElicitationResponse response, String property, Map<String, String> options) {
        if (response == null) {
            return new Pick(null, CANCELLED);
        }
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
    }

    /** Spec 002, rule 14a: an elicitation failure is logged (class and message only), then treated as cancel. */
    private static Pick failed(String property, Exception e) {
        LOG.warnf("The %s prompt failed: %s: %s", property, e.getClass().getName(), e.getMessage());
        return new Pick(null, CANCELLED);
    }
}
