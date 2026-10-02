package ing.master.teamplanner.solver;

/**
 * Immutable, index-based scheduling input. Capacity and crews are in centi-FTE. {@code crew[t][k]} people of team
 * {@code k} work on task {@code t} for {@code duration[t][k]} working days (0 = the team isn't needed).
 */
public record SimModel(
        int taskCount,
        int groupCount,
        long[] capacity,
        long[][] crew,
        int[][] duration,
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
