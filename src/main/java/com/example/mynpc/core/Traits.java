package com.example.mynpc.core;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 特質標籤庫（WorldBox 借鑑，1.5）：16 個特質、8 組互斥。
 * 紅線：每個特質都對應實際機制（見 mechanism 欄位與 CustomNpc/RelationService 接線），
 * 不是只有 prompt 文字。同特質 +8、互斥特質 -10 進意見因子。
 */
public final class Traits {
    private Traits() {}

    public record Trait(String id, String name, String opposite, String promptLine, String mechanism) {}

    public static final Map<String, Trait> ALL = new LinkedHashMap<>();
    static {
        add("grudging", "記仇", "forgiving", "你記仇，別人對你的壞你記得很久。", "被攻擊好感-25、聽說攻擊立場結算×2、追得更遠、只睡自己的床");
        add("forgiving", "寬容", "grudging", "你寬容，不太記別人的過錯。", "被攻擊好感-7、聽說攻擊立場結算減半、不窮追");
        add("honest", "誠實", "cunning", "你誠實，不擅長說謊藏話。", "秘密揭露門檻-20");
        add("cunning", "狡詐", "honest", "你狡詐，說話留三分。", "秘密揭露門檻+20、交易價格+10%");
        add("greedy", "貪婪", "content", "你貪婪，錢的事算得很精。", "交易價格×1.2、只睡自己的床");
        add("content", "知足", "greedy", "你知足，不太計較錢。", "交易價格×0.9");
        add("timid", "膽小", "brave", "你膽小，容易受驚。", "害怕情緒權重×2、社交迴避門檻-20、早早撤退、守夜不出聲");
        add("brave", "勇敢", "timid", "你勇敢，不容易被嚇到。", "害怕情緒權重×0.5、社交迴避門檻-70、更遠就迎敵、重傷才退");
        add("smart", "聰明", "dull", "你聰明，消息靈通、反應快。", "八卦聽說機率×1.5");
        add("dull", "遲鈍", "smart", "你遲鈍，反應慢半拍。", "八卦聽說機率×0.5、重複問耐心消耗減半");
        add("chatty", "健談", "quiet", "你健談，喜歡聊天。", "耐心上限+20、閒置台詞間隔減半");
        add("quiet", "寡言", "chatty", "你寡言，話少。", "耐心上限-15、回話更短");
        add("kind", "善良", "ruthless", "你善良，容易對人好。", "正向好感增益×1.5、門口會讓路");
        add("ruthless", "冷酷", "kind", "你冷酷，不容易被打動。", "正向好感增益×0.5、守夜會攔人、門口不太讓路");
        add("veteran", "老兵", "rookie", "你是老兵，見過場面。", "攻擊力+3、害怕情緒權重×0.5、不離崗太遠");
        add("rookie", "新手", "veteran", "你是新手，經驗不足。", "僱傭價格×0.7");
    }

    private static void add(String id, String name, String opposite, String prompt, String mechanism) {
        ALL.put(id, new Trait(id, name, opposite, prompt, mechanism));
    }

    /** 驗證特質清單：未知丟棄、互斥只留先出現的、上限 4。 */
    public static List<String> sanitize(List<String> ids) {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (ids == null) return out;
        for (String id : ids) {
            Trait t = ALL.get(id);
            if (t == null || out.contains(id) || out.contains(t.opposite())) continue;
            out.add(id);
            if (out.size() >= 4) break;
        }
        return List.copyOf(out);
    }

    public static boolean has(List<String> traits, String id) {
        return traits != null && traits.contains(id);
    }

    public static String names(List<String> traits) {
        if (traits == null || traits.isEmpty()) return "無";
        StringBuilder sb = new StringBuilder();
        for (String id : traits) {
            Trait t = ALL.get(id);
            if (t != null) { if (!sb.isEmpty()) sb.append("、"); sb.append(t.name()); }
        }
        return sb.isEmpty() ? "無" : sb.toString();
    }

    public static String promptLines(List<String> traits) {
        if (traits == null || traits.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (String id : traits) {
            Trait t = ALL.get(id);
            if (t != null) sb.append(t.promptLine());
        }
        return sb.toString();
    }

    /** 意見因子：同特質每個 +8（上限+16）、互斥每組 -10。回傳因子清單供拆解顯示。 */
    public static List<Relations.Factor> opinionFactors(List<String> mine, List<String> theirs) {
        java.util.List<Relations.Factor> out = new java.util.ArrayList<>();
        if (mine == null || theirs == null) return out;
        int same = 0;
        for (String id : mine) {
            Trait t = ALL.get(id);
            if (t == null) continue;
            if (theirs.contains(id) && same < 16) { out.add(new Relations.Factor("同特質・" + t.name(), 8)); same += 8; }
            else if (theirs.contains(t.opposite())) {
                out.add(new Relations.Factor("特質相剋・" + t.name() + "vs" + ALL.get(t.opposite()).name(), -10));
            }
        }
        return out;
    }

    // ---- 機制參數（單一真相來源）----
    public static int patienceMaxDelta(List<String> t) {
        return (has(t, "chatty") ? 20 : 0) + (has(t, "quiet") ? -15 : 0);
    }
    public static double priceMult(List<String> t) {
        double m = 1.0;
        if (has(t, "greedy")) m *= 1.2;
        if (has(t, "content")) m *= 0.9;
        if (has(t, "cunning")) m *= 1.1;
        return m;
    }
    public static int secretThresholdDelta(List<String> t) {
        return (has(t, "honest") ? -20 : 0) + (has(t, "cunning") ? 20 : 0);
    }
    public static int attackAffinityPenalty(List<String> t) {
        if (has(t, "grudging")) return -25;
        if (has(t, "forgiving")) return -7;
        return -15;
    }
    public static double positiveGainMult(List<String> t) {
        if (has(t, "kind")) return 1.5;
        if (has(t, "ruthless")) return 0.5;
        return 1.0;
    }
    public static double gossipSpreadMult(List<String> t) {
        if (has(t, "smart")) return 1.5;
        if (has(t, "dull")) return 0.5;
        return 1.0;
    }
    public static int socialAvoidThreshold(List<String> t) {
        if (has(t, "timid")) return -20;
        if (has(t, "brave")) return -70;
        return -50;
    }
    public static double hirePriceMult(List<String> t) {
        return has(t, "rookie") ? 0.7 : 1.0;
    }
}
