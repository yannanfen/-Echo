package com.echo.app.search;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 重排：混合检索解决了"找得到"，重排解决"一屏全是同一场会议"。
 * 规则（按顺序）：
 * 1. 同一会议第 3 条起每次乘 0.85（多样性）；
 * 2. 片段里出现查询词的比重给它一点加分（相关性）；
 * 3. 查询带时间区间时，落在区间内的乘 1.15。
 */
public class Reranker {

    private static final int PER_MEETING_SOFT_CAP = 2;
    private static final double DIVERSITY_PENALTY = 0.85;
    private static final double TIME_BONUS = 1.15;

    public List<SearchDao.Hit> rerank(List<SearchDao.Hit> hits, String queryText,
                                      Long fromMs, Long toMs) {
        Map<String, Integer> seenPerMeeting = new HashMap<>();
        List<SearchDao.Hit> out = new ArrayList<>(hits.size());
        for (SearchDao.Hit hit : hits) {
            double score = hit.score();
            String meeting = hit.doc().meetingId();
            int seen = seenPerMeeting.getOrDefault(meeting, 0);
            seenPerMeeting.put(meeting, seen + 1);
            if (seen >= PER_MEETING_SOFT_CAP) {
                score *= Math.pow(DIVERSITY_PENALTY, seen - PER_MEETING_SOFT_CAP + 1);
            }
            if (!queryText.isBlank() && hit.doc().text().contains(queryText)) {
                score *= 1.1;
            }
            if (fromMs != null && toMs != null
                    && hit.doc().tsStartMs() < toMs && hit.doc().tsEndMs() >= fromMs) {
                score *= TIME_BONUS;
            }
            out.add(new SearchDao.Hit(hit.doc(), score));
        }
        out.sort((a, b) -> Double.compare(b.score(), a.score()));
        return out;
    }
}
