package com.smartcattle.core_service.config;

import com.smartcattle.core_service.config.properties.AuthCookieProperties;
import com.smartcattle.core_service.domain.auth.api.AuthenticationOrigin;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

@Slf4j
@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    public static final String AUTH_SOURCE_ATTRIBUTE = JwtAuthenticationFilter.class.getName() + ".AUTH_SOURCE";
    public static final String AUTH_SOURCE_BEARER = "BEARER";
    public static final String AUTH_SOURCE_COOKIE = "COOKIE";

    private final JwtService jwtService;
    private final UserRepository userRepository;
    private final AuthCookieProperties cookieProperties;

    @Autowired
    public JwtAuthenticationFilter(
            JwtService jwtService,
            UserRepository userRepository,
            AuthCookieProperties cookieProperties) {
        this.jwtService = jwtService;
        this.userRepository = userRepository;
        this.cookieProperties = cookieProperties;
    }

    JwtAuthenticationFilter(JwtService jwtService, UserRepository userRepository) {
        this(jwtService, userRepository, new AuthCookieProperties(false, "sc_at", "sc_rt"));
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {

        final String jwt;
        final String source;
        final String authHeader = request.getHeader("Authorization");
        if (authHeader != null && authHeader.startsWith("Bearer ")) {
            jwt = authHeader.substring(7);
            source = AUTH_SOURCE_BEARER;
        } else {
            String cookieToken = readCookie(request, cookieProperties.accessName());
            if (cookieToken == null) {
                filterChain.doFilter(request, response);
                return;
            }
            jwt = cookieToken;
            source = AUTH_SOURCE_COOKIE;
        }

        if (SecurityContextHolder.getContext().getAuthentication() == null) {
            try {
                // parseSignedClaims verifies signature and expiry; reuse its trusted claims.
                Claims claims = jwtService.getClaimsFromToken(jwt);
                String userIdStr = claims.getSubject();
                UUID userId = UUID.fromString(userIdStr);
                Number version = claims.get("ver", Number.class);
                Object generationClaim = claims.get("auth_origin_generation");
                long generation = switch (generationClaim) {
                    case Integer value -> value.longValue();
                    case Long value -> value;
                    case null, default -> -1L;
                };
                // Pre-cutover tokens cannot establish a current application session, even with a valid signature.
                User user = Integer.valueOf(2).equals(claims.get("app_session")) && generation >= 0
                        ? userRepository.findForAccessToken(userId, generation).orElse(null) : null;
                if (user != null && user.isEnabled() && version != null && version.longValue() == user.getTokenVersion()) {
                    List<SimpleGrantedAuthority> authorities = user.getPlatformRole() == null ? List.of()
                            : List.of(new SimpleGrantedAuthority("ROLE_" + user.getPlatformRole().name()));

                    UsernamePasswordAuthenticationToken authToken = new UsernamePasswordAuthenticationToken(
                            user,
                            null,
                            authorities
                    );
                    authToken.setDetails(new AuthenticationOrigin(userId, version.longValue(), generation));
                    request.setAttribute(AUTH_SOURCE_ATTRIBUTE, source);
                    SecurityContextHolder.getContext().setAuthentication(authToken);
                }
            } catch (JwtException | IllegalArgumentException invalidToken) {
                // Treat invalid credentials as unauthenticated, without logging their contents.
            } catch (Exception e) {
                log.error("JWT session lookup failed; refusing authentication ({})", e.getClass().getSimpleName());
            }
        }

        filterChain.doFilter(request, response);
    }

    private static String readCookie(HttpServletRequest request, String name) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null || name == null || name.isBlank()) {
            return null;
        }
        for (Cookie cookie : cookies) {
            if (name.equals(cookie.getName()) && cookie.getValue() != null && !cookie.getValue().isBlank()) {
                return cookie.getValue();
            }
        }
        return null;
    }
}
