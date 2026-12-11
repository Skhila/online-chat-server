# Build context is the repository root (see docker-compose.yml).
FROM gradle:8-jdk21 AS build
WORKDIR /src
COPY settings.gradle.kts ./
COPY server/ server/
RUN gradle :server:bootJar -x test --no-daemon

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /src/server/build/libs/*.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
