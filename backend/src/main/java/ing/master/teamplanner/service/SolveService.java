package ing.master.teamplanner.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.NotFoundException;
import org.jboss.logging.Logger;

import ai.timefold.solver.core.api.solver.SolverManager;
import ing.master.teamplanner.api.Dtos.GroupDto;
import ing.master.teamplanner.api.Dtos.MarginalBatch;
import ing.master.teamplanner.api.Dtos.Overrides;
import ing.master.teamplanner.api.Dtos.PlanResult;
import ing.master.teamplanner.api.Dtos.RunDetail;
import ing.master.teamplanner.api.Dtos.RunRef;
import ing.master.teamplanner.api.Dtos.RunSummary;
import ing.master.teamplanner.api.Dtos.ScenarioDoc;
import ing.master.teamplanner.api.Dtos.SolveRequest;
import ing.master.teamplanner.domain.Scenario;
import ing.master.teamplanner.domain.SolveRun;
import ing.master.teamplanner.solver.PlanSolution;

@ApplicationScoped
public class SolveService {

    private static final Logger LOG = Logger.getLogger(SolveService.class);

    @Inject
    SolverManager<PlanSolution> solverManager;

    @Inject
    ScenarioService scenarios;

    @Inject
    ObjectMapper json;

    private record Live(ProblemBuilder.Built built, AtomicReference<int[]> bestOrder) {
    }

    private final Map<UUID, Live> live = new ConcurrentHashMap<>();

    void onStart(@Observes StartupEvent event) {
        QuarkusTransaction.requiringNew().run(() -> SolveRun.update(
                "status = ?1, error = ?2, finishedAt = ?3 where status = ?4",
                SolveRun.FAILED, "Interrupted by a server restart", Instant.now(), SolveRun.SOLVING));
    }

    public UUID solve(UUID scenarioId, SolveRequest request, UUID batchId, String label) {
        ScenarioDoc doc = scenarios.get(scenarioId);
        Overrides overrides = request == null ? null : request.overrides();
        ScenarioDoc snapshot = applyOverrides(doc, overrides);
        List<UUID> warm = request != null && request.warmStartRunId() != null
                ? taskOrderOf(request.warmStartRunId())
                : null;
        ProblemBuilder.Built built = ProblemBuilder.build(snapshot, warm);

        UUID runId = UUID.randomUUID();
        QuarkusTransaction.requiringNew().run(() -> {
            SolveRun run = new SolveRun();
            run.id = runId;
            run.scenarioId = scenarioId;
            run.batchId = batchId;
            run.label = label;
            run.status = SolveRun.SOLVING;
            run.overrides = overrides == null ? null : write(overrides);
            run.inputSnapshot = write(snapshot);
            run.startedAt = Instant.now();
            run.persist();
        });

        if (snapshot.tasks().isEmpty()) {
            finish(runId, built, new int[0]);
            return runId;
        }
        live.put(runId, new Live(built, new AtomicReference<>(built.initialOrder())));
        solverManager.solveBuilder()
                .withProblemId(runId)
                .withProblem(built.solution())
                .withBestSolutionEventConsumer(e -> {
                    Live l = live.get(runId);
                    if (l != null) {
                        l.bestOrder().set(e.solution().orderIndices());
                    }
                })
                .withFinalBestSolutionEventConsumer(e -> finish(runId, built, e.solution().orderIndices()))
                .withExceptionHandler((id, ex) -> fail(runId, ex))
                .run();
        return runId;
    }

    /** Baseline plus one run per group with +1 FTE, all warm-started from the latest baseline run. */
    public MarginalBatch marginal(UUID scenarioId) {
        ScenarioDoc doc = scenarios.get(scenarioId);
        UUID warm = latestBaselineRun(scenarioId);
        UUID batchId = UUID.randomUUID();
        List<RunRef> refs = new ArrayList<>();
        String control = "Current team";
        refs.add(new RunRef(solve(scenarioId, new SolveRequest(null, warm), batchId, control), control));
        for (GroupDto g : doc.groups()) {
            String label = "+1 " + g.name();
            Overrides o = new Overrides(Map.of(g.id(), BigDecimal.ONE));
            refs.add(new RunRef(solve(scenarioId, new SolveRequest(o, warm), batchId, label), label));
        }
        return new MarginalBatch(batchId, warm, refs);
    }

    public void stop(UUID runId) {
        solverManager.terminateEarly(runId);
    }

    @Transactional
    public RunDetail detail(UUID runId) {
        SolveRun run = SolveRun.findById(runId);
        if (run == null) {
            throw new NotFoundException("Run not found");
        }
        PlanResult result = null;
        Live l = live.get(runId);
        if (l != null) {
            result = ResultBuilder.build(l.built(), l.bestOrder().get());
        } else if (run.result != null) {
            result = read(run.result, PlanResult.class);
        }
        return new RunDetail(summary(run, staleCutoff(run.scenarioId), result), result, run.error);
    }

    @Transactional
    public List<RunSummary> list(UUID scenarioId, UUID batchId) {
        List<SolveRun> runs = batchId == null
                ? SolveRun.find("scenarioId = ?1 order by startedAt desc", scenarioId).page(0, 50).list()
                : SolveRun.list("scenarioId = ?1 and batchId = ?2 order by startedAt", scenarioId, batchId);
        Instant cutoff = staleCutoff(scenarioId);
        return runs.stream().map(r -> summary(r, cutoff, null)).toList();
    }

    private RunSummary summary(SolveRun r, Instant scenarioUpdatedAt, PlanResult result) {
        LocalDate end = null;
        String score = r.score;
        if (result != null) {
            end = result.endDate();
            score = result.score();
        } else if (r.result != null) {
            JsonNode node = read(r.result, JsonNode.class).get("endDate");
            end = node == null || node.isNull() ? null : LocalDate.parse(node.asText());
        }
        boolean stale = scenarioUpdatedAt != null && scenarioUpdatedAt.isAfter(r.startedAt);
        return new RunSummary(r.id, r.scenarioId, r.batchId, r.label, r.status, score,
                r.overrides == null ? null : read(r.overrides, Overrides.class), r.startedAt, r.finishedAt, stale,
                end);
    }

    private void finish(UUID runId, ProblemBuilder.Built built, int[] order) {
        try {
            PlanResult result = ResultBuilder.build(built, order);
            List<UUID> keys = Arrays.stream(order).mapToObj(t -> built.doc().tasks().get(t).key()).toList();
            QuarkusTransaction.requiringNew().run(() -> {
                SolveRun run = SolveRun.findById(runId);
                run.status = SolveRun.DONE;
                run.score = result.score();
                run.result = write(result);
                run.taskOrder = write(keys);
                run.finishedAt = Instant.now();
            });
        } catch (RuntimeException e) {
            fail(runId, e);
        } finally {
            live.remove(runId);
        }
    }

    private void fail(UUID runId, Throwable ex) {
        LOG.errorf(ex, "Solve run %s failed", runId);
        live.remove(runId);
        QuarkusTransaction.requiringNew().run(() -> {
            SolveRun run = SolveRun.findById(runId);
            if (run != null) {
                run.status = SolveRun.FAILED;
                run.error = String.valueOf(ex.getMessage());
                run.finishedAt = Instant.now();
            }
        });
    }

    private UUID latestBaselineRun(UUID scenarioId) {
        return QuarkusTransaction.requiringNew().call(() -> SolveRun
                .<SolveRun>find("scenarioId = ?1 and status = ?2 and overrides is null order by startedAt desc",
                        scenarioId, SolveRun.DONE)
                .firstResultOptional().map(r -> r.id).orElse(null));
    }

    private List<UUID> taskOrderOf(UUID runId) {
        String order = QuarkusTransaction.requiringNew().call(() -> {
            SolveRun run = SolveRun.findById(runId);
            return run == null ? null : run.taskOrder;
        });
        return order == null ? null : read(order, new TypeReference<List<UUID>>() {
        });
    }

    private Instant staleCutoff(UUID scenarioId) {
        Scenario s = Scenario.findById(scenarioId);
        return s == null ? null : s.updatedAt;
    }

    static ScenarioDoc applyOverrides(ScenarioDoc doc, Overrides overrides) {
        if (overrides == null || overrides.capacityDelta() == null || overrides.capacityDelta().isEmpty()) {
            return doc;
        }
        List<GroupDto> groups = doc.groups().stream().map(g -> {
            BigDecimal delta = overrides.capacityDelta().get(g.id());
            if (delta == null) {
                return g;
            }
            BigDecimal cap = g.capacity().add(delta).max(BigDecimal.ZERO);
            return new GroupDto(g.id(), g.key(), g.name(), cap);
        }).toList();
        return new ScenarioDoc(doc.id(), doc.name(), doc.startDate(), doc.parentId(), doc.version(), doc.updatedAt(),
                groups, doc.projects(), doc.tasks());
    }

    private String write(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private <T> T read(String value, Class<T> type) {
        try {
            return json.readValue(value, type);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private <T> T read(String value, TypeReference<T> type) {
        try {
            return json.readValue(value, type);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
