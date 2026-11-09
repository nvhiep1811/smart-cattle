---
name: spring-boot-best-practices
description: SmartCattle Core modular-monolith standards for Spring Boot, Java, module boundaries, security and testing; inspect the Maven build for current versions.
---

# SmartCattle Core Engineering

## Baseline and architecture
- Read `services/core-service/pom.xml` and the relevant implementation/tests first. Current baseline is Spring Boot 4.1.1 and Java 25; dependency management and lock/build configuration, not examples in a skill, determine compatible versions.
- Keep Core a modular monolith and Vision separate. Do not introduce microservices, MQ or a wholesale Clean Architecture rewrite without an approved need.
- Organize by feature and cohesive responsibility. Do not mechanically create controller/service/repository/entity folders everywhere.
- Preserve package-private encapsulation and producer-owned narrow API/SPI boundaries. Consumers must not reach through another module's internal services, persistence or JPA entities.
- Follow the current architecture tests and documented explicit exceptions. Do not solve cycles by moving business ownership into common utilities.
- Use typed persistence projections instead of positional Object arrays for confirmed query cases.

## Implementation
- Use constructor injection; final dependencies with Lombok RequiredArgsConstructor or explicit constructors. No field injection.
- Use imports rather than inline fully qualified names, except actual name collisions or generated code.
- Put business authorization and transaction boundaries in the appropriate service/command path. Keep controllers thin and never expose JPA entities as public response DTOs.
- Preserve idempotency, replay/tombstone semantics, locking and audit behavior across REST, Sync, Agent and MCP entrypoints.
- Reuse the current Jackson configuration. Do not globally replace Jackson 2 where an integration still requires it.

## HTTP and security boundaries
- Business REST uses the existing /api/v1 context and ApiResponse/ErrorCode conventions. Do not duplicate the context prefix in controller mappings.
- Preserve protocol-specific contracts for OAuth, MCP, HTML approvals, binary downloads, health and other existing exceptions; do not wrap them in a business JSON envelope.
- The application REST chain is stateless. OAuth/browser human approval has separate, intentional session and CSRF policies; do not force stateless behavior onto every chain.
- MCP credentials are not application login credentials. Write tools create proposals; execution requires the authenticated human approval flow and current permission checks.
- Resolve selected farm and current membership through existing authorization helpers. Never infer a single farm from the user account.
- Use existing token stores, hashing, expiry and invalidation behavior. Do not introduce a second raw-token Redis implementation from a generic example.

## Dates, contracts and tests
- Audit/token timestamps: Instant; pure dates: LocalDate; daily recurrence: LocalTime.
- Business local date-times use LocalDateTime with the existing farm-zone/BusinessClock rules. Preserve explicitly timezone-aware instants for scheduling/overlap checks where the current contract requires them; do not mechanically convert existing fields.
- Validate request DTOs and centrally map sanitized failures to existing error codes.
- Keep feature-based tests and package-private friend tests where needed. Run focused regression tests, architecture boundary tests and the build appropriate to the change.
- A source-only check is not database/provider/runtime acceptance. Report skipped tests and environment limitations.
