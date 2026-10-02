package ing.master.teamplanner.service;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.NotFoundException;

import ing.master.teamplanner.api.ApiExceptions.Conflict;
import ing.master.teamplanner.api.ApiExceptions.ValidationFailed;
import ing.master.teamplanner.api.Dtos.CreateScenario;
import ing.master.teamplanner.api.Dtos.DemandDto;
import ing.master.teamplanner.api.Dtos.GroupDto;
import ing.master.teamplanner.api.Dtos.ProjectDto;
import ing.master.teamplanner.api.Dtos.ScenarioDoc;
import ing.master.teamplanner.api.Dtos.ScenarioSummary;
import ing.master.teamplanner.api.Dtos.TaskDto;
import ing.master.teamplanner.domain.Project;
import ing.master.teamplanner.domain.ResourceGroup;
import ing.master.teamplanner.domain.Scenario;
import ing.master.teamplanner.domain.Task;
import ing.master.teamplanner.domain.TaskDemand;
import ing.master.teamplanner.domain.TaskDependency;

@ApplicationScoped
public class ScenarioService {

    /** Parallel share of tasks when a scenario doesn't set one, in percent. */
    public static final int DEFAULT_PARALLEL_PCT = 80;

    @Inject
    EntityManager em;

    @Transactional
    public List<ScenarioSummary> list() {
        Map<UUID, Long> projectCounts = counts("select p.scenarioId, count(p) from Project p group by p.scenarioId");
        Map<UUID, Long> taskCounts = counts("select t.scenarioId, count(t) from Task t group by t.scenarioId");
        List<Scenario> scenarios = Scenario.list("whatIfOf is null order by updatedAt desc");
        return scenarios.stream().map(s -> new ScenarioSummary(s.id, s.name, s.startDate, s.parentId, s.updatedAt,
                projectCounts.getOrDefault(s.id, 0L).intValue(), taskCounts.getOrDefault(s.id, 0L).intValue()))
                .toList();
    }

    @Transactional
    public ScenarioDoc get(UUID id) {
        Scenario s = Scenario.findById(id);
        if (s == null) {
            throw new NotFoundException("Scenario not found");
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
                groups.stream().map(g -> new GroupDto(g.id, g.key, g.name, g.capacityFte)).toList(),
                projects.stream().map(p -> new ProjectDto(p.id, p.key, p.name, p.priority, p.deadline,
                        p.earliestStart, p.color)).toList(),
                tasks.stream().map(t -> new TaskDto(t.id, t.key, t.projectId, t.name,
                        demandsByTask.getOrDefault(t.id, List.of()),
                        depsByTask.getOrDefault(t.id, List.of()), t.deadline, t.parallelPct)).toList());
    }

    @Transactional
    public ScenarioDoc create(CreateScenario req) {
        String name = req == null || req.name() == null || req.name().isBlank() ? "New scenario" : req.name();
        LocalDate start = req == null || req.startDate() == null ? LocalDate.now() : req.startDate();
        ScenarioDoc doc = new ScenarioDoc(null, name, start, null, null, 0, null, List.of(), List.of(), List.of());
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
            throw new NotFoundException("Scenario not found");
        }
        if (incoming.version() != s.version) {
            throw new Conflict("Someone else saved this scenario in the meantime. Reload to see their changes.");
        }
        ScenarioDoc doc = withIds(incoming);
        List<String> errors = ScenarioValidator.validate(doc);
        if (!errors.isEmpty()) {
            throw new ValidationFailed(errors);
        }
        s.name = doc.name();
        s.startDate = doc.startDate();
        s.parallelPct = doc.parallelPct();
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

    @Transactional
    public ScenarioDoc whatIf(UUID id) {
        Scenario s = Scenario.find("whatIfOf", id).firstResult();
        if (s == null) {
            throw new NotFoundException("No what-if yet");
        }
        return get(s.id);
    }

    /** A copy with the same keys, so plans can be matched task by task. Replaces the existing what-if. */
    @Transactional
    public ScenarioDoc createWhatIf(UUID id) {
        ScenarioDoc src = get(id);
        Scenario.delete("whatIfOf", id);
        em.flush();
        UUID copyId = insert(copyOf(src, "What if", null), null);
        Scenario.<Scenario>findById(copyId).whatIfOf = id;
        return get(copyId);
    }

    /** {@code src} with new ids and the same keys. */
    private static ScenarioDoc copyOf(ScenarioDoc src, String name, UUID parentId) {
        Map<UUID, UUID> remap = new HashMap<>();
        src.groups().forEach(g -> remap.put(g.id(), UUID.randomUUID()));
        src.projects().forEach(p -> remap.put(p.id(), UUID.randomUUID()));
        src.tasks().forEach(t -> remap.put(t.id(), UUID.randomUUID()));
        return new ScenarioDoc(null, name, src.startDate(), src.parallelPct(), parentId, 0, null,
                src.groups().stream().map(g -> new GroupDto(remap.get(g.id()), g.key(), g.name(), g.capacity()))
                        .toList(),
                src.projects().stream().map(p -> new ProjectDto(remap.get(p.id()), p.key(), p.name(), p.priority(),
                        p.deadline(), p.earliestStart(), p.color())).toList(),
                src.tasks().stream().map(t -> new TaskDto(remap.get(t.id()), t.key(), remap.get(t.projectId()),
                        t.name(),
                        t.demands().stream().map(d -> new DemandDto(remap.get(d.groupId()), d.effort(),
                                d.people())).toList(),
                        t.dependsOn().stream().map(remap::get).toList(), t.deadline(), t.parallelPct())).toList());
    }

    @Transactional
    public void delete(UUID id) {
        if (!Scenario.deleteById(id)) {
            throw new NotFoundException("Scenario not found");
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
            groups.add(new GroupDto(id, g.key() != null ? g.key() : id, g.name(), g.capacity()));
        }
        List<ProjectDto> projects = new ArrayList<>();
        for (ProjectDto p : list(d.projects())) {
            UUID id = p.id() != null ? p.id() : UUID.randomUUID();
            projects.add(new ProjectDto(id, p.key() != null ? p.key() : id, p.name(), p.priority(), p.deadline(),
                    p.earliestStart(), p.color()));
        }
        List<TaskDto> tasks = new ArrayList<>();
        for (TaskDto t : list(d.tasks())) {
            UUID id = t.id() != null ? t.id() : UUID.randomUUID();
            tasks.add(new TaskDto(id, t.key() != null ? t.key() : id, t.projectId(), t.name(), list(t.demands()),
                    list(t.dependsOn()).stream().distinct().toList(), t.deadline(), t.parallelPct()));
        }
        int parallel = d.parallelPct() != null ? d.parallelPct() : DEFAULT_PARALLEL_PCT;
        return new ScenarioDoc(d.id(), d.name(), d.startDate(), parallel, d.parentId(), d.version(), d.updatedAt(),
                groups, projects, tasks);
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
