package ing.master.teamplanner.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
    void solveProducesAPlanForEveryTask() throws InterruptedException {
        JsonPath doc = sample();
        String runId = given().contentType(ContentType.JSON).body(Map.of())
                .post("/api/scenarios/" + doc.getString("id") + "/solve")
                .then().statusCode(200).extract().path("runId");

        JsonPath run = null;
        for (int i = 0; i < 30; i++) {
            run = given().get("/api/runs/" + runId).then().statusCode(200).extract().jsonPath();
            if (!"SOLVING".equals(run.getString("run.status"))) {
                break;
            }
            Thread.sleep(1000);
        }
        assertEquals("DONE", run.getString("run.status"));
        assertEquals(doc.getList("tasks").size(), run.getList("result.tasks").size());
        assertTrue(run.getList("result.tasks.finished").stream().allMatch(Boolean.TRUE::equals));
        assertEquals(0, run.getInt("result.unfinishedTasks"));
    }
}
