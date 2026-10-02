package ing.master.teamplanner.solver;

import ai.timefold.solver.core.api.domain.common.PlanningId;

/** A task as a planning value; {@code index} points into {@link SimModel} arrays. */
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
