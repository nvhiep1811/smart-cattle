package com.smartcattle.core_service.config;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;

/** The same origin policy must run before attachment body-limit errors, not only inside Security. */
@Configuration(proxyBeanMethods=false)
public class AttachmentCorsConfiguration {
    @Bean
    public FilterRegistrationBean<CorsFilter> attachmentCorsFilter(
            @Qualifier("corsConfigurationSource") CorsConfigurationSource source) {
        var registration=new FilterRegistrationBean<>(new CorsFilter(source));
        registration.setName("attachmentCorsFilter");
        registration.addUrlPatterns("/attachments/*","/attachment-drafts","/admin/attachments/*");
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE+19);
        return registration;
    }
}
