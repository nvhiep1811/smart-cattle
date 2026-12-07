package com.smartcattle.core_service.domain.platform.activity;

import com.smartcattle.core_service.config.JwtAuthenticationFilter;
import com.smartcattle.core_service.domain.auth.entity.User;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Records account activity for every request the JWT filter authenticated: a browser cookie counts as WEB, a bearer
 * token as APP. Other principals (MCP, human approval) are not accounts using the product and are skipped.
 */
@Configuration
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.activity.enabled", havingValue = "true", matchIfMissing = true)
class UserActivityInterceptor implements HandlerInterceptor, WebMvcConfigurer {
    private final UserActivityRecorder recorder;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this);
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        try {
            var authentication = SecurityContextHolder.getContext().getAuthentication();
            if (authentication == null || !(authentication.getPrincipal() instanceof User user)) return true;
            Object source = request.getAttribute(JwtAuthenticationFilter.AUTH_SOURCE_ATTRIBUTE);
            if (JwtAuthenticationFilter.AUTH_SOURCE_COOKIE.equals(source)) {
                recorder.record(user.getId(), UserActivityRecorder.Channel.WEB);
            } else if (JwtAuthenticationFilter.AUTH_SOURCE_BEARER.equals(source)) {
                recorder.record(user.getId(), UserActivityRecorder.Channel.APP);
            }
        } catch (RuntimeException ignored) {
            // Activity is a statistic; it never blocks a request.
        }
        return true;
    }
}
