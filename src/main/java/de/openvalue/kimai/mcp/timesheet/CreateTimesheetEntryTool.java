package de.openvalue.kimai.mcp.timesheet;

import de.openvalue.kimai.mcp.gaps.KimaiClient;
import de.openvalue.kimai.mcp.gaps.KimaiClient.Activity;
import de.openvalue.kimai.mcp.gaps.KimaiClient.ExistingTimesheet;
import de.openvalue.kimai.mcp.gaps.KimaiClient.KimaiException;
import de.openvalue.kimai.mcp.gaps.KimaiClient.Project;
import de.openvalue.kimai.mcp.timesheet.Inference.Inferred;
import de.openvalue.kimai.mcp.timesheet.Inference.Reason;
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
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

/**
 * Spec 002: creates one finished timesheet entry. Project and activity are inferred where that is
 * unambiguous (rules 4a–4b) and written directly; whatever can't be inferred is picked by the user
 * via MCP elicitation. Fails closed: a prompt only continues on an explicit {@code accept} of an
 * offered value.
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

    /** How many of the latest timesheets the recent query asks for. */
    static final int RECENT_SIZE = 10;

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

    /**
     * What the prompts show, the visible projects (ID to project, in display order), the recent
     * timesheets and the hints used for inference.
     */
    private record Context(String url, String token, TimesheetEntry entry, Optional<String> description,
            Optional<String> projectHint, Optional<String> activityHint, String header, String descriptionLine,
            Map<String, Project> projects, List<ExistingTimesheet> recent) {

        String projectMessage() {
            return "Which project should this entry be booked on?" + header + descriptionLine;
        }

        String activityMessage(Project project) {
            return "Create this Kimai timesheet entry?" + header + "\nProject: " + Inference.title(project)
                    + descriptionLine + "\nPick the activity and accept to create it.";
        }

        Map<String, String> projectTitles() {
            Map<String, String> titles = new LinkedHashMap<>();
            projects.forEach((id, project) -> titles.put(id, Inference.title(project)));
            return titles;
        }

        Optional<Inferred<Project>> inferProject() {
            return Inference.project(List.copyOf(projects.values()), projectHint, description, recent);
        }

        Optional<Inferred<Activity>> inferActivity(Project project, Map<String, Activity> activities) {
            return Inference.activity(List.copyOf(activities.values()), project.id(), activityHint, description,
                    recent);
        }
    }

    @Tool(name = "create_timesheet_entry",
            description = """
                    Creates one finished timesheet entry in Kimai for the user owning the API token. \
                    Pass `project` and `activity` as names (not IDs) if they are known from the \
                    conversation. The tool infers project and activity from these names, from the \
                    latest entries with the same description, or because there is only one option, \
                    and then writes the entry directly; it asks the user only for what it can't infer. \
                    The result states what was set and why. The entry must lie between the 1st of the \
                    current month (on the 1st to 3rd of a month also the last three days of the \
                    previous month) and now, must not cross midnight and must not overlap existing \
                    timesheets.""",
            annotations = @Tool.Annotations(readOnlyHint = false, destructiveHint = false, idempotentHint = false))
    ToolResponse createTimesheetEntry(
            @ToolArg(description = "Date of the entry, YYYY-MM-DD") String date,
            @ToolArg(description = "Local begin time, HH:mm (24 h)") String begin,
            @ToolArg(description = "Local end time, HH:mm (24 h), after begin on the same date") String end,
            @ToolArg(description = "Optional description of the work") Optional<String> description,
            @ToolArg(description = "Optional project name (not an ID), if known from the conversation; "
                    + "matched against project and customer names") Optional<String> project,
            @ToolArg(description = "Optional activity name (not an ID), if known from the conversation")
            Optional<String> activity,
            Elicitation elicitation) {
        // 1. Configuration.
        String url = kimaiUrl.filter(s -> !s.isBlank()).orElse(null);
        String token = apiToken.filter(s -> !s.isBlank()).orElse(null);
        if (url == null || token == null) {
            return ToolResponse.error(NOT_CONFIGURED);
        }
        // 2. Arguments.
        Validation validation = TimesheetEntry.validate(date, begin, end, clock);
        if (validation.error() != null) {
            return ToolResponse.error(validation.error());
        }
        TimesheetEntry entry = validation.entry();
        Optional<String> text = present(description);
        Optional<String> projectHint = present(project);
        Optional<String> activityHint = present(activity);

        try {
            // 3. Overlap check over the surrounding days.
            List<ExistingTimesheet> existing = kimaiClient.fetchExistingTimesheets(url, token,
                    entry.date().minusDays(1).atStartOfDay(), entry.date().plusDays(1).atStartOfDay());
            Optional<ExistingTimesheet> overlap = entry.earliestOverlap(existing);
            if (overlap.isPresent()) {
                return ToolResponse.error("Overlaps existing timesheet " + overlap.get().id() + " ("
                        + TimesheetEntry.describe(overlap.get(), clock.getZone()) + "). Nothing was created.");
            }

            // 4. Visible projects and the recent timesheets (project order and history matches).
            List<Project> projects = kimaiClient.fetchVisibleProjects(url, token);
            LocalDateTime now = LocalDateTime.now(clock).truncatedTo(ChronoUnit.SECONDS);
            List<ExistingTimesheet> recent = Inference.endedBy(
                    kimaiClient.fetchRecentTimesheets(url, token, now, RECENT_SIZE), clock.instant());
            if (projects.isEmpty()) {
                return ToolResponse.error(NO_PROJECT);
            }
            Map<String, Project> projectOptions = new LinkedHashMap<>();
            for (Project visible : PickLists.orderProjects(projects, recent)) {
                projectOptions.put(String.valueOf(visible.id()), visible);
            }
            Context context = new Context(url, token, entry, text, projectHint, activityHint,
                    "\nDate: " + entry.date() + "\nTime: " + entry.timeRange(),
                    "\nDescription: " + text.orElse("(none)"), projectOptions, recent);

            boolean stateless = elicitation != null && !elicitation.isServerInitiatedRequestSupported();
            if (!stateless) {
                return promptDuringCall(elicitation, context);
            }
            return promptOverRounds(elicitation, context,
                    PromptState.of(date, begin, end, text, projectHint, activityHint));
        } catch (KimaiException e) {
            return ToolResponse.error(e.getMessage());
        }
    }

    /** Steps 5–8 with a stateful protocol version: needed prompts are sent during this call. */
    private ToolResponse promptDuringCall(Elicitation elicitation, Context context) throws KimaiException {
        // 5. Project inference, otherwise the project prompt.
        Optional<Inferred<Project>> inferredProject = context.inferProject();
        Inferred<Project> project;
        if (inferredProject.isPresent()) {
            project = inferredProject.get();
        } else {
            if (!canPrompt(elicitation)) {
                return ToolResponse.error(NO_ELICITATION);
            }
            Pick projectPick = ask(elicitation, context.projectMessage(), PROJECT, context.projectTitles());
            if (projectPick.notCreated() != null) {
                return ToolResponse.success(projectPick.notCreated());
            }
            project = new Inferred<>(context.projects().get(projectPick.value()), Reason.PICKED);
        }

        // 6. Visible activities of the project.
        Map<String, Activity> activities = activityOptions(context, project.value());
        if (activities.isEmpty()) {
            return noActivity(project.value());
        }

        // 7. Activity inference, otherwise the activity prompt.
        Optional<Inferred<Activity>> inferredActivity = context.inferActivity(project.value(), activities);
        if (inferredActivity.isPresent()) {
            return create(context, project, inferredActivity.get());
        }
        if (!canPrompt(elicitation)) {
            return ToolResponse.error(NO_ELICITATION);
        }
        Pick activityPick = ask(elicitation, context.activityMessage(project.value()), ACTIVITY,
                activityTitles(activities));
        if (activityPick.notCreated() != null) {
            return ToolResponse.success(activityPick.notCreated());
        }

        // 8. The single write.
        return create(context, project, new Inferred<>(activities.get(activityPick.value()), Reason.PICKED));
    }

    /**
     * Steps 5–8 with a stateless protocol version (spec 002, rules 14b–14f). Steps 1–4 already
     * ran again in this round; which prompt is answered follows from the echoed request state,
     * which is checked against this call's arguments and never trusted beyond that.
     */
    private ToolResponse promptOverRounds(Elicitation elicitation, Context context, PromptState expected)
            throws KimaiException {
        String rawState = elicitation.requestState();
        if (rawState == null) {
            // First round: infer the project, otherwise ask for it.
            Optional<Inferred<Project>> inferredProject = context.inferProject();
            if (inferredProject.isPresent()) {
                return activityStep(elicitation, context, expected, inferredProject.get());
            }
            if (!canPrompt(elicitation)) {
                return ToolResponse.error(NO_ELICITATION);
            }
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
            // 5. The project prompt was answered.
            Pick projectPick = evaluate(elicitation, PROJECT, context.projectTitles());
            if (projectPick.notCreated() != null) {
                return ToolResponse.success(projectPick.notCreated());
            }
            return activityStep(elicitation, context, expected,
                    new Inferred<>(context.projects().get(projectPick.value()), Reason.PICKED));
        }

        // 7. The activity prompt was answered; the bound project must still be visible.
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

        // 8. The single write; the project is reported as it was set in the earlier round.
        return create(context, new Inferred<>(project, state.get().projectReason()),
                new Inferred<>(activities.get(activityPick.value()), Reason.PICKED));
    }

    /**
     * Steps 6–8 in a stateless round once the project is known: writes if the activity is
     * inferred, otherwise ends the round with the activity prompt.
     */
    private ToolResponse activityStep(Elicitation elicitation, Context context, PromptState expected,
            Inferred<Project> project) throws KimaiException {
        Map<String, Activity> activities = activityOptions(context, project.value());
        if (activities.isEmpty()) {
            return noActivity(project.value());
        }
        Optional<Inferred<Activity>> inferredActivity = context.inferActivity(project.value(), activities);
        if (inferredActivity.isPresent()) {
            return create(context, project, inferredActivity.get());
        }
        if (!canPrompt(elicitation)) {
            return ToolResponse.error(NO_ELICITATION);
        }
        throw elicitation.inputRequired()
                .addElicitationRequest(ACTIVITY, request(elicitation, context.activityMessage(project.value()),
                        ACTIVITY, activityTitles(activities)))
                .setRequestState(expected.withProject(String.valueOf(project.value().id()), project.reason())
                        .encode())
                .build();
    }

    /** Rule 9: prompts need the client's elicitation capability (form mode). */
    private static boolean canPrompt(Elicitation elicitation) {
        return elicitation != null && elicitation.isFormModeSupported();
    }

    /** Missing, empty or blank-only values are absent. */
    private static Optional<String> present(Optional<String> value) {
        return value == null ? Optional.empty() : value.filter(v -> !v.isBlank());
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

    private ToolResponse create(Context context, Inferred<Project> project, Inferred<Activity> activity)
            throws KimaiException {
        TimesheetEntry entry = context.entry();
        long id = kimaiWriteClient.createTimesheet(entry.beginLocal(), entry.endLocal(), project.value().id(),
                activity.value().id(), context.description());
        return ToolResponse.success("Created timesheet " + id + " on " + entry.date() + " " + entry.timeRange()
                + ", project \"" + Inference.title(project.value()) + "\"" + project.reason().marker()
                + ", activity \"" + activity.value().name() + "\"" + activity.reason().marker() + ".");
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
