package com.smartcattle.core_service.common.i18n;

import org.springframework.context.MessageSource;
import org.thymeleaf.context.ITemplateContext;
import org.thymeleaf.messageresolver.AbstractMessageResolver;

/** Bridges the existing plain Thymeleaf engine to the existing Spring message bundles. */
public final class SpringMessageResolver extends AbstractMessageResolver {
    private final MessageSource messages;
    public SpringMessageResolver(MessageSource messages) { this.messages = messages; }

    @Override public String resolveMessage(ITemplateContext context, Class<?> origin, String key, Object[] parameters) {
        return messages.getMessage(key, parameters, null, context.getLocale());
    }

    @Override public String createAbsentMessageRepresentation(ITemplateContext context, Class<?> origin,
            String key, Object[] parameters) {
        return null;
    }
}
