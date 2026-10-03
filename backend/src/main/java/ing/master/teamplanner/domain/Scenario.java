package ing.master.teamplanner.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "scenario")
public class Scenario extends PanacheEntityBase {
    @Id
    public UUID id;
    public String name;
    @Column(name = "start_date")
    public LocalDate startDate;
    /** Default parallel share for tasks without their own, in percent. */
    @Column(name = "parallel_pct")
    public int parallelPct = 80;
    @Column(name = "parent_id")
    public UUID parentId;
    /** Set on an alternative (a "scenario" in the UI): the scenario it is an alternative of. Hidden from the scenario list. */
    @Column(name = "what_if_of")
    public UUID whatIfOf;
    public int version;
    @Column(name = "created_at")
    public Instant createdAt;
    @Column(name = "updated_at")
    public Instant updatedAt;
}
