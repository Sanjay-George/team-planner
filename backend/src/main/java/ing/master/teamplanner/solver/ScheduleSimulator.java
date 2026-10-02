package ing.master.teamplanner.solver;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Turns a task priority order into a schedule. On each working day, tasks are visited in order and every
 * eligible task takes {@code min(maxAlloc, capacity left, effort left)} per group. Allocation stays constant
 * between events (a task or group finishing, a task becoming ready), so the loop jumps from event to event.
 */
public final class ScheduleSimulator {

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
        long[][] rem = new long[n][];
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

        long[] capLeft = new long[g];
        int[] allocTask = new int[n * g];
        int[] allocGroup = new int[n * g];
        long[] allocAmount = new long[n * g];

        int day = 0;
        while (doneCount < n && day < m.horizon()) {
            // Tasks without remaining effort finish the moment they are ready; successors may start the same day.
            boolean changed = true;
            while (changed) {
                changed = false;
                for (int t : order) {
                    if (!done[t] && pendingPreds[t] == 0 && ready[t] <= day && isZero(rem[t])) {
                        start[t] = day;
                        complete(m, t, day - 1, done, end, pendingPreds, ready);
                        doneCount++;
                        changed = true;
                    }
                }
            }
            if (doneCount == n) {
                break;
            }

            System.arraycopy(m.capacity(), 0, capLeft, 0, g);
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
                long[] maxAlloc = m.maxAlloc()[t];
                for (int k = 0; k < g; k++) {
                    long r = rem[t][k];
                    if (r <= 0) {
                        continue;
                    }
                    long a = Math.min(maxAlloc[k], Math.min(capLeft[k], r));
                    if (a <= 0) {
                        continue;
                    }
                    capLeft[k] -= a;
                    allocTask[allocCount] = t;
                    allocGroup[allocCount] = k;
                    allocAmount[allocCount] = a;
                    allocCount++;
                    span = Math.min(span, r / a);
                    if (start[t] < 0) {
                        start[t] = day;
                    }
                }
            }

            if (allocCount == 0) {
                if (nextReady == Integer.MAX_VALUE) {
                    break; // Remaining tasks need a group without capacity.
                }
                day = nextReady;
                continue;
            }

            long steps = Math.min(span, (long) m.horizon() - day);
            if (nextReady != Integer.MAX_VALUE) {
                steps = Math.min(steps, nextReady - day);
            }
            int m1 = (int) steps;
            for (int i = 0; i < allocCount; i++) {
                rem[allocTask[i]][allocGroup[i]] -= allocAmount[i] * m1;
                if (recordSegments) {
                    segments.add(new Segment(allocTask[i], allocGroup[i], day, day + m1 - 1, allocAmount[i]));
                }
            }
            day += m1;
            for (int i = 0; i < allocCount; i++) {
                int t = allocTask[i];
                if (!done[t] && isZero(rem[t])) {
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

    private static void complete(SimModel m, int t, int endDay, boolean[] done, int[] end, int[] pendingPreds,
                                 int[] ready) {
        done[t] = true;
        end[t] = endDay;
        for (int s : m.successors()[t]) {
            pendingPreds[s]--;
            ready[s] = Math.max(ready[s], endDay + 1);
        }
    }

    private static boolean isZero(long[] values) {
        for (long v : values) {
            if (v > 0) {
                return false;
            }
        }
        return true;
    }
}
