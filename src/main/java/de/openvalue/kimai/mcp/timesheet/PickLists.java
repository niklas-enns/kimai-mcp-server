package de.openvalue.kimai.mcp.timesheet;

import de.openvalue.kimai.mcp.gaps.KimaiClient.Activity;
import de.openvalue.kimai.mcp.gaps.KimaiClient.ExistingTimesheet;
import de.openvalue.kimai.mcp.gaps.KimaiClient.Project;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Spec 002, rule 4: the order in which projects and activities are offered to the user. */
final class PickLists {

    private static final Comparator<String> IGNORE_CASE = String.CASE_INSENSITIVE_ORDER;

    private PickLists() {
    }

    /**
     * Projects with timesheets in {@code recentTimesheets} first (latest timesheet first), then
     * all others alphabetically by name, then by customer name (both case-insensitive).
     */
    static List<Project> orderProjects(List<Project> projects, List<ExistingTimesheet> recentTimesheets) {
        Map<Long, Instant> latestUse = new HashMap<>();
        for (ExistingTimesheet timesheet : recentTimesheets) {
            latestUse.merge(timesheet.project(), timesheet.begin().toInstant(),
                    (a, b) -> a.isAfter(b) ? a : b);
        }
        Comparator<Project> alphabetical = Comparator.comparing(Project::name, IGNORE_CASE)
                .thenComparing(Project::customer, IGNORE_CASE)
                .thenComparingLong(Project::id);
        List<Project> used = new ArrayList<>();
        List<Project> unused = new ArrayList<>();
        for (Project project : projects) {
            (latestUse.containsKey(project.id()) ? used : unused).add(project);
        }
        used.sort(Comparator.comparing((Project p) -> latestUse.get(p.id())).reversed().thenComparing(alphabetical));
        unused.sort(alphabetical);
        used.addAll(unused);
        return used;
    }

    /** Activities alphabetically by name (case-insensitive). */
    static List<Activity> orderActivities(List<Activity> activities) {
        List<Activity> sorted = new ArrayList<>(activities);
        sorted.sort(Comparator.comparing(Activity::name, IGNORE_CASE).thenComparingLong(Activity::id));
        return sorted;
    }
}
