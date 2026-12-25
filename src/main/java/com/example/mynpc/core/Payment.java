package com.example.mynpc.core;

/** 付款純規則（零 Minecraft import）：先算好每一格扣多少，錢不夠就整筆不扣。 */
public final class Payment {
    private Payment() {}

    /**
     * 從 counts 各格湊出 need 個，回傳每格要扣的數量；湊不滿回空陣列。
     * INVARIANT 不扣一半：不是剛好扣滿 need，就是什麼都不扣。
     */
    public static int[] plan(int[] counts, int need) {
        int total = 0;
        for (int c : counts) total += Math.max(0, c);
        if (need < 0 || total < need) return new int[0];
        int[] take = new int[counts.length];
        int left = need;
        for (int i = 0; i < counts.length && left > 0; i++) {
            take[i] = Math.min(left, Math.max(0, counts[i]));
            left -= take[i];
        }
        return take;
    }

    /** 錢不夠時的白話：要多少、身上有多少、還差多少。 */
    public static String shortOf(String itemName, int need, int have) {
        return itemName + "不夠：要 " + need + " 個，你身上有 " + have + " 個，還差 " + Math.max(0, need - have) + " 個。";
    }
}
