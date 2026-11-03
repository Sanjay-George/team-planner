package ing.master.teamplanner.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonAlias;

/** JSON shapes shared by the REST API, run snapshots and run results. */
public final class Dtos {

    private Dtos() {
    }

    /**
     * {@code parallelPct}: the default parallel share of tasks, in percent (null = 80); {@code holidays}: days nobody
     * works, besides weekends; {@code slot}: an alternative's number, 1 to 5, and null for a plan (read-only).
     */
    public record ScenarioDoc(UUID id, String name, LocalDate startDate, Integer parallelPct, UUID parentId,
                              int version, Instant updatedAt, List<GroupDto> groups, List<ProjectDto> projects,
                              List<TaskDto> tasks, List<HolidayDto> holidays, Integer slot) {
    }

    /** Nobody works from {@code from} to {@code to}, both included. */
    public record HolidayDto(LocalDate from, LocalDate to, String name) {
    }

    /** {@code capacity}: the team size when the plan starts; {@code changes}: its size from later dates on. */
    public record GroupDto(UUID id, UUID key, String name, BigDecimal capacity, List<SizeChangeDto> changes) {
    }

    /** From {@code from} on, the team has {@code size} people: someone joins or leaves. */
    public record SizeChangeDto(LocalDate from, BigDecimal size) {
    }

    /** {@code excluded}: B leaves the project out, with all its tasks. */
    public record ProjectDto(UUID id, UUID key, String name, int priority, LocalDate deadline,
                             LocalDate earliestStart, String color, boolean excluded) {
    }

    /**
     * {@code parallelPct}: share of the work that can be split between people, in percent (null = default);
     * {@code excluded}: B leaves the task out, and with it every task that waits for it; {@code earliestStart}: no work
     * starts before this date; {@code done}: finished already, so it isn't planned and nothing waits for it.
     */
    public record TaskDto(UUID id, UUID key, UUID projectId, String name, List<DemandDto> demands,
                          List<UUID> dependsOn, LocalDate deadline, Integer parallelPct, boolean excluded,
                          LocalDate earliestStart, boolean done) {
    }

    /** {@code effort}: person-days for one person doing it alone; {@code people}: the most people at once, whole. */
    public record DemandDto(UUID groupId, BigDecimal effort, BigDecimal people) {
    }

    /** A plan in the list. {@code latest}: its latest finished plan, or null when it has none. */
    public record ScenarioSummary(UUID id, String name, LocalDate startDate, UUID parentId, Instant updatedAt,
                                  int projectCount, int taskCount, int teamCount, LatestRun latest) {
    }

    /**
     * The headline of a plan's latest finished run. {@code status} is the newest run's, which may still be solving or
     * have failed; {@code stale}: the inputs changed after the finished run started.
     */
    public record LatestRun(String status, boolean stale, LocalDate endDate, int deadlinesMet, int deadlinesTotal,
                            List<LatestProject> projects) {
    }

    public record LatestProject(UUID key, String name, String color, int priority, LocalDate start, LocalDate finish,
                                LocalDate deadline, Integer lateDays) {
    }

    public record CreateScenario(String name, LocalDate startDate) {
    }

    public record CloneScenario(String name) {
    }

    /** {@code from}: an alternative of the same plan to duplicate; null for a fresh copy of the plan. */
    public record NewAlternative(UUID from) {
    }

    /** {@code warmStartRunId}: start from that run's task order, of this scenario or its original. */
    public record SolveRequest(UUID warmStartRunId) {
    }

    public record RunSummary(UUID id, UUID scenarioId, String status, String score, Instant startedAt,
                             Instant finishedAt, boolean stale, LocalDate endDate) {
    }

    public record RunDetail(RunSummary run, PlanResult result, String error) {
    }

    /** {@code holidays}: the ones the plan was made with; null in runs saved before holidays existed. */
    public record PlanResult(String score, boolean feasible, LocalDate startDate, LocalDate endDate,
                             int unfinishedTasks, List<TaskResult> tasks, List<ProjectResult> projects,
                             List<GroupLoad> groups, List<HolidayDto> holidays) {
    }

    public record TaskResult(UUID taskId, UUID taskKey, UUID projectId, String name, boolean finished,
                             LocalDate start, LocalDate end, Integer startDay, Integer endDay,
                             List<AllocSegment> allocations, LocalDate deadline, Integer lateDays) {
    }

    /** {@code people} of the team on the task from {@code from} to {@code to}; runs saved before M2 call it "fte". */
    public record AllocSegment(UUID groupId, LocalDate from, LocalDate to, int fromDay, int toDay,
                               @JsonAlias("fte") double people) {
    }

    public record ProjectResult(UUID projectId, UUID projectKey, String name, int priority, LocalDate start,
                                LocalDate finish, Integer finishDay, LocalDate deadline, Integer lateDays) {
    }

    /**
     * {@code capacity}: the team size on day 0; {@code sizes}: the size over time, from day 0 on (missing in runs saved
     * before team sizes could change).
     */
    public record GroupLoad(UUID groupId, UUID groupKey, String name, double capacity, List<LoadSegment> load,
                            List<SizeStep> sizes) {
    }

    /** The team has {@code size} people from working day {@code fromDay} on, until the next step. */
    public record SizeStep(LocalDate from, int fromDay, int size) {
    }

    /** {@code people} of the team busy; runs saved before M2 call it "fte". */
    public record LoadSegment(LocalDate from, LocalDate to, int fromDay, int toDay, @JsonAlias("fte") double people) {
    }

    public record ErrorBody(String message, List<String> errors) {
    }
}
