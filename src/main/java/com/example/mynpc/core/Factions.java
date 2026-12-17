package com.example.mynpc.core;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 勢力外交簡化版（1.7，WorldBox 借鑑組長定案）：只做勢力 ID＋勢力間關係表，
 * 直接當意見因子一項（同勢力 +10、友好 +5、敵對 -40），不做忠誠浮動與叛變。
 * 守衛對敵對勢力警戒、商人不賣給敵對勢力成員由行為層讀 stance()。
 */
public final class Factions {
    private Factions() {}

    public record Faction(String id, String name, String desc) {}

    public static final Map<String, Faction> ALL = new LinkedHashMap<>();
    static {
        add("none", "無勢力", "不屬於任何勢力");
        add("river_village", "河邊村", "河邊村村民與守衛");
        add("holy_church", "聖光教會", "聖光教堂與牧師");
        add("kingdom", "艾爾蘭王國", "王國官方與貴族");
        add("wasteland_gang", "鏽原幫派", "廢土幫派");
        add("scavengers", "拾荒者", "廢土拾荒與行商");
        add("guild", "商會", "商人與工匠行會");
        add("fog_harbor", "霧港", "霧港居民與船家");
        add("snowline", "雪線驛站", "雪線驛站與嚮導");
    }

    private static void add(String id, String name, String desc) {
        ALL.put(id, new Faction(id, name, desc));
    }

    /** 勢力間立場：+1 友好、0 中立、-1 敵對。對稱表，只寫一半。 */
    private static final Map<String, Integer> STANCE = new LinkedHashMap<>();
    static {
        pair("river_village", "holy_church", 1);
        pair("river_village", "kingdom", 1);
        pair("river_village", "guild", 1);
        pair("river_village", "wasteland_gang", -1);
        pair("holy_church", "kingdom", 1);
        pair("holy_church", "wasteland_gang", -1);
        pair("kingdom", "wasteland_gang", -1);
        pair("kingdom", "scavengers", -1);
        pair("guild", "scavengers", 1);
        pair("wasteland_gang", "scavengers", -1);
        pair("guild", "wasteland_gang", -1);
        pair("fog_harbor", "guild", 1);
        pair("snowline", "guild", 1);
        pair("snowline", "river_village", 1);
    }

    private static void pair(String a, String b, int v) {
        STANCE.put(a + "|" + b, v);
        STANCE.put(b + "|" + a, v);
    }

    /** 自訂勢力：custom:<名稱>，名稱清理長度上限 16、去分隔符與控制字元。 */
    public static String sanitize(String id) {
        if (id == null) return "none";
        if (ALL.containsKey(id)) return id;
        if (id.startsWith("custom:")) {
            String n = id.substring(7).replace("|", "").replaceAll("\\p{Cntrl}", "").strip();
            if (n.length() > 16) n = n.substring(0, 16);
            return n.isEmpty() ? "none" : "custom:" + n;
        }
        return "none";
    }

    public static String name(String id) {
        String s = sanitize(id);
        if (s.startsWith("custom:")) return s.substring(7);
        Faction f = ALL.get(s);
        return f == null ? "無勢力" : f.name();
    }

    public static int stance(String a, String b) {
        a = sanitize(a); b = sanitize(b);
        if ("none".equals(a) || "none".equals(b)) return 0;
        if (a.equals(b)) return 2; // 同勢力
        return STANCE.getOrDefault(a + "|" + b, 0);
    }

    /** 意見因子：同勢力 +10、友好 +5、敵對 -40（組長定案數字）。 */
    public static List<Relations.Factor> opinionFactors(String mine, String theirs) {
        int s = stance(mine, theirs);
        if (s == 2) return List.of(new Relations.Factor("同勢力・" + name(mine), 10));
        if (s == 1) return List.of(new Relations.Factor("勢力友好・" + name(mine) + "與" + name(theirs), 5));
        if (s == -1) return List.of(new Relations.Factor("勢力敵對・" + name(mine) + "與" + name(theirs), -40));
        return List.of();
    }

    public static java.util.List<String> hostileNames(String id) {
        id = sanitize(id);
        java.util.List<String> out = new java.util.ArrayList<>();
        for (Faction f : ALL.values()) {
            if (stance(id, f.id()) == -1) out.add(f.name());
        }
        return out;
    }

    public static String promptLine(String id) {
        id = sanitize(id);
        if ("none".equals(id)) return "";
        return "你屬於「" + name(id) + "」勢力，對敵對勢力的人保持戒心。";
    }
}
