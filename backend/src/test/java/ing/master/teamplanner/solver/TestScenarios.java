package ing.master.teamplanner.solver;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import ing.master.teamplanner.api.Dtos.DemandDto;
import ing.master.teamplanner.api.Dtos.GroupDto;
import ing.master.teamplanner.api.Dtos.HolidayDto;
import ing.master.teamplanner.api.Dtos.ProjectDto;
import ing.master.teamplanner.api.Dtos.ScenarioDoc;
import ing.master.teamplanner.api.Dtos.SizeChangeDto;
import ing.master.teamplanner.api.Dtos.TaskDto;

/** Tiny builder for scenario documents in tests. */
final class TestScenarios {

    static final LocalDate MONDAY = LocalDate.of(2026, 10, 5);

    final List<GroupDto> groups = new ArrayList<>();
    final List<ProjectDto> projects = new ArrayList<>();
    final List<TaskDto> tasks = new ArrayList<>();

    UUID group(String name, String capacity) {
        UUID id = UUID.randomUUID();
        groups.add(new GroupDto(id, id, name, new BigDecimal(capacity), List.of()));
        return id;
    }

    /** From {@code from} on, the team has {@code size} people. */
    void sizeFrom(UUID group, LocalDate from, String size) {
        for (int i = 0; i < groups.size(); i++) {
            GroupDto g = groups.get(i);
            if (g.id().equals(group)) {
                List<SizeChangeDto> changes = new ArrayList<>(g.changes());
                changes.add(new SizeChangeDto(from, new BigDecimal(size)));
                groups.set(i, new GroupDto(g.id(), g.key(), g.name(), g.capacity(), changes));
            }
        }
    }

    UUID project(String name, int priority) {
        return project(name, priority, null, null);
    }

    UUID project(String name, int priority, LocalDate deadline, LocalDate earliestStart) {
        UUID id = UUID.randomUUID();
        projects.add(new ProjectDto(id, id, name, priority, deadline, earliestStart, null, false));
        return id;
    }

    UUID task(UUID project, String name, List<UUID> deps, DemandDto... demands) {
        return task(project, name, null, deps, demands);
    }

    UUID task(UUID project, String name, LocalDate deadline, List<UUID> deps, DemandDto... demands) {
        return task(project, name, deadline, null, deps, demands);
    }

    /** {@code parallelPct}: the task's parallel share in percent, or null for the scenario default. */
    UUID task(UUID project, String name, LocalDate deadline, Integer parallelPct, List<UUID> deps,
              DemandDto... demands) {
        UUID id = UUID.randomUUID();
        tasks.add(new TaskDto(id, id, project, name, List.of(demands), deps, deadline, parallelPct, false, null, false));
        return id;
    }

    /** Marks the task done. */
    void done(UUID taskId) {
        TaskDto t = tasks.get(index(taskId));
        tasks.set(index(taskId), new TaskDto(t.id(), t.key(), t.projectId(), t.name(), t.demands(), t.dependsOn(),
                t.deadline(), t.parallelPct(), t.excluded(), t.earliestStart(), true));
    }

    /** Sets the task's "not before" date. */
    void notBefore(UUID taskId, LocalDate date) {
        TaskDto t = tasks.get(index(taskId));
        tasks.set(index(taskId), new TaskDto(t.id(), t.key(), t.projectId(), t.name(), t.demands(), t.dependsOn(),
                t.deadline(), t.parallelPct(), t.excluded(), date, t.done()));
    }

    static DemandDto d(UUID group, String effort, String people) {
        return new DemandDto(group, new BigDecimal(effort), new BigDecimal(people));
    }

    /** Parallel share for tasks without their own, in percent. */
    int parallelPct = 100;

    final List<HolidayDto> holidays = new ArrayList<>();

    ScenarioDoc doc() {
        return new ScenarioDoc(UUID.randomUUID(), "test", MONDAY, parallelPct, null, 0, null, groups, projects,
                tasks, holidays, null);
    }

    int index(UUID taskId) {
        for (int i = 0; i < tasks.size(); i++) {
            if (tasks.get(i).id().equals(taskId)) {
                return i;
            }
        }
        throw new IllegalArgumentException();
    }
}
