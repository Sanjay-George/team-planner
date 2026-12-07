# syntax=docker/dockerfile:1.7

FROM node:24-alpine AS frontend
WORKDIR /src
COPY frontend/package.json frontend/package-lock.json ./
RUN --mount=type=cache,target=/root/.npm npm ci
COPY frontend/ ./
RUN npm run build

FROM maven:3.10.0-eclipse-temurin-27 AS backend
WORKDIR /src
COPY backend/pom.xml ./
COPY backend/src ./src
COPY --from=frontend /src/dist ./src/main/resources/META-INF/resources
# The cache mount keeps ~/.m2 between builds, so only the first build downloads dependencies.
RUN --mount=type=cache,target=/root/.m2 mvn -B -ntp package -DskipTests

FROM eclipse-temurin:21-jre-alpine AS runtime
# Pick up Alpine security fixes released after the base image was built.
RUN apk upgrade --no-cache
WORKDIR /app
COPY --from=backend /src/target/quarkus-app/ ./
# Run as an unprivileged user; numeric so Kubernetes runAsNonRoot can check it.
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "quarkus-run.jar"]
