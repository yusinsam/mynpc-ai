package com.example.mynpc.platform.spawn;

import com.example.mynpc.core.Factions;
import com.example.mynpc.core.Traits;
import com.example.mynpc.platform.config.PresetStore;
import com.example.mynpc.platform.config.ProfessionPreset;
import com.example.mynpc.platform.entity.CustomNpc;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.List;

import com.mojang.logging.LogUtils;
import org.slf4j.Logger;

/**
 * 1.7 GUI 進階欄位（職業/特質/耐心/秘密/勢力）的 Server 端解析與套用。
 * Client 傳 JSON 字串，這裡全部重新驗證（不信任 Client）：未知職業丟棄、
 * 特質互斥 sanitize、耐心夾 20~100、秘密只存 topic+evade。
 */
public record AdvancedOptions(String professionId, List<String> traits, int patience,
                              String secretTopic, String secretEvade, String factionId,
                              String weaknesses) {

    /** weaknesses=null 表示封包沒帶欄位（舊 GUI）：不覆寫既有弱點，凱怕水保底不壞。 */
    private static final Logger LOGGER = LogUtils.getLogger();

    public static final AdvancedOptions DEFAULT =
            new AdvancedOptions("villager", List.of(), 65, "", "", "none", null);

    public static AdvancedOptions parse(String json) {
        if (json == null || json.isBlank()) return DEFAULT;
        try {
            JsonObject o = JsonParser.parseString(json).getAsJsonObject();
            String prof = str(o, "professionId");
            // 1.8.4：已知職業 id 絕不靜默降級村民（牧師賣麵包根因）；
            // config 缺檔由 PresetStore 內建 fallback 補，只有完全未知 id 才退村民。
            java.util.Set<String> known = java.util.Set.of("villager", "merchant", "mercenary",
                    "guard", "wanderer", "blacksmith", "herbalist", "fortuneteller", "priest");
            if (!known.contains(prof) && PresetStore.profession(prof) == null) prof = "villager";
            List<String> traits = new ArrayList<>();
            if (o.has("traits") && o.get("traits").isJsonArray()) {
                JsonArray arr = o.getAsJsonArray("traits");
                for (JsonElement el : arr) if (el.isJsonPrimitive()) traits.add(el.getAsString());
            }
            int patience = o.has("patience") ? o.get("patience").getAsInt() : 65;
            patience = Math.max(20, Math.min(100, patience));
            String topic = cut(str(o, "secretTopic"), 60);
            String evade = cut(str(o, "secretEvade"), 80);
            String faction = Factions.sanitize(str(o, "factionId"));
            return new AdvancedOptions(prof, Traits.sanitize(traits), patience, topic, evade, faction,
                    parseWeaknesses(o));
        } catch (Exception e) {
            return DEFAULT;
        }
    }

    /**
     * 弱點多選編碼：{"weaknesses":"water,fire"}（水/火/雷/暗，逗號分隔；
     * 也收陣列 ["water","fire"] 與中文 水/火/雷/暗）。欄位缺席回 null=不覆寫；
     * 帶空字串=明確無弱點。未知 token 丟棄、去重、順序固定 water,fire,thunder,dark。
     */
    private static String parseWeaknesses(JsonObject o) {
        String key = o.has("weaknesses") ? "weaknesses" : o.has("weakness") ? "weakness" : null;
        if (key == null) return null;
        java.util.Set<String> sel = new java.util.HashSet<>();
        try {
            JsonElement el = o.get(key);
            List<String> raw = new ArrayList<>();
            if (el.isJsonArray()) {
                for (JsonElement e : el.getAsJsonArray()) if (e.isJsonPrimitive()) raw.add(e.getAsString());
            } else if (el.isJsonPrimitive()) {
                raw.add(el.getAsString());
            }
            for (String part : raw) {
                for (String tok : part.split("[,，、\s]+")) {
                    switch (tok.strip().toLowerCase()) {
                        case "water", "水", "怕水" -> sel.add("water");
                        case "fire", "火", "怕火" -> sel.add("fire");
                        case "thunder", "雷", "怕雷", "打雷" -> sel.add("thunder");
                        case "dark", "暗", "怕黑", "黑" -> sel.add("dark");
                        default -> { }
                    }
                }
            }
        } catch (Exception ignored) { }
        List<String> ordered = new ArrayList<>();
        for (String w : List.of("water", "fire", "thunder", "dark")) if (sel.contains(w)) ordered.add(w);
        return String.join(",", ordered);
    }

    private static String str(JsonObject o, String key) {
        try { return o.has(key) ? o.get(key).getAsString().strip() : ""; }
        catch (Exception e) { return ""; }
    }

    private static String cut(String s, int max) {
        return s.length() > max ? s.substring(0, max) : s;
    }

    /** 套到活體：職業（行為/作息/交易任務僱傭套餐）、特質、耐心、秘密、勢力。 */
    public void applyTo(CustomNpc npc) {
        ProfessionPreset prof = PresetStore.profession(professionId);
        if (prof != null) {
            npc.setProfession(prof.name());
            npc.setProfessionId(prof.id(), prof.activityRadius());
            try {
                npc.setBehavior(CustomNpc.Behavior.valueOf(prof.defaultBehavior()), null);
            } catch (IllegalArgumentException ignored) { }
            npc.applyProfessionPackage(prof);
        }
        npc.setTraits(traits);
        npc.setPatienceMax(patience);
        npc.setSecretTopic(secretTopic, secretEvade);
        npc.setFactionId(factionId);
        if (weaknesses != null) npc.setWeaknesses(weaknesses);
        if ("priest".equals(professionId)) {
            // 防線三：就算職業模板全掛，牧師也清交易表、開復活，永不賣麵包。
            npc.setCanRevive(true);
            if (prof == null) npc.applyPriestFallback();
        }
        // 診斷 log：GUI 創建/編輯套職業的實際結果（牧師賣麵包排錯用，一行看穿）
        LOGGER.info("[MyNPC] advanced applied npc={} professionId={} profession={} trades={} canTrade={} canRevive={}",
                npc.getNpcName(), professionId, npc.getData().profession,
                npc.tradeCount(), npc.canTrade(), npc.canRevive());
    }

    /** 編輯畫面預填 JSON。 */
    public static String toJson(CustomNpc npc) {
        JsonObject o = new JsonObject();
        o.addProperty("professionId", npc.getProfessionId().isBlank() ? "villager" : npc.getProfessionId());
        JsonArray arr = new JsonArray();
        npc.getTraits().forEach(arr::add);
        o.add("traits", arr);
        o.addProperty("patience", npc.getPatienceMax());
        o.addProperty("secretTopic", npc.getSecretTopic());
        o.addProperty("secretEvade", npc.getSecrets().isEmpty() ? "" : npc.getSecrets().get(0).evade());
        o.addProperty("factionId", npc.getFactionId());
        o.addProperty("weaknesses", npc.weaknessString());
        return o.toString();
    }
}
