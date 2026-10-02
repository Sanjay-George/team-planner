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
    void crewsComeInWholeOrHalfPeople() {
        Map<String, Object> doc = sample().getMap("");
        Map<String, Object> task = ((List<Map<String, Object>>) doc.get("tasks")).get(0);
        ((List<Map<String, Object>>) task.get("demands")).get(0).put("people", 0.3);

        given().contentType(ContentType.JSON).body(doc).put("/api/scenarios/" + doc.get("id"))
                .then().statusCode(400)
                .body("errors", hasItem(containsString("people must be ½, 1, 1½, 2 and so on")));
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
    void whatIfIsAHiddenCopyThatGoesWithItsScenario() {
        JsonPath src = sample();
        String id = src.getString("id");
        given().get("/api/scenarios/" + id + "/what-if").then().statusCode(404);

        JsonPath whatIf = given().post("/api/scenarios/" + id + "/what-if").then().statusCode(200).extract().jsonPath();
        String whatIfId = whatIf.getString("id");
        for (String kind : List.of("groups", "projects", "tasks")) {
            assertEquals(src.getList(kind + ".key"), whatIf.getList(kind + ".key"));
            assertNotEquals(src.getList(kind + ".id"), whatIf.getList(kind + ".id"));
        }
        assertEquals(whatIfId, given().get("/api/scenarios/" + id + "/what-if").then().statusCode(200)
                .extract().path("id"));
        List<String> listed = given().get("/api/scenarios").then().statusCode(200).extract().path("id");
        assertTrue(listed.contains(id));
        assertFalse(listed.contains(whatIfId));

        // A what-if can drop a whole team; demands on it go with it.
        Map<String, Object> doc = whatIf.getMap("");
        List<Map<String, Object>> groups = (List<Map<String, Object>>) doc.get("groups");
        Object qa = groups.stream().filter(g -> g.get("name").equals("QA")).findFirst().get().get("id");
        groups.removeIf(g -> g.get("id").equals(qa));
        for (Map<String, Object> t : (List<Map<String, Object>>) doc.get("tasks")) {
            ((List<Map<String, Object>>) t.get("demands")).removeIf(d -> d.get("groupId").equals(qa));
        }
        given().contentType(ContentType.JSON).body(doc).put("/api/scenarios/" + whatIfId).then().statusCode(200);
        assertEquals(src.getList("groups").size(),
                given().get("/api/scenarios/" + id).then().extract().jsonPath().getList("groups").size());

        // Starting over replaces it with a fresh copy.
        String again = given().post("/api/scenarios/" + id + "/what-if").then().statusCode(200).extract().path("id");
        assertNotEquals(whatIfId, again);
        given().get("/api/scenarios/" + whatIfId).then().statusCode(404);

        given().delete("/api/scenarios/" + id).then().statusCode(204);
        given().get("/api/scenarios/" + again).then().statusCode(404);
    }

    @Test
    void whatIfWarmStartsFromTheOriginalPlan() throws InterruptedException {
        String id = sample().getString("id");
        String whatIfId = given().post("/api/scenarios/" + id + "/what-if").then().statusCode(200).extract().path("id");
        JsonPath original = solved(id, null);
        assertEquals("DONE", original.getString("run.status"));
        JsonPath whatIf = solved(whatIfId, original.getString("run.id"));
        assertEquals("DONE", whatIf.getString("run.status"));
        assertEquals(original.getList("result.tasks.taskKey"), whatIf.getList("result.tasks.taskKey"));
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
