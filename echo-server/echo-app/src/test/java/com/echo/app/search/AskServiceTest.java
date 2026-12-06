package com.echo.app.search;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class AskServiceTest {

    @TempDir
    Path dir;

    private SearchEnv env;

    @BeforeEach
    void setUp() throws Exception {
        env = SearchEnv.create(dir.resolve("ask.db"))
                .meeting("m1", "周会", 1_766_000_000_000L)
                .doc("m1", 0, "报销流程会在本周三上线，灰度百分之十", 1_766_000_000_000L, 1_766_000_030_000L)
                .doc("m1", 1, "上线后每天看一次错误率", 1_766_000_060_000L, 1_766_000_090_000L);
    }

    @Test
    void noEvidenceAnswersExplicitly() {
        AskService service = new AskService(env.searcher, request -> {
            throw new AssertionError("检索为空时不应调用模型");
        });

        AskAnswer answer = service.ask("量子纠缠退火机的采购价", null);

        assertThat(answer.answer()).isEqualTo(AskService.NO_EVIDENCE);
        assertThat(answer.citations()).isEmpty();
        assertThat(answer.grounded()).isFalse();
        assertThat(answer.degraded()).isFalse();
    }

    @Test
    void onlyCitedHitsAreReturned() {
        AskService service = new AskService(env.searcher,
                request -> new com.echo.port.model.LlmResponse(
                        "报销流程周三上线，灰度百分之十。[1]", 120, 20, "fake", "fake-1"));

        AskAnswer answer = service.ask("报销流程什么时候上线", null);

        assertThat(answer.grounded()).isTrue();
        assertThat(answer.citations()).hasSize(1);
        assertThat(answer.citations().get(0).text()).contains("报销流程");
        assertThat(answer.answer()).contains("[1]");
    }

    @Test
    void modelWithoutCitationsIsNotGrounded() {
        AskService service = new AskService(env.searcher,
                request -> new com.echo.port.model.LlmResponse(
                        "报销流程会在本周上线。", 100, 10, "fake", "fake-1"));

        AskAnswer answer = service.ask("报销流程什么时候上线", null);

        assertThat(answer.grounded()).isFalse();
        assertThat(answer.degraded()).isFalse();
        // 仍然把命中的片段交给用户，由他判断
        assertThat(answer.citations()).isNotEmpty();
    }

    @Test
    void llmFailureDegradesToSnippets() {
        AskService service = new AskService(env.searcher, request -> {
            throw new IllegalStateException("模型超时");
        });

        AskAnswer answer = service.ask("报销流程什么时候上线", null);

        assertThat(answer.degraded()).isTrue();
        assertThat(answer.answer()).startsWith("（模型暂时不可用");
        assertThat(answer.citations()).isNotEmpty();
    }

    @Test
    void invalidCitationNumbersAreIgnored() {
        AskService service = new AskService(env.searcher,
                request -> new com.echo.port.model.LlmResponse(
                        "结论。[1][9]", 100, 10, "fake", "fake-1"));

        AskAnswer answer = service.ask("报销流程什么时候上线", null);

        assertThat(answer.citations()).hasSize(1);
    }
}
