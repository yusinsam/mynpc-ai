package com.example.mynpc.core;

/**
 * 成長系統（core 層，零 Minecraft import）：經驗由程式事件給，不由 LLM 決定。
 * 等級 1–6；升階給耐心上限/血量/攻擊小幅加成；第 3、5 級各克服一級最高弱點。
 * 數字不進 Prompt，只塞描述句（比照 Depth）。
 */
public final class Growth {
    private Growth() {
    }

    /** 各等級累計經驗門檻（index 0 = 1 級）。 */
    public static final int[] XP_THRESHOLDS = {0, 20, 50, 100, 180, 300};
    public static final int MAX_LEVEL = XP_THRESHOLDS.length;
    public static final int MAX_XP = 9999;

    // 經驗來源（防刷：交易/聊天走每日上限，見 CustomNpc dailyCounters）
    public static final int XP_QUEST = 10;
    public static final int XP_HIRE_COMPLETE = 15;
    public static final int XP_KILL_MONSTER = 5;
    public static final int XP_TRADE = 2;
    public static final int XP_BOOK = 5;

    public static int clampXp(int xp) {
        return Math.max(0, Math.min(MAX_XP, xp));
    }

    public static int levelForXp(int xp) {
        int level = 1;
        for (int i = 0; i < XP_THRESHOLDS.length; i++) {
            if (xp >= XP_THRESHOLDS[i]) level = i + 1;
        }
        return level;
    }

    /** 下一級還差多少經驗；滿級回 -1。 */
    public static int xpToNextLevel(int xp) {
        int level = levelForXp(xp);
        if (level >= MAX_LEVEL) return -1;
        return XP_THRESHOLDS[level] - xp;
    }

    /** 已解鎖的弱點克服次數：第 3 級 1 次、第 5 級再 1 次。 */
    public static int weaknessReductionsForLevel(int level) {
        if (level >= 5) return 2;
        if (level >= 3) return 1;
        return 0;
    }

    /** 成長加成（相對 1 級）：耐心上限 +5/級、血量 +2/級、攻擊 +0.5/級。 */
    public static int patienceMaxBonus(int level) {
        return Math.max(0, level - 1) * 5;
    }

    public static double maxHealthBonus(int level) {
        return Math.max(0, level - 1) * 2.0D;
    }

    public static double attackBonus(int level) {
        return Math.max(0, level - 1) * 0.5D;
    }

    /** Prompt 描述句（不出現數字）：讓 AI 講得出自己變老練了。 */
    public static String promptSentence(int level) {
        return switch (Math.max(1, Math.min(MAX_LEVEL, level))) {
            case 1 -> "";
            case 2 -> "你比剛出道時老練一點，講話比較有底氣。";
            case 3, 4 -> "你經歷過不少事，面對以前害怕的東西也比較穩得住。";
            default -> "你是身經百戰的老手，沉穩自信，不輕易慌張。";
        };
    }
}
