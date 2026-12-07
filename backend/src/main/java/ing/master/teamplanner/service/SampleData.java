package ing.master.teamplanner.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.UnaryOperator;

import ing.master.teamplanner.api.Dtos.DemandDto;
import ing.master.teamplanner.api.Dtos.GroupDto;
import ing.master.teamplanner.api.Dtos.ProjectDto;
import ing.master.teamplanner.api.Dtos.ScenarioDoc;
import ing.master.teamplanner.api.Dtos.SizeChangeDto;
import ing.master.teamplanner.api.Dtos.TaskDto;

/**
 * A small but realistic plan: Dev is the bottleneck and grows by one person after two months, one P1 project has a
 * deadline, and there is a cross-project dependency. {@link #scenarios()} adds one scenario per question the planner
 * answers: where would one more person help (Dev or QA), and what moves if priorities change.
 */
final class SampleData {

    private SampleData() {
    }

    static ScenarioDoc doc(LocalDate start) {
        Builder b = new Builder();
        UUID dev = b.group("Dev", "2", List.of(new SizeChangeDto(start.plusMonths(2), new BigDecimal(3))));
        UUID po = b.group("PO", "3");
        UUID qa = b.group("QA", "1");

        UUID portal = b.project("Customer portal relaunch", 1, start.plusDays(150), null, "#2563eb");
        UUID billing = b.project("Billing integration", 2, null, null, "#16a34a");
        UUID reporting = b.project("Reporting dashboards", 2, null, start.plusMonths(1), "#d97706");
        UUID tooling = b.project("Internal tooling cleanup", 3, null, null, "#7c3aed");

        UUID discovery = b.task(portal, "Discovery & specs", start.plusDays(28), List.of(),
                d(po, "8", "1"), d(dev, "3", "1"));
        UUID design = b.task(portal, "UX & API design", List.of(discovery),
                d(dev, "10", "1"), d(po, "4", "1"));
        UUID frontend = b.task(portal, "Frontend build", null, 90, List.of(design),
                d(dev, "30", "2"), d(po, "3", "1"));
        UUID backend = b.task(portal, "Backend endpoints", List.of(design),
                d(dev, "20", "1"));
        UUID uat = b.task(portal, "QA & acceptance", List.of(frontend, backend),
                d(qa, "10", "1"), d(po, "4", "1"), d(dev, "4", "1"));
        b.task(portal, "Go-live", List.of(uat),
                d(dev, "2", "1"), d(po, "1", "1"));

        UUID req = b.task(billing, "Requirements", List.of(),
                d(po, "6", "1"));
        UUID provider = b.task(billing, "Payment provider integration", List.of(req),
                d(dev, "25", "1"));
        UUID invoices = b.task(billing, "Invoice templates", List.of(req),
                d(dev, "8", "1"), d(po, "2", "1"));
        b.task(billing, "Billing tests", List.of(provider, invoices),
                d(qa, "8", "1"), d(dev, "3", "1"));

        UUID dataModel = b.task(reporting, "Reporting data model", List.of(),
                d(dev, "12", "1"), d(po, "3", "1"));
        UUID dashboards = b.task(reporting, "Dashboards", List.of(dataModel, backend),
                d(dev, "15", "1"), d(po, "3", "1"));
        b.task(reporting, "Stakeholder review", List.of(dashboards),
                d(po, "3", "1"), d(qa, "4", "1"));

        b.task(tooling, "CI pipeline cleanup", List.of(),
                d(dev, "10", "1"));
        b.task(tooling, "Docs refresh", List.of(),
                d(dev, "4", "1"), d(po, "2", "1"));

        return new ScenarioDoc(null, "Sample roadmap", start, ScenarioService.DEFAULT_PARALLEL_PCT, null, 0, null,
                b.groups, b.projects, b.tasks, List.of(), null);
    }

    /** A scenario of the sample plan: its name, and what it changes in a fresh copy of the plan. */
    record Variant(String name, UnaryOperator<ScenarioDoc> change) {
        ScenarioDoc apply(ScenarioDoc alt) {
            ScenarioDoc changed = change.apply(alt);
            return new ScenarioDoc(changed.id(), name, changed.startDate(), changed.parallelPct(), changed.parentId(),
                    changed.version(), changed.updatedAt(), changed.groups(), changed.projects(), changed.tasks(),
                    changed.holidays(), changed.slot());
        }
    }

    static List<Variant> scenarios() {
        return List.of(
                new Variant("+1 Dev", doc -> withGroups(doc, g -> g.name().equals("Dev") ? plusOne(g) : g)),
                new Variant("+1 QA", doc -> withGroups(doc, g -> g.name().equals("QA") ? plusOne(g) : g)),
                new Variant("Billing first", doc -> withProjects(doc, p -> switch (p.name()) {
                    case "Billing integration" -> withPriority(p, 1);
                    case "Customer portal relaunch" -> withPriority(p, 2);
                    default -> p;
                })));
    }

    /** One more person in the team, now and after each of its size changes. */
    private static GroupDto plusOne(GroupDto g) {
        List<SizeChangeDto> changes = g.changes() == null ? List.of()
                : g.changes().stream().map(c -> new SizeChangeDto(c.from(), c.size().add(BigDecimal.ONE))).toList();
        return new GroupDto(g.id(), g.key(), g.name(), g.capacity().add(BigDecimal.ONE), changes);
    }

    private static ProjectDto withPriority(ProjectDto p, int priority) {
        return new ProjectDto(p.id(), p.key(), p.name(), priority, p.deadline(), p.earliestStart(), p.color(),
                p.excluded());
    }

    private static ScenarioDoc withGroups(ScenarioDoc d, UnaryOperator<GroupDto> change) {
        return new ScenarioDoc(d.id(), d.name(), d.startDate(), d.parallelPct(), d.parentId(), d.version(),
                d.updatedAt(), d.groups().stream().map(change).toList(), d.projects(), d.tasks(), d.holidays(),
                d.slot());
    }

    private static ScenarioDoc withProjects(ScenarioDoc d, UnaryOperator<ProjectDto> change) {
        return new ScenarioDoc(d.id(), d.name(), d.startDate(), d.parallelPct(), d.parentId(), d.version(),
                d.updatedAt(), d.groups(), d.projects().stream().map(change).toList(), d.tasks(), d.holidays(),
                d.slot());
    }

    private static DemandDto d(UUID group, String effort, String people) {
        return new DemandDto(group, new BigDecimal(effort), new BigDecimal(people));
    }

    private static final class Builder {
        final List<GroupDto> groups = new ArrayList<>();
        final List<ProjectDto> projects = new ArrayList<>();
        final List<TaskDto> tasks = new ArrayList<>();

        UUID group(String name, String capacity) {
            return group(name, capacity, List.of());
        }

        UUID group(String name, String capacity, List<SizeChangeDto> changes) {
            UUID id = UUID.randomUUID();
            groups.add(new GroupDto(id, id, name, new BigDecimal(capacity), changes));
            return id;
        }

        UUID project(String name, int priority, LocalDate deadline, LocalDate earliestStart, String color) {
            UUID id = UUID.randomUUID();
            projects.add(new ProjectDto(id, id, name, priority, deadline, earliestStart, color, false));
            return id;
        }

        UUID task(UUID project, String name, List<UUID> dependsOn, DemandDto... demands) {
            return task(project, name, null, dependsOn, demands);
        }

        UUID task(UUID project, String name, LocalDate deadline, List<UUID> dependsOn, DemandDto... demands) {
            return task(project, name, deadline, null, dependsOn, demands);
        }

        UUID task(UUID project, String name, LocalDate deadline, Integer parallelPct, List<UUID> dependsOn,
                  DemandDto... demands) {
            UUID id = UUID.randomUUID();
            tasks.add(new TaskDto(id, id, project, name, List.of(demands), dependsOn, deadline, parallelPct, false, null, false));
            return id;
        }
    }
}
