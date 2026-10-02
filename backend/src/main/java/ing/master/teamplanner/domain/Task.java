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
    @Column(name = "sort_index")
    public int sortIndex;
}
