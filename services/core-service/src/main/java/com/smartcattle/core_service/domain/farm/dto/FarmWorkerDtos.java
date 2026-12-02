package com.smartcattle.core_service.domain.farm.dto;

import com.smartcattle.core_service.domain.farm.entity.FarmMembership;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.auth.dto.UpdateProfileRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Past;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.annotation.JsonDeserialize;

public final class FarmWorkerDtos {
    private FarmWorkerDtos() { }

    public enum Gender { MALE, FEMALE, OTHER }
    public enum EmploymentType { PERMANENT, SEASONAL, PROBATION }
    public enum LeaveReason { SEASON_ENDED, CONTRACT_ENDED, RESIGNED, OTHER }
    /** How the worker sets their first password: an emailed link, or a code / QR the owner hands over. */
    public enum Activation { EMAIL, CODE }
    /** Derived from membership status, account activation, the pending invitation and the leaving record. */
    public enum State { ACTIVE, INVITED, INVITE_EXPIRED, SUSPENDED, LEFT }

    /**
     * The login is {@code username}, or the phone number when no username is given. Email is optional; without one
     * the worker is activated by code.
     */
    public record CreateRequest(
            @Size(min = 3, max = 50) String username,
            @Email @Size(max = 150) String email,
            @Size(max = 150) String displayName,
            @Size(max = 20) String phone,
            Gender gender,
            @Past LocalDate birthDate,
            EmploymentType employmentType,
            LocalDate startDate,
            LocalDate endDate,
            @Size(max = 50) List<@NotNull UUID> barnIds,
            @Size(max = 150) String emergencyName,
            @Size(max = 50) String emergencyRelation,
            @Size(max = 20) String emergencyPhone,
            Activation activation) {
        public CreateRequest(String username, String email, String displayName) {
            this(username, email, displayName, null, null, null, null, null, null, null, null, null, null, null);
        }

        public WorkerProfile profile() {
            return new WorkerProfile(displayName, phone, gender, birthDate, employmentType, startDate, endDate,
                    barnIds, emergencyName, emergencyRelation, emergencyPhone);
        }
    }

    /** The field-staff record kept next to the membership; the login and email are not edited here. */
    public record WorkerProfile(
            @Size(max = 150) String displayName,
            @Size(max = 20) String phone,
            Gender gender,
            @Past LocalDate birthDate,
            EmploymentType employmentType,
            LocalDate startDate,
            LocalDate endDate,
            @Size(max = 50) List<@NotNull UUID> barnIds,
            @Size(max = 150) String emergencyName,
            @Size(max = 50) String emergencyRelation,
            @Size(max = 20) String emergencyPhone) { }

    public record StatusRequest(@NotNull Boolean active, @NotNull @Min(0) Long expectedVersion) { }

    /**
     * One body for the profile PATCH. {@code farmDisplayName} and {@code expectedVersion} are always required (an
     * omitted alias is not an implicit reset). Any of the field-staff keys turns it into a full profile replace:
     * {@code profile} is then non-null and keys left out are cleared. Without them only the alias changes.
     */
    @JsonDeserialize(using = ProfileRequestDeserializer.class)
    public record ProfileRequest(String farmDisplayName, long expectedVersion, @Valid WorkerProfile profile) {
        public ProfileRequest {
            if (expectedVersion < 0) throw new IllegalArgumentException("expectedVersion must be nonnegative");
            if (farmDisplayName != null) farmDisplayName = new UpdateProfileRequest(farmDisplayName).displayName();
        }

        public ProfileRequest(String farmDisplayName, long expectedVersion) {
            this(farmDisplayName, expectedVersion, null);
        }
    }

    /** Strict: no unknown, duplicate or coerced keys, so malformed JSON cannot clear the alias or touch other fields. */
    public static final class ProfileRequestDeserializer extends ValueDeserializer<ProfileRequest> {
        private static final Set<String> PROFILE_FIELDS = Set.of("phone", "gender", "birthDate",
                "employmentType", "startDate", "endDate", "barnIds", "emergencyName", "emergencyRelation",
                "emergencyPhone");

        @Override public ProfileRequest deserialize(JsonParser parser, DeserializationContext context) {
            if (!parser.hasToken(JsonToken.START_OBJECT)) throw invalid();
            Set<String> seen = new HashSet<>();
            Map<String, Object> profile = new HashMap<>();
            String name = null;
            long version = 0;
            while (parser.nextToken() != JsonToken.END_OBJECT) {
                if (!parser.hasToken(JsonToken.PROPERTY_NAME)) throw invalid();
                String field = parser.currentName();
                if (!seen.add(field)) throw invalid();
                JsonToken token = parser.nextToken();
                switch (field) {
                    case "farmDisplayName" -> name = string(parser, token);
                    case "expectedVersion" -> {
                        if (token != JsonToken.VALUE_NUMBER_INT) throw invalid();
                        version = parser.getLongValue();
                    }
                    case "barnIds" -> profile.put(field, uuids(parser, token));
                    default -> {
                        if (!PROFILE_FIELDS.contains(field)) throw invalid();
                        profile.put(field, string(parser, token));
                    }
                }
            }
            if (!seen.contains("farmDisplayName") || !seen.contains("expectedVersion")) throw invalid();
            return new ProfileRequest(name, version, seen.size() == 2 ? null : profile(profile));
        }

        @Override public ProfileRequest getNullValue(DeserializationContext context) { throw invalid(); }

        @SuppressWarnings("unchecked")
        private static WorkerProfile profile(Map<String, Object> f) {
            try {
                return new WorkerProfile((String) f.get("displayName"), (String) f.get("phone"),
                        value(f, "gender", Gender::valueOf), value(f, "birthDate", LocalDate::parse),
                        value(f, "employmentType", EmploymentType::valueOf), value(f, "startDate", LocalDate::parse),
                        value(f, "endDate", LocalDate::parse), (List<UUID>) f.get("barnIds"),
                        (String) f.get("emergencyName"), (String) f.get("emergencyRelation"),
                        (String) f.get("emergencyPhone"));
            } catch (RuntimeException e) {
                throw invalid();
            }
        }

        private static <T> T value(Map<String, Object> fields, String key, Function<String, T> parse) {
            Object raw = fields.get(key);
            return raw == null ? null : parse.apply((String) raw);
        }

        private static String string(JsonParser parser, JsonToken token) {
            if (token == JsonToken.VALUE_STRING) return parser.getString();
            if (token == JsonToken.VALUE_NULL) return null;
            throw invalid();
        }

        private static List<UUID> uuids(JsonParser parser, JsonToken token) {
            if (token == JsonToken.VALUE_NULL) return null;
            if (token != JsonToken.START_ARRAY) throw invalid();
            List<UUID> ids = new ArrayList<>();
            while (parser.nextToken() != JsonToken.END_ARRAY) {
                if (!parser.hasToken(JsonToken.VALUE_STRING)) throw invalid();
                try { ids.add(UUID.fromString(parser.getString())); }
                catch (IllegalArgumentException e) { throw invalid(); }
            }
            return ids;
        }

        private static IllegalArgumentException invalid() {
            return new IllegalArgumentException("Profile requires farmDisplayName (string or null) and expectedVersion"
                    + " (nonnegative integer), optionally with the field-staff profile keys");
        }
    }

    public record OffboardRequest(@NotNull LocalDate leftOn, @NotNull LeaveReason reason,
                                  @Size(max = 500) String note, UUID handoverMembershipId,
                                  @NotNull @Min(0) Long expectedVersion) { }

    public record VersionRequest(@NotNull @Min(0) Long expectedVersion) { }

    /** Shown once to the owner; only its hash is stored. {@code link} is what the QR code encodes. */
    public record ActivationCode(String code, Instant expiresAt, String link) { }

    /** A one-time code (XXXX-XXXX-XXXX) an activated worker enters in the field app to set a new password. */
    public record PasswordResetCode(String code, Instant expiresAt) { }

    public record ActivationPreviewRequest(@NotBlank @Size(max = 20) String code) { }

    public record ActivationAcceptRequest(@NotBlank @Size(max = 20) String code,
                                          @NotBlank @Size(min = 8, max = 72) String password) { }

    /** What the worker sees before setting a password; {@code employeeCode} is null for workers without a profile. */
    public record ActivationPreview(String farmName, String displayName, String username, String employeeCode,
                                    Instant expiresAt) { }

    public record BarnRef(UUID id, String name) { }

    public record Emergency(String name, String relation, String phone) { }

    public record Invitation(Activation channel, Instant expiresAt) { }

    public record WorkerView(UUID id, UUID farmId, UUID userId, String username, String email,
                             String displayName, FarmRole role, FarmMembership.Status status,
                             boolean invitationPending,
                             long version, Instant createdAt, String farmDisplayName,
                             State state, String employeeCode, String phone, Gender gender, LocalDate birthDate,
                             EmploymentType employmentType, LocalDate startDate, LocalDate endDate,
                             List<BarnRef> barns, Emergency emergency, Invitation invitation,
                             LocalDate leftOn, LeaveReason leaveReason, String leaveNote, Instant lastSyncAt,
                             ActivationCode activationCode) {
        public WorkerView withActivationCode(ActivationCode code) {
            return new WorkerView(id, farmId, userId, username, email, displayName, role, status, invitationPending,
                    version, createdAt, farmDisplayName, state, employeeCode, phone, gender, birthDate, employmentType,
                    startDate, endDate, barns, emergency, invitation, leftOn, leaveReason, leaveNote, lastSyncAt, code);
        }
    }

    public record Device(UUID id, String platform, String appVersion, String status, Instant lastSyncAt) { }

    public record SyncEventView(UUID id, UUID deviceId, String eventKind, String platform,
                                String appVersion, int itemsSent, Instant occurredAt) { }

    public record SyncHistory(Instant lastSyncAt, List<Device> devices, List<SyncEventView> events) { }

    /** Last 7 days of field work, plus what offboarding would have to hand over. */
    public record Summary(int tasksCompleted, int tasksAssigned, int healthRecords, int vaccinations,
                          int openStandaloneTasks, int openScheduledTasks, List<Device> devices) { }
}
