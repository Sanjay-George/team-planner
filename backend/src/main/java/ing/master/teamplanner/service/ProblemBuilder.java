package ing.master.teamplanner.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

import ing.master.teamplanner.api.Dtos.DemandDto;
import ing.master.teamplanner.api.Dtos.GroupDto;
import ing.master.teamplanner.api.Dtos.HolidayDto;
import ing.master.teamplanner.api.Dtos.ProjectDto;
import ing.master.teamplanner.api.Dtos.ScenarioDoc;
import ing.master.teamplanner.api.Dtos.SizeChangeDto;
import ing.master.teamplanner.api.Dtos.TaskDto;
import ai.timefold.solver.core.api.score.BendableScore;
import ing.master.teamplanner.solver.PlanScoreCalculator;
import ing.master.teamplanner.solver.PlanSolution;
import ing.master.teamplanner.solver.PlanTask;
import ing.master.teamplanner.solver.ScheduleSimulator;
import ing.master.teamplanner.solver.SimModel;
import ing.master.teamplanner.solver.TaskSequence;
import ing.master.teamplanner.solver.WorkCalendar;

/** Compiles a scenario document into the index-based solver model. */
public final class ProblemBuilder {

    public record Built(ScenarioDoc doc, WorkCalendar calendar, SimModel model, PlanSolution solution) {

        public int[] initialOrder() {
            return solution.orderIndices();
        }

        /** Keys that survive copies and edits, for warm starts: the task key, or "taskKey/teamKey" for an extra. */
        public List<String> orderKeys(int[] order) {
            int n = model.taskCount();
            List<String> keys = new ArrayList<>(order.length);
            for (int entry : order) {
                if (entry < n) {
                    keys.add(doc.tasks().get(entry).key().toString());
                } else {
                    int e = entry - n;
                    keys.add(doc.tasks().get(model.extraTask()[e]).key() + EXTRA_SEPARATOR
                            + doc.groups().get(model.extraGroup()[e]).key());
                }
            }
            return keys;
        }
    }

    private static final String EXTRA_SEPARATOR = "/";

    private ProblemBuilder() {
    }

    /**
     * Plans {@code doc} without what it leaves out; the result's tasks and projects are the ones left.
     * {@code warmStartKeys}: a previous run's {@link Built#orderKeys}, or null.
     */
    public static Built build(ScenarioDoc full, List<String> warmStartKeys) {
        ScenarioDoc doc = ScenarioService.inPlan(full);
        WorkCalendar cal = new WorkCalendar(doc.startDate(), holidayDates(doc.holidays()));
        List<GroupDto> groups = doc.groups();
        List<ProjectDto> projects = doc.projects();
        List<TaskDto> tasks = doc.tasks();
        int n = tasks.size();
        int g = groups.size();
        int p = projects.size();

        Map<UUID, Integer> groupIdx = indexBy(groups.stream().map(GroupDto::id).toList());
        Map<UUID, Integer> projectIdx = indexBy(projects.stream().map(ProjectDto::id).toList());
        Map<UUID, Integer> taskIdx = indexBy(tasks.stream().map(TaskDto::id).toList());

        TeamSizes sizes = teamSizes(groups, cal);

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
        int[][] maxPeople = new int[n][g];
        double[][] effort = new double[n][g];
        int[] parallelPct = new int[n];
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
            if (task.earliestStart() != null) {
                earliest[t] = Math.max(earliest[t], cal.indexOnOrAfter(task.earliestStart()));
            }
            if (task.deadline() != null) {
                taskHasDeadline[t] = true;
                taskDeadlineDay[t] = cal.indexOnOrBefore(task.deadline());
            }
            parallelPct[t] = task.parallelPct() != null ? task.parallelPct() : defaultParallel;
            for (DemandDto d : nullSafe(task.demands())) {
                int k = groupIdx.get(d.groupId());
                maxPeople[t][k] = people(d.people());
                effort[t][k] = d.effort() == null ? 0 : d.effort().doubleValue();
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

        // A task can take a person who only joins later, so its extras go up to the team's largest size.
        int[] peak = new int[g];
        for (int[] step : sizes.sizes()) {
            for (int k = 0; k < g; k++) {
                peak[k] = Math.max(peak[k], step[k]);
            }
        }
        List<Integer> extraTask = new ArrayList<>();
        List<Integer> extraGroup = new ArrayList<>();
        for (int t = 0; t < n; t++) {
            for (int k = 0; k < g; k++) {
                if (effort[t][k] <= 0) {
                    continue;
                }
                for (int j = 1; j < Math.min(maxPeople[t][k], peak[k]); j++) {
                    extraTask.add(t);
                    extraGroup.add(k);
                }
            }
        }

        SimModel model = new SimModel(n, g, sizes.fromDay(), sizes.sizes(), maxPeople, effort, parallelPct, preds, succs, earliest,
                taskProject, taskDeadlineDay, taskHasDeadline, projectPriority, deadlineDay, hasDeadline,
                toArray(extraTask), toArray(extraGroup), SimModel.DEFAULT_HORIZON);

        List<PlanTask> planTasks = new ArrayList<>(model.orderSize());
        for (int t = 0; t < n; t++) {
            planTasks.add(new PlanTask(tasks.get(t).id().toString(), t));
        }
        for (int e = 0; e < extraTask.size(); e++) {
            planTasks.add(new PlanTask(tasks.get(extraTask.get(e)).id() + EXTRA_SEPARATOR
                    + groups.get(extraGroup.get(e)).id() + EXTRA_SEPARATOR + e, n + e));
        }
        int[] order = initialOrder(model, warmStartKeys, tasks, groups);
        List<PlanTask> sequence = new ArrayList<>(order.length);
        for (int t : order) {
            sequence.add(planTasks.get(t));
        }
        PlanSolution solution = new PlanSolution(model, planTasks,
                new ArrayList<>(List.of(new TaskSequence("sequence", sequence))));
        return new Built(doc, cal, model, solution);
    }

    /**
     * The best start of: each task's extras right after it (every task takes its maximum), all extras last (tasks take
     * one person each before any takes a second), and where the warm start had them.
     */
    static int[] initialOrder(SimModel m, List<String> warmKeys, List<TaskDto> tasks, List<GroupDto> groups) {
        List<String> warm = warmKeys == null ? List.of() : warmKeys;
        List<UUID> warmTasks = warm.stream().filter(key -> !key.contains(EXTRA_SEPARATOR)).map(UUID::fromString)
                .toList();
        int[] taskOrder = taskOrder(m, warmTasks, tasks);

        int n = m.taskCount();
        int extras = m.extraTask().length;
        List<int[]> candidates = new ArrayList<>();
        if (warm.size() > warmTasks.size()) {
            candidates.add(warmExtras(m, taskOrder, warm, tasks, groups));
        }
        candidates.add(m.extrasAfterTasks(taskOrder));
        if (extras > 0) {
            int[] last = Arrays.copyOf(taskOrder, n + extras);
            for (int e = 0; e < extras; e++) {
                last[n + e] = n + e;
            }
            candidates.add(last);
        }
        int[] best = null;
        BendableScore bestScore = null;
        for (int[] order : candidates) {
            BendableScore score = PlanScoreCalculator.score(m, ScheduleSimulator.simulate(m, order, false));
            if (bestScore == null || score.compareTo(bestScore) > 0) {
                best = order;
                bestScore = score;
            }
        }
        return best;
    }

    /** Extras after the task they followed in the warm start; the ones it didn't have right after their own task. */
    private static int[] warmExtras(SimModel m, int[] taskOrder, List<String> warm, List<TaskDto> tasks,
                                    List<GroupDto> groups) {
        int n = m.taskCount();
        int extras = m.extraTask().length;
        Map<String, ArrayDeque<Integer>> byKey = new HashMap<>();
        for (int e = 0; e < extras; e++) {
            String key = tasks.get(m.extraTask()[e]).key() + EXTRA_SEPARATOR + groups.get(m.extraGroup()[e]).key();
            byKey.computeIfAbsent(key, x -> new ArrayDeque<>()).add(n + e);
        }
        Map<String, Integer> taskByKey = new HashMap<>();
        for (int t = 0; t < n; t++) {
            taskByKey.put(tasks.get(t).key().toString(), t);
        }
        // after.get(0): before every task; after.get(t + 1): right after task t.
        List<List<Integer>> after = new ArrayList<>();
        for (int i = 0; i <= n; i++) {
            after.add(new ArrayList<>());
        }
        boolean[] placed = new boolean[extras];
        int anchor = -1;
        for (String key : warm) {
            if (!key.contains(EXTRA_SEPARATOR)) {
                anchor = taskByKey.getOrDefault(key, anchor);
                continue;
            }
            Integer entry = byKey.getOrDefault(key, new ArrayDeque<>()).poll();
            if (entry != null) {
                after.get(anchor + 1).add(entry);
                placed[entry - n] = true;
            }
        }
        for (int e = 0; e < extras; e++) {
            if (!placed[e]) {
                after.get(m.extraTask()[e] + 1).add(n + e);
            }
        }
        int[] order = new int[n + extras];
        int i = 0;
        for (int entry : after.get(0)) {
            order[i++] = entry;
        }
        for (int t : taskOrder) {
            order[i++] = t;
            for (int entry : after.get(t + 1)) {
                order[i++] = entry;
            }
        }
        return order;
    }

    /** Topological order by (priority, project position, task position), optionally seeded by a previous order. */
    static int[] taskOrder(SimModel m, List<UUID> warmKeys, List<TaskDto> tasks) {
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

    /** Team sizes from working day {@code fromDay[i]} on: {@code sizes[i][k]} people in team {@code k}. */
    record TeamSizes(int[] fromDay, int[][] sizes) {
    }

    /**
     * Each team's size over time: its size at the start, changed on the first working day on or after each change's date.
     * A change on or before the start sets the size from day 0; of two changes on the same working day, the later date
     * wins.
     */
    static TeamSizes teamSizes(List<GroupDto> groups, WorkCalendar cal) {
        int g = groups.size();
        TreeMap<Integer, Map<Integer, Integer>> changes = new TreeMap<>();
        changes.put(0, new HashMap<>());
        for (int k = 0; k < g; k++) {
            List<SizeChangeDto> sorted = nullSafe(groups.get(k).changes()).stream()
                    .sorted(Comparator.comparing(SizeChangeDto::from)).toList();
            for (SizeChangeDto c : sorted) {
                changes.computeIfAbsent(cal.indexOnOrAfter(c.from()), d -> new HashMap<>()).put(k, people(c.size()));
            }
        }
        int[] fromDay = new int[changes.size()];
        int[][] sizes = new int[changes.size()][];
        int[] current = new int[g];
        for (int k = 0; k < g; k++) {
            current[k] = people(groups.get(k).capacity());
        }
        int i = 0;
        for (var e : changes.entrySet()) {
            e.getValue().forEach((k, size) -> current[k] = size);
            fromDay[i] = e.getKey();
            sizes[i++] = current.clone();
        }
        return new TeamSizes(fromDay, sizes);
    }

    /** Every date in the holidays (validated: both ends set, in order). */
    public static Set<LocalDate> holidayDates(List<HolidayDto> holidays) {
        Set<LocalDate> dates = new HashSet<>();
        for (HolidayDto h : nullSafe(holidays)) {
            h.from().datesUntil(h.to().plusDays(1)).forEach(dates::add);
        }
        return dates;
    }

    /** Whole people (validated); null counts as nobody. */
    static int people(BigDecimal value) {
        return value == null ? 0 : value.setScale(0, RoundingMode.HALF_UP).intValueExact();
    }

    private static int[] toArray(List<Integer> values) {
        return values.stream().mapToInt(Integer::intValue).toArray();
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
