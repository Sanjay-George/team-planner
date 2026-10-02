package ing.master.teamplanner.solver;

import static ing.master.teamplanner.solver.TestScenarios.d;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import ing.master.teamplanner.service.ProblemBuilder;

class ScheduleSimulatorTest {

    private static ScheduleSimulator.Result run(TestScenarios s, UUID... order) {
        SimModel m = ProblemBuilder.build(s.doc(), null).model();
        int[] idx = new int[order.length];
        for (int i = 0; i < order.length; i++) {
            idx[i] = s.index(order[i]);
        }
        return ScheduleSimulator.simulate(m, idx, true);
    }

    @Test
    void slowestGroupSetsDuration() {
        var s = new TestScenarios();
        UUID dev = s.group("dev", "2");
        UUID po = s.group("po", "3");
        UUID p = s.project("p", 1);
        UUID t = s.task(p, "t", List.of(), d(dev, "20", "1"), d(po, "5", "0.5"));

        var r = run(s, t);
        assertEquals(0, r.start()[0]);
        assertEquals(19, r.end()[0]);
        assertEquals(0, r.unfinished());
    }

    @Test
    void taskWaitsForItsWholeCrewInsteadOfTakingLeftovers() {
        var s = new TestScenarios();
        UUID po = s.group("po", "1.5");
        UUID p = s.project("p", 1);
        UUID a = s.task(p, "a", List.of(), d(po, "10", "1"));
        UUID b = s.task(p, "b", List.of(), d(po, "10", "1"));

        var r = run(s, a, b);
        assertEquals(9, r.end()[s.index(a)]);
        // Only ½ is free while a runs, so b waits and then gets its crew of 1 for its whole duration.
        assertEquals(10, r.start()[s.index(b)]);
        var bSegments = r.segments().stream().filter(x -> x.task() == s.index(b)).toList();
        assertEquals(List.of(new ScheduleSimulator.Segment(1, 0, 10, 19, 100)), bSegments);
    }

    @Test
    void laterTasksFillGapsWithoutDelayingEarlierOnes() {
        var s = new TestScenarios();
        UUID dev = s.group("dev", "2");
        UUID p = s.project("p", 1);
        UUID a = s.task(p, "a", List.of(), d(dev, "10", "1"));
        UUID pair = s.task(p, "pair", List.of(), d(dev, "4", "2"));
        UUID small = s.task(p, "small", List.of(), d(dev, "5", "1"));
        UUID big = s.task(p, "big", List.of(), d(dev, "12", "1"));

        var r = run(s, a, pair, small, big);
        assertEquals(0, r.start()[s.index(a)]);
        // pair needs both devs, so it waits for a; its slot (days 10–11) is kept for it.
        assertEquals(10, r.start()[s.index(pair)]);
        assertEquals(11, r.end()[s.index(pair)]);
        // small fits in the free dev's time before then...
        assertEquals(0, r.start()[s.index(small)]);
        // ...but big would run into pair's days, so it goes after pair.
        assertEquals(12, r.start()[s.index(big)]);
    }

    @Test
    void teamsOfATaskStartTogetherAndLeaveWhenTheirPartIsDone() {
        var s = new TestScenarios();
        UUID dev = s.group("dev", "1");
        UUID po = s.group("po", "1");
        UUID p = s.project("p", 1);
        UUID x = s.task(p, "x", List.of(), d(dev, "10", "1"));
        UUID y = s.task(p, "y", List.of(), d(dev, "2", "1"), d(po, "5", "1"));

        var r = run(s, x, y);
        // PO is free from day 0, but y starts when Dev is free too.
        assertEquals(10, r.start()[s.index(y)]);
        assertEquals(14, r.end()[s.index(y)]);
        var ySegments = r.segments().stream().filter(seg -> seg.task() == s.index(y)).toList();
        assertEquals(List.of(new ScheduleSimulator.Segment(1, 0, 10, 11, 100),
                new ScheduleSimulator.Segment(1, 1, 10, 14, 100)), ySegments);
    }

    @Test
    void parallelShareMakesBiggerCrewsLessEfficient() {
        var s = new TestScenarios();
        s.parallelPct = 80;
        UUID dev = s.group("dev", "3");
        UUID p = s.project("p", 1);
        UUID one = s.task(p, "one", List.of(), d(dev, "20", "1"));
        UUID two = s.task(p, "two", List.of(), d(dev, "20", "2"));
        UUID half = s.task(p, "half", List.of(), d(dev, "20", "0.5"));
        UUID oneAndHalf = s.task(p, "one and a half", List.of(), d(dev, "20", "1.5"));
        UUID serial = s.task(p, "serial", null, 0, List.of(), d(dev, "20", "2"));
        SimModel m = ProblemBuilder.build(s.doc(), null).model();

        // days = person-days × (p + heads × (1 − p)) / people
        assertEquals(20, m.duration()[s.index(one)][0]);
        assertEquals(12, m.duration()[s.index(two)][0]); // 20 × 1.2 / 2
        assertEquals(40, m.duration()[s.index(half)][0]); // one head at 50%: no overhead
        assertEquals(16, m.duration()[s.index(oneAndHalf)][0]); // two heads: 20 × 1.2 / 1.5
        assertEquals(20, m.duration()[s.index(serial)][0]); // 0% parallel: a second person adds nothing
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
}
