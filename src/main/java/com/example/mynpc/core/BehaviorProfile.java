package com.example.mynpc.core;

import java.util.ArrayList;
import java.util.List;

/**
 * 性格換算成的行為參數（core 純 Java、不可變）。職業底值＋特質＋脾氣相加後夾限，
 * 戰鬥、撤退、守夜、睡床、讓門都只讀這一份；AI prompt 與創建畫面的說明也由它產生，
 * 所以 NPC「說自己是怎樣的人」和「實際怎麼做」不會對不上。
 *
 * 參數只調整已經開啟的行為，不會替玩家打開行為模組。
 */
public record BehaviorProfile(double aggroMult, double leashMult, double retreatHpRatio,
                              boolean fleesAtOnce, NightTier nightTier, BedMode bedMode,
                              DoorYield doorYield, boolean fighter, Contrast contrast, List<String> reasons) {
    // ANCHOR 性格→行為的唯一來源：戰鬥、睡床、讓門、prompt、畫面說明都讀這一份，不要在別處另訂半徑或門檻。
    // INVARIANT 追擊距離 ≥ 索敵 + 4，且 ≤ 32（尋路上限）；只調強度，不會打開玩家關掉的模塊。

    /** 站哨時怎麼對待「不受歡迎的玩家」。怪物一律驅逐，不看這個；任何一級都不會傷害玩家。 */
    public enum NightTier {
        PASSIVE("只看著，不出聲"), WARN("出聲警告"), INTERCEPT("走上前攔人");
        public final String label;
        NightTier(String label) { this.label = label; }
    }

    /**
     * 反差行為：只有「數值極端」「有性格來源」「情境成立」三者都有才發生，平常走職業底線。
     * 情境、冷卻與退出條件由 GuardDuty 判斷。
     */
    public enum Contrast {
        NONE("", ""), WARN_THEN_RETREAT("撐不住時先喊人再退", "flee"), DEFEND_STALL("上班時怪物靠近攤位會親自趕", "retaliate");
        public final String label, module;
        Contrast(String label, String module) { this.label = label; this.module = module; }
    }

    /** 自己的床被占時：FLEX 找別張空床；STRICT 只認自己那張，在旁邊等。 */
    public enum BedMode { FLEX_POOL, STRICT_OWNER }

    /** 門口相遇時讓多開。只影響讓路格評分，不改排隊順序。 */
    public enum DoorYield { LOW, NORMAL, HIGH }

    public static final double BASE_AGGRO = PlaceModel.NIGHT_WATCH_AGGRO_RANGE;
    public static final double BASE_FOLLOW_AGGRO = 12.0;
    public static final double BASE_GUARD_LEASH = 20.0;
    public static final double BASE_NIGHT_LEASH = PlaceModel.NIGHT_WATCH_LEASH_RANGE;
    public static final double MAX_LEASH = 32.0;
    /** 追擊至少要比索敵遠這麼多，否則會在邊界上反覆鎖定又放棄。 */
    public static final double LEASH_MARGIN = 4.0;
    public static final double BASE_RETREAT = 0.40;
    /** 對這名玩家的好感低到這裡，站哨的人才把他當成不受歡迎。 */
    public static final int UNWELCOME_AFFINITY = -20;

    public static final BehaviorProfile DEFAULT = resolve(2, List.of(), false);

    public BehaviorProfile {
        reasons = List.copyOf(reasons);
    }

    /** @param fighter 有戰鬥能力的職業：比較耐打，膽小也不會一被碰就跑。 */
    public static BehaviorProfile resolve(int temperament, List<String> traits, boolean fighter) {
        int temper = Math.max(0, Math.min(4, temperament)) - 2;
        Sum s = new Sum(traits);
        if (fighter) s.add("戰鬥職業", 0, 0, -0.10);
        if (temper != 0) s.add(temper > 0 ? "脾氣衝" : "脾氣溫和", temper * 0.08, temper * 0.05, -temper * 0.05);
        s.trait("brave", 0.20, 0.15, -0.15);
        s.trait("timid", -0.30, -0.20, 0.25);
        s.trait("veteran", 0.10, -0.10, -0.10);
        s.trait("rookie", -0.10, 0.05, 0.10);
        s.trait("ruthless", 0.15, 0.10, -0.10);
        s.trait("grudging", 0.0, 0.20, -0.05);
        s.trait("forgiving", -0.05, -0.15, 0.0);
        s.trait("smart", 0.05, -0.05, 0.05);
        s.trait("dull", -0.15, 0.10, -0.05);

        boolean timid = Traits.has(traits, "timid");
        int boldness = temper + points(traits, 1, "brave", "ruthless", "veteran")
                - points(traits, 1, "kind", "forgiving", "rookie") - points(traits, 2, "timid");
        NightTier tier = boldness >= 2 ? NightTier.INTERCEPT
                : boldness <= -2 ? NightTier.PASSIVE : NightTier.WARN;
        BedMode bed = Traits.has(traits, "greedy") || Traits.has(traits, "grudging")
                ? BedMode.STRICT_OWNER : BedMode.FLEX_POOL;
        int courtesy = points(traits, 1, "kind", "forgiving", "timid", "content")
                - points(traits, 1, "ruthless", "greedy", "grudging") - (temper >= 1 ? 1 : 0);
        DoorYield door = courtesy > 0 ? DoorYield.HIGH : courtesy < 0 ? DoorYield.LOW : DoorYield.NORMAL;

        // 先套職業夾限再套全域夾限：再膽小的守衛也要顧到 10 格左右；平民再猛也不會死戰到底。
        double aggro = clamp(clamp(1.0 + s.aggro, fighter ? 0.6 : 0.5, fighter ? 1.6 : 1.3), 0.5, 1.6);
        double retreat = clamp(clamp(BASE_RETREAT + s.retreat, fighter ? 0.0 : 0.15, fighter ? 0.60 : 0.65), 0.0, 0.65);
        Contrast contrast = fighter && timid && retreat >= 0.55 ? Contrast.WARN_THEN_RETREAT
                : !fighter && boldness >= 2 && aggro >= 1.2 ? Contrast.DEFEND_STALL : Contrast.NONE;
        return new BehaviorProfile(aggro, clamp(1.0 + s.leash, 0.6, 1.5), retreat, timid && !fighter,
                tier, bed, door, fighter, contrast, s.reasons);
    }

    /** 守點與夜哨的索敵半徑。 */
    public double aggroRange() {
        return BASE_AGGRO * aggroMult;
    }

    /** 跟著人走時的索敵半徑。 */
    public double followAggroRange() {
        return BASE_FOLLOW_AGGRO * aggroMult;
    }

    /** 掃描半徑比索敵多 2 格，邊界上的怪才不會漏掉。 */
    public double scanRange() {
        return aggroRange() + 2.0;
    }

    public double guardLeash() {
        return leash(BASE_GUARD_LEASH);
    }

    public double nightLeash() {
        return leash(BASE_NIGHT_LEASH);
    }

    private double leash(double base) {
        return Math.min(MAX_LEASH, Math.max(aggroRange() + LEASH_MARGIN, base * leashMult));
    }

    /** 挨打後要不要撤退（受傷逃跑模組有開才會問）。 */
    public boolean shouldRetreat(double hp, double maxHp) {
        return fleesAtOnce || maxHp > 0 && hp <= maxHp * retreatHpRatio;
    }

    /** 給 AI 的一段話：只講跟一般人不同、而且模塊有開真的會發生的事，不含數字；都普通就回空字串。 */
    public String promptSentence(java.util.Set<String> modules) {
        boolean flee = modules.contains("flee");
        List<String> parts = new ArrayList<>();
        if (fighter && aggroMult >= 1.15) parts.add("看到怪物還離得遠就會主動迎上去");
        else if (fighter && aggroMult <= 0.85) parts.add("怪物不逼近就不會主動出手");
        if (fighter && leashMult >= 1.15) parts.add("追起敵人不輕易罷手");
        else if (fighter && leashMult <= 0.85) parts.add("敵人一跑遠就不追了");
        if (!flee) { if (fleesAtOnce || retreatHpRatio >= 0.50) parts.add("心裡會怕，但不會丟下人逃跑"); }
        else if (fleesAtOnce) parts.add("一挨打就想逃");
        else if (retreatHpRatio >= 0.50) parts.add("受點傷就會想先撤");
        else if (retreatHpRatio <= 0.20) parts.add("傷得很重也不肯退");
        if (bedMode == BedMode.STRICT_OWNER) parts.add("只睡自己的床");
        if (modules.contains(contrast.module)) parts.add(contrast.label);
        return parts.isEmpty() ? "" : "你平常的作風：" + String.join("、", parts) + "。被問到時照這樣說。";
    }

    /** 給玩家看的說明（行為模塊頁）。只講會發生的事：不打架的職業不列索敵，沒開受傷逃跑就說不會逃。 */
    public String playerSummary(java.util.Set<String> modules) {
        boolean fleeModule = modules.contains("flee");
        String retreat = !fleeModule ? "受傷不會逃" : fleesAtOnce ? "一挨打就逃"
                : retreatHpRatio <= 0.0 ? "死戰不退"
                : "血剩 " + Math.round(retreatHpRatio * 100) + "% 撤退";
        return (fighter ? Math.round(aggroRange()) + " 格內的怪會打、追到 " + Math.round(guardLeash())
                + " 格、守夜" + nightTier.label + "、" : "")
                + retreat + "、" + (bedMode == BedMode.STRICT_OWNER ? "只睡自己的床" : "床被占會換床")
                + (modules.contains(contrast.module) ? "、" + contrast.label : "");
    }

    public String diag() {
        return String.format(java.util.Locale.ROOT,
                "aggro=%.1f leash=%.1f/%.1f retreat=%.2f atOnce=%s night=%s bed=%s door=%s contrast=%s from=%s",
                aggroRange(), guardLeash(), nightLeash(), retreatHpRatio, fleesAtOnce,
                nightTier, bedMode, doorYield, contrast, reasons);
    }

    private static int points(List<String> traits, int each, String... ids) {
        int n = 0;
        for (String id : ids) if (Traits.has(traits, id)) n += each;
        return n;
    }

    private static double clamp(double v, double min, double max) {
        return Math.max(min, Math.min(max, v));
    }

    private static final class Sum {
        private final List<String> traits;
        private final List<String> reasons = new ArrayList<>();
        private double aggro, leash, retreat;

        Sum(List<String> traits) {
            this.traits = traits;
        }

        void trait(String id, double a, double l, double r) {
            if (Traits.has(traits, id)) add(Traits.ALL.get(id).name(), a, l, r);
        }

        void add(String why, double a, double l, double r) {
            aggro += a;
            leash += l;
            retreat += r;
            reasons.add(String.format(java.util.Locale.ROOT, "%s(索敵%+.2f 追擊%+.2f 撤退%+.2f)", why, a, l, r));
        }
    }
}
