# ==================================================
# Stage 1: Build Java Spring Boot Application
# ==================================================
# Match the Maven version used by .mvn/wrapper/maven-wrapper.properties.
FROM maven:3.9.16-eclipse-temurin-25-alpine AS builder

WORKDIR /app

# Copy the project descriptor before source files so the build context stays cache-friendly
COPY pom.xml .

# Copy source code and build the application using a persistent Maven cache
COPY src ./src
RUN --mount=type=cache,target=/root/.m2,sharing=locked \
    mvn package -DskipTests -B

# ==================================================
# Stage 2: Ultra-lightweight JRE 25 Production Runtime
# ==================================================
FROM eclipse-temurin:25-jre-alpine AS runner
RUN apk --no-cache upgrade busybox busybox-binsh ssl_client libcrypto3 libssl3 openssl

WORKDIR /app

# Create non-root system user for security hardening
RUN addgroup -S smartcattle && adduser -S smartcattle -G smartcattle
USER smartcattle:smartcattle

# Explicit artifacts: the standalone parser must never replace the main Boot JAR.
COPY --from=builder /app/target/core-service-0.0.1-SNAPSHOT.jar app.jar
COPY --from=builder /app/target/core-service-0.0.1-SNAPSHOT-attachment-validator.jar attachment-validator.jar
ENV APP_ATTACHMENTS_VALIDATOR_CLASSPATH=/app/attachment-validator.jar

# JVM Memory and GC Optimization
ENV JAVA_OPTS="-XX:+UseG1GC -XX:+UseStringDeduplication -XX:MaxRAMPercentage=75.0 -Djava.security.egd=file:/dev/./urandom"

EXPOSE 8080

HEALTHCHECK --interval=15s --timeout=5s --retries=3 --start-period=20s \
  CMD wget -qO- http://localhost:8080/api/v1/actuator/health/readiness || exit 1

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar"]
