package com.example.mynpc.platform.spawn;

import com.example.mynpc.core.BehaviorModules;
import com.example.mynpc.core.Depth;
import com.example.mynpc.platform.config.EconomyPreset;
import com.example.mynpc.core.Factions;
import com.example.mynpc.core.Traits;
import com.example.mynpc.core.TradeItemPolicy;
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
                              String weaknesses, String behavior, String behaviorModules,
                              Depth.Schedule schedule, List<EconomyPreset.TradeDef> trades,
                              String skinModel, Interactions interactions, Integer maxHealth) {
    /** 1.15 身分互動多選：四開關獨立可同時開；null=封包沒帶（依職業預設不覆寫）。 */
    public record Interactions(boolean trade, boolean hire, boolean quest, boolean revive) {}
    // schedule/trades=null 表示封包沒帶（依職業預設不覆寫）；trades 空清單=明確不賣

    /** weaknesses=null 表示封包沒帶欄位（舊 GUI）：不覆寫既有弱點，凱怕水保底不壞。 */
    private static final Logger LOGGER = LogUtils.getLogger();

    public static final AdvancedOptions DEFAULT =
            new AdvancedOptions("villager", List.of(), 65, "", "", "none", null, null, null, null, null, null, null, null);

    public static AdvancedOptions parse(String json) {
        if (json == null || json.isBlank()) return DEFAULT;
        // 1.13 防呆：extraJson 大小上限，防惡意 client 塞爆
        if (json.length() > 8192) { LOGGER.warn("[MyNPC] extraJson too large len={}", json.length()); return DEFAULT; }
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
            String skinModel = o.has("skinModel")
                    ? com.example.mynpc.core.SkinModel.sanitize(str(o, "skinModel")).id() : null;
            return new AdvancedOptions(prof, Traits.sanitize(traits), patience, topic, evade, faction,
                    parseWeaknesses(o), parseBehavior(o), parseModules(o),
                    parseSchedule(o), parseTrades(o), skinModel,
                    parseInteractions(o), parseMaxHealth(o));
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

    /** 預設行為：欄位缺席/空/未知=null（依職業預設，不覆寫）；白名單外丟棄。 */
    private static String parseBehavior(JsonObject o) {
        if (!o.has("behavior")) return null;
        String b = str(o, "behavior").toUpperCase();
        return switch (b) {
            case "SCHEDULE", "FOLLOW", "PATROL", "STAY", "HOME", "WANDER" -> b;
            default -> null;
        };
    }

    /** 行為模塊：欄位缺席=null（自動推導）；帶字串（含空=全關）以選單為準，未知 token 丟棄。 */
    private static String parseModules(JsonObject o) {
        if (!o.has("behaviorModules")) return null;
        java.util.Set<String> mods = BehaviorModules.parseCsv(str(o, "behaviorModules"));
        return mods == null ? null : BehaviorModules.toCsv(mods);
    }


    // ---- 1.12 作息自訂：GUI 送小時（0-23 時鐘），Server 換 dayTime 並夾限 ----
    /** 時鐘小時 -> dayTime tick（0 tick=清晨 6 點）。 */
    public static int hourToTick(int hour) {
        return Math.floorMod(hour - 6, 24) * 1000;
    }
    public static int tickToHour(int tick) {
        return (Math.floorMod(tick, 24000) / 1000 + 6) % 24;
    }
    /** 工作/休息/睡覺三段：工作 workStart-workEnd、休息 workEnd-sleepStart、睡 sleepStart-workStart。 */
    public static Depth.Schedule scheduleFromHours(int workStart, int workEnd, int sleepStart) {
        return new Depth.Schedule(hourToTick(workStart), hourToTick(workEnd),
                hourToTick(workEnd), hourToTick(sleepStart),
                hourToTick(sleepStart), hourToTick(workStart)).clamped();
    }
    /** 1.13 防呆：指令/GUI 共用作息驗證，三段各至少 1 小時，非法回 null。 */
    public static Depth.Schedule scheduleFromHoursValid(int ws, int we, int ss) {
        ws = clampHour(ws); we = clampHour(we); ss = clampHour(ss);
        if (segLen(ws, we) < 1 || segLen(we, ss) < 1 || segLen(ss, ws) < 1) return null;
        return scheduleFromHours(ws, we, ss);
    }
    /** 作息預設選單；profession/未知回 null=依職業。 */
    public static Depth.Schedule schedulePreset(String id) {
        return switch (id == null ? "" : id.strip().toLowerCase()) {
            case "early" -> scheduleFromHours(6, 18, 22);      // 早起店家
            case "nightowl" -> scheduleFromHours(12, 2, 4);    // 夜貓子
            case "guard" -> scheduleFromHours(18, 6, 8);       // 守夜
            case "default" -> Depth.Schedule.DEFAULT;
            default -> null;
        };
    }
    private static Depth.Schedule parseSchedule(JsonObject o) {
        if (!o.has("schedule") || !o.get("schedule").isJsonObject()) return null;
        JsonObject s = o.getAsJsonObject("schedule");
        String preset = str(s, "preset");
        if (!preset.isBlank() && !"custom".equals(preset)) return schedulePreset(preset);
        int ws = clampHour(intOr(s, "workStart", 6));
        int we = clampHour(intOr(s, "workEnd", 18));
        int ss = clampHour(intOr(s, "sleepStart", 22));
        if (ws == we || we == ss || ss == ws) return null; // 三段重疊不合法，退職業預設
        // 1.13 防呆：每段至少 1 小時（>=1000 ticks），跨午夜用環形長度算
        if (segLen(ws, we) < 1 || segLen(we, ss) < 1 || segLen(ss, ws) < 1) return null;
        return scheduleFromHours(ws, we, ss);
    }
    private static int clampHour(int h) { return Math.floorMod(h, 24); }
    private static int segLen(int from, int to) { return Math.floorMod(to - from, 24); }
    private static int intOr(JsonObject o, String k, int def) {
        try { return o.has(k) ? o.get(k).getAsInt() : def; } catch (Exception e) { return def; }
    }

    // ---- 交易自訂（Slice 0 改註冊表放行＋黑名單，取代 1.12 白名單）----
    // GUI 快速選項仍列常用原版物品，但可賣範圍不限於此：
    // 任何命名空間物品只要存在於註冊表且不在黑名單（綠寶石/管理物品）就能上架，
    // 他牌食物模組物品因此可賣。Server 不信任 Client，逐筆重新驗證。
    public static final java.util.Set<String> TRADE_ITEMS = java.util.Set.of(
            "apple", "bread", "torch", "coal", "iron_ingot", "cake", "cookie",
            "pumpkin_pie", "cooked_beef", "sugar", "wheat", "egg", "milk_bucket",
            "iron_pickaxe", "iron_sword", "baked_potato", "carrot", "potato");

    /** 物品可否上架：政策（格式+黑名單）＋註冊表真的存在。 */
    public static boolean isSellableItem(String rawId) {
        String id = TradeItemPolicy.normalize(rawId);
        if (!TradeItemPolicy.isSellableId(id)) return false;
        var rl = net.minecraft.resources.ResourceLocation.tryParse(id);
        return rl != null && net.minecraft.core.registries.BuiltInRegistries.ITEM.containsKey(rl);
    }

    private static EconomyPreset.TradeDef trade(int emeralds, String sell, int count) {
        // 數量不超過該物品堆疊上限（蛋糕/工具=1），價格至少 1
        String sellId = TradeItemPolicy.normalize(sell);
        int maxStack = 64;
        try {
            var rl = net.minecraft.resources.ResourceLocation.tryParse(sellId);
            var item = rl == null ? null
                    : net.minecraft.core.registries.BuiltInRegistries.ITEM.get(rl);
            if (item != null) maxStack = new net.minecraft.world.item.ItemStack(item).getMaxStackSize();
        } catch (Exception ignored) { }
        return new EconomyPreset.TradeDef(
                new EconomyPreset.ItemDef("minecraft:emerald", Math.max(1, Math.min(64, emeralds))),
                null,
                new EconomyPreset.ItemDef(sellId, Math.max(1, Math.min(maxStack, count))),
                12, "daily").clamped();
    }
    /** 交易預設選單；profession/未知回 null=依職業，none=明確不賣。 */
    public static List<EconomyPreset.TradeDef> tradePreset(String id) {
        return switch (id == null ? "" : id.strip().toLowerCase()) {
            case "none" -> List.of();
            case "food" -> List.of(trade(1, "bread", 3), trade(1, "apple", 4),
                    trade(2, "cake", 1), trade(1, "cookie", 8));
            case "grocery" -> List.of(trade(1, "torch", 8), trade(1, "sugar", 6),
                    trade(1, "coal", 8), trade(1, "bread", 2));
            case "smith" -> List.of(trade(3, "iron_ingot", 2), trade(2, "iron_pickaxe", 1),
                    trade(1, "coal", 8), trade(4, "iron_sword", 1));
            default -> null;
        };
    }
    /** 1.16.1 自訂交易解析結果：被拒的每一筆都要能回報，不可靜默丟棄。 */
    public record TradeParseResult(List<EconomyPreset.TradeDef> trades, List<String> rejected) {}

    /** 自訂交易 csv：item:price:count,item:price:count（最多 16 筆）。
     *  不存在/黑名單/格式壞的筆進 rejected（含原因），呼叫端必須告知玩家。 */
    public static TradeParseResult parseCustomTradesCsvDetailed(String csv) {
        List<EconomyPreset.TradeDef> out = new ArrayList<>();
        List<String> rejected = new ArrayList<>();
        if (csv == null || csv.isBlank()) return new TradeParseResult(out, rejected);
        for (String part : csv.split(",")) {
            String token = part.strip();
            if (token.isEmpty()) continue;
            if (out.size() >= 16) { rejected.add(token + "（超過 16 筆上限）"); continue; }
            // 格式：item:價格:數量（原版）或 namespace:item:價格:數量（他牌模組）
            String[] f = token.split(":");
            String item;
            int price, count;
            if (f.length >= 4) {
                item = f[0].strip() + ":" + f[1].strip();
                price = parseInt(f[2], 1);
                count = parseInt(f[3], 1);
            } else {
                item = f[0].strip();
                price = f.length > 1 ? parseInt(f[1], 1) : 1;
                count = f.length > 2 ? parseInt(f[2], 1) : 1;
            }
            if (!isSellableItem(item)) {
                rejected.add(token + "（物品不存在或在黑名單）");
                continue;
            }
            out.add(trade(price, item, count));
        }
        return new TradeParseResult(out, rejected);
    }

    public static List<EconomyPreset.TradeDef> parseCustomTradesCsv(String csv) {
        TradeParseResult r = parseCustomTradesCsvDetailed(csv);
        if (!r.rejected().isEmpty())
            LOGGER.warn("[MyNPC] custom trades rejected={}", r.rejected());
        return r.trades();
    }
    private static int parseInt(String s, int def) {
        try { return Integer.parseInt(s.strip()); } catch (Exception e) { return def; }
    }
    private static List<EconomyPreset.TradeDef> parseTrades(JsonObject o) {
        if (!o.has("trades") || !o.get("trades").isJsonObject()) return null;
        JsonObject t = o.getAsJsonObject("trades");
        String preset = str(t, "preset");
        if (!preset.isBlank() && !"custom".equals(preset)) return tradePreset(preset);
        if (t.has("custom") && t.get("custom").isJsonArray()) {
            List<EconomyPreset.TradeDef> out = new ArrayList<>();
            for (JsonElement el : t.getAsJsonArray("custom")) {
                if (!el.isJsonObject()) continue;
                JsonObject c = el.getAsJsonObject();
                String item = str(c, "sell");
                if (!isSellableItem(item)) {
                    LOGGER.warn("[MyNPC] custom trade rejected (missing/blacklist) item={}", item);
                    continue;
                }
                out.add(trade(intOr(c, "price", 1), item, intOr(c, "count", 1)));
                if (out.size() >= 16) break;
            }
            return out;
        }
        return parseCustomTradesCsv(str(t, "customCsv"));
    }

    /** 互動多選解析：只認布林欄位，缺欄位當關；整個 interactions 缺席回 null 不覆寫。 */
    private static Interactions parseInteractions(JsonObject o) {
        if (!o.has("interactions") || !o.get("interactions").isJsonObject()) return null;
        JsonObject i = o.getAsJsonObject("interactions");
        return new Interactions(boolOr(i, "trade"), boolOr(i, "hire"),
                boolOr(i, "quest"), boolOr(i, "revive"));
    }
    private static boolean boolOr(JsonObject o, String k) {
        try { return o.has(k) && o.get(k).getAsBoolean(); } catch (Exception e) { return false; }
    }
    /** 血量上限：Server 夾限 1~200，不信任 Client；缺席回 null 不覆寫（舊 NPC 維持原值）。 */
    private static Integer parseMaxHealth(JsonObject o) {
        if (!o.has("maxHealth")) return null;
        try { return Math.max(1, Math.min(200, o.get("maxHealth").getAsInt())); }
        catch (Exception e) { return null; }
    }

    private static String str(JsonObject o, String key) {
        try { return o.has(key) ? o.get(key).getAsString().strip() : ""; }
        catch (Exception e) { return ""; }
    }

    private static String cut(String s, int max) {
        // 1.13 防呆：清控制字元/換行，防 prompt 分隔符注入
        String clean = s.replaceAll("\\p{Cntrl}", " ").replace("|", " ").strip();
        return clean.length() > max ? clean.substring(0, max) : clean;
    }

    /** 套到活體：職業（行為/作息/交易任務僱傭套餐）、特質、耐心、秘密、勢力。 */
    public void applyTo(CustomNpc npc) {
        ProfessionPreset prof = PresetStore.profession(professionId);
        // 1.13.1：編輯且職業沒換就不重套套餐，避免只改名字就重置任務/僱傭/裝備/脾氣
        if (prof != null && !prof.id().equals(npc.getProfessionId())) {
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
        // 1.11 行為模塊＋預設行為（在職業套餐之後套，玩家選的贏過職業預設）
        if (behaviorModules != null) npc.setBehaviorModules(BehaviorModules.parseCsv(behaviorModules));
        if (behavior != null) {
            try {
                CustomNpc.Behavior b = CustomNpc.Behavior.valueOf(behavior);
                // FOLLOW 的目標由呼叫端（創建/編輯的玩家）在 applyTo 後補上
                npc.setBehavior(b, b == CustomNpc.Behavior.FOLLOW ? npc.getFollowTarget() : null);
            } catch (IllegalArgumentException ignored) { }
        }
        // 1.12 作息/交易自訂在職業套餐之後套（玩家選的贏）；沒帶欄位不覆寫
        if (skinModel != null) npc.setSkinModel(skinModel);
        if (schedule != null) npc.setSchedule(schedule);
        if (trades != null) npc.setCustomTrades(trades);
        if ("priest".equals(professionId) && interactions == null) {
            // 防線三：沒在互動選單明確選過時，牧師清交易表、開復活，永不賣麵包。
            // 明確多選交易＋復活者走下面 applyInteractions，照玩家選的。
            npc.setCanRevive(true);
            if (prof == null) npc.applyPriestFallback();
        }
        // 1.15 身分互動多選＋血量最後套（玩家選的贏過職業套餐與牧師防線）
        if (interactions != null) {
            npc.applyInteractions(interactions.trade(), interactions.hire(),
                    interactions.quest(), interactions.revive());
        }
        if (maxHealth != null) npc.setBaseMaxHealth(maxHealth);
        // 診斷 log：GUI 創建/編輯套職業的實際結果（牧師賣麵包排錯用，一行看穿）
        LOGGER.info("[MyNPC] advanced applied npc={} professionId={} profession={} trades={} canTrade={} canHire={} canQuest={} canRevive={} baseMaxHealth={} health={}/{}",
                npc.getNpcName(), professionId, npc.getData().profession,
                npc.tradeCount(), npc.canTrade(), npc.canHire(), npc.hasQuests(), npc.canRevive(),
                npc.getBaseMaxHealth(), npc.getHealth(), npc.getMaxHealth());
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
        o.addProperty("behavior", npc.getBehavior().name());
        // 自動推導不送欄位：編輯存檔後仍依個性/弱點/職業推導，不被預填凍結
        if (npc.manualBehaviorModulesCsv() != null)
            o.addProperty("behaviorModules", npc.manualBehaviorModulesCsv());
        o.addProperty("skinModel", npc.getSkinModel());
        // 1.12 編輯預填：目前作息（小時）與交易表
        Depth.Schedule sc = npc.getSchedule();
        JsonObject sched = new JsonObject();
        sched.addProperty("preset", "custom");
        sched.addProperty("workStart", tickToHour(sc.workStart()));
        sched.addProperty("workEnd", tickToHour(sc.workEnd()));
        sched.addProperty("sleepStart", tickToHour(sc.sleepStart()));
        o.add("schedule", sched);
        JsonObject tradesObj = new JsonObject();
        tradesObj.addProperty("preset", "custom");
        JsonArray custom = new JsonArray();
        for (EconomyPreset.TradeDef d : npc.tradeDefs()) {
            JsonObject c = new JsonObject();
            c.addProperty("sell", d.sell().item().replace("minecraft:", ""));
            c.addProperty("price", d.buy().count());
            c.addProperty("count", d.sell().count());
            custom.add(c);
        }
        tradesObj.add("custom", custom);
        o.add("trades", tradesObj);
        // 1.15 編輯預填：目前互動開關（有效值）與血量上限
        JsonObject inter = new JsonObject();
        inter.addProperty("trade", npc.canTrade());
        inter.addProperty("hire", npc.canHire());
        inter.addProperty("quest", npc.hasQuests());
        inter.addProperty("revive", npc.canRevive());
        o.add("interactions", inter);
        o.addProperty("maxHealth", npc.getBaseMaxHealth());
        return o.toString();
    }
}
