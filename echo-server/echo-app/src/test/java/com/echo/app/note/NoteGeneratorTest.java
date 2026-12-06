package com.echo.app.note;

import com.echo.port.model.ActionItem;
import com.echo.port.model.Note;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class NoteGeneratorTest {

    private final NoteTestEnv env = new NoteTestEnv()
            .withMeeting("m1",
                    "第一，上传模块已经完成，支持断点续传。",
                    "第二，转写模块本周上线，负责人张三。",
                    "第三，下周一做灰度发布，范围百分之十。");

    @Test
    void writesNoteAndChunksAndMarksMeetingDone() {
        env.llm.push(NoteTestEnv.json("本周完成上传，转写上线，下周一灰度。", "转写模块本周上线", "s-2"));

        Note note = env.generator().generate("m1");

        assertThat(note.degraded()).isFalse();
        assertThat(note.keyPoints()).hasSize(1);
        assertThat(note.keyPoints().get(0).evidence().segmentId()).isEqualTo("s-2");
        assertThat(note.keyPoints().get(0).evidence().startMs()).isEqualTo(5000L);
        assertThat(env.noteDao.versions.get("m1")).isEqualTo(1);
        assertThat(env.noteDao.countChunks("m1")).isGreaterThan(0);
        assertThat(env.meetingDao.statusHistory).containsExactly("m1:SUMMARIZING", "m1:DONE");
    }

    @Test
    void dropsFabricatedPointAndRetriesThenDegrades() {
        // 两次都给"原文里没有"的要点：全部被引用校验丢掉 → 重试 → 仍失败 → 降级
        env.llm.push(NoteTestEnv.json("胡说", "老板决定裁员三十人", "s-1"))
                .push(NoteTestEnv.json("还胡说", "公司下季度上市", "s-3"))
                .push(NoteTestEnv.json("继续胡说", "全员涨薪百分之五十", "s-2"));

        Note note = env.generator().generate("m1");

        assertThat(note.degraded()).isTrue();
        assertThat(note.keyPoints()).isEmpty();
        assertThat(note.summary()).contains("模型不可用");
        assertThat(env.llm.requests()).hasSize(3);
    }

    @Test
    void retrySucceedsAfterBadJson() {
        env.llm.push("这不是 JSON")
                .push(NoteTestEnv.json("本周完成上传，转写上线。", "上传模块已经完成", "s-1"));

        Note note = env.generator().generate("m1");

        assertThat(note.degraded()).isFalse();
        assertThat(note.keyPoints()).hasSize(1);
        assertThat(env.llm.requests()).hasSize(2);
        // 第二次提示词要求"只输出 JSON"，并重申 segmentId 要照抄
        assertThat(env.llm.requests().get(1).prompt()).contains("只输出 JSON");
    }

    @Test
    void promptContainsSegmentIdsSoModelCanCite() {
        env.llm.push(NoteTestEnv.json("摘要", "上传模块已经完成", "s-1"));

        env.generator().generate("m1");

        String prompt = env.llm.requests().get(0).prompt();
        assertThat(prompt).contains("[s-1]", "[s-2]", "[s-3]");
        assertThat(prompt).contains("00:00");
        assertThat(env.llm.requests().get(0).json()).isTrue();
    }

    @Test
    void todosKeepOwnerAndEvidence() {
        env.llm.push("""
                {"summary":"本周三件事。","keyPoints":[{"text":"转写模块本周上线","segmentId":"s-2"}],
                 "todos":[{"text":"下周一做灰度发布","owner":"张三","dueDate":"2026-12-14","segmentId":"s-3"}]}
                """);

        Note note = env.generator().generate("m1");

        assertThat(note.todos()).hasSize(1);
        ActionItem todo = note.todos().get(0);
        assertThat(todo.owner()).isEqualTo("张三");
        assertThat(todo.dueDate()).isEqualTo("2026-12-14");
        assertThat(todo.evidence().startMs()).isEqualTo(10_000L);
    }

    @Test
    void longTranscriptGoesThroughMapReduce() {
        String[] longTexts = new String[200];
        for (int i = 0; i < longTexts.length; i++) {
            longTexts[i] = "第" + i + "项，讨论接口设计与上线节奏，要保证数据一致性和可回滚。";
        }
        NoteTestEnv big = new NoteTestEnv().withMeeting("big", longTexts);
        // map 阶段的调用次数取决于分块数，用 fallback 兜住；最后一次 reduce 也要拿到合法 JSON
        big.llm.fallback(NoteTestEnv.json("长会摘要", "讨论接口设计", "s-1"));

        Note note = big.generator().generate("big");

        assertThat(note.degraded()).isFalse();
        // map 阶段每块一次 + 最后 reduce 一次
        assertThat(big.llm.requests().size()).isGreaterThan(2);
        assertThat(big.llm.requests().get(big.llm.requests().size() - 1).json()).isTrue();
    }

    @Test
    void emptyTranscriptIsRejectedBeforeCallingModel() {
        NoteTestEnv empty = new NoteTestEnv();
        empty.query.put("m0", "空会", 0, 0, java.util.List.of());

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> empty.generator().generate("m0"))
                .isInstanceOf(com.echo.common.BusinessException.class);
        assertThat(empty.llm.requests()).isEmpty();
    }
}
