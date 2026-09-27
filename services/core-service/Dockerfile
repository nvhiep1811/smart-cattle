# ==================================================
# Stage 1: Build Java Spring Boot Application
# ==================================================
FROM maven:3.9.13-eclipse-temurin-21-alpine AS builder

WORKDIR /app

# Copy the project descriptor before source files so the build context stays cache-friendly
COPY pom.xml .

# Copy source code and build the application using a persistent Maven cache
COPY src ./src
RUN --mount=type=cache,target=/root/.m2,sharing=locked \
    mvn package -DskipTests -B

# ==================================================
# Stage 2: Ultra-lightweight JRE 21 Production Runtime
# ==================================================
FROM eclipse-temurin:21.0.12_8-jre-alpine-3.24 AS runner

WORKDIR /app

# Create non-root system user for security hardening
RUN addgroup -S smartcattle && adduser -S smartcattle -G smartcattle
USER smartcattle:smartcattle

# Copy built JAR from builder stage
COPY --from=builder /app/target/*.jar app.jar

# JVM Memory and GC Optimization
ENV JAVA_OPTS="-XX:+UseG1GC -XX:+UseStringDeduplication -XX:MaxRAMPercentage=75.0 -Djava.security.egd=file:/dev/./urandom"

EXPOSE 8080

HEALTHCHECK --interval=15s --timeout=5s --retries=3 --start-period=20s \
  CMD wget -qO- http://localhost:8080/api/v1/actuator/health/readiness || exit 1

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar"]
