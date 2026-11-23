package com.smartcattle.core_service.domain.notifications.delivery;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.config.properties.PushDeliveryProperties;
import com.smartcattle.core_service.integration.push.ExpoPushSender;
import com.smartcattle.core_service.integration.push.PushSender;
import java.net.http.HttpClient;
import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.MessageSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "app.notifications.push.delivery", name = "enabled", havingValue = "true")
class NotificationPushConfiguration {
    @Bean(name = "notificationPushHttpClient", destroyMethod = "shutdownNow")
    HttpClient notificationPushHttpClient(PushDeliveryProperties properties) {
        return HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).connectTimeout(properties.httpTimeout()).build();
    }
    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean(PushSender.class)
    PushSender expoPushSender(@Qualifier("notificationPushHttpClient") HttpClient client, ObjectMapper json,
            MessageSource messages, PushDeliveryProperties properties,
            @Qualifier("notificationDeliveryClock") ObjectProvider<Clock> clocks) {
        return new ExpoPushSender(client, json, messages, properties.accessToken(), properties.httpTimeout(), 65536, clocks.getIfAvailable(Clock::systemUTC));
    }
    @Bean
    ThreadPoolTaskScheduler notificationPushTaskScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1); scheduler.setThreadNamePrefix("notification-push-");
        scheduler.setRemoveOnCancelPolicy(true); scheduler.setAwaitTerminationSeconds(5);
        return scheduler;
    }
}
