# syntax=docker/dockerfile:1

# ---- Build Stage ----
FROM maven:3.9.9-eclipse-temurin-21 AS builder
WORKDIR /build

# Cache dependencies first
COPY pom.xml .
RUN mvn -B -q dependency:go-offline

# Copy source and build executable JAR
COPY src ./src
RUN mvn -B -DskipTests clean package

# ---- Runtime Stage ----
FROM eclipse-temurin:21-jre-alpine AS runtime

RUN addgroup -S tomato && adduser -S tomato -G tomato \
    && apk add --no-cache curl

WORKDIR /app

COPY --from=builder /build/target/tomato-live.jar /app/tomato-live.jar
RUN chown -R tomato:tomato /app

USER tomato

EXPOSE 8080

ENV JAVA_OPTS="-XX:+UseContainerSupport -XX:MaxRAMPercentage=75.0"

HEALTHCHECK --interval=15s --timeout=5s --start-period=40s --retries=5 \
    CMD curl -fsS http://localhost:8080/actuator/health/readiness || exit 1

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/tomato-live.jar"]
