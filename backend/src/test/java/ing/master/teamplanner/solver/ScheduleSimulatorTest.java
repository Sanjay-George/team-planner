package ing.master.teamplanner.solver;

import static ing.master.teamplanner.solver.TestScenarios.d;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
    void sharedCapacityGoesToEarlierTaskFirstThenFlowsBack() {
        var s = new TestScenarios();
        UUID po = s.group("po", "1.5");
        UUID p = s.project("p", 1);
        UUID a = s.task(p, "a", List.of(), d(po, "10", "1"));
        UUID b = s.task(p, "b", List.of(), d(po, "10", "1"));

        var r = run(s, a, b);
        assertEquals(9, r.end()[s.index(a)]);
        // b: 10 days at 0.5 (5 md), then 5 days at 1.0
        assertEquals(14, r.end()[s.index(b)]);
        var bSegments = r.segments().stream().filter(x -> x.task() == s.index(b)).toList();
        assertEquals(List.of(new ScheduleSimulator.Segment(1, 0, 0, 9, 50),
                new ScheduleSimulator.Segment(1, 0, 10, 14, 100)), bSegments);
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
    void fractionalAllocationIsExact() {
        var s = new TestScenarios();
        UUID po = s.group("po", "1");
        UUID p = s.project("p", 1);
        UUID t = s.task(p, "t", List.of(), d(po, "3", "0.33"));

        var r = run(s, t);
        // 9 days at 0.33 = 2.97, day 10 takes the remaining 0.03
        assertEquals(9, r.end()[0]);
        assertTrue(r.finished()[0]);
        assertEquals(new ScheduleSimulator.Segment(0, 0, 9, 9, 3), r.segments().get(1));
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
