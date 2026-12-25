package com.example.mynpc.platform.relation;

import com.example.mynpc.core.RelationKinds;
import com.example.mynpc.core.Relations;
import com.example.mynpc.core.SocialBonds;
import com.example.mynpc.core.SocialLines;
import com.example.mynpc.core.Traits;
import com.example.mynpc.platform.chat.ChatService;
import com.example.mynpc.platform.config.PresetStore;
import com.example.mynpc.platform.entity.CustomNpc;
import com.mojang.logging.LogUtils;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 1.5 關係網服務：生成綁定、總名冊同步、八卦傳播、社交互動、Prompt 加工。
 * 總原則：關係變化只走程式規則，AI 只把關係講得像人話；
 * 八卦只傳結構化事實（不傳 LLM 文字）、每天換日結算傳播一層、TTL 6 天。
 */
public final class RelationService {
    private static final Logger LOGGER = LogUtils.getLogger();
    /** 打招呼/迴避冷卻：同一對 NPC 5 分鐘最多一次（組長第四次審查）。 */
    private static final long SOCIAL_COOLDOWN_TICKS = 6000L;
    private static final Map<String, Long> SOCIAL_LAST = new HashMap<>();
    /** 還不認識的兩人待在附近的秒數；滿了就互相認識（重開伺服器重算，不影響已認識的人）。 */
    private static final Map<String, Integer> NEARBY_SECONDS = new HashMap<>();
    private static final int MEET_AFTER_SECONDS = 300;
    /** 一來一往的回話：晚一秒才說，不跟對方疊在一起。 */
    private record Reply(String line, long due) {}
    private static final Map<UUID, Reply> REPLIES = new HashMap<>();
    private static final double WITNESS_RANGE = 48.0D;
    private static final double RUMOR_RANGE = 400.0D;

    private RelationService() {
    }

    /** 1.6 世界法則查詢（上帝視角開關）。 */
    public static boolean rule(ServerLevel level, String name) {
        return NpcRegistryData.get(level).rule(name);
    }

    public static void clearStaticState() {
        SOCIAL_LAST.clear();
        NEARBY_SECONDS.clear();
        REPLIES.clear();
    }

    private static long gameTimeOfDay(ServerLevel level) {
        return level.getDayTime();
    }

    private static long gameDay(ServerLevel level) {
        return gameTimeOfDay(level) / 24000L;
    }

    private static List<CustomNpc> loadedNpcs(ServerLevel level) {
        List<CustomNpc> out = new ArrayList<>();
        for (Entity e : level.getAllEntities()) {
            if (e instanceof CustomNpc npc) out.add(npc);
        }
        return out;
    }

    /**
     * 生成/載入時：套模板邊（只有新生成且邊為空）、綁 pending（雙向）、
     * 套用名冊待結算（卸載期間的八卦好感/事實）、同步名冊。
     * 同模板第二隻：關係邊綁最早生成的那隻（名冊已有同 templateId 就不搶綁）。
     */
    public static void onSpawn(ServerLevel level, CustomNpc npc, boolean freshSpawn) {
        if (freshSpawn && npc.getRelations().isEmpty() && !npc.getTemplateId().isBlank()) {
            npc.applyRelationPresets(PresetStore.relationsFor(npc.getTemplateId()),
                    tid -> {
                        var t = PresetStore.template(tid);
                        return t == null ? tid : t.name;
                    });
        }
        NpcRegistryData registry = NpcRegistryData.get(level);
        boolean firstOfTemplate = npc.getTemplateId().isBlank()
                || registry.entries().values().stream().noneMatch(e ->
                        e.templateId.equals(npc.getTemplateId())
                                && !e.uuid.equals(npc.getUUID().toString()) && !e.gone);
        int bound = 0;
        for (CustomNpc other : loadedNpcs(level)) {
            if (other == npc) continue;
            // 自己 pending 的邊綁到已存在的對方
            if (!other.getTemplateId().isBlank()) {
                bound += npc.bindPendingRelations(other.getTemplateId(), other.getUUID(), other.getNpcName());
            }
            // 對方 pending 的邊綁到自己（同模板只綁最早那隻）
            if (firstOfTemplate && !npc.getTemplateId().isBlank()) {
                bound += other.bindPendingRelations(npc.getTemplateId(), npc.getUUID(), npc.getNpcName());
            }
        }
        if (bound > 0) {
            LOGGER.info("[MyNPC] relations bound npc={} template={} bound={}",
                    npc.getNpcName(), npc.getTemplateId(), bound);
        }
        applyPending(level, npc);
        adoptAutoEdges(level, npc);
        syncRegistry(level, npc);
    }

    /** 沒載入時別人跟他建立／取消的關係只寫在名冊，載入時併回活體（要在 syncRegistry 蓋掉名冊之前）。 */
    private static void adoptAutoEdges(ServerLevel level, CustomNpc npc) {
        NpcRegistryData.Entry entry = NpcRegistryData.get(level).entry(npc.getUUID().toString());
        if (entry == null) return;
        List<Relations.Edge> live = npc.getRelations();
        List<Relations.Edge> merged = RelationKinds.mergeAuto(live, entry.edges);
        if (merged.equals(live)) return;
        for (Relations.Edge e : live) {
            if (RelationKinds.isAuto(e) && !merged.contains(e)) npc.removeRelation(UUID.fromString(e.toUuid()));
        }
        for (Relations.Edge e : merged) if (!live.contains(e)) npc.upsertRelation(e);
        LOGGER.info("[MyNPC] relations adopted from registry npc={} before={} after={}",
                npc.getNpcName(), live.size(), npc.getRelations().size());
    }

    /**
     * 創建／編輯畫面的關係選擇（對方 UUID → {@link RelationKinds} 種類；只含玩家改過的人）。
     * 對方要在名冊且活著才套；對方沒載入也能設，先寫名冊。結果逐筆寫進 notices 告訴玩家。
     */
    public static void applyChoices(ServerLevel level, CustomNpc npc, Map<String, String> choices,
                                    List<String> notices) {
        NpcRegistryData registry = NpcRegistryData.get(level);
        String me = npc.getUUID().toString();
        List<String> saved = new ArrayList<>();
        for (var choice : choices.entrySet()) {
            RelationKinds.Kind kind = RelationKinds.byId(choice.getValue()).orElse(null);
            NpcRegistryData.Entry target = registry.entry(choice.getKey());
            if (kind == null || choice.getKey().equals(me)) continue;
            if (target == null || target.gone || !target.alive) {
                notices.add("有一位關係對象已經不在了，那條沒設");
                continue;
            }
            UUID targetUuid = UUID.fromString(target.uuid);
            Relations.Edge old = npc.relationTo(targetUuid);
            if (old == null && !kind.isNone() && npc.getRelations().size() >= Relations.MAX_EDGES) {
                notices.add("跟「" + target.name + "」的關係沒設：" + npc.getNpcName() + " 最多認識 "
                        + Relations.MAX_EDGES + " 個人");
                continue;
            }
            RelationKinds.chosen(kind, target.uuid, target.name, old)
                    .ifPresentOrElse(npc::upsertRelation, () -> npc.removeRelation(targetUuid));
            saved.add(target.name + "（" + kind.label() + "）");
            mirror(level, npc, kind, target, targetUuid, notices);
        }
        if (!saved.isEmpty()) notices.add("關係已存：" + String.join("、", saved));
        syncRegistry(level, npc);
        LOGGER.info("[MyNPC] relation choices applied npc={} saved={} edges={}",
                npc.getNpcName(), saved.size(), npc.getRelations().size());
    }

    /** 對方還沒有看法就補一條，別人聽到這隻 NPC 的事時態度才會變；已有的看法不動。 */
    private static void mirror(ServerLevel level, CustomNpc npc, RelationKinds.Kind kind,
                               NpcRegistryData.Entry target, UUID targetUuid, List<String> notices) {
        CustomNpc loaded = null;
        for (ServerLevel l : level.getServer().getAllLevels()) {
            if (l.getEntity(targetUuid) instanceof CustomNpc c) loaded = c;
        }
        String me = npc.getUUID().toString();
        List<Relations.Edge> theirs = new ArrayList<>(loaded == null ? target.edges : loaded.getRelations());
        Relations.Edge old = theirs.stream().filter(e -> e.toUuid().equals(me)).findFirst().orElse(null);
        Relations.Edge next = RelationKinds.mirrored(kind, me, npc.getNpcName(), old).orElse(null);
        if (old == null && next != null && theirs.size() >= Relations.MAX_EDGES) {
            notices.add("「" + target.name + "」認識的人已滿，只有 " + npc.getNpcName() + " 單方面認識他");
            return;
        }
        if (java.util.Objects.equals(old, next)) return;
        if (loaded != null) {
            if (next == null) loaded.removeRelation(npc.getUUID());
            else loaded.upsertRelation(next);
            if (loaded.level() instanceof ServerLevel sl) syncRegistry(sl, loaded);
            return;
        }
        theirs.remove(old);
        if (next != null) theirs.add(next);
        target.edges = theirs;
        NpcRegistryData.get(level).setDirty();
    }

    /**
     * 創建／編輯畫面的關係名單 JSON：[{u,n,p,m,r,l}]＝UUID、名字、職業、距離格數（不同世界 -1）、
     * 目前種類、原文類型。已有關係的排前面，其餘由近到遠，最多 {@link RelationKinds#MAX_LISTED} 位。
     */
    public static String choicesJson(ServerLevel level, net.minecraft.world.phys.Vec3 origin, CustomNpc self) {
        String me = self == null ? "" : self.getUUID().toString();
        String dim = level.dimension().location().toString();
        Map<String, Relations.Edge> mine = new HashMap<>();
        if (self != null) self.getRelations().forEach(e -> mine.put(e.toUuid(), e));
        com.google.gson.JsonArray arr = new com.google.gson.JsonArray();
        NpcRegistryData.get(level).entries().values().stream()
                .filter(e -> e.alive && !e.gone && !e.uuid.equals(me))
                .sorted(Comparator.comparing((NpcRegistryData.Entry e) -> !mine.containsKey(e.uuid))
                        .thenComparing(e -> !dim.equals(e.dimension))
                        .thenComparingDouble(e -> origin.distanceToSqr(e.x, e.y, e.z)))
                .limit(RelationKinds.MAX_LISTED)
                .forEach(e -> {
                    Relations.Edge edge = mine.get(e.uuid);
                    com.google.gson.JsonObject o = new com.google.gson.JsonObject();
                    o.addProperty("u", e.uuid);
                    o.addProperty("n", e.name);
                    o.addProperty("p", e.profession);
                    o.addProperty("m", dim.equals(e.dimension)
                            ? (int) Math.sqrt(origin.distanceToSqr(e.x, e.y, e.z)) : -1);
                    o.addProperty("r", RelationKinds.idOf(edge));
                    o.addProperty("l", edge == null ? "" : edge.type());
                    arr.add(o);
                });
        return arr.toString();
    }

    /** 卸載期間結算的好感/事實，載入時一次套用（組長：作息/八卦不靠實體 tick）。 */
    private static void applyPending(ServerLevel level, CustomNpc npc) {
        NpcRegistryData.Entry entry = NpcRegistryData.get(level).entry(npc.getUUID().toString());
        if (entry == null) return;
        if (!entry.pendingAffinity.isEmpty()) {
            entry.pendingAffinity.forEach((playerUuid, delta) -> {
                try {
                    npc.addAffinity(UUID.fromString(playerUuid), delta, "gossip-pending");
                } catch (IllegalArgumentException ignored) {
                }
            });
            LOGGER.info("[MyNPC] gossip pending affinity applied npc={} entries={}",
                    npc.getNpcName(), entry.pendingAffinity.size());
            entry.pendingAffinity.clear();
        }
        if (!entry.pendingFacts.isEmpty()) {
            for (String factId : entry.pendingFacts) {
                NpcRegistryData.Fact f = NpcRegistryData.get(level).factById(factId);
                npc.learnFact(factId, f == null ? "" : f.subjectUuid);
            }
            entry.pendingFacts.clear();
        }
        NpcRegistryData.get(level).setDirty();
    }

    /** 總名冊輕量摘要同步（不存對話紀錄）。 */
    public static void syncRegistry(ServerLevel level, CustomNpc npc) {
        // H1：死亡動畫/已移除期間 sync 不得把 alive 洗回 true（幽靈名冊）
        if (!npc.isAlive() || npc.isRemoved() || npc.isDeadOrDying()) {
            onNpcGone(level, npc);
            return;
        }
        NpcRegistryData registry = NpcRegistryData.get(level);
        NpcRegistryData.Entry e = registry.upsert(npc.getUUID().toString());
        e.name = npc.getNpcName();
        e.templateId = npc.getTemplateId();
        e.dimension = level.dimension().location().toString();
        e.x = npc.getX();
        e.y = npc.getY();
        e.z = npc.getZ();
        e.emotion = npc.getEmotion().name();
        e.emotionIntensity = npc.getEmotionIntensity();
        e.patience = npc.getPatience();
        e.patienceMax = npc.getPatienceMax();
        e.gone = false;
        e.alive = true;
        e.lastSeenGameTime = level.getGameTime();
        e.affinity.clear();
        // 好感摘要：只存非零（輕量），完整值以活體 NBT 為準
        for (ServerPlayer p : level.players()) {
            int v = npc.getAffinity(p.getUUID());
            if (v != 0) e.affinity.put(p.getUUID().toString(), v);
        }
        e.profession = npc.getData().profession;
        e.factionId = npc.getFactionId();
        e.behavior = npc.getBehavior().name();
        e.skinId = npc.getSkinId();
        e.skinModel = npc.getSkinModel();
        e.edges = npc.getRelations();
        e.traits = npc.getTraits();
        registry.setDirty();
    }

    /** NPC 移除/死亡：名冊標 gone、已載入 NPC 指向他的邊標 gone（保留不刪）。 */
    public static void onNpcGone(ServerLevel level, CustomNpc npc) {
        NpcRegistryData.get(level).markGone(npc.getUUID().toString());
        for (CustomNpc other : loadedNpcs(level)) {
            if (other != npc) other.markRelationGone(npc.getUUID());
        }
        LOGGER.info("[MyNPC] registry gone npc={} template={}", npc.getNpcName(), npc.getTemplateId());
    }

    /**
     * ANCHOR 八卦的唯一入口；玩家做的事、死亡、路人事件都從這裡進事實表。
     * 程式事件寫事實（任務完成/攻擊/僱傭結清/死亡）。
     * 同玩家同類型同天只一條；當事人立刻知道，其他人等每日結算慢慢傳。
     */
    public static void recordEvent(ServerLevel level, String type, int polarity, UUID playerUuid,
                                   CustomNpc subject, int heat, String description) {
        String playerName = "玩家";
        if (playerUuid != null && level.getEntity(playerUuid) instanceof ServerPlayer sp) {
            playerName = sp.getGameProfile().getName();
        }
        // 多人時 NPC 要分得清是誰做的
        if (description.startsWith("玩家")) description = playerName + description.substring(2);
        NpcRegistryData.Fact fact = NpcRegistryData.get(level).addFact(type, polarity, playerUuid,
                playerName, subject.getUUID().toString(), subject.getNpcName(),
                subject.getTemplateId(), gameDay(level), heat, description);
        if (fact == null) {
            LOGGER.info("[MyNPC] gossip fact deduped type={} subject={} day={}",
                    type, subject.getNpcName(), gameDay(level));
            return;
        }
        subject.learnFact(fact.id, subject.getUUID().toString());
        LOGGER.info("[MyNPC] gossip fact created id={} type={} subject={} heat={} day={} desc={}",
                fact.id, type, subject.getNpcName(), heat, fact.day, description);
        if ("death".equals(type)) mourn(level, subject);
        if (subject.isEphemeral()) seedWitnesses(level, fact, subject);
    }

    /** 朋友與家人過世：認識他的人當下就難過（之後的態度變化仍走每日八卦）。 */
    private static void mourn(ServerLevel level, CustomNpc dead) {
        for (CustomNpc npc : loadedNpcs(level)) {
            Relations.Edge edge = npc == dead ? null : npc.relationTo(dead.getUUID());
            if (edge != null && effectiveAffinity(npc.getTraits(), edge, dead.getTraits()) >= 20) {
                npc.emotionEvent("friend-death");
            }
        }
    }

    /**
     * 路人事件的當事人很快就離開，沒有人認識他；所以由親眼看到的居民開始傳。
     * 附近沒人就當作路人經過時跟最近的一位居民說了；四百格內都沒有居民就沒人知道。
     */
    private static void seedWitnesses(ServerLevel level, NpcRegistryData.Fact fact, CustomNpc actor) {
        NpcRegistryData registry = NpcRegistryData.get(level);
        UUID player = parseUuid(fact.playerUuid);
        int seen = 0;
        for (CustomNpc npc : loadedNpcs(level)) {
            if (npc.isEphemeral() || npc.isUnit() || !npc.isAlive() || npc.isSleeping()
                    || npc.distanceToSqr(actor) > WITNESS_RANGE * WITNESS_RANGE) continue;
            npc.learnFact(fact.id, fact.subjectUuid);
            fact.knownBy.add(npc.getUUID().toString());
            npc.emotionEvent(fact.polarity > 0 ? "gossip-good" : "gossip-bad");
            if (player != null) npc.addAffinity(player, fact.polarity > 0 ? 2 : -2, "witness:" + fact.type);
            seen++;
        }
        if (seen == 0) {
            String dim = level.dimension().location().toString();
            registry.entries().values().stream()
                    .filter(e -> e.alive && !e.gone && dim.equals(e.dimension)
                            && actor.distanceToSqr(e.x, e.y, e.z) <= RUMOR_RANGE * RUMOR_RANGE)
                    .min(Comparator.comparingDouble(e -> actor.distanceToSqr(e.x, e.y, e.z)))
                    .ifPresent(e -> {
                        fact.knownBy.add(e.uuid);
                        if (level.getEntity(UUID.fromString(e.uuid)) instanceof CustomNpc npc)
                            npc.learnFact(fact.id, fact.subjectUuid);
                        else if (!e.pendingFacts.contains(fact.id)) e.pendingFacts.add(fact.id);
                    });
        }
        registry.setDirty();
        LOGGER.info("[MyNPC] encounter fact seeded id={} witnesses={} knownBy={}", fact.id, seen, fact.knownBy.size());
    }

    /**
     * me 對 other 的看法因為一件事改變。每天有次數、每種原因有累計上限（{@link SocialBonds}）；
     * 臨時路人與量產士兵不進關係網。
     */
    public static void bond(ServerLevel level, CustomNpc me, CustomNpc other, SocialBonds.Event ev) {
        if (me == other || me.isEphemeral() || other.isEphemeral() || me.isUnit() || other.isUnit()
                || !rule(level, "social")) return;
        Relations.Edge old = me.relationTo(other.getUUID());
        if (old == null && (ev.newType.isEmpty() || me.getRelations().size() >= Relations.MAX_EDGES)) return;
        Relations.Edge next = old == null
                ? SocialBonds.first(other.getUUID().toString(), other.getNpcName(), ev) : SocialBonds.apply(old, ev);
        if (next == old || !me.takeDaily(other.getUUID(), "bond-" + ev.name(), ev.perDay)) return;
        me.upsertRelation(next);
        syncRegistry(level, me);
        int before = old == null ? 0 : old.affinity();
        String turn = SocialBonds.turningPoint(me.getNpcName(), other.getNpcName(), before, next.affinity());
        if (!turn.isEmpty()) NpcRegistryData.get(level).addHistory(gameDay(level), "bond", turn);
        LOGGER.info("[MyNPC] bond npc={} to={} event={} affinity={}->{}",
                me.getNpcName(), other.getNpcName(), ev, before, next.affinity());
    }

    /**
     * LevelTick 每日結算（組長第六次審查）：用 lastProcessedDay 追蹤，
     * 睡覺/指令跳過多天也逐日補結算（上限 7 天，超過的八卦已過 TTL），不漏不重。
     */
    public static void onLevelTick(ServerLevel level) {
        if (level != level.getServer().overworld()) return;
        long today = gameDay(level);
        NpcRegistryData registry = NpcRegistryData.get(level);
        if (registry.lastProcessedDay() < 0) {
            registry.setLastProcessedDay(today);
            return;
        }
        if (today <= registry.lastProcessedDay()) return;
        if (!registry.ruleGossip) { // 法則：八卦關閉不傳播（仍更新天數，重開不補傳舊聞）
            registry.setLastProcessedDay(today);
            LOGGER.info("[MyNPC] gossip skipped (world rule off) day={}", today);
            return;
        }
        long from = Math.max(registry.lastProcessedDay() + 1, today - 6);
        for (long day = from; day <= today; day++) {
            settleGossip(level, day);
        }
        registry.setLastProcessedDay(today);
    }

    /** 測試/指令手動結算（改天數驗證用；正常走換日自動）。 */
    public static String settleGossipNow(ServerLevel level) {
        long today = gameDay(level);
        NpcRegistryData.get(level).setLastProcessedDay(today);
        return settleGossip(level, today);
    }

    private static String settleGossip(ServerLevel level, long today) {
        NpcRegistryData registry = NpcRegistryData.get(level);
        int pruned = registry.pruneFacts(today);
        int spread = 0;
        List<CustomNpc> loaded = loadedNpcs(level);
        Map<String, CustomNpc> loadedByUuid = new HashMap<>();
        loaded.forEach(n -> loadedByUuid.put(n.getUUID().toString(), n));

        for (NpcRegistryData.Fact fact : new ArrayList<>(registry.facts())) {
            if (fact.expired(today)) continue;
            // 組長第六次審查雙緩衝：本輪來源固定用結算開始時的 knownBy 快照，
            // 新聽說的人下一輪才當來源，防一輪連鎖傳遍全村。
            java.util.Set<String> sources = new java.util.LinkedHashSet<>(fact.knownBy);
            java.util.Set<String> newlyKnown = new java.util.LinkedHashSet<>();
            // 候選：名冊裡還沒聽說的人（已載入看活體邊，卸載看名冊邊摘要）
            for (NpcRegistryData.Entry entry : registry.entries().values()) {
                if (!entry.alive || entry.gone || sources.contains(entry.uuid)) continue;
                Relations.Edge edgeToSubject = null;
                for (Relations.Edge e : entry.edges) {
                    if (e.toUuid().equals(fact.subjectUuid)
                            || (!fact.subjectTemplateId.isBlank()
                                    && e.toTemplateId().equals(fact.subjectTemplateId))) {
                        edgeToSubject = e;
                        break;
                    }
                }
                boolean sourceKnowsMe = false;
                for (String knower : sources) {
                    NpcRegistryData.Entry k = registry.entry(knower);
                    if (k == null) continue;
                    for (Relations.Edge e : k.edges) {
                        if (e.toUuid().equals(entry.uuid)) { sourceKnowsMe = true; break; }
                    }
                    if (sourceKnowsMe) break;
                }
                if (edgeToSubject == null && !sourceKnowsMe) continue;
                double p = Math.min(0.98, hearProbability(edgeToSubject, fact.heat)
                        * Traits.gossipSpreadMult(entry.traits)); // 特質：聰明×1.5、遲鈍×0.5
                if (level.random.nextDouble() >= p) continue;

                newlyKnown.add(entry.uuid);
                spread++;
                NpcRegistryData.Entry subjectEntry = registry.entry(fact.subjectUuid);
                int stanceDelta = stanceDelta(edgeToSubject, fact, entry.traits,
                        subjectEntry == null ? java.util.List.of() : subjectEntry.traits);
                CustomNpc npc = loadedByUuid.get(entry.uuid);
                UUID playerUuid = parseUuid(fact.playerUuid);
                if (npc != null) {
                    npc.learnFact(fact.id, fact.subjectUuid);
                    npc.emotionEvent(fact.polarity > 0 ? "gossip-good" : "gossip-bad");
                    if (stanceDelta != 0 && playerUuid != null) {
                        npc.addAffinity(playerUuid, stanceDelta, "gossip:" + fact.type);
                    }
                } else {
                    // 區塊卸載：先記名冊，載入時套用（不靠實體 tick）
                    if (!entry.pendingFacts.contains(fact.id)) entry.pendingFacts.add(fact.id);
                    if (stanceDelta != 0 && playerUuid != null) {
                        entry.pendingAffinity.merge(playerUuid.toString(), stanceDelta, Integer::sum);
                    }
                }
                LOGGER.info("[MyNPC] gossip spread fact={} to={} stanceDelta={} loaded={}",
                        fact.id, entry.name, stanceDelta, npc != null);
            }
            fact.knownBy.addAll(newlyKnown);
            fact.heat = Math.max(0, fact.heat - 1);
        }
        registry.setDirty();
        String msg = "八卦結算 day=" + today + " spread=" + spread + " pruned=" + pruned
                + " facts=" + registry.facts().size();
        LOGGER.info("[MyNPC] gossip settled {}", msg);
        return msg;
    }

    /** 聽說機率：情報站最高、家人/鄰居次之、怕的低、負好感減半、熱度加成。 */
    private static double hearProbability(Relations.Edge edge, int heat) {
        double p = 0.5 + heat * 0.1;
        if (edge != null) {
            if (edge.hasTag("情報站")) p = 0.98;
            else if (edge.hasTag("家人") || edge.hasTag("鄰居")) p = Math.max(p, 0.85);
            else if (edge.hasTag("怕")) p = 0.3;
            if (edge.affinity() < 0) p *= 0.5;
            if (edge.affinity() >= 20) p = Math.max(p, 0.85);
        }
        return Math.min(0.98, p);
    }

    /** 立場結算：幫朋友 +3、打朋友 -10、幫冤家 -1、打冤家 +2、無關 0。 */
    private static int stanceDelta(Relations.Edge edge, NpcRegistryData.Fact fact,
                                   java.util.List<String> listenerTraits,
                                   java.util.List<String> subjectTraits) {
        // 路人事件的當事人沒人認識：聽到的人只對你這個人有一點好壞印象
        if (edge == null) return fact.type.startsWith("encounter") ? Integer.signum(fact.polarity) : 0;
        int a = effectiveAffinity(listenerTraits, edge, subjectTraits);
        int delta = 0;
        if (a >= 20) delta = fact.polarity > 0 ? 3 : -10;
        else if (a <= -20) delta = fact.polarity > 0 ? -1 : 2;
        // 特質：記仇聽說攻擊結算×2、寬容減半
        if (delta < 0 && "attack".equals(fact.type)) {
            if (Traits.has(listenerTraits, "grudging")) delta *= 2;
            else if (Traits.has(listenerTraits, "forgiving")) delta = delta / 2;
        }
        return delta;
    }

    private static UUID parseUuid(String s) {
        try {
            return s == null || s.isBlank() ? null : UUID.fromString(s);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * 社交互動（零 API）：怕的迴避站定、衝突拉開距離、鄰居/家人/生意打招呼。
     * 每秒檢查一次（呼叫端錯開），同一對冷卻 5 分鐘，台詞模板化不呼叫 AI。
     */
    public static void socialTick(ServerLevel level, CustomNpc npc) {
        if (!rule(level, "social")) return; // alpha5.5 隔離開關
        if (npc.isHired() || npc.getBehavior() == CustomNpc.Behavior.FOLLOW) return;
        if (npc.isSleepPhase()) return;
        // 狀態機真管移動：互動/躺床中社交迴避不把人拖走
        if (!npc.canDoNow(com.example.mynpc.core.NpcStateMachine.Action.MOVE)) return;
        long now = level.getGameTime();
        Reply reply = REPLIES.get(npc.getUUID());
        if (reply != null && now >= reply.due()) {
            REPLIES.remove(npc.getUUID());
            if (now - reply.due() <= 100L) npc.sayRelationLine(level, reply.line());
            return;
        }
        for (CustomNpc other : loadedNpcs(level)) {
            if (other == npc || !other.isAlive() || other.isSleeping()) continue; // alpha6.6 半夜不吵睡著的人
            Relations.Edge edge = npc.relationTo(other.getUUID());
            double distSqr = npc.distanceToSqr(other);
            if (edge == null && distSqr <= 25.0D && getAcquainted(level, npc, other)) return;
            if (edge == null || edge.gone()) continue;
            // 組長第六次審查：UUID 排序共用冷卻鎖，A->B 與 B->A 同一把，不重複打招呼
            String pairKey = npc.getUUID().compareTo(other.getUUID()) < 0
                    ? npc.getUUID() + "|" + other.getUUID()
                    : other.getUUID() + "|" + npc.getUUID();
            long last = SOCIAL_LAST.getOrDefault(pairKey, -SOCIAL_COOLDOWN_TICKS);
            if (now - last < SOCIAL_COOLDOWN_TICKS) continue;

            if (edge.hasTag("怕") && distSqr <= 144.0D) {
                SOCIAL_LAST.put(pairKey, now);
                if (!npc.isOnDutyAtStand()) npc.getNavigation().stop(); // alpha5.3 站崗中不被社交停步
                npc.getLookControl().setLookAt(other);
                npc.sayRelationLine(level, SocialLines.fear(level.random.nextInt(1024), npc.getTraits(),
                        shortName(other.getNpcName())));
                LOGGER.info("[MyNPC] social fear npc={} of={} dist={}",
                        npc.getNpcName(), other.getNpcName(), Math.sqrt(distSqr));
                return;
            }
            int effAffinity = effectiveAffinity(npc.getTraits(), edge, other.getTraits());
            if (effAffinity <= Traits.socialAvoidThreshold(npc.getTraits()) && distSqr <= 64.0D
                    && !npc.isOnDutyAtStand()) { // alpha5.3 工作站位上不迴避離櫃台
                SOCIAL_LAST.put(pairKey, now);
                double dx = npc.getX() - other.getX();
                double dz = npc.getZ() - other.getZ();
                double len = Math.max(0.1, Math.sqrt(dx * dx + dz * dz));
                npc.brainMoveTo(npc.getX() + dx / len * 8, npc.getY(),
                        npc.getZ() + dz / len * 8, 1.0D);
                bond(level, npc, other, SocialBonds.Event.AVOID);
                LOGGER.info("[MyNPC] social avoid npc={} of={} affinity={}",
                        npc.getNpcName(), other.getNpcName(), effAffinity);
                return;
            }
            boolean friendly = edge.hasTag("鄰居") || edge.hasTag("家人")
                    || edge.hasTag("生意往來") || effAffinity >= 20;
            if (friendly && distSqr <= 36.0D) {
                SOCIAL_LAST.put(pairKey, now);
                npc.getLookControl().setLookAt(other);
                other.getLookControl().setLookAt(npc);
                // 沒玩家在旁邊也會打招呼、會變熟，只是不用說出來
                if (level.getNearestPlayer(npc, 16.0D) != null) converse(level, npc, other, edge, effAffinity);
                bond(level, npc, other, SocialBonds.Event.GREET);
                if (effectiveView(other, npc) > -20) bond(level, other, npc, SocialBonds.Event.GREET);
                npc.emotionEvent("greet");
                LOGGER.info("[MyNPC] social greet npc={} to={} type={}",
                        npc.getNpcName(), other.getNpcName(), edge.type());
                return;
            }
        }
    }

    /** 常待在附近的陌生人會自己認識，關係網因此會長大；一人一天最多新認識一位。 */
    private static boolean getAcquainted(ServerLevel level, CustomNpc npc, CustomNpc other) {
        if (npc.isEphemeral() || other.isEphemeral() || npc.isUnit() || other.isUnit()
                || npc.getUUID().compareTo(other.getUUID()) > 0) return false; // 一對只由一邊計時
        String key = npc.getUUID() + "|" + other.getUUID();
        if (NEARBY_SECONDS.merge(key, 1, Integer::sum) < MEET_AFTER_SECONDS) return false;
        if (npc.getRelations().size() >= Relations.MAX_EDGES || other.getRelations().size() >= Relations.MAX_EDGES
                || !npc.takeDaily(npc.getUUID(), "meet", 1)) return false;
        NEARBY_SECONDS.remove(key);
        npc.getLookControl().setLookAt(other);
        npc.sayRelationLine(level, SocialLines.meet(level.random.nextInt(1024), shortName(other.getNpcName())));
        bond(level, npc, other, SocialBonds.Event.MEET);
        bond(level, other, npc, SocialBonds.Event.MEET);
        NpcRegistryData.get(level).addHistory(gameDay(level), "bond",
                npc.getNpcName() + "和" + other.getNpcName() + "認識了");
        return true;
    }

    /** 一來一往：兩人都聽說過同一件事就聊那件事，否則寒暄。 */
    private static void converse(ServerLevel level, CustomNpc npc, CustomNpc other, Relations.Edge edge, int affinity) {
        int seed = level.random.nextInt(1024);
        String name = shortName(other.getNpcName());
        NpcRegistryData registry = NpcRegistryData.get(level);
        NpcRegistryData.Fact shared = null;
        for (String id : npc.getKnownFactIds()) {
            NpcRegistryData.Fact f = other.getKnownFactIds().contains(id) ? registry.factById(id) : null;
            if (f != null && !f.expired(gameDay(level)) && !f.subjectUuid.equals(npc.getUUID().toString())
                    && !f.subjectUuid.equals(other.getUUID().toString())) shared = f; // 不當著本人的面聊他
        }
        String line, answer;
        if (shared != null && seed % 3 != 0) {
            UUID subject = parseUuid(shared.subjectUuid);
            Relations.Edge toSubject = subject == null ? null : other.relationTo(subject);
            line = SocialLines.topic(seed, name, shared.description);
            answer = SocialLines.opinion(seed / 3, toSubject == null ? 0 : toSubject.affinity(), shared.polarity > 0);
        } else {
            line = SocialLines.greet(scene(level, npc, edge, affinity, seed), name);
            answer = SocialLines.reply(scene(level, other, edge, affinity, seed / 3), effectiveView(other, npc));
        }
        if (npc.sayRelationLine(level, line).isEmpty()) return;
        REPLIES.put(other.getUUID(), new Reply(answer, level.getGameTime() + 20L));
    }

    private static SocialLines.Scene scene(ServerLevel level, CustomNpc who, Relations.Edge edge, int affinity, int seed) {
        return new SocialLines.Scene(who.getTraits(), who.getEmotion(), edge.hasTag("家人"), edge.hasTag("生意往來"),
                affinity >= 35, Math.floorMod(gameTimeOfDay(level), 24000L), level.isRaining(), seed);
    }

    private static int effectiveView(CustomNpc me, CustomNpc other) {
        Relations.Edge edge = me.relationTo(other.getUUID());
        return edge == null ? 0 : effectiveAffinity(me.getTraits(), edge, other.getTraits());
    }

    private static String shortName(String name) {
        int idx = name.indexOf('・');
        return idx >= 0 && idx + 1 < name.length() ? name.substring(idx + 1) : name;
    }

    /**
     * Prompt 關係段落：最多 3 條邊＋2 條事實、總長 ≤300 字、數字不出現。
     * 挑邊：玩家提到的名字優先 → 事實涉及的對象 → affinity 絕對值最大。
     */
    public static String promptSection(ServerLevel level, CustomNpc npc, String playerInput) {
        List<Relations.Edge> edges = new ArrayList<>(npc.getRelations());
        if (edges.isEmpty() && npc.getKnownFactIds().isEmpty()) return "";
        NpcRegistryData registry = NpcRegistryData.get(level);
        List<NpcRegistryData.Fact> known = new ArrayList<>();
        for (String id : npc.getKnownFactIds()) {
            NpcRegistryData.Fact f = registry.factById(id);
            if (f != null && !f.subjectUuid.equals(npc.getUUID().toString())) known.add(f);
        }
        known.sort(Comparator.comparingLong((NpcRegistryData.Fact f) -> f.day).reversed());

        String input = playerInput == null ? "" : playerInput;
        edges.sort((a, b) -> {
            int sa = score(a, input, known);
            int sb = score(b, input, known);
            if (sa != sb) return Integer.compare(sb, sa);
            return Integer.compare(Math.abs(b.affinity()), Math.abs(a.affinity()));
        });

        StringBuilder sb = new StringBuilder();
        List<Relations.Edge> picked = edges.subList(0, Math.min(3, edges.size()));
        if (!picked.isEmpty()) {
            sb.append("你跟村裡人的關係：");
            for (Relations.Edge e : picked) {
                String name = e.toName().isBlank() ? e.toTemplateId() : e.toName();
                sb.append("\n- ").append(name).append("：");
                String attitude = Relations.attitudeWord(e.affinity());
                if (!attitude.isBlank()) sb.append("你對他").append(attitude).append("。");
                if (e.gone()) sb.append("他已經離開村子了，提起他用過去式。");
                if (!e.note().isBlank()) sb.append(e.note());
            }
        }
        List<NpcRegistryData.Fact> pickedFacts = known.subList(0, Math.min(2, known.size()));
        if (!pickedFacts.isEmpty()) {
            sb.append("\n你最近聽說的事：");
            for (NpcRegistryData.Fact f : pickedFacts) {
                sb.append("\n- ").append(f.description).append("。");
            }
        }
        if (sb.length() == 0) return "";
        if (!pickedFacts.isEmpty()) {
            sb.append("\n聽說的事要反應出來：對相關的人態度跟著變，聊天時自然提起或表態，不要若無其事。");
        }
        sb.append("\n以上是你現在對他們的態度，跟舊記憶衝突時以現在的態度為準。");
        String out = sb.toString();
        if (out.length() > 300) {
            out = out.substring(0, 297) + "…";
        }
        LOGGER.info("[MyNPC] relation prompt npc={} edges={} facts={} chars={}",
                npc.getNpcName(), picked.size(), pickedFacts.size(), out.length());
        return out;
    }

    private static int score(Relations.Edge e, String input, List<NpcRegistryData.Fact> known) {
        int s = 0;
        String name = e.toName();
        if (!name.isBlank() && (input.contains(name) || input.contains(shortName(name)))) s += 100;
        for (NpcRegistryData.Fact f : known) {
            if (f.subjectUuid.equals(e.toUuid())) { s += 50; break; }
        }
        return s;
    }

    /** 有效意見 = 邊因子加總 + 特質即時因子（同特質/相剋），夾限 -100~100。 */
    public static int effectiveAffinity(java.util.List<String> mine, Relations.Edge edge,
                                        java.util.List<String> theirs) {
        int sum = edge.affinity();
        for (Relations.Factor f : Traits.opinionFactors(mine, theirs)) sum += f.value();
        return Math.max(-100, Math.min(100, sum));
    }

    /** 歷史年表文字（上限 100 條，顯示最近 20）。 */
    public static String historyInfo(ServerLevel level) {
        NpcRegistryData registry = NpcRegistryData.get(level);
        java.util.List<NpcRegistryData.HistoryEntry> h = registry.history();
        StringBuilder sb = new StringBuilder("歷史年表 " + h.size() + " 條（上限 "
                + NpcRegistryData.MAX_HISTORY + "，顯示最近 20）：");
        for (int i = Math.max(0, h.size() - 20); i < h.size(); i++) {
            NpcRegistryData.HistoryEntry e = h.get(i);
            sb.append("\n- 第").append(e.day()).append("天 [").append(e.type()).append("] ").append(e.text());
        }
        return sb.toString();
    }

    public static String gossipInfo(ServerLevel level) {
        NpcRegistryData registry = NpcRegistryData.get(level);
        StringBuilder sb = new StringBuilder("事實表 " + registry.facts().size()
                + " 條（lastProcessedDay=" + registry.lastProcessedDay()
                + "，名冊 " + registry.entries().size() + " 隻）：");
        for (NpcRegistryData.Fact f : registry.facts()) {
            sb.append("\n- ").append(f.id).append(" [").append(f.type).append("] originDay=").append(f.originDay())
                    .append(" heat=").append(f.heat)
                    .append(" 知道的人=").append(f.knownBy.size())
                    .append(" ").append(f.description);
        }
        return sb.toString();
    }

    public static String registryInfo(ServerLevel level) {
        NpcRegistryData registry = NpcRegistryData.get(level);
        StringBuilder sb = new StringBuilder("總名冊 " + registry.entries().size() + " 隻（含卸載/已離開）：");
        for (NpcRegistryData.Entry e : registry.entries().values()) {
            sb.append("\n- ").append(e.name)
                    .append(" template=").append(e.templateId.isBlank() ? "-" : e.templateId)
                    .append(" 座標=").append((int) e.x).append(",").append((int) e.y).append(",").append((int) e.z)
                    .append(" 情緒=").append(e.emotion).append(e.emotionIntensity)
                    .append(" 耐心=").append(e.patience).append("/").append(e.patienceMax)
                    .append(" 關係邊=").append(e.edges.size())
                    .append(" 特質=").append(Traits.names(e.traits))
                    .append(e.alive ? "" : " [alive=false 已離開]");
        }
        return sb.toString();
    }

    /** 附近玩家提示（社交台詞已走 sayLine，這裡保留給之後泡泡用）。 */
    static Component socialComponent(CustomNpc npc, String line) {
        return Component.literal("<" + ChatService.sanitize(npc.getNpcName(), 32) + "> "
                + ChatService.sanitize(line, 200));
    }
}
