package com.smartcattle.core_service.config;

import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.api.AuthenticationOrigin;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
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
@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private final JwtService jwtService;
    private final UserRepository userRepository;

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {

        final String authHeader = request.getHeader("Authorization");
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            filterChain.doFilter(request, response);
            return;
        }

        final String jwt = authHeader.substring(7);
        if (SecurityContextHolder.getContext().getAuthentication() == null) {
            try {
                // parseSignedClaims verifies signature and expiry; reuse its trusted claims.
                Claims claims = jwtService.getClaimsFromToken(jwt);
                String userIdStr = claims.getSubject();
                UUID userId = UUID.fromString(userIdStr);
                User user = userRepository.findById(userId).orElse(null);

                Number version = claims.get("ver", Number.class);
                Object generationClaim = claims.get("auth_origin_generation");
                Long generation = generationClaim == null ? 0L : generationClaim instanceof Integer value ? value.longValue()
                        : generationClaim instanceof Long value ? value : null;
                if (user != null && user.isEnabled() && version != null && version.longValue() == user.getTokenVersion()
                        && generation != null && generation >= 0) {
                    List<SimpleGrantedAuthority> authorities = user.getPlatformRole() == null ? List.of()
                            : List.of(new SimpleGrantedAuthority("ROLE_" + user.getPlatformRole().name()));

                    UsernamePasswordAuthenticationToken authToken = new UsernamePasswordAuthenticationToken(
                            user,
                            null,
                            authorities
                    );
                    authToken.setDetails(new AuthenticationOrigin(userId, version.longValue(), generation));
                    SecurityContextHolder.getContext().setAuthentication(authToken);
                }
            } catch (JwtException | IllegalArgumentException invalidToken) {
                // Treat invalid bearer credentials as unauthenticated, without logging their contents.
            } catch (Exception e) {
                log.error("Failed to set user authentication from JWT token", e);
            }
        }

        filterChain.doFilter(request, response);
    }

}
