package com.smartcattle.core_service.domain.agent.advice;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.agent.api.AgentAdviceDtos.AdviceData;
import com.smartcattle.core_service.domain.agent.advice.AgentAdviceSourceRepository.Actor;
import com.smartcattle.core_service.domain.agent.api.AgentAdviceDtos.ContextStatus;
import com.smartcattle.core_service.domain.business_tool.api.SourceRef;
import com.smartcattle.core_service.domain.business_tool.read.ToolQueryPolicy;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.Message;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ReplyKind;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.util.Comparator;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Current visibility only; never fetch business values or invoke a mutating read tool. */
@Service
@RequiredArgsConstructor
public class AgentAdviceSourcePolicy {
    private static final JsonMapper JSON = JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
    private static final Set<String> OWNER_TOOLS = Set.of("finance.summary", "growth.report", "herd.report",
            "health.report", "feeding.report", "sale.plan.list", "sale.plan.get", "sale.transaction.list", "sale.transaction.get", "work.availability");
    private static final Set<String> LIMITATIONS = Set.of("REFERENCE_ONLY", "USER_INPUT_UNVERIFIED", "DATA_TRUNCATED",
            "NO_RECORDED_DATA", "GENERATION_UNAVAILABLE", "VISION_PRELIMINARY", "CONFIDENCE_NOT_CLINICAL",
            "VISION_NEEDS_REVIEW", "VISION_NOT_ASSESSED");
    private final AgentAdviceSourceRepository repository;

    public AdviceData decode(Object stored) {
        try {
            if (stored == null || JSON.writeValueAsBytes(stored).length > 30000) throw forbidden();
            AdviceData data = stored instanceof AdviceData a ? a : JSON.convertValue(stored, AdviceData.class);
            if (data.generation() == null || data.contextStatus() == null || !Set.of("vi", "en").contains(data.locale())
                    || data.facts().size() > 30 || data.limitations().size() > 10
                    || !LIMITATIONS.containsAll(data.limitations()) || !data.limitations().contains("REFERENCE_ONLY")
                    || data.facts().stream().map(f -> f.id()).distinct().count() != data.facts().size()) throw forbidden();
            if (data.contextStatus() == ContextStatus.GENERAL) {
                if (data.contextTool() != null || data.groundedAt() != null || !data.facts().isEmpty()) throw forbidden();
            } else {
                requireTool(data.contextTool());
                if (data.groundedAt() == null || data.contextStatus() == ContextStatus.NO_DATA && !data.facts().isEmpty()
                        || data.contextStatus() == ContextStatus.RECORDED && data.facts().isEmpty()) throw forbidden();
            }
            return data;
        } catch (AppException e) { throw e; }
        catch (RuntimeException malformed) { throw forbidden(); }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED, timeout = 30)
    public void requireActor(UUID farm, UUID actor, String tool) { authorize(farm, actor, tool); }

    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED, timeout = 30)
    public void requireVisible(UUID farm, UUID actor, AdviceData data, List<SourceRef> sources) { check(farm, actor, data, sources); }

    @Transactional(propagation = Propagation.MANDATORY)
    public void requireVisibleInTransaction(UUID farm, UUID actor, AdviceData data, List<SourceRef> sources) { check(farm, actor, data, sources); }

    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED, timeout = 30)
    public void requireReadVisible(UUID farm, UUID actor, String tool, Object data, List<SourceRef> sources) {
        requireTool(tool);
        checkSources(farm, actor, tool, readSources(tool, data, sources));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void requireReadVisibleInTransaction(UUID farm, UUID actor, String tool, Object data, List<SourceRef> sources) {
        requireTool(tool);
        checkSources(farm, actor, tool, readSources(tool, data, sources));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED, timeout = 30)
    public void requireHistoryVisible(UUID farm, UUID actor, List<Message> messages) {
        // All protected snapshots share one grant, including cattle reads saved before reply_kind.
        // Acquire the farm lock before source locks and hold it until every check finishes.
        if (messages.stream().noneMatch(m -> isReadSnapshot(m) || m.kind() == ReplyKind.ADVICE && m.data() != null)) return;
        authorize(farm, actor, null);
        for (Message message : messages) {
            if (isReadSnapshot(message))
                requireReadVisibleInTransaction(farm, actor, message.toolName(), message.data(), message.sources());
            else if (message.kind() == ReplyKind.ADVICE && message.data() != null)
                check(farm, actor, decode(message.data()), message.sources());
        }
    }

    private static boolean isReadSnapshot(Message message) {
        return message.kind() == ReplyKind.READ
                || message.kind() == null && message.toolName() != null && message.data() != null;
    }

    /** Older cattle snapshots predate source references; recover IDs from the saved payload, never redispatch. */
    private List<SourceRef> readSources(String tool, Object data, List<SourceRef> sources) {
        if (!Set.of("cattle.get", "cattle.list", "cattle.growth").contains(tool)) return sources;
        try {
            var tree = JSON.valueToTree(data);
            List<SourceRef> derived = new ArrayList<>();
            if ("cattle.get".equals(tool)) {
                derived.add(new SourceRef("CATTLE", UUID.fromString(tree.path("id").asString())));
            } else {
                var items = tree.path("items");
                if (!items.isArray() || items.size() > 10) throw forbidden();
                String type = "cattle.growth".equals(tool) ? "GROWTH_RECORD" : "CATTLE";
                for (var item : items) derived.add(new SourceRef(type, UUID.fromString(item.path("id").asString())));
            }
            if (sources != null && !sources.isEmpty() && !new HashSet<>(sources).equals(new HashSet<>(derived)))
                throw forbidden();
            return derived;
        } catch (AppException exception) { throw exception; }
        catch (RuntimeException malformed) { throw forbidden(); }
    }

    private void check(UUID farm, UUID actor, AdviceData snapshot, List<SourceRef> sources) {
        AdviceData data = decode(snapshot);
        if (sources == null || sources.size() > 10 || sources.stream().anyMatch(s -> s == null || s.resourceId() == null || s.resourceType() == null)
                || new HashSet<>(sources).size() != sources.size()) throw forbidden();
        Set<SourceRef> cited = new HashSet<>();
        for (var fact : data.facts()) {
            if (fact.source() == null) throw forbidden();
            cited.add(fact.source());
        }
        if (!cited.equals(new HashSet<>(sources))) throw forbidden();
        checkSources(farm, actor, data.contextTool(), sources);
    }

    private void checkSources(UUID farm, UUID actor, String tool, List<SourceRef> sources) {
        if (sources == null || sources.size() > 10 || sources.stream().anyMatch(s -> s == null || s.resourceId() == null || s.resourceType() == null)
                || new HashSet<>(sources).size() != sources.size()) throw forbidden();
        Actor current = authorize(farm, actor, tool);
        for (SourceRef source : sources.stream().sorted(Comparator.comparing(SourceRef::resourceType)
                .thenComparing(SourceRef::resourceId)).toList()) {
            repository.requireSource(farm, actor, tool, source, current);
        }
    }

    private Actor authorize(UUID farm, UUID actor, String tool) {
        if (farm == null || actor == null) throw forbidden();
        if (tool != null) requireTool(tool);
        Actor current = repository.lockActor(farm, actor);
        if (tool != null && OWNER_TOOLS.contains(tool) && !current.owner()) throw forbidden();
        return current;
    }

    private static void requireTool(String tool) {
        if (!ToolQueryPolicy.supports(tool)) throw forbidden();
    }
    private static AppException forbidden() { return new AppException(ErrorCode.FORBIDDEN); }
}
