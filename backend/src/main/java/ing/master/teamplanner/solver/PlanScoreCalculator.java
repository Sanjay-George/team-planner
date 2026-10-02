package ing.master.teamplanner.solver;

import ai.timefold.solver.core.api.score.BendableScore;
import ai.timefold.solver.core.api.score.calculator.EasyScoreCalculator;

public class PlanScoreCalculator implements EasyScoreCalculator<PlanSolution, BendableScore> {

    static final long UNFINISHED_PENALTY = 10_000;

    @Override
    public BendableScore calculateScore(PlanSolution solution) {
        SimModel m = solution.getModel();
        return score(m, ScheduleSimulator.simulate(m, solution.orderIndices(), false));
    }

    public static BendableScore score(SimModel m, ScheduleSimulator.Result r) {
        long hard = -UNFINISHED_PENALTY * r.unfinished();
        long[] soft = new long[PlanSolution.SOFT_LEVELS];
        for (int p = 0; p < m.projectCount(); p++) {
            int finish = r.projectFinish()[p];
            if (finish < 0) {
                continue; // project without tasks
            }
            if (m.projectHasDeadline()[p]) {
                hard -= Math.max(0, finish - m.projectDeadlineDay()[p]);
            }
            soft[m.projectPriority()[p] - 1] -= finish + 1;
        }
        long compact = 0;
        for (int t = 0; t < m.taskCount(); t++) {
            int end = r.finished()[t] ? r.end()[t] : m.horizon();
            if (m.taskHasDeadline()[t]) {
                hard -= Math.max(0, end - m.taskDeadlineDay()[t]);
            }
            compact += end + 1;
        }
        soft[SimModel.PRIORITY_LEVELS] = -compact;
        return BendableScore.of(new long[] {hard}, soft);
    }
}
