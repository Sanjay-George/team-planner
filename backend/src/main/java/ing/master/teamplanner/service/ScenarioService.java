package ing.master.teamplanner.service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.NotFoundException;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import ing.master.teamplanner.api.ApiExceptions.Conflict;
import ing.master.teamplanner.api.ApiExceptions.ValidationFailed;
import ing.master.teamplanner.api.Dtos.CreateScenario;
import ing.master.teamplanner.api.Dtos.DemandDto;
import ing.master.teamplanner.api.Dtos.GroupDto;
import ing.master.teamplanner.api.Dtos.HolidayDto;
import ing.master.teamplanner.api.Dtos.SizeChangeDto;
import ing.master.teamplanner.api.Dtos.LatestProject;
import ing.master.teamplanner.api.Dtos.LatestRun;
import ing.master.teamplanner.api.Dtos.PlanResult;
import ing.master.teamplanner.api.Dtos.ProjectDto;
import ing.master.teamplanner.api.Dtos.ScenarioDoc;
import ing.master.teamplanner.api.Dtos.ScenarioSummary;
import ing.master.teamplanner.api.Dtos.TaskDto;
import ing.master.teamplanner.domain.Project;
import ing.master.teamplanner.domain.ResourceGroup;
import ing.master.teamplanner.domain.Scenario;
import ing.master.teamplanner.domain.SolveRun;
import ing.master.teamplanner.domain.Task;
import ing.master.teamplanner.domain.TaskDemand;
import ing.master.teamplanner.domain.TaskDependency;

@ApplicationScoped
public class ScenarioService {

    /** Parallel share of tasks when a scenario doesn't set one, in percent. */
    public static final int DEFAULT_PARALLEL_PCT = 80;

    @Inject
    EntityManager em;

    @Inject
    ObjectMapper json;

    @Transactional
    public List<ScenarioSummary> list() {
        Map<UUID, Long> projectCounts = counts("select p.scenarioId, count(p) from Project p group by p.scenarioId");
        Map<UUID, Long> taskCounts = counts("select t.scenarioId, count(t) from Task t group by t.scenarioId");
        Map<UUID, Long> teamCounts = counts("select g.scenarioId, count(g) from ResourceGroup g group by g.scenarioId");
        Map<UUID, String> newestStatus = new HashMap<>();
        for (Object[] row : em.createQuery("select r.scenarioId, r.status from SolveRun r where r.startedAt = "
                + "(select max(o.startedAt) from SolveRun o where o.scenarioId = r.scenarioId)", Object[].class)
                .getResultList()) {
            newestStatus.put((UUID) row[0], (String) row[1]);
        }
        // Only the latest finished run of each plan is read, not every run's result.
        Map<UUID, Object[]> lastDone = new HashMap<>();
        for (Object[] row : em.createQuery("select r.scenarioId, r.startedAt, r.result from SolveRun r where r.status = ?1 "
                + "and r.startedAt = (select max(o.startedAt) from SolveRun o where o.scenarioId = r.scenarioId "
                + "and o.status = ?1)", Object[].class).setParameter(1, SolveRun.DONE).getResultList()) {
            lastDone.put((UUID) row[0], row);
        }
        Map<UUID, Map<UUID, String>> colors = new HashMap<>();
        for (Project p : Project.<Project>listAll()) {
            colors.computeIfAbsent(p.scenarioId, k -> new HashMap<>()).put(p.key, p.color);
        }

        List<Scenario> scenarios = Scenario.list("whatIfOf is null order by updatedAt desc");
        return scenarios.stream().map(s -> {
            Object[] done = lastDone.get(s.id);
            LatestRun latest = done == null ? null : latestRun(newestStatus.get(s.id),
                    s.updatedAt != null && s.updatedAt.isAfter((Instant) done[1]), readResult((String) done[2]),
                    colors.getOrDefault(s.id, Map.of()));
            return new ScenarioSummary(s.id, s.name, s.startDate, s.parentId, s.updatedAt,
                    projectCounts.getOrDefault(s.id, 0L).intValue(), taskCounts.getOrDefault(s.id, 0L).intValue(),
                    teamCounts.getOrDefault(s.id, 0L).intValue(), latest);
        }).toList();
    }

    /** Deadlines count as the plan page counts them: a task that can't be planned misses its deadline. */
    private static LatestRun latestRun(String status, boolean stale, PlanResult r, Map<UUID, String> colors) {
        int total = 0, met = 0;
        for (var p : r.projects()) {
            if (p.deadline() != null) {
                total++;
                if (p.lateDays() == null || p.lateDays() == 0) met++;
            }
        }
        for (var t : r.tasks()) {
            if (t.deadline() != null) {
                total++;
                int late = t.lateDays() != null ? t.lateDays() : t.finished() ? 0 : 1;
                if (late == 0) met++;
            }
        }
        List<LatestProject> projects = r.projects().stream().map(p -> new LatestProject(p.projectKey(), p.name(),
                colors.get(p.projectKey()), p.priority(), p.start(), p.finish(), p.deadline(), p.lateDays())).toList();
        return new LatestRun(status, stale, r.endDate(), met, total, projects);
    }

    private PlanResult readResult(String result) {
        try {
            return json.readValue(result, PlanResult.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    @Transactional
    public ScenarioDoc get(UUID id) {
        Scenario s = Scenario.findById(id);
        if (s == null) {
            throw new NotFoundException("Plan not found");
        }
        List<ResourceGroup> groups = ResourceGroup.list("scenarioId = ?1 order by sortIndex", id);
        List<Project> projects = Project.list("scenarioId = ?1 order by sortIndex", id);
        List<Task> tasks = Task.list("scenarioId = ?1 order by sortIndex", id);
        List<TaskDemand> demands = em.createQuery(
                "select d from TaskDemand d where d.taskId in (select t.id from Task t where t.scenarioId = :s)",
                TaskDemand.class).setParameter("s", id).getResultList();
        List<TaskDependency> deps = em.createQuery(
                "select d from TaskDependency d where d.taskId in (select t.id from Task t where t.scenarioId = :s)",
                TaskDependency.class).setParameter("s", id).getResultList();

        Map<UUID, Integer> groupOrder = new HashMap<>();
        for (int i = 0; i < groups.size(); i++) {
            groupOrder.put(groups.get(i).id, i);
        }
        Map<UUID, List<DemandDto>> demandsByTask = new HashMap<>();
        demands.stream()
                .sorted((a, b) -> Integer.compare(groupOrder.get(a.groupId), groupOrder.get(b.groupId)))
                .forEach(d -> demandsByTask.computeIfAbsent(d.taskId, k -> new ArrayList<>())
                        .add(new DemandDto(d.groupId, d.effortMd, d.peopleFte)));
        Map<UUID, List<UUID>> depsByTask = new HashMap<>();
        deps.forEach(d -> depsByTask.computeIfAbsent(d.taskId, k -> new ArrayList<>()).add(d.dependsOnId));

        return new ScenarioDoc(s.id, s.name, s.startDate, s.parallelPct, s.parentId, s.version, s.updatedAt,
                groups.stream().map(g -> new GroupDto(g.id, g.key, g.name, g.capacityFte, readChanges(g.sizeChanges)))
                        .toList(),
                projects.stream().map(p -> new ProjectDto(p.id, p.key, p.name, p.priority, p.deadline,
                        p.earliestStart, p.color, p.excluded)).toList(),
                tasks.stream().map(t -> new TaskDto(t.id, t.key, t.projectId, t.name,
                        demandsByTask.getOrDefault(t.id, List.of()),
                        depsByTask.getOrDefault(t.id, List.of()), t.deadline, t.parallelPct, t.excluded,
                        t.earliestStart, t.done)).toList(),
                readHolidays(s.holidays), s.slot == null ? null : s.slot.intValue());
    }

    private List<HolidayDto> readHolidays(String text) {
        try {
            return text == null ? List.of() : List.of(json.readValue(text, HolidayDto[].class));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private List<SizeChangeDto> readChanges(String text) {
        try {
            return text == null ? List.of() : List.of(json.readValue(text, SizeChangeDto[].class));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private String writeHolidays(List<HolidayDto> holidays) {
        return writeJson(list(holidays));
    }

    private String writeJson(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    @Transactional
    public ScenarioDoc create(CreateScenario req) {
        String name = req == null || req.name() == null || req.name().isBlank() ? "New plan" : req.name();
        LocalDate start = req == null || req.startDate() == null ? LocalDate.now() : req.startDate();
        ScenarioDoc doc = new ScenarioDoc(null, name, start, null, null, 0, null, List.of(), List.of(), List.of(),
                List.of(), null);
        return get(insert(doc, null));
    }

    @Transactional
    public ScenarioDoc createSample() {
        return get(insert(SampleData.doc(LocalDate.now()), null));
    }

    @Transactional
    public ScenarioDoc save(UUID id, ScenarioDoc incoming) {
        Scenario s = Scenario.findById(id, LockModeType.PESSIMISTIC_WRITE);
        if (s == null) {
            throw new NotFoundException("Plan not found");
        }
        if (incoming.version() != s.version) {
            throw new Conflict("Someone else saved this in the meantime. Reload to see their changes.");
        }
        ScenarioDoc doc = withIds(incoming);
        if (s.whatIfOf != null) {
            doc = inLine(get(s.whatIfOf), doc, true);
        }
        List<String> errors = ScenarioValidator.validate(doc);
        if (!errors.isEmpty()) {
            throw new ValidationFailed(errors);
        }
        s.name = doc.name();
        s.startDate = doc.startDate();
        s.parallelPct = doc.parallelPct();
        s.holidays = writeHolidays(doc.holidays());
        s.version++;
        s.updatedAt = Instant.now();
        deleteChildren(id);
        insertChildren(id, doc);
        em.flush();
        return get(id);
    }

    @Transactional
    public ScenarioDoc cloneScenario(UUID id, String name) {
        ScenarioDoc src = get(id);
        return get(insert(copyOf(src, name == null || name.isBlank() ? src.name() + " (copy)" : name, id), id));
    }

    /** The most scenarios ("alternatives") a plan can have. */
    public static final int MAX_ALTERNATIVES = 5;

    /** The plan's alternatives by number, each in line with the plan's current projects and tasks. */
    @Transactional
    public List<ScenarioDoc> alternatives(UUID id) {
        plan(id);
        List<Scenario> alts = Scenario.list("whatIfOf = ?1 order by slot", id);
        return alts.stream().map(a -> synced(a.id)).toList();
    }

    /**
     * The scenario. An alternative is first brought in line with its original: only its teams, their work on each task,
     * its project priorities and dates, its task deadlines and what it leaves out are its own; the work itself is the
     * original's.
     */
    @Transactional
    public ScenarioDoc synced(UUID id) {
        Scenario s = Scenario.findById(id, LockModeType.PESSIMISTIC_WRITE);
        if (s == null) {
            throw new NotFoundException("Plan not found");
        }
        ScenarioDoc doc = get(id);
        if (s.whatIfOf == null) {
            return doc;
        }
        ScenarioDoc original = get(s.whatIfOf);
        ScenarioDoc merged = inLine(original, doc, true);
        if (!ScenarioValidator.validate(merged).isEmpty()) {
            merged = inLine(original, doc, false);
        }
        if (sameContent(doc, merged)) {
            return doc;
        }
        s.startDate = merged.startDate();
        s.parallelPct = merged.parallelPct();
        s.holidays = writeHolidays(merged.holidays());
        s.version++;
        s.updatedAt = Instant.now();
        // The rows read above are still attached; detach them so the new rows can reuse their ids.
        em.flush();
        em.clear();
        deleteChildren(id);
        insertChildren(id, merged);
        em.flush();
        return get(id);
    }

    /**
     * A new alternative with the lowest free number: a copy of the plan with the same keys, so plans can be matched
     * task by task, or a duplicate of the alternative {@code fromId} with its latest plan when that is up to date.
     */
    @Transactional
    public ScenarioDoc createAlternative(UUID id, UUID fromId) {
        Scenario.findById(plan(id).id, LockModeType.PESSIMISTIC_WRITE);
        List<Scenario> alts = Scenario.list("whatIfOf", id);
        int slot = 1;
        while (slot <= MAX_ALTERNATIVES && hasSlot(alts, slot)) {
            slot++;
        }
        if (slot > MAX_ALTERNATIVES) {
            throw new Conflict("A plan has " + MAX_ALTERNATIVES + " scenarios at most.");
        }
        Map<UUID, UUID> remap = new HashMap<>();
        UUID copyId;
        if (fromId == null) {
            copyId = insert(copyOf(get(id), "Scenario " + slot, null, remap), null);
        } else {
            Scenario from = alternativeOf(id, fromId);
            ScenarioDoc src = synced(from.id);
            copyId = insert(copyOf(src, src.name() + " copy", null, remap), null);
        }
        Scenario copy = Scenario.findById(copyId);
        copy.whatIfOf = id;
        copy.slot = (short) slot;
        if (fromId != null) {
            remap.put(fromId, copyId);
            copyLatestRun(fromId, copy, remap);
        }
        em.flush();
        return get(copyId);
    }

    private static boolean hasSlot(List<Scenario> alts, int slot) {
        return alts.stream().anyMatch(a -> a.slot != null && a.slot == slot);
    }

    /** The alternative with only the plan's values again: its teams, their work and its own dates go. */
    @Transactional
    public ScenarioDoc resetAlternative(UUID id, UUID altId) {
        Scenario alt = alternativeOf(id, altId);
        Scenario.findById(alt.id, LockModeType.PESSIMISTIC_WRITE);
        ScenarioDoc reset = inLine(get(id), get(alt.id), false);
        alt.startDate = reset.startDate();
        alt.parallelPct = reset.parallelPct();
        alt.holidays = writeHolidays(reset.holidays());
        alt.version++;
        alt.updatedAt = Instant.now();
        em.flush();
        em.clear();
        deleteChildren(altId);
        insertChildren(altId, reset);
        em.flush();
        return get(altId);
    }

    /**
     * A new plan with the alternative's inputs, so it becomes the base of the next round; what it leaves out isn't in
     * it, and the tasks that are done stay done. Its latest plan comes along when it is still up to date, so the new plan opens planned. The plan and its
     * alternatives stay.
     */
    @Transactional
    public ScenarioDoc copyAlternative(UUID id, UUID altId, String name) {
        ScenarioDoc original = get(id);
        Scenario alt = alternativeOf(id, altId);
        ScenarioDoc b = synced(alt.id);
        Map<UUID, UUID> remap = new HashMap<>();
        String newName = name == null || name.isBlank() ? original.name() + " (" + b.name() + ")" : name;
        UUID copyId = insert(copyOf(without(b, false), newName, id, remap), id);
        remap.put(alt.id, copyId);
        copyLatestRun(alt.id, Scenario.findById(copyId), remap);
        em.flush();
        return get(copyId);
    }

    /** {@code from}'s latest finished run as a run of {@code to}, ids remapped, when {@code from} hasn't changed since. */
    private void copyLatestRun(UUID from, Scenario to, Map<UUID, UUID> remap) {
        Scenario fromNow = Scenario.findById(from);
        SolveRun done = SolveRun.find("scenarioId = ?1 and status = ?2 order by startedAt desc", from, SolveRun.DONE)
                .firstResult();
        if (done == null || fromNow.updatedAt.isAfter(done.startedAt)) {
            return;
        }
        SolveRun run = new SolveRun();
        run.id = UUID.randomUUID();
        run.scenarioId = to.id;
        run.status = SolveRun.DONE;
        run.inputSnapshot = withIdsOf(done.inputSnapshot, remap);
        run.taskOrder = done.taskOrder; // task and team keys, the same in the copy
        run.score = done.score;
        run.result = withIdsOf(done.result, remap);
        run.startedAt = to.updatedAt;
        run.finishedAt = done.finishedAt == null ? to.updatedAt
                : to.updatedAt.plus(Duration.between(done.startedAt, done.finishedAt));
        run.persist();
    }

    /** A plan, not an alternative. */
    private static Scenario plan(UUID id) {
        Scenario s = Scenario.findById(id);
        if (s == null || s.whatIfOf != null) {
            throw new NotFoundException("Plan not found");
        }
        return s;
    }

    /** One of the plan's alternatives. */
    private static Scenario alternativeOf(UUID id, UUID altId) {
        Scenario alt = Scenario.findById(altId);
        if (alt == null || !id.equals(alt.whatIfOf)) {
            throw new NotFoundException("Scenario not found");
        }
        return alt;
    }

    private static final Pattern UUID_TEXT = Pattern.compile(
            "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    /** {@code text} with every id in {@code remap} replaced by its new one; keys and other ids stay. */
    private static String withIdsOf(String text, Map<UUID, UUID> remap) {
        if (text == null) {
            return null;
        }
        return UUID_TEXT.matcher(text).replaceAll(m -> {
            UUID to = remap.get(UUID.fromString(m.group()));
            return to == null ? m.group() : to.toString();
        });
    }

    /**
     * {@code alt} brought in line with {@code original}: which projects and tasks exist, their names, order, colours,
     * dependencies and parallel shares, and the plan's start date, default parallel share and holidays come from the original,
     * with {@code alt}'s ids where the key matches. When {@code keepOwn}, {@code alt} keeps its own teams, each task's
     * demands on them (person-days, max people), each project's priority, deadline and "not before" date, each task's
     * deadline and "not before" date, and which projects and tasks it leaves out; a project or task new in the original
     * brings the original's values (and its demands on teams the alternative still has). Otherwise everything is the
     * original's. Which tasks are done is always the original's.
     */
    static ScenarioDoc inLine(ScenarioDoc original, ScenarioDoc alt, boolean keepOwn) {
        Map<UUID, UUID> idOfKey = new HashMap<>();
        list(alt.groups()).forEach(g -> idOfKey.put(g.key(), g.id()));
        Map<UUID, ProjectDto> altProject = new HashMap<>();
        for (ProjectDto p : list(alt.projects())) {
            idOfKey.put(p.key(), p.id());
            altProject.put(p.key(), p);
        }
        Map<UUID, TaskDto> altTask = new HashMap<>();
        for (TaskDto t : list(alt.tasks())) {
            idOfKey.put(t.key(), t.id());
            altTask.put(t.key(), t);
        }
        UnaryOperator<UUID> idOf = key -> idOfKey.computeIfAbsent(key, k -> UUID.randomUUID());

        List<GroupDto> groups = keepOwn ? list(alt.groups()) : original.groups().stream()
                .map(g -> new GroupDto(idOf.apply(g.key()), g.key(), g.name(), g.capacity(), list(g.changes())))
                .toList();
        Map<UUID, UUID> groupIdOfKey = new HashMap<>();
        groups.forEach(g -> groupIdOfKey.put(g.key(), g.id()));
        Map<UUID, UUID> originalGroupKey = new HashMap<>();
        original.groups().forEach(g -> originalGroupKey.put(g.id(), g.key()));
        Map<UUID, UUID> remap = new HashMap<>();
        original.projects().forEach(p -> remap.put(p.id(), idOf.apply(p.key())));
        original.tasks().forEach(t -> remap.put(t.id(), idOf.apply(t.key())));

        List<ProjectDto> projects = original.projects().stream().map(p -> {
            ProjectDto own = keepOwn ? altProject.getOrDefault(p.key(), p) : p;
            return new ProjectDto(remap.get(p.id()), p.key(), p.name(), own.priority(), own.deadline(),
                    own.earliestStart(), p.color(), keepOwn && own.excluded());
        }).toList();
        List<TaskDto> tasks = original.tasks().stream().map(t -> {
            TaskDto own = keepOwn ? altTask.get(t.key()) : null;
            List<DemandDto> demands = own != null
                    ? list(own.demands()).stream().filter(d -> groupIdOfKey.containsValue(d.groupId())).toList()
                    : t.demands().stream()
                            .filter(d -> groupIdOfKey.containsKey(originalGroupKey.get(d.groupId())))
                            .map(d -> new DemandDto(groupIdOfKey.get(originalGroupKey.get(d.groupId())), d.effort(),
                                    d.people()))
                            .toList();
            return new TaskDto(remap.get(t.id()), t.key(), remap.get(t.projectId()), t.name(), demands,
                    t.dependsOn().stream().map(remap::get).toList(), own != null ? own.deadline() : t.deadline(),
                    t.parallelPct(), own != null && own.excluded(),
                    own != null ? own.earliestStart() : t.earliestStart(), t.done());
        }).toList();
        return new ScenarioDoc(alt.id(), alt.name(), original.startDate(), original.parallelPct(), alt.parentId(),
                alt.version(), alt.updatedAt(), groups, projects, tasks, list(original.holidays()), alt.slot());
    }

    /** Same inputs; the order of a task's dependencies doesn't matter. */
    private static boolean sameContent(ScenarioDoc a, ScenarioDoc b) {
        return Objects.equals(a.startDate(), b.startDate()) && Objects.equals(a.parallelPct(), b.parallelPct())
                && list(a.holidays()).equals(list(b.holidays()))
                && a.groups().equals(b.groups()) && a.projects().equals(b.projects())
                && sortedDeps(a.tasks()).equals(sortedDeps(b.tasks()));
    }

    private static List<TaskDto> sortedDeps(List<TaskDto> tasks) {
        return tasks.stream().map(t -> new TaskDto(t.id(), t.key(), t.projectId(), t.name(), t.demands(),
                t.dependsOn().stream().sorted().toList(), t.deadline(), t.parallelPct(), t.excluded(),
                t.earliestStart(), t.done())).toList();
    }

    /** {@code src} with new ids and the same keys. */
    private static ScenarioDoc copyOf(ScenarioDoc src, String name, UUID parentId) {
        return copyOf(src, name, parentId, new HashMap<>());
    }

    /** {@code src} with new ids and the same keys; {@code remap} receives each old id's new one. */
    private static ScenarioDoc copyOf(ScenarioDoc src, String name, UUID parentId, Map<UUID, UUID> remap) {
        src.groups().forEach(g -> remap.put(g.id(), UUID.randomUUID()));
        src.projects().forEach(p -> remap.put(p.id(), UUID.randomUUID()));
        src.tasks().forEach(t -> remap.put(t.id(), UUID.randomUUID()));
        return new ScenarioDoc(null, name, src.startDate(), src.parallelPct(), parentId, 0, null,
                src.groups().stream().map(g -> new GroupDto(remap.get(g.id()), g.key(), g.name(), g.capacity(),
                        list(g.changes()))).toList(),
                src.projects().stream().map(p -> new ProjectDto(remap.get(p.id()), p.key(), p.name(), p.priority(),
                        p.deadline(), p.earliestStart(), p.color(), p.excluded())).toList(),
                src.tasks().stream().map(t -> new TaskDto(remap.get(t.id()), t.key(), remap.get(t.projectId()),
                        t.name(),
                        t.demands().stream().map(d -> new DemandDto(remap.get(d.groupId()), d.effort(),
                                d.people())).toList(),
                        t.dependsOn().stream().map(remap::get).toList(), t.deadline(), t.parallelPct(),
                        t.excluded(), t.earliestStart(), t.done())).toList(),
                list(src.holidays()), null);
    }

    /**
     * What gets planned: {@code doc} without the tasks that are done and without what it leaves out. Waiting for a task
     * that is done is no wait at all.
     */
    static ScenarioDoc inPlan(ScenarioDoc doc) {
        return without(doc, true);
    }

    /**
     * {@code doc} without the projects and tasks it leaves out, the tasks of those projects, and every task that waits
     * for a task left out, all the way down; with {@code dropDone}, without the tasks that are done too. A task that is
     * done stays done, whatever it waited for. A project whose tasks have all gone goes too.
     */
    private static ScenarioDoc without(ScenarioDoc doc, boolean dropDone) {
        Set<UUID> done = new HashSet<>();
        list(doc.tasks()).stream().filter(TaskDto::done).forEach(t -> done.add(t.id()));
        Set<UUID> outProjects = new HashSet<>();
        list(doc.projects()).stream().filter(ProjectDto::excluded).forEach(p -> outProjects.add(p.id()));
        Set<UUID> out = new HashSet<>();
        list(doc.tasks()).stream()
                .filter(t -> !t.done() && (t.excluded() || outProjects.contains(t.projectId())))
                .forEach(t -> out.add(t.id()));
        for (boolean more = !out.isEmpty(); more; ) {
            more = false;
            for (TaskDto t : list(doc.tasks())) {
                if (!t.done() && !out.contains(t.id()) && list(t.dependsOn()).stream().anyMatch(out::contains)) {
                    out.add(t.id());
                    more = true;
                }
            }
        }
        if (dropDone) {
            out.addAll(done);
        }
        if (out.isEmpty() && outProjects.isEmpty()) {
            return doc;
        }
        Set<UUID> hadTasks = new HashSet<>();
        Set<UUID> keepsTasks = new HashSet<>();
        for (TaskDto t : list(doc.tasks())) {
            hadTasks.add(t.projectId());
            if (!out.contains(t.id())) {
                keepsTasks.add(t.projectId());
            }
        }
        List<ProjectDto> projects = list(doc.projects()).stream()
                .filter(p -> !outProjects.contains(p.id()) && (keepsTasks.contains(p.id()) || !hadTasks.contains(p.id())))
                .toList();
        // Only a task that is done, or one waiting for a task that is done, can wait for one that has gone.
        List<TaskDto> tasks = list(doc.tasks()).stream().filter(t -> !out.contains(t.id()))
                .map(t -> list(t.dependsOn()).stream().noneMatch(out::contains) ? t
                        : new TaskDto(t.id(), t.key(), t.projectId(), t.name(), t.demands(),
                                t.dependsOn().stream().filter(id -> !out.contains(id)).toList(), t.deadline(),
                                t.parallelPct(), t.excluded(), t.earliestStart(), t.done()))
                .toList();
        return new ScenarioDoc(doc.id(), doc.name(), doc.startDate(), doc.parallelPct(), doc.parentId(), doc.version(),
                doc.updatedAt(), doc.groups(), projects, tasks, doc.holidays(), doc.slot());
    }

    @Transactional
    public void delete(UUID id) {
        if (!Scenario.deleteById(id)) {
            throw new NotFoundException("Plan not found");
        }
    }

    private UUID insert(ScenarioDoc incoming, UUID parentId) {
        ScenarioDoc doc = withIds(incoming);
        List<String> errors = ScenarioValidator.validate(doc);
        if (!errors.isEmpty()) {
            throw new ValidationFailed(errors);
        }
        Scenario s = new Scenario();
        s.id = UUID.randomUUID();
        s.name = doc.name();
        s.startDate = doc.startDate();
        s.parallelPct = doc.parallelPct();
        s.holidays = writeHolidays(doc.holidays());
        s.parentId = parentId;
        s.createdAt = Instant.now();
        s.updatedAt = s.createdAt;
        s.persist();
        insertChildren(s.id, doc);
        em.flush();
        return s.id;
    }

    private void deleteChildren(UUID scenarioId) {
        // DB cascades remove demands and dependencies with their tasks.
        Task.delete("scenarioId", scenarioId);
        Project.delete("scenarioId", scenarioId);
        ResourceGroup.delete("scenarioId", scenarioId);
    }

    private void insertChildren(UUID scenarioId, ScenarioDoc doc) {
        int i = 0;
        for (GroupDto g : doc.groups()) {
            ResourceGroup e = new ResourceGroup();
            e.id = g.id();
            e.scenarioId = scenarioId;
            e.key = g.key();
            e.name = g.name().trim();
            e.capacityFte = g.capacity();
            e.sizeChanges = writeJson(list(g.changes()));
            e.sortIndex = i++;
            e.persist();
        }
        i = 0;
        for (ProjectDto p : doc.projects()) {
            Project e = new Project();
            e.id = p.id();
            e.scenarioId = scenarioId;
            e.key = p.key();
            e.name = p.name().trim();
            e.priority = (short) p.priority();
            e.deadline = p.deadline();
            e.earliestStart = p.earliestStart();
            e.color = p.color();
            e.excluded = p.excluded();
            e.sortIndex = i++;
            e.persist();
        }
        i = 0;
        for (TaskDto t : doc.tasks()) {
            Task e = new Task();
            e.id = t.id();
            e.scenarioId = scenarioId;
            e.projectId = t.projectId();
            e.key = t.key();
            e.name = t.name().trim();
            e.deadline = t.deadline();
            e.parallelPct = t.parallelPct();
            e.excluded = t.excluded();
            e.earliestStart = t.earliestStart();
            e.done = t.done();
            e.sortIndex = i++;
            e.persist();
        }
        em.flush();
        for (TaskDto t : doc.tasks()) {
            for (DemandDto d : t.demands()) {
                TaskDemand e = new TaskDemand();
                e.taskId = t.id();
                e.groupId = d.groupId();
                e.effortMd = d.effort();
                e.peopleFte = d.people();
                e.persist();
            }
            for (UUID dep : t.dependsOn()) {
                TaskDependency e = new TaskDependency();
                e.taskId = t.id();
                e.dependsOnId = dep;
                e.persist();
            }
        }
    }

    /** Fills missing ids and keys, and replaces null lists, so new rows can be added without client-side ids. */
    static ScenarioDoc withIds(ScenarioDoc d) {
        List<GroupDto> groups = new ArrayList<>();
        for (GroupDto g : list(d.groups())) {
            UUID id = g.id() != null ? g.id() : UUID.randomUUID();
            // By date, so the same changes entered in another order are the same content.
            List<SizeChangeDto> changes = list(g.changes()).stream()
                    .sorted(Comparator.comparing(SizeChangeDto::from, Comparator.nullsLast(Comparator.naturalOrder())))
                    .toList();
            groups.add(new GroupDto(id, g.key() != null ? g.key() : id, g.name(), g.capacity(), changes));
        }
        List<ProjectDto> projects = new ArrayList<>();
        for (ProjectDto p : list(d.projects())) {
            UUID id = p.id() != null ? p.id() : UUID.randomUUID();
            projects.add(new ProjectDto(id, p.key() != null ? p.key() : id, p.name(), p.priority(), p.deadline(),
                    p.earliestStart(), p.color(), p.excluded()));
        }
        List<TaskDto> tasks = new ArrayList<>();
        for (TaskDto t : list(d.tasks())) {
            UUID id = t.id() != null ? t.id() : UUID.randomUUID();
            tasks.add(new TaskDto(id, t.key() != null ? t.key() : id, t.projectId(), t.name(), list(t.demands()),
                    list(t.dependsOn()).stream().distinct().toList(), t.deadline(), t.parallelPct(), t.excluded(),
                    t.earliestStart(), t.done()));
        }
        int parallel = d.parallelPct() != null ? d.parallelPct() : DEFAULT_PARALLEL_PCT;
        return new ScenarioDoc(d.id(), d.name(), d.startDate(), parallel, d.parentId(), d.version(), d.updatedAt(),
                groups, projects, tasks, list(d.holidays()), d.slot());
    }

    private Map<UUID, Long> counts(String jpql) {
        Map<UUID, Long> map = new LinkedHashMap<>();
        for (Object[] row : em.createQuery(jpql, Object[].class).getResultList()) {
            map.put((UUID) row[0], (Long) row[1]);
        }
        return map;
    }

    private static <T> List<T> list(List<T> l) {
        return l == null ? List.of() : l;
    }
}
