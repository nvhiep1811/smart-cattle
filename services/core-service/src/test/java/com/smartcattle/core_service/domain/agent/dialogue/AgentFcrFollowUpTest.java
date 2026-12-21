package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.domain.agent.advice.AgentAdviceRenderer;
import com.smartcattle.core_service.domain.agent.api.AgentAdviceDtos.*;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.Message;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ReplyKind;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.ResourceBundleMessageSource;

import static org.assertj.core.api.Assertions.assertThat;

class AgentFcrFollowUpTest {
    private final ResourceBundleMessageSource messages = new ResourceBundleMessageSource();
    private final Grounding general = new Grounding(ContextStatus.GENERAL, null, null,
            List.of(), List.of(), false, List.of(), Set.of());
    private final AgentAdviceRenderer renderer = new AgentAdviceRenderer();
    private final GeneratedAdvice generic = new GeneratedAdvice(List.of("Water."), List.of(),
            List.of(GuidanceCode.CONSULT_VETERINARIAN));

    AgentFcrFollowUpTest() {
        messages.setBasename("messages");
        messages.setDefaultEncoding("UTF-8");
    }

    private Message prior(String text, String locale, String status, String generation) {
        return new Message(UUID.randomUUID(), "ASSISTANT", text, null,
                Map.of("contextStatus", status, "generation", generation, "locale", locale),
                ReplyKind.ADVICE, List.of(), null, null, null);
    }

    @Test void routesOnlyExplicitGeneralFormulaQuestionsToAdvice() {
        for (String request : List.of("Tính FCR cho lô bò mới thế nào?", "Tinh FCR cho lo bo moi the nao?",
                "How do I calculate FCR for a new lot?", "Công thức tính FCR?")) {
            assertThat(AgentLocalRequest.classify(request).name()).as(request).isEqualTo("FORMULA");
        }
        for (String request : List.of("Tính FCR cho lô", "Tính FCR cho lô A thế nào?", "Tính FCR tháng này",
                "What about leftover feed?", "How do I calculate FCR for lot A?", "FCR: Còn thức ăn thừa?")) {
            assertThat(AgentLocalRequest.classify(request)).as(request).isEqualTo(AgentLocalRequest.OTHER);
        }
    }

    @Test void carriesOnlyTheMetricAcrossSuccessiveGeneralQuestions() {
        for (String locale : List.of("vi", "en")) {
            boolean vi = locale.equals("vi");
            String answer = renderer.generated(new AdviceRequest("FCR?", locale, general), generic).content();
            for (String question : vi
                    ? List.of("Neu bo khong tang can thi sao", "Vậy khi tăng trọng bằng 0 có tính được chỉ số đó không?",
                            "Còn nếu tăng trọng âm?")
                    : List.of("What if their weight did not increase", "What if weight gain is zero?",
                            "Can I calculate it if they lost weight?")) {
                assertThat(AgentAdviceContext.follows(question)).as(question).isTrue();
                String prompt = AgentAdviceContext.extend(question, prior(answer, locale, "GENERAL", "GENERATED"), messages);
                assertThat(prompt).contains("FCR").endsWith(question).doesNotContain("Water.");
                answer = renderer.generated(new AdviceRequest(prompt, locale, general), generic).content();
                assertThat(answer).contains(vi ? "không tính FCR" : "Do not calculate FCR",
                        vi ? "thức ăn thực ăn" : "feed consumed").doesNotContain("Water.");
            }
        }
    }

    @Test void doesNotCarryFactsOrHijackUnrelatedRequests() {
        var answer = renderer.generated(new AdviceRequest("FCR?", "en", general), generic).content();
        String question = "What if they lost weight?";
        for (var previous : List.of(prior("Water.", "en", "GENERAL", "GENERATED"),
                prior(answer, "en", "RECORDED", "GENERATED"), prior(answer, "en", "GENERAL", "FALLBACK"))) {
            assertThat(AgentAdviceContext.extend(question, previous, messages)).isEqualTo(question);
        }
        for (String unrelated : List.of("What if they lost weight? Assign a task", "Bò BHX-001 không tăng cân thì sao?",
                "Tăng trọng của lô A hôm nay?", "Show my herd")) {
            assertThat(AgentAdviceContext.extend(unrelated, prior(answer, "en", "GENERAL", "GENERATED"), messages))
                    .isEqualTo(unrelated);
        }
    }

    @Test void formulaUsesActualIntakeEvenWhenTheProviderConfusesOfferedAndConsumedFeed() {
        var wrong = new GeneratedAdvice(List.of("Divide feed offered by weight gain."), List.of(), List.of());
        var en = renderer.generated(new AdviceRequest("How do I calculate FCR for cattle?", "en", general), wrong);
        assertThat(en.content()).contains("feed consumed", "weight gain", "FCR =").doesNotContain("feed offered");
        var viet = new GeneratedAdvice(List.of("Chia lượng thức ăn đã cho ăn cho tăng trọng."), List.of(), List.of());
        for (String prompt : List.of("Tinh FCR cho bo can nhung du lieu nao", "Tính FCR thế nào?")) {
            var vi = renderer.generated(new AdviceRequest(prompt, "vi", general), viet);
            assertThat(vi.content()).contains("thức ăn thực ăn", "FCR =").doesNotContain("đã cho ăn");
        }
        var other = renderer.generated(new AdviceRequest("How can I improve FCR?", "en", general), generic);
        assertThat(other.content()).contains("Water.");
    }

    @Test void lotFormulaAndLeftoversUseActualIntakeOnlyInFcrContext() {
        for (String locale : List.of("en", "vi")) {
            boolean vi = locale.equals("vi");
            String question = vi ? "Tính FCR cho lô bò mới thế nào?" : "How do I calculate FCR for a new lot?";
            String reply = renderer.generated(new AdviceRequest(question, locale, general), generic).content();
            String exclusion = vi ? "Không tính phần thức ăn thừa" : "Exclude uneaten feed";
            assertThat(reply).contains("FCR =", exclusion).doesNotContain("Water.");
            for (String next : vi ? List.of("Còn thức ăn thừa thì sao?", "Neu bo an du thi sao?")
                    : List.of("What if they left some of it uneaten", "What about leftover feed?")) {
                String extended = AgentAdviceContext.extend(next, prior(reply, locale, "GENERAL", "GENERATED"), messages);
                assertThat(extended).isEqualTo("FCR: " + next);
                assertThat(renderer.generated(new AdviceRequest(extended, locale, general), generic).content())
                        .contains(exclusion).doesNotContain("Water.");
                assertThat(AgentAdviceContext.extend(next, prior("Water.", locale, "GENERAL", "GENERATED"), messages))
                        .isEqualTo(next);
            }
            String named = vi ? "Còn thức ăn thừa của lô A?" : "What about leftover feed for lot A?";
            assertThat(AgentAdviceContext.extend(named, prior(reply, locale, "GENERAL", "GENERATED"), messages))
                    .isEqualTo(named);
        }
    }

    @Test void veterinaryCautionIsPresentOnlyOnce() {
        for (String locale : List.of("vi", "en")) {
            var content = renderer.generated(new AdviceRequest("FCR?", locale, general), generic).content();
            assertThat(content).containsOnlyOnce(locale.equals("vi") ? "bác sĩ thú y" : "veterinarian");
        }
    }
}
