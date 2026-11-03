package ing.master.teamplanner.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import ing.master.teamplanner.api.Dtos.DemandDto;
import ing.master.teamplanner.api.Dtos.GroupDto;
import ing.master.teamplanner.api.Dtos.ProjectDto;
import ing.master.teamplanner.api.Dtos.ScenarioDoc;
import ing.master.teamplanner.api.Dtos.TaskDto;

/** A small but realistic scenario: Dev is the bottleneck, one P1 project with a deadline, a cross-project dependency. */
final class SampleData {

    private SampleData() {
    }

    static ScenarioDoc doc(LocalDate start) {
        Builder b = new Builder();
        UUID dev = b.group("Dev", "2");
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

        return new ScenarioDoc(null, "Sample: Q4 roadmap", start, ScenarioService.DEFAULT_PARALLEL_PCT, null, 0, null,
                b.groups, b.projects, b.tasks, List.of(), null);
    }

    private static DemandDto d(UUID group, String effort, String people) {
        return new DemandDto(group, new BigDecimal(effort), new BigDecimal(people));
    }

    private static final class Builder {
        final List<GroupDto> groups = new ArrayList<>();
        final List<ProjectDto> projects = new ArrayList<>();
        final List<TaskDto> tasks = new ArrayList<>();

        UUID group(String name, String capacity) {
            UUID id = UUID.randomUUID();
            groups.add(new GroupDto(id, id, name, new BigDecimal(capacity), List.of()));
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
