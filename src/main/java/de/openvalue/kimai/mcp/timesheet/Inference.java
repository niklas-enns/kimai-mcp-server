package de.openvalue.kimai.mcp.timesheet;

import de.openvalue.kimai.mcp.gaps.KimaiClient.Activity;
import de.openvalue.kimai.mcp.gaps.KimaiClient.ExistingTimesheet;
import de.openvalue.kimai.mcp.gaps.KimaiClient.Project;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Spec 002, rules 4a–4d: infers project and activity without asking the user. Pure logic
 * without I/O; each rule yields a value only if it is unambiguous.
 */
final class Inference {

    /** How a value was set (rule 4d), with the marker the success result shows for it. */
    enum Reason {
        HINT(" (inferred from hint)"),
        EARLIER_ENTRIES(" (inferred from earlier entries)"),
        ONLY_OPTION(" (only option)"),
        PICKED("");

        private final String marker;

        Reason(String marker) {
            this.marker = marker;
        }

        String marker() {
            return marker;
        }
    }

    /** An inferred value and the rule that inferred it. */
    record Inferred<T>(T value, Reason reason) {
    }

    private Inference() {
    }

    /** {@code <project name> (<customer name>)}. */
    static String title(Project project) {
        return project.name() + " (" + project.customer() + ")";
    }

    /**
     * Rule 4a: hint, then earlier entries, then only option.
     *
     * @param hint the {@code project} hint, already normalized (empty if absent)
     * @param description the entry's description, already normalized (empty if absent)
     */
    static Optional<Inferred<Project>> project(List<Project> visible, Optional<String> hint,
            Optional<String> description, List<ExistingTimesheet> recent) {
        if (hint.isPresent()) {
            Optional<Project> match = byHint(visible, hint.get(), p -> List.of(p.name(), title(p)), Inference::title);
            if (match.isPresent()) {
                return Optional.of(new Inferred<>(match.get(), Reason.HINT));
            }
        }
        List<ExistingTimesheet> matches = historyMatches(recent, description);
        Set<Long> projects = matches.stream().map(ExistingTimesheet::project).collect(Collectors.toSet());
        if (projects.size() == 1) {
            long id = projects.iterator().next();
            Optional<Project> project = visible.stream().filter(p -> p.id() == id).findFirst();
            if (project.isPresent()) {
                return Optional.of(new Inferred<>(project.get(), Reason.EARLIER_ENTRIES));
            }
        }
        if (visible.size() == 1) {
            return Optional.of(new Inferred<>(visible.get(0), Reason.ONLY_OPTION));
        }
        return Optional.empty();
    }

    /**
     * Rule 4b: hint, then earlier entries on {@code projectId}, then only option.
     *
     * @param visible the visible activities of the project
     * @param hint the {@code activity} hint, already normalized (empty if absent)
     * @param description the entry's description, already normalized (empty if absent)
     */
    static Optional<Inferred<Activity>> activity(List<Activity> visible, long projectId, Optional<String> hint,
            Optional<String> description, List<ExistingTimesheet> recent) {
        if (hint.isPresent()) {
            Optional<Activity> match = byHint(visible, hint.get(), a -> List.of(a.name()), Activity::name);
            if (match.isPresent()) {
                return Optional.of(new Inferred<>(match.get(), Reason.HINT));
            }
        }
        Set<Long> activities = historyMatches(recent, description).stream()
                .filter(t -> t.project() == projectId)
                .map(ExistingTimesheet::activity)
                .collect(Collectors.toSet());
        if (activities.size() == 1) {
            long id = activities.iterator().next();
            Optional<Activity> activity = visible.stream().filter(a -> a.id() == id).findFirst();
            if (activity.isPresent()) {
                return Optional.of(new Inferred<>(activity.get(), Reason.EARLIER_ENTRIES));
            }
        }
        if (visible.size() == 1) {
            return Optional.of(new Inferred<>(visible.get(0), Reason.ONLY_OPTION));
        }
        return Optional.empty();
    }

    /**
     * The single option one of whose {@code names} equals the hint (case-insensitive); otherwise
     * the single option whose {@code containsText} contains the hint (case-insensitive).
     */
    private static <T> Optional<T> byHint(List<T> options, String hint, Function<T, List<String>> names,
            Function<T, String> containsText) {
        String needle = lower(hint);
        List<T> exact = options.stream()
                .filter(o -> names.apply(o).stream().anyMatch(n -> lower(n).equals(needle)))
                .toList();
        if (exact.size() == 1) {
            return Optional.of(exact.get(0));
        }
        List<T> partial = options.stream()
                .filter(o -> lower(containsText.apply(o)).contains(needle))
                .toList();
        return partial.size() == 1 ? Optional.of(partial.get(0)) : Optional.empty();
    }

    /**
     * The recent timesheets: those of {@code fetched} that have ended by {@code now}. Running
     * timesheets and those ending after {@code now} are ignored; the order is kept.
     */
    static List<ExistingTimesheet> endedBy(List<ExistingTimesheet> fetched, Instant now) {
        return fetched.stream()
                .filter(t -> t.end() != null && !t.end().toInstant().isAfter(now))
                .toList();
    }

    /** Recent timesheets whose description, trimmed and case-insensitive, equals the entry's. */
    private static List<ExistingTimesheet> historyMatches(List<ExistingTimesheet> recent,
            Optional<String> description) {
        if (description.isEmpty()) {
            return List.of();
        }
        String wanted = lower(description.get().trim());
        return recent.stream()
                .filter(t -> t.description() != null && lower(t.description().trim()).equals(wanted))
                .toList();
    }

    private static String lower(String text) {
        return text.toLowerCase(Locale.ROOT);
    }
}
