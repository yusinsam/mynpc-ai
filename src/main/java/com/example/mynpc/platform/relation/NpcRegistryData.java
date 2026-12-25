package com.example.mynpc.platform.relation;

import com.example.mynpc.core.Relations;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 1.5 總名冊＋事實表（世界層 SavedData，跟著存檔走、不串存檔）。
 * 組長第三/四次審查：只存輕量摘要（UUID/名字/座標/情緒/耐心/好感/關係邊），
 * 不複製對話紀錄；區塊卸載的 NPC 不從名單消失，上帝視角之後直接讀這裡。
 * 八卦事實只存結構化欄位＋程式模板描述句，絕不存 LLM 生成文字（防傳話幻覺）。
 * 1.21.1 寫法：SavedData.Factory（Supplier＋BiFunction），改資料必呼叫 setDirty。
 */
public final class NpcRegistryData extends SavedData {
    public static final String DATA_NAME = "mynpc_registry";
    public static final int MAX_FACTS = 128;
    public static final int FACT_TTL_DAYS = 6;

    public static final SavedData.Factory<NpcRegistryData> FACTORY = new SavedData.Factory<>(
            NpcRegistryData::new, NpcRegistryData::load);

    /** 名冊一筆輕量摘要。pendingAffinity：區塊卸載期間八卦結算的好感，載入時套用。 */
    public static final class Entry {
        public String uuid = "";
        public String name = "";
        public String templateId = "";
        public String dimension = "";
        public double x, y, z;
        public String emotion = "CALM";
        public int emotionIntensity;
        public int patience;
        public int patienceMax;
        public boolean gone;
        /** 組長第六次審查：死亡/移除標 alive=false（gone 為相容舊欄位，兩者同步）。 */
        public boolean alive = true;
        public long lastSeenGameTime;
        public final Map<String, Integer> affinity = new LinkedHashMap<>();
        public final Map<String, Integer> pendingAffinity = new LinkedHashMap<>();
        public final List<String> pendingFacts = new ArrayList<>();
        public List<Relations.Edge> edges = List.of();
        public List<String> traits = List.of();
        public String profession = "";
        public String behavior = "";
        public int skinId;
        /** 1.16.1：名冊也要存 skinModel，否則 normalize 每重啟都報 skinModelReset。 */
        public String skinModel = "classic";
        // 1.7 勢力＋死亡/復活
        public String factionId = "none";
        public String deathCause = "";      // player / mob / other
        public String killerUuid = "";
        public String killerName = "";
        public long deathDay = -1;
        public int reviveCount;
        public boolean permanentDeath;
        public CompoundTag goneNbt;          // 死亡當下全量 NBT（復活套回）
    }

    /** 結構化事實：程式事件才算（任務完成/攻擊/僱傭結清/死亡），聊天吹牛不進表。 */
    public static final class Fact {
        public String id = "";
        public String type = "";        // quest / attack / hire / death
        public int polarity;            // +1 好事、-1 壞事（立場結算用）
        public String playerUuid = "";
        public String playerName = "";
        public String subjectUuid = "";
        public String subjectName = "";
        public String subjectTemplateId = "";
        public long day;
        public int heat;                // 1 低、2 中、3 高
        public final Set<String> knownBy = new LinkedHashSet<>();
        public String description = ""; // 程式模板句，不由 AI 寫

        /** originDay = day（事件發生日）；TTL 從 originDay 算，熱度衰減不延長壽命（防永生八卦）。 */
        public long originDay() {
            return day;
        }

        public boolean expired(long today) {
            return today - day > FACT_TTL_DAYS || heat <= 0;
        }
    }

    private final Map<String, Entry> entries = new LinkedHashMap<>();
    /** 1.16.6 P2 離線待通知（合約到期等）：每玩家上限 10 條，上線補發 1 次即清。 */
    public static final int MAX_PENDING_NOTICES = 10;
    private final Map<String, List<String>> pendingNotices = new LinkedHashMap<>();

    public void addPendingNotice(UUID playerId, String message) {
        if (playerId == null || message == null || message.isBlank()) return;
        List<String> list = pendingNotices.computeIfAbsent(playerId.toString(), k -> new ArrayList<>());
        list.add(message.substring(0, Math.min(300, message.length())));
        while (list.size() > MAX_PENDING_NOTICES) list.remove(0);
        setDirty();
    }

    /** 取出並清空某玩家的待通知（上線補發用，補發 1 次即清不連發）。 */
    public List<String> drainPendingNotices(UUID playerId) {
        if (playerId == null) return List.of();
        List<String> list = pendingNotices.remove(playerId.toString());
        if (list == null || list.isEmpty()) return List.of();
        setDirty();
        return List.copyOf(list);
    }
    private final List<Fact> facts = new ArrayList<>();
    private final Set<String> dailyFactKeys = new LinkedHashSet<>();
    /** 組長第六次審查：換日結算用 lastProcessedDay，不用 %24000 猜（睡覺跳日不漏結算）。 */
    private long lastProcessedDay = -1;
    private long factSeq = 0;
    /** 1.6 世界法則開關（上帝視角設定頁，存 SavedData 跟著存檔走）。預設全開=原行為。 */
    public boolean ruleGossip = true;
    public boolean ruleCanDie = true;
    public boolean ruleSchedule = true;
    public boolean ruleRetaliate = true;
    public boolean rulePatience = true;
    public boolean ruleAffinityPrice = true;
    /** Slice3 隨機事件世界總開關（預設開；舊存檔缺欄位=開）。 */
    public boolean ruleRandomEvents = true;
    /** alpha5.5 閹割隔離開關（預設開=原行為，不刪碼只隔離）：
     *  社交/閒置台詞/粒子/魔法光環，單測時關掉只驗核心整天流程。 */
    public boolean ruleSocial = true;
    public boolean ruleIdleLines = true;
    public boolean ruleParticles = true;
    public boolean ruleMagic = true;
    /** Slice3 每人獨立開關：關閉隨機事件的玩家（持久化）。 */
    private final Set<String> encounterOptOut = new LinkedHashSet<>();
    /** Slice3 每日獎勵計數 key=玩家uuid|遊戲日 -> [有獎勵事件數, 綠寶石數]。 */
    private final Map<String, int[]> encounterDaily = new LinkedHashMap<>();
    public boolean encounterOptedOut(UUID id){return id!=null&&encounterOptOut.contains(id.toString());}
    public void setEncounterOptOut(UUID id,boolean out){
        if(id==null)return;
        if(out)encounterOptOut.add(id.toString());else encounterOptOut.remove(id.toString());
        setDirty();}
    public int[] encounterDaily(UUID id,long day){
        int[] v=encounterDaily.get(id+"|"+day);return v==null?new int[]{0,0}:v.clone();}
    public void addEncounterReward(UUID id,long day,int emeralds){
        // 只留近 7 天，避免無限成長
        encounterDaily.keySet().removeIf(k->{try{return Long.parseLong(k.substring(k.lastIndexOf('|')+1))<day-7;}catch(Exception e){return true;}});
        int[] v=encounterDaily.computeIfAbsent(id+"|"+day,k->new int[]{0,0});
        v[0]++;v[1]+=Math.max(0,emeralds);setDirty();}
    public boolean rule(String name) {
        return switch (name) {
            case "gossip" -> ruleGossip;
            case "canDie" -> ruleCanDie;
            case "schedule" -> ruleSchedule;
            case "retaliate" -> ruleRetaliate;
            case "patience" -> rulePatience;
            case "affinityPrice" -> ruleAffinityPrice;
            case "randomEvents" -> ruleRandomEvents;
            case "social" -> ruleSocial;
            case "idleLines" -> ruleIdleLines;
            case "particles" -> ruleParticles;
            case "magic" -> ruleMagic;
            default -> true;
        };
    }
    /** 隔離模式開啟前本來就開著的法則；null=現在沒在隔離。存檔，重開遊戲後也能還原。 */
    private java.util.Set<String> beforeIsolate = null;

    /** 進隔離模式；已經在隔離中就不重記，免得把「全關」當成原狀。 */
    public void isolate() {
        if (beforeIsolate == null) beforeIsolate = com.example.mynpc.core.IsolatePolicy.remember(this::rule);
        com.example.mynpc.core.IsolatePolicy.isolated().forEach(this::setRule);
        setDirty();
    }

    /** 離開隔離模式：只打開原本就開著的。沒在隔離中回 false，什麼都不動。 */
    public boolean endIsolate() {
        if (beforeIsolate == null) return false;
        com.example.mynpc.core.IsolatePolicy.restored(beforeIsolate).forEach(this::setRule);
        beforeIsolate = null;
        setDirty();
        return true;
    }

    public boolean setRule(String name, boolean value) {
        switch (name) {
            case "gossip" -> ruleGossip = value;
            case "canDie" -> ruleCanDie = value;
            case "schedule" -> ruleSchedule = value;
            case "retaliate" -> ruleRetaliate = value;
            case "patience" -> rulePatience = value;
            case "affinityPrice" -> ruleAffinityPrice = value;
            case "randomEvents" -> ruleRandomEvents = value;
            case "social" -> ruleSocial = value;
            case "idleLines" -> ruleIdleLines = value;
            case "particles" -> ruleParticles = value;
            case "magic" -> ruleMagic = value;
            default -> { return false; }
        }
        setDirty();
        return true;
    }
    /** 歷史年表（WorldBox meta 歷史借鑑）：大事紀錄上限 100 條，舊的淘汰。 */
    public static final int MAX_HISTORY = 100;
    public record HistoryEntry(long day, String type, String text) {}
    private final List<HistoryEntry> history = new ArrayList<>();
    public List<HistoryEntry> history() { return history; }
    public void addHistory(long day, String type, String text) {
        if (text == null || text.isBlank()) return;
        history.add(new HistoryEntry(day, type == null ? "" : type,
                text.substring(0, Math.min(120, text.length()))));
        while (history.size() > MAX_HISTORY) history.remove(0);
        setDirty();
    }

    public static NpcRegistryData get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage()
                .computeIfAbsent(FACTORY, DATA_NAME);
    }

    public Map<String, Entry> entries() {
        return entries;
    }

    public Entry entry(String uuid) {
        return entries.get(uuid);
    }

    public List<Fact> facts() {
        return facts;
    }

    public long lastProcessedDay() {
        return lastProcessedDay;
    }

    public void setLastProcessedDay(long day) {
        lastProcessedDay = day;
        setDirty();
    }

    public Entry upsert(String uuid) {
        Entry e = entries.computeIfAbsent(uuid, k -> {
            Entry n = new Entry();
            n.uuid = k;
            return n;
        });
        setDirty();
        return e;
    }

    public void markGone(String uuid) {
        Entry e = entries.get(uuid);
        if (e != null && (e.alive || !e.gone)) {
            e.gone = true;
            e.alive = false;
            setDirty();
        }
    }

    /**
     * 新增事實；同玩家同類型同天只產生一條（防刷，設計 2.3）。死亡按人分開算，同一天走了兩個人都要有人知道。
     * 回傳新事實或 null（被防刷擋下）。
     */
    public Fact addFact(String type, int polarity, UUID playerUuid, String playerName,
                        String subjectUuid, String subjectName, String subjectTemplateId,
                        long day, int heat, String description) {
        String key = playerUuid + "|" + type + ("death".equals(type) ? "|" + subjectUuid : "") + "|" + day;
        if (dailyFactKeys.contains(key)) return null;
        dailyFactKeys.add(key);
        dailyFactKeys.removeIf(k -> !k.endsWith("|" + day) && !k.endsWith("|" + (day - 1)));
        Fact f = new Fact();
        f.id = "fact_" + (++factSeq);
        f.type = type;
        f.polarity = polarity;
        f.playerUuid = playerUuid == null ? "" : playerUuid.toString();
        f.playerName = playerName == null ? "玩家" : playerName;
        f.subjectUuid = subjectUuid == null ? "" : subjectUuid;
        f.subjectName = subjectName == null ? "" : subjectName;
        f.subjectTemplateId = subjectTemplateId == null ? "" : subjectTemplateId;
        f.day = day;
        f.heat = Math.max(1, Math.min(3, heat));
        f.description = description == null ? "" : description;
        if (!f.subjectUuid.isBlank()) f.knownBy.add(f.subjectUuid);
        facts.add(f);
        addHistory(day, type, description);
        while (facts.size() > MAX_FACTS) facts.remove(0);
        setDirty();
        return f;
    }

    public Fact factById(String id) {
        for (Fact f : facts) if (f.id.equals(id)) return f;
        return null;
    }

    public void clearFacts() {
        facts.clear();
        dailyFactKeys.clear();
        setDirty();
    }

    /** 每日結算後淘汰過期事實（TTL 5-7 天，定 6 天；熱度歸零也停）。 */
    public int pruneFacts(long today) {
        int before = facts.size();
        facts.removeIf(f -> f.expired(today));
        if (facts.size() != before) setDirty();
        return before - facts.size();
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider provider) {
        tag.putInt("SchemaVersion", com.example.mynpc.core.SchemaMigration.CURRENT);
        ListTag entryList = new ListTag();
        for (Entry e : entries.values()) {
            CompoundTag t = new CompoundTag();
            t.putString("Uuid", e.uuid);
            t.putString("Name", e.name);
            t.putString("TemplateId", e.templateId);
            t.putString("Dimension", e.dimension);
            t.putDouble("X", e.x);
            t.putDouble("Y", e.y);
            t.putDouble("Z", e.z);
            t.putString("Emotion", e.emotion);
            t.putInt("EmotionIntensity", e.emotionIntensity);
            t.putInt("Patience", e.patience);
            t.putInt("PatienceMax", e.patienceMax);
            t.putBoolean("Gone", e.gone);
            t.putBoolean("Alive", e.alive);
            t.putLong("LastSeen", e.lastSeenGameTime);
            CompoundTag aff = new CompoundTag();
            e.affinity.forEach(aff::putInt);
            t.put("Affinity", aff);
            CompoundTag pend = new CompoundTag();
            e.pendingAffinity.forEach(pend::putInt);
            t.put("PendingAffinity", pend);
            ListTag pf = new ListTag();
            e.pendingFacts.forEach(id -> pf.add(StringTag.valueOf(id)));
            t.put("PendingFacts", pf);
            t.put("Edges", edgesToTag(e.edges));
            t.putString("Traits", String.join(",", e.traits));
            t.putString("Profession", e.profession);
            t.putString("Behavior", e.behavior);
            t.putInt("SkinId", e.skinId);
            t.putString("SkinModel", com.example.mynpc.core.SkinModel.sanitize(e.skinModel).id());
            t.putString("FactionId", e.factionId);
            t.putString("DeathCause", e.deathCause);
            t.putString("KillerUuid", e.killerUuid);
            t.putString("KillerName", e.killerName);
            t.putLong("DeathDay", e.deathDay);
            t.putInt("ReviveCount", e.reviveCount);
            t.putBoolean("PermanentDeath", e.permanentDeath);
            if (e.goneNbt != null) t.put("GoneNbt", e.goneNbt);
            entryList.add(t);
        }
        tag.put("Entries", entryList);
        ListTag factList = new ListTag();
        for (Fact f : facts) {
            CompoundTag t = new CompoundTag();
            t.putString("Id", f.id);
            t.putString("Type", f.type);
            t.putInt("Polarity", f.polarity);
            t.putString("PlayerUuid", f.playerUuid);
            t.putString("PlayerName", f.playerName);
            t.putString("SubjectUuid", f.subjectUuid);
            t.putString("SubjectName", f.subjectName);
            t.putString("SubjectTemplateId", f.subjectTemplateId);
            t.putLong("Day", f.day);
            t.putInt("Heat", f.heat);
            t.putString("Description", f.description);
            ListTag known = new ListTag();
            f.knownBy.forEach(u -> known.add(StringTag.valueOf(u)));
            t.put("KnownBy", known);
            factList.add(t);
        }
        tag.put("Facts", factList);
        ListTag keys = new ListTag();
        dailyFactKeys.forEach(k -> keys.add(StringTag.valueOf(k)));
        tag.put("DailyFactKeys", keys);
        tag.putLong("LastGossipDay", lastProcessedDay);
        tag.putLong("LastProcessedDay", lastProcessedDay);
        tag.putLong("FactSeq", factSeq);
        ListTag hist = new ListTag();
        for (HistoryEntry h : history) {
            CompoundTag t = new CompoundTag();
            t.putLong("Day", h.day());
            t.putString("Type", h.type());
            t.putString("Text", h.text());
            hist.add(t);
        }
        tag.put("History", hist);
        CompoundTag notices = new CompoundTag();
        pendingNotices.forEach((uuid, msgs) -> {
            ListTag l = new ListTag();
            msgs.forEach(m -> l.add(StringTag.valueOf(m)));
            notices.put(uuid, l);
        });
        tag.put("PendingNotices", notices);
        CompoundTag rules = new CompoundTag();
        rules.putBoolean("Gossip", ruleGossip);
        rules.putBoolean("CanDie", ruleCanDie);
        rules.putBoolean("Schedule", ruleSchedule);
        rules.putBoolean("Retaliate", ruleRetaliate);
        rules.putBoolean("Patience", rulePatience);
        rules.putBoolean("AffinityPrice", ruleAffinityPrice);
        rules.putBoolean("RandomEvents", ruleRandomEvents);
        rules.putBoolean("Social", ruleSocial);
        rules.putBoolean("IdleLines", ruleIdleLines);
        rules.putBoolean("Particles", ruleParticles);
        rules.putBoolean("Magic", ruleMagic);
        if (beforeIsolate != null) rules.putString("BeforeIsolate", String.join(",", beforeIsolate));
        tag.put("WorldRules", rules);
        ListTag optOut = new ListTag();
        encounterOptOut.forEach(u -> optOut.add(StringTag.valueOf(u)));
        tag.put("EncounterOptOut", optOut);
        CompoundTag daily = new CompoundTag();
        encounterDaily.forEach((k, v) -> daily.putIntArray(k, v));
        tag.put("EncounterDaily", daily);
        return tag;
    }

    private static NpcRegistryData load(CompoundTag tag, HolderLookup.Provider provider) {
        // 1.8.1 舊存檔相容：名冊/事實/年表/goneNbt 先集中 normalize 再解析，壞資料不崩。
        var normalizeReport = com.example.mynpc.platform.entity.NpcNormalize.normalizeRegistryTag(tag);
        if (normalizeReport.total() > 0) {
            com.mojang.logging.LogUtils.getLogger().info(
                    "[MyNPC] normalize registry fixes={} {}", normalizeReport.total(), normalizeReport);
        }
        NpcRegistryData data = new NpcRegistryData();
        // 1.16.1：normalize 補的欄位（如舊名冊缺 SkinModel）要寫回存檔，
        // 否則每次重啟都重報同樣修正。標 dirty 讓下次存檔落盤。
        if (normalizeReport.total() > 0) data.setDirty();
        for (Tag el : tag.getList("Entries", Tag.TAG_COMPOUND)) {
            CompoundTag t = (CompoundTag) el;
            Entry e = new Entry();
            e.uuid = t.getString("Uuid");
            if (e.uuid.isBlank()) continue;
            e.name = t.getString("Name");
            e.templateId = t.getString("TemplateId");
            e.dimension = t.getString("Dimension");
            e.x = t.getDouble("X");
            e.y = t.getDouble("Y");
            e.z = t.getDouble("Z");
            e.emotion = t.getString("Emotion");
            e.emotionIntensity = t.getInt("EmotionIntensity");
            e.patience = t.getInt("Patience");
            e.patienceMax = t.getInt("PatienceMax");
            e.gone = t.getBoolean("Gone");
            e.alive = t.contains("Alive") ? t.getBoolean("Alive") : !e.gone;
            e.lastSeenGameTime = t.getLong("LastSeen");
            CompoundTag aff = t.getCompound("Affinity");
            for (String k : aff.getAllKeys()) e.affinity.put(k, aff.getInt(k));
            CompoundTag pend = t.getCompound("PendingAffinity");
            for (String k : pend.getAllKeys()) e.pendingAffinity.put(k, pend.getInt(k));
            for (Tag id : t.getList("PendingFacts", Tag.TAG_STRING)) {
                e.pendingFacts.add(id.getAsString());
            }
            e.edges = edgesFromTag(t.getList("Edges", Tag.TAG_COMPOUND));
            String tr = t.getString("Traits");
            e.traits = tr.isBlank() ? List.of() : List.of(tr.split(","));
            e.profession = t.getString("Profession");
            e.behavior = t.getString("Behavior");
            e.skinId = t.getInt("SkinId");
            e.skinModel = com.example.mynpc.core.SkinModel.sanitize(t.getString("SkinModel")).id();
            e.factionId = com.example.mynpc.core.Factions.sanitize(t.getString("FactionId"));
            e.deathCause = t.getString("DeathCause");
            e.killerUuid = t.getString("KillerUuid");
            e.killerName = t.getString("KillerName");
            e.deathDay = t.contains("DeathDay") ? t.getLong("DeathDay") : -1;
            e.reviveCount = t.getInt("ReviveCount");
            e.permanentDeath = t.getBoolean("PermanentDeath");
            e.goneNbt = t.contains("GoneNbt") ? t.getCompound("GoneNbt") : null;
            data.entries.put(e.uuid, e);
        }
        for (Tag el : tag.getList("Facts", Tag.TAG_COMPOUND)) {
            CompoundTag t = (CompoundTag) el;
            Fact f = new Fact();
            f.id = t.getString("Id");
            f.type = t.getString("Type");
            f.polarity = t.getInt("Polarity");
            f.playerUuid = t.getString("PlayerUuid");
            f.playerName = t.getString("PlayerName");
            f.subjectUuid = t.getString("SubjectUuid");
            f.subjectName = t.getString("SubjectName");
            f.subjectTemplateId = t.getString("SubjectTemplateId");
            f.day = t.getLong("Day");
            f.heat = t.getInt("Heat");
            f.description = t.getString("Description");
            for (Tag u : t.getList("KnownBy", Tag.TAG_STRING)) f.knownBy.add(u.getAsString());
            if (!f.id.isBlank()) data.facts.add(f);
        }
        for (Tag k : tag.getList("DailyFactKeys", Tag.TAG_STRING)) {
            data.dailyFactKeys.add(k.getAsString());
        }
        data.lastProcessedDay = tag.contains("LastProcessedDay") ? tag.getLong("LastProcessedDay")
                : tag.contains("LastGossipDay") ? tag.getLong("LastGossipDay") : -1;
        data.factSeq = tag.getLong("FactSeq");
        for (Tag el : tag.getList("History", Tag.TAG_COMPOUND)) {
            CompoundTag t = (CompoundTag) el;
            data.history.add(new HistoryEntry(t.getLong("Day"), t.getString("Type"), t.getString("Text")));
            while (data.history.size() > MAX_HISTORY) data.history.remove(0);
        }
        CompoundTag notices = tag.getCompound("PendingNotices"); // 舊存檔缺欄位=空，相容
        for (String uuid : notices.getAllKeys()) {
            List<String> msgs = new ArrayList<>();
            for (Tag m : notices.getList(uuid, Tag.TAG_STRING)) {
                if (msgs.size() < MAX_PENDING_NOTICES) msgs.add(m.getAsString());
            }
            if (!msgs.isEmpty()) data.pendingNotices.put(uuid, msgs);
        }
        CompoundTag rules = tag.getCompound("WorldRules");
        if (!rules.isEmpty()) {
            if (rules.contains("BeforeIsolate")) data.beforeIsolate =
                    new java.util.LinkedHashSet<>(java.util.List.of(rules.getString("BeforeIsolate").split(",")));
            data.ruleGossip = !rules.contains("Gossip") || rules.getBoolean("Gossip");
            data.ruleCanDie = !rules.contains("CanDie") || rules.getBoolean("CanDie");
            data.ruleSchedule = !rules.contains("Schedule") || rules.getBoolean("Schedule");
            data.ruleRetaliate = !rules.contains("Retaliate") || rules.getBoolean("Retaliate");
            data.rulePatience = !rules.contains("Patience") || rules.getBoolean("Patience");
            data.ruleAffinityPrice = !rules.contains("AffinityPrice") || rules.getBoolean("AffinityPrice");
            data.ruleRandomEvents = !rules.contains("RandomEvents") || rules.getBoolean("RandomEvents");
            data.ruleSocial = !rules.contains("Social") || rules.getBoolean("Social");
            data.ruleIdleLines = !rules.contains("IdleLines") || rules.getBoolean("IdleLines");
            data.ruleParticles = !rules.contains("Particles") || rules.getBoolean("Particles");
            data.ruleMagic = !rules.contains("Magic") || rules.getBoolean("Magic");
        }
        if (tag.contains("EncounterOptOut", Tag.TAG_LIST))
            for (Tag t : tag.getList("EncounterOptOut", Tag.TAG_STRING))
                data.encounterOptOut.add(t.getAsString());
        CompoundTag dailyTag = tag.getCompound("EncounterDaily");
        for (String k : dailyTag.getAllKeys()) {
            int[] v = dailyTag.getIntArray(k);
            if (v.length >= 2) data.encounterDaily.put(k, new int[]{v[0], v[1]});
        }
        return data;
    }

    public static ListTag edgesToTag(List<Relations.Edge> edges) {
        ListTag list = new ListTag();
        for (Relations.Edge edge : edges) {
            CompoundTag t = new CompoundTag();
            t.putString("ToUuid", edge.toUuid());
            t.putString("ToTemplateId", edge.toTemplateId());
            t.putString("ToName", edge.toName());
            t.putInt("Affinity", edge.affinity()); // 相容舊版讀取
            ListTag factors = new ListTag();
            for (Relations.Factor f : edge.factors()) {
                CompoundTag ft = new CompoundTag();
                ft.putString("Name", f.name());
                ft.putInt("Value", f.value());
                factors.add(ft);
            }
            t.put("Factors", factors);
            t.putString("Type", edge.type());
            ListTag tags = new ListTag();
            edge.tags().forEach(tag -> tags.add(StringTag.valueOf(tag)));
            t.put("Tags", tags);
            t.putString("Note", edge.note());
            ListTag known = new ListTag();
            edge.knownFacts().forEach(id -> known.add(StringTag.valueOf(id)));
            t.put("KnownFacts", known);
            t.putBoolean("Gone", edge.gone());
            list.add(t);
        }
        return list;
    }

    public static List<Relations.Edge> edgesFromTag(ListTag list) {
        List<Relations.Edge> out = new ArrayList<>();
        for (Tag el : list) {
            if (out.size() >= Relations.MAX_EDGES) break;
            CompoundTag t = (CompoundTag) el;
            List<String> tags = new ArrayList<>();
            for (Tag tag : t.getList("Tags", Tag.TAG_STRING)) tags.add(tag.getAsString());
            List<String> known = new ArrayList<>();
            for (Tag id : t.getList("KnownFacts", Tag.TAG_STRING)) known.add(id.getAsString());
            java.util.List<Relations.Factor> factors = new ArrayList<>();
            for (Tag fel : t.getList("Factors", Tag.TAG_COMPOUND)) {
                CompoundTag ft = (CompoundTag) fel;
                factors.add(new Relations.Factor(ft.getString("Name"), ft.getInt("Value")));
            }
            if (factors.isEmpty()) factors.add(new Relations.Factor("初始關係", t.getInt("Affinity")));
            out.add(new Relations.Edge(t.getString("ToUuid"), t.getString("ToTemplateId"),
                    t.getString("ToName"), factors, t.getString("Type"),
                    tags, t.getString("Note"), known, t.getBoolean("Gone")));
        }
        return out;
    }
}
