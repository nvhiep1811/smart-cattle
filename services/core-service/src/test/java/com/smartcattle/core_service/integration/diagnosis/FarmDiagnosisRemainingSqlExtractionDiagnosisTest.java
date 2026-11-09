package com.smartcattle.core_service.integration.diagnosis;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.api.AuthenticationOrigin;
import com.smartcattle.core_service.domain.auth.repository.AuthenticationOriginRepository;
import com.smartcattle.core_service.domain.auth.service.AuthenticatedSessionOriginService;
import com.smartcattle.core_service.domain.farm.api.MembershipSessionAccess;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisDtos.PreviewResponse;
import com.smartcattle.core_service.domain.diagnosis.cleanup.DiagnosisImageCleanupRepository;
import com.smartcattle.core_service.domain.diagnosis.image.DiagnosisImageReadRepository;
import com.smartcattle.core_service.domain.diagnosis.image.DiagnosisImageReadService;
import com.smartcattle.core_service.domain.diagnosis.workflow.DiagnosisPersistenceQueryRepository;
import com.smartcattle.core_service.domain.diagnosis.workflow.DiagnosisPersistenceService;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisPreview;
import com.smartcattle.core_service.domain.diagnosis.workflow.DiagnosisPreviewRepository;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisRecord;
import com.smartcattle.core_service.domain.diagnosis.workflow.DiagnosisRecordRepository;
import com.smartcattle.core_service.domain.subscription.usage.AiAdmissionHandle;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiCompletion;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiMeter;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageService;
import com.smartcattle.core_service.integration.ai.VisionResult;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Real service decisions, SQL query repositories, row mapping and preview atomic writes. */
class FarmDiagnosisRemainingSqlExtractionDiagnosisTest {
    private static final UUID FARM = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID ACTOR = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final UUID CATTLE = UUID.fromString("00000000-0000-0000-0000-000000000003");
    private static final UUID PREVIEW = UUID.fromString("00000000-0000-0000-0000-000000000004");
    private static final UUID ATTEMPT = UUID.fromString("00000000-0000-0000-0000-000000000005");
    private static final Instant NOW = Instant.parse("2026-10-13T00:00:00Z");
    private static final String FARM_LOCK = "SELECT id FROM farms WHERE id=? FOR UPDATE";
    private static final String ACTOR_LOCK = "SELECT id FROM users WHERE id=? FOR SHARE";
    private static final String MEMBER_LOCK = "SELECT id FROM farm_memberships WHERE farm_id=? AND user_id=? FOR SHARE";
    private static final String AUTHORITY_SQL = """
            SELECT EXISTS(SELECT 1 FROM farm_memberships m JOIN farms f ON f.id=m.farm_id
                JOIN users u ON u.id=m.user_id
                WHERE m.farm_id=? AND m.user_id=? AND m.status='ACTIVE' AND f.status='ACTIVE' AND u.enabled=true)
            """;
    private static final String CATTLE_LOCK = """
            SELECT id FROM cattle WHERE farm_id=? AND id=? AND status='ACTIVE' AND deleted_at IS NULL FOR SHARE
            """;
    private static final String METERED_CATTLE_LOCK = """
            SELECT id FROM cattle WHERE farm_id=? AND id=? AND status='ACTIVE' AND deleted_at IS NULL
            FOR SHARE
            """;
    private static final String IMAGE_SQL = """
            SELECT d.image_object_key,d.media_type FROM diagnosis_records d
            JOIN farms f ON f.id=d.farm_id JOIN farm_memberships m ON m.farm_id=f.id AND m.user_id=?
            JOIN users u ON u.id=m.user_id
            WHERE d.farm_id=? AND d.id=? AND m.status='ACTIVE' AND f.status='ACTIVE' AND u.enabled=true
                AND m.farm_role IN ('FARM_OWNER','FIELD_WORKER')
                AND u.token_version=?
                AND (m.required_after_authentication_generation IS NULL OR m.required_after_authentication_generation<?)
            """;
    private static final String CAS_SQL = """
            UPDATE diagnosis_previews SET state=?,version=?,attempt_token=?,lease_expires_at=?,diagnosis_id=?
            WHERE id=? AND farm_id=? AND created_by=? AND version=? AND state=?
                AND attempt_token IS NOT DISTINCT FROM ? AND storage_state=?
            """;
    private static final String READY_SQL = """
            UPDATE diagnosis_previews SET storage_state=?,storage_lease_expires_at=NULL,next_cleanup_at=?,
                cleanup_attempt_count=?,version=?
            WHERE id=? AND farm_id=? AND created_by=? AND version=? AND state='PENDING_SAVE'
                AND storage_state='UPLOADING' AND storage_lease_expires_at>?
            """;
    private static final String CLEANUP_SQL = """
            INSERT INTO diagnosis_image_cleanup_tasks(object_key, created_at, next_attempt_at, attempt_count)
            VALUES (?, ?, ?, 0)
            ON CONFLICT (object_key) DO NOTHING
            """;
    private static final VisionResult RESULT = new VisionResult(VisionResult.Label.LSD, 87.5,
            "test", "LSD", "Preliminary label", false, 12.5, "Not a clinical diagnosis");
    private final RecordingJdbc jdbc = new RecordingJdbc();
    private final DiagnosisPreviewRepository previews = spy(new DiagnosisPreviewRepository(jdbc, new ObjectMapper()));
    private final DiagnosisRecordRepository records = mock(DiagnosisRecordRepository.class);
    private final AiUsageService usage = mock(AiUsageService.class);

    @AfterEach void clearAuthentication() { SecurityContextHolder.clearContext(); }

    @Test void imageGrantAndRecheckPinTheOriginallyAuthenticatedTokenVersion() {
        User actor = User.builder().id(ACTOR).tokenVersion(7L).build();
        var authentication = new UsernamePasswordAuthenticationToken(actor, "unused", List.of());
        authentication.setDetails(new AuthenticationOrigin(ACTOR, 7L, 3L));
        SecurityContextHolder.getContext().setAuthentication(authentication);
        jdbc.images = List.of(new ImageRow("key", "image/png"));

        var target = reads().authorize(FARM, PREVIEW);
        actor.setTokenVersion(8L);
        reads().recheck(target);

        assertThat(jdbc.calls).containsExactly(call(IMAGE_SQL, ACTOR, FARM, PREVIEW, 7L, 3L),
                call(IMAGE_SQL, ACTOR, FARM, PREVIEW, 7L, 3L));
    }

    @Test void imageGrantKeepsTenantActorParametersRolePredicateAndPositionalRowMapping() {
        authenticate();
        jdbc.images = List.of(new ImageRow("first-key", "image/png"), new ImageRow("second-key", "image/jpeg"));
        var target = reads().authorize(FARM, PREVIEW);
        assertThat(target).isEqualTo(new DiagnosisImageReadService.ReadTarget(ACTOR, FARM, PREVIEW, "first-key", "image/png", 0L, 0L));
        assertThat(jdbc.calls).containsExactly(call(IMAGE_SQL, ACTOR, FARM, PREVIEW, 0L, 0L));
        reads().recheck(target);
        assertThat(jdbc.calls).containsExactly(call(IMAGE_SQL, ACTOR, FARM, PREVIEW, 0L, 0L), call(IMAGE_SQL, ACTOR, FARM, PREVIEW, 0L, 0L));
    }

    @Test void imageRecheckRejectsRevocationAndChangedImageOrMediaType() {
        authenticate();
        jdbc.images = List.of(new ImageRow("key", "image/png"));
        var target = reads().authorize(FARM, PREVIEW);
        jdbc.images = List.of();
        assertForbidden(() -> reads().recheck(target));
        jdbc.images = List.of(new ImageRow("changed-key", "image/png"));
        assertForbidden(() -> reads().recheck(target));
        jdbc.images = List.of(new ImageRow("key", "image/jpeg"));
        assertForbidden(() -> reads().recheck(target));
        assertThat(jdbc.calls).hasSize(4);
    }

    @Test void missingAuthenticationAndMissingFarmNeverQueryStorageGrant() {
        assertThatThrownBy(() -> reads().authorize(null, PREVIEW)).isInstanceOf(AppException.class)
                .satisfies(error -> assertThat(((AppException) error).getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
        assertThatThrownBy(() -> reads().authorize(FARM, PREVIEW)).isInstanceOf(AppException.class)
                .satisfies(error -> assertThat(((AppException) error).getErrorCode()).isEqualTo(ErrorCode.UNAUTHORIZED));
        assertThat(jdbc.calls).isEmpty();
    }

    @Test void saveLocksAuthorityBeforePreviewAndCattleThenPersistsCleanupBeforeAtomicTransition() {
        DiagnosisPreview before = saving();
        DiagnosisPreview after = before.complete(ATTEMPT, NOW.plusSeconds(2));
        DiagnosisRecord normalized = record(after, NOW.plusSeconds(3));
        lockedPreview(before);
        when(records.insert(FARM, after, "permanent-key", NOW, NOW.plusSeconds(2))).thenAnswer(invocation -> {
            jdbc.events.add("history"); return normalized;
        });

        var response = persistence(Clock.fixed(NOW.plusSeconds(2), ZoneOffset.UTC))
                .finalizeSave(FARM, ACTOR, PREVIEW, ATTEMPT, "permanent-key", NOW.plusSeconds(2));

        assertThat(response).isEqualTo(normalized.response());
        assertThat(jdbc.calls).containsExactly(call(FARM_LOCK, FARM), call(ACTOR_LOCK, ACTOR),
                call(MEMBER_LOCK, FARM, ACTOR), call(AUTHORITY_SQL, FARM, ACTOR), call(CATTLE_LOCK, FARM, CATTLE),
                call(CLEANUP_SQL, before.imageObjectKey(), Timestamp.from(NOW.plusSeconds(2)), Timestamp.from(NOW.plusSeconds(2))),
                call(CAS_SQL, "SAVED", 2L, ATTEMPT, null, PREVIEW, PREVIEW, FARM, ACTOR, 1L, "SAVING", ATTEMPT, "READY"));
        assertThat(jdbc.events).containsExactly(FARM_LOCK, ACTOR_LOCK, MEMBER_LOCK, AUTHORITY_SQL,
                "preview", CATTLE_LOCK, "history", CLEANUP_SQL, CAS_SQL);
        verifyNoInteractions(usage);
    }

    @Test void savedReplayRechecksAuthorityButNeverLocksCattleOrRepeatsHistoryCleanupOrCas() {
        DiagnosisPreview saved = saving().complete(ATTEMPT, NOW.plusSeconds(2));
        DiagnosisRecord existing = record(saved, NOW.plusSeconds(3));
        lockedPreview(saved);
        when(records.find(FARM, PREVIEW)).thenReturn(Optional.of(existing));
        assertThat(persistence(Clock.fixed(NOW, ZoneOffset.UTC))
                .finalizeSave(FARM, ACTOR, PREVIEW, UUID.randomUUID(), "unused", NOW.plusSeconds(10)))
                .isEqualTo(existing.response());
        assertThat(jdbc.calls).containsExactly(call(FARM_LOCK, FARM), call(ACTOR_LOCK, ACTOR),
                call(MEMBER_LOCK, FARM, ACTOR), call(AUTHORITY_SQL, FARM, ACTOR));
    }

    @Test void missingFarmStopsBeforeUserMembershipAndPreviewLocks() {
        jdbc.missingSql = FARM_LOCK;
        assertForbidden(() -> persistence(Clock.fixed(NOW, ZoneOffset.UTC))
                .finalizeSave(FARM, ACTOR, PREVIEW, ATTEMPT, "key", NOW));
        assertThat(jdbc.calls).containsExactly(call(FARM_LOCK, FARM));
        verifyNoInteractions(previews, records, usage);
    }

    @Test void missingActorStopsBeforeMembershipAndPreviewLocks() {
        jdbc.missingSql = ACTOR_LOCK;
        assertForbidden(() -> persistence(Clock.fixed(NOW, ZoneOffset.UTC))
                .finalizeSave(FARM, ACTOR, PREVIEW, ATTEMPT, "key", NOW));
        assertThat(jdbc.calls).containsExactly(call(FARM_LOCK, FARM), call(ACTOR_LOCK, ACTOR));
        verifyNoInteractions(previews, records, usage);
    }

    @Test void revokedMembershipAfterLocksDeniesEvenSavedReplayWithoutCleanup() {
        jdbc.allowed = false;
        assertForbidden(() -> persistence(Clock.fixed(NOW, ZoneOffset.UTC))
                .finalizeSave(FARM, ACTOR, PREVIEW, ATTEMPT, "key", NOW));
        assertThat(jdbc.calls).containsExactly(call(FARM_LOCK, FARM), call(ACTOR_LOCK, ACTOR),
                call(MEMBER_LOCK, FARM, ACTOR), call(AUTHORITY_SQL, FARM, ACTOR));
        verifyNoInteractions(previews, records, usage);
    }

    @Test void inactiveCattlePreventsRecordAndCleanupWrites() {
        lockedPreview(saving());
        jdbc.missingSql = CATTLE_LOCK;
        assertConflict(() -> persistence(Clock.fixed(NOW, ZoneOffset.UTC))
                .finalizeSave(FARM, ACTOR, PREVIEW, ATTEMPT, "key", NOW.plusSeconds(2)));
        assertThat(jdbc.calls).hasSize(5).last().isEqualTo(call(CATTLE_LOCK, FARM, CATTLE));
        verifyNoInteractions(records);
    }

    @Test void failedCasStillOccursAfterDurableCleanupEnqueueAndReturnsConflict() {
        DiagnosisPreview before = saving();
        DiagnosisPreview after = before.complete(ATTEMPT, NOW.plusSeconds(2));
        lockedPreview(before);
        when(records.insert(FARM, after, "key", NOW, NOW.plusSeconds(2))).thenReturn(record(after, NOW));
        jdbc.updatedRows = 0;
        assertConflict(() -> persistence(Clock.fixed(NOW.plusSeconds(2), ZoneOffset.UTC))
                .finalizeSave(FARM, ACTOR, PREVIEW, ATTEMPT, "key", NOW.plusSeconds(2)));
        assertThat(jdbc.events).endsWith(CATTLE_LOCK, CLEANUP_SQL, CAS_SQL);
    }

    @Test void meteredPreviewLocksCattleBeforeReadingClockAndKeepsReadyAtomicPredicate() {
        DiagnosisPreview upload = uploading();
        lockedPreview(upload);
        AiAdmissionHandle handle = handle();
        completeWriter();
        Clock clock = mock(Clock.class);
        when(clock.instant()).thenAnswer(invocation -> { jdbc.events.add("clock"); return NOW.plusSeconds(2); });
        var response = persistence(clock).finalizeMeteredPreview(handle, PREVIEW, NOW);
        assertThat(response).isEqualTo(new PreviewResponse(PREVIEW, CATTLE, RESULT, NOW, NOW.plusSeconds(600), true));
        assertThat(jdbc.calls).containsExactly(call(METERED_CATTLE_LOCK, FARM, CATTLE),
                call(READY_SQL, "READY", Timestamp.from(NOW.plusSeconds(600)), 0, 1L,
                        PREVIEW, FARM, ACTOR, 0L, Timestamp.from(NOW.plusSeconds(2))));
        assertThat(jdbc.events).containsExactly("preview", METERED_CATTLE_LOCK, "clock", READY_SQL);
        verifyNoInteractions(records);
    }

    @Test void meteredPreviewRejectsLeaseExpiredDuringLockWaitWithoutReadyWrite() {
        lockedPreview(uploading());
        completeWriter();
        assertConflict(() -> persistence(Clock.fixed(NOW.plusSeconds(30), ZoneOffset.UTC))
                .finalizeMeteredPreview(handle(), PREVIEW, NOW));
        assertThat(jdbc.calls).containsExactly(call(METERED_CATTLE_LOCK, FARM, CATTLE));
    }

    @Test void saveTransactionRemainsOnServiceButNoImageOrMeteredBoundarySpansStorageIo() throws Exception {
        assertThat(DiagnosisPersistenceService.class.getMethod("finalizeSave", UUID.class, UUID.class, UUID.class,
                UUID.class, String.class, Instant.class).getAnnotation(Transactional.class)).isNotNull();
        assertThat(DiagnosisPersistenceService.class.getMethod("finalizeMeteredPreview", AiAdmissionHandle.class,
                UUID.class, Instant.class).getAnnotation(Transactional.class)).isNull();
        assertThat(DiagnosisImageReadService.class.getAnnotation(Transactional.class)).isNull();
    }

    private void lockedPreview(DiagnosisPreview preview) {
        doReturn(Optional.of(preview)).when(previews).findForUpdate(FARM, ACTOR, PREVIEW);
        when(previews.findForUpdate(FARM, ACTOR, PREVIEW)).thenAnswer(invocation -> {
            jdbc.events.add("preview"); return Optional.of(preview);
        });
    }

    private void completeWriter() {
        when(usage.complete(any(AiAdmissionHandle.class), any())).thenAnswer(invocation -> {
            Supplier<AiCompletion<PreviewResponse>> writer = invocation.getArgument(1);
            return writer.get().response();
        });
    }

    private AiAdmissionHandle handle() {
        AiAdmissionHandle handle = mock(AiAdmissionHandle.class);
        when(handle.meter()).thenReturn(AiMeter.VISION);
        when(handle.operationId()).thenReturn(PREVIEW);
        when(handle.farmId()).thenReturn(FARM);
        when(handle.actorId()).thenReturn(ACTOR);
        return handle;
    }

    private DiagnosisImageReadService reads() {
        return new DiagnosisImageReadService(new DiagnosisImageReadRepository(jdbc),
                new AuthenticatedSessionOriginService(new AuthenticationOriginRepository(jdbc)));
    }

    private DiagnosisPersistenceService persistence(Clock clock) {
        return new DiagnosisPersistenceService(new DiagnosisPersistenceQueryRepository(jdbc), previews, records,
                new DiagnosisImageCleanupRepository(jdbc), usage, clock, mock(MembershipSessionAccess.class));
    }

    private DiagnosisPreview saving() {
        return DiagnosisPreview.create(PREVIEW, FARM, CATTLE, ACTOR, RESULT, "a".repeat(64), "image/png", null,
                NOW, Duration.ofMinutes(10)).reserve(FARM, ACTOR, ATTEMPT, NOW.plusSeconds(1), Duration.ofSeconds(30));
    }

    private DiagnosisPreview uploading() {
        return DiagnosisPreview.createUploadingWithKey(PREVIEW, FARM, CATTLE, ACTOR, RESULT, "a".repeat(64), "image/png",
                "farms/" + FARM + "/diagnosis-previews/" + PREVIEW + "/" + "a".repeat(64) + ".png", null,
                NOW, Duration.ofMinutes(10), Duration.ofSeconds(30));
    }

    private DiagnosisRecord record(DiagnosisPreview preview, Instant createdAt) {
        return new DiagnosisRecord(PREVIEW, FARM, CATTLE, PREVIEW, ACTOR, "permanent-key", "image/png", RESULT, NOW, createdAt);
    }

    private void authenticate() {
        User actor = User.builder().id(ACTOR).build();
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(actor, "unused", List.of()));
    }

    private void assertForbidden(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOf(AppException.class)
                .satisfies(error -> assertThat(((AppException) error).getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
    }

    private void assertConflict(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOf(AppException.class)
                .satisfies(error -> assertThat(((AppException) error).getErrorCode()).isEqualTo(ErrorCode.CONFLICT));
    }

    private static SqlCall call(String sql, Object... args) { return new SqlCall(sql, Arrays.asList(args)); }
    private record SqlCall(String sql, List<Object> args) { }
    private record ImageRow(String key, String mediaType) { }

    private static class RecordingJdbc extends JdbcTemplate {
        final List<SqlCall> calls = new ArrayList<>();
        final List<String> events = new ArrayList<>();
        List<ImageRow> images = List.of();
        String missingSql;
        Boolean allowed = true;
        int updatedRows = 1;
        @Override public <T> List<T> queryForList(String sql, Class<T> type, Object... args) {
            recordCall(sql, args);
            return sql.equals(missingSql) ? List.of() : List.of(type.cast(args[0]));
        }
        @Override public <T> T queryForObject(String sql, Class<T> type, Object... args) {
            recordCall(sql, args); return type.cast(allowed);
        }
        @Override public <T> List<T> query(String sql, RowMapper<T> mapper, Object... args) {
            recordCall(sql, args);
            List<T> mapped = new ArrayList<>();
            try {
                for (int index = 0; index < images.size(); index++) {
                    ResultSet row = mock(ResultSet.class);
                    when(row.getString(1)).thenReturn(images.get(index).key());
                    when(row.getString(2)).thenReturn(images.get(index).mediaType());
                    mapped.add(mapper.mapRow(row, index));
                }
            } catch (SQLException error) { throw new AssertionError(error); }
            return mapped;
        }
        @Override public int update(String sql, Object... args) { recordCall(sql, args); return updatedRows; }
        private void recordCall(String sql, Object[] args) {
            calls.add(FarmDiagnosisRemainingSqlExtractionDiagnosisTest.call(sql, args));
            events.add(sql);
        }
    }
}
