package com.example.mynpc.platform.god;

import com.example.mynpc.core.Relations;
import com.example.mynpc.core.Traits;
import com.example.mynpc.platform.entity.CustomNpc;
import com.example.mynpc.platform.network.GodPayloads;
import com.example.mynpc.platform.network.OpenEditGuiPayload;
import com.example.mynpc.platform.relation.NpcRegistryData;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.logging.LogUtils;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 1.6 上帝視角 G1（OP 工具）：Server 拉快照、Client 只顯示與發請求。
 * 總覽分頁 12 列、關係圖邊 ≤32、年表 ≤20、快照 JSON 硬上限，NPC 再多不爆封包。
 * 操作（傳送/編輯/法則）Server 驗 OP2＋開啟訂閱；編輯距離豁免只認訂閱。
 */
public final class GodService {
    private static final Logger LOGGER = LogUtils.getLogger();
    public static final int PAGE_SIZE = 12;
    private static final Set<UUID> OPEN = new HashSet<>();
    public static final String[] RULE_NAMES =
            {"gossip", "canDie", "schedule", "retaliate", "patience", "affinityPrice",
             "randomEvents", "social", "idleLines", "particles", "magic"};
    public static final String[] RULE_LABELS =
            {"八卦傳播", "NPC 可死亡", "作息睡覺", "被攻擊反擊", "耐心消耗", "好感影響價格",
             "隨機事件", "居民互相聊天", "自言自語", "粒子特效", "魔法與光環"};
    /** 法則的中文名；不認得就原樣回傳。 */
    public static String ruleLabel(String name) {
        int i = java.util.Arrays.asList(RULE_NAMES).indexOf(name);
        return i < 0 ? name : RULE_LABELS[i];
    }

    private GodService() {}

    public static void clearStaticState() { OPEN.clear(); }
    public static boolean isOpen(UUID playerId) { return OPEN.contains(playerId); }

    /** /mynpc god：驗 OP 後開訂閱並送第一份快照。 */
    public static void open(ServerPlayer player) {
        OPEN.add(player.getUUID());
        sendSnapshot(player, 0, 0, "", "", "", 1);
        LOGGER.info("[MyNPC] god view opened player={}", player.getGameProfile().getName());
    }

    public static void handleRequest(ServerPlayer player, GodPayloads.Request req) {
        if (!player.hasPermissions(2)) return;
        OPEN.add(player.getUUID());
        sendSnapshot(player, Math.max(0, Math.min(2, req.kind())),
                Math.max(0, Math.min(999, req.page())), req.selected(), req.center(), req.search(), req.seq());
    }

    public static void handleAction(ServerPlayer player, GodPayloads.Action act) {
        if (!player.hasPermissions(2)) return;
        String action = act.action() == null ? "" : act.action();
        if ("close".equals(action)) {
            OPEN.remove(player.getUUID());
            return;
        }
        if (!OPEN.contains(player.getUUID())) {
            player.sendSystemMessage(Component.literal("上帝視角未開啟，先打 /mynpc god"));
            return;
        }
        ServerLevel level = player.serverLevel();
        switch (action) {
            case "teleport" -> {
                CustomNpc npc = findLoaded(player, act.uuid());
                if (npc == null) {
                    player.sendSystemMessage(Component.literal("那隻 NPC 不在已載入區塊（或已離開），傳送不了"));
                    return;
                }
                player.teleportTo((ServerLevel) npc.level(), npc.getX(), npc.getY() + 0.5, npc.getZ(),
                        player.getYRot(), player.getXRot());
                LOGGER.info("[MyNPC] god teleport player={} npc={}",
                        player.getGameProfile().getName(), npc.getNpcName());
            }
            case "edit" -> {
                CustomNpc npc = findLoaded(player, act.uuid());
                if (npc == null) {
                    player.sendSystemMessage(Component.literal("那隻 NPC 不在已載入區塊，編輯不了"));
                    return;
                }
                PacketDistributor.sendToPlayer(player, new OpenEditGuiPayload(
                        npc.getUUID().toString(), npc.getNpcName(),
                        npc.getData().personaPrompt, npc.getSkinId(),
                        com.example.mynpc.platform.spawn.AdvancedOptions.toJson(npc),
                        com.example.mynpc.platform.chat.ChatService.canUseAiEnrich(),
                        com.example.mynpc.platform.config.PresetStore.professionListJson(), com.example.mynpc.platform.config.PresetStore.worldListJson(),
                        com.example.mynpc.platform.relation.RelationService
                                .choicesJson((ServerLevel) npc.level(), npc.position(), npc)));
            }
            case "rule" -> {
                NpcRegistryData registry = NpcRegistryData.get(level);
                String name = act.value() == null ? "" : act.value();
                boolean next = !registry.rule(name);
                if (registry.setRule(name, next)) {
                    LOGGER.info("[MyNPC] world rule {}={} by={}", name, next,
                            player.getGameProfile().getName());
                    player.sendSystemMessage(Component.literal(
                            "世界法則「" + ruleLabel(name) + "」＝" + (next ? "開" : "關")));
                    // Server 權威回寫：確認快照才翻轉 Client 按鈕
                    sendSnapshot(player, 0, 0, "", "", "", act.seq());
                }
            }
            case "orgOrder" -> {
                // 權力閉環上帝下令：value=orgId|squadId|ORDER（squadId 空=全組織），
                // 走既有 OrgService order 封包邏輯（顯式 id 路徑），結果白話回報＋刷新組織樹
                String[] p = (act.value() == null ? "" : act.value()).split("\\|", -1);
                if (p.length != 3) {
                    player.sendSystemMessage(Component.literal("下令失敗：格式不對，先重新整理組織樹再點。"));
                    return;
                }
                com.google.gson.JsonObject req = new com.google.gson.JsonObject();
                req.addProperty("op", "order");
                req.addProperty("orgId", p[0]);
                req.addProperty("squadId", p[1]);
                req.addProperty("order", p[2]);
                String result = com.example.mynpc.platform.org.OrgService.handle(player, req.toString());
                player.sendSystemMessage(Component.literal(result));
                LOGGER.info("[MyNPC] god orgOrder player={} org={} squad={} order={} result={}",
                        player.getGameProfile().getName(), p[0], p[1], p[2], result);
                sendSnapshot(player, 0, 0, "", "", "", act.seq());
            }
            default -> { }
        }
    }

    private static CustomNpc findLoaded(ServerPlayer player, String uuidStr) {
        try {
            UUID uuid = UUID.fromString(uuidStr == null ? "" : uuidStr);
            for (ServerLevel level : player.server.getAllLevels()) {
                if (level.getEntity(uuid) instanceof CustomNpc npc) return npc;
            }
        } catch (IllegalArgumentException ignored) {
        }
        return null;
    }

    public static void sendSnapshot(ServerPlayer player, int kind, int page, String selected,
                                    String center, String search, int seq) {
        String json = buildSnapshot(player, kind, page, selected, center, search, seq);
        PacketDistributor.sendToPlayer(player, new GodPayloads.Snapshot(json));
    }

    /** 快照組裝（主控台 god 指令也用來驗證大小）。 */
    public static String buildSnapshot(ServerPlayer player, int kind, int page, String selected,
                                       String center, String search, int seq) {
        ServerLevel level = player == null ? null : player.serverLevel();
        return buildSnapshot(level, player, kind, page, selected, center, search, seq);
    }

    /** kind: 0 總覽+法則（輕量）/1 詳情+關係圖/2 年表/3 全部（主控台驗證用）。 */
    public static String buildSnapshot(ServerLevel level, ServerPlayer player, int kind, int page,
                                       String selected, String center, String search, int seq) {
        NpcRegistryData registry = NpcRegistryData.get(level);
        // 同步已載入 NPC 的最新摘要（位置/情緒/耐心）
        for (ServerLevel l : level.getServer().getAllLevels()) {
            for (net.minecraft.world.entity.Entity e : l.getAllEntities()) {
                if (e instanceof CustomNpc npc) {
                    com.example.mynpc.platform.relation.RelationService.syncRegistry(l, npc);
                }
            }
        }
        List<NpcRegistryData.Entry> all = new ArrayList<>(registry.entries().values());
        String q = search == null ? "" : search.strip().toLowerCase(java.util.Locale.ROOT);
        if (!q.isEmpty()) all.removeIf(e -> !e.name.toLowerCase(java.util.Locale.ROOT).contains(q)
                && !String.valueOf(e.profession).toLowerCase(java.util.Locale.ROOT).contains(q));
        all.sort(Comparator.comparing((NpcRegistryData.Entry e) -> !e.alive)
                .thenComparing(e -> e.name));
        int total = all.size();
        int pages = Math.max(1, (total + PAGE_SIZE - 1) / PAGE_SIZE);
        page = Math.max(0, Math.min(pages - 1, page));

        JsonObject root = new JsonObject();
        root.addProperty("kind", kind);
        root.addProperty("seq", seq);
        root.addProperty("page", page);
        root.addProperty("pages", pages);
        root.addProperty("total", total);
        root.addProperty("day", level.getDayTime() / 24000L);

        if (kind == 0 || kind == 3) {
            JsonArray rows = new JsonArray();
            for (int i = page * PAGE_SIZE; i < Math.min(total, (page + 1) * PAGE_SIZE); i++) {
                rows.add(entryJson(all.get(i), player));
            }
            root.add("rows", rows);
        }

        // 詳情：selected 空就用第一隻活的
        NpcRegistryData.Entry sel = registry.entry(selected == null ? "" : selected);
        if (sel == null) sel = all.stream().filter(e -> e.alive).findFirst().orElse(
                all.isEmpty() ? null : all.get(0));
        if ((kind == 1 || kind == 3) && sel != null) root.add("detail", detailJson(sel, player, level));

        // 關係圖中心：center 空就用詳情那隻
        NpcRegistryData.Entry ctr = registry.entry(center == null ? "" : center);
        if (ctr == null) ctr = sel;
        if ((kind == 1 || kind == 3) && ctr != null) root.add("graph", graphJson(ctr, registry));

        JsonArray hist = new JsonArray();
        if (kind == 2 || kind == 3) {
        List<NpcRegistryData.HistoryEntry> h = registry.history();
        for (int i = Math.max(0, h.size() - 20); i < h.size(); i++) {
            JsonObject o = new JsonObject();
            o.addProperty("day", h.get(i).day());
            o.addProperty("type", h.get(i).type());
            o.addProperty("text", h.get(i).text());
            hist.add(o);
        }
        root.add("history", hist);
        }

        JsonArray rules = new JsonArray();
        for (int i = 0; i < RULE_NAMES.length; i++) {
            JsonObject o = new JsonObject();
            o.addProperty("name", RULE_NAMES[i]);
            o.addProperty("label", RULE_LABELS[i]);
            o.addProperty("on", registry.rule(RULE_NAMES[i]));
            rules.add(o);
        }
        if (kind == 0 || kind == 3) root.add("rules", rules);
        // 權力閉環：組織樹（勢力/階級/成員狀態）跟輕量快照一起送，組織樹分頁直接畫
        if (kind == 0 || kind == 3)
            root.add("orgTree", com.example.mynpc.platform.org.OrgService.treeJson(level));
        String json = root.toString();
        LOGGER.info("[MyNPC] god snapshot kind={} total={} page={}/{} bytes={} seq={}",
                kind, total, page + 1, pages, json.length(), seq);
        return json;
    }

    private static JsonObject entryJson(NpcRegistryData.Entry e, ServerPlayer player) {
        JsonObject o = new JsonObject();
        o.addProperty("uuid", e.uuid);
        o.addProperty("name", e.name);
        o.addProperty("profession", e.profession);
        o.addProperty("templateId", e.templateId);
        o.addProperty("emotion", e.emotion);
        o.addProperty("emotionIntensity", e.emotionIntensity);
        o.addProperty("patience", e.patience);
        o.addProperty("patienceMax", e.patienceMax);
        o.addProperty("affinity", player == null ? 0
                : e.affinity.getOrDefault(player.getUUID().toString(), 0));
        o.addProperty("behavior", e.behavior);
        o.addProperty("alive", e.alive);
        o.addProperty("dimension", shortDim(e.dimension));
        o.addProperty("x", (int) e.x);
        o.addProperty("y", (int) e.y);
        o.addProperty("z", (int) e.z);
        o.addProperty("skinId", e.skinId);
        return o;
    }

    private static JsonObject detailJson(NpcRegistryData.Entry e, ServerPlayer player,
                                         ServerLevel level) {
        JsonObject o = entryJson(e, player);
        o.addProperty("traits", Traits.names(e.traits));
        o.addProperty("edgeCount", e.edges.size());
        CustomNpc live = null;
        try {
            UUID uuid = UUID.fromString(e.uuid);
            for (ServerLevel l : level.getServer().getAllLevels()) {
                if (l.getEntity(uuid) instanceof CustomNpc npc) { live = npc; break; }
            }
        } catch (IllegalArgumentException ignored) {
        }
        o.addProperty("loaded", live != null);
        if (live != null) {
            o.addProperty("health", Math.round(live.getHealth()));
            o.addProperty("maxHealth", Math.round(live.getMaxHealth()));
            o.addProperty("phase", live.currentPhase().name());
            o.addProperty("persona", truncate(live.getData().personaPrompt, 300));
            o.addProperty("memory", truncate(live.getMemorySummary(), 200));
            o.addProperty("pinned", truncate(String.join("；", live.getPinnedMemories()), 200));
            o.addProperty("hired", live.isHired());
        }
        return o;
    }

    /** 放射狀關係圖資料：中心＋邊（≤32），每邊帶意見因子明細。 */
    private static JsonObject graphJson(NpcRegistryData.Entry center, NpcRegistryData registry) {
        JsonObject o = new JsonObject();
        o.addProperty("centerUuid", center.uuid);
        o.addProperty("centerName", center.name);
        JsonArray edges = new JsonArray();
        List<Relations.Edge> sorted = new ArrayList<>(center.edges);
        sorted.sort((a, b) -> Integer.compare(Math.abs(b.affinity()), Math.abs(a.affinity())));
        for (Relations.Edge edge : sorted) {
            if (edges.size() >= 32) break;
            NpcRegistryData.Entry target = edge.toUuid().isBlank()
                    ? null : registry.entry(edge.toUuid());
            List<String> targetTraits = target == null ? List.of() : target.traits;
            List<Relations.Factor> live = new ArrayList<>(Traits.opinionFactors(center.traits, targetTraits));
            live.addAll(com.example.mynpc.core.Factions.opinionFactors(center.factionId,
                    target == null ? "none" : target.factionId));
            int total = edge.affinity();
            for (Relations.Factor f : live) total += f.value();
            JsonObject eo = new JsonObject();
            eo.addProperty("toUuid", edge.toUuid());
            eo.addProperty("toName", edge.toName());
            eo.addProperty("type", edge.type());
            eo.addProperty("tags", String.join("、", edge.tags()));
            eo.addProperty("note", edge.note());
            eo.addProperty("affinity", Math.max(-100, Math.min(100, total)));
            eo.addProperty("gone", edge.gone() || (target != null && !target.alive));
            eo.addProperty("pending", edge.pending());
            JsonArray factors = new JsonArray();
            for (Relations.Factor f : edge.factors()) factors.add(factorJson(f, false));
            for (Relations.Factor f : live) factors.add(factorJson(f, true));
            eo.add("factors", factors);
            // 反向邊（對方看中心）雙向分列；沒有就標明無紀錄
            int revTotal = 0; JsonArray revFactors = new JsonArray(); boolean hasRev = false;
            if (target != null) {
                for (Relations.Edge re : target.edges) {
                    if (center.uuid.equals(re.toUuid())) {
                        hasRev = true; revTotal = re.affinity();
                        for (Relations.Factor f : re.factors()) revFactors.add(factorJson(f, false));
                        for (Relations.Factor f : Traits.opinionFactors(target.traits, center.traits)) {
                            revTotal += f.value(); revFactors.add(factorJson(f, true));
                        }
                        for (Relations.Factor f : com.example.mynpc.core.Factions.opinionFactors(
                                target.factionId, center.factionId)) {
                            revTotal += f.value(); revFactors.add(factorJson(f, true));
                        }
                        break;
                    }
                }
            }
            eo.addProperty("hasReverse", hasRev);
            eo.addProperty("reverseAffinity", Math.max(-100, Math.min(100, revTotal)));
            eo.add("reverseFactors", revFactors);
            edges.add(eo);
        }
        o.add("edges", edges);
        return o;
    }

    private static JsonObject factorJson(Relations.Factor f, boolean live) {
        JsonObject o = new JsonObject();
        o.addProperty("name", f.name());
        o.addProperty("value", f.value());
        o.addProperty("live", live);
        return o;
    }

    private static String shortDim(String dim) {
        if (dim == null || dim.isBlank()) return "?";
        return dim.substring(dim.lastIndexOf(':') + 1);
    }

    private static String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max);
    }
}
