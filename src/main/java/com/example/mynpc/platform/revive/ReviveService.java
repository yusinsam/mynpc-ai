package com.example.mynpc.platform.revive;

import com.example.mynpc.platform.entity.CustomNpc;
import com.example.mynpc.platform.registry.ModEntities;
import com.example.mynpc.platform.relation.NpcRegistryData;
import com.example.mynpc.platform.relation.RelationService;
import com.mojang.logging.LogUtils;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 1.7 牧師復活（設計 docs/復活系統設計.md R-1/R-2）。
 * 生死由程式管，AI 只演：死亡全量 NBT 存總名冊 goneNbt，復活同 UUID 套回，
 * 記憶/好感/關係/裝備全保留。費用綠寶石程式算，牧師冷卻 1 遊戲日，
 * 虛弱 1 日、死亡釘選、玩家殺記仇 -40、救命之恩 +10。
 */
public final class ReviveService {
    private static final Logger LOGGER = LogUtils.getLogger();
    private ReviveService() {}

    /** 死亡當下（die 呼叫）：存全量 NBT＋死因分類進名冊。permanent 只標記不可復活。 */
    public static void onDeath(ServerLevel level, CustomNpc npc, DamageSource cause) {
        NpcRegistryData registry = NpcRegistryData.get(level);
        NpcRegistryData.Entry e = registry.upsert(npc.getUUID().toString());
        long day = level.getDayTime() / 24000L;
        Entity attacker = cause == null ? null : cause.getEntity();
        if (attacker instanceof Player pl) {
            e.deathCause = "player";
            e.killerUuid = pl.getUUID().toString();
            e.killerName = pl.getGameProfile().getName();
        } else if (attacker != null) {
            e.deathCause = "mob";
            e.killerUuid = "";
            e.killerName = attacker.getName().getString();
        } else {
            e.deathCause = "other";
            e.killerUuid = "";
            e.killerName = "";
        }
        e.deathDay = day;
        e.permanentDeath = npc.isPermanentDeath();
        e.reviveCount = npc.getReviveCount();
        e.factionId = npc.getFactionId();
        npc.setLastDeathDay(day);
        CompoundTag tag = new CompoundTag();
        npc.saveWithoutId(tag);
        tag.putUUID("UUID", npc.getUUID());
        e.goneNbt = e.permanentDeath ? null : tag;
        registry.setDirty();
        LOGGER.info("[MyNPC] revive death stored npc={} cause={} killer={} day={} permanent={}",
                npc.getNpcName(), e.deathCause, e.killerName, day, e.permanentDeath);
    }

    /** 可復活清單（gone、非 permanent、有存檔）。 */
    public static List<NpcRegistryData.Entry> revivable(ServerLevel level) {
        List<NpcRegistryData.Entry> out = new ArrayList<>();
        for (NpcRegistryData.Entry e : NpcRegistryData.get(level).entries().values()) {
            if (e.gone && !e.permanentDeath && e.goneNbt != null) out.add(e);
        }
        return out;
    }

    /** 費用公式：10 × tier × (1+次數×0.5) × 好感折扣，3 日內再死 ×2，下限 5。 */
    public static int cost(ServerLevel level, NpcRegistryData.Entry e, CustomNpc priest, UUID payer) {
        int tier = 1;
        if (e.goneNbt != null && e.goneNbt.contains("ReviveCostTier")) {
            tier = Math.max(1, Math.min(3, e.goneNbt.getInt("ReviveCostTier")));
        }
        double c = 10.0 * tier * (1.0 + e.reviveCount * 0.5);
        long today = level.getDayTime() / 24000L;
        if (e.deathDay >= 0 && today - e.deathDay <= 3 && e.reviveCount > 0) c *= 2.0;
        if (priest != null && payer != null) {
            int aff = priest.getAffinity(payer);
            if (aff >= 80) c *= 0.6;
            else if (aff >= 50) c *= 0.8;
        }
        return Math.max(5, (int) Math.round(c));
    }

    public static String causeText(NpcRegistryData.Entry e) {
        return switch (e.deathCause) {
            case "player" -> "被玩家 " + e.killerName + " 殺死";
            case "mob" -> "被 " + (e.killerName.isBlank() ? "怪物" : e.killerName) + " 殺死";
            default -> "意外身亡";
        };
    }

    /** 找附近 8 格內活著的牧師（canRevive）。 */
    public static CustomNpc nearbyPriest(ServerPlayer player) {
        for (CustomNpc npc : player.serverLevel().getEntitiesOfClass(CustomNpc.class,
                player.getBoundingBox().inflate(8.0D))) {
            if (npc.canRevive() && npc.isAlive()) return npc;
        }
        return null;
    }

    private static int countEmeralds(ServerPlayer player) {
        int n = 0;
        for (ItemStack st : player.getInventory().items) if (st.is(Items.EMERALD)) n += st.getCount();
        if (player.getOffhandItem().is(Items.EMERALD)) n += player.getOffhandItem().getCount();
        return n;
    }

    private static void takeEmeralds(ServerPlayer player, int count) {
        int left = count;
        for (ItemStack st : player.getInventory().items) {
            if (left <= 0) break;
            if (st.is(Items.EMERALD)) { int take = Math.min(left, st.getCount()); st.shrink(take); left -= take; }
        }
        if (left > 0 && player.getOffhandItem().is(Items.EMERALD)) {
            player.getOffhandItem().shrink(Math.min(left, player.getOffhandItem().getCount()));
        }
    }

    /**
     * 付費復活（選單點選/指令共用）：六道驗證全過才扣錢，生成失敗退錢。
     * 回傳給玩家看的白話訊息。
     */
    public static String revive(ServerPlayer player, CustomNpc priest, String targetUuid) {
        ServerLevel level = player.serverLevel();
        if (priest == null || !priest.canRevive() || !priest.isAlive()) {
            return "附近沒有能復活人的牧師。先找到牧師（例如安瑟），站在他身邊再試。";
        }
        if (player.distanceToSqr(priest) > 64.0D) return "離牧師太遠了，走近一點（8 格內）。";
        NpcRegistryData registry = NpcRegistryData.get(level);
        NpcRegistryData.Entry e = registry.entry(targetUuid);
        if (e == null || !e.gone || e.permanentDeath || e.goneNbt == null) {
            return "這個人不在可復活名單裡（可能已經回來了，或自願安息）。";
        }
        long now = level.getGameTime();
        if (priest.getReviveReadyGameTime() > now) {
            return priest.getNpcName() + " 需要休息到明天才能再請人回來。先救誰，要想清楚。";
        }
        int cost = cost(level, e, priest, player.getUUID());
        if (countEmeralds(player) < cost) {
            return "綠寶石不夠：請回 " + e.name + " 需要 " + cost + " 顆，你身上有 "
                    + countEmeralds(player) + " 顆。";
        }
        takeEmeralds(player, cost);
        CustomNpc revived = spawnFromGone(level, e, priest.getX() + 1.0, priest.getY(), priest.getZ());
        if (revived == null) {
            ItemStack refund = new ItemStack(Items.EMERALD, cost);
            if (!player.getInventory().add(refund)) player.drop(refund, false);
            return "儀式失敗，綠寶石退給你了。換個空曠一點的地方再試。";
        }
        settleRevived(level, e, revived, priest, player);
        priest.setReviveReadyGameTime(now + 24000L);
        return priest.getNpcName() + "：「回來了。先坐下，喝口水，別急著站。」（"
                + revived.getNpcName() + " 已復活，花了 " + cost + " 顆綠寶石，虛弱 1 天）";
    }

    /** OP 強制復活（牧師死了時的管理路徑，不花錢、記 log）。player 可為 null（主控台，生在重生點）。 */
    public static String reviveForce(ServerPlayer player, String targetUuid) {
        ServerLevel level = player == null ? null : player.serverLevel();
        if (level == null) return "主控台請用 reviveForceAt 指定世界。";
        NpcRegistryData.Entry e = NpcRegistryData.get(level).entry(targetUuid);
        if (e == null || !e.gone || e.goneNbt == null) return "名單裡沒有這個人，或他沒有死亡存檔。";
        CustomNpc revived = spawnFromGone(level, e, player.getX() + 1.0, player.getY(), player.getZ());
        if (revived == null) return "復活失敗，換個空曠的地方再試。";
        settleRevived(level, e, revived, null, player);
        LOGGER.info("[MyNPC] revive force by={} npc={}", player.getGameProfile().getName(), revived.getNpcName());
        return revived.getNpcName() + " 已強制復活（管理員操作）。";
    }

    public static String reviveForceAt(ServerLevel level, String targetUuid) {
        NpcRegistryData.Entry e = NpcRegistryData.get(level).entry(targetUuid);
        if (e == null || !e.gone || e.goneNbt == null) return "名單裡沒有這個人，或他沒有死亡存檔。";
        var spawn = level.getSharedSpawnPos();
        CustomNpc revived = spawnFromGone(level, e, spawn.getX() + 1.0, spawn.getY(), spawn.getZ());
        if (revived == null) return "復活失敗。";
        settleRevived(level, e, revived, null, null);
        LOGGER.info("[MyNPC] revive force console npc={}", revived.getNpcName());
        return revived.getNpcName() + " 已強制復活（主控台）。";
    }

    private static CustomNpc spawnFromGone(ServerLevel level, NpcRegistryData.Entry e,
                                           double x, double y, double z) {
        CustomNpc npc = ModEntities.NPC.get().create(level);
        if (npc == null) return null;
        CompoundTag tag = e.goneNbt.copy();
        // 1.8 清洗死亡瞬間原版狀態（火/藥效/墜落/牽繩/睡眠座標）＋1.8.1 欄位 normalize，集中一處。
        var normalizeReport = com.example.mynpc.platform.entity.NpcNormalize.normalizeGoneTag(tag);
        if (normalizeReport.total() > 0) {
            LOGGER.info("[MyNPC] normalize goneNbt npc={} fixes={} {}",
                    e.name, normalizeReport.total(), normalizeReport);
        }
        npc.load(tag);
        npc.cleanRevivedState();
        npc.setUUID(UUID.fromString(e.uuid));
        npc.moveTo(x, y, z, 0.0F, 0.0F);
        npc.setHealth(Math.max(1.0F, npc.getMaxHealth() * 0.5F));
        npc.deathTime = 0;
        if (!level.addFreshEntity(npc)) return null;
        return npc;
    }

    private static void settleRevived(ServerLevel level, NpcRegistryData.Entry e, CustomNpc revived,
                                      CustomNpc priest, ServerPlayer payer) {
        long day = level.getDayTime() / 24000L;
        revived.setReviveCount(e.reviveCount + 1);
        revived.setWeakUntilGameTime(level.getGameTime() + 24000L);
        revived.setEmotion(com.example.mynpc.core.Depth.Emotion.SAD, 2, "revived");
        String priestName = priest == null ? "管理員" : priest.getNpcName();
        boolean payerIsKiller = payer != null && "player".equals(e.deathCause)
                && payer.getUUID().toString().equals(e.killerUuid);
        if ("player".equals(e.deathCause) && !e.killerUuid.isBlank()) {
            try {
                revived.addAffinity(UUID.fromString(e.killerUuid), -40, "killed-me");
            } catch (IllegalArgumentException ignored) { }
            revived.pinMemory(payerIsKiller
                    ? "第 " + e.deathDay + " 天被玩家 " + e.killerName + " 殺死，他又付錢請 " + priestName + " 把我帶回來。記得這筆。"
                    : "第 " + e.deathDay + " 天被玩家 " + e.killerName + " 殺死，" + priestName + " 把我帶回來。記得這筆。");
        } else {
            revived.pinMemory("第 " + e.deathDay + " 天" + causeText(e) + "，"
                    + priestName + " 把我帶回來。");
        }
        if (!payerIsKiller && payer != null) revived.addAffinity(payer.getUUID(), 10, "revive-savior");
        e.gone = false;
        e.alive = true;
        e.goneNbt = null;
        e.reviveCount = revived.getReviveCount();
        e.deathCause = "";
        e.killerUuid = "";
        e.killerName = "";
        NpcRegistryData.get(level).setDirty();
        RelationService.recordEvent(level, "revive", 1,
                payer == null ? new UUID(0, 0) : payer.getUUID(), revived, 3,
                revived.getNpcName() + "被" + priestName + "請回來了");
        RelationService.onSpawn(level, revived, false);
        LOGGER.info("[MyNPC] revived npc={} count={} payer={} killerPayer={}",
                revived.getNpcName(), revived.getReviveCount(),
                payer == null ? "console" : payer.getGameProfile().getName(), payerIsKiller);
    }

    /** 選單清單文字（指令版與 GUI 共用資料）。 */
    public static String listText(ServerLevel level, CustomNpc priest, UUID payer) {
        List<NpcRegistryData.Entry> list = revivable(level);
        if (list.isEmpty()) return "目前沒有需要回來的人。村裡都平安。";
        StringBuilder sb = new StringBuilder("可以請回來的人（付綠寶石給牧師）：\n");
        for (NpcRegistryData.Entry e : list) {
            sb.append("・").append(e.name).append("（").append(e.profession).append("）第 ")
                    .append(e.deathDay).append(" 天").append(causeText(e))
                    .append("，費用 ").append(cost(level, e, priest, payer)).append(" 顆綠寶石\n");
        }
        return sb.toString().strip();
    }
}
