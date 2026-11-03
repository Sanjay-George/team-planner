package ing.master.teamplanner.solver;

import static ing.master.teamplanner.solver.TestScenarios.d;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import ing.master.teamplanner.api.Dtos.HolidayDto;
import ing.master.teamplanner.api.Dtos.SizeStep;
import ing.master.teamplanner.service.ProblemBuilder;
import ing.master.teamplanner.service.ResultBuilder;
import ing.master.teamplanner.solver.ScheduleSimulator.Segment;

class ScheduleSimulatorTest {

    private static List<Segment> segmentsOf(ScheduleSimulator.Result r, int task) {
        return r.segments().stream().filter(x -> x.task() == task).toList();
    }

    /** Simulates the tasks in {@code order}, each taking its maximum when people are free. */
    private static ScheduleSimulator.Result run(TestScenarios s, UUID... order) {
        SimModel m = ProblemBuilder.build(s.doc(), null).model();
        int[] idx = new int[order.length];
        for (int i = 0; i < order.length; i++) {
            idx[i] = s.index(order[i]);
        }
        return ScheduleSimulator.simulate(m, m.extrasAfterTasks(idx), true);
    }

    @Test
    void slowestGroupSetsDuration() {
        var s = new TestScenarios();
        UUID dev = s.group("dev", "2");
        UUID po = s.group("po", "3");
        UUID p = s.project("p", 1);
        UUID t = s.task(p, "t", List.of(), d(dev, "20", "1"), d(po, "5", "1"));

        var r = run(s, t);
        assertEquals(0, r.start()[0]);
        assertEquals(19, r.end()[0]);
        assertEquals(0, r.unfinished());
    }

    @Test
    void taskStartsWithWhoeverIsFreeAndGrowsWhenMoreAre() {
        var s = new TestScenarios();
        UUID dev = s.group("dev", "3");
        UUID p = s.project("p", 1);
        UUID a = s.task(p, "a", List.of(), d(dev, "10", "2"));
        UUID b = s.task(p, "b", List.of(), d(dev, "10", "2"));

        var r = run(s, a, b);
        assertEquals(4, r.end()[s.index(a)]);
        // b doesn't wait for two devs: it starts with the one left over and gets the second when a is done.
        assertEquals(0, r.start()[s.index(b)]);
        assertEquals(List.of(new Segment(1, 0, 0, 4, 1), new Segment(1, 0, 5, 7, 2)), segmentsOf(r, s.index(b)));
    }

    @Test
    void taskEarlierInTheOrderTakesPeopleFromRunningOnes() {
        var s = new TestScenarios();
        UUID dev = s.group("dev", "2");
        UUID p = s.project("p", 1);
        UUID prep = s.task(p, "prep", List.of(), d(dev, "2", "1"));
        UUID urgent = s.task(p, "urgent", List.of(prep), d(dev, "10", "2"));
        UUID later = s.task(p, "later", List.of(), d(dev, "20", "2"));

        var r = run(s, prep, urgent, later);
        assertEquals(2, r.start()[s.index(urgent)]);
        assertEquals(6, r.end()[s.index(urgent)]);
        // later works with the dev prep leaves free, pauses while urgent needs both, then gets both.
        assertEquals(List.of(new Segment(2, 0, 0, 1, 1), new Segment(2, 0, 7, 15, 2)), segmentsOf(r, s.index(later)));
    }

    @Test
    void teamsStartTheirPartOfATaskIndependently() {
        var s = new TestScenarios();
        UUID dev = s.group("dev", "1");
        UUID po = s.group("po", "1");
        UUID p = s.project("p", 1);
        UUID x = s.task(p, "x", List.of(), d(dev, "10", "1"));
        UUID y = s.task(p, "y", List.of(), d(dev, "2", "1"), d(po, "5", "1"));

        var r = run(s, x, y);
        // PO starts on y right away; Dev joins when x is done.
        assertEquals(0, r.start()[s.index(y)]);
        assertEquals(11, r.end()[s.index(y)]);
        assertEquals(List.of(new Segment(1, 0, 10, 11, 1), new Segment(1, 1, 0, 4, 1)),
                segmentsOf(r, s.index(y)).stream().sorted(java.util.Comparator.comparingInt(Segment::group)).toList());
    }

    @Test
    void parallelShareMakesBiggerCrewsLessEfficient() {
        var s = new TestScenarios();
        s.parallelPct = 80;
        UUID dev = s.group("dev", "8");
        UUID p = s.project("p", 1);
        UUID one = s.task(p, "one", List.of(), d(dev, "20", "1"));
        UUID two = s.task(p, "two", List.of(), d(dev, "20", "2"));
        UUID three = s.task(p, "three", List.of(), d(dev, "20", "3"));
        UUID serial = s.task(p, "serial", null, 0, List.of(), d(dev, "20", "2"));

        var r = run(s, one, two, three, serial);
        // days = person-days × (p + people × (1 − p)) / people, rounded up
        assertEquals(19, r.end()[s.index(one)]);
        assertEquals(11, r.end()[s.index(two)]); // 20 × 1.2 / 2 = 12
        assertEquals(9, r.end()[s.index(three)]); // 20 × 1.4 / 3 = 9.3
        assertEquals(19, r.end()[s.index(serial)]); // 0% parallel: a second person adds nothing
    }

    @Test
    void extraPersonGoesWhereTheOrderPutsIt() {
        var s = new TestScenarios();
        s.parallelPct = 80;
        UUID dev = s.group("dev", "2");
        UUID p = s.project("p", 1);
        UUID a = s.task(p, "a", List.of(), d(dev, "10", "2"));
        UUID b = s.task(p, "b", List.of(), d(dev, "10", "2"));
        SimModel m = ProblemBuilder.build(s.doc(), null).model();
        assertEquals(2, m.extraTask().length);

        // a's extra right after a: a takes both devs (10 × 1.2 / 2 = 6 days), then b does.
        var greedy = ScheduleSimulator.simulate(m, m.extrasAfterTasks(new int[] {0, 1}), false);
        assertEquals(5, greedy.end()[s.index(a)]);
        assertEquals(11, greedy.end()[s.index(b)]);
        // Extras last: one dev each, both done in 10 days.
        var spread = ScheduleSimulator.simulate(m, new int[] {0, 1, 2, 3}, false);
        assertEquals(9, spread.end()[s.index(a)]);
        assertEquals(9, spread.end()[s.index(b)]);
    }

    @Test
    void extraPersonJoinsWhenNobodyElseNeedsThem() {
        var s = new TestScenarios();
        s.parallelPct = 80;
        UUID dev = s.group("dev", "2");
        UUID p = s.project("p", 1);
        UUID a = s.task(p, "a", List.of(), d(dev, "2", "1"));
        UUID b = s.task(p, "b", List.of(), d(dev, "10", "2"));
        SimModel m = ProblemBuilder.build(s.doc(), null).model();

        // b's extra is last, yet b gets the second dev as soon as a is done.
        var r = ScheduleSimulator.simulate(m, new int[] {0, 1, 2}, true);
        assertEquals(List.of(new Segment(1, 0, 0, 1, 1), new Segment(1, 0, 2, 6, 2)), segmentsOf(r, s.index(b)));
    }

    @Test
    void warmStartKeepsWhereTheExtrasWere() {
        var s = new TestScenarios();
        UUID dev = s.group("dev", "4");
        UUID p = s.project("p", 1);
        s.task(p, "a", List.of(), d(dev, "10", "2"));
        s.task(p, "b", List.of(), d(dev, "10", "2"));
        var doc = s.doc();
        var built = ProblemBuilder.build(doc, null);
        // Enough devs for everyone: every placement plans the same, so the warm start's is kept.
        int[] order = {3, 0, 1, 2};

        var warm = ProblemBuilder.build(doc, built.orderKeys(order));
        assertArrayEquals(order, warm.initialOrder());
    }

    @Test
    void durationsRoundUpToWholeWorkingDays() {
        var s = new TestScenarios();
        UUID dev = s.group("dev", "2");
        UUID p = s.project("p", 1);
        UUID t = s.task(p, "t", List.of(), d(dev, "3", "2"));

        var r = run(s, t);
        assertEquals(1, r.end()[0]); // 1.5 days → 2
    }

    @Test
    void successorsOfUnfinishedWorkAreUnfinishedToo() {
        var s = new TestScenarios();
        UUID dev = s.group("dev", "1");
        UUID p = s.project("p", 1);
        UUID a = s.task(p, "a", List.of(), d(dev, "2000", "1"));
        UUID b = s.task(p, "b", List.of(a), d(dev, "1", "1"));

        var r = run(s, a, b);
        assertFalse(r.finished()[s.index(b)]);
        assertEquals(2, r.unfinished());
    }

    @Test
    void successorStartsNextWorkingDaySkippingWeekend() {
        var s = new TestScenarios();
        UUID dev = s.group("dev", "1");
        UUID p = s.project("p", 1);
        UUID a = s.task(p, "a", List.of(), d(dev, "5", "1"));
        UUID b = s.task(p, "b", List.of(a), d(dev, "1", "1"));

        var r = run(s, b, a); // b first in order must still wait for a
        var cal = new WorkCalendar(TestScenarios.MONDAY);
        assertEquals(LocalDate.of(2026, 10, 9), cal.dateOf(r.end()[s.index(a)]));
        assertEquals(LocalDate.of(2026, 10, 12), cal.dateOf(r.start()[s.index(b)]));
    }

    @Test
    void zeroEffortMilestoneAddsNoDelay() {
        var s = new TestScenarios();
        UUID dev = s.group("dev", "1");
        UUID p = s.project("p", 1);
        UUID a = s.task(p, "a", List.of(), d(dev, "5", "1"));
        UUID m = s.task(p, "milestone", List.of(a));
        UUID b = s.task(p, "b", List.of(m), d(dev, "1", "1"));

        var r = run(s, a, m, b);
        assertEquals(5, r.start()[s.index(b)]);
    }

    @Test
    void projectEarliestStartIsRespected() {
        var s = new TestScenarios();
        UUID dev = s.group("dev", "1");
        UUID p = s.project("p", 1, null, LocalDate.of(2026, 10, 19));
        UUID t = s.task(p, "t", List.of(), d(dev, "1", "1"));

        var r = run(s, t);
        assertEquals(10, r.start()[0]);
    }

    @Test
    void taskEarliestStartIsRespectedAfterTheProjects() {
        var s = new TestScenarios();
        UUID dev = s.group("dev", "2");
        UUID p = s.project("p", 1, null, LocalDate.of(2026, 10, 12));
        UUID later = s.task(p, "later", List.of(), d(dev, "1", "1"));
        UUID earlier = s.task(p, "earlier", List.of(), d(dev, "1", "1"));
        s.notBefore(later, LocalDate.of(2026, 10, 19));
        s.notBefore(earlier, LocalDate.of(2026, 10, 6));

        var r = run(s, later, earlier);
        assertEquals(10, r.start()[s.index(later)]);
        assertEquals(5, r.start()[s.index(earlier)]);
    }

    @Test
    void doneTaskIsNotPlannedAndHoldsNothingUp() {
        var s = new TestScenarios();
        UUID dev = s.group("dev", "1");
        UUID p = s.project("p", 1);
        UUID done = s.task(p, "done", List.of(), d(dev, "10", "1"));
        UUID next = s.task(p, "next", List.of(done), d(dev, "1", "1"));
        UUID allDone = s.project("all done", 1);
        UUID other = s.task(allDone, "other", List.of(), d(dev, "5", "1"));
        s.done(done);
        s.done(other);

        var built = ProblemBuilder.build(s.doc(), null);
        assertEquals(List.of(next), built.doc().tasks().stream().map(t -> t.id()).toList());
        assertEquals(List.of(), built.doc().tasks().get(0).dependsOn());
        assertEquals(List.of(p), built.doc().projects().stream().map(x -> x.id()).toList());
        var r = ScheduleSimulator.simulate(built.model(), built.initialOrder(), false);
        assertEquals(0, r.start()[0]);
    }

    @Test
    void workBeyondHorizonIsUnfinishedAndPenalized() {
        var s = new TestScenarios();
        UUID dev = s.group("dev", "1");
        UUID p = s.project("p", 1);
        UUID t = s.task(p, "t", List.of(), d(dev, "2000", "1"));

        SimModel m = ProblemBuilder.build(s.doc(), null).model();
        var r = ScheduleSimulator.simulate(m, new int[] {0}, false);
        assertFalse(r.finished()[0]);
        assertEquals(1, r.unfinished());
        assertEquals(-PlanScoreCalculator.UNFINISHED_PENALTY, PlanScoreCalculator.score(m, r).hardScore(0));
    }

    @Test
    void lateTaskDeadlineIsAHardPenalty() {
        var s = new TestScenarios();
        UUID dev = s.group("dev", "1");
        UUID p = s.project("p", 1);
        s.task(p, "t", TestScenarios.MONDAY.plusDays(4), List.of(), d(dev, "10", "1"));

        SimModel m = ProblemBuilder.build(s.doc(), null).model();
        var r = ScheduleSimulator.simulate(m, new int[] {0}, false);
        // Ends on working day 9, due on day 4 (Friday): 5 working days late.
        assertEquals(-5, PlanScoreCalculator.score(m, r).hardScore(0));
    }

    @Test
    void calendarMapsDeadlinesToLastWorkingDay() {
        var cal = new WorkCalendar(LocalDate.of(2026, 10, 7)); // Wednesday
        assertEquals(LocalDate.of(2026, 10, 7), cal.dateOf(0));
        assertEquals(LocalDate.of(2026, 10, 12), cal.dateOf(3));
        assertEquals(2, cal.indexOnOrBefore(LocalDate.of(2026, 10, 11))); // Sunday -> Friday
        assertEquals(-1, cal.indexOnOrBefore(LocalDate.of(2026, 10, 6)));
        assertEquals(0, new WorkCalendar(LocalDate.of(2026, 10, 10)).indexOnOrBefore(LocalDate.of(2026, 10, 12)));
    }

    @Test
    void calendarSkipsHolidays() {
        // Christmas week 2026: Mon 21 Dec to Fri 25 Dec off, and Thu 1 Jan.
        var holidays = ProblemBuilder.holidayDates(List.of(
                new HolidayDto(LocalDate.of(2026, 12, 21), LocalDate.of(2026, 12, 25), "Christmas"),
                new HolidayDto(LocalDate.of(2027, 1, 1), LocalDate.of(2027, 1, 1), "New Year")));
        var cal = new WorkCalendar(LocalDate.of(2026, 12, 17), holidays); // Thursday
        assertEquals(LocalDate.of(2026, 12, 18), cal.dateOf(1));
        assertEquals(LocalDate.of(2026, 12, 28), cal.dateOf(2)); // the Monday after Christmas week
        assertEquals(LocalDate.of(2027, 1, 4), cal.dateOf(6)); // past New Year
        assertEquals(1, cal.indexOnOrBefore(LocalDate.of(2026, 12, 23))); // deadline in the holiday -> Friday before
        assertEquals(2, cal.indexOnOrAfter(LocalDate.of(2026, 12, 23))); // not before in the holiday -> Monday after
        for (int i = 0; i < 300; i++) {
            assertEquals(i, cal.indexOnOrBefore(cal.dateOf(i)));
        }
        // A plan starting in a holiday starts on the first working day after it.
        assertEquals(LocalDate.of(2026, 12, 28), new WorkCalendar(LocalDate.of(2026, 12, 22), holidays).dateOf(0));
    }

    @Test
    void holidaysPushTasksBack() {
        var s = new TestScenarios();
        var team = s.group("Team", "1");
        var p = s.project("P", 1);
        s.task(p, "T", List.of(), d(team, "10", "1"));
        s.holidays.add(new HolidayDto(TestScenarios.MONDAY.plusWeeks(1), TestScenarios.MONDAY.plusWeeks(1).plusDays(4),
                "Week off"));
        var built = ProblemBuilder.build(s.doc(), null);
        var result = ResultBuilder.build(built, built.initialOrder());
        // 10 working days with a week off in between: three weeks.
        assertEquals(TestScenarios.MONDAY.plusWeeks(2).plusDays(4), result.endDate());
        assertEquals(1, result.holidays().size());
    }

    @Test
    void hireJoinsRunningWorkOnTheirFirstDay() {
        var s = new TestScenarios();
        UUID dev = s.group("dev", "1");
        s.sizeFrom(dev, TestScenarios.MONDAY.plusWeeks(1), "2"); // day 5
        UUID p = s.project("p", 1);
        UUID a = s.task(p, "a", List.of(), d(dev, "20", "2"));

        var r = run(s, a);
        // 5 person-days alone, then the other 15 with two: 8 more days, not 15.
        assertEquals(12, r.end()[s.index(a)]);
        assertEquals(List.of(new Segment(0, 0, 0, 4, 1), new Segment(0, 0, 5, 12, 2)), segmentsOf(r, 0));
    }

    @Test
    void teamWithoutPeopleWaitsForItsFirstHire() {
        var s = new TestScenarios();
        UUID fe = s.group("fe", "0");
        s.sizeFrom(fe, TestScenarios.MONDAY.plusWeeks(2), "1"); // day 10
        UUID p = s.project("p", 1);
        UUID a = s.task(p, "a", List.of(), d(fe, "5", "1"));
        UUID b = s.task(p, "b", List.of(a), d(fe, "5", "1"));

        var r = run(s, a, b);
        assertEquals(0, r.unfinished());
        assertEquals(10, r.start()[s.index(a)]);
        assertEquals(19, r.end()[s.index(b)]);
    }

    @Test
    void whenSomeoneLeavesTheWorkByPriorityKeepsThem() {
        var s = new TestScenarios();
        UUID dev = s.group("dev", "2");
        s.sizeFrom(dev, TestScenarios.MONDAY.plusWeeks(1), "1");
        UUID p = s.project("p", 1);
        UUID a = s.task(p, "a", List.of(), d(dev, "10", "1"));
        UUID b = s.task(p, "b", List.of(), d(dev, "10", "1"));

        var r = run(s, a, b);
        assertEquals(9, r.end()[s.index(a)]);
        // b pauses from day 5 until a is done, then finishes its last 5 person-days.
        assertEquals(List.of(new Segment(1, 0, 0, 4, 1), new Segment(1, 0, 10, 14, 1)), segmentsOf(r, 1));
    }

    @Test
    void sizeChangesOnWeekendsOrBeforeTheStartCountFromTheNextWorkingDay() {
        var s = new TestScenarios();
        UUID dev = s.group("dev", "1");
        s.sizeFrom(dev, TestScenarios.MONDAY.minusDays(10), "2"); // before the start: 2 from day 0
        s.sizeFrom(dev, TestScenarios.MONDAY.plusDays(5), "3"); // Saturday: 3 from Monday, day 5
        UUID p = s.project("p", 1);
        UUID a = s.task(p, "a", List.of(), d(dev, "40", "3"));

        var r = run(s, a);
        assertEquals(List.of(new Segment(0, 0, 0, 4, 2), new Segment(0, 0, 5, 14, 3)), segmentsOf(r, 0));

        var built = ProblemBuilder.build(s.doc(), null);
        var dev0 = ResultBuilder.build(built, built.initialOrder()).groups().get(0);
        assertEquals(2.0, dev0.capacity());
        assertEquals(List.of(new SizeStep(TestScenarios.MONDAY, 0, 2),
                new SizeStep(TestScenarios.MONDAY.plusWeeks(1), 5, 3)), dev0.sizes());
    }
}
