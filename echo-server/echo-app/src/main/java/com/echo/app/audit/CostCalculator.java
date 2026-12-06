package com.echo.app.audit;

/**
 * 成本计算：token × 单价。本地模型记 0 元但仍然记 token 数，
 * 因为"省了多少钱"这个数字要靠本地调用的 token 量来估算。
 */
public class CostCalculator {

    public double cost(int inTokens, int outTokens, double costInPer1k, double costOutPer1k) {
        return (inTokens / 1000.0) * costInPer1k + (outTokens / 1000.0) * costOutPer1k;
    }

    /**
     * 一场会议的粗略估算：转写按音频时长（本地 whisper = 0 元，只耗电），
     * 笔记 = 1 次 map + 1 次 reduce，问答按每题 2k in / 300 out。
     * 用来在设置页说明"一场会大概多少钱"，不参与记账。
     */
    public double estimateMeeting(double audioMinutes, double cloudCostIn, double cloudCostOut) {
        double noteTokensIn = audioMinutes * 120;   // 每分钟约 120 token 原文
        double noteTokensOut = 800;
        return cost((int) noteTokensIn, (int) noteTokensOut, cloudCostIn, cloudCostOut);
    }
}
