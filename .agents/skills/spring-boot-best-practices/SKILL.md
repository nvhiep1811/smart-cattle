---
name: spring-boot-best-practices
description: Enterprise Spring Boot 3x & Java 21 engineering standards, covering dependency injection, layered architecture, RESTful API versioning, Security, Redis caching, Exception handling, and Lombok best practices.
---

# Spring Boot 3.x & Java 21 Best Practices

When writing, reviewing, or refactoring Java / Spring Boot backend code in SmartCattle (`services/core-service`), follow these 6 core priority guidelines:

---

## 1. Dependency Injection & Immutability
- **Constructor Injection Only**: Always use constructor-based injection for required dependencies. NEVER use `@Autowired` on private fields.
- **Lombok Immutability**: Declare all injected dependency fields as `private final` and use `@RequiredArgsConstructor` at the class level.

```java
// ✅ Recommended
@Service
@RequiredArgsConstructor
public class UserService {
    private final UserRepository userRepository;
    private final PasswordService passwordService;
}

// ❌ Avoid
@Service
public class UserService {
    @Autowired
    private UserRepository userRepository; // Avoid field injection
}
```

---

## 2. Package Structure & Layering
Follow standard Spring Boot layered architecture grouped by domain:

```
com.smartcattle.core_service/
├── common/             # ApiResponse, ErrorCode, GlobalExceptionHandler
├── config/             # Spring Security, WebAuthn, Redis, CORS
└── domain/             # Feature domains (auth, cattle, vaccination, etc.)
    └── auth/
        ├── controller/ # @RestController (/api/v1/auth)
        ├── service/    # Business logic & @Transactional
        ├── repository/ # JpaRepository interfaces
        ├── entity/     # JPA Entities (@Entity, @Table)
        └── dto/        # Request & Response DTOs
```

---

## 3. Web Layer & REST API Versioning
- **Explicit API Versioning**: Always include API versioning in request mappings (e.g. `@RequestMapping("/auth")` with servlet context-path `/api/v1`).
- **Standardized API Response**: Always return `ResponseEntity<ApiResponse<T>>` with machine-readable `code`, default English `message`, and typed `data`.
- **Validation**: Annotate request DTO parameters with `@Valid` and appropriate `@NotBlank`, `@Email`, `@Size` constraints.

```java
@RestController
@RequestMapping("/auth")
@RequiredArgsConstructor
public class AuthController {
    private final AuthService authService;

    @PostMapping("/login")
    public ResponseEntity<ApiResponse<AuthResponse>> login(@Valid @RequestBody PasswordLoginRequest request) {
        AuthResponse response = authService.passwordLogin(request);
        return ResponseEntity.ok(ApiResponse.success(
            ErrorCode.AUTH_LOGIN_SUCCESS.getCode(),
            ErrorCode.AUTH_LOGIN_SUCCESS.getDefaultMessage(),
            response
        ));
    }
}
```

---

## 4. Date & Time Standards (`java.time`)
- **System Audit & Tokens (`createdAt`, `updatedAt`, `expiryDate`, `issuedAt`)**: Always use `java.time.Instant` (UTC timestamp).
- **User / Business Domain Events (Vaccination dates, medical events)**: Use `java.time.LocalDateTime`.
- **Daily Recurring Schedules (Feeding time, milking time)**: Use `java.time.LocalTime`.
- **Pure Dates (Birth date, entry date)**: Use `java.time.LocalDate`.

---

## 5. Security & In-Memory Redis Caching
- **Stateless Spring Security**: Use Spring Security 6 `SessionCreationPolicy.STATELESS` with JWT access tokens.
- **Short-Lived Reset Tokens in Redis**: Store short-lived tokens (Password Reset, OTPs) in Redis with automatic TTL expiration (e.g., 15 minutes) via `StringRedisTemplate`.

```java
@Service
@RequiredArgsConstructor
public class PasswordResetRedisService {
    private final StringRedisTemplate stringRedisTemplate;

    public void saveResetToken(String resetToken, UUID userId, long ttlMinutes) {
        stringRedisTemplate.opsForValue().set(
            "auth:reset_token:" + resetToken, 
            userId.toString(), 
            ttlMinutes, 
            TimeUnit.MINUTES
        );
    }
}
```

---

## 6. Centralized Exception Handling & i18n Error Codes
- **Centralized Handler**: Handle all exceptions centrally via `@RestControllerAdvice` in `GlobalExceptionHandler`.
- **Machine-Readable Error Codes**: Map domain exceptions to machine-readable `ErrorCode` enum values for internationalization (i18n).
