package ing.master.teamplanner.solver;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.PriorityQueue;

/**
 * Turns a task priority order into a schedule (serial schedule generation). Tasks are placed one at a time, in
 * order, as soon as their dependencies are done and every team they need has its whole crew free for as long as its
 * part takes. The teams of a task start together and each leaves when its part is done. A task placed later can only
 * use the time and people the tasks before it left free, so it never delays them; it can fill gaps before them.
 * A task whose dependencies come later in the order waits for them: the next placed task is always the first one in
 * the order whose dependencies are placed.
 */
public final class ScheduleSimulator {

    /** A crew of {@code alloc} centi-FTE of {@code group} on {@code task}, working days {@code fromDay}–{@code toDay}. */
    public record Segment(int task, int group, int fromDay, int toDay, long alloc) {
    }

    public record Result(int[] start, int[] end, boolean[] finished, int unfinished, int[] projectStart,
                         int[] projectFinish, List<Segment> segments) {
    }

    private ScheduleSimulator() {
    }

    public static Result simulate(SimModel m, int[] order, boolean recordSegments) {
        int n = m.taskCount();
        int g = m.groupCount();
        int horizon = m.horizon();
        long[][] used = new long[g][horizon];
        int[] start = new int[n];
        int[] end = new int[n];
        Arrays.fill(start, -1);
        Arrays.fill(end, -1);
        boolean[] done = new boolean[n];
        int unfinished = 0;
        List<Segment> segments = recordSegments ? new ArrayList<>() : null;

        int[] position = new int[n];
        for (int i = 0; i < order.length; i++) {
            position[order[i]] = i;
        }
        int[] pendingPreds = new int[n];
        int[] ready = m.earliestStartDay().clone();
        boolean[] blocked = new boolean[n];
        PriorityQueue<Integer> placeable = new PriorityQueue<>((a, b) -> Integer.compare(position[a], position[b]));
        for (int t = 0; t < n; t++) {
            pendingPreds[t] = m.predecessors()[t].length;
            if (pendingPreds[t] == 0) {
                placeable.add(t);
            }
        }

        while (!placeable.isEmpty()) {
            int t = placeable.poll();
            int s = blocked[t] ? -1 : place(m, used, t, ready[t]);
            if (s >= 0) {
                int[] dur = m.duration()[t];
                int longest = 0;
                for (int k = 0; k < g; k++) {
                    if (dur[k] <= 0) {
                        continue;
                    }
                    longest = Math.max(longest, dur[k]);
                    long c = m.crew()[t][k];
                    for (int d = s; d < s + dur[k]; d++) {
                        used[k][d] += c;
                    }
                    if (recordSegments) {
                        segments.add(new Segment(t, k, s, s + dur[k] - 1, c));
                    }
                }
                start[t] = s;
                end[t] = s + longest - 1; // a task without work ends the day before it starts
                done[t] = true;
            } else {
                unfinished++;
            }
            for (int succ : m.successors()[t]) {
                if (done[t]) {
                    ready[succ] = Math.max(ready[succ], end[t] + 1);
                } else {
                    blocked[succ] = true;
                }
                if (--pendingPreds[succ] == 0) {
                    placeable.add(succ);
                }
            }
        }

        int p = m.projectCount();
        int[] projectStart = new int[p];
        int[] projectFinish = new int[p];
        Arrays.fill(projectStart, Integer.MAX_VALUE);
        Arrays.fill(projectFinish, -1);
        for (int t = 0; t < n; t++) {
            int pr = m.taskProject()[t];
            int finish = done[t] ? end[t] : horizon;
            projectFinish[pr] = Math.max(projectFinish[pr], finish);
            if (start[t] >= 0) {
                projectStart[pr] = Math.min(projectStart[pr], start[t]);
            }
        }
        for (int i = 0; i < p; i++) {
            if (projectStart[i] == Integer.MAX_VALUE) {
                projectStart[i] = -1;
            }
        }
        return new Result(start, end, done, unfinished, projectStart, projectFinish, segments);
    }

    /** The first day from {@code earliest} on where every crew of {@code t} fits for its whole part; -1 if none. */
    private static int place(SimModel m, long[][] used, int t, int earliest) {
        int[] dur = m.duration()[t];
        long[] crew = m.crew()[t];
        int horizon = m.horizon();
        int s = earliest;
        while (true) {
            int conflict = -1;
            boolean fits = true;
            for (int k = 0; k < m.groupCount(); k++) {
                if (dur[k] <= 0) {
                    continue;
                }
                if (dur[k] > horizon || s + dur[k] > horizon) {
                    return -1;
                }
                long free = m.capacity()[k] - crew[k];
                // The last conflicting day: no start on or before it can fit this crew.
                for (int d = s + dur[k] - 1; d >= s; d--) {
                    if (used[k][d] > free) {
                        conflict = Math.max(conflict, d);
                        fits = false;
                        break;
                    }
                }
            }
            if (fits) {
                return s < horizon ? s : -1;
            }
            s = conflict + 1;
        }
    }
}
