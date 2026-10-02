package ing.master.teamplanner.solver;

/**
 * Immutable, index-based scheduling input. Teams and crews are in whole people. Team {@code k} works on task {@code t}
 * with at most {@code maxPeople[t][k]} people for {@code effort[t][k]} person-days (0 = the team isn't needed), and
 * {@code parallelPct[t]} percent of that work splits between them.
 */
public record SimModel(
        int taskCount,
        int groupCount,
        int[] capacity,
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
        int horizon) {

    public static final int DEFAULT_HORIZON = 1300;
    public static final int PRIORITY_LEVELS = 5;

    public int projectCount() {
        return projectPriority.length;
    }

    /**
     * Person-days of a task's work that {@code people} get done in one working day (Amdahl's law): only the parallel
     * share splits between them, so each extra person adds coordination. 1 person does 1; 2 people at 80% do 1.67.
     */
    public static double rate(int people, int parallelPct) {
        return 100.0 * people / (parallelPct + people * (100.0 - parallelPct));
    }
}
