package com.example.mynpc.core;

/** 夜哨對不受歡迎的玩家說的話（core 純 Java）。第二次起語氣加重，但不威脅動手，因為他不會動手。 */
public final class GuardLines {
    private GuardLines() {
    }

    private static final String[] WARN = {
            "這麼晚了，你在這裡做什麼？",
            "我一直看著你。別在這附近逗留。",
            "還不走？你的事我會記下來。"};
    private static final String[] INTERCEPT = {
            "站住。你來這裡做什麼？",
            "我說站住。今晚這裡不歡迎你。",
            "你往哪走，我就跟到哪。請回吧。"};

    private static final String[] RETREAT = {
            "擋不住了！大家快退！", "怪物過來了！快去叫人！", "我撐不住，先退！小心後面！"};

    /** 膽小的守衛撤退前先示警，不是一聲不吭就跑掉。 */
    public static String retreat(int seed) {
        return RETREAT[Math.floorMod(seed, RETREAT.length)];
    }

    public static String unwelcome(BehaviorProfile.NightTier tier, int count) {
        String[] lines = tier == BehaviorProfile.NightTier.INTERCEPT ? INTERCEPT : WARN;
        return lines[Math.min(Math.max(0, count), lines.length - 1)];
    }
}
