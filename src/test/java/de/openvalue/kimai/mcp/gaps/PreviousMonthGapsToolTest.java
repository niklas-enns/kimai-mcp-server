package de.openvalue.kimai.mcp.gaps;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class PreviousMonthGapsToolTest {

    @Test
    void bookableFromIsThirdToLastDayOfPreviousMonthInGraceWindow() {
        LocalDate from = LocalDate.of(2026, 11, 1);
        assertEquals(LocalDate.of(2026, 11, 28), PreviousMonthGapsTool.bookableFrom(LocalDate.of(2026, 12, 1), from));
        assertEquals(LocalDate.of(2026, 11, 28), PreviousMonthGapsTool.bookableFrom(LocalDate.of(2026, 12, 3), from));
    }

    @Test
    void nothingOfThePreviousMonthIsBookableAfterTheGraceWindow() {
        LocalDate from = LocalDate.of(2026, 11, 1);
        LocalDate bookableFrom = PreviousMonthGapsTool.bookableFrom(LocalDate.of(2026, 12, 4), from);
        assertEquals(LocalDate.of(2026, 12, 1), bookableFrom);
    }

    @Test
    void graceWindowAfterShortFebruary() {
        LocalDate from = LocalDate.of(2027, 2, 1);
        assertEquals(LocalDate.of(2027, 2, 26), PreviousMonthGapsTool.bookableFrom(LocalDate.of(2027, 3, 2), from));
    }
}
