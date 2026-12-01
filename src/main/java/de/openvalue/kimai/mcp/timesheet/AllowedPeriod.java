package de.openvalue.kimai.mcp.timesheet;

import java.time.LocalDate;

/** Spec 002: the allowed period in which {@code create_timesheet_entry} accepts entries. */
public final class AllowedPeriod {

    /** Length of the grace window and number of previous-month days it allows (spec 002, rule 3). */
    private static final int GRACE_DAYS = 3;

    private AllowedPeriod() {
    }

    /**
     * The first day of the allowed period: the third-to-last day of the previous month while
     * {@code today} is in the grace window (1st–3rd of the month), otherwise the 1st of the month.
     * The allowed period ends now.
     */
    public static LocalDate start(LocalDate today) {
        LocalDate firstOfMonth = today.withDayOfMonth(1);
        return today.getDayOfMonth() <= GRACE_DAYS ? firstOfMonth.minusDays(GRACE_DAYS) : firstOfMonth;
    }
}
