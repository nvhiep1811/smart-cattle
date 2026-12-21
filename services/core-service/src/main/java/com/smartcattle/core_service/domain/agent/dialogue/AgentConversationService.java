package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.domain.cattle.exception.CattleNotFoundException;
import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import com.smartcattle.core_service.domain.agent.planning.AgentReadAnswerComposer;

import com.smartcattle.core_service.domain.agent.advice.AgentAdviceService;
import com.smartcattle.core_service.domain.agent.advice.AgentAdviceSourcePolicy;
import com.smartcattle.core_service.domain.agent.advice.FcrAdvice;
import com.smartcattle.core_service.domain.agent.api.AgentIntent;
import com.smartcattle.core_service.common.i18n.UiLocale;
import org.springframework.context.MessageSource;
import com.smartcattle.core_service.domain.agent.planning.AgentIntentPlanner;

import com.smartcattle.core_service.domain.business_tool.api.BusinessReadOperations;
import com.smartcattle.core_service.domain.agent.api.AgentAdviceDtos.Generation;
import com.smartcattle.core_service.domain.business_tool.read.OperationsReadTools;
import org.springframework.beans.factory.annotation.Autowired;
import com.smartcattle.core_service.domain.business_tool.service.BusinessReadAuthorization;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.domain.farm.entity.FarmMembership;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.farm.spi.FarmSubscriptionAccess;
import com.smartcattle.core_service.domain.agent.dialogue.AgentConversationRepository.StoredConversation;
import com.smartcattle.core_service.domain.agent.dialogue.AgentConversationRepository.StoredMessage;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ConversationTitleRequest;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ConversationSummary;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.Conversation;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.AgentTurn;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.Message;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.MessageRequest;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ReplyKind;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capability;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionFeatureGuard;
import com.smartcattle.core_service.domain.subscription.usage.AiAdmissionHandle;
import com.smartcattle.core_service.domain.subscription.usage.AiRequestFingerprint;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiOperationKind;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiRequest;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Replay;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageService;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.domain.ai_settings.service.AiInvocationCoordinator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;
import tools.jackson.databind.JsonNode;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AgentConversationService {
    private final MessageSource messages;
    private final TenantAccessPolicy access;
    private final AgentConversationRepository conversations;
    private final AgentIntentPlanner planner;
    private final AgentReadTools tools;
    private final BusinessReadAuthorization readAuthorization;
    private final SubscriptionFeatureGuard features;
    private final AiUsageService usage;
    private final AgentMessagePersistence persistence;
    private final AgentUsageFailures failures;
    private final AgentAdviceService advice;
    private final AgentAdviceSourcePolicy adviceSources;
    private final AiInvocationCoordinator invocations;
    private final FarmCommandGuard commandGuard;
    private final FarmSubscriptionAccess farmLifecycle;
    private final AgentReadPresentation readPresentation;
    private final AgentConversationPresentation presentation;
    /** Writes READ answers in the user's words, locked to the tool's values; absent where no gateway is set up. */
    private AgentReadAnswerComposer readAnswers;
    private AgentScopedHerdRead scopedHerd;
    private OperationsReadTools operations;
    private static final DateTimeFormatter WINDOW_TIME = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    @Autowired
    void setScopedReads(AgentScopedHerdRead scopedHerd, OperationsReadTools operations) {
        this.scopedHerd = scopedHerd;
        this.operations = operations;
    }
    /** Optional BOLA-checked active-screen context resolver; absent only in lightweight unit tests without JDBC. */
    private AgentScreenContextResolver screenContexts;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setReadAnswers(AgentReadAnswerComposer readAnswers) {
        this.readAnswers = readAnswers;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setScreenContexts(AgentScreenContextResolver screenContexts) {
        this.screenContexts = screenContexts;
    }

    @Transactional
    public ConversationSummary rename(UUID farmId, UUID id, ConversationTitleRequest request) {
        UUID actor = commandGuard.lock(farmId, false);
        return conversations.rename(farmId, actor, id, AgentConversationTitle.manual(request == null ? null : request.title()));
    }

    @Transactional
    public Conversation create(UUID farmId) {
        UUID actorId = commandGuard.lock(farmId, false);
        farmLifecycle.requireWriteAdmission(farmId);
        features.requireCapability(farmId, Capability.AI_AGENT);
        return conversations.create(farmId, actorId);
    }

    public Conversation get(UUID farmId, UUID id) {
        return get(farmId, id, UiLocale.current());
    }

    public Conversation get(UUID farmId, UUID id, Locale uiLocale) {
        FarmMembership member = membership(farmId);
        UUID actor = member.getUser().getId();
        boolean owner = member.getFarmRole() == FarmRole.FARM_OWNER;
        StoredConversation stored = conversations.getStored(farmId, actor, id);
        adviceSources.requireHistoryVisible(farmId, actor, stored.conversation().messages());
        Locale resolved = uiLocale == null ? UiLocale.current() : UiLocale.bundleLocale(uiLocale);
        List<Message> formatted = stored.messages().stream()
                .map(row -> presentation.presentStored(row, resolved, owner))
                .toList();
        return new Conversation(stored.conversation().id(), stored.conversation().farmId(),
                stored.conversation().createdAt(), stored.conversation().updatedAt(),
                formatted, stored.conversation().title());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResponse<Message> messages(UUID farmId, UUID id, int page, int size) {
        return messages(farmId, id, page, size, UiLocale.current());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResponse<Message> messages(UUID farmId, UUID id, int page, int size, Locale uiLocale) {
        FarmMembership member = membership(farmId);
        UUID actor = member.getUser().getId();
        boolean owner = member.getFarmRole() == FarmRole.FARM_OWNER;
        // Conversation capacity is 100; keep the shared 50-item paging policy unchanged elsewhere.
        if (page < 0 || size < 1 || size > 100) throw new AppException(ErrorCode.INVALID_INPUT);
        conversations.requireOwned(farmId, actor, id);
        List<StoredMessage> rows = conversations.listStoredMessages(farmId, actor, id, size, (long) page * size);
        adviceSources.requireHistoryVisible(farmId, actor, rows.stream().map(StoredMessage::message).toList());
        Locale resolved = uiLocale == null ? UiLocale.current() : UiLocale.bundleLocale(uiLocale);
        List<Message> formatted = rows.stream()
                .map(row -> presentation.presentStored(row, resolved, owner))
                .toList();
        return PageResponse.of(formatted, page, size, conversations.countMessages(farmId, actor, id));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResponse<ConversationSummary> list(UUID farmId, int page, int size) {
        UUID actor = user(farmId);
        PageResponse.validate(page, size);
        return PageResponse.of(conversations.list(farmId, actor, size, (long) page * size), page, size,
                conversations.count(farmId, actor));
    }

    public Message send(UUID farmId, UUID conversationId, MessageRequest request, String requestKey) {
        return send(farmId, conversationId, request, requestKey, UiLocale.current());
    }

    public Message send(UUID farmId, UUID conversationId, MessageRequest request, String requestKey, Locale uiLocale) {
        if (request == null || request.content() == null || request.content().isBlank()
                || request.content().length() > 2000 || request.content().indexOf('\0') >= 0) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid agent message");
        }
        Locale negotiated = uiLocale == null ? UiLocale.current() : UiLocale.bundleLocale(uiLocale);
        String adviceLocale = UiLocale.resolveAdviceLanguage(request.locale(), negotiated);
        String prompt = request.content().strip();
        if (AgentPromptPrivacyPolicy.containsSensitiveData(prompt)) {
            throw new AppException(ErrorCode.INVALID_INPUT,
                    "Do not include credentials or payment details in agent messages");
        }
        FarmMembership membership = membership(farmId);
        UUID userId = membership.getUser().getId();
        boolean owner = membership.getFarmRole() == FarmRole.FARM_OWNER;
        conversations.get(farmId, userId, conversationId);
        List<String> screenContextHints = screenContexts == null
                ? List.of()
                : screenContexts.resolve(farmId, membership.getId(), owner, request.screenContext());
        var admission = usage.admit(new AiRequest(farmId, userId, AiOperationKind.AGENT_MESSAGE,
                conversationId, requestKey, AiRequestFingerprint.agent(AiOperationKind.AGENT_MESSAGE, conversationId, prompt)));
        if (admission instanceof Replay replay) return persistence.replay(farmId, userId, conversationId, replay.result());
        AiAdmissionHandle handle;
        try {
            handle = AgentUsageFailures.accepted(admission);
        } catch (AppException settled) {
            // A replay of a settled not-found only stores the code; give it the same guidance as the first answer.
            if (settled.getErrorCode() != ErrorCode.RESOURCE_NOT_FOUND) throw settled;
            throw new AppException(ErrorCode.RESOURCE_NOT_FOUND, text(negotiated, "agent.reply.not-found"));
        }
        AiFailureEvidence evidence = AiFailureEvidence.NO_DISPATCH;
        boolean plannerFinished = false;
        try {
            conversations.requireRoomForExchange(farmId, userId, conversationId);
            var invocation = invocations.begin(farmId, userId);
            if (!usage.dispatch(handle)) throw new AppException(ErrorCode.AI_REQUEST_EXPIRED);
            var local = AgentLocalRequest.classify(prompt);
            if (local == AgentLocalRequest.FORMULA && !screenContextHints.isEmpty()) local = AgentLocalRequest.OTHER;
            String question = prompt;
            if (local == AgentLocalRequest.OTHER
                    && (screenContextHints.isEmpty() ? AgentAdviceContext.follows(prompt) : FcrAdvice.followUpQuestion(prompt))) {
                var prior = conversations.listStoredMessages(farmId, userId, conversationId, 1, 0);
                if (!prior.isEmpty()) {
                    var answer = prior.getFirst().message();
                    question = AgentAdviceContext.extend(prompt, answer, messages);
                    if (!question.equals(prompt)) adviceSources.requireHistoryVisible(farmId, userId, List.of(answer));
                }
            }
            boolean continuation = !question.equals(prompt);
            List<String> history = continuation || local != AgentLocalRequest.OTHER ? List.of()
                    : conversations.recentUserText(farmId, userId, conversationId).stream()
                    .filter(message -> !AgentPromptPrivacyPolicy.containsSensitiveData(message)).toList();
            invocations.requireCurrent(invocation, null);
            AgentIntent intent;
            if (local == AgentLocalRequest.HELP) {
                intent = new AgentIntent(ReplyKind.CLARIFICATION, "assistant.help", null, null, null, null, null, null);
            } else if (local == AgentLocalRequest.ASSIGNEES) {
                intent = new AgentIntent("work.assignee.list", null, null);
            } else if (AgentTaskAgenda.explicitLookup(prompt)) {
                intent = new AgentIntent("work.list", null, null);
            } else if (continuation || local == AgentLocalRequest.FORMULA) {
                intent = new AgentIntent(ReplyKind.ADVICE, "none", null, null, null, null, null, null);
            } else {
                AgentTurnTelemetry.phase("planning");
                evidence = AiFailureEvidence.UNKNOWN;
                intent = screenContextHints.isEmpty()
                        ? planner.plan(invocation, prompt, history)
                        : planner.plan(invocation, prompt, history, screenContextHints);
                evidence = AiFailureEvidence.COMPLETE_NO_RESULT;
            }
            if (intent == null || intent.kind() == null) {
                throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Agent planner returned no safe intent");
            }
            plannerFinished = true;
            AgentTurnTelemetry.phase("lookup");
            AgentTurn turn;
            if (local == AgentLocalRequest.HELP) {
                turn = new AgentTurn(ReplyKind.CLARIFICATION, intent.toolName(),
                        text(negotiated, owner ? "agent.help.owner" : "agent.help.worker"),
                        null, List.of(), null, negotiated.getLanguage(), null);
            } else if (intent.kind() == ReplyKind.ADVICE) {
                var context = advice.prepare(farmId, userId, intent);
                invocations.requireCurrent(invocation, null);
                evidence = AiFailureEvidence.UNKNOWN;
                AgentTurnTelemetry.phase("advice");
                var result = continuation
                        ? advice.continueGeneral(invocation, question, adviceLocale, context)
                        : advice.generate(invocation, prompt, adviceLocale, context);
                if (result.data().generation() == Generation.FALLBACK) AgentTurnTelemetry.fallback();
                turn = new AgentTurn(ReplyKind.ADVICE, null, result.content(), result.data(), result.sources(),
                        null, adviceLocale, null);
            } else {
                turn = turn(farmId, userId, owner, intent, negotiated, request.wantsActionSuggestion(), prompt, history);
                if (turn.kind() == ReplyKind.READ && readAnswers != null && turn.data() != null
                        && !Integer.valueOf(AgentReadPresentation.COMPOSED_VERSION).equals(turn.presentationVersion())) {
                    // A second model call on the same admission: its outcome is unknown until it returns.
                    evidence = AiFailureEvidence.UNKNOWN;
                    invocations.requireCurrent(invocation, null);
                    AgentTurnTelemetry.phase("composition");
                    var answer = readAnswers.compose(invocation, prompt, turn.toolName(), turn.data(), negotiated,
                            history.isEmpty() ? null : history.getLast());
                    if (answer.isPresent())
                        turn = new AgentTurn(ReplyKind.READ, turn.toolName(), answer.get(), turn.data(), turn.sources(),
                                turn.suggestedToolName(), turn.replyLocale(), AgentReadPresentation.COMPOSED_VERSION);
                }
            }
            AgentTurnTelemetry.phase("validation_save");
            user(farmId);
            invocations.requireCurrent(invocation, null);
            return persistence.complete(handle, conversationId, prompt, turn, invocation);
        } catch (RuntimeException error) {
            Runnable history = plannerFinished ? null : () -> conversations.saveExchange(
                    farmId, userId, conversationId, prompt,
                    new AgentTurn(ReplyKind.FAILURE, null, text(negotiated, "agent.reply.failure"), null, null,
                            null, negotiated.getLanguage(), null));
            throw failures.settle(handle, error, evidence, history);
        }
    }

    private AgentTurn turn(UUID farmId, UUID userId, boolean owner, AgentIntent intent, Locale locale,
                           boolean includeActionSuggestion, String prompt, List<String> history) {
        return switch (intent.kind()) {
            case READ -> {
                var reader = readAuthorization.authorizeAgentRead(farmId, userId, intent.toolName());
                if ("herd.report".equals(intent.toolName())) {
                    var scoped = scopedHerd.resolve(farmId, prompt, history, locale);
                    if (scoped.isPresent()) yield scoped.get();
                }
                var agenda = "work.list".equals(intent.toolName()) ? AgentTaskAgenda.parse(prompt) : null;
                if (agenda == null && "work.list".equals(intent.toolName()) && AgentTaskAgenda.hasScope(prompt)) {
                    yield new AgentTurn(ReplyKind.UNSUPPORTED, null, text(locale, "agent.agenda.unsupported"),
                            null, List.of(), null, locale.getLanguage(), null);
                }
                OperationsReadTools.AgendaPage agendaPage = null;
                BusinessReadOperations.Result executed;
                try {
                    if (agenda != null) {
                        agendaPage = operations.openAgenda(farmId, agenda.today(), agenda.overdue(), agenda.priority(), agenda.limit());
                        executed = agendaPage.result();
                    } else {
                        executed = executeRead(farmId, userId, intent);
                    }
                } catch (CattleNotFoundException | OperationsNotFoundException missing) {
                    // Still a 404 with nothing stored or metered, which is the same for a missing and a foreign-farm
                    // id; only the message tells the user what to check.
                    throw new AppException(ErrorCode.RESOURCE_NOT_FOUND, text(locale, "agent.reply.not-found"));
                }
                BusinessReadOperations.Result result = presentation.minimize(executed, owner);
                String formatted = readPresentation.format(result, locale);
                String suggestedTool = includeActionSuggestion ? readPresentation.suggestTool(result.toolName(), owner) : null;
                String answer = null;
                if (agendaPage != null && executed.data() instanceof PageResponse<?> page) {
                    String scope = agenda.overdue() ? (agenda.today() ? "today-overdue" : "overdue") : "today";
                    String order = agenda.priority() ? "priority" : agenda.overdue() ? "due" : "start";
                    String date = agendaPage.date().format(DateTimeFormatter.ofPattern("dd/MM/yyyy"));
                    answer = text(locale, page.items().isEmpty() ? "agent.agenda.empty" : "agent.agenda.open",
                            text(locale, "agent.agenda." + scope, date), page.items().size(), page.page().totalElements(),
                            text(locale, "agent.agenda." + order));
                } else if ("work.assignee.list".equals(result.toolName())) {
                    // Names belong to the owner's card, never to the model's answer composer.
                    answer = text(locale, "agent.assignees");
                } else if ("work.availability".equals(result.toolName())) {
                    // Use the exact validated query, not the wording of an answer or a suggested next slot.
                    result = presentation.withAvailabilityWindow(result, intent.from(), intent.to(), reader.getId());
                    answer = text(locale, "agent.availability.window",
                            LocalDateTime.parse(intent.from()).format(WINDOW_TIME),
                            LocalDateTime.parse(intent.to()).format(WINDOW_TIME));
                } else if ("cattle.growth".equals(intent.toolName()) && "cattle.get".equals(result.toolName())
                        && result.data() instanceof Map<?, ?> profile) {
                    Object kg = profile.get("initialWeightKg");
                    answer = kg == null ? text(locale, "agent.weight.empty") : text(locale, "agent.weight.intake", kg);
                }
                if (result.data() instanceof Map<?, ?> data) {
                    Object summary = "fcr.summary".equals(result.toolName()) ? data
                            : "fattening.summary".equals(result.toolName()) ? data.get("fcr") : null;
                    if (summary instanceof Map<?, ?> values && values.get("fcr") == null)
                        answer = text(locale, "agent.advice.fcr.missing");
                }
                if (answer != null)
                    yield new AgentTurn(ReplyKind.READ, result.toolName(), answer, result.data(), result.sources(),
                            suggestedTool, locale.getLanguage(), AgentReadPresentation.COMPOSED_VERSION);
                yield new AgentTurn(ReplyKind.READ, result.toolName(), formatted, result.data(), result.sources(),
                        suggestedTool, locale.getLanguage(), AgentReadPresentation.CURRENT_VERSION);
            }
            case ADVICE -> throw new IllegalStateException("Advice requires grounded orchestration");
            case CLARIFICATION -> clarificationTurn(farmId, userId, intent, locale);
            case UNSUPPORTED -> noToolTurn(intent, ReplyKind.UNSUPPORTED,
                    text(locale, "agent.reply.unsupported"), locale.getLanguage());
            case FAILURE -> throw new AppException(ErrorCode.SERVICE_UNAVAILABLE,
                    "Agent planner returned an invalid reply kind");
        };

    }

    private BusinessReadOperations.Result executeRead(UUID farmId, UUID userId, AgentIntent intent) {
        BusinessReadOperations.Result primary = tools.execute(farmId, intent);
        if (primary != null && "cattle.growth".equals(primary.toolName()) && isEmptyPagedData(primary.data())) {
            // Animals with no post-intake weigh-in still carry their intake weight on cattle.get.
            readAuthorization.authorizeAgentRead(farmId, userId, "cattle.get");
            AgentIntent fallback = new AgentIntent(ReplyKind.READ, "cattle.get",
                    intent.resourceId(), null, null, null, null, null, intent.cattleCode());
            BusinessReadOperations.Result profile = tools.execute(farmId, fallback);
            if (profile != null && profile.data() != null) {
                return profile;
            }
        }
        return primary;
    }

    private static boolean isEmptyPagedData(Object data) {
        if (data instanceof PageResponse<?> page) {
            return page.items().isEmpty();
        }
        if (data instanceof JsonNode node) {
            JsonNode items = node.path("items");
            return items.isArray() && items.isEmpty();
        }
        if (data instanceof Map<?, ?> map && map.get("items") instanceof Collection<?> items) {
            return items.isEmpty();
        }
        return false;
    }

    private AgentTurn clarificationTurn(UUID farmId, UUID userId, AgentIntent intent, Locale locale) {
        String reply = text(locale, "agent.reply.clarification", missingField(intent.missingField(), locale));
        if ("none".equals(intent.toolName())) {
            return noToolTurn(intent, ReplyKind.CLARIFICATION, reply, locale.getLanguage());
        }
        readAuthorization.authorizeAgentRead(farmId, userId, intent.toolName());
        return new AgentTurn(ReplyKind.CLARIFICATION, intent.toolName(), reply, null, List.of(),
                null, locale.getLanguage(), null);
    }

    private static AgentTurn noToolTurn(AgentIntent intent, ReplyKind kind, String reply, String replyLocale) {
        if (!"none".equals(intent.toolName())) {
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Agent planner returned an unsafe intent");
        }
        return new AgentTurn(kind, null, reply, null, List.of(), null, replyLocale, null);
    }

    private String missingField(String field, Locale locale) {
        return switch (field == null ? "" : field) {
            case "OBJECT", "DATE", "TIME", "SCOPE", "QUANTITY", "RESULT" -> text(locale, "agent.missing." + field);
            default -> throw new AppException(ErrorCode.SERVICE_UNAVAILABLE,
                    "Agent planner returned an invalid clarification");
        };
    }

    private String text(Locale locale, String key, Object... arguments) {
        return messages.getMessage(key, arguments, locale);
    }

    private UUID user(UUID farmId) {
        return membership(farmId).getUser().getId();
    }

    private FarmMembership membership(UUID farmId) {
        if (farmId == null) throw new AppException(ErrorCode.INVALID_INPUT, "X-Farm-Id is required");
        return access.require(farmId, false);
    }
}
