package ing.master.teamplanner.domain;

import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

@Entity
@Table(name = "task_dependency")
@IdClass(TaskDependency.Pk.class)
public class TaskDependency extends PanacheEntityBase {
    @Id
    @Column(name = "task_id")
    public UUID taskId;
    @Id
    @Column(name = "depends_on_id")
    public UUID dependsOnId;

    public static class Pk implements Serializable {
        public UUID taskId;
        public UUID dependsOnId;

        @Override
        public boolean equals(Object o) {
            return o instanceof Pk p && Objects.equals(taskId, p.taskId) && Objects.equals(dependsOnId, p.dependsOnId);
        }

        @Override
        public int hashCode() {
            return Objects.hash(taskId, dependsOnId);
        }
    }
}
