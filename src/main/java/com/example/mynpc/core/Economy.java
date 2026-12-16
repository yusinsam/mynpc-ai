package com.example.mynpc.core;

/**
 * 第七步 7a 純規則（core 層，零 Minecraft import）：
 * 好感影響價格/秘密揭露/拒絕，全部程式算，AI 不碰數字。
 */
public final class Economy {
    private Economy() {
    }

    /** 好感分段價格：≥50 八折、20~49 九折、-20~-49 加一成、≤-50 加兩成半且拒絕交易。最低 1。 */
    public static int adjustedPrice(int baseCount, int affinity) {
        if (baseCount <= 0) return 1;
        double factor;
        if (affinity >= 50) factor = 0.8;
        else if (affinity >= 20) factor = 0.9;
        else if (affinity <= -50) factor = 1.25;
        else if (affinity <= -20) factor = 1.1;
        else factor = 1.0;
        return Math.max(1, (int) Math.round(baseCount * factor));
    }

    /** 價格差（MerchantOffer specialPriceDiff 用）：折扣為負、加價為正。 */
    public static int priceDiff(int baseCount, int affinity) {
        return adjustedPrice(baseCount, affinity) - baseCount;
    }

    public static boolean refusesTrade(int affinity) {
        return affinity <= -50;
    }

    public static boolean refusesQuest(int affinity) {
        return affinity <= -30;
    }

    /** 秘密揭露：好感達門檻真相才進 prompt；未達只給迴避指示，真相字串根本不送出。 */
    public static boolean secretRevealed(int affinity, int revealAffinity) {
        return affinity >= revealAffinity;
    }

    /**
     * 聊天好感（任務 7a：正常互動小幅加、耐心低不加）。
     * 防刷：每位玩家每天聊天最多 +2（呼叫端記日期次數），重複問不加。
     */
    public static int chatAffinityGain(int patience, int patienceMax, boolean repeat,
                                       int gainedToday) {
        if (repeat || gainedToday >= 2) return 0;
        if (Depth.patienceTier(patience, patienceMax) <= 1) return 0;
        return 1;
    }

    /** 關係描述句（進 prompt 尾端標頭之後，不塞原始數字給 AI 亂算）。 */
    public static String affinitySentence(int affinity) {
        if (affinity >= 50) return "你跟這位玩家很熟，像自家人，講話親近。";
        if (affinity >= 20) return "你對這位玩家有好感，講話友善。";
        if (affinity <= -50) return "你很不喜歡這位玩家，講話冷淡，能不理就不理，拒絕幫忙。";
        if (affinity <= -20) return "你對這位玩家有疙瘩，講話保留，不太信任他。";
        return "";
    }
}
