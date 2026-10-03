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
    /** Share of the work that can be split between people, in percent; null = the scenario's default. */
    @Column(name = "parallel_pct")
    public Integer parallelPct;
    /** Left out of the plan (B only). */
    public boolean excluded;
    @Column(name = "sort_index")
    public int sortIndex;
}
