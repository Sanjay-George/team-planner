package ing.master.teamplanner.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.UUID;

import ing.master.teamplanner.api.Dtos.DemandDto;
import ing.master.teamplanner.api.Dtos.GroupDto;
import ing.master.teamplanner.api.Dtos.ProjectDto;
import ing.master.teamplanner.api.Dtos.ScenarioDoc;
import ing.master.teamplanner.api.Dtos.TaskDto;
import ing.master.teamplanner.solver.PlanSolution;
import ing.master.teamplanner.solver.PlanTask;
import ing.master.teamplanner.solver.SimModel;
import ing.master.teamplanner.solver.TaskSequence;
import ing.master.teamplanner.solver.WorkCalendar;

/** Compiles a scenario document into the index-based solver model. */
public final class ProblemBuilder {

    public record Built(ScenarioDoc doc, WorkCalendar calendar, SimModel model, PlanSolution solution) {

        public int[] initialOrder() {
            return solution.orderIndices();
        }
    }

    private ProblemBuilder() {
    }

    public static Built build(ScenarioDoc doc, List<UUID> warmStartTaskKeys) {
        WorkCalendar cal = new WorkCalendar(doc.startDate());
        List<GroupDto> groups = doc.groups();
        List<ProjectDto> projects = doc.projects();
        List<TaskDto> tasks = doc.tasks();
        int n = tasks.size();
        int g = groups.size();
        int p = projects.size();

        Map<UUID, Integer> groupIdx = indexBy(groups.stream().map(GroupDto::id).toList());
        Map<UUID, Integer> projectIdx = indexBy(projects.stream().map(ProjectDto::id).toList());
        Map<UUID, Integer> taskIdx = indexBy(tasks.stream().map(TaskDto::id).toList());

        long[] capacity = new long[g];
        for (int k = 0; k < g; k++) {
            capacity[k] = centi(groups.get(k).capacity());
        }

        int[] projectPriority = new int[p];
        int[] deadlineDay = new int[p];
        boolean[] hasDeadline = new boolean[p];
        for (int i = 0; i < p; i++) {
            ProjectDto pr = projects.get(i);
            projectPriority[i] = pr.priority();
            if (pr.deadline() != null) {
                hasDeadline[i] = true;
                deadlineDay[i] = cal.indexOnOrBefore(pr.deadline());
            }
        }

        int defaultParallel = doc.parallelPct() != null ? doc.parallelPct() : ScenarioService.DEFAULT_PARALLEL_PCT;
        long[][] crew = new long[n][g];
        int[][] duration = new int[n][g];
        int[][] preds = new int[n][];
        List<List<Integer>> succ = new ArrayList<>();
        int[] earliest = new int[n];
        int[] taskProject = new int[n];
        int[] taskDeadlineDay = new int[n];
        boolean[] taskHasDeadline = new boolean[n];
        for (int t = 0; t < n; t++) {
            succ.add(new ArrayList<>());
        }
        for (int t = 0; t < n; t++) {
            TaskDto task = tasks.get(t);
            int pr = projectIdx.get(task.projectId());
            taskProject[t] = pr;
            LocalDate es = projects.get(pr).earliestStart();
            earliest[t] = es == null ? 0 : cal.indexOnOrAfter(es);
            if (task.deadline() != null) {
                taskHasDeadline[t] = true;
                taskDeadlineDay[t] = cal.indexOnOrBefore(task.deadline());
            }
            int parallel = task.parallelPct() != null ? task.parallelPct() : defaultParallel;
            for (DemandDto d : nullSafe(task.demands())) {
                int k = groupIdx.get(d.groupId());
                crew[t][k] = centi(d.people());
                duration[t][k] = duration(centi(d.effort()), crew[t][k], parallel);
            }
            List<UUID> deps = nullSafe(task.dependsOn());
            preds[t] = new int[deps.size()];
            for (int i = 0; i < deps.size(); i++) {
                int dep = taskIdx.get(deps.get(i));
                preds[t][i] = dep;
                succ.get(dep).add(t);
            }
        }
        int[][] succs = new int[n][];
        for (int t = 0; t < n; t++) {
            succs[t] = succ.get(t).stream().mapToInt(Integer::intValue).toArray();
        }

        SimModel model = new SimModel(n, g, capacity, crew, duration, preds, succs, earliest, taskProject,
                taskDeadlineDay, taskHasDeadline, projectPriority, deadlineDay, hasDeadline, SimModel.DEFAULT_HORIZON);

        List<PlanTask> planTasks = new ArrayList<>(n);
        for (int t = 0; t < n; t++) {
            planTasks.add(new PlanTask(tasks.get(t).id().toString(), t));
        }
        int[] order = initialOrder(model, warmStartTaskKeys, tasks);
        List<PlanTask> sequence = new ArrayList<>(n);
        for (int t : order) {
            sequence.add(planTasks.get(t));
        }
        PlanSolution solution = new PlanSolution(model, planTasks,
                new ArrayList<>(List.of(new TaskSequence("sequence", sequence))));
        return new Built(doc, cal, model, solution);
    }

    /** Topological order by (priority, project position, task position), optionally seeded by a previous order. */
    static int[] initialOrder(SimModel m, List<UUID> warmKeys, List<TaskDto> tasks) {
        int n = m.taskCount();
        Comparator<Integer> rank = Comparator.<Integer>comparingInt(t -> m.projectPriority()[m.taskProject()[t]])
                .thenComparingInt(t -> m.taskProject()[t])
                .thenComparingInt(t -> t);
        int[] indegree = new int[n];
        for (int t = 0; t < n; t++) {
            indegree[t] = m.predecessors()[t].length;
        }
        PriorityQueue<Integer> queue = new PriorityQueue<>(rank);
        for (int t = 0; t < n; t++) {
            if (indegree[t] == 0) {
                queue.add(t);
            }
        }
        int[] topo = new int[n];
        int i = 0;
        while (!queue.isEmpty()) {
            int t = queue.poll();
            topo[i++] = t;
            for (int s : m.successors()[t]) {
                if (--indegree[s] == 0) {
                    queue.add(s);
                }
            }
        }
        if (i != n) {
            throw new IllegalStateException("Dependency cycle");
        }
        if (warmKeys == null || warmKeys.isEmpty()) {
            return topo;
        }

        int[] topoRank = new int[n];
        for (int r = 0; r < n; r++) {
            topoRank[topo[r]] = r;
        }
        Map<UUID, Integer> byKey = new HashMap<>();
        for (int t = 0; t < n; t++) {
            byKey.put(tasks.get(t).key(), t);
        }
        LinkedHashSet<Integer> warm = new LinkedHashSet<>();
        for (UUID key : warmKeys) {
            Integer t = byKey.get(key);
            if (t != null) {
                warm.add(t);
            }
        }
        List<Integer> result = new ArrayList<>(warm);
        for (int t : topo) {
            if (warm.contains(t)) {
                continue;
            }
            int pos = result.size();
            for (int j = 0; j < result.size(); j++) {
                if (topoRank[result.get(j)] > topoRank[t]) {
                    pos = j;
                    break;
                }
            }
            result.add(pos, t);
        }
        return result.stream().mapToInt(Integer::intValue).toArray();
    }

    /**
     * Working days a crew needs for its part (Amdahl's law): {@code effort × (p + heads × (1 − p)) / people}, rounded
     * up. Effort is what one person alone would need; only the parallel share {@code p} is split between the heads
     * (a crew of 1.5 is two heads, one at 50%). Effort and crew in centi-units, {@code parallelPct} in percent.
     */
    static int duration(long effort, long crew, int parallelPct) {
        if (effort <= 0) {
            return 0;
        }
        if (crew <= 0) {
            return Integer.MAX_VALUE;
        }
        long heads = (crew + 99) / 100;
        long num = effort * (parallelPct + heads * (100 - parallelPct));
        long den = crew * 100;
        return (int) Math.min(Integer.MAX_VALUE, (num + den - 1) / den);
    }

    public static long centi(BigDecimal value) {
        if (value == null) {
            return 0;
        }
        return value.movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact();
    }

    private static <T> Map<T, Integer> indexBy(List<T> ids) {
        Map<T, Integer> map = new HashMap<>();
        for (int i = 0; i < ids.size(); i++) {
            map.put(ids.get(i), i);
        }
        return map;
    }

    private static <T> List<T> nullSafe(List<T> list) {
        return list == null ? List.of() : list;
    }
}
