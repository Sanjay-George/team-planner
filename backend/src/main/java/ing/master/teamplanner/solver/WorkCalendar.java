package ing.master.teamplanner.solver;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.Collection;
import java.util.Set;

/**
 * Maps working-day indices (Mon–Fri, without holidays) to dates. Day 0 is the first working day on or after the start
 * date. Weekdays are counted arithmetically; holidays are a short sorted list skipped on top of that.
 */
public final class WorkCalendar {

    private final LocalDate monday;
    private final int offset;
    private final Set<LocalDate> holidays;
    /** Weekday index (Mon–Fri arithmetic, 0 = start) of each holiday on or after the start, ascending. */
    private final int[] holidayWeekdays;

    public WorkCalendar(LocalDate startDate) {
        this(startDate, Set.of());
    }

    public WorkCalendar(LocalDate startDate, Collection<LocalDate> holidays) {
        LocalDate first = startDate;
        while (isWeekend(first)) {
            first = first.plusDays(1);
        }
        this.offset = first.getDayOfWeek().getValue() - 1;
        this.monday = first.minusDays(offset);
        this.holidays = Set.copyOf(holidays);
        this.holidayWeekdays = this.holidays.stream().filter(d -> !isWeekend(d)).mapToInt(this::weekdayIndex)
                .filter(i -> i >= 0).sorted().toArray();
    }

    public LocalDate dateOf(int dayIndex) {
        int total = offset + weekdayOf(dayIndex);
        int weeks = Math.floorDiv(total, 5);
        int dow = Math.floorMod(total, 5);
        return monday.plusWeeks(weeks).plusDays(dow);
    }

    /** Index of the last working day on or before {@code date}; negative if before day 0. */
    public int indexOnOrBefore(LocalDate date) {
        LocalDate d = date;
        while (!isWorkingDay(d)) {
            d = d.minusDays(1);
        }
        int weekday = weekdayIndex(d);
        return weekday - holidaysBefore(weekday);
    }

    /** Index of the first working day on or after {@code date}, clamped to 0. */
    public int indexOnOrAfter(LocalDate date) {
        LocalDate d = date;
        while (!isWorkingDay(d)) {
            d = d.plusDays(1);
        }
        return Math.max(0, indexOnOrBefore(d));
    }

    public boolean isWorkingDay(LocalDate d) {
        return !isWeekend(d) && !holidays.contains(d);
    }

    /** Mon–Fri index of a weekday, counted from day 0 as if there were no holidays. */
    private int weekdayIndex(LocalDate weekday) {
        long days = ChronoUnit.DAYS.between(monday, weekday);
        int weeks = (int) Math.floorDiv(days, 7);
        int dow = (int) Math.floorMod(days, 7);
        return weeks * 5 + dow - offset;
    }

    /** The weekday index of working day {@code dayIndex}: past every holiday on or before it. */
    private int weekdayOf(int dayIndex) {
        int weekday = dayIndex;
        for (int h : holidayWeekdays) {
            if (h > weekday) {
                break;
            }
            weekday++;
        }
        return weekday;
    }

    private int holidaysBefore(int weekday) {
        int i = Arrays.binarySearch(holidayWeekdays, weekday);
        return i >= 0 ? i : -i - 1;
    }

    private static boolean isWeekend(LocalDate d) {
        DayOfWeek w = d.getDayOfWeek();
        return w == DayOfWeek.SATURDAY || w == DayOfWeek.SUNDAY;
    }
}
