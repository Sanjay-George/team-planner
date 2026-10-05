package ing.master.teamplanner.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.ColumnTransformer;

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
    /** Set on an alternative (a "scenario" in the UI): the plan it is an alternative of. Hidden from the plan list. */
    @Column(name = "what_if_of")
    public UUID whatIfOf;
    /** An alternative's number, 1 to 5; it picks the scenario's colour and stays when another one is deleted. */
    public Short slot;
    /** The plan's holidays, a JSON array of {@code HolidayDto}. */
    @ColumnTransformer(write = "?::jsonb")
    public String holidays = "[]";
    public int version;
    @Column(name = "created_at")
    public Instant createdAt;
    @Column(name = "updated_at")
    public Instant updatedAt;
}
