package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.domain.agent.advice.AgentAdviceRenderer;
import com.smartcattle.core_service.domain.agent.api.AgentAdviceDtos.AdviceRequest;
import com.smartcattle.core_service.domain.agent.api.AgentAdviceDtos.ContextStatus;
import com.smartcattle.core_service.domain.agent.api.AgentAdviceDtos.GeneratedAdvice;
import com.smartcattle.core_service.domain.agent.api.AgentAdviceDtos.Grounding;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AgentScopedAnswersTest {
    @Test void firstWeekComparisonNeedsThreeSpecificRecordsNotGenericHusbandryTips() {
        var context = new Grounding(ContextStatus.GENERAL, null, null, List.of(), List.of(), false, List.of(), Set.of());
        var renderer = new AgentAdviceRenderer();
        var offTopic = new GeneratedAdvice(List.of("Keep the barn clean."), List.of(), List.of());
        for (String language : List.of("vi", "en")) {
            boolean vi = "vi".equals(language);
            String prompt = vi
                    ? "Tôi mới thêm một lô bò, nên theo dõi 3 việc gì trong tuần đầu để sau này đối chiếu tăng trọng và lượng ăn?"
                    : "I just added a lot of cattle. What 3 things should I track in week one to compare weight gain and feed intake?";
            var request = new AdviceRequest(prompt, language, context);
            for (var answer : List.of(renderer.generated(request, offTopic), renderer.fallback(request))) {
                assertThat(answer.content()).contains("1.", "2.", "3.")
                        .contains(vi ? "đầu và cuối" : "start and end", vi ? "thức ăn thừa" : "leftovers",
                                vi ? "chuyển" : "transfers")
                        .doesNotContain("Keep the barn clean.");
            }
        }
        assertThat(renderer.fallback(new AdviceRequest("Hi", "en", context)).content()).doesNotContain("1.");
        var plain = new AdviceRequest("Tuan dau nen theo doi tang trong va luong an the nao?", "vi", context);
        assertThat(renderer.generated(plain, offTopic).content()).contains("đầu và cuối", "thức ăn thừa", "chuyển");
        assertThat(renderer.fallback(plain).content()).contains("đầu và cuối", "thức ăn thừa", "chuyển");
    }
    @Test void fallbackDoesNotInventFarmDataOrLoseTheNewLotChecklist() {
        var context = new Grounding(ContextStatus.GENERAL, null, null, List.of(), List.of(), false, List.of(), Set.of());
        var renderer = new AgentAdviceRenderer();
        var answer = renderer.fallback(new AdviceRequest("Ba việc cần theo dõi ở lô mới?", "vi", context));
        assertThat(answer.content()).contains("1.", "2.", "3.", "hướng dẫn chung");
        assertThat(answer.data().generation().name()).isEqualTo("FALLBACK");
        assertThat(renderer.fallback(new AdviceRequest("What should I monitor in a new batch?", "en", context))
                .content()).contains("1.", "2.", "3.", "general guidance");
        assertThat(renderer.fallback(new AdviceRequest("FCR?", "en", context)).content()).contains("feed consumed");
        assertThat(renderer.fallback(new AdviceRequest("What is the weather?", "en", context))
                .content()).doesNotContain("1.", "feed consumed");
    }
    @Test void adviceMustExplainTheInputsAndNotInterpretNonPositiveGainAsPoorEfficiency() {
        var context = new Grounding(ContextStatus.GENERAL, null, null, List.of(), List.of(), false, List.of(), Set.of());
        var renderer = new AgentAdviceRenderer();
        var incomplete = new GeneratedAdvice(List.of("Check the records."), List.of(), List.of());
        var answer = renderer.generated(new AdviceRequest("How do I calculate FCR?", "en", context), incomplete);
        assertThat(answer.content()).contains("feed consumed", "starting and ending weights", "same period", "zero or negative");
        var vi = renderer.generated(new AdviceRequest("Cần gì để tính FCR?", "vi", context),
                new GeneratedAdvice(List.of("Kiểm tra sổ."), List.of(), List.of()));
        assertThat(vi.content()).contains("thức ăn thực ăn", "cùng kỳ", "không tính FCR");
    }
}
