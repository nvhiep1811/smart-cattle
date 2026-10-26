package com.smartcattle.core_service.testsupport.auth;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/** Test-classpath-only authorization for the fixture endpoint. */
@Configuration(proxyBeanMethods = false)
public class VerifiedFarmTestFixtureSecurity {
    @Bean
    @Order(0)
    SecurityFilterChain verifiedFarmFixtureChain(HttpSecurity http) throws Exception {
        return http.securityMatcher("/test/farms")
                .csrf(csrf -> csrf.disable())
                .authorizeHttpRequests(auth -> auth.anyRequest().permitAll())
                .build();
    }
}
