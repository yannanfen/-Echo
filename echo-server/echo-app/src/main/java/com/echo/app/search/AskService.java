package com.echo.app.search;

import com.echo.port.LlmPort;
import com.echo.port.model.LlmRequest;
import com.echo.port.model.LlmResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 检索问答：先检索，再让模型只基于检索到的片段作答，并逐句标 [n]。
 * 三条硬规则：
 * 1. 检索为空 → 直接说"没有找到相关记录"，不让模型自由发挥；
 * 2. prompt 里明确"只能使用下面片段"，引用不存在的编号视为不 grounding；
 * 3. 模型挂了 → 返回命中列表并标 degraded，而不是报错。
 */
public class AskService {

    private static final Logger log = LoggerFactory.getLogger(AskService.class);

    static final String NO_EVIDENCE = "没有找到相关记录。可以换个说法，或者先把相关会议转写一遍。";
    static final String DEGRADED_PREFIX = "（模型暂时不可用，先列出检索到的原文片段；回答请以片段为准）\n";
    private static final Pattern CITATION = Pattern.compile("\\[(\\d{1,2})]");
    private static final int TOP_K = 8;
    private static final int MAX_SNIPPET = 400;

    private static final String SYSTEM = String.join("\n",
            "你是会议记录助手。只能使用【片段】里的内容回答，禁止补充片段之外的事实。",
            "每条结论后面必须标出来源编号，形如 [1]、[2]；没有依据就回答\"没有找到相关记录\"。",
            "回答用中文，不超过 150 字，不要重复问题。");

    private final HybridSearcher searcher;
    private final LlmPort llm;

    public AskService(HybridSearcher searcher, LlmPort llm) {
        this.searcher = searcher;
        this.llm = llm;
    }

    public AskAnswer ask(String question, Integer limit) {
        int topK = limit == null || limit <= 0 ? TOP_K : Math.min(limit, TOP_K);
        List<SearchHit> hits = searcher.search(question, null, null, topK);
        if (hits.isEmpty()) {
            return new AskAnswer(NO_EVIDENCE, List.of(), false, false);
        }
        String prompt = SYSTEM + "\n\n问题：" + question + "\n\n【片段】\n" + render(hits);
        try {
            LlmResponse response = llm.complete(new LlmRequest(prompt, 512, 0.2, false));
            String answer = response.text() == null ? "" : response.text().trim();
            if (answer.isEmpty()) {
                return degraded(hits);
            }
            return validate(answer, hits);
        } catch (RuntimeException e) {
            log.warn("问答模型不可用，退回片段列表: {}", e.toString());
            return degraded(hits);
        }
    }

    private AskAnswer validate(String answer, List<SearchHit> hits) {
        List<Integer> used = new ArrayList<>();
        Matcher m = CITATION.matcher(answer);
        while (m.find()) {
            int n = Integer.parseInt(m.group(1));
            if (n >= 1 && n <= hits.size() && !used.contains(n)) {
                used.add(n);
            }
        }
        if (used.isEmpty()) {
            // 模型没标引用：不假装 grounded，但仍把命中片段给用户
            return new AskAnswer(answer, hits, false, false);
        }
        List<SearchHit> cited = new ArrayList<>();
        for (int n : used) {
            cited.add(hits.get(n - 1));
        }
        return new AskAnswer(answer, cited, true, false);
    }

    private AskAnswer degraded(List<SearchHit> hits) {
        StringBuilder sb = new StringBuilder(DEGRADED_PREFIX);
        for (int i = 0; i < hits.size(); i++) {
            SearchHit hit = hits.get(i);
            sb.append('[').append(i + 1).append("] ")
                    .append(hit.snippet().replace("\n", " "))
                    .append('\n');
        }
        return new AskAnswer(sb.toString().trim(), hits, false, true);
    }

    private static String render(List<SearchHit> hits) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < hits.size(); i++) {
            SearchHit hit = hits.get(i);
            String text = hit.text().replace("\n", " ");
            if (text.length() > MAX_SNIPPET) {
                text = text.substring(0, MAX_SNIPPET);
            }
            sb.append('[').append(i + 1).append("] ")
                    .append(hit.meetingTitle()).append(' ')
                    .append(clock(hit.startMs())).append('\n')
                    .append(text).append("\n\n");
        }
        return sb.toString().trim();
    }

    static String clock(long ms) {
        long total = Math.max(0, ms) / 1000;
        return String.format(Locale.ROOT, "%02d:%02d", total / 60, total % 60);
    }
}
