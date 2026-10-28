package com.smartcattle.core_service.domain.business_tool.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.business_tool.api.BusinessActionCommand;
import com.smartcattle.core_service.domain.business_tool.proposal.ActionPayloadCodec;
import com.smartcattle.core_service.domain.business_tool.dto.BusinessToolDtos.Definition;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.ApprovalMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Closed catalog schema + the existing typed parser, without Agent natural-language/source admission. */
@Component @RequiredArgsConstructor
public class BusinessToolProposalInput {
    private final ActionPayloadCodec input;
    private final JsonMapper json;
    public record Parsed(UUID key, BusinessActionCommand command, String fingerprint, ApprovalMode approvalMode) { }
    public Parsed parse(Definition definition, String internalTool, JsonNode body) {
        if (body == null || !body.isObject() || json.writeValueAsBytes(body).length > 8192
                || !(body.propertyNames().equals(Set.of("idempotencyKey", "arguments"))
                    || body.propertyNames().equals(Set.of("idempotencyKey", "arguments", "approvalMode")))) throw invalid();
        ApprovalMode mode = ApprovalMode.SELF;
        if (body.has("approvalMode")) {
            if (!body.path("approvalMode").isString()) throw invalid();
            try { mode = ApprovalMode.valueOf(body.path("approvalMode").asString()); }
            catch (IllegalArgumentException unknownMode) { throw invalid(); }
        }
        UUID key = uuid(body.path("idempotencyKey"));
        var schema = json.readTree(definition.inputSchema());
        if (body.has("approvalMode"))
            validate(body.path("approvalMode"), schema.path("properties").path("approvalMode"), schema, 0, false);
        validate(body.path("arguments"), schema.path("properties").path("arguments"), schema, 0, false);
        var command = input.parseStored(internalTool, normalized(body.path("arguments")));
        // Typed reserialization makes omitted/null optional fields and UUID/time/number spelling canonical.
        var canonical = normalized(json.valueToTree(command.payload()));
        command = input.parseStored(internalTool, canonical);
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            // SELF must remain byte-for-byte compatible with the historical canonical payload hash.
            if (mode == ApprovalMode.OWNER)
                digest.update(("worker-owner-v1\0OWNER\0" + internalTool + "\0").getBytes(StandardCharsets.UTF_8));
            String fingerprint = HexFormat.of().formatHex(digest.digest(json.writeValueAsBytes(canonical)));
            return new Parsed(key, command, fingerprint, mode);
        } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
    public UUID statusId(JsonNode body) {
        if (body == null || !body.isObject() || !body.propertyNames().equals(Set.of("proposalId"))) throw invalid();
        return uuid(body.path("proposalId"));
    }
    private UUID uuid(JsonNode value) {
        if (!value.isString()) throw invalid();
        try {
            var id = UUID.fromString(value.asString());
            if (!id.toString().equalsIgnoreCase(value.asString())) throw invalid();
            return id;
        } catch (IllegalArgumentException invalidUuid) { throw invalid(); }
    }
    private void validate(JsonNode value, JsonNode schema, JsonNode root, int depth, boolean optional) {
        if (depth > 12 || schema.isMissingNode()) throw invalid();
        if (value.isNull() && optional) return;
        if (schema.has("$ref")) {
            String ref = schema.path("$ref").asString();
            if (!ref.startsWith("#/")) throw invalid();
            validate(value, root.at(ref.substring(1)), root, depth + 1, optional); return;
        }
        var type = schema.path("type");
        boolean validType = type.isArray() ? type.valueStream().anyMatch(item -> matches(value, item.asString()))
                : type.isString() ? matches(value, type.asString()) : true;
        if (!validType || value.isNull() && !"null".equals(type.asString()) && !type.isArray()) throw invalid();
        if (schema.has("const") && !schema.get("const").equals(value)) throw invalid();
        if (schema.path("enum").isArray() && schema.path("enum").valueStream().noneMatch(value::equals)) throw invalid();
        if (value.isObject()) {
            var properties = schema.path("properties");
            if (!properties.isObject() || value.propertyNames().stream().anyMatch(name -> !properties.has(name))) throw invalid();
            var required = schema.path("required");
            for (var name : required) if (!value.has(name.asString()) || value.path(name.asString()).isNull()) throw invalid();
            for (var entry : value.properties()) {
                boolean needed = required.valueStream().anyMatch(name -> name.asString().equals(entry.getKey()));
                validate(entry.getValue(), properties.path(entry.getKey()), root, depth + 1, !needed);
            }
        } else if (value.isArray()) {
            if (value.size() > 20 || value.size() < schema.path("minItems").asInt(0)) throw invalid();
            for (var item : value) validate(item, schema.path("items"), root, depth + 1, false);
        } else if (value.isString()) {
            String text = value.asString();
            if (text.indexOf('\0') >= 0 || text.length() > 2000) throw invalid();
            if ("uuid".equals(schema.path("format").asString())) uuid(value);
        }
    }
    private boolean matches(JsonNode value, String type) {
        return switch (type) {
            case "object" -> value.isObject(); case "array" -> value.isArray(); case "string" -> value.isString();
            case "number" -> value.isNumber(); case "integer" -> value.isIntegralNumber();
            case "boolean" -> value.isBoolean(); case "null" -> value.isNull(); default -> false;
        };
    }
    private JsonNode normalized(JsonNode value) {
        if (value.isObject()) {
            var result = json.createObjectNode();
            value.propertyNames().stream().sorted().forEach(name -> result.set(name, normalized(value.get(name)))); return result;
        }
        if (value.isArray()) { var result = json.createArrayNode(); value.forEach(item -> result.add(normalized(item))); return result; }
        if (value.isString()) return json.valueToTree(value.asString().trim());
        if (value.isIntegralNumber()) return value;
        if (value.isNumber()) return json.valueToTree(value.decimalValue().stripTrailingZeros());
        return value;
    }
    private AppException invalid() { return new AppException(ErrorCode.INVALID_INPUT, "Invalid structured proposal arguments"); }
}
