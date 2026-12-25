package com.example.mynpc.core;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 行為模塊（1.11）：玩家在創建/編輯選單多選的行為開關，每個都對應實際機制，
 * 不是只有 prompt 文字。未設定（舊存檔/舊 GUI）時由 CustomNpc 依個性/弱點/職業
 * 推導預設；玩家一旦在選單選過就以選單為準（空選=全關）。
 */
public final class BehaviorModules {
    private BehaviorModules() {}

    public record Module(String id, String name, String mechanism) {}

    public static final Map<String, Module> ALL = new LinkedHashMap<>();
    static {
        add("retaliate", "惹毛就打", "壞脾氣且對惹他的人耐心歸零時攻擊對方");
        add("flee", "受傷逃跑", "受傷時往遠離攻擊者方向逃（多早逃看性格）");
        add("monster_flee", "怕怪後退", "敵對生物靠近時後退拉開距離、不主動打");
        add("dark_home", "怕黑回家", "天黑自動回家（怕黑弱點自動帶）");
        add("thunder_home", "怕雷回家", "打雷自動回家躲（怕雷弱點自動帶）");
        add("guard_post", "守點打怪", "守著家點，怪物靠近就打、跑遠就放棄（距離看性格）");
        add("patrol_area", "巡邏周邊", "在家點周邊巡邏走動（不改預設行為）");
        add("follow_player", "主動跟隨", "沒僱傭時跟著最近的玩家走（保持 3 格）");
    }

    private static void add(String id, String name, String mechanism) {
        ALL.put(id, new Module(id, name, mechanism));
    }

    /** 驗證模塊清單：未知丟棄、去重、順序固定。 */
    public static Set<String> sanitize(Iterable<String> ids) {
        Set<String> out = new LinkedHashSet<>();
        if (ids == null) return out;
        Set<String> raw = new LinkedHashSet<>();
        for (String id : ids) if (id != null) raw.add(id.strip().toLowerCase());
        for (String id : ALL.keySet()) if (raw.contains(id)) out.add(id);
        return out;
    }

    /** CSV（逗號分隔，也收中文名）轉模塊集合；null=欄位缺席（不覆寫）。 */
    public static Set<String> parseCsv(String csv) {
        if (csv == null) return null;
        Set<String> raw = new LinkedHashSet<>();
        for (String tok : csv.split("[,，、\\s]+")) {
            String t = tok.strip();
            if (t.isEmpty()) continue;
            if (ALL.containsKey(t.toLowerCase())) { raw.add(t.toLowerCase()); continue; }
            for (Module m : ALL.values()) if (m.name().equals(t)) raw.add(m.id());
        }
        return sanitize(raw);
    }

    public static String toCsv(Set<String> modules) {
        return String.join(",", sanitize(modules));
    }

    public static String names(Set<String> modules) {
        if (modules == null || modules.isEmpty()) return "無";
        StringBuilder sb = new StringBuilder();
        for (String id : sanitize(modules)) {
            if (!sb.isEmpty()) sb.append("、");
            sb.append(ALL.get(id).name());
        }
        return sb.isEmpty() ? "無" : sb.toString();
    }

    /**
     * 壞脾氣判定：脾氣值（temperament 0-4）>=3，或記仇/冷酷特質。
     * 好脾氣的人耐心歸零只拒絕、不動手（使用者定案：個性不好＋耐心0才打）。
     */
    public static boolean badTemper(int temperament, List<String> traits) {
        return temperament >= 3 || Traits.has(traits, "grudging") || Traits.has(traits, "ruthless");
    }

    /**
     * 未設定時的自動預設：依個性/弱點/職業推導，讓舊 NPC 不用重創就有效果。
     * 守衛預設守點＋巡邏；膽小預設怕怪後退＋受傷逃跑；壞脾氣預設惹毛就打。
     */
    public static Set<String> defaults(int temperament, List<String> traits, String profession,
                                       int weaknessDark, int weaknessThunder) {
        return defaults(temperament, traits, profession, weaknessDark, weaknessThunder, 0);
    }

    public static Set<String> defaults(int temperament, List<String> traits, String profession,
                                       int weaknessDark, int weaknessThunder, int weaknessMonster) {
        Set<String> out = new LinkedHashSet<>();
        if (badTemper(temperament, traits)) out.add("retaliate");
        if (Traits.has(traits, "timid")) { out.add("flee"); out.add("monster_flee"); }
        if (weaknessDark >= 2) out.add("dark_home");
        if (weaknessThunder >= 2) out.add("thunder_home");
        if (weaknessMonster >= 2) out.add("monster_flee");
        if ("守衛".equals(profession)) { out.add("guard_post"); out.add("patrol_area"); }
        return sanitize(out);
    }
}
