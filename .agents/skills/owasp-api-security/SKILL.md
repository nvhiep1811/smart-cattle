---
name: owasp-api-security
description: "Enterprise API security standards based on OWASP API Security Top 10 (2023) and Google Developer Security Best Practices, covering Spring Boot 3x, Java 21, FastAPI Python 3.12, Redis, and Cloudflare R2 / S3 in the SmartCattle project."
---

# OWASP API Security Top 10 (2023) — Enterprise Implementation Standards

This guide establishes the comprehensive API security architecture for **SmartCattle**, combining the **OWASP API Security Top 10 (2023)** standards with **Google Cloud & Apigee Zero-Trust API design principles**. It governs both the Java Spring Boot `core-service` and the Python FastAPI `ai-service`.

---

## 1. API1:2023 — Broken Object Level Authorization (BOLA / IDOR)
* **Threat:** An attacker manipulates resource identifiers in API requests (e.g., `/api/v1/cattle/{cattleId}`) to access or modify records of an unauthorized farm.
* **Core Rule:** **Never trust client-provided IDs.** Every data retrieval and mutation operation must enforce multi-tenant isolation via the authenticated user's `farmId`.

```java
// ✅ Spring Boot (Java 21): Enforce tenant ownership at the Service layer
@Transactional(readOnly = true)
public CattleResponse getCattleById(UUID cattleId, User currentUser) {
    Cattle cattle = cattleRepository.findById(cattleId)
        .orElseThrow(() -> new ResourceNotFoundException("Cattle entity not found"));

    if (!cattle.getFarm().getId().equals(currentUser.getFarm().getId())) {
        log.warn("Security Alert: User {} attempted unauthorized access to Cattle {}", 
                 currentUser.getId(), cattleId);
        throw new AccessDeniedException("Unauthorized access to this farm resource.");
    }
    return cattleMapper.toResponse(cattle);
}
```

---

## 2. API2:2023 — Broken Authentication
* **Threat:** Weak credential mechanisms, vulnerable session tokens, or missing credential rotation allowing attackers to impersonate valid accounts.
* **Core Rule:**
  - Enforce passwordless **FIDO2 / WebAuthn Level 3 (Passkeys)** and hardware-backed biometrics (iOS Keychain / Android Keystore) for mobile technicians.
  - Implement short-lived Access Tokens (JWT, 15-minute TTL) with cryptographic signature validation.
  - Store temporary security tokens (e.g., Password Reset, Passkey challenges) in Redis with strict TTL expiration (5–15 minutes).

---

## 3. API3:2023 — Broken Object Property Level Authorization (Mass Assignment & Data Leakage)
* **Threat:** Endpoints expose sensitive database columns (e.g., password hashes, internal status flags) or bind untrusted client parameters directly to domain entities.
* **Core Rule:**
  - **Zero Direct Entity Exposure:** Never return `@Entity` or SQLModel objects directly in Controller/Router responses.
  - **Strict DTO Mapping:** Use dedicated Request and Response DTOs with explicit schema validation (`@Valid` in Spring Boot, `pydantic.BaseModel` in FastAPI).

```python
# ✅ FastAPI (Python 3.12): Strict Pydantic v2 Output Filtering
from pydantic import BaseModel, Field

class CattlePredictionResponse(BaseModel):
    disease_name: str = Field(..., description="Classified disease category")
    confidence: float = Field(..., ge=0.0, le=100.0, description="Confidence percentage")
    description: str
    is_healthy: bool

    class Config:
        extra = "forbid" # Disallow arbitrary unexpected fields
```

---

## 4. API4:2023 — Unrestricted Resource Consumption (Rate Limiting & Payload Limits)
* **Threat:** DoS or excessive cloud cost from traffic spikes, unbounded database pagination, or massive image file payloads.
* **Core Rule (Google Apigee Spike Arrest & Quota pattern):**
  - Implement sliding-window rate limiting on critical auth and AI endpoints using `@RateLimit` backed by Redis.
  - Set a hard file upload limit of **5MB** for cattle skin disease images.
  - Enforce maximum page size (`max = 50`) on all paginated search queries.

```java
// ✅ Spring Boot: Aspect-Oriented Redis Sliding Window Throttling
@Around("@annotation(rateLimit)")
public Object enforceRateLimit(ProceedingJoinPoint joinPoint, RateLimit rateLimit) throws Throwable {
    String clientIp = clientIpResolver.resolveClientIp(request);
    String redisKey = rateLimit.keyPrefix() + clientIp;

    Long currentCount = stringRedisTemplate.opsForValue().increment(redisKey, 1);
    if (currentCount != null && currentCount == 1) {
        stringRedisTemplate.expire(redisKey, rateLimit.durationSeconds(), TimeUnit.SECONDS);
    }

    if (currentCount != null && currentCount > rateLimit.limit()) {
        throw new TooManyRequestsException("API rate limit exceeded. Please retry later.");
    }
    return joinPoint.proceed();
}
```

---

## 5. API5:2023 — Broken Function Level Authorization (BFLA / RBAC)
* **Threat:** Standard staff accounts invoke administrative functions (e.g., user provisioning, system configuration) by forging HTTP methods or paths.
* **Core Rule:** Default-deny policy. Enforce Method-Level Role-Based Access Control (`@PreAuthorize("hasRole('ADMIN')")`).

```java
// ✅ Spring Boot: Pre-Authorize Method Security
@PreAuthorize("hasRole('ADMIN')")
@PostMapping("/staff")
public ResponseEntity<ApiResponse<StaffResponse>> registerStaffAccount(
        @Valid @RequestBody CreateStaffRequest request,
        @AuthenticationPrincipal User currentUser) {
    return ResponseEntity.ok(ApiResponse.success(staffService.createStaff(request, currentUser.getFarm())));
}
```

---

## 6. API6:2023 — Unrestricted Access to Sensitive Business Flows
* **Threat:** Automated scripts abuse the AI inference pipeline to spam predictions, causing thread starvation on GPU/CPU workers.
* **Core Rule:**
  - Every AI prediction request must link to an authenticated technician session and log an audit record into `skin_disease_checks`.
  - Block automated mass submissions by enforcing inter-request cooling periods per device.

---

## 7. API7:2023 — Server-Side Request Forgery (SSRF)
* **Threat:** An attacker supplies a malicious image URL causing the backend or AI service to make internal HTTP requests to VPC metadata services or local ports.
* **Core Rule (Google Cloud Storage Security Perimeter pattern):**
  - The `ai-service` must **NEVER** accept arbitrary public HTTP/HTTPS URLs from client payloads.
  - Images must be uploaded directly to **Cloudflare R2 Object Storage** via secure S3 Presigned URLs, and the AI service receives only verified bucket object keys (`objectName`).

```python
# ✅ FastAPI: Process internal Cloudflare R2 / S3 object keys only — NO arbitrary remote URLs
@router.post("/predict-from-storage", response_model=CattlePredictionResponse)
async def predict_from_r2(object_name: str = Body(..., embed=True)):
    # Validate object_name format against path traversal
    if ".." in object_name or object_name.startswith("/"):
        raise HTTPException(status_code=400, detail="Invalid object path")
    
    # Secure S3/R2 fetch within dedicated bucket perimeter
    image_bytes = await s3_service.get_object_bytes(object_name)
    return predict_cattle_skin(image_bytes)
```

---

## 8. API8:2023 — Security Misconfiguration
* **Threat:** Unpatched servers, verbose stack traces exposed to end users, overly permissive CORS policies, or missing security headers.
* **Core Rule:**
  - **Sanitized Global Error Handling:** Intercept all exceptions in `@RestControllerAdvice` and return sanitized error schemas (never leak stack traces).
  - **Explicit CORS Allowlist:** Configure allowed origins explicitly (e.g., Web Admin origin, Expo Mobile scheme), disallowing `*` with credentials.
  - **Security Headers:** In NGINX and Spring Security, inject `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, and `Strict-Transport-Security`.

---

## 9. API9:2023 — Improper Inventory Management
* **Threat:** Unmonitored legacy API versions (shadow APIs) left active without updated security controls or authentication.
* **Core Rule:**
  - Strict URL prefix versioning: `/api/v1/...`.
  - Maintain automated OpenAPI / Swagger documentation synchronized across Spring Boot and FastAPI.
  - Disable Swagger UI and Actuator endpoints on production profiles.

---

## 10. API10:2023 — Unsafe Consumption of APIs
* **Threat:** The Core Backend trusts external or microservice responses blindly, leading to injection or logic corruption if the downstream service is compromised.
* **Core Rule:**
  - Validate all payloads returned from `ai-service` in the Spring Boot client layer before database persistence.
  - Use bounded timeouts (Circuit Breaker / Resilience4j) for all inter-service HTTP communications.

---

## 📋 Security Verification Checklist Before Release

| Vulnerability Category | Mitigation Mechanism in SmartCattle | Verification Status |
|:---|:---|:---:|
| **API1: BOLA** | User `farmId` tenant isolation in Spring JPA Queries | ✅ Enforced |
| **API2: Broken Auth** | FIDO2 Passkey / JWT Short-lived (15m) + Redis Token TTL | ✅ Enforced |
| **API3: Property Level** | Strict DTO layer with `@Valid` & Pydantic v2 Schemas | ✅ Enforced |
| **API4: Resource Consumption** | Redis `@RateLimit` Aspect + 5MB Image Payload Limit | ✅ Enforced |
| **API5: BFLA** | Spring Security `@PreAuthorize("hasRole('ADMIN')")` | ✅ Enforced |
| **API6: Business Flows** | Audit logging in `skin_disease_checks` table | ✅ Enforced |
| **API7: SSRF** | Cloudflare R2 Object Key exchange only (No external URLs) | ✅ Enforced |
| **API8: Misconfiguration** | Sanitized `GlobalExceptionHandler` + Explicit CORS | ✅ Enforced |
| **API9: Inventory** | Versioned `/api/v1` routes + OpenAPI auto-generation | ✅ Enforced |
| **API10: Unsafe Consumption** | Strict client-side validation of AI prediction responses | ✅ Enforced |
