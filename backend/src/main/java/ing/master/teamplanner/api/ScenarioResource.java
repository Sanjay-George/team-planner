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
import jakarta.ws.rs.QueryParam;

import ing.master.teamplanner.api.Dtos.CloneScenario;
import ing.master.teamplanner.api.Dtos.CreateScenario;
import ing.master.teamplanner.api.Dtos.NewAlternative;
import ing.master.teamplanner.api.Dtos.RunSummary;
import ing.master.teamplanner.api.Dtos.ScenarioDoc;
import ing.master.teamplanner.api.Dtos.ScenarioSummary;
import ing.master.teamplanner.api.Dtos.SolveRequest;
import ing.master.teamplanner.service.SampleSeeder;
import ing.master.teamplanner.service.ScenarioService;
import ing.master.teamplanner.service.SolveService;

@Path("/api/scenarios")
public class ScenarioResource {

    @Inject
    ScenarioService scenarios;

    @Inject
    SolveService solver;

    @Inject
    SampleSeeder seeder;

    @GET
    public List<ScenarioSummary> list() {
        return scenarios.list();
    }

    @POST
    public ScenarioDoc create(CreateScenario req) {
        return scenarios.create(req);
    }

    /** {@code scenarios=true} adds the sample's scenarios too. */
    @POST
    @Path("/sample")
    public ScenarioDoc sample(@QueryParam("scenarios") boolean withScenarios) {
        return seeder.create(withScenarios);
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

    /** The plan's scenarios ("alternatives" in the code), by number. */
    @GET
    @Path("/{id}/alternatives")
    public List<ScenarioDoc> alternatives(@PathParam("id") UUID id) {
        return scenarios.alternatives(id);
    }

    /** A new scenario with the lowest free number: a copy of the plan, or of the scenario {@code from}. 409 at five. */
    @POST
    @Path("/{id}/alternatives")
    public ScenarioDoc createAlternative(@PathParam("id") UUID id, NewAlternative req) {
        return scenarios.createAlternative(id, req == null ? null : req.from());
    }

    /** The scenario with the plan's teams, work and dates again. */
    @POST
    @Path("/{id}/alternatives/{altId}/reset")
    public ScenarioDoc resetAlternative(@PathParam("id") UUID id, @PathParam("altId") UUID altId) {
        return scenarios.resetAlternative(id, altId);
    }

    /** A new plan made from the scenario, with its latest plan when that is up to date. */
    @POST
    @Path("/{id}/alternatives/{altId}/copy")
    public ScenarioDoc copyAlternative(@PathParam("id") UUID id, @PathParam("altId") UUID altId, CloneScenario req) {
        return scenarios.copyAlternative(id, altId, req == null ? null : req.name());
    }
}
