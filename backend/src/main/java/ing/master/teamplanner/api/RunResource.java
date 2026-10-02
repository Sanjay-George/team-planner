package ing.master.teamplanner.api;

import java.util.UUID;

import jakarta.inject.Inject;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;

import ing.master.teamplanner.api.Dtos.RunDetail;
import ing.master.teamplanner.service.SolveService;

@Path("/api/runs")
public class RunResource {

    @Inject
    SolveService solver;

    @GET
    @Path("/{id}")
    public RunDetail get(@PathParam("id") UUID id) {
        return solver.detail(id);
    }

    /** Stops solving early; the best plan so far is kept. */
    @DELETE
    @Path("/{id}")
    public void stop(@PathParam("id") UUID id) {
        solver.stop(id);
    }
}
