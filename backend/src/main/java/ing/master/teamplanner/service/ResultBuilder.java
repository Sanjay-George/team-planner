package ing.master.teamplanner.service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

import ing.master.teamplanner.api.Dtos.AllocSegment;
import ing.master.teamplanner.api.Dtos.GroupDto;
import ing.master.teamplanner.api.Dtos.GroupLoad;
import ing.master.teamplanner.api.Dtos.LoadSegment;
import ing.master.teamplanner.api.Dtos.PlanResult;
import ing.master.teamplanner.api.Dtos.ProjectDto;
import ing.master.teamplanner.api.Dtos.ProjectResult;
import ing.master.teamplanner.api.Dtos.SizeStep;
import ing.master.teamplanner.api.Dtos.TaskDto;
import ing.master.teamplanner.api.Dtos.TaskResult;
import ing.master.teamplanner.solver.PlanScoreCalculator;
import ing.master.teamplanner.solver.ScheduleSimulator;
import ing.master.teamplanner.solver.ScheduleSimulator.Segment;
import ing.master.teamplanner.solver.SimModel;
import ing.master.teamplanner.solver.WorkCalendar;

/** Re-simulates an order with segment recording and maps indices back to ids and dates. */
public final class ResultBuilder {

    private ResultBuilder() {
    }

    public static PlanResult build(ProblemBuilder.Built built, int[] order) {
        SimModel m = built.model();
        WorkCalendar cal = built.calendar();
        ScheduleSimulator.Result r = ScheduleSimulator.simulate(m, order, true);
        var score = PlanScoreCalculator.score(m, r);

        List<TaskDto> tasks = built.doc().tasks();
        List<GroupDto> groups = built.doc().groups();
        List<ProjectDto> projects = built.doc().projects();

        List<List<AllocSegment>> allocs = new ArrayList<>();
        for (int t = 0; t < m.taskCount(); t++) {
            allocs.add(new ArrayList<>());
        }
        List<TreeMap<Integer, Long>> loadDeltas = new ArrayList<>();
        for (int k = 0; k < m.groupCount(); k++) {
            loadDeltas.add(new TreeMap<>());
        }
        for (Segment s : r.segments()) {
            allocs.get(s.task()).add(new AllocSegment(groups.get(s.group()).id(), cal.dateOf(s.fromDay()),
                    cal.dateOf(s.toDay()), s.fromDay(), s.toDay(), s.people()));
            loadDeltas.get(s.group()).merge(s.fromDay(), (long) s.people(), Long::sum);
            loadDeltas.get(s.group()).merge(s.toDay() + 1, (long) -s.people(), Long::sum);
        }

        int lastDay = -1;
        List<TaskResult> taskResults = new ArrayList<>();
        for (int t = 0; t < m.taskCount(); t++) {
            TaskDto task = tasks.get(t);
            boolean finished = r.finished()[t];
            Integer startDay = r.start()[t] >= 0 ? r.start()[t] : null;
            Integer endDay = finished ? Math.max(r.end()[t], r.start()[t]) : null;
            if (endDay != null) {
                lastDay = Math.max(lastDay, endDay);
            }
            Integer taskLate = null;
            if (task.deadline() != null && endDay != null) {
                taskLate = Math.max(0, endDay - m.taskDeadlineDay()[t]);
            }
            taskResults.add(new TaskResult(task.id(), task.key(), task.projectId(), task.name(), finished,
                    date(cal, startDay), date(cal, endDay), startDay, endDay, allocs.get(t), task.deadline(), taskLate));
        }

        List<ProjectResult> projectResults = new ArrayList<>();
        for (int p = 0; p < m.projectCount(); p++) {
            ProjectDto pr = projects.get(p);
            int finish = r.projectFinish()[p];
            boolean hasTasks = finish >= 0;
            boolean done = hasTasks && finish < m.horizon();
            Integer finishDay = done ? Math.max(finish, r.projectStart()[p]) : null;
            Integer lateDays = null;
            if (pr.deadline() != null && finishDay != null) {
                lateDays = Math.max(0, finishDay - m.projectDeadlineDay()[p]);
            }
            Integer startDay = r.projectStart()[p] >= 0 ? r.projectStart()[p] : null;
            projectResults.add(new ProjectResult(pr.id(), pr.key(), pr.name(), pr.priority(), date(cal, startDay),
                    date(cal, finishDay), finishDay, pr.deadline(), lateDays));
        }

        List<GroupLoad> groupLoads = new ArrayList<>();
        for (int k = 0; k < m.groupCount(); k++) {
            List<LoadSegment> load = new ArrayList<>();
            long level = 0;
            Integer from = null;
            for (var e : loadDeltas.get(k).entrySet()) {
                if (from != null && level != 0) {
                    load.add(new LoadSegment(cal.dateOf(from), cal.dateOf(e.getKey() - 1), from, e.getKey() - 1,
                            level));
                }
                level += e.getValue();
                from = e.getKey();
            }
            List<SizeStep> sizes = new ArrayList<>();
            for (int i = 0; i < m.sizeFromDay().length; i++) {
                int size = m.sizes()[i][k];
                if (sizes.isEmpty() || sizes.get(sizes.size() - 1).size() != size) {
                    int day = m.sizeFromDay()[i];
                    sizes.add(new SizeStep(cal.dateOf(day), day, size));
                }
            }
            GroupDto gr = groups.get(k);
            groupLoads.add(new GroupLoad(gr.id(), gr.key(), gr.name(), m.sizes()[0][k], load, sizes));
        }

        LocalDate endDate = lastDay >= 0 ? cal.dateOf(lastDay) : null;
        return new PlanResult(score.toString(), score.isFeasible(), cal.dateOf(0), endDate, r.unfinished(),
                taskResults, projectResults, groupLoads,
                built.doc().holidays() == null ? List.of() : built.doc().holidays());
    }

    private static LocalDate date(WorkCalendar cal, Integer day) {
        return day == null ? null : cal.dateOf(day);
    }
}
