package ing.master.teamplanner.service;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import jakarta.interceptor.Interceptor;
import jakarta.persistence.EntityManager;

import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.runtime.StartupEvent;

import ing.master.teamplanner.api.Dtos.ScenarioDoc;
import ing.master.teamplanner.domain.Scenario;

/**
 * The sample plan with its scenarios, and the first-start seed: on a database that has never been seeded and has no
 * plans, it adds the sample and plans it, so the first visit opens on a finished example.
 */
@ApplicationScoped
public class SampleSeeder {

    private static final Logger LOG = Logger.getLogger(SampleSeeder.class);

    @Inject
    ScenarioService scenarios;

    @Inject
    SolveService solver;

    @Inject
    EntityManager em;

    @ConfigProperty(name = "planner.seed-sample", defaultValue = "false")
    boolean seedSample;

    /** The sample plan and, when {@code withScenarios}, one scenario per question the planner answers. */
    public ScenarioDoc create(boolean withScenarios) {
        ScenarioDoc plan = scenarios.createSample();
        if (withScenarios) {
            for (SampleData.Variant v : SampleData.scenarios()) {
                ScenarioDoc alt = scenarios.createAlternative(plan.id(), null);
                scenarios.save(alt.id(), v.apply(alt));
            }
        }
        return plan;
    }

    /** After {@link SolveService}'s own start-up, which fails runs a restart interrupted. */
    void onStart(@Observes @Priority(Interceptor.Priority.APPLICATION + 1000) StartupEvent event) {
        if (!seedSample || !firstSeed()) {
            return;
        }
        ScenarioDoc plan = create(true);
        List<UUID> ids = new ArrayList<>(List.of(plan.id()));
        scenarios.alternatives(plan.id()).forEach(a -> ids.add(a.id()));
        ids.forEach(id -> solver.solve(id, null));
        LOG.infof("Added the sample plan \"%s\" and started planning it", plan.name());
    }

    /** True once per database, and only when it has no plans yet: a database that already has plans is left alone. */
    private boolean firstSeed() {
        return QuarkusTransaction.requiringNew().call(() -> {
            int added = em.createNativeQuery("INSERT INTO app_flag (name) VALUES ('sample-seeded') ON CONFLICT DO NOTHING")
                    .executeUpdate();
            return added == 1 && Scenario.count() == 0;
        });
    }
}
