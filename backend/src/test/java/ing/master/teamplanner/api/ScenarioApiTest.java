package ing.master.teamplanner.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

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
        given().get("/api/scenarios/" + id + "/alternative").then().statusCode(404);

        JsonPath alt = given().post("/api/scenarios/" + id + "/alternative").then().statusCode(200).extract().jsonPath();
        String altId = alt.getString("id");
        for (String kind : List.of("groups", "projects", "tasks")) {
            assertEquals(src.getList(kind + ".key"), alt.getList(kind + ".key"));
            assertNotEquals(src.getList(kind + ".id"), alt.getList(kind + ".id"));
        }
        assertEquals(altId, given().get("/api/scenarios/" + id + "/alternative").then().statusCode(200)
                .extract().path("id"));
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

        JsonPath saved = given().get("/api/scenarios/" + id + "/alternative").then().statusCode(200).extract().jsonPath();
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
                given().get("/api/scenarios/" + id + "/alternative").then().statusCode(200).extract().path("tasks[0].name"));

        // Starting over replaces it with a fresh copy.
        String again = given().post("/api/scenarios/" + id + "/alternative").then().statusCode(200).extract().path("id");
        assertNotEquals(altId, again);
        given().get("/api/scenarios/" + altId).then().statusCode(404);

        given().delete("/api/scenarios/" + id).then().statusCode(204);
        given().get("/api/scenarios/" + again).then().statusCode(404);
    }

    @Test
    void alternativeWarmStartsFromTheOriginalPlan() throws InterruptedException {
        String id = sample().getString("id");
        String altId = given().post("/api/scenarios/" + id + "/alternative").then().statusCode(200).extract().path("id");
        JsonPath original = solved(id, null);
        assertEquals("DONE", original.getString("run.status"));
        JsonPath alt = solved(altId, original.getString("run.id"));
        assertEquals("DONE", alt.getString("run.status"));
        assertEquals(original.getList("result.tasks.taskKey"), alt.getList("result.tasks.taskKey"));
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
    void solveProducesAPlanForEveryTask() throws InterruptedException {
        JsonPath doc = sample();
        JsonPath run = solved(doc.getString("id"), null);
        assertEquals("DONE", run.getString("run.status"));
        assertEquals(doc.getList("tasks").size(), run.getList("result.tasks").size());
        assertTrue(run.getList("result.tasks.finished").stream().allMatch(Boolean.TRUE::equals));
        assertEquals(0, run.getInt("result.unfinishedTasks"));
    }
}
