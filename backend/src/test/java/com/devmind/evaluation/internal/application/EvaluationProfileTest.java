package com.devmind.evaluation.internal.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.devmind.ai.ChatModelPort;
import com.devmind.evaluation.internal.persistence.EvaluationRunQueries;
import com.devmind.evaluation.internal.report.DatasetFile;
import com.devmind.evaluation.internal.report.DevMindCheckout;
import com.devmind.evaluation.internal.report.ReportFiles;
import com.devmind.support.IntegrationTest;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

/** TEST-11: evaluation runs only in the {@code eval} profile, so nothing of it is wired in any other. */
@IntegrationTest
class EvaluationProfileTest {

    private final ApplicationContext context;

    @Autowired
    EvaluationProfileTest(ApplicationContext context) {
        this.context = context;
    }

    @Test
    void wiresNoEvaluationBeanOutsideTheEvalProfile() {
        List<Class<?>> evalOnly = List.of(
                EvaluationRunner.class,
                RetrievalEvaluation.class,
                QaEvaluation.class,
                ReviewSummaryRun.class,
                RunPreparation.class,
                RevisionPreparation.class,
                EvaluationProperties.class,
                DatasetFile.class,
                DevMindCheckout.class,
                ReportFiles.class,
                EvaluationRunQueries.class);

        for (Class<?> type : evalOnly) {
            assertThat(context.getBeanNamesForType(type))
                    .as(type.getSimpleName())
                    .isEmpty();
        }
    }

    @Test
    void wiresNoResponseCacheOutsideTheEvalProfile() {
        // ADR-0006: only the audited port, so every call outside eval reaches the model and writes llm_call
        assertThat(context.getBeanNamesForType(ChatModelPort.class)).containsExactly("chatModelPort");
    }
}
