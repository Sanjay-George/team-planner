package ing.master.teamplanner.solver;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Turns a task priority order into a schedule. On each working day, every team's people go to the ready tasks in
 * order, each task taking up to its maximum in whole people. People move as soon as something changes: when a task
 * finishes, they pick up the next one; when a task earlier in the order becomes ready, it takes them from later ones.
 * Teams start their part of a task independently. Allocation stays constant between those events, so the loop jumps
 * from event to event.
 */
public final class ScheduleSimulator {

    /** {@code people} of {@code group} on {@code task}, working days {@code fromDay}–{@code toDay}. */
    public record Segment(int task, int group, int fromDay, int toDay, int people) {
    }

    public record Result(int[] start, int[] end, boolean[] finished, int unfinished, int[] projectStart,
                         int[] projectFinish, List<Segment> segments) {
    }

    /** Work left below this many person-days counts as done: rounding noise, far below any real remainder. */
    private static final double EPS = 1e-7;

    private ScheduleSimulator() {
    }

    public static Result simulate(SimModel m, int[] order, boolean recordSegments) {
        int n = m.taskCount();
        int g = m.groupCount();
        double[][] rem = new double[n][];
        for (int t = 0; t < n; t++) {
            rem[t] = m.effort()[t].clone();
        }
        int[] pendingPreds = new int[n];
        for (int t = 0; t < n; t++) {
            pendingPreds[t] = m.predecessors()[t].length;
        }
        int[] ready = m.earliestStartDay().clone();
        int[] start = new int[n];
        int[] end = new int[n];
        Arrays.fill(start, -1);
        Arrays.fill(end, -1);
        boolean[] done = new boolean[n];
        int doneCount = 0;
        List<Segment> segments = recordSegments ? new ArrayList<>() : null;
        int[] lastSegment = recordSegments ? new int[n * g] : null;
        if (recordSegments) {
            Arrays.fill(lastSegment, -1);
        }

        int[] free = new int[g];
        int[] allocTask = new int[n * g];
        int[] allocGroup = new int[n * g];
        int[] allocPeople = new int[n * g];
        double[] allocRate = new double[n * g];

        int day = 0;
        while (doneCount < n && day < m.horizon()) {
            // Tasks without remaining work finish the moment they are ready; successors may start the same day.
            boolean changed = true;
            while (changed) {
                changed = false;
                for (int t : order) {
                    if (!done[t] && pendingPreds[t] == 0 && ready[t] <= day && isDone(rem[t])) {
                        if (start[t] < 0) {
                            start[t] = day;
                        }
                        complete(m, t, day - 1, done, end, pendingPreds, ready);
                        doneCount++;
                        changed = true;
                    }
                }
            }
            if (doneCount == n) {
                break;
            }

            System.arraycopy(m.capacity(), 0, free, 0, g);
            int allocCount = 0;
            long span = Long.MAX_VALUE;
            int nextReady = Integer.MAX_VALUE;
            for (int t : order) {
                if (done[t] || pendingPreds[t] > 0) {
                    continue;
                }
                if (ready[t] > day) {
                    nextReady = Math.min(nextReady, ready[t]);
                    continue;
                }
                for (int k = 0; k < g; k++) {
                    double r = rem[t][k];
                    int people = Math.min(m.maxPeople()[t][k], free[k]);
                    if (r <= EPS || people <= 0) {
                        continue;
                    }
                    free[k] -= people;
                    double rate = SimModel.rate(people, m.parallelPct()[t]);
                    allocTask[allocCount] = t;
                    allocGroup[allocCount] = k;
                    allocPeople[allocCount] = people;
                    allocRate[allocCount] = rate;
                    allocCount++;
                    span = Math.min(span, (long) Math.ceil((r - EPS) / rate));
                    if (start[t] < 0) {
                        start[t] = day;
                    }
                }
            }

            if (allocCount == 0) {
                if (nextReady == Integer.MAX_VALUE) {
                    break; // What's left needs a team without people.
                }
                day = nextReady;
                continue;
            }

            long steps = Math.min(span, (long) m.horizon() - day);
            if (nextReady != Integer.MAX_VALUE) {
                steps = Math.min(steps, nextReady - day);
            }
            int length = (int) steps;
            for (int i = 0; i < allocCount; i++) {
                int t = allocTask[i];
                int k = allocGroup[i];
                rem[t][k] -= allocRate[i] * length;
                if (rem[t][k] <= EPS) {
                    rem[t][k] = 0;
                }
                if (recordSegments) {
                    record(segments, lastSegment, t * g + k, new Segment(t, k, day, day + length - 1, allocPeople[i]));
                }
            }
            day += length;
            for (int i = 0; i < allocCount; i++) {
                int t = allocTask[i];
                if (!done[t] && isDone(rem[t])) {
                    complete(m, t, day - 1, done, end, pendingPreds, ready);
                    doneCount++;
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
            int finish = done[t] ? end[t] : m.horizon();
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
        return new Result(start, end, done, n - doneCount, projectStart, projectFinish, segments);
    }

    /** Adds a segment, extending the part's previous one when it continues it with the same people. */
    private static void record(List<Segment> segments, int[] last, int part, Segment s) {
        int i = last[part];
        if (i >= 0) {
            Segment prev = segments.get(i);
            if (prev.people() == s.people() && prev.toDay() + 1 == s.fromDay()) {
                segments.set(i, new Segment(s.task(), s.group(), prev.fromDay(), s.toDay(), s.people()));
                return;
            }
        }
        last[part] = segments.size();
        segments.add(s);
    }

    private static void complete(SimModel m, int t, int endDay, boolean[] done, int[] end, int[] pendingPreds,
                                 int[] ready) {
        done[t] = true;
        end[t] = endDay;
        for (int s : m.successors()[t]) {
            pendingPreds[s]--;
            ready[s] = Math.max(ready[s], endDay + 1);
        }
    }

    private static boolean isDone(double[] values) {
        for (double v : values) {
            if (v > EPS) {
                return false;
            }
        }
        return true;
    }
}
