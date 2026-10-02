package ing.master.teamplanner.solver;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/** Maps working-day indices (Mon–Fri) to dates. Day 0 is the first working day on or after the start date. */
public final class WorkCalendar {

    private final LocalDate monday;
    private final int offset;

    public WorkCalendar(LocalDate startDate) {
        LocalDate first = startDate;
        while (isWeekend(first)) {
            first = first.plusDays(1);
        }
        this.offset = first.getDayOfWeek().getValue() - 1;
        this.monday = first.minusDays(offset);
    }

    public LocalDate dateOf(int dayIndex) {
        int total = offset + dayIndex;
        int weeks = Math.floorDiv(total, 5);
        int dow = Math.floorMod(total, 5);
        return monday.plusWeeks(weeks).plusDays(dow);
    }

    /** Index of the last working day on or before {@code date}; negative if before day 0. */
    public int indexOnOrBefore(LocalDate date) {
        LocalDate d = date;
        while (isWeekend(d)) {
            d = d.minusDays(1);
        }
        long days = ChronoUnit.DAYS.between(monday, d);
        int weeks = (int) Math.floorDiv(days, 7);
        int dow = (int) Math.floorMod(days, 7);
        return weeks * 5 + dow - offset;
    }

    /** Index of the first working day on or after {@code date}, clamped to 0. */
    public int indexOnOrAfter(LocalDate date) {
        LocalDate d = date;
        while (isWeekend(d)) {
            d = d.plusDays(1);
        }
        return Math.max(0, indexOnOrBefore(d));
    }

    private static boolean isWeekend(LocalDate d) {
        DayOfWeek w = d.getDayOfWeek();
        return w == DayOfWeek.SATURDAY || w == DayOfWeek.SUNDAY;
    }
}
