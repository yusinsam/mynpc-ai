package com.example.mynpc.core;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Slice4：街道事件台詞/名字覆寫（core 純解析，L1 可測）。
 *
 * 檔案：config/mynpc/encounters/cyberpunk.json（/mynpc pack cyberpunk 寫入，
 * /mynpc reload 生效）。格式：
 * {
 *   "formatVersion": 1, "id": "cyberpunk",
 *   "skeletons": {
 *     "ambush":  {"opening": "...", "names": {"victim": ["..."], "robber": ["..."]},
 *                 "professions": {"victim": "...", "robber": "..."},
 *                 "personas": {"victim": "...", "robber": "..."}},
 *     "ask":     {"opening": "...", "names": {"traveler": ["..."]}, ...},
 *     "dispute": {"opening": "...", "names": {"vendor": ["..."], "customer": ["..."]}, ...}
 *   },
 *   "options": {"help": "...", "pay": "...", ...},
 *   "lines":   {"ambush_pay_done": "...", ...}
 * }
 *
 * 紅線：壞檔（JSON 壞/型別錯/空字串）一律 fallback 內建預設台詞，絕不崩；
 * 只覆寫台詞與名字，不碰冷卻/零方塊/臨時 NPC 不存檔等事件規則。
 * 沒寫的槽位逐項用預設（部分覆寫合法）。
 */
public final class EncounterLines {
    private final String packId;
    private final Map<String, String> openings;
    private final Map<String, Map<String, List<String>>> names;
    private final Map<String, Map<String, String>> professions;
    private final Map<String, Map<String, String>> personas;
    private final Map<String, String> options;
    private final Map<String, String> lines;

    private EncounterLines(String packId, Map<String, String> openings,
                           Map<String, Map<String, List<String>>> names,
                           Map<String, Map<String, String>> professions,
                           Map<String, Map<String, String>> personas,
                           Map<String, String> options, Map<String, String> lines) {
        this.packId = packId;
        this.openings = openings;
        this.names = names;
        this.professions = professions;
        this.personas = personas;
        this.options = options;
        this.lines = lines;
    }

    /** 內建預設（與 Slice3 硬編台詞一致；無覆寫檔時行為不變）。 */
    public static final EncounterLines DEFAULT = buildDefault();

    private static EncounterLines buildDefault() {
        Map<String, String> openings = new LinkedHashMap<>();
        openings.put("ambush", "救命啊！有人攔路搶劫！");
        openings.put("ask", "不好意思，請問往最近的城鎮怎麼走？我這裡也有點乾糧可以賣……");
        openings.put("dispute", "你明明多收我錢！／我哪有！你自己算錯了！（兩個人吵起來了）");
        Map<String, Map<String, List<String>>> names = new LinkedHashMap<>();
        names.put("ambush", Map.of(
                "victim", List.of("阿梅", "小帆", "阿哲", "小霧"),
                "robber", List.of("劫匪甲", "劫匪乙")));
        names.put("ask", Map.of(
                "traveler", List.of("阿拓", "小葵", "老陳", "阿寧", "小石")));
        names.put("dispute", Map.of(
                "vendor", List.of("攤販阿福"),
                "customer", List.of("顧客小蘭")));
        Map<String, Map<String, String>> professions = new LinkedHashMap<>();
        professions.put("ambush", Map.of("victim", "旅人", "robber", "劫匪"));
        professions.put("ask", Map.of("traveler", "旅人"));
        professions.put("dispute", Map.of("vendor", "商人", "customer", "村民"));
        Map<String, Map<String, String>> personas = new LinkedHashMap<>();
        personas.put("ambush", Map.of(
                "victim", "趕路的旅人，身上帶著一點盤纏，被劫匪堵住很害怕。",
                "robber", "攔路搶劫的劫匪，欺軟怕硬。"));
        personas.put("ask", Map.of(
                "traveler", "路過的旅人，迷了路，也帶著一點乾糧想換盤纏。"));
        personas.put("dispute", Map.of(
                "vendor", "在街邊擺攤的攤販，覺得客人賴帳。",
                "customer", "買東西的顧客，覺得攤販多收錢。"));
        return new EncounterLines("", openings, names, professions, personas, Map.of(), Map.of());
    }

    /** 骨架 key：ambush/ask/dispute（JSON 與台詞槽位共用）。 */
    public static String skeletonKey(EncounterPolicy.Skeleton s) {
        return switch (s) {
            case AMBUSH_RESCUE -> "ambush";
            case ASK_OR_TRADE -> "ask";
            case DISPUTE -> "dispute";
        };
    }

    /** 覆寫包 id（空字串=內建預設台詞）。 */
    public String packId() { return packId; }

    public boolean isOverride() { return !packId.isBlank(); }

    public String opening(EncounterPolicy.Skeleton s) {
        String v = openings.get(skeletonKey(s));
        return v == null || v.isBlank() ? DEFAULT.openings.get(skeletonKey(s)) : v;
    }

    /** 依 index 從名字清單挑一（呼叫端傳隨機數）；清單空/缺用預設。 */
    public String name(EncounterPolicy.Skeleton s, String role, int index) {
        List<String> list = names.getOrDefault(skeletonKey(s), Map.of()).get(role);
        if (list == null || list.isEmpty()) {
            list = DEFAULT.names.getOrDefault(skeletonKey(s), Map.of()).getOrDefault(role, List.of(role));
        }
        return list.get(Math.floorMod(index, list.size()));
    }

    public String profession(EncounterPolicy.Skeleton s, String role) {
        String v = professions.getOrDefault(skeletonKey(s), Map.of()).get(role);
        if (v == null || v.isBlank()) {
            v = DEFAULT.professions.getOrDefault(skeletonKey(s), Map.of()).getOrDefault(role, role);
        }
        return v;
    }

    public String persona(EncounterPolicy.Skeleton s, String role) {
        String v = personas.getOrDefault(skeletonKey(s), Map.of()).get(role);
        if (v == null || v.isBlank()) {
            v = DEFAULT.personas.getOrDefault(skeletonKey(s), Map.of()).getOrDefault(role, "");
        }
        return v;
    }

    /** 結果台詞槽位：沒覆寫回呼叫端給的預設原文（Slice3 行為不變）。 */
    public String line(String key, String fallback) {
        String v = lines.get(key);
        return v == null || v.isBlank() ? fallback : v;
    }

    /** 選項標籤槽位：沒覆寫回預設標籤。 */
    public String option(String key, String fallback) {
        String v = options.get(key);
        return v == null || v.isBlank() ? fallback : v;
    }

    /**
     * 解析覆寫 JSON。任何壞掉（null/空/JSON 壞/根不是物件）回 DEFAULT；
     * 個別槽位型別錯/空字串只跳過該槽位，其餘照用。
     */
    public static EncounterLines parse(String json) {
        if (json == null || json.isBlank()) return DEFAULT;
        try {
            JsonElement rootEl = JsonParser.parseString(json);
            if (!rootEl.isJsonObject()) return DEFAULT;
            JsonObject root = rootEl.getAsJsonObject();
            String id = str(root, "id");
            if (id.isBlank()) id = "custom";
            Map<String, String> openings = new LinkedHashMap<>(DEFAULT.openings);
            Map<String, Map<String, List<String>>> names = new LinkedHashMap<>();
            Map<String, Map<String, String>> professions = new LinkedHashMap<>();
            Map<String, Map<String, String>> personas = new LinkedHashMap<>();
            if (root.has("skeletons") && root.get("skeletons").isJsonObject()) {
                for (Map.Entry<String, JsonElement> e
                        : root.getAsJsonObject("skeletons").entrySet()) {
                    if (!e.getValue().isJsonObject()) continue;
                    String sk = e.getKey();
                    JsonObject o = e.getValue().getAsJsonObject();
                    String opening = str(o, "opening");
                    if (!opening.isBlank()) openings.put(sk, opening);
                    Map<String, List<String>> nameMap = parseNameMap(o);
                    if (!nameMap.isEmpty()) names.put(sk, nameMap);
                    Map<String, String> profMap = parseStrMap(o, "professions");
                    if (!profMap.isEmpty()) professions.put(sk, profMap);
                    Map<String, String> personaMap = parseStrMap(o, "personas");
                    if (!personaMap.isEmpty()) personas.put(sk, personaMap);
                }
            }
            return new EncounterLines(id, openings, names, professions, personas,
                    parseStrMap(root, "options"), parseStrMap(root, "lines"));
        } catch (Exception ex) {
            return DEFAULT;
        }
    }

    private static Map<String, List<String>> parseNameMap(JsonObject skeleton) {
        Map<String, List<String>> out = new LinkedHashMap<>();
        if (!skeleton.has("names") || !skeleton.get("names").isJsonObject()) return out;
        for (Map.Entry<String, JsonElement> e : skeleton.getAsJsonObject("names").entrySet()) {
            List<String> list = new ArrayList<>();
            if (e.getValue().isJsonArray()) {
                for (JsonElement el : e.getValue().getAsJsonArray()) {
                    if (el.isJsonPrimitive()) {
                        String v = el.getAsString().strip();
                        if (!v.isBlank()) list.add(v);
                    }
                }
            } else if (e.getValue().isJsonPrimitive()) {
                String v = e.getValue().getAsString().strip();
                if (!v.isBlank()) list.add(v);
            }
            if (!list.isEmpty()) out.put(e.getKey(), List.copyOf(list));
        }
        return out;
    }

    private static Map<String, String> parseStrMap(JsonObject parent, String key) {
        Map<String, String> out = new LinkedHashMap<>();
        if (!parent.has(key) || !parent.get(key).isJsonObject()) return out;
        for (Map.Entry<String, JsonElement> e : parent.getAsJsonObject(key).entrySet()) {
            if (!e.getValue().isJsonPrimitive()) continue;
            String v = e.getValue().getAsString().strip();
            if (!v.isBlank()) out.put(e.getKey(), v);
        }
        return out;
    }

    private static String str(JsonObject o, String key) {
        try {
            return o.has(key) && o.get(key).isJsonPrimitive() ? o.get(key).getAsString().strip() : "";
        } catch (Exception e) {
            return "";
        }
    }
}
