# syntax=docker/dockerfile:1.7

# ---------- Stage 1: build the orchestrator distribution ----------
FROM eclipse-temurin:21-jdk AS build

WORKDIR /workspace

# Copy only the modules the orchestrator depends on (:common and
# :orchestrator), plus the Gradle wrapper and shared properties.
COPY gradlew gradlew.bat ./
COPY gradle ./gradle
COPY buildSrc ./buildSrc
COPY gradle.properties ./
COPY common ./common
COPY orchestrator ./orchestrator

# Use a dedicated settings file that includes only the modules present in the
# build context (:common and :orchestrator) while keeping
# `pluginManagement` in sync with the repo-root `settings.gradle.kts`.
COPY orchestrator/settings.docker.gradle.kts settings.gradle.kts


# Build the app and install it as a runnable distribution
RUN ./gradlew --no-daemon :orchestrator:installDist


# ---------- Stage 2: runtime image ----------
FROM eclipse-temurin:21-jre AS runtime

ENV ORCHESTRATOR_PORT=8080
EXPOSE 8080

RUN useradd --system --uid 1001 --create-home --home-dir /home/orchestrator orchestrator
WORKDIR /app

COPY --from=build /workspace/orchestrator/build/install/orchestrator /app
RUN chown -R orchestrator:orchestrator /app

# Reserve a location for heap dumps collected by the operator after a failure.
RUN mkdir /dumps && chown orchestrator:orchestrator /dumps

USER orchestrator

ENTRYPOINT ["/app/bin/orchestrator"]
