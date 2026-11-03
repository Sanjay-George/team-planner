package ing.master.teamplanner.solver;

import ai.timefold.solver.core.api.domain.common.PlanningId;

/** An entry of the priority order as a planning value: a task or one of its extras (see {@link SimModel}). */
public class PlanTask {

    @PlanningId
    private String id;
    private int index;

    public PlanTask() {
    }

    public PlanTask(String id, int index) {
        this.id = id;
        this.index = index;
    }

    public String getId() {
        return id;
    }

    public int getIndex() {
        return index;
    }

    @Override
    public String toString() {
        return "PlanTask[" + index + "]";
    }
}
