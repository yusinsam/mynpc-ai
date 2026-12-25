package com.example.mynpc.platform.entity;

import com.example.mynpc.core.Depth;
import com.example.mynpc.core.Factions;
import com.example.mynpc.core.NpcData;
import com.example.mynpc.core.Relations;
import com.example.mynpc.core.Traits;
import com.example.mynpc.platform.spawn.NpcSpawner;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 1.8.1 舊存檔相容 normalize（集中清洗，載入永遠不崩）。
 *
 * 原則：
 * - 只修 MyNPC 自己的欄位，原版欄位（Health/Pos/裝備等）不碰；
 *   goneNbt 額外沿用 1.8 的原版瞬時狀態清洗（火/藥效/牽繩…）。
 * - 缺欄位補預設、超範圍 clamp、型別錯誤（字串數字嘗試解析、其餘給預設）、
 *   壞 UUID 丟棄、特質互斥/重複/未知去重（Traits.sanitize）、skinId 越界歸 0、
 *   關係邊舊 Affinity 單值轉「初始關係」因子、耐心 Map 異常值清洗。
 * - 直接把 tag 修成 canonical 值再交給原本的解析程式（解析端 clamp 保留當第二道防線）。
 * - 回傳 Report 計數，呼叫端只在有修正時 log 一行，避免正常存檔洗版。
 *   目前版本存檔應為 0 修正（可選欄位缺席不算修正）。
 */
public final class NpcNormalize {
    private NpcNormalize() {}

    /** 修正計數（依類別）。total=0 代表這份存檔本來就乾淨。 */
    public static final class Report {
        private final Map<String, Integer> counts = new LinkedHashMap<>();
        public void add(String category) { counts.merge(category, 1, Integer::sum); }
        public void add(String category, int n) { if (n > 0) counts.merge(category, n, Integer::sum); }
        public void merge(Report other) { other.counts.forEach(this::add); }
        public int total() { return counts.values().stream().mapToInt(Integer::intValue).sum(); }
        @Override public String toString() { return counts.toString(); }
    }

    // 耐心上限合法範圍：DepthPreset 20..100 再疊特質 delta（健談+20/寡言-15，applyDepthPreset 夾 10..120）。
    static final int PATIENCE_MAX_MIN = 10;
    static final int PATIENCE_MAX_MAX = 120;

    private static final String[] GONE_TRANSIENT_KEYS = {
            "Fire", "HurtTime", "DeathTime", "FallDistance", "Motion",
            "active_effects", "SleepingX", "SleepingY", "SleepingZ", "Leash",
            "PortalCooldown", "AbsorptionAmount", "HurtByTimestamp"};

    /** goneNbt 清洗：1.8 原版瞬時狀態移除 + 1.8.1 欄位 normalize。 */
    public static Report normalizeGoneTag(CompoundTag tag) {
        Report report = new Report();
        if (tag == null) return report;
        for (String key : GONE_TRANSIENT_KEYS) {
            if (tag.contains(key)) { tag.remove(key); report.add("goneTransient"); }
        }
        report.merge(normalizeEntityTag(tag));
        return report;
    }

    /** 活體 NPC 的 MyNPC 欄位清洗（readAdditionalSaveData 載入前呼叫）。 */
    public static Report normalizeEntityTag(CompoundTag tag) {
        Report r = new Report();
        if (tag == null) return r;

        // ---- 基本身分 ----
        int formatVersion = intField(tag, "FormatVersion", NpcData.CURRENT_FORMAT_VERSION, r);
        if (formatVersion < 1 || formatVersion > NpcData.CURRENT_FORMAT_VERSION) {
            tag.putInt("FormatVersion", NpcData.CURRENT_FORMAT_VERSION);
            r.add("formatVersion");
        }
        String name = stringField(tag, "NpcName", "", 32, r).strip();
        if (name.isBlank()) {
            name = "無名 NPC";
            tag.putString("NpcName", name);
            r.add("nameDefault");
        } else if (!name.equals(tag.getString("NpcName"))) {
            tag.putString("NpcName", name);
        }
        stringField(tag, "Profession", "村民", 32, r);
        if (tag.getString("Profession").isBlank()) {
            tag.putString("Profession", "村民");
            r.add("professionDefault");
        }
        stringField(tag, "Persona", "", NpcSpawner.MAX_PERSONA_LENGTH, r);
        stringField(tag, "WorldId", "", 64, r);
        stringField(tag, "TemplateId", "", 64, r);
        stringField(tag, "ProfessionId", "", 64, r);
        if (tag.getString("NpcId").isBlank()) {
            tag.putString("NpcId", UUID.randomUUID().toString());
            r.add("npcIdDefault");
        }
        // skinId 越界歸 0（不夾到最大值：越界多半是舊版/壞資料，歸 0 最可預期）
        int skinId = intField(tag, "SkinId", 0, r);
        if (skinId < 0 || skinId >= NpcSpawner.SKIN_COUNT) {
            tag.putInt("SkinId", 0);
            r.add("skinIdReset");
        }
        // 1.13a：skinModel 只認 classic/slim，舊存檔缺欄位補 classic
        String sm = tag.getString("SkinModel");
        if (!"classic".equals(sm) && !"slim".equals(sm)) {
            tag.putString("SkinModel", "classic");
            r.add("skinModelReset");
        }

        // ---- 行為/家點/跟隨 ----
        String behavior = tag.getString("Behavior");
        if (!behavior.isBlank() && !isBehavior(behavior)) {
            tag.remove("Behavior"); // 交給職業預設行為
            r.add("behaviorReset");
        }
        int homeKeys = (tag.contains("HomeX") ? 1 : 0) + (tag.contains("HomeY") ? 1 : 0)
                + (tag.contains("HomeZ") ? 1 : 0);
        if (homeKeys > 0 && homeKeys < 3) {
            tag.remove("HomeX"); tag.remove("HomeY"); tag.remove("HomeZ");
            r.add("homePartial");
        }
        String follow = tag.getString("FollowTarget");
        if (!follow.isBlank() && !isUuid(follow)) {
            tag.putString("FollowTarget", "");
            r.add("followTargetReset");
        }
        normalizeIdleLines(tag, r);

        // ---- 深度：耐心/氣質/情緒/作息/弱點 ----
        int patienceMax = clampField(tag, "PatienceMax", 60, PATIENCE_MAX_MIN, PATIENCE_MAX_MAX, r);
        clampField(tag, "Patience", patienceMax, 0, patienceMax, r);
        clampField(tag, "Temperament", 2, 0, 4, r);
        String emotion = tag.getString("Emotion");
        boolean emotionValid = isEmotion(emotion);
        if (!emotionValid) {
            tag.putString("Emotion", Depth.Emotion.CALM.name());
            r.add("emotionReset");
            emotion = Depth.Emotion.CALM.name();
        }
        int intensity = clampField(tag, "EmotionIntensity", 0, 0, 4, r);
        if (intensity == 0 && !Depth.Emotion.CALM.name().equals(emotion)) {
            tag.putString("Emotion", Depth.Emotion.CALM.name());
            r.add("emotionCalm");
        } else if (intensity > 0 && Depth.Emotion.CALM.name().equals(emotion)) {
            tag.putInt("EmotionIntensity", 0);
            r.add("emotionCalm");
        }
        normalizeSchedule(tag, r);
        clampField(tag, "WeaknessThunder", 0, 0, 4, r);
        clampField(tag, "WeaknessDark", 0, 0, 4, r);
        clampField(tag, "WeaknessWater", 0, 0, 4, r);
        clampField(tag, "WeaknessFire", 0, 0, 4, r);
        clampField(tag, "GrowthXp", 0, 0, 9999, r);
        clampField(tag, "GrowthWeaknessReductions", 0, 0, 2, r);
        normalizeStringMap(tag, "EmotionLines", 16, 200, r);
        normalizeStringMap(tag, "HireLines", 16, 200, r);

        // ---- 好感（每玩家）/釘選/記憶 ----
        normalizeAffinityMap(tag, "Affinity", r);
        long lastUpdate = longField(tag, "LastUpdateGameTime", -1L, r);
        if (lastUpdate < -1L) {
            tag.putLong("LastUpdateGameTime", -1L);
            r.add("lastUpdateReset");
        }
        normalizePinned(tag, r);
        stringField(tag, "MemorySummary", "", 1000, r);
        String history = tag.getString("MemoryHistory");
        if (history.length() > 20000) {
            tag.putString("MemoryHistory", "[]");
            r.add("memoryHistoryReset");
        }

        // ---- 經濟：交易/任務/秘密/每日計數 ----
        normalizeTrades(tag, r);
        normalizeQuests(tag, r);
        normalizeActiveQuests(tag, r);
        normalizeLongMap(tag, "QuestCooldowns", 128, r);
        normalizeSecrets(tag, r);
        normalizeDailyCounters(tag, r);
        if (!tag.contains("CanTrade", Tag.TAG_BYTE)) {
            boolean hasTrades = tag.contains("Trades", Tag.TAG_LIST)
                    && !tag.getList("Trades", Tag.TAG_COMPOUND).isEmpty();
            tag.putBoolean("CanTrade", hasTrades);
            r.add("canTradeDefault");
        }
        boolField(tag, "CanHire", false, r);
        boolField(tag, "CanRevive", false, r);
        // 1.8.3 舊存檔牧師修正：職業文字寫牧師但 ProfessionId 空/CanRevive 未開、
        // 還殘留麵包等交易表（真機回報）。牧師永遠不交易不僱傭，只復活。
        boolean priestLike = "priest".equals(tag.getString("ProfessionId"))
                || "priest_anser".equals(tag.getString("TemplateId"))
                || tag.getString("Profession").contains("牧師");
        if (priestLike && !tag.getBoolean("InteractionsCustomized")) { // 玩家明確勾過交易/僱傭就照他的
            if (!"priest".equals(tag.getString("ProfessionId"))) { tag.putString("ProfessionId", "priest"); r.add("priestFix"); }
            if (!tag.getBoolean("CanRevive")) { tag.putBoolean("CanRevive", true); r.add("priestFix"); }
            if (tag.getBoolean("CanTrade")) { tag.putBoolean("CanTrade", false); r.add("priestFix"); }
            if (tag.getBoolean("CanHire")) { tag.putBoolean("CanHire", false); r.add("priestFix"); }
            if (tag.contains("Trades", Tag.TAG_LIST) && !tag.getList("Trades", Tag.TAG_COMPOUND).isEmpty()) {
                tag.put("Trades", new ListTag()); r.add("priestFix");
            }
            if (tag.contains("HireDef")) { tag.remove("HireDef"); r.add("priestFix"); }
        }
        boolField(tag, "PermanentDeath", false, r);
        String faction = Factions.sanitize(tag.getString("FactionId"));
        if (!faction.equals(tag.getString("FactionId"))) {
            tag.putString("FactionId", faction);
            r.add("factionReset");
        }
        clampField(tag, "ReviveCostTier", 1, 1, 3, r);
        clampField(tag, "ReviveCount", 0, 0, 9999, r);
        for (String key : new String[]{"WeakUntil", "ReviveReady", "LastDeathDay"}) {
            long v = longField(tag, key, -1L, r);
            if (v < -1L) { tag.putLong(key, -1L); r.add("timeReset"); }
        }
        if (tag.contains("BonusItem")) {
            if (tag.getString("BonusItem").isBlank()) {
                tag.remove("BonusItem"); tag.remove("BonusCount"); tag.remove("BonusAffinity");
                r.add("bonusRemoved");
            } else {
                clampField(tag, "BonusCount", 1, 1, 64, r);
                clampField(tag, "BonusAffinity", 0, -100, 100, r);
            }
        }

        // ---- 耐心 Map（每玩家）＋舊版全域耐心轉換 ----
        normalizePatienceByPlayer(tag, patienceMax, r);
        clampField(tag, "ActivityRadius", 32, 8, 256, r);

        // ---- 僱傭 ----
        normalizeHire(tag, r);

        // ---- 特質/關係/已知事實 ----
        normalizeTraits(tag, "Traits", r);
        if (tag.contains("Relations")) {
            ListTag edges = tag.getList("Relations", Tag.TAG_COMPOUND);
            ListTag cleaned = normalizeEdgesTag(edges, tag.getString("UUID"), r);
            tag.put("Relations", cleaned);
        }
        normalizeKnownFacts(tag, r);
        return r;
    }

    /** 總名冊 SavedData 清洗（NpcRegistryData.load 載入前呼叫）。 */
    public static Report normalizeRegistryTag(CompoundTag tag) {
        Report r = new Report();
        if (tag == null) return r;
        ListTag entries = tag.getList("Entries", Tag.TAG_COMPOUND);
        ListTag keptEntries = new ListTag();
        Set<String> seenUuid = new LinkedHashSet<>();
        for (Tag el : entries) {
            CompoundTag t = (CompoundTag) el;
            String uuid = t.getString("Uuid");
            if (uuid.isBlank() || !isUuid(uuid)) { r.add("registryEntryDropped"); continue; }
            if (!seenUuid.add(uuid)) { r.add("registryEntryDeduped"); continue; }
            stringField(t, "Name", "無名 NPC", 32, r);
            stringField(t, "TemplateId", "", 64, r);
            stringField(t, "Dimension", "", 128, r);
            stringField(t, "Profession", "", 32, r);
            stringField(t, "Behavior", "", 32, r);
            if (!isEmotion(t.getString("Emotion"))) {
                t.putString("Emotion", Depth.Emotion.CALM.name());
                r.add("emotionReset");
            }
            clampField(t, "EmotionIntensity", 0, 0, 4, r);
            int patienceMax = clampField(t, "PatienceMax", 60, PATIENCE_MAX_MIN, PATIENCE_MAX_MAX, r);
            clampField(t, "Patience", patienceMax, 0, patienceMax, r);
            int skinId = intField(t, "SkinId", 0, r);
            if (skinId < 0 || skinId >= NpcSpawner.SKIN_COUNT) {
                t.putInt("SkinId", 0);
                r.add("skinIdReset");
            }
            String sm2 = t.getString("SkinModel");
            if (!"classic".equals(sm2) && !"slim".equals(sm2)) {
                t.putString("SkinModel", "classic");
                r.add("skinModelReset");
            }
            boolField(t, "Gone", false, r);
            if (!t.contains("Alive", Tag.TAG_BYTE)) {
                t.putBoolean("Alive", !t.getBoolean("Gone"));
                r.add("aliveDefault");
            } else if (t.getBoolean("Alive") == t.getBoolean("Gone")) {
                // gone 與 alive 必須相反，以 gone 為準同步
                t.putBoolean("Alive", !t.getBoolean("Gone"));
                r.add("aliveSynced");
            }
            normalizeAffinityMap(t, "Affinity", r);
            normalizeAffinityMap(t, "PendingAffinity", r);
            normalizeStringList(t, "PendingFacts", 16, 64, r);
            if (t.contains("Edges")) {
                t.put("Edges", normalizeEdgesTag(t.getList("Edges", Tag.TAG_COMPOUND), uuid, r));
            }
            normalizeTraits(t, "Traits", r);
            String faction = Factions.sanitize(t.getString("FactionId"));
            if (!faction.equals(t.getString("FactionId"))) {
                t.putString("FactionId", faction);
                r.add("factionReset");
            }
            clampField(t, "ReviveCount", 0, 0, 9999, r);
            long deathDay = longField(t, "DeathDay", -1L, r);
            if (deathDay < -1L) { t.putLong("DeathDay", -1L); r.add("timeReset"); }
            boolField(t, "PermanentDeath", false, r);
            if (t.contains("GoneNbt", Tag.TAG_COMPOUND)) {
                r.merge(normalizeGoneTag(t.getCompound("GoneNbt")));
            } else if (t.contains("GoneNbt")) {
                t.remove("GoneNbt");
                r.add("goneNbtDropped");
            }
            keptEntries.add(t);
        }
        if (keptEntries.size() != entries.size()) tag.put("Entries", keptEntries);

        // 事實表：clamp＋去重＋上限（保留最新）
        ListTag facts = tag.getList("Facts", Tag.TAG_COMPOUND);
        ListTag keptFacts = new ListTag();
        Set<String> factIds = new LinkedHashSet<>();
        for (Tag el : facts) {
            CompoundTag t = (CompoundTag) el;
            String id = t.getString("Id");
            if (id.isBlank() || !factIds.add(id)) { r.add("factDropped"); continue; }
            clampField(t, "Polarity", 0, -1, 1, r);
            clampField(t, "Heat", 1, 1, 3, r);
            long day = longField(t, "Day", 0L, r);
            if (day < 0) { t.putLong("Day", 0L); r.add("factDayReset"); }
            stringField(t, "Description", "", 120, r);
            normalizeStringList(t, "KnownBy", 64, 64, r);
            keptFacts.add(t);
        }
        while (keptFacts.size() > 128) { keptFacts.remove(0); r.add("factTrimmed"); }
        if (keptFacts.size() != facts.size()) tag.put("Facts", keptFacts);

        // 歷史年表
        ListTag history = tag.getList("History", Tag.TAG_COMPOUND);
        ListTag keptHistory = new ListTag();
        for (Tag el : history) {
            CompoundTag t = (CompoundTag) el;
            if (t.getString("Text").isBlank()) { r.add("historyDropped"); continue; }
            long day = longField(t, "Day", 0L, r);
            if (day < 0) { t.putLong("Day", 0L); r.add("historyDayReset"); }
            stringField(t, "Text", "", 120, r);
            stringField(t, "Type", "", 32, r);
            keptHistory.add(t);
        }
        while (keptHistory.size() > 100) { keptHistory.remove(0); r.add("historyTrimmed"); }
        if (keptHistory.size() != history.size()) tag.put("History", keptHistory);
        return r;
    }

    /**
     * 關係邊清洗：舊 Affinity 單值轉因子、因子 clamp/同名合併、邊去重（同對象留第一條）、
     * 自我邊丟棄、tags/note/knownFacts 上限。回傳 canonical ListTag。
     */
    public static ListTag normalizeEdgesTag(ListTag list, String selfUuid, Report r) {
        ListTag out = new ListTag();
        Set<String> seen = new LinkedHashSet<>();
        for (Tag el : list) {
            if (out.size() >= Relations.MAX_EDGES) { r.add("edgeTrimmed"); continue; }
            CompoundTag t = (CompoundTag) el;
            String toUuid = t.getString("ToUuid");
            String toTemplate = t.getString("ToTemplateId");
            if (!toUuid.isBlank() && !isUuid(toUuid)) {
                toUuid = "";
                t.putString("ToUuid", "");
                r.add("edgeUuidReset");
            }
            if (selfUuid != null && !selfUuid.isBlank() && selfUuid.equals(toUuid)) {
                r.add("edgeSelfDropped");
                continue;
            }
            String key = !toUuid.isBlank() ? "u:" + toUuid
                    : !toTemplate.isBlank() ? "t:" + toTemplate : "";
            if (!key.isEmpty() && !seen.add(key)) { r.add("edgeDeduped"); continue; }

            ListTag factors = t.getList("Factors", Tag.TAG_COMPOUND);
            Map<String, Integer> merged = new LinkedHashMap<>();
            for (Tag fel : factors) {
                CompoundTag ft = (CompoundTag) fel;
                String fname = ft.getString("Name").strip();
                if (fname.isBlank()) fname = "未命名因子";
                if (fname.length() > 24) fname = fname.substring(0, 24);
                int value = clamp(ft.getInt("Value"), -100, 100);
                if (value != ft.getInt("Value")) r.add("factorClamped");
                if (merged.containsKey(fname)) r.add("factorMerged");
                merged.merge(fname, value, (a, b) -> clamp(a + b, -100, 100));
            }
            if (merged.isEmpty()) {
                // 舊存檔：只有 Affinity 單值（或什麼都沒有）→ 轉「初始關係」因子
                int legacy = clamp(t.getInt("Affinity"), -100, 100);
                merged.put("初始關係", legacy);
                r.add("affinityToFactor");
            }
            ListTag cleanedFactors = new ListTag();
            int sum = 0;
            for (Map.Entry<String, Integer> e : merged.entrySet()) {
                if (cleanedFactors.size() >= 12) { r.add("factorTrimmed"); break; }
                CompoundTag ft = new CompoundTag();
                ft.putString("Name", e.getKey());
                ft.putInt("Value", e.getValue());
                cleanedFactors.add(ft);
                sum += e.getValue();
            }
            t.put("Factors", cleanedFactors);
            t.putInt("Affinity", clamp(sum, -100, 100)); // 相容欄位同步
            stringField(t, "ToName", "", 32, r);
            stringField(t, "Type", "", 20, r);
            stringField(t, "Note", "", 120, r);
            normalizeStringList(t, "Tags", 4, 32, r);
            normalizeStringList(t, "KnownFacts", Relations.MAX_KNOWN_FACTS, 64, r);
            boolField(t, "Gone", false, r);
            out.add(t);
        }
        return out;
    }

    // ---------- 欄位小工具 ----------

    private static int clamp(int v, int min, int max) { return Math.max(min, Math.min(max, v)); }

    private static boolean isUuid(String s) {
        try { UUID.fromString(s); return true; } catch (IllegalArgumentException e) { return false; }
    }

    private static boolean isBehavior(String s) {
        try { CustomNpc.Behavior.valueOf(s); return true; }
        catch (IllegalArgumentException e) { return false; }
    }

    private static boolean isEmotion(String s) {
        try { Depth.Emotion.valueOf(s); return true; }
        catch (IllegalArgumentException e) { return false; }
    }

    /** 讀 int 欄位：缺席/型別錯誤補預設（字串數字嘗試解析），有修正計數。 */
    private static int intField(CompoundTag tag, String key, int fallback, Report r) {
        if (tag.contains(key, Tag.TAG_ANY_NUMERIC)) return tag.getInt(key);
        if (tag.contains(key, Tag.TAG_STRING)) {
            try {
                int parsed = Integer.parseInt(tag.getString(key).strip());
                tag.putInt(key, parsed);
                r.add("typeFixed");
                return parsed;
            } catch (NumberFormatException ignored) { }
        }
        tag.putInt(key, fallback);
        r.add("defaultFilled");
        return fallback;
    }

    private static long longField(CompoundTag tag, String key, long fallback, Report r) {
        if (tag.contains(key, Tag.TAG_ANY_NUMERIC)) return tag.getLong(key);
        if (tag.contains(key, Tag.TAG_STRING)) {
            try {
                long parsed = Long.parseLong(tag.getString(key).strip());
                tag.putLong(key, parsed);
                r.add("typeFixed");
                return parsed;
            } catch (NumberFormatException ignored) { }
        }
        tag.putLong(key, fallback);
        r.add("defaultFilled");
        return fallback;
    }

    private static int clampField(CompoundTag tag, String key, int fallback, int min, int max, Report r) {
        int v = intField(tag, key, fallback, r);
        int clamped = clamp(v, min, max);
        if (clamped != v) {
            tag.putInt(key, clamped);
            r.add("clamped");
        }
        return clamped;
    }

    /** 讀字串欄位：缺席補預設、超長截斷（不 strip，內容原樣保留）。 */
    private static String stringField(CompoundTag tag, String key, String fallback, int maxChars, Report r) {
        if (!tag.contains(key, Tag.TAG_STRING)) {
            tag.putString(key, fallback);
            r.add("defaultFilled");
            return fallback;
        }
        String v = tag.getString(key);
        if (v.length() > maxChars) {
            v = v.substring(0, maxChars);
            tag.putString(key, v);
            r.add("truncated");
        }
        return v;
    }

    private static void boolField(CompoundTag tag, String key, boolean fallback, Report r) {
        if (!tag.contains(key, Tag.TAG_BYTE)) {
            tag.putBoolean(key, fallback);
            r.add("defaultFilled");
        }
    }

    private static void normalizeIdleLines(CompoundTag tag, Report r) {
        String idle = tag.getString("IdleLines");
        if (idle.isBlank()) return;
        List<String> lines = new ArrayList<>();
        for (String line : idle.split("\n")) {
            String clean = line.strip();
            if (clean.isBlank() || lines.contains(clean)) continue;
            lines.add(clean.length() > 200 ? clean.substring(0, 200) : clean);
            if (lines.size() >= 8) break;
        }
        String joined = String.join("\n", lines);
        if (!joined.equals(idle)) {
            tag.putString("IdleLines", joined);
            r.add("idleLinesCleaned");
        }
    }

    private static void normalizeSchedule(CompoundTag tag, Report r) {
        Depth.Schedule def = Depth.Schedule.DEFAULT;
        if (!tag.contains("Schedule", Tag.TAG_COMPOUND)) {
            CompoundTag sched = new CompoundTag();
            sched.putInt("WorkStart", def.workStart());
            sched.putInt("WorkEnd", def.workEnd());
            sched.putInt("RestStart", def.restStart());
            sched.putInt("RestEnd", def.restEnd());
            sched.putInt("SleepStart", def.sleepStart());
            sched.putInt("SleepEnd", def.sleepEnd());
            tag.put("Schedule", sched);
            r.add("scheduleDefault");
            return;
        }
        CompoundTag sc = tag.getCompound("Schedule");
        String[] keys = {"WorkStart", "WorkEnd", "RestStart", "RestEnd", "SleepStart", "SleepEnd"};
        int[] defaults = {def.workStart(), def.workEnd(), def.restStart(),
                def.restEnd(), def.sleepStart(), def.sleepEnd()};
        for (int i = 0; i < keys.length; i++) {
            int v = intField(sc, keys[i], defaults[i], r);
            int wrapped = Math.floorMod(v, 24000);
            if (wrapped != v) {
                sc.putInt(keys[i], wrapped);
                r.add("scheduleWrapped");
            }
        }
    }

    private static void normalizeStringMap(CompoundTag tag, String key, int maxEntries,
                                           int maxValueChars, Report r) {
        if (!tag.contains(key)) return;
        if (!tag.contains(key, Tag.TAG_COMPOUND)) {
            tag.remove(key);
            r.add("mapDropped");
            return;
        }
        CompoundTag map = tag.getCompound(key);
        List<String> keys = new ArrayList<>(map.getAllKeys());
        int kept = 0;
        for (String k : keys) {
            if (!map.contains(k, Tag.TAG_STRING) || kept >= maxEntries) {
                map.remove(k);
                r.add("mapEntryDropped");
                continue;
            }
            String v = map.getString(k);
            if (v.length() > maxValueChars) {
                map.putString(k, v.substring(0, maxValueChars));
                r.add("truncated");
            }
            kept++;
        }
    }

    /** 好感 Map：壞 UUID key 丟棄、值 clamp -100..100、上限 128。舊版單一數字轉零 UUID。 */
    private static void normalizeAffinityMap(CompoundTag tag, String key, Report r) {
        if (tag.contains(key, Tag.TAG_ANY_NUMERIC)) {
            int legacy = clamp(tag.getInt(key), -100, 100);
            CompoundTag map = new CompoundTag();
            map.putInt(new UUID(0, 0).toString(), legacy);
            tag.put(key, map);
            r.add("affinityLegacyConverted");
            return;
        }
        if (!tag.contains(key, Tag.TAG_COMPOUND)) {
            if (tag.contains(key)) r.add("mapDropped");
            tag.put(key, new CompoundTag());
            return;
        }
        CompoundTag map = tag.getCompound(key);
        List<String> keys = new ArrayList<>(map.getAllKeys());
        int kept = 0;
        for (String k : keys) {
            if (!isUuid(k) || kept >= 128) {
                map.remove(k);
                r.add("affinityEntryDropped");
                continue;
            }
            int v = map.getInt(k);
            int clamped = clamp(v, -100, 100);
            if (clamped != v) {
                map.putInt(k, clamped);
                r.add("clamped");
            }
            kept++;
        }
    }

    private static void normalizePatienceByPlayer(CompoundTag tag, int patienceMax, Report r) {
        if (!tag.contains("PatienceByPlayer", Tag.TAG_COMPOUND)) {
            if (tag.contains("PatienceByPlayer")) r.add("mapDropped");
            CompoundTag map = new CompoundTag();
            // 舊版只有全域 Patience：轉成零 UUID 一份（沿用既有相容行為）
            int global = tag.getInt("Patience");
            if (global < patienceMax) {
                map.putInt(new UUID(0, 0).toString(), global);
                r.add("patienceLegacyConverted");
            }
            tag.put("PatienceByPlayer", map);
            return;
        }
        CompoundTag map = tag.getCompound("PatienceByPlayer");
        List<String> keys = new ArrayList<>(map.getAllKeys());
        int kept = 0;
        for (String k : keys) {
            if (!isUuid(k) || kept >= 64) {
                map.remove(k);
                r.add("patienceEntryDropped");
                continue;
            }
            int v = map.getInt(k);
            int clamped = clamp(v, 0, patienceMax);
            if (clamped != v) {
                map.putInt(k, clamped);
                r.add("clamped");
                v = clamped;
            }
            if (v >= patienceMax) {
                // 只存非滿值（滿值=沒聊過，留著只是噪音）
                map.remove(k);
                r.add("patienceFullDropped");
                continue;
            }
            kept++;
        }
    }

    private static void normalizePinned(CompoundTag tag, Report r) {
        String pinned = tag.getString("PinnedMemories");
        if (pinned.isBlank()) return;
        List<String> lines = new ArrayList<>();
        for (String line : pinned.split("\n")) {
            String clean = line.strip();
            if (clean.isBlank() || lines.contains(clean)) continue;
            lines.add(clean.length() > 200 ? clean.substring(0, 200) : clean);
        }
        while (lines.size() > 5) lines.remove(0); // 保留最新 5 條（與 pinMemory 淘汰方向一致）
        String joined = String.join("\n", lines);
        if (!joined.equals(pinned)) {
            tag.putString("PinnedMemories", joined);
            r.add("pinnedCleaned");
        }
    }

    private static void normalizeTrades(CompoundTag tag, Report r) {
        if (!tag.contains("Trades")) return;
        ListTag trades = tag.getList("Trades", Tag.TAG_COMPOUND);
        ListTag kept = new ListTag();
        for (Tag el : trades) {
            if (kept.size() >= com.example.mynpc.core.TradeCsvPolicy.MAX_TRADES) { r.add("tradeTrimmed"); continue; }
            CompoundTag t = (CompoundTag) el;
            if (t.getString("BuyItem").isBlank() || t.getString("SellItem").isBlank()) {
                r.add("tradeDropped");
                continue;
            }
            clampField(t, "BuyCount", 1, 1, 64, r);
            if (t.contains("BuyBItem")) {
                if (t.getString("BuyBItem").isBlank()) {
                    t.remove("BuyBItem"); t.remove("BuyBCount");
                    r.add("tradeBuyBRemoved");
                } else {
                    clampField(t, "BuyBCount", 1, 1, 64, r);
                }
            }
            // 1.16.2 舊存檔遷移：蛋糕不再要小麥+綠寶石，改單一 3 綠寶石（真機回報）
            if ("minecraft:cake".equals(t.getString("SellItem"))
                    && "minecraft:wheat".equals(t.getString("BuyBItem"))) {
                t.remove("BuyBItem"); t.remove("BuyBCount");
                t.putString("BuyItem", "minecraft:emerald"); t.putInt("BuyCount", 3);
                r.add("cakeTradeSingleCurrency");
            }
            clampField(t, "SellCount", 1, 1, 64, r);
            int maxUses = clampField(t, "MaxUses", 1, 1, 999, r);
            clampField(t, "Uses", 0, 0, maxUses, r);
            String restock = t.getString("Restock");
            if (!"daily".equals(restock) && !"never".equals(restock)) {
                t.putString("Restock", "daily");
                r.add("restockReset");
            }
            kept.add(t);
        }
        // 1.16.2：舊存檔的林好補上牛奶桶交易（新預設有、舊活體不會自動長出來）
        if ("merchant_ama".equals(tag.getString("TemplateId")) && kept.size() < com.example.mynpc.core.TradeCsvPolicy.MAX_TRADES
                && kept.stream().noneMatch(el -> "minecraft:milk_bucket".equals(
                        ((CompoundTag) el).getString("SellItem")))) {
            CompoundTag milk = new CompoundTag();
            milk.putString("BuyItem", "minecraft:emerald"); milk.putInt("BuyCount", 2);
            milk.putString("SellItem", "minecraft:milk_bucket"); milk.putInt("SellCount", 1);
            milk.putInt("MaxUses", 4); milk.putInt("Uses", 0); milk.putString("Restock", "daily");
            kept.add(milk); r.add("amaMilkBucketTradeAdded");
        }
        tag.put("Trades", kept);
    }

    private static void normalizeQuests(CompoundTag tag, Report r) {
        if (!tag.contains("QuestPool")) return;
        ListTag quests = tag.getList("QuestPool", Tag.TAG_COMPOUND);
        ListTag kept = new ListTag();
        Set<String> ids = new LinkedHashSet<>();
        for (Tag el : quests) {
            if (kept.size() >= 8) { r.add("questTrimmed"); continue; }
            CompoundTag t = (CompoundTag) el;
            String id = t.getString("Id").strip();
            if (id.isBlank() || !ids.add(id)) { r.add("questDropped"); continue; }
            clampField(t, "NeedCount", 1, 1, 64, r);
            clampField(t, "RewardCount", 1, 1, 64, r);
            clampField(t, "Affinity", 0, 0, 10, r);
            clampField(t, "CooldownDays", 3, 1, 30, r);
            stringField(t, "Title", "", 64, r);
            kept.add(t);
        }
        if (kept.size() != quests.size()) tag.put("QuestPool", kept);
    }

    private static void normalizeActiveQuests(CompoundTag tag, Report r) {
        if (!tag.contains("ActiveQuests")) return;
        ListTag active = tag.getList("ActiveQuests", Tag.TAG_COMPOUND);
        ListTag kept = new ListTag();
        for (Tag el : active) {
            if (kept.size() >= 64) { r.add("activeQuestTrimmed"); continue; }
            CompoundTag t = (CompoundTag) el;
            if (!isUuid(t.getString("Player")) || t.getString("QuestId").isBlank()) {
                r.add("activeQuestDropped");
                continue;
            }
            long day = longField(t, "AcceptedDay", 0L, r);
            if (day < 0) { t.putLong("AcceptedDay", 0L); r.add("questDayReset"); }
            kept.add(t);
        }
        if (kept.size() != active.size()) tag.put("ActiveQuests", kept);
    }

    private static void normalizeLongMap(CompoundTag tag, String key, int maxEntries, Report r) {
        if (!tag.contains(key)) return;
        if (!tag.contains(key, Tag.TAG_COMPOUND)) {
            tag.remove(key);
            r.add("mapDropped");
            return;
        }
        CompoundTag map = tag.getCompound(key);
        List<String> keys = new ArrayList<>(map.getAllKeys());
        int kept = 0;
        for (String k : keys) {
            if (k.isBlank() || k.length() > 128 || kept >= maxEntries) {
                map.remove(k);
                r.add("mapEntryDropped");
                continue;
            }
            long v = map.getLong(k);
            if (v < 0) {
                map.putLong(k, 0L);
                r.add("clamped");
            }
            kept++;
        }
    }

    private static void normalizeSecrets(CompoundTag tag, Report r) {
        if (!tag.contains("Secrets")) return;
        ListTag secrets = tag.getList("Secrets", Tag.TAG_COMPOUND);
        ListTag kept = new ListTag();
        for (Tag el : secrets) {
            if (kept.size() >= 4) { r.add("secretTrimmed"); continue; }
            CompoundTag t = (CompoundTag) el;
            if (t.getString("Topic").isBlank()) { r.add("secretDropped"); continue; }
            stringField(t, "Topic", "", 64, r);
            stringField(t, "Truth", "", 500, r);
            stringField(t, "Evade", "", 200, r);
            clampField(t, "RevealAffinity", 50, -100, 100, r);
            kept.add(t);
        }
        if (kept.size() != secrets.size()) tag.put("Secrets", kept);
    }

    private static void normalizeDailyCounters(CompoundTag tag, Report r) {
        if (!tag.contains("DailyCounters")) return;
        if (!tag.contains("DailyCounters", Tag.TAG_COMPOUND)) {
            tag.remove("DailyCounters");
            r.add("mapDropped");
            return;
        }
        CompoundTag map = tag.getCompound("DailyCounters");
        List<String> keys = new ArrayList<>(map.getAllKeys());
        int kept = 0;
        for (String k : keys) {
            int v = map.getInt(k);
            if (k.isBlank() || k.length() > 128 || kept >= 256 || v <= 0) {
                map.remove(k);
                r.add("dailyCounterDropped");
                continue;
            }
            if (v > 1000) {
                map.putInt(k, 1000);
                r.add("clamped");
            }
            kept++;
        }
    }

    private static void normalizeHire(CompoundTag tag, Report r) {
        boolean hireValid = false;
        if (tag.contains("HireDef", Tag.TAG_COMPOUND)) {
            CompoundTag h = tag.getCompound("HireDef");
            if (h.getString("PriceItem").isBlank()) {
                tag.remove("HireDef");
                r.add("hireDefDropped");
            } else {
                hireValid = true;
                clampField(h, "PriceCount", 1, 1, 64, r);
                clampField(h, "DurationMinutes", 10, 1, 480, r);
                boolField(h, "Renewable", false, r);
                clampField(h, "MaxRenewals", 0, 0, 24, r);
                boolField(h, "Combat", false, r);
                clampField(h, "FollowDistance", 4, 2, 8, r);
                boolField(h, "TeleportCatchUp", false, r);
                clampField(h, "MinAffinity", -100, -100, 100, r);
                clampField(h, "RefuseAtPatiencePercent", 0, 0, 100, r);
            }
        } else if (tag.contains("HireDef")) {
            tag.remove("HireDef");
            r.add("hireDefDropped");
        }
        if (tag.contains("Contract")) {
            CompoundTag c = tag.contains("Contract", Tag.TAG_COMPOUND)
                    ? tag.getCompound("Contract") : null;
            boolean contractValid = hireValid && c != null
                    && isUuid(c.getString("Employer")) && c.getLong("PaidUntil") > 0;
            if (!contractValid) {
                tag.remove("Contract");
                r.add("contractDropped");
            } else {
                clampField(c, "RenewalsUsed", 0, 0, 9999, r);
                clampField(c, "TotalPaid", 0, 0, 1_000_000, r);
            }
        }
    }

    /** 特質字串清洗：未知/重複/互斥/超過 4 個都由 Traits.sanitize 處理。 */
    private static void normalizeTraits(CompoundTag tag, String key, Report r) {
        String raw = tag.getString(key);
        if (raw.isBlank()) return;
        List<String> ids = new ArrayList<>();
        for (String part : raw.split(",")) {
            String id = part.strip();
            if (!id.isBlank()) ids.add(id);
        }
        List<String> cleaned = Traits.sanitize(ids);
        String joined = String.join(",", cleaned);
        if (!joined.equals(raw)) {
            tag.putString(key, joined);
            r.add("traitsCleaned", Math.max(1, ids.size() - cleaned.size()));
        }
    }

    private static void normalizeKnownFacts(CompoundTag tag, Report r) {
        if (!tag.contains("KnownFactIds")) return;
        normalizeStringList(tag, "KnownFactIds", Relations.MAX_KNOWN_FACTS, 64, r);
    }

    /** 字串 ListTag 清洗：去空白/重複、截斷、保留最新 maxEntries 條（事實類）或最前（tags）。 */
    private static void normalizeStringList(CompoundTag tag, String key, int maxEntries,
                                            int maxChars, Report r) {
        if (!tag.contains(key)) return;
        ListTag list = tag.getList(key, Tag.TAG_STRING);
        List<String> cleaned = new ArrayList<>();
        for (Tag el : list) {
            String v = el.getAsString().strip();
            if (v.isBlank() || cleaned.contains(v)) continue;
            cleaned.add(v.length() > maxChars ? v.substring(0, maxChars) : v);
        }
        while (cleaned.size() > maxEntries) cleaned.remove(0);
        boolean same = cleaned.size() == list.size();
        if (same) {
            for (int i = 0; i < cleaned.size(); i++) {
                if (!cleaned.get(i).equals(list.getString(i))) { same = false; break; }
            }
        }
        if (!same) {
            ListTag out = new ListTag();
            cleaned.forEach(v -> out.add(StringTag.valueOf(v)));
            tag.put(key, out);
            r.add("stringListCleaned");
        }
    }
}
