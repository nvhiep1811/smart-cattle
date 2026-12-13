package com.smartcattle.core_service.integration.auth;

import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.AuthService;
import com.smartcattle.core_service.domain.auth.service.PasswordService;
import com.smartcattle.core_service.domain.farm.dto.OnboardingRequest;
import com.smartcattle.core_service.domain.farm.service.OnboardingService;
import com.smartcattle.core_service.integration.email.EmailOutboxPayloadCipher;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"app.farm-creation.enabled=true",
        "app.activity.enabled=false",
        "app.account-onboarding.enabled=true",
        "app.cors.allowed-origins=https://smartcattle.id.vn,https://app.smartcattle.id.vn,https://admin.smartcattle.id.vn",
        "app.email.public-web-origin=https://app.smartcattle.id.vn"
})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class WebCookieSessionIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    private static final AtomicInteger IP_SEQ = new AtomicInteger(10);
    private static final String APP_HOST = "app.smartcattle.id.vn";
    private static final String ORIGIN = "https://" + APP_HOST;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        SCHEMA.bind(registry);
    }

    @AfterAll
    static void cleanup(@Autowired JdbcTemplate jdbc) {
        SCHEMA.drop(jdbc);
    }

    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired PasswordService passwords;
    @Autowired AuthService authService;
    @Autowired OnboardingService onboarding;
    @Autowired EmailOutboxPayloadCipher cipher;
    @Autowired JdbcTemplate jdbc;

    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void loginWithCookieTransportSetsHttpOnlyCookiesAndOmitsBodyTokens() throws Exception {
        User user = createVerifiedUser("StrongPass!123");
        String ip = nextIp();

        // 1. Cookie transport login
        MvcResult cookieResult = mvc.perform(post("/auth/login")
                        .with(appHostWithIp(ip))
                        .header("X-Auth-Transport", "cookie")
                        .header("Origin", ORIGIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson(user.getUsername(), "StrongPass!123")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.token").doesNotExist())
                .andExpect(jsonPath("$.data.refreshToken").doesNotExist())
                .andExpect(jsonPath("$.data.tokenType").value("Cookie"))
                .andExpect(jsonPath("$.data.user.id").value(user.getId().toString()))
                .andReturn();

        List<String> setCookies = cookieResult.getResponse().getHeaders(HttpHeaders.SET_COOKIE);
        String accessHeader = findSetCookie(setCookies, "sc_at");
        String refreshHeader = findSetCookie(setCookies, "sc_rt");
        assertThat(accessHeader).contains("HttpOnly").contains("SameSite=Strict").contains("Path=/api/v1")
                .contains("Max-Age=").doesNotContain("Domain=");
        assertThat(refreshHeader).contains("HttpOnly").contains("SameSite=Strict").contains("Path=/api/v1/auth")
                .contains("Max-Age=").doesNotContain("Domain=");

        // 2. Bearer transport login (mobile) stays unchanged
        mvc.perform(post("/auth/login")
                        .with(r -> { r.setRemoteAddr(nextIp()); return r; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson(user.getUsername(), "StrongPass!123")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.token").isNotEmpty())
                .andExpect(jsonPath("$.data.refreshToken").isNotEmpty())
                .andExpect(jsonPath("$.data.tokenType").value("Bearer"))
                .andExpect(result -> assertThat(result.getResponse().getHeaders(HttpHeaders.SET_COOKIE)).isEmpty());
    }

    @Test
    void cookieAuthMeWorksAndBearerOverridesCookie() throws Exception {
        User cookieUser = createVerifiedUser("StrongPass!123");
        User bearerUser = createVerifiedUser("StrongPass!123");

        Map<String, String> cookies = loginCookie(cookieUser.getUsername(), "StrongPass!123", true);
        String bearerToken = authService.createAuthResponse(bearerUser).getToken();

        mvc.perform(get("/auth/me")
                        .cookie(new Cookie("sc_at", cookies.get("sc_at"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(cookieUser.getId().toString()));

        mvc.perform(get("/auth/me")
                        .header("Authorization", "Bearer " + bearerToken)
                        .cookie(new Cookie("sc_at", cookies.get("sc_at"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(bearerUser.getId().toString()));
    }

    @Test
    void nonRememberSessionOmitsMaxAgeAcrossLoginAndRefresh() throws Exception {
        User user = createVerifiedUser("StrongPass!123");
        MvcResult loginResult = mvc.perform(post("/auth/login")
                        .with(appHostWithIp(nextIp()))
                        .header("X-Auth-Transport", "cookie")
                        .header("X-Auth-Remember", "false")
                        .header("Origin", ORIGIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson(user.getUsername(), "StrongPass!123")))
                .andExpect(status().isOk())
                .andReturn();

        List<String> loginSetCookies = loginResult.getResponse().getHeaders(HttpHeaders.SET_COOKIE);
        assertThat(findSetCookie(loginSetCookies, "sc_at")).doesNotContain("Max-Age=");
        assertThat(findSetCookie(loginSetCookies, "sc_rt")).doesNotContain("Max-Age=");
        String firstRt = extractCookieValue(findSetCookie(loginSetCookies, "sc_rt"));

        // Refresh without body using only sc_rt cookie
        MvcResult refreshResult = mvc.perform(post("/auth/refresh")
                        .with(appHost())
                        .header("X-Auth-Transport", "cookie")
                        .header("Origin", ORIGIN)
                        .cookie(new Cookie("sc_rt", firstRt)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.token").doesNotExist())
                .andExpect(jsonPath("$.data.refreshToken").doesNotExist())
                .andExpect(jsonPath("$.data.user.id").value(user.getId().toString()))
                .andReturn();

        List<String> refreshSetCookies = refreshResult.getResponse().getHeaders(HttpHeaders.SET_COOKIE);
        assertThat(findSetCookie(refreshSetCookies, "sc_at")).doesNotContain("Max-Age=");
        assertThat(findSetCookie(refreshSetCookies, "sc_rt")).doesNotContain("Max-Age=");
        String rotatedRt = extractCookieValue(findSetCookie(refreshSetCookies, "sc_rt"));
        assertThat(rotatedRt).isNotEqualTo(firstRt);

        // Old refresh token is revoked and rejected with cookie clearing
        MvcResult replay = mvc.perform(post("/auth/refresh")
                        .with(appHost())
                        .header("X-Auth-Transport", "cookie")
                        .header("Origin", ORIGIN)
                        .cookie(new Cookie("sc_rt", firstRt)))
                .andExpect(status().isUnauthorized())
                .andReturn();
        assertThat(findSetCookie(replay.getResponse().getHeaders(HttpHeaders.SET_COOKIE), "sc_rt"))
                .contains("Max-Age=0");
    }

    @Test
    void csrfRejectsForgedCookiePostAndCookieRefreshWithoutHeader() throws Exception {
        User user = createVerifiedUser("StrongPass!123");
        Map<String, String> cookies = loginCookie(user.getUsername(), "StrongPass!123", true);

        // Cookie-authenticated POST missing X-Auth-Transport -> 403
        mvc.perform(post("/auth/logout-all")
                        .with(appHost())
                        .header("Origin", ORIGIN)
                        .cookie(new Cookie("sc_at", cookies.get("sc_at"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        // Cookie-authenticated POST with evil Origin -> 403 (rejected by CorsFilter / CSRF defense in depth)
        mvc.perform(post("/auth/logout-all")
                        .with(appHost())
                        .header("X-Auth-Transport", "cookie")
                        .header("Origin", "https://evil.example")
                        .cookie(new Cookie("sc_at", cookies.get("sc_at"))))
                .andExpect(status().isForbidden());

        // Sibling allowed origin (marketing landing page) must NOT post cookie-authenticated requests to app.*
        mvc.perform(post("/auth/logout-all")
                        .with(appHost())
                        .header("X-Auth-Transport", "cookie")
                        .header("Origin", "https://smartcattle.id.vn")
                        .header("Sec-Fetch-Site", "same-site")
                        .cookie(new Cookie("sc_at", cookies.get("sc_at"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        // Even without Sec-Fetch-Site, cross-subdomain allowed origin targeting app.* is rejected by host check
        mvc.perform(post("/auth/logout-all")
                        .with(appHost())
                        .header("X-Auth-Transport", "cookie")
                        .header("Origin", "https://admin.smartcattle.id.vn")
                        .cookie(new Cookie("sc_at", cookies.get("sc_at"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        // Cookie-authenticated POST without Origin and cross-site Sec-Fetch-Site -> 403 FORBIDDEN from WebCookieCsrfFilter
        mvc.perform(post("/auth/logout-all")
                        .with(appHost())
                        .header("X-Auth-Transport", "cookie")
                        .header("Sec-Fetch-Site", "cross-site")
                        .cookie(new Cookie("sc_at", cookies.get("sc_at"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        // Forged /auth/refresh with sc_rt cookie omitting X-Auth-Transport -> 403 FORBIDDEN from WebCookieCsrfFilter
        mvc.perform(post("/auth/refresh")
                        .with(appHost())
                        .header("Origin", ORIGIN)
                        .cookie(new Cookie("sc_rt", cookies.get("sc_rt"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        // Safe GET with cookie needs no Origin or custom header -> 200
        mvc.perform(get("/auth/me")
                        .with(appHost())
                        .cookie(new Cookie("sc_at", cookies.get("sc_at"))))
                .andExpect(status().isOk());
    }

    @Test
    void switchingAccountViaLoginOrEmailConfirmRevokesPriorCookieFamilyAtomically() throws Exception {
        User userA = createVerifiedUser("StrongPass!123");
        User userB = createVerifiedUser("StrongPass!123");
        Map<String, String> cookiesA = loginCookie(userA.getUsername(), "StrongPass!123", true);

        // Failed login for B must NOT revoke A's refresh token
        mvc.perform(post("/auth/login")
                        .with(appHostWithIp(nextIp()))
                        .header("X-Auth-Transport", "cookie")
                        .header("Origin", ORIGIN)
                        .cookie(new Cookie("sc_rt", cookiesA.get("sc_rt")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson(userB.getUsername(), "WrongPass!999")))
                .andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForObject("SELECT revoked FROM refresh_tokens WHERE token=?",
                Boolean.class, StoredRefresh.digest(cookiesA.get("sc_rt")))).isFalse();

        // Successful login for B carrying A's sc_rt revokes A's family and issues B's cookies
        MvcResult switchToB = mvc.perform(post("/auth/login")
                        .with(appHostWithIp(nextIp()))
                        .header("X-Auth-Transport", "cookie")
                        .header("Origin", ORIGIN)
                        .cookie(new Cookie("sc_rt", cookiesA.get("sc_rt")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson(userB.getUsername(), "StrongPass!123")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.user.id").value(userB.getId().toString()))
                .andReturn();
        assertThat(jdbc.queryForObject("SELECT revoked FROM refresh_tokens WHERE token=?",
                Boolean.class, StoredRefresh.digest(cookiesA.get("sc_rt")))).isTrue();
        String rtB = extractCookieValue(findSetCookie(switchToB.getResponse().getHeaders(HttpHeaders.SET_COOKIE), "sc_rt"));
        assertThat(jdbc.queryForObject("SELECT revoked FROM refresh_tokens WHERE token=?",
                Boolean.class, StoredRefresh.digest(rtB))).isFalse();

        // Email verification confirm carrying B's sc_rt switches atomically to newly verified C
        String nameC = "cookie_c_" + UUID.randomUUID().toString().substring(0, 8);
        onboarding.register(new OnboardingRequest(nameC, nameC + "@example.test",
                "StrongPass!123", nameC, "Cookie Farm C", null));
        byte[] encrypted = jdbc.queryForObject("""
                SELECT o.secret_payload FROM email_outbox o
                JOIN farm_registration_drafts d ON d.email_key=o.idempotency_key
                WHERE d.email=?
                """, byte[].class, nameC + "@example.test");
        String link = cipher.decrypt(encrypted).get("actionUrl");
        String verifyToken = link.substring(link.indexOf("#token=") + 7);

        MvcResult switchToC = mvc.perform(post("/auth/email/verification/confirm")
                        .with(appHostWithIp(nextIp()))
                        .header("X-Auth-Transport", "cookie")
                        .header("Origin", ORIGIN)
                        .cookie(new Cookie("sc_rt", rtB))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("token", verifyToken, "password", "CookiePass!123", "acceptedTerms", true))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.token").doesNotExist())
                .andExpect(jsonPath("$.data.user.username").value(nameC))
                .andReturn();
        assertThat(jdbc.queryForObject("SELECT revoked FROM refresh_tokens WHERE token=?",
                Boolean.class, StoredRefresh.digest(rtB))).isTrue();
        String atC = extractCookieValue(findSetCookie(switchToC.getResponse().getHeaders(HttpHeaders.SET_COOKIE), "sc_at"));
        mvc.perform(get("/auth/me").with(appHost()).cookie(new Cookie("sc_at", atC)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.username").value(nameC));
    }

    @Test
    void logoutLogoutAllAndChangePasswordRevokeAndClearCookies() throws Exception {
        // 1. /auth/logout with sc_rt cookie
        User u1 = createVerifiedUser("StrongPass!123");
        Map<String, String> c1 = loginCookie(u1.getUsername(), "StrongPass!123", true);
        MvcResult logoutRes = mvc.perform(post("/auth/logout")
                        .with(appHost())
                        .header("X-Auth-Transport", "cookie")
                        .header("Origin", ORIGIN)
                        .cookie(new Cookie("sc_rt", c1.get("sc_rt"))))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(jdbc.queryForObject("SELECT revoked FROM refresh_tokens WHERE token=?",
                Boolean.class, StoredRefresh.digest(c1.get("sc_rt")))).isTrue();
        assertThat(findSetCookie(logoutRes.getResponse().getHeaders(HttpHeaders.SET_COOKIE), "sc_at"))
                .contains("Max-Age=0");
        assertThat(findSetCookie(logoutRes.getResponse().getHeaders(HttpHeaders.SET_COOKIE), "sc_rt"))
                .contains("Max-Age=0");

        mvc.perform(get("/auth/me").with(appHost()).cookie(new Cookie("sc_at", c1.get("sc_at"))))
                .andExpect(status().isUnauthorized());

        // 2. /auth/change-password with cookie increments ver and clears cookies
        User u2 = createVerifiedUser("StrongPass!123");
        Map<String, String> c2 = loginCookie(u2.getUsername(), "StrongPass!123", true);
        MvcResult changeRes = mvc.perform(post("/auth/change-password")
                        .with(appHostWithIp(nextIp()))
                        .header("X-Auth-Transport", "cookie")
                        .header("Origin", ORIGIN)
                        .cookie(new Cookie("sc_at", c2.get("sc_at")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"oldPassword\":\"StrongPass!123\",\"newPassword\":\"NewStrongPass!456\"}"))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(findSetCookie(changeRes.getResponse().getHeaders(HttpHeaders.SET_COOKIE), "sc_at"))
                .contains("Max-Age=0");
        // Old access cookie rejected because tokenVersion incremented
        mvc.perform(get("/auth/me").with(appHost()).cookie(new Cookie("sc_at", c2.get("sc_at"))))
                .andExpect(status().isUnauthorized());

        // 3. /auth/logout-all with cookie clears cookies and invalidates old access cookie
        User u3 = createVerifiedUser("StrongPass!123");
        Map<String, String> c3 = loginCookie(u3.getUsername(), "StrongPass!123", true);
        MvcResult logoutAllRes = mvc.perform(post("/auth/logout-all")
                        .with(appHost())
                        .header("X-Auth-Transport", "cookie")
                        .header("Origin", ORIGIN)
                        .cookie(new Cookie("sc_at", c3.get("sc_at"))))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(findSetCookie(logoutAllRes.getResponse().getHeaders(HttpHeaders.SET_COOKIE), "sc_rt"))
                .contains("Max-Age=0");
        mvc.perform(get("/auth/me").with(appHost()).cookie(new Cookie("sc_at", c3.get("sc_at"))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void accountRegistrationVerifySupportsCookieTransport() throws Exception {
        String username = "regc_" + UUID.randomUUID().toString().substring(0, 8);
        String email = username + "@example.test";
        mvc.perform(post("/auth/registrations")
                        .with(r -> { r.setRemoteAddr(nextIp()); return r; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username":"%s","email":"%s","password":"StrongPassword123!","displayName":"Cookie Reg"}
                                """.formatted(username, email)))
                .andExpect(status().isAccepted());
        byte[] encrypted = jdbc.queryForObject("""
                SELECT e.secret_payload FROM email_outbox e
                JOIN account_registration_drafts d ON d.email_key=e.idempotency_key
                WHERE d.username=?
                """, byte[].class, username);
        String action = cipher.decrypt(encrypted).get("actionUrl");
        String token = action.substring(action.indexOf("#token=") + 7);

        MvcResult verifyRes = mvc.perform(post("/auth/registrations/verify")
                        .with(appHostWithIp(nextIp()))
                        .header("X-Auth-Transport", "cookie")
                        .header("Origin", ORIGIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("token", token, "username", username, "password", "CookiePass!123"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.token").doesNotExist())
                .andExpect(jsonPath("$.data.refreshToken").doesNotExist())
                .andExpect(jsonPath("$.data.user.username").value(username))
                .andReturn();
        String at = extractCookieValue(findSetCookie(verifyRes.getResponse().getHeaders(HttpHeaders.SET_COOKIE), "sc_at"));
        mvc.perform(get("/auth/me").with(appHost()).cookie(new Cookie("sc_at", at)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.username").value(username));
    }

    private User createVerifiedUser(String rawPassword) {
        String name = "cookie_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        return users.saveAndFlush(User.builder()
                .username(name)
                .email(name + "@example.test")
                .displayName("Test " + name)
                .password(passwords.encode(rawPassword))
                .enabled(true)
                .emailVerified(true)
                .build());
    }

    private Map<String, String> loginCookie(String username, String password, boolean remember) throws Exception {
        var req = post("/auth/login")
                .with(appHostWithIp(nextIp()))
                .header("X-Auth-Transport", "cookie")
                .header("Origin", ORIGIN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(loginJson(username, password));
        if (!remember) {
            req.header("X-Auth-Remember", "false");
        }
        MvcResult result = mvc.perform(req).andExpect(status().isOk()).andReturn();
        List<String> headers = result.getResponse().getHeaders(HttpHeaders.SET_COOKIE);
        return Map.of(
                "sc_at", extractCookieValue(findSetCookie(headers, "sc_at")),
                "sc_rt", extractCookieValue(findSetCookie(headers, "sc_rt")));
    }

    private static RequestPostProcessor appHost() {
        return r -> {
            r.setServerName(APP_HOST);
            return r;
        };
    }

    private static RequestPostProcessor appHostWithIp(String ip) {
        return r -> {
            r.setServerName(APP_HOST);
            r.setRemoteAddr(ip);
            return r;
        };
    }

    private String loginJson(String username, String password) throws Exception {
        return json.writeValueAsString(Map.of("usernameOrEmail", username, "password", password));
    }

    private static String findSetCookie(List<String> headers, String name) {
        return headers.stream()
                .filter(h -> h.startsWith(name + "="))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Missing Set-Cookie header for " + name + " in " + headers));
    }

    private static String extractCookieValue(String setCookieHeader) {
        int eq = setCookieHeader.indexOf('=');
        int semi = setCookieHeader.indexOf(';');
        return semi < 0 ? setCookieHeader.substring(eq + 1) : setCookieHeader.substring(eq + 1, semi);
    }

    private static String nextIp() {
        return "198.51.100." + IP_SEQ.incrementAndGet();
    }
}
