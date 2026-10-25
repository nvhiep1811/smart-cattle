package com.smartcattle.core_service.config;

import com.smartcattle.core_service.config.properties.FarmCreationProperties;
import com.smartcattle.core_service.domain.farm.dto.FarmCreationDtos.Request;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FarmCreationPropertiesTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(Config.class);
    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(FarmCreationProperties.class)
    static class Config { }

    @Test void disabledByDefaultWithFiveFarmsAndConfigurablePositiveLimit() {
        runner.run(context -> assertThat(context.getBean(FarmCreationProperties.class))
                .isEqualTo(new FarmCreationProperties(false, 5)));
        runner.withPropertyValues("app.farm-creation.enabled=true", "app.farm-creation.max-owned-farms=9")
                .run(context -> assertThat(context.getBean(FarmCreationProperties.class))
                        .isEqualTo(new FarmCreationProperties(true, 9)));
    }

    @Test void nonPositiveOwnershipLimitFailsConfigurationBinding() {
        for (String value : new String[]{"0", "-1", "not-a-number"}) {
            runner.withPropertyValues("app.farm-creation.max-owned-farms=" + value)
                    .run(context -> assertThat(context).hasFailed());
        }
    }

    @Test void strictJsonTypesAndAllowedFieldsWorkWithBothInstalledJacksonGenerations() throws Exception {
        var jackson2 = new ObjectMapper();
        var jackson3 = JsonMapper.builder().build();
        String valid = "{\"name\":\"Farm\",\"countryCode\":\"VN\"}";
        assertThat(jackson2.readValue(valid, Request.class)).isEqualTo(new Request("Farm", null, "VN", null));
        assertThat(jackson3.readValue(valid, Request.class)).isEqualTo(new Request("Farm", null, "VN", null));
        for (String invalid : new String[]{"[]", "{\"name\":12}", "{\"name\":\"Farm\",\"ownerId\":null}",
                "{\"name\":\"Farm\",\"address\":[]}"}) {
            assertThatThrownBy(() -> jackson2.readValue(invalid, Request.class)).isInstanceOf(Exception.class);
            assertThatThrownBy(() -> jackson3.readValue(invalid, Request.class)).isInstanceOf(Exception.class);
        }
    }
}
