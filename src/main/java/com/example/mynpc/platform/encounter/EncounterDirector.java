package com.example.mynpc.platform.encounter;

import com.example.mynpc.core.EncounterLines;
import com.example.mynpc.core.EncounterPolicy;
import com.example.mynpc.core.PlaceModel;
import com.example.mynpc.platform.entity.CustomNpc;
import com.example.mynpc.platform.entity.Wallet;
import com.example.mynpc.platform.place.PlaceData;
import com.example.mynpc.platform.relation.NpcRegistryData;
import com.example.mynpc.platform.relation.RelationService;
import com.example.mynpc.platform.spawn.NpcSpawner;
import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.loading.FMLPaths;
import org.slf4j.Logger;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
* Slice3 隨機事件導演（EncounterDirector）。
* 城內小插曲＋野外事件，3 通用骨架：伏擊求救／問路或交易／爭執調停。
* 紅線：零方塊放置破壞（只讀地形找站點）、臨時 NPC 不存檔不進名冊不可復活、
* 裝備零掉落、零 LLM（結構化選項點選）、冷卻/上限/開關防打擾、
* 解決後可升格具名（翻轉 ephemeral 進名冊）。
*/
public final class EncounterDirector {
private static final Logger LOGGER = LogUtils.getLogger();

private EncounterDirector() {}

private static final class Event {
String id;
EncounterPolicy.Skeleton skeleton;
EncounterPolicy.Context context;
Vec3 anchor;
UUID owner;
final List<UUID> actors = new ArrayList<>();
final Map<UUID, String> roles = new LinkedHashMap<>();
UUID invitable;
UUID victim;
final List<UUID> hostiles = new ArrayList<>();
EncounterPolicy.Phase phase = EncounterPolicy.Phase.ACTING;
long startTick;
boolean resolved;
boolean success;
long departAtTick = Long.MAX_VALUE;
long departStartTick = -1;
long farSinceTick = -1;
boolean engagedAnnounced;
long lastStageTick = -1;
boolean rewarded;
boolean robbing;
}

private static final Map<String, Event> EVENTS = new LinkedHashMap<>();
private static final Map<UUID, String> ACTOR_EVENT = new HashMap<>();
private static final Map<UUID, Long> LAST_EVENT = new HashMap<>();
private static final Map<String, Long> LAST_TYPE = new HashMap<>();
private static final Map<UUID, List<EncounterPolicy.Skeleton>> RECENT = new HashMap<>();
private static final Map<UUID, Long> RESPAWN_TICK = new HashMap<>();
private static final Map<UUID, Vec3> LAST_POS = new HashMap<>();
private static final Map<UUID, Long> LAST_MOVE = new HashMap<>();
private static long lastEvalTick = -1;
// Slice4 台詞覆寫：config/mynpc/encounters/cyberpunk.json（pack 安裝寫入，reload 生效；
// 壞檔/缺檔 fallback 內建預設）。只換台詞與名字，冷卻/零方塊/不存檔規則不變。
private static EncounterLines lines = EncounterLines.DEFAULT;
private static boolean linesLoaded = false;

/** 重讀台詞覆寫檔；缺檔/壞檔用預設不崩。/mynpc reload 與 pack 安裝後呼叫。 */
public static void reloadLines() {
linesLoaded = true;
Path file = FMLPaths.CONFIGDIR.get().resolve("mynpc").resolve("encounters").resolve("cyberpunk.json");
try {
if (!Files.exists(file)) { lines = EncounterLines.DEFAULT; return; }
lines = EncounterLines.parse(Files.readString(file, StandardCharsets.UTF_8));
LOGGER.info("[MyNPC] encounter lines pack={}", lines.isOverride() ? lines.packId() : "default");
} catch (Exception e) {
lines = EncounterLines.DEFAULT;
LOGGER.warn("[MyNPC] encounter lines load failed, fallback default: {}", e.toString());
}
}

private static EncounterLines lines() {
if (!linesLoaded) reloadLines();
return lines;
}

/** 目前台詞覆寫包 id（空字串=內建預設），pack status 用。 */
public static String linesPackId() { return lines().packId(); }

private static String L(String key, String fallback) { return lines().line(key, fallback); }

public static void clearStaticState() {
EVENTS.clear(); ACTOR_EVENT.clear(); LAST_EVENT.clear(); LAST_TYPE.clear();
RECENT.clear(); RESPAWN_TICK.clear(); LAST_POS.clear(); LAST_MOVE.clear();
lastEvalTick = -1;
lines = EncounterLines.DEFAULT; linesLoaded = false;
}

public static void noteRespawn(UUID player, long gameTime) {
if (player!= null) RESPAWN_TICK.put(player, gameTime);
}

public static boolean isActiveActor(UUID npc) {
return npc!= null && ACTOR_EVENT.containsKey(npc);
}

public static int activeCount() { return EVENTS.size();}

/** 重啟/區塊載入掃除：不在進行中事件裡的 ephemeral 一律丟棄（鬼魂 NPC 防線）。 */
public static boolean sweepJoin(ServerLevel level, CustomNpc npc) {
if (npc.isEphemeral() &&!isActiveActor(npc.getUUID())) {
LOGGER.info("[MyNPC] encounter sweep ghost ephemeral npc={} event={}",
npc.getNpcName(), npc.getEncounterId());
npc.discard();
return true;
}
return false;
}

// ------------------------------------------------------------------ tick

public static void tick(ServerLevel level) {
if (level!= level.getServer().overworld()) return;
long now = level.getGameTime();
// 事件推進每秒一次
if (now % 20 == 0) {
for (Event ev: new ArrayList<>(EVENTS.values())) advance(level, ev, now);
EVENTS.values().removeIf(ev -> ev.phase == EncounterPolicy.Phase.DONE);
}
// 孤兒 ephemeral 掃除（每 10 秒）
if (now % 200 == 0) {
for (Entity e: level.getAllEntities()) {
if (e instanceof CustomNpc npc && npc.isEphemeral() &&!isActiveActor(npc.getUUID())) {
LOGGER.info("[MyNPC] encounter sweep orphan npc={}", npc.getNpcName());
npc.discard();
}
}
}
// 觸發評估：每 3 秒錯峰看每個玩家
if (now - lastEvalTick < 60) return;
lastEvalTick = now;
for (ServerPlayer player: level.players()) {
trackMove(player, now);
tryAutoTrigger(level, player, now);
}
}

private static void trackMove(ServerPlayer player, long now) {
Vec3 pos = player.position();
Vec3 last = LAST_POS.get(player.getUUID());
if (last == null || last.distanceToSqr(pos) > 4.0) {
LAST_POS.put(player.getUUID(), pos);
LAST_MOVE.put(player.getUUID(), now);
}
}

private static void tryAutoTrigger(ServerLevel level, ServerPlayer player, long now) {
if (level.random.nextDouble() > 0.05) return; // 冷卻過後平均約 1 分鐘內觸發
EncounterPolicy.Context ctx = contextAt(level, player, player.blockPosition());
if (ctx == EncounterPolicy.Context.BLOCKED) return;
var skeleton = EncounterPolicy.pickSkeleton(ctx,
RECENT.getOrDefault(player.getUUID(), List.of()), level.random.nextDouble());
if (isNight(level) && skeleton == EncounterPolicy.Skeleton.DISPUTE)
skeleton = EncounterPolicy.Skeleton.ASK_OR_TRADE;
String reason = EncounterPolicy.blockReason(playerState(level, player, now, skeleton));
if (!reason.isEmpty()) return;
trigger(level, player, player.position(), player.getYRot(), ctx, skeleton, false);
}

private static boolean isNight(ServerLevel level) {
long t = level.getDayTime() % 24000L;
return t >= 13000L && t < 23000L;
}

private static EncounterPolicy.PlayerState playerState(ServerLevel level, ServerPlayer player,
long now, EncounterPolicy.Skeleton skeleton) {
boolean inCombat = player.tickCount - player.getLastHurtByMobTimestamp() < 200
|| level.getEntitiesOfClass(Monster.class, player.getBoundingBox().inflate(16.0))
.stream().anyMatch(m -> m.getTarget() == player);
boolean eventNearby = EVENTS.values().stream()
.anyMatch(ev -> ev.anchor.distanceToSqr(player.position())
< EncounterPolicy.DEDUPE_RADIUS * EncounterPolicy.DEDUPE_RADIUS);
long sinceRespawn = RESPAWN_TICK.containsKey(player.getUUID())
? now - RESPAWN_TICK.get(player.getUUID()): Long.MAX_VALUE / 2;
long sinceLast = LAST_EVENT.containsKey(player.getUUID())
? now - LAST_EVENT.get(player.getUUID()): Long.MAX_VALUE / 2;
String typeKey = player.getUUID() + "|" + skeleton;
long sinceType = LAST_TYPE.containsKey(typeKey)
? now - LAST_TYPE.get(typeKey): Long.MAX_VALUE / 2;
boolean idle = now - LAST_MOVE.getOrDefault(player.getUUID(), now) > 60L * 20;
boolean fastFlying = player.isFallFlying()
|| player.getDeltaMovement().horizontalDistance() > 0.8;
return new EncounterPolicy.PlayerState(
player.isAlive(), player.isSpectator(), player.isSleeping(),
player.containerMenu!= player.inventoryMenu, fastFlying, idle, inCombat,
NpcRegistryData.get(level).encounterOptedOut(player.getUUID()),
sinceRespawn, sinceLast, sinceType, EVENTS.size(), eventNearby,
NpcRegistryData.get(level).ruleRandomEvents);
}

// -------------------------------------------------------------- context

public static EncounterPolicy.Context contextAt(ServerLevel level, ServerPlayer player, BlockPos pos) {
double nearest = nearestPlaceDist(level, pos);
boolean insideNoRandom = insideNoRandomPlace(level, pos);
boolean underground =!level.canSeeSky(pos.above()) && nearest > 56.0;
boolean nearSpawn = pos.distSqr(level.getSharedSpawnPos()) < 24.0 * 24.0;
if (player!= null && player.getRespawnPosition()!= null
&& pos.distSqr(player.getRespawnPosition()) < 16.0 * 16.0) nearSpawn = true;
return EncounterPolicy.context(nearest, insideNoRandom, underground, nearSpawn);
}

private static double nearestPlaceDist(ServerLevel level, BlockPos pos) {
double best = Double.MAX_VALUE;
String dim = level.dimension().location().toString();
for (PlaceModel.Place p: PlaceData.get(level).places()) {
if (!dim.equals(p.dimension())) continue;
double cx = (p.min().x() + p.max().x()) / 2.0;
double cz = (p.min().z() + p.max().z()) / 2.0;
best = Math.min(best, Math.hypot(pos.getX() - cx, pos.getZ() - cz));
}
return best;
}

private static boolean insideNoRandomPlace(ServerLevel level, BlockPos pos) {
String dim = level.dimension().location().toString();
for (PlaceModel.Place p: PlaceData.get(level).places()) {
if (!dim.equals(p.dimension()) ||!p.noRandomEvents()) continue;
if (pos.getX() >= p.min().x() - 2 && pos.getX() <= p.max().x() + 2
&& pos.getY() >= p.min().y() - 2 && pos.getY() <= p.max().y() + 2
&& pos.getZ() >= p.min().z() - 2 && pos.getZ() <= p.max().z() + 2) return true;
}
return false;
}

// --------------------------------------------------------------- spawn

/** 找站點：只讀地形、零方塊修改；未載入區塊不強制載入。回 null=放棄這次。 */
private static BlockPos findGround(ServerLevel level, int x, int z, int refY) {
BlockPos probe = new BlockPos(x, refY, z);
if (!level.hasChunkAt(probe)) return null;
for (int y = refY + 6; y >= refY - 8; y--) {
BlockPos ground = new BlockPos(x, y, z);
BlockState state = level.getBlockState(ground);
if (!state.isSolidRender(level, ground)) continue;
if (state.is(BlockTags.LEAVES)) continue;
if (!state.getFluidState().isEmpty()) continue;
BlockPos feet = ground.above();
BlockState feetState = level.getBlockState(feet);
BlockState headState = level.getBlockState(feet.above());
if (!feetState.getFluidState().isEmpty() ||!headState.getFluidState().isEmpty()) continue;
if (feetState.isSolidRender(level, feet) || headState.isSolidRender(level, feet.above())) continue;
return feet;
}
return null;
}

private static boolean footprintOk(ServerLevel level, BlockPos feet) {
int min = feet.getY(), max = feet.getY();
for (int[] d: new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
BlockPos g = findGround(level, feet.getX() + d[0], feet.getZ() + d[1], feet.getY());
if (g == null) return false;
min = Math.min(min, g.getY()); max = Math.max(max, g.getY());
}
return EncounterPolicy.footprintOk(min, max);
}

private static BlockPos findSpawnPoint(ServerLevel level, Vec3 from, float yaw,
EncounterPolicy.Context ctx) {
for (int attempt = 0; attempt < 12; attempt++) {
double angle = Math.toRadians(yaw + (level.random.nextDouble() * 100.0 - 50.0));
double dist = ctx == EncounterPolicy.Context.CITY
? 16.0 + level.random.nextDouble() * 10.0
: 28.0 + level.random.nextDouble() * 16.0;
int x = (int) Math.floor(from.x - Math.sin(angle) * dist);
int z = (int) Math.floor(from.z + Math.cos(angle) * dist);
BlockPos feet = findGround(level, x, z, (int) Math.floor(from.y));
if (feet == null) continue;
double actual = Math.hypot(feet.getX() + 0.5 - from.x, feet.getZ() + 0.5 - from.z);
if (!EncounterPolicy.spawnDistOk(ctx, actual)) continue;
if (insideNoRandomPlace(level, feet)) continue;
if (!level.canSeeSky(feet.above()) && ctx == EncounterPolicy.Context.WILDERNESS) continue;
if (!footprintOk(level, feet)) continue;
return feet;
}
return null;
}

private record ActorSpec(String name, String profession, String persona, String role,
int dx, int dz, boolean invitable, boolean hostile) {}

private static List<ActorSpec> cast(EncounterPolicy.Skeleton skeleton, ServerLevel level) {
EncounterLines ln = lines();
int roll = level.random.nextInt(64);
return switch (skeleton) {
case AMBUSH_RESCUE -> List.of(
new ActorSpec(ln.name(skeleton, "victim", roll), ln.profession(skeleton, "victim"),
ln.persona(skeleton, "victim"), "victim", 0, 0, true, false),
new ActorSpec(ln.name(skeleton, "robber", 0), ln.profession(skeleton, "robber"),
ln.persona(skeleton, "robber"), "robber", 2, 1, false, true),
new ActorSpec(ln.name(skeleton, "robber", 1), ln.profession(skeleton, "robber"),
ln.persona(skeleton, "robber"), "robber", -2, 1, false, true));
case ASK_OR_TRADE -> List.of(
new ActorSpec(ln.name(skeleton, "traveler", roll), ln.profession(skeleton, "traveler"),
ln.persona(skeleton, "traveler"), "traveler", 0, 0, true, false));
case DISPUTE -> List.of(
new ActorSpec(ln.name(skeleton, "vendor", roll), ln.profession(skeleton, "vendor"),
ln.persona(skeleton, "vendor"), "vendor", 0, 0, true, false),
new ActorSpec(ln.name(skeleton, "customer", roll), ln.profession(skeleton, "customer"),
ln.persona(skeleton, "customer"), "customer", 2, 0, false, false));
};
}

private static String openingLine(EncounterPolicy.Skeleton skeleton) {
return lines().opening(skeleton);
}

/**
* 觸發一場事件。force=true 為 OP 指令/自檢用，跳過冷卻與狀態守門（不跳零方塊/找點）。
* 回傳白話結果；成功時含 event id。
*/
public static String trigger(ServerLevel level, ServerPlayer owner, Vec3 from, float yaw,
EncounterPolicy.Context ctx, EncounterPolicy.Skeleton skeleton,
boolean force) {
long now = level.getGameTime();
if (!force && EVENTS.size() >= EncounterPolicy.MAX_ACTIVE_SERVER)
return "全服事件已達上限";
BlockPos feet = findSpawnPoint(level, from, yaw, ctx);
if (feet == null && force) {
// 自檢/OP 強制：退到前方近處找站點（仍零方塊、仍驗地面）
for (int d = 6; d <= 14 && feet == null; d += 2) {
double angle = Math.toRadians(yaw);
int x = (int) Math.floor(from.x - Math.sin(angle) * d);
int z = (int) Math.floor(from.z + Math.cos(angle) * d);
feet = findGround(level, x, z, (int) Math.floor(from.y));
if (feet!= null && insideNoRandomPlace(level, feet)) feet = null;
}
}
if (feet == null) return "附近找不到合適的事件站點（地形/禁刷區），這次不觸發";
Event ev = new Event();
ev.id = UUID.randomUUID().toString().substring(0, 8);
ev.skeleton = skeleton;
ev.context = ctx;
ev.anchor = Vec3.atBottomCenterOf(feet);
ev.owner = owner == null? null: owner.getUUID();
ev.startTick = now;
EVENTS.put(ev.id, ev);
float faceYaw = (float) Math.toDegrees(Math.atan2(-(from.x - ev.anchor.x), from.z - ev.anchor.z));
for (ActorSpec spec: cast(skeleton, level)) {
BlockPos spot = findGround(level, feet.getX() + spec.dx(), feet.getZ() + spec.dz(), feet.getY());
if (spot == null) spot = feet;
Vec3 pos = Vec3.atBottomCenterOf(spot);
CustomNpc npc = NpcSpawner.spawnEphemeral(level, pos, faceYaw, spec.name(),
spec.profession(), spec.persona(), level.random.nextInt(NpcSpawner.SKIN_COUNT),
ev.id, spec.role(), n -> ACTOR_EVENT.put(n.getUUID(), ev.id));
ev.actors.add(npc.getUUID());
ev.roles.put(npc.getUUID(), spec.role());
if (spec.invitable()) ev.invitable = npc.getUUID();
if ("victim".equals(spec.role())) ev.victim = npc.getUUID();
if (spec.hostile()) {
ev.hostiles.add(npc.getUUID());
npc.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD));
}
if ("traveler".equals(spec.role()) || "vendor".equals(spec.role()))
npc.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.BREAD));
}
// 伏擊演出：劫匪先堵受害者（受害者血量地板由 advance 保底，不會在玩家到場前死掉）
if (skeleton == EncounterPolicy.Skeleton.AMBUSH_RESCUE && ev.victim!= null
&& level.getEntity(ev.victim) instanceof CustomNpc victim) {
for (UUID h: ev.hostiles)
if (level.getEntity(h) instanceof CustomNpc robber) robber.setTarget(victim);
}
if (owner!= null) {
LAST_EVENT.put(owner.getUUID(), now);
LAST_TYPE.put(owner.getUUID() + "|" + skeleton, now);
RECENT.computeIfAbsent(owner.getUUID(), k -> new ArrayList<>()).add(0, skeleton);
List<EncounterPolicy.Skeleton> recent = RECENT.get(owner.getUUID());
while (recent.size() > 4) recent.remove(recent.size() - 1);
}
LOGGER.info("[MyNPC] encounter start id={} skeleton={} context={} anchor={} actors={} owner={}",
ev.id, skeleton, ctx, feet.toShortString(), ev.actors.size(),
owner == null? "console": owner.getGameProfile().getName());
return "事件已觸發 id=" + ev.id + " 類型=" + skeletonName(skeleton)
+ " 語境=" + (ctx == EncounterPolicy.Context.CITY? "城內": "野外")
+ " 位置=" + feet.toShortString();
}

public static String skeletonName(EncounterPolicy.Skeleton s) {
return switch (s) {
case AMBUSH_RESCUE -> "伏擊求救";
case ASK_OR_TRADE -> "問路或交易";
case DISPUTE -> "爭執調停";
};
}

// -------------------------------------------------------------- advance

private static List<CustomNpc> liveActors(ServerLevel level, Event ev) {
List<CustomNpc> out = new ArrayList<>();
for (UUID id: ev.actors)
if (level.getEntity(id) instanceof CustomNpc npc && npc.isAlive() &&!npc.isRemoved())
out.add(npc);
return out;
}

private static ServerPlayer ownerPlayer(ServerLevel level, Event ev) {
return ev.owner!= null && level.getEntity(ev.owner) instanceof ServerPlayer sp? sp: null;
}

private static void advance(ServerLevel level, Event ev, long now) {
List<CustomNpc> actors = liveActors(level, ev);
ServerPlayer owner = ownerPlayer(level, ev);
double dist = owner == null? 999.0: Math.sqrt(owner.distanceToSqr(ev.anchor));
// 演員全滅/全消失（死亡、區塊卸載、被清除）-> 結案回收
if (actors.isEmpty()) { finish(level, ev); return;}
// 伏擊結算：劫匪全倒=成功；受害者倒=失敗
if (!ev.resolved && ev.skeleton == EncounterPolicy.Skeleton.AMBUSH_RESCUE) {
boolean victimAlive = ev.victim!= null
&& level.getEntity(ev.victim) instanceof CustomNpc vn && vn.isAlive();
boolean anyHostileAlive = ev.hostiles.stream().anyMatch(h ->
level.getEntity(h) instanceof CustomNpc hn && hn.isAlive() &&!hn.isRemoved());
// 走遠後受害者可能只是沒載入，不等於倒下，不能算玩家見死不救
if (!victimAlive && dist > EncounterPolicy.FAR_DESPAWN_DIST) LOGGER.debug("[MyNPC] encounter victim out of sight id={}", ev.id);
else if (!victimAlive) resolve(level, ev, false, L("ambush_victim_down", "受害者倒下了……劫匪搶了東西跑了。"), 0, owner);
else if (!anyHostileAlive && ev.robbing) resolve(level, ev, false, L("ambush_rob_done", "劫匪倒下，你把錢袋收走，連受害者的那份也沒還。"), 6, owner);
else if (!anyHostileAlive) resolve(level, ev, true, L("ambush_robbers_gone", "劫匪被打跑了！受害者連聲道謝。"), 4, owner);
else stageAmbush(level, ev, now);
}
boolean effectiveResolved = ev.resolved && now >= ev.departAtTick;
long farTicks = 0;
if (dist > EncounterPolicy.FAR_DESPAWN_DIST) {
if (ev.farSinceTick < 0) ev.farSinceTick = now;
farTicks = now - ev.farSinceTick;
} else ev.farSinceTick = -1;
EncounterPolicy.Phase next = EncounterPolicy.nextPhase(ev.phase, now - ev.startTick,
dist, farTicks, effectiveResolved,
ev.departStartTick < 0? 0: now - ev.departStartTick);
if (next == EncounterPolicy.Phase.DEPARTING && ev.phase!= EncounterPolicy.Phase.DEPARTING)
ev.departStartTick = now;
ev.phase = next;
if (ev.phase == EncounterPolicy.Phase.DONE) { finish(level, ev); return;}
if (ev.phase == EncounterPolicy.Phase.ENGAGED &&!ev.engagedAnnounced &&!ev.resolved && owner!= null) {
ev.engagedAnnounced = true;
say(level, ev, openingLine(ev.skeleton));
sendOptions(owner, ev);
}
if (ev.phase == EncounterPolicy.Phase.DEPARTING) {
Vec3 away = owner == null? ev.anchor.add(56, 0, 0)
: ev.anchor.add(ev.anchor.subtract(owner.position()).normalize().scale(56));
for (CustomNpc npc: actors) {
npc.setTarget(null);
if (now % 40 == 0) npc.brainMoveTo(away.x, away.y, away.z, 1.0);
}
} else if (ev.skeleton == EncounterPolicy.Skeleton.DISPUTE && actors.size() >= 2) {
actors.get(0).getLookControl().setLookAt(actors.get(1), 30f, 30f);
actors.get(1).getLookControl().setLookAt(actors.get(0), 30f, 30f);
} else if (owner!= null && dist <= 18.0) {
for (CustomNpc npc: actors)
if (npc.getTarget() == null) npc.getLookControl().setLookAt(owner, 30f, 30f);
}
}

/** 伏擊演出保底：玩家到場前受害者不死（血量地板），劫匪圍堵不真下殺手。 */
private static void stageAmbush(ServerLevel level, Event ev, long now) {
if (ev.victim == null ||!(level.getEntity(ev.victim) instanceof CustomNpc victim)) return;
if (victim.getHealth() < 8.0F) victim.setHealth(8.0F);
if (now - ev.lastStageTick < 40) return;
ev.lastStageTick = now;
ServerPlayer owner = ownerPlayer(level, ev);
boolean ownerEngaged = owner!= null && owner.distanceToSqr(ev.anchor) <= 18.0 * 18.0;
for (UUID h: ev.hostiles) {
if (!(level.getEntity(h) instanceof CustomNpc robber) ||!robber.isAlive()) continue;
// 玩家介入後劫匪轉打玩家；未介入就圍著受害者喊話
if (ownerEngaged && robber.getTarget() == victim
&& ev.resolved == false && robber.getLastHurtByMob() == owner) {
robber.setTarget(owner);
} else if (robber.getTarget() == null) {
robber.setTarget(victim);
}
}
if (victim.distanceToSqr(ev.anchor) > 36.0) victim.brainMoveTo(ev.anchor.x, ev.anchor.y, ev.anchor.z, 0.8);
}

private static void finish(ServerLevel level, Event ev) {
for (UUID id: ev.actors) {
ACTOR_EVENT.remove(id);
if (level.getEntity(id) instanceof CustomNpc npc && npc.isEphemeral()) npc.discard();
}
ev.phase = EncounterPolicy.Phase.DONE;
LOGGER.info("[MyNPC] encounter finish id={} skeleton={} resolved={} success={}",
ev.id, ev.skeleton, ev.resolved, ev.success);
}

public static int clearAll(ServerLevel level) {
int n = EVENTS.size();
for (Event ev: new ArrayList<>(EVENTS.values())) finish(level, ev);
EVENTS.clear();
return n;
}

// ------------------------------------------------------------ interact

private static void say(ServerLevel level, Event ev, String line) {
for (ServerPlayer p: level.players())
if (p.distanceToSqr(ev.anchor) <= 32.0 * 32.0)
p.sendSystemMessage(Component.literal("" + line));
}

private record Option(String id, String label) {}

private static List<Option> options(Event ev) {
List<Option> out = new ArrayList<>();
if (!ev.resolved) {
switch (ev.skeleton) {
case AMBUSH_RESCUE -> {
out.add(new Option("help", lines().option("help", "拔刀相助")));
out.add(new Option("pay", lines().option("pay", "給 3 綠寶石打發劫匪")));
out.add(new Option("rob", lines().option("rob", "反搶劫匪（拿得多，但會傳出去）")));
out.add(new Option("ignore", lines().option("ignore", "漠視離開")));
}
case ASK_OR_TRADE -> {
out.add(new Option("guide", lines().option("guide", "指路給他")));
out.add(new Option("buy", lines().option("buy", "花 2 綠寶石買乾糧")));
out.add(new Option("refuse", lines().option("refuse", "拒絕，繼續趕路")));
}
case DISPUTE -> {
out.add(new Option("mediate", lines().option("mediate", "出面調停")));
out.add(new Option("side_vendor", lines().option("side_vendor", "幫攤販說話")));
out.add(new Option("side_customer", lines().option("side_customer", "幫顧客說話")));
out.add(new Option("ignore", lines().option("ignore", "漠視離開")));
}
}
} else if (ev.success && ev.invitable!= null
&& ACTOR_EVENT.containsKey(ev.invitable)) {
out.add(new Option("invite", lines().option("invite", "邀請他留下來成為具名居民（需 OP）")));
out.add(new Option("farewell", lines().option("farewell", "道別，讓他離開")));
}
return out;
}

private static void sendOptions(ServerPlayer player, Event ev) {
player.sendSystemMessage(Component.literal(
"右鍵他們或點下面選項："));
for (Option o: options(ev)) {
Component line = Component.literal(" ▸ " + o.label())
.withStyle(st -> st.withClickEvent(new ClickEvent(
ClickEvent.Action.RUN_COMMAND,
"/mynpc encounter choose " + ev.id + " " + o.id()))
.withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
Component.literal("點選：" + o.label()))));
player.sendSystemMessage(line);
}
}

/** 右鍵臨時 NPC：顯示選項（零 LLM）。 */
public static void interact(ServerPlayer player, CustomNpc npc) {
Event ev = EVENTS.get(npc.getEncounterId());
if (ev == null ||!ACTOR_EVENT.containsKey(npc.getUUID())) {
player.sendSystemMessage(Component.literal("他只是路過的人，沒什麼好聊的。"));
return;
}
ev.engagedAnnounced = true;
say(player.serverLevel(), ev, openingLine(ev.skeleton));
sendOptions(player, ev);
}

private static void resolve(ServerLevel level, Event ev, boolean success, String line,
int wantedEmeralds, ServerPlayer player) {
if (ev.resolved) return;
ev.resolved = true;
ev.success = success;
// 事情了結就收手：付了錢或走開後，劫匪不該繼續打受害者
for (UUID h: ev.hostiles) if (level.getEntity(h) instanceof CustomNpc robber) robber.setTarget(null);
// 解決後留 60 秒邀請/道別窗口；漠視類由 choose 縮短
ev.departAtTick = level.getGameTime() + 60L * 20;
say(level, ev, line);
if (player!= null && wantedEmeralds > 0 &&!ev.rewarded) {
long day = level.getDayTime() / 24000L;
int[] daily = NpcRegistryData.get(level).encounterDaily(player.getUUID(), day);
int give = EncounterPolicy.rewardEmeralds(wantedEmeralds, daily[1], daily[0]);
if (give > 0) {
Wallet.give(player, Items.EMERALD, give);
NpcRegistryData.get(level).addEncounterReward(player.getUUID(), day, give);
ev.rewarded = true;
player.sendSystemMessage(Component.literal(L("reward_given", "獲得謝禮 {count} 綠寶石。").replace("{count}", String.valueOf(give))));
} else {
player.sendSystemMessage(Component.literal(L("reward_capped", "今日謝禮已達上限，對方改以道謝代替。")));
}
}
if (player!= null) spreadWord(level, ev, success, player);
if (player!= null && success) sendOptions(player, ev);
LOGGER.info("[MyNPC] encounter resolve id={} success={} line={}", ev.id, success, line);
}

/** 幫了路人、或眼看有人被搶卻走開，都會被居民傳開；其他結局沒什麼好說的。 */
private static void spreadWord(ServerLevel level, Event ev, boolean success, ServerPlayer player) {
UUID about = ev.victim!= null? ev.victim: ev.invitable!= null? ev.invitable
: ev.actors.stream().findFirst().orElse(null);
if (about == null ||!(level.getEntity(about) instanceof CustomNpc actor) ||!actor.isAlive()) return;
String name = actor.getNpcName();
if (!success) {
if (ev.skeleton == EncounterPolicy.Skeleton.AMBUSH_RESCUE)
RelationService.recordEvent(level, "encounter-ignore", -1, player.getUUID(), actor, 2, ev.robbing
? L("gossip_robbed", "玩家趁亂把{name}的錢也拿走了").replace("{name}", name)
: L("gossip_ignored", "玩家看到{name}被搶卻走開了").replace("{name}", name));
return;
}
RelationService.recordEvent(level, "encounter-help", 1, player.getUUID(), actor, 2, (switch (ev.skeleton) {
case AMBUSH_RESCUE -> L("gossip_rescued", "玩家從劫匪手上救了{name}");
case ASK_OR_TRADE -> L("gossip_guided", "玩家幫了路過的{name}");
case DISPUTE -> L("gossip_mediated", "玩家幫{name}擺平了一場爭執");
}).replace("{name}", name));
}

/** 玩家點選項（指令入口已驗證玩家身分；這裡再驗事件/距離/狀態）。 */
public static String choose(ServerPlayer player, String eventId, String option) {
Event ev = EVENTS.get(eventId);
if (ev == null) return "這場事件已經結束了。";
if (player.distanceToSqr(ev.anchor) > 32.0 * 32.0) return "你離事件太遠了，靠近一點再選。";
return chooseInternal(player.serverLevel(), ev, option, player, player.hasPermissions(2));
}

static String chooseInternal(ServerLevel level, Event ev, String option,
ServerPlayer player, boolean isOp) {
switch (option) {
case "invite" -> { return promote(level, ev, player, isOp);}
case "farewell" -> {
if (!ev.resolved) return "事件還沒處理完。";
ev.departAtTick = Math.min(ev.departAtTick, level.getGameTime() + 5L * 20);
return "你向他道別，他點點頭準備離開。";
}
default -> {}
}
if (ev.resolved) return "這場事件已經處理完了。";
switch (ev.skeleton) {
case AMBUSH_RESCUE -> {
switch (option) {
case "help", "rob" -> {
if (player!= null)
for (UUID h: ev.hostiles)
if (level.getEntity(h) instanceof CustomNpc robber)
robber.setTarget(player);
say(level, ev, L("ambush_help", "劫匪轉向你：「想多管閒事？」打跑他們！"));
ev.robbing = "rob".equals(option);
return L("ambush_help_return", "劫匪盯上你了——打跑或打倒他們即可解決。");
}
case "pay" -> {
if (player!= null &&!Wallet.take(player, Items.EMERALD, 3))
return L("ambush_pay_no_money", "你身上沒有 3 顆綠寶石。");
resolve(level, ev, true, L("ambush_pay_done", "劫匪拿了錢罵罵咧咧地走了，受害者鬆了一口氣。"), 0, player);
return L("ambush_pay_return", "已給 3 綠寶石打發劫匪。");
}
case "ignore" -> {
resolve(level, ev, false, L("ambush_ignore", "你裝作沒看見，繼續趕路。"), 0, player);
ev.departAtTick = level.getGameTime() + 5L * 20;
return L("ambush_ignore_return", "你漠視離開。");
}
default -> { return "這個選項不屬於這場事件。";}
}
}
case ASK_OR_TRADE -> {
switch (option) {
case "guide" -> {
resolve(level, ev, true, L("ask_guide", "旅人聽懂了方向，塞給你一點謝禮。"), 2, player);
return L("ask_guide_return", "你指了路。");
}
case "buy" -> {
if (player!= null &&!Wallet.take(player, Items.EMERALD, 2))
return L("ask_buy_no_money", "你身上沒有 2 顆綠寶石。");
if (player!= null) Wallet.give(player, Items.BREAD, 3);
resolve(level, ev, true, L("ask_buy_done", "你買下乾糧，旅人有盤纏繼續趕路了。"), 0, player);
return L("ask_buy_return", "買到 3 個麵包。");
}
case "refuse" -> {
resolve(level, ev, false, L("ask_refuse", "旅人嘆了口氣，繼續找路。"), 0, player);
ev.departAtTick = level.getGameTime() + 5L * 20;
return L("ask_refuse_return", "你拒絕了。");
}
default -> { return "這個選項不屬於這場事件。";}
}
}
case DISPUTE -> {
switch (option) {
case "mediate" -> {
resolve(level, ev, true, L("dispute_mediate", "你把帳算清楚，雙方都服氣，還謝謝你調停。"), 2, player);
return L("dispute_mediate_return", "調停成功。");
}
case "side_vendor" -> {
resolve(level, ev, true, L("dispute_side_vendor", "攤販佔了上風，顧客悻悻離開。攤販道了謝。"), 1, player);
return L("dispute_side_vendor_return", "你幫了攤販。");
}
case "side_customer" -> {
resolve(level, ev, true, L("dispute_side_customer", "攤販認賠退錢，顧客謝謝你仗義執言。"), 1, player);
return L("dispute_side_customer_return", "你幫了顧客。");
}
case "ignore" -> {
resolve(level, ev, false, L("dispute_ignore", "吵架聲在你身後漸漸遠去。"), 0, player);
ev.departAtTick = level.getGameTime() + 5L * 20;
return L("dispute_ignore_return", "你漠視離開。");
}
default -> { return "這個選項不屬於這場事件。";}
}
}
}
return "未知選項。";
}

/** 升格具名：翻轉 ephemeral、進名冊、寫一行年表；其餘演員離場。 */
private static String promote(ServerLevel level, Event ev, ServerPlayer player, boolean isOp) {
boolean invitable = ev.invitable!= null && ACTOR_EVENT.containsKey(ev.invitable);
boolean already = ev.invitable!= null
&& level.getEntity(ev.invitable) instanceof CustomNpc n &&!n.isEphemeral();
String block = EncounterPolicy.promoteBlockReason(ev.resolved && ev.success,
invitable, isOp, already);
if (!block.isEmpty()) return block;
if (!(level.getEntity(ev.invitable) instanceof CustomNpc npc))
return "他已經離開了，邀請不到。";
ACTOR_EVENT.remove(npc.getUUID());
ev.actors.remove(npc.getUUID());
npc.promoteToNamed();
npc.setBehavior(CustomNpc.Behavior.SCHEDULE, null);
npc.setTarget(null);
RelationService.onSpawn(level, npc, true);
long day = level.getDayTime() / 24000L;
NpcRegistryData.get(level).addHistory(day, "encounter",
npc.getNpcName() + "在隨機事件中被邀請，成為具名居民");
ev.departAtTick = Math.min(ev.departAtTick, level.getGameTime() + 5L * 20);
LOGGER.info("[MyNPC] encounter promote id={} npc={} uuid={}",
ev.id, npc.getNpcName(), npc.getUUID());
return npc.getNpcName() + " 答應留下來了！他現在是具名居民，會正常存檔、進名冊，"
+ "之後可用魔杖派他上班或 Shift+右鍵編輯。";
}

// --------------------------------------------------------------- status

public static String status(ServerLevel level, ServerPlayer player) {
StringBuilder sb = new StringBuilder("[MyNPC] 隨機事件：世界開關=")
.append(NpcRegistryData.get(level).ruleRandomEvents? "開": "關")
.append(" 台詞包=").append(linesPackId().isBlank() ? "預設" : linesPackId())
.append(" 進行中=").append(EVENTS.size()).append("/").append(EncounterPolicy.MAX_ACTIVE_SERVER);
if (player!= null) {
long now = level.getGameTime();
long since = LAST_EVENT.containsKey(player.getUUID())
? now - LAST_EVENT.get(player.getUUID()): Long.MAX_VALUE / 2;
long remain = Math.max(0, EncounterPolicy.PLAYER_COOLDOWN_TICKS - since);
sb.append(" 你的開關=").append(NpcRegistryData.get(level)
.encounterOptedOut(player.getUUID())? "關": "開")
.append(" 冷卻剩餘約").append(remain / 1200).append("分鐘");
}
for (Event ev: EVENTS.values())
sb.append("\n id=").append(ev.id).append(" ").append(skeletonName(ev.skeleton))
.append(" ").append(ev.context == EncounterPolicy.Context.CITY? "城內": "野外")
.append(" phase=").append(ev.phase).append(" resolved=").append(ev.resolved)
.append(" actors=").append(ev.actors.size());
return sb.toString();
}

// ------------------------------------------------------------ self test

/**
* slice3test 核心：console 可跑。依序觸發 3 骨架、驗 ephemeral 不存檔不進名冊、
* 零方塊（hash 前後一致）、選項解決、升格具名進名冊、冷卻政策、清理。
* 回傳單行結果字串，欄位全 true 才算過。
*/
public static String selfTest(ServerLevel level, Vec3 from, float yaw) {
clearAll(level);
BlockPos center = BlockPos.containing(from);
long hashBefore = blockHash(level, center);
boolean[] ok = new boolean[8];
StringBuilder detail = new StringBuilder();
// 1) 三骨架依序觸發+解決
EncounterPolicy.Skeleton[] skeletons = {
EncounterPolicy.Skeleton.ASK_OR_TRADE,
EncounterPolicy.Skeleton.DISPUTE,
EncounterPolicy.Skeleton.AMBUSH_RESCUE};
String[] solveOption = {"guide", "mediate", "pay"};
Event lastEv = null;
for (int i = 0; i < skeletons.length; i++) {
String r = trigger(level, null, from, yaw,
i == 1? EncounterPolicy.Context.CITY: EncounterPolicy.Context.WILDERNESS,
skeletons[i], true);
Event ev = EVENTS.values().stream().reduce((a, b) -> b).orElse(null);
if (ev == null) { detail.append(" spawnFail").append(i).append("=").append(r); continue;}
lastEv = ev;
List<CustomNpc> actors = liveActors(level, ev);
boolean ephemeralOk =!actors.isEmpty() && actors.stream().allMatch(n ->
n.isEphemeral() &&!n.shouldBeSaved() &&!n.isPersistenceRequired()
&& NpcRegistryData.get(level).entry(n.getUUID().toString()) == null);
if (i == 0) ok[0] = ephemeralOk;
else ok[0] = ok[0] && ephemeralOk;
String chooseMsg = chooseInternal(level, ev, solveOption[i], null, true);
if (!ev.resolved) detail.append(" resolveFail").append(i).append("=").append(chooseMsg);
if (i < 2) { finish(level, ev); EVENTS.remove(ev.id);}
}
ok[1] = lastEv!= null && lastEv.resolved && lastEv.success;
// 2) 升格具名（最後一場受害者）
boolean promoteOk = false;
UUID promotedId = null;
if (lastEv!= null) {
String msg = chooseInternal(level, lastEv, "invite", null, true);
promotedId = lastEv.invitable;
if (promotedId!= null && level.getEntity(promotedId) instanceof CustomNpc npc) {
promoteOk =!npc.isEphemeral() && npc.shouldBeSaved()
&& NpcRegistryData.get(level).entry(promotedId.toString())!= null;
}
detail.append(" promoteMsg=").append(msg.length() > 20? msg.substring(0, 20): msg);
finish(level, lastEv); EVENTS.remove(lastEv.id);
}
ok[2] = promoteOk;
// 升格者清理（自檢不留人；名冊標 gone 保留紀錄）
if (promotedId!= null && level.getEntity(promotedId) instanceof CustomNpc npc) {
RelationService.onNpcGone(level, npc);
npc.discard();
}
// 3) 零方塊
ok[3] = blockHash(level, center) == hashBefore;
// 4) 冷卻/守門政策
var cooling = new EncounterPolicy.PlayerState(true, false, false, false, false, false,
false, false, Long.MAX_VALUE / 2, 0, Long.MAX_VALUE / 2, 0, false, true);
ok[4] =!EncounterPolicy.blockReason(cooling).isEmpty();
// 5) 語境判定：禁刷場所內擋、場所附近城內、遠處野外
ok[5] = EncounterPolicy.context(10, true, false, false) == EncounterPolicy.Context.BLOCKED
&& EncounterPolicy.context(10, false, false, false) == EncounterPolicy.Context.CITY
&& EncounterPolicy.context(500, false, false, false) == EncounterPolicy.Context.WILDERNESS;
// 6) 獎勵每日上限
ok[6] = EncounterPolicy.rewardEmeralds(4, 0, 0) == 4
&& EncounterPolicy.rewardEmeralds(4, 0, EncounterPolicy.DAILY_REWARDED_EVENTS) == 0;
// 7) 清理後無殘留事件/actor 登記
ok[7] = EVENTS.isEmpty() && ACTOR_EVENT.isEmpty();
return "[MyNPC] slice3test ephemeralOk=" + ok[0] + " resolveOk=" + ok[1]
+ " promoteOk=" + ok[2] + " zeroBlocksOk=" + ok[3]
+ " cooldownOk=" + ok[4] + " contextOk=" + ok[5]
+ " rewardCapOk=" + ok[6] + " cleanupOk=" + ok[7] + detail;
}

private static long blockHash(ServerLevel level, BlockPos center) {
long hash = 0;
for (BlockPos pos: BlockPos.betweenClosed(center.offset(-24, -4, -24), center.offset(24, 8, 24))) {
if (!level.hasChunkAt(pos)) continue;
hash = hash * 31 + level.getBlockState(pos).hashCode();
}
return hash;
}
}
