package com.smartcattle.core_service.config;

import com.smartcattle.core_service.domain.business_tool.dto.StructuredProposalBody;
import java.io.IOException;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.HttpOutputMessage;
import org.springframework.http.MediaType;
import org.springframework.http.converter.AbstractHttpMessageConverter;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectReader;
import tools.jackson.databind.cfg.JsonNodeFeature;
import tools.jackson.databind.json.JsonMapper;

/** Read-only converter for structured proposals, not a change to ordinary REST number coercion. */
@Component
public final class StructuredProposalHttpMessageConverter extends AbstractHttpMessageConverter<StructuredProposalBody> {
    private final ObjectReader reader;

    public StructuredProposalHttpMessageConverter(JsonMapper json) {
        super(MediaType.APPLICATION_JSON, new MediaType("application", "*+json"));
        reader = json.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .with(JsonNodeFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    }

    @Override protected boolean supports(Class<?> type) { return type == StructuredProposalBody.class; }
    @Override public boolean canWrite(Class<?> type, MediaType mediaType) { return false; }

    @Override protected StructuredProposalBody readInternal(Class<? extends StructuredProposalBody> type,
            HttpInputMessage input) throws IOException {
        try {
            return new StructuredProposalBody(reader.readTree(input.getBody()));
        } catch (JacksonException invalid) {
            throw new HttpMessageNotReadableException("Invalid structured proposal JSON", invalid, input);
        }
    }

    @Override protected void writeInternal(StructuredProposalBody body, HttpOutputMessage output) {
        throw new UnsupportedOperationException("Structured proposal binding is read-only");
    }
}
