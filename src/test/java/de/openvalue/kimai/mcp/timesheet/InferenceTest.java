package de.openvalue.kimai.mcp.timesheet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import de.openvalue.kimai.mcp.gaps.KimaiClient.Activity;
import de.openvalue.kimai.mcp.gaps.KimaiClient.ExistingTimesheet;
import de.openvalue.kimai.mcp.gaps.KimaiClient.Project;
import de.openvalue.kimai.mcp.timesheet.Inference.Inferred;
import de.openvalue.kimai.mcp.timesheet.Inference.Reason;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class InferenceTest {

    private static final Project RELAUNCH = new Project(12, "Website Relaunch", "ACME");
    private static final Project RELAUNCH_GLOBEX = new Project(13, "Website Relaunch", "Globex");
    private static final Project ACCOUNTING = new Project(20, "Accounting", "Internal");
    private static final Activity DEVELOPMENT = new Activity(7, "Development");
    private static final Activity DEV_SUPPORT = new Activity(9, "Development Support");
    private static final Activity MEETINGS = new Activity(8, "Meetings");

    private static ExistingTimesheet history(long project, long activity, String description) {
        return new ExistingTimesheet(1, project, activity, description,
                OffsetDateTime.parse("2026-11-10T09:00:00+01:00"), OffsetDateTime.parse("2026-11-10T10:00:00+01:00"));
    }

    private static Optional<Inferred<Project>> project(List<Project> visible, String hint, String description,
            List<ExistingTimesheet> recent) {
        return Inference.project(visible, Optional.ofNullable(hint), Optional.ofNullable(description), recent);
    }

    private static Optional<Inferred<Activity>> activity(List<Activity> visible, String hint, String description,
            List<ExistingTimesheet> recent) {
        return Inference.activity(visible, 12, Optional.ofNullable(hint), Optional.ofNullable(description), recent);
    }

    @Test
    void recentTimesheetsIgnoreRunningAndFutureEndingEntries() {
        Instant now = OffsetDateTime.parse("2026-11-18T10:00:00+01:00").toInstant();
        ExistingTimesheet endsNow = new ExistingTimesheet(1, 12, 7, null,
                OffsetDateTime.parse("2026-11-18T09:00:00+01:00"), OffsetDateTime.parse("2026-11-18T10:00:00+01:00"));
        ExistingTimesheet endsLater = new ExistingTimesheet(2, 20, 8, null,
                OffsetDateTime.parse("2026-11-18T09:00:00+01:00"), OffsetDateTime.parse("2026-11-18T11:00:00+01:00"));
        ExistingTimesheet running = new ExistingTimesheet(3, 20, 8, null,
                OffsetDateTime.parse("2026-11-18T08:00:00+01:00"), null);
        ExistingTimesheet earlier = history(12, 7, "x");
        assertEquals(List.of(endsNow, earlier),
                Inference.endedBy(List.of(endsLater, endsNow, running, earlier), now));
    }

    @Test
    void projectHintMatchesNameCaseInsensitively() {
        assertEquals(new Inferred<>(RELAUNCH, Reason.HINT),
                project(List.of(RELAUNCH, ACCOUNTING), "website relaunch", null, List.of()).orElseThrow());
    }

    @Test
    void projectHintMatchesExactTitleAmongSameNames() {
        assertEquals(new Inferred<>(RELAUNCH_GLOBEX, Reason.HINT),
                project(List.of(RELAUNCH, RELAUNCH_GLOBEX), "Website Relaunch (Globex)", null, List.of())
                        .orElseThrow());
    }

    @Test
    void projectHintMatchesCustomerViaTitleSubstring() {
        assertEquals(RELAUNCH, project(List.of(RELAUNCH, ACCOUNTING), "acme", null, List.of()).orElseThrow().value());
    }

    @Test
    void ambiguousProjectHintIsIgnored() {
        assertTrue(project(List.of(RELAUNCH, RELAUNCH_GLOBEX), "website", null, List.of()).isEmpty());
    }

    @Test
    void unmatchedHintFallsBackToHistory() {
        assertEquals(new Inferred<>(RELAUNCH, Reason.EARLIER_ENTRIES),
                project(List.of(RELAUNCH, ACCOUNTING), "Foo", " fix LOGIN bug ",
                        List.of(history(12, 7, "Fix login bug"))).orElseThrow());
    }

    @Test
    void disagreeingHistoryInfersNoProject() {
        assertTrue(project(List.of(RELAUNCH, ACCOUNTING), null, "Fix login bug",
                List.of(history(12, 7, "Fix login bug"), history(20, 7, "Fix login bug"))).isEmpty());
    }

    @Test
    void historyOfInvisibleProjectIsNotUsed() {
        assertTrue(project(List.of(RELAUNCH, ACCOUNTING), null, "Fix login bug",
                List.of(history(99, 7, "Fix login bug"))).isEmpty());
    }

    @Test
    void historyWithoutDescriptionNeverMatches() {
        assertTrue(project(List.of(RELAUNCH, ACCOUNTING), null, null, List.of(history(12, 7, null))).isEmpty());
    }

    @Test
    void singleProjectIsOnlyOption() {
        assertEquals(new Inferred<>(RELAUNCH, Reason.ONLY_OPTION),
                project(List.of(RELAUNCH), null, null, List.of()).orElseThrow());
    }

    @Test
    void exactActivityNameWinsOverSubstring() {
        assertEquals(new Inferred<>(DEVELOPMENT, Reason.HINT),
                activity(List.of(DEVELOPMENT, DEV_SUPPORT), "development", null, List.of()).orElseThrow());
    }

    @Test
    void ambiguousActivitySubstringIsIgnored() {
        assertTrue(activity(List.of(DEVELOPMENT, DEV_SUPPORT), "dev", null, List.of()).isEmpty());
    }

    @Test
    void activityHistoryOnlyCountsTheProject() {
        assertEquals(new Inferred<>(DEVELOPMENT, Reason.EARLIER_ENTRIES),
                activity(List.of(DEVELOPMENT, MEETINGS), null, "Fix login bug",
                        List.of(history(12, 7, "Fix login bug"), history(20, 8, "Fix login bug"))).orElseThrow());
    }

    @Test
    void disagreeingActivityHistoryInfersNothing() {
        assertTrue(activity(List.of(DEVELOPMENT, MEETINGS), null, "Fix login bug",
                List.of(history(12, 7, "Fix login bug"), history(12, 8, "Fix login bug"))).isEmpty());
    }

    @Test
    void singleActivityIsOnlyOption() {
        assertEquals(new Inferred<>(DEVELOPMENT, Reason.ONLY_OPTION),
                activity(List.of(DEVELOPMENT), null, null, List.of()).orElseThrow());
    }
}
