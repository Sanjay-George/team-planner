package ing.master.teamplanner.domain;

import java.time.Instant;
import java.util.UUID;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.ColumnTransformer;

/** JSON columns are stored as text and cast to jsonb on write. */
@Entity
@Table(name = "solve_run")
public class SolveRun extends PanacheEntityBase {
    public static final String SOLVING = "SOLVING";
    public static final String DONE = "DONE";
    public static final String FAILED = "FAILED";

    @Id
    public UUID id;
    @Column(name = "scenario_id")
    public UUID scenarioId;
    @Column(name = "batch_id")
    public UUID batchId;
    public String label;
    public String status;
    @ColumnTransformer(write = "?::jsonb")
    public String overrides;
    @Column(name = "input_snapshot")
    @ColumnTransformer(write = "?::jsonb")
    public String inputSnapshot;
    @Column(name = "task_order")
    @ColumnTransformer(write = "?::jsonb")
    public String taskOrder;
    public String score;
    @ColumnTransformer(write = "?::jsonb")
    public String result;
    public String error;
    @Column(name = "started_at")
    public Instant startedAt;
    @Column(name = "finished_at")
    public Instant finishedAt;
}
