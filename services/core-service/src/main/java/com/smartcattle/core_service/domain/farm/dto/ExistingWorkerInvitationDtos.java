package com.smartcattle.core_service.domain.farm.dto;

import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.EmploymentType;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.annotation.JsonDeserialize;

public final class ExistingWorkerInvitationDtos {
    private ExistingWorkerInvitationDtos() { }
    public enum Channel { EMAIL, CODE }
    public enum Intent { JOIN, REHIRE }

    @JsonDeserialize(using = IssueDeserializer.class)
    public record Issue(@NotNull Channel channel, @NotNull Intent intent,
                        @Email @Size(max = 150) String email, @Size(max = 50) String username,
                        UUID membershipId, Long expectedVersion, @Size(max = 500) String reason,
                        @Size(max = 150) String farmDisplayName, EmploymentType employmentType,
                        LocalDate startDate, LocalDate endDate, @Size(max = 50) List<@NotNull UUID> barnIds) {
        @Override public String toString() { return "ExistingWorkerInvitationIssue[redacted]"; }
    }

    @JsonDeserialize(using = AcceptDeserializer.class)
    public record Accept(@Size(max = 256) String token, @Size(max = 20) String code) {
        @Override public String toString() { return "ExistingWorkerInvitationAccept[redacted]"; }
    }

    /** Code is shown only on initial issuance, never persisted as plaintext or returned on receipt replay. */
    public record Issued(UUID id, Channel channel, Instant expiresAt, String code) {
        @Override public String toString() { return "ExistingWorkerInvitationIssued[id=" + id + ", redacted]"; }
    }
    public record Accepted(UUID farmId, UUID membershipId) { }
    /** Same public shape for real and decoy targets; never a source of invitation capabilities. */
    public record Outgoing(UUID id, Channel channel, String status, Instant expiresAt) { }
    public record Employment(String farmDisplayName, EmploymentType employmentType, LocalDate startDate,
                             LocalDate endDate, List<UUID> barnIds) { }
    public record Inbox(UUID id, UUID farmId, String farmName, Channel channel, Intent intent, Instant expiresAt,
                        Employment employment) { }

    public static final class IssueDeserializer extends ValueDeserializer<Issue> {
        private static final Set<String> KEYS = Set.of("channel", "intent", "email", "username", "membershipId",
                "expectedVersion", "reason", "farmDisplayName", "employmentType", "startDate", "endDate", "barnIds");
        @Override public Issue deserialize(JsonParser parser, DeserializationContext context) {
            Map<String, Object> f = fields(parser, KEYS);
            try {
                return new Issue(enumeration(f, "channel", Channel.class), enumeration(f, "intent", Intent.class),
                        text(f, "email"), text(f, "username"), uuid(text(f, "membershipId")),
                        (Long) f.get("expectedVersion"), text(f, "reason"), text(f, "farmDisplayName"),
                        enumeration(f, "employmentType", EmploymentType.class), date(text(f, "startDate")),
                        date(text(f, "endDate")), barnIds(f.get("barnIds")));
            } catch (RuntimeException malformed) { throw invalid(); }
        }
    }

    public static final class AcceptDeserializer extends ValueDeserializer<Accept> {
        @Override public Accept deserialize(JsonParser parser, DeserializationContext context) {
            var f = fields(parser, Set.of("token", "code"));
            return new Accept(text(f, "token"), text(f, "code"));
        }
    }

    private static Map<String, Object> fields(JsonParser parser, Set<String> allowed) {
        if (!parser.hasToken(JsonToken.START_OBJECT)) throw invalid();
        Map<String, Object> fields = new HashMap<>();
        while (parser.nextToken() != JsonToken.END_OBJECT) {
            if (!parser.hasToken(JsonToken.PROPERTY_NAME)) throw invalid();
            String key = parser.currentName();
            if (!allowed.contains(key) || fields.containsKey(key)) throw invalid();
            JsonToken token = parser.nextToken();
            Object value;
            if (token == JsonToken.VALUE_NULL) value = null;
            else if (key.equals("expectedVersion") && token == JsonToken.VALUE_NUMBER_INT) value = parser.getLongValue();
            else if (key.equals("barnIds") && token == JsonToken.START_ARRAY) {
                List<String> ids = new ArrayList<>();
                while (parser.nextToken() != JsonToken.END_ARRAY) {
                    if (!parser.hasToken(JsonToken.VALUE_STRING) || ids.size() >= 50) throw invalid();
                    ids.add(parser.getString());
                }
                value = ids;
            } else if (!Set.of("expectedVersion", "barnIds").contains(key) && token == JsonToken.VALUE_STRING)
                value = parser.getString();
            else throw invalid();
            fields.put(key, value);
        }
        return fields;
    }

    @SuppressWarnings("unchecked")
    private static List<UUID> barnIds(Object value) {
        return value == null ? List.of() : ((List<String>) value).stream().map(UUID::fromString).toList();
    }
    private static String text(Map<String, Object> fields, String key) { return (String) fields.get(key); }
    private static UUID uuid(String value) { return value == null ? null : UUID.fromString(value); }
    private static LocalDate date(String value) { return value == null ? null : LocalDate.parse(value); }
    private static <E extends Enum<E>> E enumeration(Map<String, Object> fields, String key, Class<E> type) {
        String value = text(fields, key); return value == null ? null : Enum.valueOf(type, value);
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("Invalid membership invitation payload"); }
}
