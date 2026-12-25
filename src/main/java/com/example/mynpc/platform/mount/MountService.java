package com.example.mynpc.platform.mount;

import com.example.mynpc.MyNpcMod;
import com.example.mynpc.core.HireGuardPolicy;
import com.example.mynpc.core.MountPolicy;
import com.example.mynpc.platform.entity.CustomNpc;
import com.example.mynpc.platform.relation.RelationService;
import com.example.mynpc.platform.spawn.NpcSpawner;
import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.horse.Horse;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 騎馬 spike：NPC 騎召喚馬跟隨（server 權威，/mynpc ride|unride，OP 2）。
 *
 * 馬是「召喚坐騎」不是世界裡的野馬：上馬時生成馴服＋上鞍的馬（tag
 * mynpc_mount＋mynpc_mount_owner:&lt;npc uuid&gt;，persistentData 同步存主人與
 * 下令者，重啟後可重建登記），下馬（指令/戰鬥/睡覺/下水/NPC 死亡移除）
 * 馬直接消失，不留馴服馬在世界裡被撿走。裝備零掉落：dropChance 全 0，
 * 且 AbstractHorse.dropEquipment 會繞過 dropChance 直接掉馬鞍/馬鎧
 * inventory，所以馬死亡事件先清空 inventory 再讓它死，馬鞍刷不出來。
 *
 * 跟隨：目標＝僱主（僱傭中）否則下令者；>4 格馬導航跟、>32 格安全傳送
 * （落點沿用跟隨傳送同一套：CustomNpc.isSafeStandCell＋
 * HireGuardPolicy.canTeleportCatchUp 防摔，另加騎手頭部空間檢查；
 * 落點不安全退回導航追，絕不丟空中）。騎乘中 NPC 的行為 Goal 與
 * 卡死傳送已在 CustomNpc 停用，移動只由本服務驅動馬，NPC 不會被
 * 自己的跟隨傳送甩下馬摔死。
 *
 * 重複/孤兒防線：同一 NPC 只登記一匹馬（重複 ride 只更新下令者；
 * join 時同主人第二匹馬直接丟棄）；join/定期掃描發現無主馬（主人
 * 不在同維度且超過 MountPolicy 寬限期）掃除。
 */
@EventBusSubscriber(modid = MyNpcMod.MOD_ID)
public final class MountService {
    private static final Logger LOGGER = LogUtils.getLogger();

    public static final String TAG = "mynpc_mount";
    public static final String TAG_OWNER_PREFIX = "mynpc_mount_owner:";
    private static final String PD_OWNER = "mynpc_mount_owner";
    private static final String PD_COMMANDER = "mynpc_mount_commander";

    private MountService() {}

    public record Result(boolean ok, String msg) {}

    private static final class Rec {
        UUID horse;
        UUID commander;      // 下令者（非僱傭時跟隨目標），可 null
        long orphanSince = -1; // 首次發現主人找不到的 gameTime，-1=主人還在
        BlockPos lastFollowPos; // 最近一次 FOLLOW 下令的目標格（自檢用）
    }

    /** npc uuid -> 登記。馬實體本身存檔（persistence），登記表重啟後靠 join 重建。 */
    private static final Map<UUID, Rec> MOUNTS = new HashMap<>();
    /** 未登記孤兒馬 horse uuid -> 首次掃到的 gameTime（寬限期用）。 */
    private static final Map<UUID, Long> ORPHAN_SEEN = new HashMap<>();

    public static void clearStaticState() {
        MOUNTS.clear();
        ORPHAN_SEEN.clear();
    }

    // ------------------------------------------------------------------ ride

    /**
     * 讓 NPC 上馬。commander＝下令者 uuid（玩家指令傳玩家，console 傳 null；
     * 僱傭中跟隨目標改僱主，commander 只作備援記錄）。
     * 已騎著自己的馬時不重複生馬，只更新下令者。
     */
    public static Result ride(ServerLevel level, CustomNpc npc, UUID commander) {
        if (level == null || npc == null) return new Result(false, "找不到 NPC");
        if (npc.isEphemeral()) return new Result(false, npc.getNpcName() + " 是臨時 NPC，不能騎馬");
        boolean combat = npc.getTarget() != null && npc.getTarget().isAlive();
        boolean sleeping = npc.isSleeping() || npc.isSleepPhase();
        boolean water = npc.isInWater();
        if (!MountPolicy.canRide(combat, sleeping, water, false)) {
            String why = combat ? "戰鬥中" : sleeping ? "睡覺時段" : "在水裡";
            return new Result(false, npc.getNpcName() + " " + why + "不能上馬");
        }
        Rec rec = MOUNTS.get(npc.getUUID());
        Horse existing = rec == null ? null : horseIn(level, rec.horse);
        if (existing != null && existing.isAlive()) {
            if (npc.getVehicle() == existing) {
                rec.commander = commander;
                saveCommander(existing, commander);
                return new Result(true, npc.getNpcName() + " 已在馬上（更新跟隨目標："
                        + followDesc(npc, commander) + "）");
            }
            discardHorse(existing); // 登記還在但人不在馬上：舊馬作廢，下面重生
            MOUNTS.remove(npc.getUUID());
        } else if (rec != null) {
            MOUNTS.remove(npc.getUUID()); // 馬已卸載/消失的舊登記，清掉重生不重複
        }
        if (npc.isPassenger()) {
            return new Result(false, npc.getNpcName() + " 已經騎著別的東西，先讓他下來");
        }
        // 同主人殘留馬（登記表遺失時）先清，保證一人一馬
        for (Horse stray : taggedHorses(level, npc.getUUID())) discardHorse(stray);

        Horse horse = EntityType.HORSE.create(level);
        if (horse == null) return new Result(false, "生成馬失敗");
        horse.moveTo(npc.getX(), npc.getY(), npc.getZ(), npc.getYRot(), 0.0F);
        horse.setAge(0);
        horse.setTamed(true);
        horse.setOwnerUUID(npc.getUUID());
        horse.equipSaddle(new ItemStack(Items.SADDLE), null);
        horse.containerChanged(horse.getInventory()); // 同步 isSaddled flag 給 client
        horse.setPersistenceRequired();
        horse.setCanPickUpLoot(false);
        for (EquipmentSlot slot : EquipmentSlot.values()) horse.setDropChance(slot, 0.0F);
        setAttr(horse, Attributes.MOVEMENT_SPEED, 0.28D);
        setAttr(horse, Attributes.JUMP_STRENGTH, 0.7D);
        setAttr(horse, Attributes.MAX_HEALTH, 30.0D);
        horse.setHealth(horse.getMaxHealth());
        horse.setCustomName(Component.literal(npc.getNpcName() + "的馬"));
        horse.setCustomNameVisible(false);
        horse.addTag(TAG);
        horse.addTag(TAG_OWNER_PREFIX + npc.getUUID());
        horse.getPersistentData().putString(PD_OWNER, npc.getUUID().toString());
        saveCommander(horse, commander);
        level.addFreshEntity(horse);
        if (!npc.startRiding(horse, true)) { // 原版下馬後 3 秒內不給再上，玩家下令要立刻有反應
            discardHorse(horse);
            return new Result(false, npc.getNpcName() + " 上馬失敗（馬已回收）");
        }
        npc.getNavigation().stop();
        Rec fresh = new Rec();
        fresh.horse = horse.getUUID();
        fresh.commander = commander;
        MOUNTS.put(npc.getUUID(), fresh);
        LOGGER.info("[MyNPC] mount ride npc={} horse={} follow={}",
                npc.getNpcName(), horse.getUUID(), followDesc(npc, commander));
        return new Result(true, npc.getNpcName() + " 已上馬，跟隨目標：" + followDesc(npc, commander)
                + "（戰鬥/睡覺/下水自動下馬，馬會消失）");
    }

    /** 下馬＋馬消失。沒騎馬回失敗訊息。 */
    public static Result unride(ServerLevel level, CustomNpc npc) {
        if (level == null || npc == null) return new Result(false, "找不到 NPC");
        Horse horse = mountOf(level, npc);
        if (horse == null && !npc.isPassenger()) {
            MOUNTS.remove(npc.getUUID());
            return new Result(false, npc.getNpcName() + " 沒在騎馬");
        }
        if (horse != null) discardHorse(horse);
        else if (npc.isPassenger()) npc.stopRiding();
        npc.fallDistance = 0;
        MOUNTS.remove(npc.getUUID());
        LOGGER.info("[MyNPC] mount unride npc={}", npc.getNpcName());
        return new Result(true, npc.getNpcName() + " 已下馬，馬已消失");
    }

    /** NPC 死亡/被移除（KILLED/DISCARDED）時由 CustomNpc 呼叫：馬跟著清理。 */
    public static void cleanupFor(CustomNpc npc, String reason) {
        if (npc == null || npc.level().isClientSide) return;
        Rec rec = MOUNTS.remove(npc.getUUID());
        Horse horse = null;
        if (npc.getVehicle() instanceof Horse h && isMount(h)) horse = h;
        if (horse == null && rec != null && npc.level() instanceof ServerLevel sl) {
            horse = horseIn(sl, rec.horse);
        }
        if (horse != null) {
            discardHorse(horse);
            LOGGER.info("[MyNPC] mount cleanup npc={} reason={}", npc.getNpcName(), reason);
        }
    }

    public static boolean isMount(Entity e) {
        return e instanceof Horse && e.getTags().contains(TAG);
    }

    /** NPC 目前登記的馬（同維度已載入才回，否則 null）。 */
    public static Horse mountOf(ServerLevel level, CustomNpc npc) {
        if (npc.getVehicle() instanceof Horse h && isMount(h)) return h;
        Rec rec = MOUNTS.get(npc.getUUID());
        return rec == null ? null : horseIn(level, rec.horse);
    }

    // ------------------------------------------------------------------ tick

    /** LevelTick 入口（MyNpcMod 掛載）：跟隨每 0.5 秒、孤兒掃描每 10 秒。 */
    public static void tick(ServerLevel level) {
        long now = level.getGameTime();
        if (now % 10 == 0 && !MOUNTS.isEmpty()) {
            for (UUID owner : new ArrayList<>(MOUNTS.keySet())) processMount(level, owner);
        }
        if (now % 200 == 0) sweepLoadedOrphans(level, now);
    }

    /** 單一登記的跟隨/下馬/孤兒處理（slice4test 直接呼叫，不等 tick 節流）。 */
    public static void processMount(ServerLevel level, UUID ownerUuid) {
        Rec rec = MOUNTS.get(ownerUuid);
        if (rec == null) return;
        Horse horse = horseIn(level, rec.horse);
        if (horse == null) return; // 馬在別維度或未載入，由該維度 tick / join 處理
        long now = level.getGameTime();
        Entity ownerEnt = level.getEntity(ownerUuid);
        if (!(ownerEnt instanceof CustomNpc npc) || !npc.isAlive()) {
            // 主人不在同維度（死亡/移除/跨維度/卸載）寬限後掃除，不留野馬
            if (rec.orphanSince < 0) rec.orphanSince = now;
            if (MountPolicy.shouldSweepOrphan(horse.isVehicle(), false,
                    now - rec.orphanSince)) {
                LOGGER.info("[MyNPC] mount sweep orphan horse={} owner={} (owner gone)",
                        horse.getUUID(), ownerUuid);
                discardHorse(horse);
                MOUNTS.remove(ownerUuid);
            }
            return;
        }
        rec.orphanSince = -1;
        if (npc.getVehicle() != horse) {
            // 人已不在馬上（原版下水甩下/被推下等）：召喚馬不留野外，直接回收
            LOGGER.info("[MyNPC] mount cleanup npc={} reason=not-riding", npc.getNpcName());
            discardHorse(horse);
            MOUNTS.remove(ownerUuid);
            return;
        }
        boolean combat = npc.getTarget() != null && npc.getTarget().isAlive();
        boolean sleeping = npc.isSleeping() || npc.isSleepPhase();
        boolean water = npc.isInWater() || horse.isInWater();
        Entity target = followTarget(level, npc, rec);
        double dist = target == null ? 0.0D : horse.distanceTo(target);
        BlockPos landing = null;
        boolean canTeleport = false;
        if (target != null && dist > MountPolicy.TELEPORT_DIST
                && !MountPolicy.shouldDismount(combat, sleeping, water)) {
            landing = findMountLanding(level, target.blockPosition());
            canTeleport = HireGuardPolicy.canTeleportCatchUp(
                    target.onGround(),
                    target instanceof LivingEntity le && le.isFallFlying(),
                    target.isInWater(), landing != null);
        }
        switch (MountPolicy.decide(dist, combat, sleeping, water, canTeleport)) {
            case DISMOUNT -> {
                String why = combat ? "combat" : sleeping ? "sleep" : "water";
                discardHorse(horse);
                npc.fallDistance = 0;
                MOUNTS.remove(ownerUuid);
                LOGGER.info("[MyNPC] mount auto-dismount npc={} reason={}", npc.getNpcName(), why);
            }
            case TELEPORT -> {
                horse.getNavigation().stop();
                horse.setDeltaMovement(Vec3.ZERO);
                horse.teleportTo(landing.getX() + 0.5D, landing.getY(), landing.getZ() + 0.5D);
                horse.fallDistance = 0;
                npc.fallDistance = 0;
                npc.addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING, 60, 0, false, false));
                LOGGER.info("[MyNPC] mount teleport catchup npc={} dist={} landing={}",
                        npc.getNpcName(), (int) dist, landing.toShortString());
            }
            case FOLLOW -> {
                rec.lastFollowPos = target.blockPosition();
                boolean pathed = horse.getNavigation()
                        .moveTo(target, MountPolicy.followSpeed(dist));
                if (!pathed) {
                    // 馬身寬/地形讓尋路一時算不出路：退回直線移動控制朝目標走，
                    // 下一輪再重試尋路，不站在原地發呆。
                    horse.getMoveControl().setWantedPosition(
                            target.getX(), target.getY(), target.getZ(),
                            MountPolicy.followSpeed(dist));
                }
                horse.getLookControl().setLookAt(target, 30.0F, 30.0F);
            }
            case STAY -> horse.getNavigation().stop();
        }
    }

    private static Entity followTarget(ServerLevel level, CustomNpc npc, Rec rec) {
        UUID id = npc.isHired() && npc.getEmployerUuid() != null
                ? npc.getEmployerUuid() : rec.commander;
        if (id == null || id.equals(npc.getUUID())) return null;
        Entity e = level.getEntity(id);
        return e != null && e.isAlive() ? e : null;
    }

    private static String followDesc(CustomNpc npc, UUID commander) {
        if (npc.isHired() && npc.getEmployerUuid() != null) return "僱主";
        return commander != null ? "下令者" : "無（原地待命）";
    }

    /**
     * 馬的傳送落點：目標周圍 1~3 格內的安全站立格（沿用跟隨傳送同一判定
     * CustomNpc.isSafeStandCell），另要求騎手頭部那格（上方第 3 格）也空，
     * 不把騎手塞進天花板。找不到回 null＝不傳、改導航追。
     */
    public static BlockPos findMountLanding(ServerLevel level, BlockPos center) {
        for (int r = 1; r <= 3; r++)
            for (int dx = -r; dx <= r; dx++) for (int dz = -r; dz <= r; dz++) {
                if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                for (int dy = 1; dy >= -2; dy--) {
                    BlockPos cell = center.offset(dx, dy, dz);
                    if (CustomNpc.isSafeStandCell(level, cell)
                            && level.getBlockState(cell.above(2))
                                    .getCollisionShape(level, cell.above(2)).isEmpty()
                            && level.getFluidState(cell.above(2)).isEmpty()) {
                        return cell;
                    }
                }
            }
        return null;
    }

    // ------------------------------------------------------- join / orphan

    /**
     * 馬載入（重啟/區塊回來）：重建登記；同主人已有另一匹活馬＝重複，
     * 後到者丟棄（persistence 不重複）。主人找不到先記寬限起點，
     * tick 掃除判定見 MountPolicy.shouldSweepOrphan。
     */
    public static void onJoin(ServerLevel level, Entity entity) {
        if (!isMount(entity)) return;
        Horse horse = (Horse) entity;
        horse.setPersistenceRequired();
        for (EquipmentSlot slot : EquipmentSlot.values()) horse.setDropChance(slot, 0.0F);
        UUID owner = ownerOf(horse);
        if (owner == null) {
            ORPHAN_SEEN.putIfAbsent(horse.getUUID(), level.getGameTime());
            return;
        }
        Rec rec = MOUNTS.get(owner);
        if (rec != null && !rec.horse.equals(horse.getUUID())) {
            Horse registered = horseAnywhere(level, rec.horse);
            if (registered != null && registered.isAlive()) {
                LOGGER.info("[MyNPC] mount sweep duplicate horse={} owner={} (kept {})",
                        horse.getUUID(), owner, rec.horse);
                discardHorse(horse);
                return;
            }
            rec.horse = horse.getUUID(); // 舊登記的馬已不在，換成這匹
            if (rec.commander == null) rec.commander = commanderOf(horse);
            rec.orphanSince = ownerInLevel(level, owner) ? -1 : level.getGameTime();
            return;
        }
        if (rec == null) {
            Rec fresh = new Rec();
            fresh.horse = horse.getUUID();
            fresh.commander = commanderOf(horse);
            fresh.orphanSince = ownerInLevel(level, owner) ? -1 : level.getGameTime();
            MOUNTS.put(owner, fresh);
            LOGGER.info("[MyNPC] mount rejoin horse={} owner={} rider={}",
                    horse.getUUID(), owner, horse.isVehicle());
        }
    }

    /** 定期掃已載入的無主/未登記馬（join 漏接、登記表遺失時的保底）。 */
    private static void sweepLoadedOrphans(ServerLevel level, long now) {
        for (Entity e : level.getAllEntities()) {
            if (!isMount(e)) continue;
            Horse horse = (Horse) e;
            UUID owner = ownerOf(horse);
            Rec rec = owner == null ? null : MOUNTS.get(owner);
            if (rec != null && rec.horse.equals(horse.getUUID())) {
                ORPHAN_SEEN.remove(horse.getUUID());
                continue; // 已登記，processMount 負責
            }
            if (owner != null && horse.getFirstPassenger() instanceof CustomNpc npc
                    && npc.getUUID().equals(owner) && rec == null) {
                onJoin(level, horse); // 人還在馬上但登記遺失：重建不掃
                continue;
            }
            long first = ORPHAN_SEEN.computeIfAbsent(horse.getUUID(), k -> now);
            boolean ownerFound = owner != null && ownerInLevel(level, owner);
            if (MountPolicy.shouldSweepOrphan(horse.isVehicle(), ownerFound, now - first)) {
                LOGGER.info("[MyNPC] mount sweep orphan horse={} owner={} (unregistered)",
                        horse.getUUID(), owner);
                discardHorse(horse);
                ORPHAN_SEEN.remove(horse.getUUID());
            }
        }
        ORPHAN_SEEN.keySet().removeIf(id -> horseAnywhere(level, id) == null);
    }

    /**
     * 馬被打死：先清空馬鞍/裝備 inventory（AbstractHorse.dropEquipment
     * 不看 dropChance 直接掉），騎手安全下馬（清摔落＋緩降），清登記。
     */
    @SubscribeEvent
    public static void onLivingDeath(LivingDeathEvent event) {
        if (!isMount(event.getEntity())) return;
        Horse horse = (Horse) event.getEntity();
        horse.getInventory().clearContent();
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            horse.setItemSlot(slot, ItemStack.EMPTY);
        }
        for (Entity passenger : new ArrayList<>(horse.getPassengers())) {
            passenger.stopRiding();
            passenger.fallDistance = 0;
            if (passenger instanceof LivingEntity le) {
                le.addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING, 60, 0, false, false));
            }
        }
        UUID owner = ownerOf(horse);
        if (owner != null) {
            Rec rec = MOUNTS.get(owner);
            if (rec != null && rec.horse.equals(horse.getUUID())) MOUNTS.remove(owner);
        }
        ORPHAN_SEEN.remove(horse.getUUID());
        LOGGER.info("[MyNPC] mount horse died owner={} (saddle cleared, no drop)", owner);
    }

    // ------------------------------------------------------------------ util

    private static void setAttr(Horse horse,
            net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute> attr,
            double value) {
        var inst = horse.getAttribute(attr);
        if (inst != null) inst.setBaseValue(value);
    }

    private static Horse horseIn(ServerLevel level, UUID id) {
        if (id == null) return null;
        Entity e = level.getEntity(id);
        return e instanceof Horse h ? h : null;
    }

    private static List<Horse> taggedHorses(ServerLevel level, UUID owner) {
        List<Horse> out = new ArrayList<>();
        for (Entity e : level.getAllEntities()) {
            if (isMount(e) && owner.equals(ownerOf((Horse) e))) out.add((Horse) e);
        }
        return out;
    }

    private static UUID ownerOf(Horse horse) {
        for (String tag : horse.getTags()) {
            if (tag.startsWith(TAG_OWNER_PREFIX)) {
                try { return UUID.fromString(tag.substring(TAG_OWNER_PREFIX.length())); }
                catch (IllegalArgumentException ignored) { return null; }
            }
        }
        String pd = horse.getPersistentData().getString(PD_OWNER);
        try { return pd.isEmpty() ? null : UUID.fromString(pd); }
        catch (IllegalArgumentException ignored) { return null; }
    }

    private static UUID commanderOf(Horse horse) {
        String pd = horse.getPersistentData().getString(PD_COMMANDER);
        try { return pd.isEmpty() ? null : UUID.fromString(pd); }
        catch (IllegalArgumentException ignored) { return null; }
    }

    private static void saveCommander(Horse horse, UUID commander) {
        if (commander == null) horse.getPersistentData().remove(PD_COMMANDER);
        else horse.getPersistentData().putString(PD_COMMANDER, commander.toString());
    }

    /** 主人是否在同維度已載入且活著（孤兒判定用；跨維度離開視同無主）。 */
    private static boolean ownerInLevel(ServerLevel level, UUID owner) {
        return level.getEntity(owner) instanceof CustomNpc npc && npc.isAlive();
    }

    private static Horse horseAnywhere(ServerLevel level, UUID id) {
        if (id == null) return null;
        for (ServerLevel sl : level.getServer().getAllLevels()) {
            Horse h = horseIn(sl, id);
            if (h != null) return h;
        }
        return null;
    }

    /** 回收馬：騎手先下馬（清摔落）、清 inventory 防掉鞍、discard 不掉落。 */
    private static void discardHorse(Horse horse) {
        for (Entity passenger : new ArrayList<>(horse.getPassengers())) {
            passenger.stopRiding();
            passenger.fallDistance = 0;
        }
        horse.getInventory().clearContent();
        horse.discard();
    }

    // ------------------------------------------------------------ slice4test

    /**
     * slice4test 核心：console 可跑、零方塊。spawn 目標 NPC（跟隨對象）＋
     * 騎手 NPC → ride 驗 mountOk（馴服/上鞍/tag/零掉落/persistence）→
     * 重複 ride 驗 dupOk（一人一馬）→ 目標移 8 格驗導航跟隨、移 34 格
     * 驗安全傳送位移（followOk）→ unride 驗 cleanupOk → 方塊 hash 不變。
     * 同步執行不跨 tick；測完 NPC 與馬全清理不留殘留。
     */
    public static String selfTest(ServerLevel level, Vec3 from, float yaw) {
        BlockPos base = findSafeBase(level, BlockPos.containing(from));
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        // 選一個 34 格外有安全落點的方向做傳送測試（地形不合就換方向）
        int[] farDir = dirs[0];
        BlockPos farCell = null;
        for (int[] d : dirs) {
            BlockPos cell = base.offset(d[0] * 34, 0, d[1] * 34);
            if (findMountLanding(level, cell) != null) { farDir = d; farCell = cell; break; }
        }
        if (farCell == null) farCell = base.offset(farDir[0] * 34, 0, farDir[1] * 34);
        BlockPos hashCenter = base.offset(farDir[0] * 17, 0, farDir[1] * 17);
        long hashBefore = blockHash(level, hashCenter);

        boolean mountOk = false, dupOk = false, followNavOk = false,
                teleportOk = false, cleanupOk = false;
        StringBuilder detail = new StringBuilder();
        CustomNpc target = null, rider = null;
        try {
            List<Entity> existing = new ArrayList<>();
            level.getAllEntities().forEach(existing::add);
            for (Entity e : existing) {
                if (e instanceof CustomNpc n && (n.getNpcName().equals("slice4騎手")
                        || n.getNpcName().equals("slice4目標"))) {
                    unride(level, n);
                    RelationService.onNpcGone(level, n);
                    n.discard();
                }
            }
            target = NpcSpawner.spawn(level, Vec3.atBottomCenterOf(base.offset(2, 0, 0)),
                    yaw, "slice4目標", "騎乘自檢跟隨目標", 0);
            target.setBehavior(CustomNpc.Behavior.STAY, null);
            rider = NpcSpawner.spawn(level, Vec3.atBottomCenterOf(base),
                    yaw, "slice4騎手", "騎乘自檢騎手", 0);
            // FOLLOW 行為讓夜間自檢不因睡覺時段被擋（騎乘中行為 Goal 本就停用）
            rider.setBehavior(CustomNpc.Behavior.FOLLOW, target.getUUID());

            Result r1 = ride(level, rider, target.getUUID());
            Horse horse = mountOf(level, rider);
            mountOk = r1.ok() && horse != null && rider.getVehicle() == horse
                    && horse.isTamed() && horse.isSaddled() && horse.isPersistenceRequired()
                    && horse.getTags().contains(TAG)
                    && rider.getUUID().equals(ownerOf(horse))
                    // dropChance 無公開 getter 驗不到；驗馬鞍真的在 inventory 0 號格
                    && horse.getInventory().getItem(0).is(Items.SADDLE);
            if (!mountOk) detail.append(" rideMsg=").append(r1.msg());
            if (horse == null) throw new IllegalStateException("no horse after ride");

            Result r2 = ride(level, rider, target.getUUID());
            dupOk = r2.ok() && mountOf(level, rider) == horse
                    && taggedHorses(level, rider.getUUID()).size() == 1;

            // 導航跟隨：目標移到 8 格外安全格，馬應下導航令朝目標
            BlockPos navCell = findSafeNear(level, base.offset(farDir[0] * 8, 0, farDir[1] * 8));
            moveStand(target, navCell);
            processMount(level, rider.getUUID());
            BlockPos navTarget = horse.getNavigation().getTargetPos();
            Rec rec = MOUNTS.get(rider.getUUID());
            BlockPos issued = rec == null ? null : rec.lastFollowPos;
            followNavOk = issued != null
                    && Vec3.atCenterOf(issued).distanceTo(target.position()) < 3.0D
                    && rider.getVehicle() == horse;
            if (navTarget == null) navTarget = issued;
            if (!followNavOk) detail.append(" navTarget=").append(navTarget);

            // 安全傳送：目標移到 34 格外，馬應傳送到目標旁（位移>20 且騎手還在馬上）
            Vec3 horseBefore = horse.position();
            BlockPos farLanding = findMountLanding(level, farCell);
            moveStand(target, farLanding != null
                    ? farCell.atY(farLanding.getY()) : farCell);
            processMount(level, rider.getUUID());
            teleportOk = rider.getVehicle() == horse
                    && horse.distanceTo(target) <= 6.0D
                    && horse.position().distanceTo(horseBefore) > 20.0D;
            if (!teleportOk) detail.append(" horseDistToTarget=")
                    .append(Math.round(horse.distanceTo(target)));

            UUID horseId = horse.getUUID();
            Result r3 = unride(level, rider);
            cleanupOk = r3.ok() && rider.getVehicle() == null
                    && level.getEntity(horseId) == null
                    && taggedHorses(level, rider.getUUID()).isEmpty()
                    && !MOUNTS.containsKey(rider.getUUID());
            if (!cleanupOk) detail.append(" unrideMsg=").append(r3.msg());
        } catch (Throwable t) {
            detail.append(" error=").append(t.getClass().getSimpleName())
                    .append(":").append(String.valueOf(t.getMessage()));
            LOGGER.warn("[MyNPC] slice4test failed", t);
        } finally {
            if (rider != null) {
                unride(level, rider);
                RelationService.onNpcGone(level, rider);
                rider.discard();
            }
            if (target != null) {
                RelationService.onNpcGone(level, target);
                target.discard();
            }
        }
        boolean zeroBlocksOk = blockHash(level, hashCenter) == hashBefore;
        return "[MyNPC] slice4test mountOk=" + mountOk + " dupOk=" + dupOk
                + " followNavOk=" + followNavOk + " teleportOk=" + teleportOk
                + " followOk=" + (followNavOk && teleportOk)
                + " cleanupOk=" + cleanupOk + " zeroBlocksOk=" + zeroBlocksOk + detail;
    }

    private static void moveStand(CustomNpc npc, BlockPos cell) {
        npc.teleportTo(cell.getX() + 0.5D, cell.getY(), cell.getZ() + 0.5D);
        npc.setOnGround(true);
        npc.fallDistance = 0;
        npc.getNavigation().stop();
    }

    private static BlockPos findSafeBase(ServerLevel level, BlockPos center) {
        for (int r = 0; r <= 6; r++)
            for (int dx = -r; dx <= r; dx++) for (int dz = -r; dz <= r; dz++) {
                if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                for (int dy = 2; dy >= -4; dy--) {
                    BlockPos cell = center.offset(dx, dy, dz);
                    if (CustomNpc.isSafeStandCell(level, cell)) return cell;
                }
            }
        return center;
    }

    private static BlockPos findSafeNear(ServerLevel level, BlockPos center) {
        for (int dy = 2; dy >= -2; dy--) {
            BlockPos cell = center.offset(0, dy, 0);
            if (CustomNpc.isSafeStandCell(level, cell)) return cell;
        }
        return center;
    }

    private static long blockHash(ServerLevel level, BlockPos center) {
        long hash = 0;
        for (BlockPos pos : BlockPos.betweenClosed(
                center.offset(-24, -4, -24), center.offset(24, 8, 24))) {
            if (!level.hasChunkAt(pos)) continue;
            hash = hash * 31 + level.getBlockState(pos).hashCode();
        }
        return hash;
    }
}
