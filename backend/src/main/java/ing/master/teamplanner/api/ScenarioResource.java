package ing.master.teamplanner.api;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.inject.Inject;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;

import ing.master.teamplanner.api.Dtos.CloneScenario;
import ing.master.teamplanner.api.Dtos.CreateScenario;
import ing.master.teamplanner.api.Dtos.RunSummary;
import ing.master.teamplanner.api.Dtos.ScenarioDoc;
import ing.master.teamplanner.api.Dtos.ScenarioSummary;
import ing.master.teamplanner.api.Dtos.SolveRequest;
import ing.master.teamplanner.service.ScenarioService;
import ing.master.teamplanner.service.SolveService;

@Path("/api/scenarios")
public class ScenarioResource {

    @Inject
    ScenarioService scenarios;

    @Inject
    SolveService solver;

    @GET
    public List<ScenarioSummary> list() {
        return scenarios.list();
    }

    @POST
    public ScenarioDoc create(CreateScenario req) {
        return scenarios.create(req);
    }

    @POST
    @Path("/sample")
    public ScenarioDoc sample() {
        return scenarios.createSample();
    }

    @GET
    @Path("/{id}")
    public ScenarioDoc get(@PathParam("id") UUID id) {
        return scenarios.get(id);
    }

    @PUT
    @Path("/{id}")
    public ScenarioDoc save(@PathParam("id") UUID id, ScenarioDoc doc) {
        return scenarios.save(id, doc);
    }

    @DELETE
    @Path("/{id}")
    public void delete(@PathParam("id") UUID id) {
        scenarios.delete(id);
    }

    @POST
    @Path("/{id}/clone")
    public ScenarioDoc cloneScenario(@PathParam("id") UUID id, CloneScenario req) {
        return scenarios.cloneScenario(id, req == null ? null : req.name());
    }

    @POST
    @Path("/{id}/solve")
    public Map<String, UUID> solve(@PathParam("id") UUID id, SolveRequest req) {
        return Map.of("runId", solver.solve(id, req));
    }

    @GET
    @Path("/{id}/runs")
    public List<RunSummary> runs(@PathParam("id") UUID id) {
        return solver.list(id);
    }

    /** The scenario's alternative, or 404 when it has none. */
    @GET
    @Path("/{id}/alternative")
    public ScenarioDoc alternative(@PathParam("id") UUID id) {
        return scenarios.alternative(id);
    }

    /** Creates the alternative as a copy of the scenario, replacing any existing one ("reset"). */
    @POST
    @Path("/{id}/alternative")
    public ScenarioDoc createAlternative(@PathParam("id") UUID id) {
        return scenarios.createAlternative(id);
    }

    /** A new plan made from the scenario's alternative, with its latest plan when that is up to date. */
    @POST
    @Path("/{id}/alternative/copy")
    public ScenarioDoc copyAlternative(@PathParam("id") UUID id, CloneScenario req) {
        return scenarios.copyAlternative(id, req == null ? null : req.name());
    }
}
