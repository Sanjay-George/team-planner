package ing.master.teamplanner.solver;

import java.util.ArrayList;
import java.util.List;

import ai.timefold.solver.core.api.domain.common.PlanningId;
import ai.timefold.solver.core.api.domain.entity.PlanningEntity;
import ai.timefold.solver.core.api.domain.variable.PlanningListVariable;

/** The single planning entity: the priority order in which tasks and their extras claim people. */
@PlanningEntity
public class TaskSequence {

    @PlanningId
    private String id;

    @PlanningListVariable
    private List<PlanTask> tasks = new ArrayList<>();

    public TaskSequence() {
    }

    public TaskSequence(String id, List<PlanTask> tasks) {
        this.id = id;
        this.tasks = tasks;
    }

    public String getId() {
        return id;
    }

    public List<PlanTask> getTasks() {
        return tasks;
    }

    public void setTasks(List<PlanTask> tasks) {
        this.tasks = tasks;
    }
}
