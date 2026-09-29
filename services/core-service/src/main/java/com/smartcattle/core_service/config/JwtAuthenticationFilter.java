package com.smartcattle.core_service.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.http.MediaType;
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
    private final ObjectMapper objectMapper;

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
        if (jwtService.validateToken(jwt) && SecurityContextHolder.getContext().getAuthentication() == null) {
            try {
                String userIdStr = jwtService.getUserIdFromToken(jwt);
                UUID userId = UUID.fromString(userIdStr);
                User user = userRepository.findById(userId).orElse(null);

                Number version = jwtService.getClaimsFromToken(jwt).get("ver", Number.class);
                if (user != null && user.isEnabled() && version != null && version.longValue() == user.getTokenVersion()) {
                    if (user.isMustChangePassword() && !isPasswordChangeAllowed(request)) {
                        response.setStatus(ErrorCode.PASSWORD_CHANGE_REQUIRED.getHttpStatus().value());
                        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                        objectMapper.writeValue(response.getOutputStream(),
                                ApiResponse.error(ErrorCode.PASSWORD_CHANGE_REQUIRED));
                        return;
                    }
                    List<SimpleGrantedAuthority> authorities = user.getPlatformRole() == null ? List.of()
                            : List.of(new SimpleGrantedAuthority("ROLE_" + user.getPlatformRole().name()));

                    UsernamePasswordAuthenticationToken authToken = new UsernamePasswordAuthenticationToken(
                            user,
                            null,
                            authorities
                    );
                    authToken.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
                    SecurityContextHolder.getContext().setAuthentication(authToken);
                }
            } catch (IOException e) {
                throw e;
            } catch (Exception e) {
                log.error("Failed to set user authentication from JWT token", e);
            }
        }

        filterChain.doFilter(request, response);
    }

    private boolean isPasswordChangeAllowed(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        String method = request.getMethod();
        return ("POST".equals(method) && ("/auth/change-password".equals(path)
                || "/auth/logout".equals(path) || "/auth/logout-all".equals(path)))
                || ("GET".equals(method) && "/auth/me".equals(path));
    }
}
