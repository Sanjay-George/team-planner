package ing.master.teamplanner.solver;

import java.util.Arrays;

/**
 * Immutable, index-based scheduling input. Teams and crews are in whole people. Team {@code k} works on task {@code t}
 * with at most {@code maxPeople[t][k]} people for {@code effort[t][k]} person-days (0 = the team isn't needed), and
 * {@code parallelPct[t]} percent of that work splits between them.
 * <p>
 * Team sizes change over time: from working day {@code sizeFromDay[i]} on (ascending, the first is 0), team {@code k}
 * has {@code sizes[i][k]} people.
 * <p>
 * The priority order has an entry per task ({@code 0..taskCount-1}) and one per extra person a task may take beyond
 * the first of a team: entry {@code taskCount + e} is one more person of {@code extraGroup[e]} on {@code extraTask[e]}.
 * A task with 2 people at most has one extra per team, which the order can put anywhere, so a task only uses its
 * maximum when that helps.
 */
public record SimModel(
        int taskCount,
        int groupCount,
        int[] sizeFromDay,
        int[][] sizes,
        int[][] maxPeople,
        double[][] effort,
        int[] parallelPct,
        int[][] predecessors,
        int[][] successors,
        int[] earliestStartDay,
        int[] taskProject,
        int[] taskDeadlineDay,
        boolean[] taskHasDeadline,
        int[] projectPriority,
        int[] projectDeadlineDay,
        boolean[] projectHasDeadline,
        int[] extraTask,
        int[] extraGroup,
        int horizon) {

    public static final int DEFAULT_HORIZON = 1300;
    public static final int PRIORITY_LEVELS = 5;

    public int projectCount() {
        return projectPriority.length;
    }

    /** Entries in a priority order: the tasks and their extras. */
    public int orderSize() {
        return taskCount + extraTask.length;
    }

    /** {@code taskOrder} with each task's extras right after it: every task takes its maximum when people are free. */
    public int[] extrasAfterTasks(int[] taskOrder) {
        int[] order = new int[taskOrder.length + extraTask.length];
        int i = 0;
        for (int t : taskOrder) {
            order[i++] = t;
            for (int e = 0; e < extraTask.length; e++) {
                if (extraTask[e] == t) {
                    order[i++] = taskCount + e;
                }
            }
        }
        return Arrays.copyOf(order, i);
    }

    /**
     * Person-days of a task's work that {@code people} get done in one working day (Amdahl's law): only the parallel
     * share splits between them, so each extra person adds coordination. 1 person does 1; 2 people at 80% do 1.67.
     */
    public static double rate(int people, int parallelPct) {
        return 100.0 * people / (parallelPct + people * (100.0 - parallelPct));
    }
}
