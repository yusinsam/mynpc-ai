package com.example.mynpc.platform.config;

import com.example.mynpc.core.Depth;
import com.example.mynpc.core.MerchantMigration;
import com.example.mynpc.core.NpcData;
import com.example.mynpc.core.ParticleSkills;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.example.mynpc.core.WorldData;
import com.mojang.logging.LogUtils;
import net.neoforged.fml.loading.FMLPaths;
import org.slf4j.Logger;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * 第五步：世界觀與 NPC 模板的 config 載入（platform 層，碰檔案系統與 FML 路徑）。
 *
 * 位置：config/mynpc/worlds/*.json、config/mynpc/npcs/*.json
 * 第一次啟動（資料夾不存在）自動釋出內建範例；之後使用者改檔、刪檔都不會被覆蓋。
 * config 只存「模板」不存活體（組長結論）：活著的 NPC 資料走 NBT 跟存檔走，
 * 模板只是生成當下複製一份進實體，之後改模板不影響已生成的 NPC。
 *
 * 改完檔案不用重啟：/mynpc reload 重新讀取。
 */
public final class PresetStore {
    private static final Logger LOGGER = LogUtils.getLogger();

    private static final String[] DEFAULT_WORLDS = {
            "kingdom_sword_magic", "wasteland_afterfall",
            "steampunk_gear_city", "pirate_isles", "xianxia_qingyun", "fog_harbor", "snowline_pass"};
    private static final String[] DEFAULT_NPCS = {
            "merchant_ama", "mercenary_kai", "guard_brick",
            "villager_mimi", "wanderer_no_name", "jingjing",
            "blacksmith_hammer", "herbalist_qingnang", "fortuneteller_xingpo",
            "fisherman_ahai", "librarian_mo", "thief_reformed_xiaoliu",
            "noble_kid_xiaojue", "veteran_cook_guoye",
            "scavenger_tiepi", "water_merchant_aquan", "mechanic_laojin",
            "doctor_baige", "sentry_heiya", "radio_host_xiaobo", "priest_anser",
            "lighthouse_laowu", "netmender_ayue", "ferryman_dachuan", "saltmerchant_xiaoman",
            "fogreader_ling", "innkeeper_hongmei", "guide_baxue", "snowherbalist_dongqing",
            "farrier_tiezhu", "postman_afeng"};
    private static final String[] DEFAULT_PROFESSIONS = {
            "merchant", "mercenary", "guard", "villager",
            "wanderer", "blacksmith", "herbalist", "fortuneteller", "priest"};
    /** 1.1 新增的範例：舊安裝資料夾已存在時，只補釋出這批新的（刪過的舊範例不長回來）。 */
    private static final String[] NEW_WORLDS = {"steampunk_gear_city", "pirate_isles", "xianxia_qingyun"};
    private static final String[] NEW_NPCS = {
            "blacksmith_hammer", "herbalist_qingnang", "fortuneteller_xingpo",
            "fisherman_ahai", "librarian_mo", "thief_reformed_xiaoliu",
            "noble_kid_xiaojue", "veteran_cook_guoye",
            "scavenger_tiepi", "water_merchant_aquan", "mechanic_laojin",
            "doctor_baige", "sentry_heiya", "radio_host_xiaobo", "priest_anser"};

    private static final Map<String, List<String>> reviveLines = new LinkedHashMap<>();
    private static Map<String, WorldData> worlds;
    private static Map<String, NpcData> templates;
    /** D1：模板 id -> 深度預設（耐心/情緒/作息/弱點/台詞）。 */
    private static Map<String, DepthPreset> depthPresets;
    /** 第七步：模板 id -> 交易/任務/秘密（生成時複製進活體 NBT）。 */
    private static Map<String, EconomyPreset> economyPresets;
    /** 7e：職業 id -> 職業模板；模板 id -> professionId。 */
    private static Map<String, ProfessionPreset> professions;
    private static Map<String, String> templateProfession;
    /** 1.5：關係模板預設（有向邊清單，含萬用邊 to="*"）。 */
    private static List<RelationPreset> relationPresets;
    private static final String[] DEFAULT_RELATIONS = {"river_village", "wasteland", "fog_snow"};

    private PresetStore() {
    }

    public static Path worldsDir() {
        return FMLPaths.CONFIGDIR.get().resolve("mynpc").resolve("worlds");
    }

    public static Path npcsDir() {
        return FMLPaths.CONFIGDIR.get().resolve("mynpc").resolve("npcs");
    }

    public static Path professionsDir() {
        return FMLPaths.CONFIGDIR.get().resolve("mynpc").resolve("professions");
    }

    public static Path relationsDir() {
        return FMLPaths.CONFIGDIR.get().resolve("mynpc").resolve("relations");
    }

    /** 確保範例檔釋出並載入（只在第一次呼叫時做，之後用 reload 重讀）。 */
    public static synchronized void ensureLoaded() {
        if (worlds == null || templates == null || depthPresets == null || economyPresets == null || professions == null || relationPresets == null) {
            reload();
        }
    }

    /** 重新讀取 config（釋出缺失的範例資料夾＋載入全部 JSON）。回傳 [世界觀數, 模板數]。 */
    /** 伺服器停止時清快取，下次開服重讀 config（靜態狀態生命週期）。 */
    public static synchronized void clearCache() {
        worlds = null;
        templates = null;
        depthPresets = null;
        economyPresets = null;
        professions = null;
        templateProfession = null;
        relationPresets = null;
    }

    public static synchronized int[] reload() {
        // 1.8：釋出標記檔記錄已釋出過的預設，刪掉的範例不長回來；新版新增範例只補一次
        releaseDefaults(worldsDir(), "worlds", DEFAULT_WORLDS);
        releaseDefaults(npcsDir(), "npcs", DEFAULT_NPCS);
        releaseDefaults(professionsDir(), "professions", DEFAULT_PROFESSIONS);
        releaseDefaults(relationsDir(), "relations", DEFAULT_RELATIONS);
        releaseSingle("emotion-lines.json");
        worlds = loadWorlds();
        templates = loadTemplates();
        professions = loadProfessions();
        templateProfession = loadTemplateProfession();
        depthPresets = loadDepthPresets();
        migrateMerchantAmaTrades(); // 1.16.4 蛋糕/牛奶桶定點遷移（方案 B，不整份換檔）
        economyPresets = loadEconomyPresets();
        relationPresets = loadRelationPresets();
        LOGGER.info("[MyNPC] presets loaded worlds={} templates={} worldIds={} templateIds={}",
                worlds.size(), templates.size(), worlds.keySet(), templates.keySet());
        return new int[]{worlds.size(), templates.size()};
    }

    public static synchronized WorldData world(String worldId) {
        ensureLoaded();
        return worldId == null ? null : worlds.get(worldId);
    }

    /** NPC 對話要帶的世界觀文字；worldId 空或找不到回空字串（不帶世界觀段，不爆）。 */
    public static synchronized String worldPromptOf(String worldId) {
        WorldData w = world(worldId);
        return w == null ? "" : w.worldPrompt;
    }

    public static synchronized NpcData template(String templateId) {
        ensureLoaded();
        if (templateId == null) return null;
        NpcData t = templates.get(templateId);
        if (t != null) return t;
        // 小隊少一人根因修復：舊 config 的 .released 已標記 priest_anser 已釋出、
        // 但檔案實際不存在（舊版釋出 bug／被刪），releaseDefaults 永遠跳過補檔，
        // template() 回 null 被小隊靜默 continue。比照 profession() 防線二：
        // 內建範例 config 缺檔/壞檔時直接讀 jar 內建版，絕不讓小隊少人。
        for (String id : DEFAULT_NPCS) {
            if (!id.equals(templateId)) continue;
            try {
                String text = resourceText("/mynpc-presets/npcs/" + id + ".json");
                if (text == null) return null;
                NpcData builtin = NpcData.fromJson(text);
                if (!id.equals(builtin.id) || builtin.name.isBlank()) return null;
                templates.put(id, builtin);
                JsonObject root = JsonParser.parseString(text).getAsJsonObject();
                if (templateProfession != null && root.has("professionId")) {
                    templateProfession.put(id, root.get("professionId").getAsString());
                }
                LOGGER.warn("[MyNPC] NPC 模板 {} config 缺失，改用 jar 內建版", id);
                return builtin;
            } catch (Exception e) {
                LOGGER.warn("[MyNPC] 內建 NPC 模板 {} 載入失敗：{}", id, e.toString());
                return null;
            }
        }
        return null;
    }

    public static synchronized List<String> worldIds() {
        ensureLoaded();
        return new ArrayList<>(worlds.keySet());
    }

    public static synchronized List<String> templateIds() {
        ensureLoaded();
        return new ArrayList<>(templates.keySet());
    }

    /** D1：某模板的深度預設；沒有定義回 DEFAULT（自訂 NPC 也能跑）。 */
    public static synchronized DepthPreset depthPreset(String templateId) {
        ensureLoaded();
        DepthPreset d = templateId == null ? null : depthPresets.get(templateId);
        return d == null ? DepthPreset.DEFAULT : d;
    }

    /** 第七步：某模板的交易/任務/秘密；沒定義回內建商人預設或空。 */
    public static synchronized EconomyPreset economyPreset(String templateId) {
        ensureLoaded();
        EconomyPreset e = templateId == null ? null : economyPresets.get(templateId);
        if (e != null) return e;
        // 模板走 jar 內建 fallback 時經濟預設也要補（否則安瑟 canRevive=false、
        // 勢力 none，生出來也不是能復活的牧師）。
        EconomyPreset builtin = builtinTemplateEconomy(templateId);
        if (builtin != null) {
            economyPresets.put(templateId, builtin);
            return builtin;
        }
        return EconomyPreset.builtin(templateId);
    }

    /** 內建範例模板的經濟預設（config 缺檔時）：開關/復活/勢力照 jar 版，交易任務照職業。 */
    private static EconomyPreset builtinTemplateEconomy(String templateId) {
        if (templateId == null) return null;
        for (String id : DEFAULT_NPCS) {
            if (!id.equals(templateId)) continue;
            try {
                String text = resourceText("/mynpc-presets/npcs/" + id + ".json");
                if (text == null) return null;
                JsonObject root = JsonParser.parseString(text).getAsJsonObject();
                ProfessionPreset prof = root.has("professionId")
                        ? profession(root.get("professionId").getAsString()) : null;
                EconomyPreset base = EconomyPreset.builtin(id);
                java.util.List<EconomyPreset.TradeDef> trades =
                        prof != null && !prof.trades().isEmpty() ? prof.trades() : base.trades();
                if (root.has("trades") && root.get("trades").isJsonArray()) trades = parseTrades(root, id);
                if (root.has("canTrade") && !root.get("canTrade").getAsBoolean()) trades = List.of();
                java.util.List<EconomyPreset.QuestDef> quests =
                        prof != null && !prof.quests().isEmpty() ? prof.quests() : base.quests();
                if (root.has("questPool") && root.get("questPool").isJsonArray()) {
                    quests = parseQuests(root, id);
                }
                EconomyPreset.HireDef hire = prof == null ? null : prof.hire();
                if (root.has("hire")) hire = root.get("hire").isJsonObject() ? parseHire(root, id) : null;
                if (root.has("canHire") && !root.get("canHire").getAsBoolean()) hire = null;
                boolean canTrade = root.has("canTrade") ? root.get("canTrade").getAsBoolean()
                        : !trades.isEmpty();
                boolean canHire = root.has("canHire") ? root.get("canHire").getAsBoolean()
                        : hire != null || base.canHire();
                boolean canRevive = root.has("canRevive") ? root.get("canRevive").getAsBoolean()
                        : prof != null && "priest".equals(prof.id());
                String faction = strOr(root, "factionId");
                if (faction.isBlank()) faction = defaultFaction(id, prof);
                LOGGER.warn("[MyNPC] NPC 模板 {} 經濟預設 config 缺失，改用 jar 內建版 canRevive={}",
                        id, canRevive);
                return new EconomyPreset(trades, quests, parseSecrets(root), canTrade, canHire,
                        base.bonusItem(), base.bonusAffinity(), hire,
                        prof == null ? Map.of() : prof.hireLines(),
                        prof == null ? Map.of() : prof.equipment(), canRevive,
                        intOr(root, "reviveCostTier", 1),
                        root.has("permanentDeath") && root.get("permanentDeath").getAsBoolean(),
                        faction).clamped();
            } catch (Exception ex) {
                LOGGER.warn("[MyNPC] 內建經濟預設 {} 載入失敗：{}", id, ex.toString());
                return null;
            }
        }
        return null;
    }

    public static synchronized ProfessionPreset profession(String professionId) {
        ensureLoaded();
        if (professionId == null) return null;
        ProfessionPreset p = professions.get(professionId);
        if (p != null) return p;
        // 1.8.4：內建職業 config 缺檔/壞檔時直接讀 jar 內建版，絕不讓 GUI
        // 選的職業查不到而被降級成村民（牧師賣麵包根因防線二）。
        for (String id : DEFAULT_PROFESSIONS) {
            if (!id.equals(professionId)) continue;
            try {
                String text = resourceText("/mynpc-presets/professions/" + id + ".json");
                if (text == null) return null;
                JsonObject root = JsonParser.parseString(text).getAsJsonObject();
                ProfessionPreset builtin = parseProfession(root, id + ".json(內建)");
                if (builtin != null) {
                    professions.put(id, builtin);
                    LOGGER.warn("[MyNPC] 職業 {} config 缺失，改用 jar 內建版", id);
                }
                return builtin;
            } catch (Exception e) {
                LOGGER.warn("[MyNPC] 內建職業 {} 載入失敗：{}", id, e.toString());
                return null;
            }
        }
        return null;
    }

    public static synchronized ProfessionPreset professionOfTemplate(String templateId) {
        ensureLoaded();
        String pid = templateId == null || templateProfession == null ? null : templateProfession.get(templateId);
        if (pid == null && templateId != null) {
            template(templateId); // 觸發 jar 內建 fallback 補 templateProfession
            pid = templateProfession == null ? null : templateProfession.get(templateId);
        }
        return pid == null ? null : profession(pid);
    }

    /** 1.16.3：給 GUI 的職業清單（內建在前、自訂在後），reload 後新職業立刻出現。 */
    public static synchronized String professionListJson() {
        ensureLoaded();
        com.google.gson.JsonArray arr = new com.google.gson.JsonArray();
        java.util.Set<String> seen = new java.util.LinkedHashSet<>();
        for (String id : DEFAULT_PROFESSIONS) {
            ProfessionPreset pr = professions.get(id);
            if (pr == null) continue;
            com.google.gson.JsonObject o = new com.google.gson.JsonObject();
            o.addProperty("id", pr.id());
            o.addProperty("name", pr.name() == null || pr.name().isBlank() ? pr.id() : pr.name());
            o.addProperty("canFight", com.example.mynpc.core.PlaceModel
                    .canFightProfession(pr.id(), pr.name(), pr.canFight()));
            arr.add(o); seen.add(id);
        }
        professions.values().stream()
                .filter(pr -> !seen.contains(pr.id()))
                .sorted(java.util.Comparator.comparing(ProfessionPreset::id))
                .forEach(pr -> {
                    com.google.gson.JsonObject o = new com.google.gson.JsonObject();
                    o.addProperty("id", pr.id());
                    o.addProperty("name", (pr.name() == null || pr.name().isBlank() ? pr.id() : pr.name()) + "（自訂）");
                    o.addProperty("canFight", com.example.mynpc.core.PlaceModel
                            .canFightProfession(pr.id(), pr.name(), pr.canFight()));
                    arr.add(o);
                });
        return arr.toString();
    }

    public static synchronized List<String> professionIds() {
        ensureLoaded();
        return new ArrayList<>(professions.keySet());
    }

    public static synchronized String professionsInfo() {
        ensureLoaded();
        StringBuilder sb = new StringBuilder("已載入職業 " + professions.size() + " 種：");
        professions.values().forEach(pr -> sb.append("\n- ").append(pr.id()).append("（").append(pr.name())
                .append("）行為=").append(pr.defaultBehavior())
                .append(" 交易=").append(pr.trades().size()).append(" 任務=").append(pr.quests().size())
                .append(" 可僱傭=").append(pr.hire() != null)
                .append(" 來源=").append(pr.sourceFile()));
        return sb.toString();
    }

    /** 1.5：某模板生成時要複製的關係邊（萬用邊展開成對每個已知模板，跳過自己與已有專屬邊）。 */
    public static synchronized List<RelationPreset> relationsFor(String templateId) {
        ensureLoaded();
        if (templateId == null || templateId.isBlank()) return List.of();
        List<RelationPreset> out = new ArrayList<>();
        java.util.Set<String> covered = new java.util.HashSet<>();
        RelationPreset wildcard = null;
        for (RelationPreset r : relationPresets) {
            if (!r.from().equals(templateId)) continue;
            if (r.to().equals("*")) { wildcard = r; continue; }
            if (r.to().equals(templateId)) continue;
            out.add(r);
            covered.add(r.to());
        }
        if (wildcard != null) {
            for (String other : templates.keySet()) {
                if (other.equals(templateId) || covered.contains(other)) continue;
                out.add(new RelationPreset(templateId, other, wildcard.affinity(),
                        wildcard.type(), wildcard.tags(), wildcard.note()));
            }
        }
        return out;
    }

    public static synchronized int relationPresetCount() {
        ensureLoaded();
        return relationPresets.size();
    }

    /** 1.5：載入 config/mynpc/relations/*.json；壞檔/壞邊跳過寫 log 不崩。 */
    private static List<RelationPreset> loadRelationPresets() {
        List<RelationPreset> out = new ArrayList<>();
        for (Path file : jsonFiles(relationsDir())) {
            try {
                JsonObject root = JsonParser.parseString(
                        Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
                if (!root.has("relationships") || !root.get("relationships").isJsonArray()) {
                    LOGGER.warn("[MyNPC] 關係檔缺 relationships 陣列，跳過：{}", file.getFileName());
                    continue;
                }
                for (JsonElement el : root.getAsJsonArray("relationships")) {
                    try {
                        JsonObject o = el.getAsJsonObject();
                        List<String> tags = new ArrayList<>();
                        if (o.has("tags") && o.get("tags").isJsonArray()) {
                            for (JsonElement t : o.getAsJsonArray("tags")) tags.add(t.getAsString());
                        }
                        RelationPreset r = new RelationPreset(
                                strOr(o, "from"), strOr(o, "to"), intOr(o, "affinity", 0),
                                strOr(o, "type"), tags, strOr(o, "note")).clamped();
                        if (r.from().isBlank() || r.to().isBlank()) {
                            LOGGER.warn("[MyNPC] 關係邊缺 from/to 跳過 file={}", file.getFileName());
                            continue;
                        }
                        if (!templates.containsKey(r.from())
                                || (!r.to().equals("*") && !templates.containsKey(r.to()))) {
                            LOGGER.warn("[MyNPC] 關係邊模板不存在跳過 {}->{} file={}",
                                    r.from(), r.to(), file.getFileName());
                            continue;
                        }
                        out.add(r);
                    } catch (Exception e) {
                        LOGGER.warn("[MyNPC] 關係邊解析失敗跳過 file={} err={}",
                                file.getFileName(), e.toString());
                    }
                }
            } catch (Exception e) {
                LOGGER.warn("[MyNPC] 關係檔讀不到 {}：{}", file.getFileName(), e.toString());
            }
        }
        LOGGER.info("[MyNPC] relations loaded edges={}", out.size());
        return out;
    }

    private static Map<String, String> loadTemplateProfession() {
        Map<String, String> out = new LinkedHashMap<>();
        for (Path file : jsonFiles(npcsDir())) {
            try {
                JsonObject root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
                if (root.has("id") && root.has("professionId")) {
                    String pid = root.get("professionId").getAsString();
                    out.put(root.get("id").getAsString(), pid);
                    if (!professions.containsKey(pid)) {
                        LOGGER.warn("[MyNPC] 模板 {} 的 professionId={} 找不到職業，用自身欄位生成", root.get("id").getAsString(), pid);
                    }
                }
            } catch (Exception e) {
                LOGGER.warn("[MyNPC] professionId 解析失敗 {}：{}", file.getFileName(), e.toString());
            }
        }
        return out;
    }

    /** 7e 職業模板載入：整份跳過（版本/id/行為錯）vs 欄位降級（單筆壞跳該筆、hire 壞變不可僱傭）。 */
    private static Map<String, ProfessionPreset> loadProfessions() {
        Map<String, ProfessionPreset> out = new LinkedHashMap<>();
        for (Path file : jsonFiles(professionsDir())) {
            try {
                JsonObject root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
                ProfessionPreset p = parseProfession(root, file.getFileName().toString());
                if (p == null || out.containsKey(p.id())) {
                    LOGGER.warn("[MyNPC] 職業檔整份跳過（版本/id/行為問題）{}", file.getFileName());
                    continue;
                }
                out.put(p.id(), p);
            } catch (Exception e) {
                LOGGER.warn("[MyNPC] 職業檔載入失敗 {}：{}", file.getFileName(), e.toString());
            }
        }
        LOGGER.info("[MyNPC] professions loaded count={} ids={}", out.size(), out.keySet());
        return out;
    }

    /** 解析一份職業 JSON（config 檔與 jar 內建共用）；不合法回 null。 */
    private static ProfessionPreset parseProfession(JsonObject root, String source) {
        String id = strOr(root, "id").strip();
        if (intOr(root, "formatVersion", 0) < 1 || intOr(root, "formatVersion", 0) > 3 || !id.matches("[a-z0-9_]+")) return null;
        String behavior = strOr(root, "defaultBehavior").strip();
        if (!java.util.Set.of("STAY", "PATROL", "WANDER", "HOME", "SCHEDULE").contains(behavior)) return null;
        Integer patienceMax = null, temperament = null;
        if (root.has("depth") && root.get("depth").isJsonObject()) {
            JsonObject d = root.getAsJsonObject("depth");
            if (d.has("patienceMax")) patienceMax = intOr(d, "patienceMax", 60);
            if (d.has("temperament")) temperament = intOr(d, "temperament", 2);
        }
        Depth.Schedule schedule = null;
        if (root.has("schedule") && root.get("schedule").isJsonObject()) {
            JsonObject sc = root.getAsJsonObject("schedule");
            schedule = new Depth.Schedule(intOr(sc, "workStart", 0), intOr(sc, "workEnd", 11000),
                    intOr(sc, "restStart", 11000), intOr(sc, "restEnd", 13000),
                    intOr(sc, "sleepStart", 13000), intOr(sc, "sleepEnd", 0));
        }
        List<String> idle = new ArrayList<>();
        if (root.has("idleLines") && root.get("idleLines").isJsonArray()) {
            for (JsonElement el : root.getAsJsonArray("idleLines")) idle.add(el.getAsString());
        }
        // 1.8.4 key 不一致防線：職業檔寫 canTrade=false / canRevive=true 時尊重它，
        // 不再只靠 id=="priest" 硬判（自訂職業寫了開關也要生效）。
        List<EconomyPreset.TradeDef> trades = parseTrades(root, id);
        if (root.has("canTrade") && !root.get("canTrade").getAsBoolean()) trades = List.of();
        EconomyPreset.HireDef hire = parseHire(root, id);
        if (root.has("canHire") && !root.get("canHire").getAsBoolean()) hire = null;
        return new ProfessionPreset(id, strOr(root, "name"), behavior,
                intOr(root, "activityRadius", 32), patienceMax, temperament, schedule, idle,
                trades, parseQuests(root, id), hire,
                parseHireLines(root), parseEquipment(root), source,
                boolOrNull(root, "canTrade"), boolOrNull(root, "canHire"),
                boolOrNull(root, "canRevive"), parseCanFight(root),
                parseParticleSkills(root, id)).clamped();
    }

    /** 戰鬥標籤：canFight 明寫優先；或 tags 含 combat/fight。都沒寫回 null 用內建分類推導。 */
    private static Boolean parseCanFight(JsonObject root) {
        Boolean v = boolOrNull(root, "canFight");
        if (v != null) return v;
        try {
            if (root.has("tags") && root.get("tags").isJsonArray())
                for (JsonElement el : root.getAsJsonArray("tags")) {
                    String t = el.getAsString().strip().toLowerCase();
                    if (t.equals("combat") || t.equals("fight") || t.equals("canfight")) return true;
                }
        } catch (Exception ignored) {}
        return null;
    }

    private static Boolean boolOrNull(JsonObject root, String key) {
        try {
            return root.has(key) && root.get(key).isJsonPrimitive()
                    ? root.get(key).getAsBoolean() : null;
        } catch (Exception e) { return null; }
    }

    private static double doubleOr(JsonObject o, String key, double fallback) {
        try { return o.has(key) ? o.get(key).getAsDouble() : fallback; }
        catch (Exception e) { return fallback; }
    }

    /** 1.14 粒子技能：白名單外整條丟棄並 WARN，其餘夾限（見 core.ParticleSkills）。 */
    private static List<ParticleSkills.ParticleSkill> parseParticleSkills(JsonObject root, String where) {
        List<ParticleSkills.ParticleSkill> out = new ArrayList<>();
        if (!root.has("particleSkills") || !root.get("particleSkills").isJsonArray()) return out;
        for (JsonElement el : root.getAsJsonArray("particleSkills")) {
            if (!el.isJsonObject()) continue;
            JsonObject o = el.getAsJsonObject();
            var skill = new ParticleSkills.ParticleSkill(
                    strOr(o, "particle"), strOr(o, "trigger"),
                    intOr(o, "intervalTicks", 40), intOr(o, "count", 6),
                    doubleOr(o, "radius", 0.5), doubleOr(o, "yOffset", 1.2),
                    doubleOr(o, "speed", 0.02)).clamped();
            if (skill == null) {
                LOGGER.warn("[MyNPC] {} particleSkills 不在白名單，丟棄一條 particle={} trigger={}",
                        where, strOr(o, "particle"), strOr(o, "trigger"));
                continue;
            }
            out.add(skill);
            if (out.size() >= ParticleSkills.MAX_SKILLS) break;
        }
        return out;
    }

    private static List<EconomyPreset.TradeDef> parseTrades(JsonObject root, String where) {
        List<EconomyPreset.TradeDef> trades = new ArrayList<>();
        if (!root.has("trades") || !root.get("trades").isJsonArray()) return trades;
        for (JsonElement el : root.getAsJsonArray("trades")) {
            if (!el.isJsonObject()) continue;
            JsonObject to = el.getAsJsonObject();
            EconomyPreset.ItemDef buy = parseItem(to, "buy");
            EconomyPreset.ItemDef buyB = parseItem(to, "buyB");
            EconomyPreset.ItemDef sell = parseItem(to, "sell");
            if (!validItem(buy, where + " trades.buy") || !validItem(sell, where + " trades.sell")
                    || (buyB != null && !validItem(buyB, where + " trades.buyB"))) continue;
            trades.add(new EconomyPreset.TradeDef(buy, buyB, sell, intOr(to, "maxUses", 12), strOr(to, "restock")));
        }
        return trades;
    }

    private static List<EconomyPreset.QuestDef> parseQuests(JsonObject root, String where) {
        List<EconomyPreset.QuestDef> quests = new ArrayList<>();
        if (!root.has("questPool") || !root.get("questPool").isJsonArray()) return quests;
        for (JsonElement el : root.getAsJsonArray("questPool")) {
            if (!el.isJsonObject()) continue;
            JsonObject qo = el.getAsJsonObject();
            EconomyPreset.ItemDef need = parseItem(qo, "need");
            EconomyPreset.ItemDef reward = parseItem(qo, "reward");
            String qid = strOr(qo, "id").strip();
            if (qid.isBlank() || !validItem(need, where + " questPool.need")
                    || !validItem(reward, where + " questPool.reward")) continue;
            String req = strOr(qo, "requiresQuestId");
            if (req.isBlank()) req = strOr(qo, "requires");
            String nxt = strOr(qo, "nextQuestId");
            if (nxt.isBlank()) nxt = strOr(qo, "next");
            quests.add(new EconomyPreset.QuestDef(qid, need, reward,
                    intOr(qo, "affinity", 5), intOr(qo, "cooldownDays", 3), strOr(qo, "title"),
                    req, nxt, strOr(qo, "offerLine"), strOr(qo, "completeLine")).clamped());
        }
        return quests;
    }

    /** hire 解析：任一欄位超界或物品不存在 → 整份無效（不可僱傭），不生 0 元合約。 */
    private static EconomyPreset.HireDef parseHire(JsonObject root, String where) {
        if (!root.has("hire") || !root.get("hire").isJsonObject()) return null;
        JsonObject h = root.getAsJsonObject("hire");
        EconomyPreset.ItemDef price = parseItem(h, "price");
        int duration = intOr(h, "durationMinutes", 0);
        if (!validItem(price, where + " hire.price") || duration < 1 || duration > 480
                || price.count() < 1 || price.count() > 64) {
            LOGGER.warn("[MyNPC] {} hire 無效，變不可僱傭", where);
            return null;
        }
        return new EconomyPreset.HireDef(price, duration,
                !h.has("renewable") || h.get("renewable").getAsBoolean(),
                intOr(h, "maxRenewals", 6),
                !h.has("combat") || h.get("combat").getAsBoolean(),
                intOr(h, "followDistance", 3),
                !h.has("teleportCatchUp") || h.get("teleportCatchUp").getAsBoolean(),
                intOr(h, "minAffinity", -49), intOr(h, "refuseAtPatiencePercent", 20));
    }

    /** 輕量裝備：mainhand/offhand/head/chest/legs/feet → 原版物品 id。 */
    private static Map<String, String> parseEquipment(JsonObject root) {
        Map<String, String> out = new LinkedHashMap<>();
        if (root.has("equipment") && root.get("equipment").isJsonObject()) {
            JsonObject eq = root.getAsJsonObject("equipment");
            for (String slot : List.of("mainhand", "offhand", "head", "chest", "legs", "feet")) {
                if (eq.has(slot) && eq.get(slot).isJsonPrimitive()) {
                    String v = eq.get(slot).getAsString().strip();
                    if (!v.isBlank()) out.put(slot, v);
                }
            }
        }
        return out;
    }

    private static Map<String, String> parseHireLines(JsonObject root) {
        Map<String, String> out = new LinkedHashMap<>();
        if (root.has("hireLines") && root.get("hireLines").isJsonObject()) {
            for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("hireLines").entrySet()) {
                out.put(e.getKey(), e.getValue().getAsString());
            }
        }
        return out;
    }

    /**
     * D1 深度預設載入：內嵌 presets-depth.json + emotion-lines.json 打底，
     * config/mynpc/presets-depth.json（第一次啟動釋出）可覆寫；
     * 自訂模板 JSON 裡的 depth 物件優先級最高。不動舊模板格式。
     */
    private static Map<String, DepthPreset> loadDepthPresets() {
        Map<String, DepthPreset> out = new LinkedHashMap<>();
        Map<String, Map<String, String>> lines = new LinkedHashMap<>();
        try (InputStream in = PresetStore.class.getResourceAsStream("/mynpc-presets/emotion-lines.json")) {
            if (in != null) {
                JsonObject root = JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8))
                        .getAsJsonObject();
                JsonObject all = root.getAsJsonObject("lines");
                if (all != null) {
                    for (Map.Entry<String, JsonElement> e : all.entrySet()) {
                        Map<String, String> m = new LinkedHashMap<>();
                        for (Map.Entry<String, JsonElement> kv : e.getValue().getAsJsonObject().entrySet()) {
                            m.put(kv.getKey(), kv.getValue().getAsString());
                        }
                        lines.put(e.getKey(), m);
                    }
                }
            }
        } catch (Exception e) {
            LOGGER.warn("[MyNPC] 情緒台詞載入失敗：{}", e.toString());
        }
        mergeEmotionConfig(lines);
        // 內嵌預設打底
        parseDepthFile(resourceText("/mynpc-presets/presets-depth.json"), lines, out);
        // config 覆寫（第一次釋出，使用者改了就用他的）
        Path cfg = FMLPaths.CONFIGDIR.get().resolve("mynpc").resolve("presets-depth.json");
        try {
            Files.createDirectories(cfg.getParent());
            if (!Files.exists(cfg)) {
                String embedded = resourceText("/mynpc-presets/presets-depth.json");
                if (embedded != null) {
                    Files.writeString(cfg, embedded, StandardCharsets.UTF_8);
                    LOGGER.info("[MyNPC] preset released {}", cfg);
                }
            } else {
                upgradePresetIfOld(cfg, "/mynpc-presets/presets-depth.json");
                parseDepthFile(Files.readString(cfg, StandardCharsets.UTF_8), lines, out);
            }
        } catch (IOException e) {
            LOGGER.warn("[MyNPC] 深度預設 config 處理失敗：{}", e.toString());
        }
        // 自訂模板的 depth 欄位覆寫
        for (Path file : jsonFiles(npcsDir())) {
            try {
                JsonObject root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8))
                        .getAsJsonObject();
                if (!root.has("depth") || !root.has("id")) continue;
                String id = root.get("id").getAsString();
                DepthPreset base = out.getOrDefault(id,
                        new DepthPreset(60, 2, Depth.Emotion.CALM, Depth.Schedule.DEFAULT, 0, 0,
                                lines.getOrDefault(id, Map.of()), List.of()));
                out.put(id, parseDepthObject(root.getAsJsonObject("depth"), base));
            } catch (Exception e) {
                LOGGER.warn("[MyNPC] 模板 depth 欄位解析失敗 {}：{}", file.getFileName(), e.toString());
            }
        }
        // 7e：職業深度預設打底（模板 depth 逐欄位覆寫；沒寫 depth 的模板用職業耐心/脾氣/作息）
        if (templateProfession != null && professions != null) {
            templateProfession.forEach((tid, pid) -> {
                ProfessionPreset pr = professions.get(pid);
                if (pr == null) return;
                DepthPreset base = out.get(tid);
                if (base == null) {
                    out.put(tid, new DepthPreset(
                            pr.patienceMax() == null ? 60 : pr.patienceMax(),
                            pr.temperament() == null ? 2 : pr.temperament(),
                            Depth.Emotion.CALM,
                            pr.schedule() == null ? Depth.Schedule.DEFAULT : pr.schedule(),
                            0, 0, Map.of(), List.of()).clamped());
                }
            });
        }
        LOGGER.info("[MyNPC] depth presets loaded count={}", out.size());
        return out;
    }

    /** 玩家改過的 config/mynpc/emotion-lines.json 蓋過內建台詞；檔案壞了就用內建並記 log。 */
    private static void mergeEmotionConfig(Map<String, Map<String, String>> lines) {
        Path file = FMLPaths.CONFIGDIR.get().resolve("mynpc").resolve("emotion-lines.json");
        if (!Files.isRegularFile(file)) return;
        try {
            JsonObject all = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8))
                    .getAsJsonObject().getAsJsonObject("lines");
            if (all == null) return;
            all.entrySet().forEach(npc -> npc.getValue().getAsJsonObject().entrySet().forEach(line ->
                    lines.computeIfAbsent(npc.getKey(), k -> new LinkedHashMap<>())
                            .put(line.getKey(), line.getValue().getAsString())));
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("[MyNPC] emotion-lines.json 讀不懂，改用內建台詞：{}", e.toString());
        }
    }

    /** 模板的復活台詞（reviveLines），依次數輪流；沒寫回空字串。 */
    public static synchronized String reviveLine(String templateId, int turn) {
        ensureLoaded();
        List<String> own = reviveLines.getOrDefault(templateId == null ? "" : templateId, List.of());
        return own.isEmpty() ? "" : own.get(Math.floorMod(turn, own.size()));
    }

    /** 給創建/編輯畫面選的世界觀清單 [{id,name}]。 */
    public static synchronized String worldListJson() {
        ensureLoaded();
        com.google.gson.JsonArray arr = new com.google.gson.JsonArray();
        worlds.values().stream().limit(40).forEach(w -> {
            JsonObject o = new JsonObject();
            o.addProperty("id", w.id);
            o.addProperty("name", w.name == null || w.name.isBlank() ? w.id : w.name);
            arr.add(o);
        });
        return arr.toString();
    }

    private static String resourceText(String path) {
        try (InputStream in = PresetStore.class.getResourceAsStream(path)) {
            return in == null ? null : new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
    }

    private static void parseDepthFile(String json, Map<String, Map<String, String>> lines,
                                       Map<String, DepthPreset> out) {
        if (json == null || json.isBlank()) return;
        try {
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            JsonObject npcs = root.getAsJsonObject("npcs");
            if (npcs == null) return;
            for (Map.Entry<String, JsonElement> e : npcs.entrySet()) {
                DepthPreset base = out.getOrDefault(e.getKey(),
                        new DepthPreset(60, 2, Depth.Emotion.CALM,
                                Depth.Schedule.DEFAULT, 0, 0,
                                lines.getOrDefault(e.getKey(), Map.of()), List.of()));
                out.put(e.getKey(), parseDepthObject(e.getValue().getAsJsonObject(), base));
            }
        } catch (Exception e) {
            LOGGER.warn("[MyNPC] presets-depth.json 解析失敗：{}", e.toString());
        }
    }

    private static DepthPreset parseDepthObject(JsonObject o, DepthPreset base) {
        int patienceMax = intOr(o, "patienceMax", base.patienceMax());
        int temperament = base.temperament();
        Depth.Emotion dominant = base.dominant();
        if (o.has("emotionTendency") && o.get("emotionTendency").isJsonObject()) {
            JsonObject et = o.getAsJsonObject("emotionTendency");
            temperament = intOr(et, "temperament", temperament);
            if (et.has("dominant")) {
                try {
                    dominant = Depth.Emotion.valueOf(et.get("dominant").getAsString());
                } catch (IllegalArgumentException ignored) {
                }
            }
        }
        Depth.Schedule schedule = base.schedule();
        if (o.has("schedule") && o.get("schedule").isJsonObject()) {
            JsonObject sc = o.getAsJsonObject("schedule");
            schedule = new Depth.Schedule(
                    intOr(sc, "workStart", schedule.workStart()),
                    intOr(sc, "workEnd", schedule.workEnd()),
                    intOr(sc, "restStart", schedule.restStart()),
                    intOr(sc, "restEnd", schedule.restEnd()),
                    intOr(sc, "sleepStart", schedule.sleepStart()),
                    intOr(sc, "sleepEnd", schedule.sleepEnd()));
        }
        int weakThunder = base.weaknessThunder();
        int weakDark = base.weaknessDark();
        int weakWater = base.weaknessWater();
        int weakFire = base.weaknessFire();
        int weakMonster = base.weaknessMonster();
        if (o.has("weaknesses") && o.get("weaknesses").isJsonArray()) {
            weakThunder = 0;
            weakDark = 0;
            weakWater = 0;
            weakFire = 0;
            weakMonster = 0;
            JsonArray arr = o.getAsJsonArray("weaknesses");
            for (JsonElement el : arr) {
                if (!el.isJsonObject()) continue;
                JsonObject w = el.getAsJsonObject();
                String type = w.has("type") ? w.get("type").getAsString() : "";
                int level = intOr(w, "level", 0);
                if ("thunder".equals(type)) weakThunder = Math.max(weakThunder, level);
                if ("dark".equals(type) || "darkness".equals(type)) weakDark = Math.max(weakDark, level);
                if ("water".equals(type)) weakWater = Math.max(weakWater, level);
                if ("fire".equals(type)) weakFire = Math.max(weakFire, level);
                if ("monster".equals(type)) weakMonster = Math.max(weakMonster, level);
            }
        }
        java.util.List<EconomyPreset.SecretDef> secrets = parseSecrets(o);
        if (secrets.isEmpty()) {
            secrets = base.secrets();
        } else if (!base.secrets().isEmpty()) {
            // 舊 config 沒有 evade 欄位時，保留內嵌預設的迴避台詞（升級不遺失）。
            java.util.List<EconomyPreset.SecretDef> merged = new ArrayList<>();
            for (EconomyPreset.SecretDef secret : secrets) {
                String evade = secret.evade();
                if (evade.isBlank()) {
                    for (EconomyPreset.SecretDef old : base.secrets()) {
                        if (old.topic().equals(secret.topic()) && !old.evade().isBlank()) {
                            evade = old.evade();
                            break;
                        }
                    }
                }
                merged.add(new EconomyPreset.SecretDef(secret.topic(), secret.truth(),
                        secret.revealAffinity(), evade));
            }
            secrets = merged;
        }
        java.util.List<String> traits = base.traits();
        if (o.has("traits") && o.get("traits").isJsonArray()) {
            traits = new ArrayList<>();
            for (JsonElement el : o.getAsJsonArray("traits")) {
                if (el.isJsonPrimitive()) traits.add(el.getAsString());
            }
        }
        return new DepthPreset(patienceMax, temperament, dominant, schedule,
                weakThunder, weakDark, weakWater, weakFire, base.emotionLines(), secrets, traits, weakMonster).clamped();
    }

    /** 秘密解析：secrets 陣列或單一 secret 物件（depth 欄位/模板頂層都可）。 */
    private static java.util.List<EconomyPreset.SecretDef> parseSecrets(JsonObject o) {
        java.util.List<EconomyPreset.SecretDef> out = new ArrayList<>();
        try {
            if (o.has("secrets") && o.get("secrets").isJsonArray()) {
                for (JsonElement el : o.getAsJsonArray("secrets")) {
                    if (!el.isJsonObject()) continue;
                    JsonObject so = el.getAsJsonObject();
                    out.add(new EconomyPreset.SecretDef(strOr(so, "topic"), strOr(so, "truth"),
                            intOr(so, "revealAffinity", 50),
                            strOr(so, "evade").isBlank() ? strOr(so, "evadeLine") : strOr(so, "evade")));
                }
            }
            if (o.has("secret") && o.get("secret").isJsonObject()) {
                JsonObject so = o.getAsJsonObject("secret");
                out.add(new EconomyPreset.SecretDef(strOr(so, "topic"), strOr(so, "truth"),
                        intOr(so, "revealAffinity", 50),
                        strOr(so, "evade").isBlank() ? strOr(so, "evadeLine") : strOr(so, "evade")));
            }
        } catch (Exception e) {
            LOGGER.warn("[MyNPC] secrets 解析失敗：{}", e.toString());
        }
        return out.stream().filter(x -> !x.truth().isBlank()).toList();
    }

    private static String strOr(JsonObject o, String key) {
        try {
            return o.has(key) ? o.get(key).getAsString() : "";
        } catch (Exception e) {
            return "";
        }
    }

    private static EconomyPreset.ItemDef parseItem(JsonObject o, String key) {
        if (!o.has(key) || !o.get(key).isJsonObject()) return null;
        JsonObject io = o.getAsJsonObject(key);
        String item = strOr(io, "item").strip();
        if (item.isBlank()) return null;
        if (!item.contains(":")) item = "minecraft:" + item;
        return new EconomyPreset.ItemDef(item, intOr(io, "count", 1));
    }

    /** 物品 id 驗證：遊戲裡真的存在才收，壞的整筆跳過寫 log，不生空氣物品。 */
    private static boolean validItem(EconomyPreset.ItemDef def, String where) {
        if (def == null) return false;
        net.minecraft.resources.ResourceLocation rl =
                net.minecraft.resources.ResourceLocation.tryParse(def.item());
        boolean ok = rl != null && net.minecraft.core.registries.BuiltInRegistries.ITEM.containsKey(rl);
        if (!ok) LOGGER.warn("[MyNPC] {} 物品不存在跳過 item={}", where, def.item());
        return ok;
    }

    /**
     * 第七步載入：模板 JSON 的 trades / questPool / depth.secret(s)。
     * 模板沒寫 trades/questPool 時用四位商人內建預設；寫空陣列=明確不賣/不給任務。
     * 秘密優先序：模板 depth > presets-depth.json（depthPresets 已含）。
     */

    // ---- 1.16.4 蛋糕定點遷移（方案 B）----
    // 根因：1.16.2 改了內建交易表（蛋糕 3 綠寶石、牛奶桶上架）卻沒升 formatVersion，
    // 舊安裝 config/mynpc/npcs/merchant_ama.json 永遠不被新版覆蓋，新生成林好還是
    // 舊表（2 綠寶石＋3 小麥換蛋糕、沒牛奶桶）。方案 A（升版號整份換）已否決：
    // 會蓋掉玩家改過的人設/價格。改定點遷移：只認精確舊簽名才動那一條，
    // 其他欄位不碰、不升 formatVersion（不觸發 upgradePresetIfOld 整份換檔）。
    private static boolean hasMigrationMarker(JsonObject root) {
        return MerchantMigration.hasMarker(root);
    }

    /**
     * 只動 config/mynpc/npcs/merchant_ama.json 且 id==merchant_ama。
     * JSON 變換在 core MerchantMigration（L1 測試覆蓋冪等/自訂不誤傷）；
     * 這裡負責讀檔、改前備份 .bak-1163（存在不覆寫）、寫回。
     */
    private static void migrateMerchantAmaTrades() {
        Path file = npcsDir().resolve("merchant_ama.json");
        try {
            if (!Files.exists(file)) return;
            JsonObject root = JsonParser.parseString(
                    Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
            MerchantMigration.Result r = MerchantMigration.apply(root);
            if (!r.changed()) return; // 已遷移/已是新表/自訂表：不寫檔不備份
            Path bak = file.resolveSibling("merchant_ama.json.bak-1163");
            if (!Files.exists(bak)) Files.copy(file, bak);
            Files.writeString(file, new GsonBuilder().setPrettyPrinting().create().toJson(root) + "\n",
                    StandardCharsets.UTF_8);
            LOGGER.info("[MyNPC] merchant_ama trade migration cakeFixed={} milkAdded={} backup={} marker={}",
                    r.cakeFixed(), r.milkAdded(), bak.getFileName(), MerchantMigration.MIGRATION_ID);
        } catch (Exception e) {
            // 寫回失敗不擋載入：loadEconomyPresets 解析後保底修正接手
            LOGGER.warn("[MyNPC] merchant_ama trade migration failed (fallback in load): {}", e.toString());
        }
    }

    /** 解析後保底：同簽名修正 TradeDef 清單（config 寫回失敗時新生成仍是新表）。 */
    private static java.util.List<EconomyPreset.TradeDef> fixMerchantTradeDefs(
            java.util.List<EconomyPreset.TradeDef> trades) {
        if (trades == null || trades.isEmpty()) return trades;
        java.util.List<EconomyPreset.TradeDef> out = new ArrayList<>();
        boolean hasMilk = false;
        boolean changed = false;
        for (EconomyPreset.TradeDef t : trades) {
            if (t.sell() != null && "minecraft:milk_bucket".equals(t.sell().item())) hasMilk = true;
            if (t.buy() != null && "minecraft:emerald".equals(t.buy().item()) && t.buy().count() == 2
                    && t.buyB() != null && "minecraft:wheat".equals(t.buyB().item()) && t.buyB().count() == 3
                    && t.sell() != null && "minecraft:cake".equals(t.sell().item()) && t.sell().count() == 1) {
                out.add(new EconomyPreset.TradeDef(
                        new EconomyPreset.ItemDef("minecraft:emerald", 3), null,
                        t.sell(), t.maxUses(), t.restock()));
                changed = true;
            } else {
                out.add(t);
            }
        }
        if (!hasMilk) {
            out.add(new EconomyPreset.TradeDef(
                    new EconomyPreset.ItemDef("minecraft:emerald", 2), null,
                    new EconomyPreset.ItemDef("minecraft:milk_bucket", 1), 4, "daily"));
            changed = true;
        }
        if (changed) LOGGER.info("[MyNPC] merchant_ama trades fixed in-memory (config fallback) trades={}", out.size());
        return out;
    }

    private static Map<String, EconomyPreset> loadEconomyPresets() {
        Map<String, EconomyPreset> out = new LinkedHashMap<>();
        reviveLines.clear();
        for (Path file : jsonFiles(npcsDir())) {
            try {
                JsonObject root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8))
                        .getAsJsonObject();
                if (!root.has("id")) continue;
                String id = root.get("id").getAsString();
                if (root.has("reviveLines") && root.get("reviveLines").isJsonArray()) {
                    List<String> own = new ArrayList<>();
                    for (JsonElement l : root.getAsJsonArray("reviveLines")) own.add(l.getAsString());
                    reviveLines.put(id, own);
                }
                EconomyPreset builtin = EconomyPreset.builtin(id);
                // 7e 覆寫順序：職業預設 → NPC 模板整包覆寫（trades/questPool/hire）
                ProfessionPreset prof = professionOfTemplateQuiet(id);
                java.util.List<EconomyPreset.TradeDef> trades =
                        prof != null && !prof.trades().isEmpty() ? prof.trades() : builtin.trades();
                if (root.has("trades") && root.get("trades").isJsonArray()) {
                    trades = parseTrades(root, id);
                }
                // 1.16.4 保底：config 寫回失敗時，解析後仍套同簽名修正，
                // 新生成林好一定是新表；已遷移標記者不重套（尊重玩家之後的刪改）。
                if ("merchant_ama".equals(id) && !hasMigrationMarker(root)) {
                    trades = fixMerchantTradeDefs(trades);
                }
                java.util.List<EconomyPreset.QuestDef> quests =
                        prof != null && !prof.quests().isEmpty() ? prof.quests() : builtin.quests();
                if (root.has("questPool") && root.get("questPool").isJsonArray()) {
                    quests = parseQuests(root, id);
                }
                EconomyPreset.HireDef hire = prof == null ? null : prof.hire();
                Map<String, String> hireLines = prof == null ? Map.of() : prof.hireLines();
                if (root.has("hire")) {
                    hire = root.get("hire").isJsonObject() ? parseHire(root, id) : null;
                }
                if (root.has("hireLines")) hireLines = parseHireLines(root);
                Map<String, String> equipment = prof == null ? Map.of() : prof.equipment();
                if (root.has("equipment")) equipment = parseEquipment(root);
                java.util.List<EconomyPreset.SecretDef> secrets = parseSecrets(root);
                if (secrets.isEmpty() && root.has("depth") && root.get("depth").isJsonObject()) {
                    secrets = parseSecrets(root.getAsJsonObject("depth"));
                }
                DepthPreset depth = depthPresets == null ? null : depthPresets.get(id);
                if (secrets.isEmpty() && depth != null) secrets = depth.secrets();
                boolean canTrade = root.has("canTrade") ? root.get("canTrade").getAsBoolean()
                        : !trades.isEmpty();
                boolean canHire = root.has("canHire") ? root.get("canHire").getAsBoolean()
                        : hire != null || builtin.canHire();
                if (!canTrade) trades = List.of();
                if (!canHire) hire = null;
                EconomyPreset.ItemDef bonus = parseItem(root, "bonusItem");
                if (bonus != null && !validItem(bonus, id + " bonusItem")) bonus = null;
                if (bonus == null) bonus = builtin.bonusItem();
                int bonusAffinity = intOr(root, "bonusAffinity", builtin.bonusAffinity());
                boolean canRevive = root.has("canRevive") ? root.get("canRevive").getAsBoolean()
                        : prof != null && "priest".equals(prof.id());
                int reviveTier = intOr(root, "reviveCostTier", 1);
                boolean permanent = root.has("permanentDeath") && root.get("permanentDeath").getAsBoolean();
                String faction = strOr(root, "factionId");
                if (faction.isBlank()) faction = defaultFaction(id, prof);
                out.put(id, new EconomyPreset(trades, quests, secrets,
                        canTrade, canHire, bonus, bonusAffinity, hire, hireLines, equipment,
                        canRevive, reviveTier, permanent, faction).clamped());
            } catch (Exception e) {
                LOGGER.warn("[MyNPC] 模板 trades/questPool 解析失敗 {}：{}", file.getFileName(), e.toString());
            }
        }
        long withTrades = out.values().stream().filter(e -> !e.trades().isEmpty()).count();
        long withQuests = out.values().stream().filter(e -> !e.quests().isEmpty()).count();
        LOGGER.info("[MyNPC] economy presets loaded templates={} withTrades={} withQuests={}",
                out.size(), withTrades, withQuests);
        return out;
    }

    /** 1.7 勢力預設：模板沒寫 factionId 時依範例 id/職業給合理預設。 */
    private static String defaultFaction(String templateId, ProfessionPreset prof) {
        return switch (templateId == null ? "" : templateId) {
            case "priest_anser" -> "holy_church";
            case "noble_kid_xiaojue" -> "kingdom";
            case "merchant_ama", "blacksmith_hammer", "mechanic_laojin" -> "guild";
            case "sentry_heiya" -> "wasteland_gang";
            case "scavenger_tiepi", "water_merchant_aquan", "doctor_baige", "radio_host_xiaobo" -> "scavengers";
            case "jingjing", "wanderer_no_name" -> "none";
            default -> prof != null && "priest".equals(prof.id()) ? "holy_church" : "river_village";
        };
    }

    private static ProfessionPreset professionOfTemplateQuiet(String templateId) {
        if (templateProfession == null || professions == null) return null;
        String pid = templateProfession.get(templateId);
        return pid == null ? null : professions.get(pid);
    }

    private static int intOr(JsonObject o, String key, int fallback) {
        try {
            return o.has(key) ? o.get(key).getAsInt() : fallback;
        } catch (Exception e) {
            return fallback;
        }
    }


    /** 預設檔 formatVersion（讀不到回 0）。 */
    private static int presetFormatVersion(String text) {
        try {
            JsonObject o = JsonParser.parseString(text).getAsJsonObject();
            return o.has("formatVersion") ? o.get("formatVersion").getAsInt() : 0;
        } catch (Exception e) {
            return 0;
        }
    }

    /**
     * 1.13.1 預設升級：config 裡的舊版預設（formatVersion 較低）先備份 .bak 再換新版，
     * 讓修好的作息/交易/勢力真的進到舊安裝；使用者自訂模板（非內建 id）不碰。
     * 回傳 true 表示已刷新（呼叫端不用再釋出）。
     */
    private static boolean upgradePresetIfOld(Path target, String resource) {
        try {
            if (!Files.exists(target)) return false;
            String embedded = resourceText(resource);
            if (embedded == null) return false;
            int jarVer = presetFormatVersion(embedded);
            String current = Files.readString(target, StandardCharsets.UTF_8);
            int curVer = presetFormatVersion(current);
            if (jarVer <= curVer) return false;
            Path bak = target.resolveSibling(target.getFileName() + ".bak-v" + curVer);
            if (!Files.exists(bak)) Files.copy(target, bak);
            Files.writeString(target, embedded, StandardCharsets.UTF_8);
            LOGGER.info("[MyNPC] preset upgraded {} v{}->v{} (backup {})", target, curVer, jarVer, bak);
            return true;
        } catch (Exception e) {
            LOGGER.warn("[MyNPC] preset upgrade failed {}: {}", target, e.toString());
            return false;
        }
    }

    /**
     * 資料夾不存在（第一次啟動）釋出全部範例；已存在只補 1.1 新增範例中缺的檔，
     * 使用者刪掉的舊範例不會長回來，自己改過的檔也不覆蓋。
     */
    private static void releaseDefaults(Path dir, String kind, String[] ids) {
        try {
            Files.createDirectories(dir);
            Path marker = dir.resolve(".released");
            // 1.8.5 毒標記遷移：1.8~1.8.3 的舊版把「全部 id」寫進 .released，
            // 就算檔案根本沒釋出（如 1.7 新增的 priest.json / priest_anser.json），
            // 之後永遠補不進來（牧師降級村民賣麵包、小隊少安瑟同根因）。
            // .released-v2 不存在時做一次性遷移：缺的預設檔補釋出一次；
            // 之後使用者刪範例仍尊重標記、不長回來。
            Path markerV2 = dir.resolve(".released-v2");
            boolean migrate = !Files.exists(markerV2);
            java.util.Set<String> released = new java.util.HashSet<>();
            boolean legacy = !Files.exists(marker) && Files.list(dir).anyMatch(p -> p.toString().endsWith(".json"));
            if (Files.exists(marker)) released.addAll(Files.readAllLines(marker, StandardCharsets.UTF_8));
            // 1.8.4 修牧師麵包根因：舊安裝無標記時，舊版把「全部 id」都標已釋出，
            // 新版才新增的範例（如 1.7 的 priest.json）永遠補不進舊 config，
            // GUI 選牧師查不到職業被降級村民、套到村民麵包交易表。
            // 改：舊安裝只把「檔案真的存在」的標已釋出，缺的照常補釋出一次
            //（代價：舊安裝曾手刪的範例會長回來一次，之後標記接手不再長）。
            if (legacy) for (String id : ids)
                if (Files.exists(dir.resolve(id + ".json"))) released.add(id);
            for (String id : ids) {
                upgradePresetIfOld(dir.resolve(id + ".json"),
                        "/mynpc-presets/" + kind + "/" + id + ".json");
                if (released.contains(id) && !migrate) continue;
                released.add(id);
                if (Files.exists(dir.resolve(id + ".json"))) continue;
                String resource = "/mynpc-presets/" + kind + "/" + id + ".json";
                try (InputStream in = PresetStore.class.getResourceAsStream(resource)) {
                    if (in == null) {
                        LOGGER.warn("[MyNPC] 內建範例找不到：{}", resource);
                        continue;
                    }
                    Files.write(dir.resolve(id + ".json"), in.readAllBytes());
                    LOGGER.info("[MyNPC] preset released {}", dir.resolve(id + ".json"));
                }
            }
            Files.write(marker, released, StandardCharsets.UTF_8);
            if (migrate) Files.writeString(markerV2, "1.8.5\n", StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOGGER.error("[MyNPC] 釋出範例失敗 {}：{}", dir, e.toString());
        }
    }

    /** 1.8：單檔預設釋出（emotion-lines.json），存在不覆寫、刪掉不長回來（標記檔）。 */
    private static void releaseSingle(String fileName) {
        try {
            Path dir = FMLPaths.CONFIGDIR.get().resolve("mynpc");
            Files.createDirectories(dir);
            Path marker = dir.resolve(".released-single");
            java.util.Set<String> released = new java.util.HashSet<>();
            if (Files.exists(marker)) released.addAll(Files.readAllLines(marker, StandardCharsets.UTF_8));
            upgradePresetIfOld(dir.resolve(fileName), "/mynpc-presets/" + fileName);
            if (released.contains(fileName)) return;
            released.add(fileName);
            Path target = dir.resolve(fileName);
            if (!Files.exists(target)) {
                String text = resourceText("/mynpc-presets/" + fileName);
                if (text != null) {
                    Files.writeString(target, text, StandardCharsets.UTF_8);
                    LOGGER.info("[MyNPC] preset released {}", target);
                }
            }
            Files.write(marker, released, StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOGGER.warn("[MyNPC] 釋出 {} 失敗：{}", fileName, e.toString());
        }
    }

    /**
     * 1.1 角色匯出：把活體 NPC 的角色資料寫成全域角色庫模板
     * config/mynpc/npcs/<id>.json（名稱/職業/人設/skin/worldId/idleLines，
     * 不含記憶與座標——那些屬於世界裡的實例，不進角色庫）。
     * 回傳模板 id；檔案已存在時自動加後綴，不覆蓋既有模板。
     */
    public static synchronized String exportTemplate(NpcData data, String entityUuid) throws IOException {
        String base = data.id != null && data.id.matches("[a-z0-9_]+") ? data.id
                : "exported_" + entityUuid.replace("-", "").substring(0, 8);
        Path dir = npcsDir();
        Files.createDirectories(dir);
        String id = base;
        int n = 2;
        while (Files.exists(dir.resolve(id + ".json"))) {
            id = base + "_" + n++;
        }
        NpcData out = new NpcData(id, data.name, data.profession, data.personaPrompt,
                data.worldId, data.skinId, NpcData.CURRENT_FORMAT_VERSION, data.idleLines, data.skinModel);
        Files.writeString(dir.resolve(id + ".json"), out.toJson() + "\n", StandardCharsets.UTF_8);
        LOGGER.info("[MyNPC] template exported id={} name={} file={}", id, data.name, dir.resolve(id + ".json"));
        return id;
    }

    private static Map<String, WorldData> loadWorlds() {
        Map<String, WorldData> out = new LinkedHashMap<>();
        for (Path file : jsonFiles(worldsDir())) {
            try {
                WorldData w = WorldData.fromJson(Files.readString(file, StandardCharsets.UTF_8));
                if (w.id.isBlank()) {
                    LOGGER.warn("[MyNPC] 世界觀檔缺 id，跳過：{}", file.getFileName());
                    continue;
                }
                out.put(w.id, w);
            } catch (IOException e) {
                LOGGER.warn("[MyNPC] 世界觀檔讀不到 {}：{}", file.getFileName(), e.toString());
            }
        }
        return out;
    }

    private static Map<String, NpcData> loadTemplates() {
        Map<String, NpcData> out = new LinkedHashMap<>();
        for (Path file : jsonFiles(npcsDir())) {
            try {
                NpcData t = NpcData.fromJson(Files.readString(file, StandardCharsets.UTF_8));
                // fromJson 對缺 id 會自動生 UUID；模板必須有固定 id 才能用指令叫，
                // 所以 id 不是檔名/不是英數字開頭的固定字串時視為壞檔跳過。
                if (t.name.isBlank() || t.id.length() == 36 && t.id.contains("-")) {
                    LOGGER.warn("[MyNPC] NPC 模板缺 id 或 name，跳過：{}", file.getFileName());
                    continue;
                }
                out.put(t.id, t);
            } catch (IOException e) {
                LOGGER.warn("[MyNPC] NPC 模板讀不到 {}：{}", file.getFileName(), e.toString());
            }
        }
        return out;
    }

    private static List<Path> jsonFiles(Path dir) {
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (Stream<Path> s = Files.list(dir)) {
            return s.filter(p -> p.getFileName().toString().endsWith(".json"))
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .toList();
        } catch (IOException e) {
            LOGGER.warn("[MyNPC] 列不出資料夾 {}：{}", dir, e.toString());
            return List.of();
        }
    }
}
