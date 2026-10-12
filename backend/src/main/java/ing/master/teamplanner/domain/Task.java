package ing.master.teamplanner.domain;

import java.time.LocalDate;
import java.util.UUID;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "task")
public class Task extends PanacheEntityBase {
    @Id
    public UUID id;
    @Column(name = "scenario_id")
    public UUID scenarioId;
    @Column(name = "project_id")
    public UUID projectId;
    public UUID key;
    public String name;
    public LocalDate deadline;
    /** No work on the task starts before this date. */
    @Column(name = "earliest_start")
    public LocalDate earliestStart;
    /** Share of the work that can be split between people, in percent; null = the scenario's default. */
    @Column(name = "parallel_pct")
    public Integer parallelPct;
    /** Left out of the plan (B only). */
    public boolean excluded;
    /** Finished already: not planned, and tasks that wait for it no longer wait. Set in the plan only. */
    public boolean done;
    @Column(name = "sort_index")
    public int sortIndex;
}
