package com.example.mynpc.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 創建／編輯畫面可選的關係種類（core 純 Java）。玩家只選白話種類，
 * 好感、標籤、給 AI 的說明都由這裡決定，Client 不能自己送數字。
 *
 * 關係仍是有向邊。玩家替 A 選「A 怎麼看 B」時，B 對 A 若還沒有看法就自動補一條
 * 對應的邊（因子名標 {@link #FACTOR_AUTO}）；B 已有模板寫好的或玩家設過的看法，一律不動。
 */
public final class RelationKinds {
    private RelationKinds() {
    }

    /** 不認識＝沒有邊。 */
    public static final String NONE = "none";
    /** 模板或指令寫的關係，不在選單種類內；畫面顯示原文，沒改就不覆寫。 */
    public static final String CUSTOM = "custom";
    /** 畫面最多列幾位（已有關係的優先，再來是近的）。 */
    public static final int MAX_LISTED = 60;
    public static final String FACTOR_PLAYER = "玩家設定";
    public static final String FACTOR_AUTO = "對方先認識";

    /**
     * @param reverseId 對方沒有看法時，自動補上的那一條用哪一種
     * @param note      進 AI prompt 的一句話（prompt 不帶種類名稱與數字，靠這句才知道是家人還是鄰居）
     * @param effect    畫面狀態行的白話說明
     */
    public record Kind(String id, String label, int affinity, List<String> tags,
                       String reverseId, String note, String effect) {
        public boolean isNone() {
            return NONE.equals(id);
        }
    }

    public static final Map<String, Kind> ALL;
    static {
        Map<String, Kind> m = new LinkedHashMap<>();
        put(m, new Kind(NONE, "不認識", 0, List.of(), NONE, "", "兩人沒有關係，八卦不會直接傳過去"));
        put(m, new Kind("known", "認識", 0, List.of(), "known",
                "你們認識，沒有特別的交情。", "會聽說對方的事，但不會因此改變對你的態度"));
        put(m, new Kind("family", "家人", 60, List.of("家人"), "family",
                "你們是家人。", "消息最靈通；你幫他、傷他，家人都會記在你頭上"));
        put(m, new Kind("friend", "朋友", 35, List.of(), "friend",
                "你們是朋友。", "會打招呼；你幫他、傷他，朋友都會記在你頭上"));
        put(m, new Kind("neighbor", "鄰居", 10, List.of("鄰居"), "neighbor",
                "你們是鄰居。", "會打招呼，消息靈通，但不會幫對方出頭"));
        put(m, new Kind("business", "生意往來", 10, List.of("生意往來"), "business",
                "你們有生意往來。", "會打招呼，偶爾聽說對方的事"));
        put(m, new Kind("admire", "敬佩", 40, List.of("敬佩"), "known",
                "你很敬佩他。", "你傷了他敬佩的人，他會很不高興"));
        put(m, new Kind("fear", "怕他", -10, List.of("怕"), "known",
                "你有點怕他。", "看到對方會緊張站直"));
        put(m, new Kind("rival", "冤家", -50, List.of(), "rival",
                "你們是冤家，見面就不對盤。", "會避開對方；你教訓他的冤家，他反而高興"));
        ALL = Collections.unmodifiableMap(m);
    }

    private static void put(Map<String, Kind> m, Kind k) {
        m.put(k.id(), k);
    }

    public static Optional<Kind> byId(String id) {
        return Optional.ofNullable(id == null ? null : ALL.get(id));
    }

    /** 現有的邊對應哪個選單種類；沒有邊=none，模板／指令寫的=custom。 */
    public static String idOf(Relations.Edge edge) {
        if (edge == null) return NONE;
        for (Kind k : ALL.values()) {
            if (!k.isNone() && k.label().equals(edge.type()) && k.note().equals(edge.note())) return k.id();
        }
        return CUSTOM;
    }

    /** 自動補上、玩家沒動過的邊：跟著對方那邊一起改或移除。 */
    public static boolean isAuto(Relations.Edge edge) {
        return edge != null && FACTOR_AUTO.equals(edge.factors().get(0).name());
    }

    /** 玩家替 me 選了 kind 之後，me 對 other 的邊；empty=移除。舊邊聽過的事與模板 id 保留。 */
    public static Optional<Relations.Edge> chosen(Kind kind, String otherUuid, String otherName,
                                                  Relations.Edge old) {
        return kind.isNone() ? Optional.empty()
                : Optional.of(build(kind, FACTOR_PLAYER, otherUuid, otherName, old));
    }

    /** 對方看 me 的邊該變成什麼；empty=不該有。只動自動補的，手寫或玩家設過的原樣保留。 */
    public static Optional<Relations.Edge> mirrored(Kind kind, String meUuid, String meName,
                                                    Relations.Edge theirs) {
        if (theirs != null && !isAuto(theirs)) return Optional.of(theirs);
        Kind reverse = ALL.get(kind.reverseId());
        return reverse.isNone() ? Optional.empty()
                : Optional.of(build(reverse, FACTOR_AUTO, meUuid, meName, theirs));
    }

    private static Relations.Edge build(Kind k, String factor, String uuid, String name,
                                        Relations.Edge old) {
        return new Relations.Edge(uuid, old == null ? "" : old.toTemplateId(), name,
                List.of(new Relations.Factor(factor, k.affinity())), k.label(), k.tags(), k.note(),
                old == null ? List.of() : old.knownFacts(), false);
    }

    /**
     * 對方沒載入時，自動補的邊只能先寫進名冊；他載入時用這裡併回活體。
     * 每次改完活體都會同步名冊，所以兩邊的自動邊不一致只代表「卸載期間被改過」，以名冊為準；
     * 手寫與玩家設過的邊以活體為準。
     */
    public static List<Relations.Edge> mergeAuto(List<Relations.Edge> live, List<Relations.Edge> registered) {
        List<Relations.Edge> out = new ArrayList<>();
        for (Relations.Edge mine : live) {
            Relations.Edge reg = isAuto(mine) ? find(registered, mine.toUuid()) : mine;
            if (reg == null) continue;
            out.add(isAuto(reg) && !reg.type().equals(mine.type()) ? reg : mine);
        }
        for (Relations.Edge reg : registered) {
            if (out.size() >= Relations.MAX_EDGES) break;
            if (isAuto(reg) && find(live, reg.toUuid()) == null) out.add(reg);
        }
        return out;
    }

    private static Relations.Edge find(List<Relations.Edge> edges, String uuid) {
        return edges.stream().filter(e -> e.toUuid().equals(uuid)).findFirst().orElse(null);
    }

    /** Server 端清洗 Client 送來的選擇：非 UUID、未知種類丟棄，最多 {@link Relations#MAX_EDGES} 筆。 */
    public static Map<String, String> sanitize(Map<String, String> raw) {
        Map<String, String> out = new LinkedHashMap<>();
        if (raw == null) return out;
        for (var e : raw.entrySet()) {
            if (out.size() >= Relations.MAX_EDGES) break;
            if (e.getKey() == null || !ALL.containsKey(e.getValue() == null ? "" : e.getValue())) continue;
            try {
                out.put(java.util.UUID.fromString(e.getKey()).toString(), e.getValue());
            } catch (IllegalArgumentException notUuid) {
                continue;
            }
        }
        return out;
    }
}
