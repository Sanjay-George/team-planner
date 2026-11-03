package ing.master.teamplanner.solver;

import static ing.master.teamplanner.solver.TestScenarios.d;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import ai.timefold.solver.core.api.solver.SolverFactory;
import ai.timefold.solver.core.config.solver.SolverConfig;
import ai.timefold.solver.core.config.solver.termination.TerminationConfig;
import ing.master.teamplanner.service.ProblemBuilder;

class PlanSolverTest {

    private static PlanSolution solve(PlanSolution problem) {
        SolverConfig config = SolverConfig.createFromXmlResource("solverConfig.xml")
                .withTerminationConfig(new TerminationConfig()
                        .withSpentLimit(Duration.ofSeconds(2))
                        .withUnimprovedSpentLimit(Duration.ofMillis(500)));
        return SolverFactory.<PlanSolution>create(config).buildSolver().solve(problem);
    }

    private static ScheduleSimulator.Result simulate(PlanSolution s) {
        return ScheduleSimulator.simulate(s.getModel(), s.orderIndices(), false);
    }

    @Test
    void improvesOnASuboptimalInitialOrder() {
        var s = new TestScenarios();
        UUID dev = s.group("dev", "1");
        UUID qa = s.group("qa", "1");
        UUID p = s.project("p", 1);
        s.task(p, "long dev work", List.of(), d(dev, "10", "1"));
        UUID quick = s.task(p, "quick dev fix", List.of(), d(dev, "1", "1"));
        s.task(p, "long qa", List.of(quick), d(qa, "10", "1"));

        PlanSolution problem = ProblemBuilder.build(s.doc(), null).solution();
        int initialFinish = simulate(problem).projectFinish()[0];
        PlanSolution solved = solve(problem);

        assertEquals(20, initialFinish);
        assertEquals(10, simulate(solved).projectFinish()[0]);
    }

    @Test
    void priorityOneProjectFinishesAsIfAlone() {
        var alone = new TestScenarios();
        UUID dev = alone.group("dev", "2");
        UUID p1 = alone.project("p1", 1);
        alone.task(p1, "a", List.of(), d(dev, "10", "1"));
        alone.task(p1, "b", List.of(), d(dev, "6", "1"));
        int aloneFinish = simulate(solve(ProblemBuilder.build(alone.doc(), null).solution())).projectFinish()[0];

        var shared = new TestScenarios();
        UUID dev2 = shared.group("dev", "2");
        UUID p2 = shared.project("p2", 2);
        shared.task(p2, "other", List.of(), d(dev2, "20", "2"));
        UUID p1b = shared.project("p1", 1);
        shared.task(p1b, "a", List.of(), d(dev2, "10", "1"));
        shared.task(p1b, "b", List.of(), d(dev2, "6", "1"));
        var r = simulate(solve(ProblemBuilder.build(shared.doc(), null).solution()));

        assertEquals(aloneFinish, r.projectFinish()[1]);
    }

    @Test
    void maxPeopleIsAnUpperBoundNotATarget() {
        var s = new TestScenarios();
        s.parallelPct = 80;
        UUID dev = s.group("dev", "2");
        UUID po = s.group("po", "1");
        UUID p1 = s.project("p1", 1);
        UUID spec = s.task(p1, "spec", List.of(), d(po, "10", "1"));
        s.task(p1, "build", List.of(spec), d(dev, "20", "2"));
        UUID p3 = s.project("p3", 3);
        s.task(p3, "x", List.of(), d(dev, "10", "2"));
        s.task(p3, "y", List.of(), d(dev, "10", "2"));

        var r = simulate(solve(ProblemBuilder.build(s.doc(), null).solution()));

        // While the spec is written, one dev each on x and y gets p3 done in 10 days; both devs on x first would
        // leave y half done when build takes them. p1 doesn't move either way.
        assertEquals(21, r.projectFinish()[0]);
        assertEquals(9, r.projectFinish()[1]);
    }

    @Test
    void deadlineOutranksPriority() {
        var s = new TestScenarios();
        UUID dev = s.group("dev", "1");
        UUID p1 = s.project("important", 1);
        s.task(p1, "a", List.of(), d(dev, "10", "1"));
        UUID p3 = s.project("due friday", 3, TestScenarios.MONDAY.plusDays(4), null);
        s.task(p3, "b", List.of(), d(dev, "5", "1"));

        PlanSolution problem = ProblemBuilder.build(s.doc(), null).solution();
        assertTrue(PlanScoreCalculator.score(problem.getModel(), simulate(problem)).hardScore(0) < 0);
        PlanSolution solved = solve(problem);

        assertEquals(0, solved.getScore().hardScore(0));
        assertEquals(4, simulate(solved).projectFinish()[1]);
    }

    @Test
    void taskDeadlineOutranksPriority() {
        var s = new TestScenarios();
        UUID dev = s.group("dev", "1");
        UUID p1 = s.project("important", 1);
        s.task(p1, "a", List.of(), d(dev, "10", "1"));
        UUID p3 = s.project("later", 3);
        s.task(p3, "due friday", TestScenarios.MONDAY.plusDays(4), List.of(), d(dev, "5", "1"));

        PlanSolution solved = solve(ProblemBuilder.build(s.doc(), null).solution());

        assertEquals(0, solved.getScore().hardScore(0));
        assertEquals(4, simulate(solved).end()[1]);
    }

    @Test
    void solvingIsDeterministic() {
        var s = new TestScenarios();
        UUID dev = s.group("dev", "2");
        UUID po = s.group("po", "1");
        for (int p = 0; p < 4; p++) {
            UUID project = s.project("p" + p, 1 + p % 3);
            UUID prev = null;
            for (int t = 0; t < 4; t++) {
                prev = s.task(project, "t" + t, prev == null ? List.of() : List.of(prev),
                        d(dev, String.valueOf(3 + (p * 7 + t * 3) % 9), "1"), d(po, "1", "1"));
            }
        }
        var doc = s.doc();
        PlanSolution a = solveWithMoveLimit(ProblemBuilder.build(doc, null).solution());
        PlanSolution b = solveWithMoveLimit(ProblemBuilder.build(doc, null).solution());
        assertEquals(a.getScore(), b.getScore());
        assertArrayEquals(a.orderIndices(), b.orderIndices());
    }

    /** Step-count termination: time limits would make reproducibility depend on machine speed. */
    private static PlanSolution solveWithMoveLimit(PlanSolution problem) {
        SolverConfig config = SolverConfig.createFromXmlResource("solverConfig.xml")
                .withTerminationConfig(new TerminationConfig().withStepCountLimit(300));
        return SolverFactory.<PlanSolution>create(config).buildSolver().solve(problem);
    }
}
