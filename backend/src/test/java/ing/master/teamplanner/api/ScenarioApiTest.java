package ing.master.teamplanner.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.HashSet;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import io.restassured.path.json.JsonPath;
import org.junit.jupiter.api.Test;

@QuarkusTest
class ScenarioApiTest {

    private static JsonPath sample() {
        return given().post("/api/scenarios/sample").then().statusCode(200).extract().jsonPath();
    }

    @Test
    void sampleWithScenariosHasOneScenarioPerQuestion() {
        JsonPath plan = given().post("/api/scenarios/sample?scenarios=true").then().statusCode(200).extract().jsonPath();
        String id = plan.getString("id");
        assertEquals(List.of(3.0), plan.getList("groups.find { it.name == 'Dev' }.changes.size", Double.class));

        JsonPath alts = alternatives(id);
        assertEquals(List.of("+1 Dev", "+1 QA", "Billing first"), alts.getList("name"));
        assertEquals(List.of(1, 2, 3), alts.getList("slot"));
        assertEquals(3.0, alts.getDouble("[0].groups.find { it.name == 'Dev' }.capacity"));
        assertEquals(List.of(4.0), alts.getList("[0].groups.find { it.name == 'Dev' }.changes.size", Double.class));
        assertEquals(2.0, alts.getDouble("[1].groups.find { it.name == 'QA' }.capacity"));
        assertEquals(1, alts.getInt("[2].projects.find { it.name == 'Billing integration' }.priority"));
        assertEquals(2, alts.getInt("[2].projects.find { it.name == 'Customer portal relaunch' }.priority"));
    }

    @Test
    void cycleIsRejectedWithNames() {
        Map<String, Object> doc = sample().getMap("");
        List<Map<String, Object>> tasks = (List<Map<String, Object>>) doc.get("tasks");
        // "Discovery & specs" is first; make it wait for "Go-live", which transitively depends on it.
        Map<String, Object> first = tasks.get(0);
        Map<String, Object> goLive = tasks.stream().filter(t -> t.get("name").equals("Go-live")).findFirst().get();
        first.put("dependsOn", List.of(goLive.get("id")));

        given().contentType(ContentType.JSON).body(doc).put("/api/scenarios/" + doc.get("id"))
                .then().statusCode(400)
                .body("errors", hasItem(containsString("Dependencies go in a circle: Discovery & specs")));
    }

    @Test
    void peopleAreWhole() {
        Map<String, Object> doc = sample().getMap("");
        Map<String, Object> task = ((List<Map<String, Object>>) doc.get("tasks")).get(0);
        ((List<Map<String, Object>>) task.get("demands")).get(0).put("people", 1.5);

        given().contentType(ContentType.JSON).body(doc).put("/api/scenarios/" + doc.get("id"))
                .then().statusCode(400)
                .body("errors", hasItem(containsString("max people must be 1 or more whole people")));
    }

    @Test
    void holidaysAreSavedAndFollowedByTheAlternative() {
        Map<String, Object> doc = sample().getMap("");
        String id = (String) doc.get("id");
        newAlternative(id);
        doc.put("holidays", List.of(Map.of("from", "2026-12-28", "to", "2026-12-24", "name", "Christmas")));
        given().contentType(ContentType.JSON).body(doc).put("/api/scenarios/" + id)
                .then().statusCode(400)
                .body("errors", hasItem(containsString("Holiday \"Christmas\" ends before it starts")));

        doc.put("holidays", List.of(Map.of("from", "2026-12-21", "to", "2027-01-01", "name", "Christmas")));
        given().contentType(ContentType.JSON).body(doc).put("/api/scenarios/" + id).then().statusCode(200);
        assertEquals("2027-01-01", given().get("/api/scenarios/" + id).then().statusCode(200).extract()
                .path("holidays[0].to"));
        assertEquals("Christmas", firstAlternative(id).getString("holidays[0].name"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void teamSizeChangesAreKeptByDateAndFollowTheirTeam() throws InterruptedException {
        Map<String, Object> doc = sample().getMap("");
        String id = (String) doc.get("id");
        String later = LocalDate.now().plusMonths(2).toString();
        String sooner = LocalDate.now().plusMonths(1).toString();
        Map<String, Object> dev = ((List<Map<String, Object>>) doc.get("groups")).get(0);
        dev.put("changes", List.of(Map.of("from", sooner, "size", 9), Map.of("from", sooner, "size", 4)));
        given().contentType(ContentType.JSON).body(doc).put("/api/scenarios/" + id)
                .then().statusCode(400)
                .body("errors", hasItem(containsString("two size changes on " + sooner)));

        // Saved by date, whatever order they come in.
        dev.put("changes", List.of(Map.of("from", later, "size", 5), Map.of("from", sooner, "size", 4)));
        JsonPath saved = given().contentType(ContentType.JSON).body(doc).put("/api/scenarios/" + id)
                .then().statusCode(200).extract().jsonPath();
        assertEquals(List.of(sooner, later), saved.getList("groups[0].changes.from"));

        // A scenario copies them, keeps its own, and gets the plan's back on reset.
        JsonPath alt = newAlternative(id);
        String altId = alt.getString("id");
        assertEquals(List.of(sooner, later), alt.getList("groups[0].changes.from"));
        Map<String, Object> b = alt.getMap("");
        ((List<Map<String, Object>>) b.get("groups")).get(0).put("changes", List.of(Map.of("from", later, "size", 1)));
        given().contentType(ContentType.JSON).body(b).put("/api/scenarios/" + altId).then().statusCode(200);
        assertEquals(List.of(later), firstAlternative(id).getList("groups[0].changes.from"));
        JsonPath reset = given().post("/api/scenarios/" + id + "/alternatives/" + altId + "/reset").then().statusCode(200)
                .extract().jsonPath();
        assertEquals(List.of(sooner, later), reset.getList("groups[0].changes.from"));

        // The plan reports the team's size over time.
        JsonPath run = solved(id, null);
        assertEquals(List.of(2, 4, 5), run.getList("result.groups[0].sizes.size"));
        assertEquals(0, run.getInt("result.groups[0].sizes[0].fromDay"));
    }

    @Test
    void staleVersionIsAConflict() {
        Map<String, Object> doc = sample().getMap("");
        String id = (String) doc.get("id");
        given().contentType(ContentType.JSON).body(doc).put("/api/scenarios/" + id).then().statusCode(200);
        // Same (now stale) version again
        given().contentType(ContentType.JSON).body(doc).put("/api/scenarios/" + id).then().statusCode(409);
    }

    @Test
    void cloneKeepsKeysWithNewIds() {
        JsonPath src = sample();
        JsonPath copy = given().contentType(ContentType.JSON).body(Map.of("name", "copy"))
                .post("/api/scenarios/" + src.getString("id") + "/clone").then().statusCode(200).extract().jsonPath();

        assertEquals(src.getString("id"), copy.getString("parentId"));
        for (String kind : List.of("groups", "projects", "tasks")) {
            assertEquals(src.getList(kind + ".key"), copy.getList(kind + ".key"));
            assertNotEquals(src.getList(kind + ".id"), copy.getList(kind + ".id"));
        }
        // Task deadlines survive the round trip through the database and the copy.
        assertTrue(src.getList("tasks.deadline").stream().anyMatch(Objects::nonNull));
        assertEquals(src.getList("tasks.deadline"), copy.getList("tasks.deadline"));
    }

    @Test
    void alternativeIsAHiddenCopyThatOnlyKeepsItsStaffing() {
        JsonPath src = sample();
        String id = src.getString("id");
        assertEquals(List.of(), alternatives(id).getList("id"));

        JsonPath alt = newAlternative(id);
        String altId = alt.getString("id");
        for (String kind : List.of("groups", "projects", "tasks")) {
            assertEquals(src.getList(kind + ".key"), alt.getList(kind + ".key"));
            assertNotEquals(src.getList(kind + ".id"), alt.getList(kind + ".id"));
        }
        assertEquals(altId, firstAlternative(id).getString("id"));
        List<String> listed = given().get("/api/scenarios").then().statusCode(200).extract().path("id");
        assertTrue(listed.contains(id));
        assertFalse(listed.contains(altId));

        // Teams and their work are the alternative's own: drop QA, disable Dev, add a team, change person-days.
        // Changes to projects and tasks are ignored.
        Map<String, Object> doc = alt.getMap("");
        List<Map<String, Object>> groups = (List<Map<String, Object>>) doc.get("groups");
        List<Map<String, Object>> tasks = (List<Map<String, Object>>) doc.get("tasks");
        Object qa = groups.stream().filter(g -> g.get("name").equals("QA")).findFirst().get().get("id");
        groups.removeIf(g -> g.get("id").equals(qa));
        tasks.forEach(t -> ((List<Map<String, Object>>) t.get("demands")).removeIf(d -> d.get("groupId").equals(qa)));
        groups.stream().filter(g -> g.get("name").equals("Dev")).findFirst().get().put("capacity", 0);
        String data = "00000000-0000-4000-8000-00000000da7a";
        groups.add(new HashMap<>(Map.of("id", data, "key", data, "name", "Data", "capacity", 2)));
        Map<String, Object> task = tasks.get(0);
        ((List<Object>) task.get("demands")).add(Map.of("groupId", data, "effort", 7, "people", 2));
        task.put("name", "Renamed");
        ((List<?>) doc.get("projects")).remove(0);
        given().contentType(ContentType.JSON).body(doc).put("/api/scenarios/" + altId).then().statusCode(200);

        JsonPath saved = firstAlternative(id);
        assertEquals(src.getList("projects.key"), saved.getList("projects.key"));
        assertEquals(src.getList("tasks.name"), saved.getList("tasks.name"));
        assertEquals(List.of("Dev", "PO", "Data"), saved.getList("groups.name"));
        assertEquals(0.0, saved.getDouble("groups.find { it.name == 'Dev' }.capacity"));
        assertFalse(saved.getList("tasks.demands.groupId").toString().contains(qa.toString()));
        assertEquals(7.0, saved.getDouble("tasks[0].demands.find { it.groupId == '" + data + "' }.effort"));

        // Changes to the original's tasks reach the alternative.
        Map<String, Object> orig = src.getMap("");
        ((List<Map<String, Object>>) orig.get("tasks")).get(0).put("name", "Changed in the original");
        given().contentType(ContentType.JSON).body(orig).put("/api/scenarios/" + id).then().statusCode(200);
        assertEquals("Changed in the original",
                firstAlternative(id).getString("tasks[0].name"));

        // Resetting brings back the plan's teams and work, in the same scenario.
        JsonPath reset = given().post("/api/scenarios/" + id + "/alternatives/" + altId + "/reset").then().statusCode(200)
                .extract().jsonPath();
        assertEquals(altId, reset.getString("id"));
        assertEquals(src.getList("groups.name"), reset.getList("groups.name"));

        given().delete("/api/scenarios/" + id).then().statusCode(204);
        given().get("/api/scenarios/" + altId).then().statusCode(404);
    }

    @Test
    void alternativeKeepsItsOwnPrioritiesAndDeadlines() {
        JsonPath src = sample();
        String id = src.getString("id");
        JsonPath alt = newAlternative(id);
        String altId = alt.getString("id");

        // B raises the last project's priority, moves dates and sets a task deadline.
        Map<String, Object> b = alt.getMap("");
        List<Map<String, Object>> bProjects = (List<Map<String, Object>>) b.get("projects");
        bProjects.get(3).put("priority", 1);
        bProjects.get(1).put("deadline", "2027-06-30");
        bProjects.get(0).put("earliestStart", "2026-11-02");
        ((List<Map<String, Object>>) b.get("tasks")).get(1).put("deadline", "2027-05-31");
        ((List<Map<String, Object>>) b.get("tasks")).get(1).put("earliestStart", "2026-12-01");
        given().contentType(ContentType.JSON).body(b).put("/api/scenarios/" + altId).then().statusCode(200);

        // A saves a change of its own, and adds a project: B keeps its values and gets the new project with A's.
        Map<String, Object> a = src.getMap("");
        ((List<Map<String, Object>>) a.get("tasks")).get(0).put("name", "Changed in A");
        String added = "00000000-0000-4000-8000-0000000000a1";
        ((List<Object>) a.get("projects")).add(new HashMap<>(Map.of("id", added, "key", added, "name", "Added in A",
                "priority", 4, "deadline", "2027-09-30", "color", "#0891b2")));
        given().contentType(ContentType.JSON).body(a).put("/api/scenarios/" + id).then().statusCode(200);

        JsonPath synced = firstAlternative(id);
        assertEquals(1, synced.getInt("projects[3].priority"));
        assertEquals("2027-06-30", synced.getString("projects[1].deadline"));
        assertEquals("2026-11-02", synced.getString("projects[0].earliestStart"));
        assertEquals("2027-05-31", synced.getString("tasks[1].deadline"));
        assertEquals("2026-12-01", synced.getString("tasks[1].earliestStart"));
        assertEquals("Changed in A", synced.getString("tasks[0].name"));
        assertEquals(4, synced.getInt("projects.find { it.key == '" + added + "' }.priority"));
        assertEquals("2027-09-30", synced.getString("projects.find { it.key == '" + added + "' }.deadline"));

        // A project removed from A leaves B too.
        JsonPath current = given().get("/api/scenarios/" + id).then().statusCode(200).extract().jsonPath();
        Map<String, Object> again = current.getMap("");
        ((List<Map<String, Object>>) again.get("projects")).removeIf(p -> p.get("key").equals(added));
        given().contentType(ContentType.JSON).body(again).put("/api/scenarios/" + id).then().statusCode(200);
        assertFalse(firstAlternative(id).getList("projects.key").contains(added));

        // Resetting B copies A's project fields and task deadlines again.
        JsonPath reset = given().post("/api/scenarios/" + id + "/alternatives/" + altId + "/reset").then().statusCode(200)
                .extract().jsonPath();
        JsonPath base = given().get("/api/scenarios/" + id).then().statusCode(200).extract().jsonPath();
        for (String field : List.of("projects.priority", "projects.deadline", "projects.earliestStart", "tasks.deadline",
                "tasks.earliestStart")) {
            assertEquals(base.getList(field), reset.getList(field), field);
        }
    }

    @Test
    void listShowsEachPlansLatestResult() throws InterruptedException {
        JsonPath src = sample();
        String id = src.getString("id");
        String find = "find { it.id == '" + id + "' }";
        JsonPath listed = given().get("/api/scenarios").then().statusCode(200).extract().jsonPath();
        assertEquals(3, listed.getInt(find + ".teamCount"));
        assertNull(listed.get(find + ".latest"));

        JsonPath run = solved(id, null);
        listed = given().get("/api/scenarios").then().statusCode(200).extract().jsonPath();
        assertEquals("DONE", listed.getString(find + ".latest.status"));
        assertFalse(listed.getBoolean(find + ".latest.stale"));
        assertEquals(run.getString("result.endDate"), listed.getString(find + ".latest.endDate"));
        assertEquals(src.getList("projects.key"), listed.getList(find + ".latest.projects.key"));
        assertEquals(src.getList("projects.color"), listed.getList(find + ".latest.projects.color"));
        int dated = (int) src.getList("projects.deadline").stream().filter(Objects::nonNull).count()
                + (int) src.getList("tasks.deadline").stream().filter(Objects::nonNull).count();
        assertEquals(dated, listed.getInt(find + ".latest.deadlinesTotal"));

        // A save makes the plan out of date.
        given().contentType(ContentType.JSON).body(src.getMap("")).put("/api/scenarios/" + id).then().statusCode(200);
        listed = given().get("/api/scenarios").then().statusCode(200).extract().jsonPath();
        assertTrue(listed.getBoolean(find + ".latest.stale"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void alternativeCopiesToANewPlanWithItsPlan() throws InterruptedException {
        JsonPath src = sample();
        String id = src.getString("id");
        JsonPath alt = newAlternative(id);
        String altId = alt.getString("id");
        Map<String, Object> b = alt.getMap("");
        ((List<Map<String, Object>>) b.get("projects")).get(3).put("priority", 1);
        given().contentType(ContentType.JSON).body(b).put("/api/scenarios/" + altId).then().statusCode(200);
        JsonPath altRun = solved(altId, null);

        // The copy is a plan of its own: B's values, new ids, the same keys, and B's plan with the copy's ids.
        JsonPath copy = given().contentType(ContentType.JSON).body("{}").post("/api/scenarios/" + id + "/alternatives/" + altId + "/copy").then().statusCode(200).extract().jsonPath();
        String copyId = copy.getString("id");
        assertEquals(src.getString("name") + " (Scenario 1)", copy.getString("name"));
        assertEquals(id, copy.getString("parentId"));
        assertEquals(1, copy.getInt("projects[3].priority"));
        assertEquals(alt.getList("tasks.key"), copy.getList("tasks.key"));
        assertFalse(copy.getList("tasks.id").stream().anyMatch(alt.getList("tasks.id")::contains));
        JsonPath runs = given().get("/api/scenarios/" + copyId + "/runs").then().statusCode(200).extract().jsonPath();
        assertEquals(List.of("DONE"), runs.getList("status"));
        assertFalse(runs.getBoolean("[0].stale"));
        JsonPath run = given().get("/api/runs/" + runs.getString("[0].id")).then().statusCode(200).extract().jsonPath();
        assertEquals(altRun.getString("result.endDate"), run.getString("result.endDate"));
        assertEquals(copy.getList("tasks.id"), run.getList("result.tasks.taskId"));
        assertEquals(copy.getList("groups.id"), run.getList("result.groups.groupId"));

        // The original and its alternative stay; the copy has no alternative and isn't one.
        given().get("/api/scenarios/" + altId).then().statusCode(200);
        assertEquals(List.of(), alternatives(copyId).getList("id"));
        List<String> listed = given().get("/api/scenarios").then().statusCode(200).extract().jsonPath().getList("id");
        assertTrue(listed.contains(id) && listed.contains(copyId));

        // A plan made before B's last change doesn't come along.
        given().contentType(ContentType.JSON).body(given().get("/api/scenarios/" + altId).then().extract().jsonPath()
                .getMap("")).put("/api/scenarios/" + altId).then().statusCode(200);
        String second = given().contentType(ContentType.JSON).body("{}").post("/api/scenarios/" + id + "/alternatives/" + altId + "/copy").then().statusCode(200).extract().path("id");
        assertEquals(List.of(), given().get("/api/scenarios/" + second + "/runs").then().extract().jsonPath().getList("id"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void alternativeLeavesOutTasksAndWhatWaitsForThem() throws InterruptedException {
        JsonPath src = sample();
        String id = src.getString("id");
        JsonPath alt = newAlternative(id);
        String altId = alt.getString("id");

        // B leaves out the first task, which everything else in its chain waits for, and the last project.
        Map<String, Object> b = alt.getMap("");
        List<Map<String, Object>> tasks = (List<Map<String, Object>>) b.get("tasks");
        List<Map<String, Object>> projects = (List<Map<String, Object>>) b.get("projects");
        tasks.get(0).put("excluded", true);
        projects.get(3).put("excluded", true);
        given().contentType(ContentType.JSON).body(b).put("/api/scenarios/" + altId).then().statusCode(200);

        // A changes a name: B keeps what it leaves out.
        Map<String, Object> a = src.getMap("");
        ((List<Map<String, Object>>) a.get("tasks")).get(0).put("name", "Changed in A");
        given().contentType(ContentType.JSON).body(a).put("/api/scenarios/" + id).then().statusCode(200);
        JsonPath synced = firstAlternative(id);
        assertTrue(synced.getBoolean("tasks[0].excluded"));
        assertTrue(synced.getBoolean("projects[3].excluded"));
        assertFalse(given().get("/api/scenarios/" + id).then().extract().jsonPath().getList("tasks.excluded")
                .contains(true));

        // Waiting for a task left out leaves a task out too, all the way down.
        Map<String, List<String>> waitsFor = new HashMap<>();
        for (Map<String, Object> t : (List<Map<String, Object>>) synced.get("tasks")) {
            waitsFor.put((String) t.get("id"), (List<String>) t.get("dependsOn"));
        }
        String lastProject = synced.getString("projects[3].id");
        Set<String> out = new HashSet<>();
        for (Map<String, Object> t : (List<Map<String, Object>>) synced.get("tasks")) {
            if (Boolean.TRUE.equals(t.get("excluded")) || lastProject.equals(t.get("projectId"))) {
                out.add((String) t.get("id"));
            }
        }
        for (boolean more = true; more; ) {
            more = false;
            for (var e : waitsFor.entrySet()) {
                if (!out.contains(e.getKey()) && e.getValue().stream().anyMatch(out::contains)) {
                    out.add(e.getKey());
                    more = true;
                }
            }
        }
        assertTrue(out.size() > 1 + synced.getList("tasks.findAll { it.projectId == '" + lastProject + "' }").size(),
                "the first task holds up others");

        JsonPath run = solved(altId, null);
        assertEquals("DONE", run.getString("run.status"));
        List<String> planned = run.getList("result.tasks.taskId");
        assertEquals(synced.getList("tasks").size() - out.size(), planned.size());
        assertTrue(planned.stream().noneMatch(out::contains));
        assertFalse(run.getList("result.projects.projectId").contains(lastProject));

        // Saved as a new plan, B's left-out work isn't in it.
        JsonPath copy = given().contentType(ContentType.JSON).body("{}").post("/api/scenarios/" + id + "/alternatives/" + altId + "/copy")
                .then().statusCode(200).extract().jsonPath();
        assertEquals(planned.size(), copy.getList("tasks").size());
        assertFalse(copy.getList("projects.key").contains(synced.getString("projects[3].key")));
        assertFalse(copy.getList("tasks.excluded").contains(true));
        JsonPath copyRuns = given().get("/api/scenarios/" + copy.getString("id") + "/runs").then().extract().jsonPath();
        assertEquals(List.of("DONE"), copyRuns.getList("status"));
    }

    @Test
    void alternativeWarmStartsFromTheOriginalPlan() throws InterruptedException {
        String id = sample().getString("id");
        String altId = newAlternative(id).getString("id");
        JsonPath original = solved(id, null);
        assertEquals("DONE", original.getString("run.status"));
        JsonPath alt = solved(altId, original.getString("run.id"));
        assertEquals("DONE", alt.getString("run.status"));
        assertEquals(original.getList("result.tasks.taskKey"), alt.getList("result.tasks.taskKey"));
    }

    private static JsonPath newAlternative(String id) {
        return given().contentType(ContentType.JSON).body("{}").post("/api/scenarios/" + id + "/alternatives")
                .then().statusCode(200).extract().jsonPath();
    }

    private static JsonPath alternatives(String id) {
        return given().get("/api/scenarios/" + id + "/alternatives").then().statusCode(200).extract().jsonPath();
    }

    private static JsonPath firstAlternative(String id) {
        return new JsonPath(alternatives(id).prettify()).setRootPath("[0]");
    }

    @Test
    @SuppressWarnings("unchecked")
    void scenariosAreNumberedUpToFive() throws InterruptedException {
        String id = sample().getString("id");
        JsonPath first = newAlternative(id);
        assertEquals(1, first.getInt("slot"));
        assertEquals("Scenario 1", first.getString("name"));
        assertEquals(2, newAlternative(id).getInt("slot"));

        // A duplicate takes the next number, the source's inputs, and its plan when that is up to date.
        Map<String, Object> b = first.getMap("");
        b.put("name", "Hire 1 dev");
        ((List<Map<String, Object>>) b.get("groups")).get(0).put("capacity", 4);
        given().contentType(ContentType.JSON).body(b).put("/api/scenarios/" + first.getString("id")).then().statusCode(200);
        JsonPath run = solved(first.getString("id"), null);
        JsonPath dup = given().contentType(ContentType.JSON).body(Map.of("from", first.getString("id")))
                .post("/api/scenarios/" + id + "/alternatives").then().statusCode(200).extract().jsonPath();
        assertEquals(3, dup.getInt("slot"));
        assertEquals("Hire 1 dev copy", dup.getString("name"));
        assertEquals(4.0, dup.getDouble("groups[0].capacity"));
        JsonPath dupRuns = given().get("/api/scenarios/" + dup.getString("id") + "/runs").then().extract().jsonPath();
        assertEquals(List.of("DONE"), dupRuns.getList("status"));
        assertFalse(dupRuns.getBoolean("[0].stale"));
        assertEquals(run.getString("result.endDate"), dupRuns.getString("[0].endDate"));

        // Five at most; a deleted number is the next one used, and the others keep theirs.
        assertEquals(4, newAlternative(id).getInt("slot"));
        assertEquals("Scenario 5", newAlternative(id).getString("name"));
        given().contentType(ContentType.JSON).body("{}").post("/api/scenarios/" + id + "/alternatives").then().statusCode(409);
        given().delete("/api/scenarios/" + first.getString("id")).then().statusCode(204);
        assertEquals(List.of(2, 3, 4, 5), alternatives(id).getList("slot"));
        JsonPath again = newAlternative(id);
        assertEquals(1, again.getInt("slot"));
        assertEquals("Scenario 1", again.getString("name"));
        assertEquals(List.of(1, 2, 3, 4, 5), alternatives(id).getList("slot"));

        // Scenarios aren't plans: they have none of their own and aren't listed.
        given().get("/api/scenarios/" + again.getString("id") + "/alternatives").then().statusCode(404);
        List<String> listed = given().get("/api/scenarios").then().statusCode(200).extract().path("id");
        assertFalse(listed.contains(again.getString("id")));
    }

    private static JsonPath solved(String scenarioId, String warmStartRunId) throws InterruptedException {
        Map<String, Object> body = new HashMap<>();
        body.put("warmStartRunId", warmStartRunId);
        String runId = given().contentType(ContentType.JSON).body(body)
                .post("/api/scenarios/" + scenarioId + "/solve")
                .then().statusCode(200).extract().path("runId");
        JsonPath run = null;
        for (int i = 0; i < 30; i++) {
            run = given().get("/api/runs/" + runId).then().statusCode(200).extract().jsonPath();
            if (!"SOLVING".equals(run.getString("run.status"))) {
                break;
            }
            Thread.sleep(1000);
        }
        return run;
    }

    @Test
    @SuppressWarnings("unchecked")
    void doneTasksAreNotPlannedInThePlanOrItsScenarios() throws InterruptedException {
        JsonPath src = sample();
        String id = src.getString("id");
        String altId = newAlternative(id).getString("id");

        // A marks its first task done; B can't undo that.
        Map<String, Object> a = src.getMap("");
        ((List<Map<String, Object>>) a.get("tasks")).get(0).put("done", true);
        given().contentType(ContentType.JSON).body(a).put("/api/scenarios/" + id).then().statusCode(200);
        JsonPath b = firstAlternative(id);
        assertTrue(b.getBoolean("tasks[0].done"));
        Map<String, Object> bDoc = b.getMap("");
        ((List<Map<String, Object>>) bDoc.get("tasks")).get(0).put("done", false);
        given().contentType(ContentType.JSON).body(bDoc).put("/api/scenarios/" + altId).then().statusCode(200);
        assertTrue(firstAlternative(id).getBoolean("tasks[0].done"));

        // Neither plans it, and every other task still is.
        String doneId = src.getString("tasks[0].id");
        JsonPath run = solved(id, null);
        assertEquals("DONE", run.getString("run.status"));
        assertEquals(src.getList("tasks").size() - 1, run.getList("result.tasks").size());
        assertFalse(run.getList("result.tasks.taskId").contains(doneId));
        assertEquals(0, run.getInt("result.unfinishedTasks"));
        assertEquals(src.getList("tasks").size() - 1, solved(altId, null).getList("result.tasks").size());

        // Saved as a new plan, B keeps the task, still done.
        JsonPath copy = given().contentType(ContentType.JSON).body("{}").post("/api/scenarios/" + id + "/alternatives/" + altId + "/copy")
                .then().statusCode(200).extract().jsonPath();
        assertEquals(src.getList("tasks").size(), copy.getList("tasks").size());
        assertTrue(copy.getBoolean("tasks[0].done"));
    }

    @Test
    void solveProducesAPlanForEveryTask() throws InterruptedException {
        JsonPath doc = sample();
        JsonPath run = solved(doc.getString("id"), null);
        assertEquals("DONE", run.getString("run.status"));
        assertEquals(doc.getList("tasks").size(), run.getList("result.tasks").size());
        assertTrue(run.getList("result.tasks.finished").stream().allMatch(Boolean.TRUE::equals));
        assertEquals(0, run.getInt("result.unfinishedTasks"));
    }
}
