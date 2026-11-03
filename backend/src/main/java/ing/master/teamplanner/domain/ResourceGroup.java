package ing.master.teamplanner.domain;

import java.math.BigDecimal;
import java.util.UUID;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.ColumnTransformer;

@Entity
@Table(name = "resource_group")
public class ResourceGroup extends PanacheEntityBase {
    @Id
    public UUID id;
    @Column(name = "scenario_id")
    public UUID scenarioId;
    public UUID key;
    public String name;
    @Column(name = "capacity_fte")
    public BigDecimal capacityFte;
    /** The team size from later dates on, a JSON array of {@code SizeChangeDto}. */
    @Column(name = "size_changes")
    @ColumnTransformer(write = "?::jsonb")
    public String sizeChanges = "[]";
    @Column(name = "sort_index")
    public int sortIndex;
}
