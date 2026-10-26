package com.smartcattle.core_service.common.annotation;

import java.lang.annotation.*;

@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface RateLimit {
    int limit() default 5;
    int durationSeconds() default 60;
    String keyPrefix() default "rate_limit:";
    boolean actorScoped() default false;
    String limitProperty() default "";
}
