.PHONY: dev stop sample test

API_PORT ?= 58080

# Start the database, API and UI with hot reload: http://localhost:55173
dev:
	docker compose --profile dev up

# Stop everything; data stays in the Docker volumes
stop:
	docker compose --profile dev down

# Add another copy of the sample plan and its scenarios (the app must be running)
sample:
	@curl -fsS -o /dev/null -X POST "http://localhost:$(API_PORT)/api/scenarios/sample?scenarios=true" && echo "Sample plan added. Reload the page."

# Run the backend tests (the database must be running)
test:
	docker compose run --rm --no-deps -T backend-dev mvn -B -DbuildDir=target-test test
