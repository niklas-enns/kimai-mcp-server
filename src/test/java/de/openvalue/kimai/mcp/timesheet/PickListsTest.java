package de.openvalue.kimai.mcp.timesheet;

import static org.junit.jupiter.api.Assertions.assertEquals;

import de.openvalue.kimai.mcp.gaps.KimaiClient.Activity;
import de.openvalue.kimai.mcp.gaps.KimaiClient.ExistingTimesheet;
import de.openvalue.kimai.mcp.gaps.KimaiClient.Project;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;

class PickListsTest {

    private static ExistingTimesheet used(long project, String begin) {
        return new ExistingTimesheet(1, project, 7, null, OffsetDateTime.parse(begin), null);
    }

    private static List<Long> ids(List<Project> projects) {
        return projects.stream().map(Project::id).toList();
    }

    @Test
    void latestUsedProjectComesFirstAndCountsItsLatestTimesheet() {
        List<Project> projects = List.of(new Project(1, "A", "X"), new Project(2, "B", "X"), new Project(3, "C", "X"));
        List<ExistingTimesheet> timesheets = List.of(
                used(1, "2026-11-10T09:00:00+01:00"),
                used(2, "2026-11-12T09:00:00+01:00"),
                used(1, "2026-11-13T09:00:00+01:00"));

        assertEquals(List.of(1L, 2L, 3L), ids(PickLists.orderProjects(projects, timesheets)));
    }

    @Test
    void unusedProjectsAreSortedCaseInsensitivelyByNameThenCustomer() {
        List<Project> projects = List.of(new Project(1, "beta", "Z"), new Project(2, "Alpha", "b"),
                new Project(3, "alpha", "A"));

        assertEquals(List.of(3L, 2L, 1L), ids(PickLists.orderProjects(projects, List.of())));
    }

    @Test
    void timesheetsOfInvisibleProjectsAreIgnored() {
        List<Project> projects = List.of(new Project(1, "A", "X"));

        assertEquals(List.of(1L), ids(PickLists.orderProjects(projects, List.of(used(99, "2026-11-10T09:00:00Z")))));
    }

    @Test
    void activitiesAreSortedCaseInsensitively() {
        List<Activity> sorted = PickLists.orderActivities(List.of(new Activity(9, "meetings"),
                new Activity(7, "Development")));

        assertEquals(List.of(7L, 9L), sorted.stream().map(Activity::id).toList());
    }
}
