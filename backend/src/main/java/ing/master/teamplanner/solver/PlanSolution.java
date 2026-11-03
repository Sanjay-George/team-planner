package ing.master.teamplanner.solver;

import java.util.List;

import ai.timefold.solver.core.api.domain.solution.PlanningEntityCollectionProperty;
import ai.timefold.solver.core.api.domain.solution.PlanningScore;
import ai.timefold.solver.core.api.domain.solution.PlanningSolution;
import ai.timefold.solver.core.api.domain.solution.ProblemFactCollectionProperty;
import ai.timefold.solver.core.api.domain.solution.ProblemFactProperty;
import ai.timefold.solver.core.api.domain.valuerange.ValueRangeProvider;
import ai.timefold.solver.core.api.score.BendableScore;

@PlanningSolution
public class PlanSolution {

    public static final int HARD_LEVELS = 1;
    // P1..P5, then the compactness tiebreak
    public static final int SOFT_LEVELS = SimModel.PRIORITY_LEVELS + 1;

    @ProblemFactProperty
    private SimModel model;

    @ProblemFactCollectionProperty
    @ValueRangeProvider
    private List<PlanTask> tasks;

    @PlanningEntityCollectionProperty
    private List<TaskSequence> sequences;

    @PlanningScore(bendableHardLevelsSize = HARD_LEVELS, bendableSoftLevelsSize = SOFT_LEVELS)
    private BendableScore score;

    public PlanSolution() {
    }

    public PlanSolution(SimModel model, List<PlanTask> tasks, List<TaskSequence> sequences) {
        this.model = model;
        this.tasks = tasks;
        this.sequences = sequences;
    }

    public SimModel getModel() {
        return model;
    }

    public List<PlanTask> getTasks() {
        return tasks;
    }

    public List<TaskSequence> getSequences() {
        return sequences;
    }

    public BendableScore getScore() {
        return score;
    }

    public void setScore(BendableScore score) {
        this.score = score;
    }

    /** Order entries in sequence order; entries not (yet) in the sequence are appended. */
    public int[] orderIndices() {
        int n = tasks.size();
        int[] order = new int[n];
        boolean[] seen = new boolean[n];
        int i = 0;
        for (PlanTask t : sequences.get(0).getTasks()) {
            order[i++] = t.getIndex();
            seen[t.getIndex()] = true;
        }
        for (int t = 0; t < n; t++) {
            if (!seen[t]) {
                order[i++] = t;
            }
        }
        return order;
    }
}
