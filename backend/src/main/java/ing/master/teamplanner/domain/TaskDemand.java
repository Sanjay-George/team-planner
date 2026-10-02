package ing.master.teamplanner.domain;

import java.io.Serializable;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

@Entity
@Table(name = "task_demand")
@IdClass(TaskDemand.Pk.class)
public class TaskDemand extends PanacheEntityBase {
    @Id
    @Column(name = "task_id")
    public UUID taskId;
    @Id
    @Column(name = "group_id")
    public UUID groupId;
    @Column(name = "effort_md")
    public BigDecimal effortMd;
    /** The most people of the team that work on the task at once, in whole people. */
    @Column(name = "people_fte")
    public BigDecimal peopleFte;

    public static class Pk implements Serializable {
        public UUID taskId;
        public UUID groupId;

        @Override
        public boolean equals(Object o) {
            return o instanceof Pk p && Objects.equals(taskId, p.taskId) && Objects.equals(groupId, p.groupId);
        }

        @Override
        public int hashCode() {
            return Objects.hash(taskId, groupId);
        }
    }
}
