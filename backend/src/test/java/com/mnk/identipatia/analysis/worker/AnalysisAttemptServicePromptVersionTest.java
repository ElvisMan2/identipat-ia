package com.mnk.identipatia.analysis.worker;

import com.mnk.identipatia.ai.model.PromptReference;
import com.mnk.identipatia.ai.prompt.PromptRegistry;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AnalysisAttemptServicePromptVersionTest {

    @Test
    void newAttemptsUseCurrentPromptsWithTheV3Schema() {
        assertThat(AnalysisAttemptService.TEXT_PROMPT.promptId()).isEqualTo("intellectual-property-analysis");
        assertThat(AnalysisAttemptService.TEXT_PROMPT.version()).isEqualTo("0.5.3");
        assertThat(AnalysisAttemptService.PDF_PROMPT.promptId()).isEqualTo("intellectual-property-analysis");
        assertThat(AnalysisAttemptService.PDF_PROMPT.version()).isEqualTo("0.7");
        assertThat(AnalysisAttemptService.IMAGE_PROMPT.promptId())
                .isEqualTo("intellectual-property-image-analysis");
        assertThat(AnalysisAttemptService.IMAGE_PROMPT.version()).isEqualTo("1.2");
        assertThat(AnalysisAttemptService.SCHEMA_ID).isEqualTo("analysis-result");
        assertThat(AnalysisAttemptService.SCHEMA_VERSION).isEqualTo("3.0");
    }

    @Test
    void currentPromptsMentionSoftwarePatentAlternativesWithoutRequestingMoreInformation() {
        var registry = new PromptRegistry();
        for (PromptReference reference : List.of(
                AnalysisAttemptService.TEXT_PROMPT,
                AnalysisAttemptService.PDF_PROMPT,
                AnalysisAttemptService.IMAGE_PROMPT)) {
            assertThat(registry.load(reference).systemTemplate())
                    .contains("incluye siempre en `observations` una nota breve",
                            "aunque la entrada no mencione hardware",
                            "`INVENTION_PATENT` si se trata de una IIO",
                            "`UTILITY_MODEL`", "sin pedir información adicional");
        }
    }
}
