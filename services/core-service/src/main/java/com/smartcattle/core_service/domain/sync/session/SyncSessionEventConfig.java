package com.smartcattle.core_service.domain.sync.session;

import java.nio.charset.StandardCharsets;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

@Configuration
class SyncSessionEventConfig {
    @Bean
    RedisMessageListenerContainer syncSessionEventListenerContainer(
            RedisConnectionFactory connectionFactory,
            SyncSessionEventBroker broker) {
        var container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connectionFactory);
        container.addMessageListener(
                (message, pattern) -> broker.onRedisMessage(new String(message.getBody(), StandardCharsets.UTF_8)),
                new ChannelTopic(SyncSessionEventBroker.REDIS_CHANNEL));
        return container;
    }
}
