package ing.master.teamplanner.service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import ing.master.teamplanner.api.Dtos.DemandDto;
import ing.master.teamplanner.api.Dtos.GroupDto;
import ing.master.teamplanner.api.Dtos.ProjectDto;
import ing.master.teamplanner.api.Dtos.ScenarioDoc;
import ing.master.teamplanner.api.Dtos.TaskDto;

public final class ScenarioValidator {

    private ScenarioValidator() {
    }

    public static List<String> validate(ScenarioDoc doc) {
        List<String> errors = new ArrayList<>();
        if (blank(doc.name())) {
            errors.add("Scenario needs a name.");
        }
        if (doc.startDate() == null) {
            errors.add("Scenario needs a start date.");
        }
        if (doc.parallelPct() != null && !percent(doc.parallelPct())) {
            errors.add("The default parallel share must be between 0 and 100%.");
        }

        Map<UUID, GroupDto> groups = new HashMap<>();
        for (GroupDto g : list(doc.groups())) {
            String label = "Team \"" + g.name() + "\"";
            if (g.id() == null || groups.put(g.id(), g) != null) {
                errors.add(label + " has a missing or duplicate id.");
            }
            if (blank(g.name())) {
                errors.add("A team has no name.");
            }
            if (g.capacity() == null || g.capacity().signum() < 0 || !halves(g.capacity())) {
                errors.add(label + ": size must be 0 or more, in whole or half people"
                        + " (2.5 = two people and one at 50%).");
            }
        }

        Map<UUID, ProjectDto> projects = new HashMap<>();
        for (ProjectDto p : list(doc.projects())) {
            String label = "Project \"" + p.name() + "\"";
            if (p.id() == null || projects.put(p.id(), p) != null) {
                errors.add(label + " has a missing or duplicate id.");
            }
            if (blank(p.name())) {
                errors.add("A project has no name.");
            }
            if (p.priority() < 1 || p.priority() > 5) {
                errors.add(label + ": priority must be between 1 and 5.");
            }
        }

        Map<UUID, TaskDto> tasks = new HashMap<>();
        for (TaskDto t : list(doc.tasks())) {
            if (t.id() == null || tasks.put(t.id(), t) != null) {
                errors.add("Task \"" + t.name() + "\" has a missing or duplicate id.");
            }
        }
        for (TaskDto t : list(doc.tasks())) {
            String label = "Task \"" + t.name() + "\"";
            if (blank(t.name())) {
                errors.add("A task has no name.");
            }
            if (!projects.containsKey(t.projectId())) {
                errors.add(label + " belongs to an unknown project.");
            }
            if (t.parallelPct() != null && !percent(t.parallelPct())) {
                errors.add(label + ": parallel share must be between 0 and 100%.");
            }
            Set<UUID> seenGroups = new HashSet<>();
            for (DemandDto d : list(t.demands())) {
                GroupDto g = groups.get(d.groupId());
                if (g == null) {
                    errors.add(label + " needs an unknown team.");
                    continue;
                }
                String gl = label + ", " + g.name();
                if (!seenGroups.add(d.groupId())) {
                    errors.add(gl + ": listed twice.");
                }
                if (d.effort() == null || d.effort().signum() < 0 || !twoDecimals(d.effort())) {
                    errors.add(gl + ": person-days must be 0 or more, with at most 2 decimals.");
                }
                if (d.people() == null || d.people().signum() <= 0 || !halves(d.people())) {
                    errors.add(gl + ": people must be ½, 1, 1½, 2 and so on.");
                } else if (g.capacity() != null && d.people().compareTo(g.capacity()) > 0) {
                    errors.add(gl + ": people (" + d.people().stripTrailingZeros().toPlainString()
                            + ") is more than the team size (" + g.capacity().stripTrailingZeros().toPlainString()
                            + ").");
                }
            }
            for (UUID dep : list(t.dependsOn())) {
                if (dep.equals(t.id())) {
                    errors.add(label + " depends on itself.");
                } else if (!tasks.containsKey(dep)) {
                    errors.add(label + " depends on an unknown task.");
                }
            }
        }
        if (errors.isEmpty()) {
            List<String> cycle = findCycle(list(doc.tasks()));
            if (!cycle.isEmpty()) {
                errors.add("Dependencies go in a circle: " + String.join(" → ", cycle) + ".");
            }
        }
        return errors;
    }

    /** Task names along one "waits for" cycle (first name repeated at the end), or empty. */
    static List<String> findCycle(List<TaskDto> tasks) {
        Map<UUID, TaskDto> byId = new HashMap<>();
        tasks.forEach(t -> byId.put(t.id(), t));
        Map<UUID, Integer> state = new HashMap<>(); // 1 = on stack, 2 = done
        List<UUID> stack = new ArrayList<>();
        for (TaskDto t : tasks) {
            List<UUID> cycle = dfs(t.id(), byId, state, stack);
            if (cycle != null) {
                List<String> names = new ArrayList<>();
                cycle.forEach(id -> names.add(byId.get(id).name()));
                names.add(names.get(0));
                return names;
            }
        }
        return Collections.emptyList();
    }

    private static List<UUID> dfs(UUID id, Map<UUID, TaskDto> byId, Map<UUID, Integer> state, List<UUID> stack) {
        Integer s = state.get(id);
        if (s != null) {
            if (s == 1) {
                return new ArrayList<>(stack.subList(stack.indexOf(id), stack.size()));
            }
            return null;
        }
        state.put(id, 1);
        stack.add(id);
        for (UUID dep : list(byId.get(id).dependsOn())) {
            List<UUID> cycle = dfs(dep, byId, state, stack);
            if (cycle != null) {
                return cycle;
            }
        }
        stack.remove(stack.size() - 1);
        state.put(id, 2);
        return null;
    }

    /** Whole or half people: 0.5, 1, 1.5, … */
    private static boolean halves(BigDecimal v) {
        return v.multiply(BigDecimal.valueOf(2)).stripTrailingZeros().scale() <= 0;
    }

    private static boolean percent(int v) {
        return v >= 0 && v <= 100;
    }

    private static boolean twoDecimals(BigDecimal v) {
        return v.stripTrailingZeros().scale() <= 2;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static <T> List<T> list(List<T> l) {
        return l == null ? List.of() : l;
    }
}
