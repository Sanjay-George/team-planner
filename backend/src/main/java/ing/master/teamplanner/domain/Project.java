package ing.master.teamplanner.domain;

import java.time.LocalDate;
import java.util.UUID;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "project")
public class Project extends PanacheEntityBase {
    @Id
    public UUID id;
    @Column(name = "scenario_id")
    public UUID scenarioId;
    public UUID key;
    public String name;
    public short priority;
    public LocalDate deadline;
    @Column(name = "earliest_start")
    public LocalDate earliestStart;
    public String color;
    /** Left out of the plan with all its tasks (B only). */
    public boolean excluded;
    @Column(name = "sort_index")
    public int sortIndex;
}
