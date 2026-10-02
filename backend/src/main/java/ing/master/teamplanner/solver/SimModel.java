package ing.master.teamplanner.solver;

/**
 * Immutable, index-based scheduling input. Effort is in centi-man-days, capacity and allocation in centi-FTE,
 * so one day at allocation {@code a} burns {@code a} units of effort.
 */
public record SimModel(
        int taskCount,
        int groupCount,
        long[] capacity,
        long[][] effort,
        long[][] maxAlloc,
        int[][] predecessors,
        int[][] successors,
        int[] earliestStartDay,
        int[] taskProject,
        int[] taskDeadlineDay,
        boolean[] taskHasDeadline,
        int[] projectPriority,
        int[] projectDeadlineDay,
        boolean[] projectHasDeadline,
        int horizon) {

    public static final int DEFAULT_HORIZON = 1300;
    public static final int PRIORITY_LEVELS = 5;

    public int projectCount() {
        return projectPriority.length;
    }
}
