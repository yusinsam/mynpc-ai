package com.example.mynpc.platform.place;

import com.example.mynpc.core.PlaceModel;
import com.example.mynpc.core.WandMode;
import com.example.mynpc.platform.entity.CustomNpc;
import com.example.mynpc.platform.network.PlacePayloads;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** alpha1.5 魔杖編輯服務（Server 權威）：5 模式、先選 NPC 再編輯。
* 統一極性：左鍵 L＝主要/設定、右鍵 R＝次要/移除（與 alpha1.3 右鍵設站位相反）。
* 裝備穿脫不在世界點擊做，只在編輯視窗裝備分頁（防扒裝）。
* 草稿狀態只放 Server session；Undo 堆疊每人上限 20。所有入口重驗 OP2。 */
public final class WandService {
private WandService() {}
private record Undo(String label, Runnable apply) {}
private static final class Session {
WandMode mode = WandMode.INSPECT;
/** 玩家還沒自己選過模式：世界裡一間店都沒有時直接從圈房子開始。 */
boolean fresh = true;
UUID selectedNpc;
String selectedName = "";
String activePlaceId = "";
String activePlaceName = "";
final Deque<Undo> undo = new ArrayDeque<>();
}
private static final Map<UUID, Session> SESSIONS = new HashMap<>();
/** RightClickBlock 事件與 PlaceWandItem.useOn 可能同一 tick 都觸發，去重只跑一次。 */
private static final Map<UUID, String> LAST_RIGHT = new HashMap<>();
/** 登出清 session（選取/模式/Undo/activePlace 全清）。 */
public static void clearSession(UUID player) {
SESSIONS.remove(player);
LAST_RIGHT.remove(player);
PlaceService.clearPlayerSession(player);
}
/** 刪店後清各 session 的 activePlace，不留幽靈店面。 */
public static void onPlaceDeleted(String placeId) {
for (Session s : SESSIONS.values())
if (placeId.equals(s.activePlaceId)) { s.activePlaceId = ""; s.activePlaceName = ""; }
}
private static Session session(UUID player) {
return SESSIONS.computeIfAbsent(player, k -> new Session());
}
public static WandMode modeOf(UUID player) { return session(player).mode;}
private static void pushUndo(ServerPlayer p, String label, Runnable apply) {
Session s = session(p.getUUID());
s.undo.push(new Undo(label, apply));
while (s.undo.size() > 20) s.undo.removeLast();
}
public static void undo(ServerPlayer p) {
if (!op(p)) return;
Session s = session(p.getUUID());
if (s.undo.isEmpty()) { msg(p, "沒有可以復原的魔杖操作"); return;}
Undo u = s.undo.pop();
u.apply().run();
msg(p, "已復原：" + u.label());
sendRouteNodes(p);
}

private static boolean op(ServerPlayer p) {
if (p.hasPermissions(2)) return true;
p.sendSystemMessage(Component.literal("需要管理員權限（單人請先開作弊）"));
return false;
}
/** 左右鍵指到的東西由 Client 送來（看得多遠就指得多遠），對象、距離在這裡重驗。 */
public static final double REACH = 64.0D;
public static void click(ServerPlayer p, JsonObject o) {
if (!WandEvents.holdingWand(p) || !op(p)) return;
boolean left = o.get("left").getAsBoolean(), shift = o.get("shift").getAsBoolean();
if (o.has("npc")) {
if (p.serverLevel().getEntity(o.get("npc").getAsInt()) instanceof CustomNpc npc && npc.distanceTo(p) <= REACH + 8) {
if (left) leftClickNpc(p, npc); else rightClickNpc(p, npc, shift);
}
return;
}
BlockPos pos = new BlockPos(o.get("x").getAsInt(), o.get("y").getAsInt(), o.get("z").getAsInt());
if (!p.serverLevel().isLoaded(pos) || pos.getCenter().distanceTo(p.getEyePosition()) > REACH + 8) {
msg(p, "太遠了，走近一點再點"); return;
}
if (left) leftClickBlock(p, pos, shift);
else rightClickBlock(p, pos, shift, net.minecraft.core.Direction.from3DDataValue(o.get("side").getAsInt()));
}
/** 魔杖沒指到方塊、但準星穿過圈好的框；或從選單按「繼續認領」。 */
public static void openClaim(ServerPlayer p) {
if (!op(p)) return;
String text = ClaimService.openClaim(p);
if (text.isEmpty()) sendState(p);
else if (WandEvents.holdingWand(p)) msg(p, text);
else p.sendSystemMessage(Component.literal(text));
}
public static void push(ServerPlayer p, int face, int by) {
if (WandEvents.holdingWand(p) && op(p)) msg(p, ClaimService.push(p, face, by));
}
public static void clearClaim(ServerPlayer p) {
if (!op(p)) return;
PlaceService.clearClaim(p.getUUID());
msg(p, "圈到一半的範圍清掉了（已存的店面不受影響）");
}
/** 存成店面了：框不用再留著，改畫成已認領的樣子。 */
public static void claimed(ServerPlayer p, PlaceModel.Place place) {
PlaceService.clearClaim(p.getUUID());
msg(p, "「" + place.name() + "」認領好了，對著它按右鍵就能回來管理");
}
/** 換維度：圈到一半的作廢，附近的店面重抓。 */
static void onDimensionChanged(ServerPlayer p) {
PlaceService.clearClaim(p.getUUID());
if (WandEvents.holdingWand(p) && p.hasPermissions(2)) sendState(p);
}
public static void sendState(ServerPlayer p) { sendState(p, ""); }
private static void sendState(ServerPlayer p, String text) {
Session s = session(p.getUUID());
if (s.fresh && PlaceData.get(p.serverLevel()).places().isEmpty()) s.mode = WandMode.PLACE;
s.fresh = false;
// 選取人走遠/區塊未載入/換維度不清除：保留 uuid＋快取名，走回來還能用；
// 在附近時刷新顯示（改名/換職位不殘留舊名）
if (s.selectedNpc != null) {
var e = p.serverLevel().getEntity(s.selectedNpc);
if (e instanceof CustomNpc npc)
s.selectedName = npc.roleDisplayName().isBlank() ? npc.getNpcName()
        : npc.getNpcName() + "・" + npc.roleDisplayName();
}
JsonObject o = new JsonObject();
o.addProperty("mode", s.mode.name());
o.addProperty("label", s.mode.label);
o.addProperty("selected", s.selectedName);
o.addProperty("place", s.activePlaceName);
o.addProperty("hud", s.mode.hudLine(s.selectedName, s.activePlaceName));
o.addProperty("msg", text);
PlaceService.cornerIn(p.getUUID(), p.serverLevel().dimension().location().toString()).ifPresent(c ->
o.add("corner", ClaimService.array(new com.example.mynpc.core.ClaimBox(c.getX(), c.getY(), c.getZ(), c.getX(), c.getY(), c.getZ()))));
ClaimService.draft(p).ifPresent(b -> o.add("draft", ClaimService.array(b)));
o.add("places", ClaimService.nearby(p));
PacketDistributor.sendToPlayer(p, new PlacePayloads.Result("wand", o.toString()));
}
/** 回報走魔杖自己的提示框，不洗聊天欄。 */
private static void msg(ServerPlayer p, String text) { sendState(p, text); }
public static void cycle(ServerPlayer p, int dir) {
if (!op(p)) return;
Session s = session(p.getUUID());
boolean cancelled = PlaceService.cancelStandMode(p.getUUID()); // 切模式取消站位指定
s.mode = s.mode.cycle(dir);
s.fresh = false;
if (!s.mode.keepsSelection()) { s.selectedNpc = null; s.selectedName = ""; }
msg(p, cancelled ? "站位指定取消了（切了模式）" : "");
sendRouteNodes(p);
}
public static void setMode(ServerPlayer p, String name) {
if (!op(p)) return;
Session s = session(p.getUUID());
WandMode next = WandMode.fromName(name);
boolean cancelled = next != s.mode && PlaceService.cancelStandMode(p.getUUID());
s.mode = next;
s.fresh = false;
if (!s.mode.keepsSelection()) { s.selectedNpc = null; s.selectedName = ""; }
msg(p, cancelled ? "站位指定取消了（切了模式）" : "");
sendRouteNodes(p);
}
/** alpha1.14 成員表點站位：選取對象同步成該成員（無成員清選取），HUD 不殘留舊人。 */
public static void syncStandTarget(ServerPlayer p, String placeId, String placeName, String npcUuid) {
Session s = session(p.getUUID());
s.mode = WandMode.SPOT;
s.fresh = false;
s.activePlaceId = placeId == null ? "" : placeId;
s.activePlaceName = placeName == null ? "" : placeName;
try {
if (npcUuid != null && !npcUuid.isBlank()) {
UUID target = UUID.fromString(npcUuid.strip());
if (!target.equals(s.selectedNpc)) s.selectedName = "";
s.selectedNpc = target; // 人不在附近也保留 uuid，不清選取
var e = p.serverLevel().getEntity(target);
if (e instanceof CustomNpc npc)
s.selectedName = npc.roleDisplayName().isBlank() ? npc.getNpcName()
        : npc.getNpcName() + "・" + npc.roleDisplayName();
} else { s.selectedNpc = null; s.selectedName = ""; }
} catch (Exception ignored) { s.selectedNpc = null; s.selectedName = ""; }
sendState(p);
}
private static CustomNpc selected(ServerPlayer p) {
Session s = session(p.getUUID());
if (s.selectedNpc == null) return null;
var e = p.serverLevel().getEntity(s.selectedNpc);
return e instanceof CustomNpc npc? npc: null;
}
private static String noSelectedMsg(ServerPlayer p, String how) {
Session s = session(p.getUUID());
if (s.selectedNpc != null)
return "選取的「" + (s.selectedName.isBlank() ? "那位 NPC" : s.selectedName)
+ "」不在附近（走遠了/未載入），走近一點再" + how + "；選取還留著不用重選";
return how;
}
private static void select(ServerPlayer p, CustomNpc npc) {
Session s = session(p.getUUID());
s.selectedNpc = npc.getUUID();
s.selectedName = npc.roleDisplayName().isBlank() ? npc.getNpcName()
                : npc.getNpcName() + "・" + npc.roleDisplayName();
msg(p, "已選取「" + npc.getNpcName() + "」。Ctrl+滾輪換到「設站位」就能幫他點站位或巡邏點");
sendRouteNodes(p);
}
public static void sendRouteNodes(ServerPlayer p) {
JsonArray arr = new JsonArray();
CustomNpc npc = selected(p);
if (npc!= null && (session(p.getUUID()).mode == WandMode.ROUTE || session(p.getUUID()).mode == WandMode.SPOT)) {
for (BlockPos pos: npc.getRoutePoints()) {
JsonObject o = new JsonObject();
o.addProperty("x", pos.getX()); o.addProperty("y", pos.getY());
o.addProperty("z", pos.getZ());
arr.add(o);
}
}
PacketDistributor.sendToPlayer(p,
new PlacePayloads.Result("route_nodes", arr.toString()));
}
private static void selectionFx(ServerPlayer p, String json) {
PacketDistributor.sendToPlayer(p, new PlacePayloads.Result("selection", json));
}

/** 左鍵方塊＝主要/設定（事件已取消破壞）。站位指定進行中也走左鍵設定。 */
public static void leftClickBlock(ServerPlayer p, BlockPos pos, boolean shift) {
if (!op(p)) return;
Session s = session(p.getUUID());
if (PlaceService.inStandMode(p.getUUID())) {
String placeId = PlaceService.standModePlaceId(p.getUUID());
String text = PlaceService.wandClick(p, pos);
if (text.startsWith("站位設好了")) {
selectionFx(p, "{\"mode\":\"stand\",\"x\":" + pos.getX()
+ ",\"y\":" + (pos.getY() + 1) + ",\"z\":" + pos.getZ() + "}");
// alpha1.8：點完自動彈回原場所頁，帶 Server 最新快照回填站位
ClaimService.openPage(p, placeId, text);
}
msg(p, text);
return;
}
switch (s.mode.actionFor(WandMode.Target.BLOCK, true, shift)) {
case "corner1" -> msg(p, PlaceService.wandCorner1(p, pos));
case "radius" -> msg(p, PlaceService.wandRadius(p, pos));
case "set_spot" -> {
CustomNpc npc = selected(p);
if (npc == null) { msg(p, noSelectedMsg(p,
"先左鍵點一個人選他，再左鍵點地板設站位")); return;}
BlockPos feet = pos.above();
if (!PlaceService.isFlatStand(p.serverLevel(), feet)
&& PlaceService.isFlatStand(p.serverLevel(), pos)) feet = pos;
if (!PlaceService.isFlatStand(p.serverLevel(), feet)) {
msg(p, "這格站不穩（要平坦地板、頭頂兩格空），換一格點"); return;
}
if (npc.getRoutePoints().size() >= 2) {
msg(p, npc.getNpcName() + " 有巡邏路線，路線優先於站位，先清路線再設站位"); return;
}
if (!npc.getPlaceId().isBlank()) {
var pl = PlaceData.get(p.serverLevel()).place(npc.getPlaceId());
if (pl != null && !pl.contains(new com.example.mynpc.core.PlaceModel.Pos(
feet.getX(), feet.getY(), feet.getZ()))) {
msg(p, "這格不在「" + pl.name() + "」範圍內，站位要點在店裡"); return;
}
}
BlockPos oldStall = npc.getStallPos(), oldWork = npc.getWorkSpotPos(),
oldPost = npc.getPostPos();
String oldName = npc.getStallName();
float oldYaw = npc.getStallYaw();
BlockPos oldPrimary = PlaceService.primaryStand(npc);
// 綁店成員同步手動槽位（rebalance 不洗掉）；沒綁店只設個人站位
boolean synced = PlaceService.syncManualStandForNpc(p.serverLevel(), npc, feet);
if (!synced) {
switch (npc.getPlaceRole()) {
case "WORKER" -> npc.setWorkSpot(feet);
case "NIGHT_WATCH" -> npc.setPost(feet);
default -> npc.setStall(feet, npc.getStallName(), Float.NaN);
}
}
pushUndo(p, npc.getNpcName() + " 站位", () -> {
if (oldPrimary == null) PlaceService.clearManualStandForNpc(p.serverLevel(), npc);
else PlaceService.syncManualStandForNpc(p.serverLevel(), npc, oldPrimary);
if (oldStall == null) npc.clearStall(); else npc.setStall(oldStall, oldName, oldYaw);
npc.setWorkSpot(oldWork); npc.setPost(oldPost);
});
selectionFx(p, "{\"mode\":\"stand\",\"x\":" + feet.getX()
+ ",\"y\":" + feet.getY() + ",\"z\":" + feet.getZ() + "}");
msg(p, npc.getNpcName() + " 站位設在 " + feet.toShortString() + "（右鍵移除）");
}
case "route_add" -> {
CustomNpc npc = selected(p);
if (npc == null) { msg(p, noSelectedMsg(p,
"先左鍵點一個人選他，再點地板加巡邏點")); return;}
BlockPos feet = pos.above();
if (!PlaceService.isFlatStand(p.serverLevel(), feet)
&& PlaceService.isFlatStand(p.serverLevel(), pos)) feet = pos;
if (!PlaceService.isFlatStand(p.serverLevel(), feet)) {
msg(p, "這格站不穩（巡邏點要平坦地板、頭頂兩格空），換一格點"); return;
}
List<BlockPos> before = npc.getRoutePoints();
int beforeIndex = npc.getRouteIndex();
String err = npc.addRoutePoint(feet);
if (!err.isEmpty()) { msg(p, err); return;}
pushUndo(p, npc.getNpcName() + " 路線加節點",
() -> restoreRoute(npc, before, beforeIndex));
msg(p, npc.getNpcName() + " 路線第 " + npc.getRoutePoints().size()
+ " 個巡邏點（右鍵點它移除）");
sendRouteNodes(p);
}
case "pick_place" -> {
PlaceModel.Place pl = PlaceService.placeAt(p.serverLevel(), pos);
if (pl == null) { msg(p, "這裡還沒認領，先換到「圈房子」把它存成店面"); return;}
s.activePlaceId = pl.id();
s.activePlaceName = pl.name();
msg(p, "綁定店面：「" + pl.name() + "」，左鍵 NPC 派他入店");
}
default -> msg(p, "看狀態：左鍵點人選他、右鍵點人編輯；要認領房子按 Ctrl+滾輪換到「圈房子」");
}
}

/** 右鍵方塊＝次要/移除。 */
public static void rightClickBlock(ServerPlayer p, BlockPos pos, boolean shift) {
rightClickBlock(p, pos, shift, net.minecraft.core.Direction.UP);
}
private static void rightClickBlock(ServerPlayer p, BlockPos pos, boolean shift, net.minecraft.core.Direction side) {
if (!op(p)) return;
// RightClickBlock 事件與 useOn 同 tick 重複觸發只跑一次
String dedupe = p.serverLevel().getGameTime() + "@" + pos.asLong() + (shift ? "S" : "");
if (dedupe.equals(LAST_RIGHT.put(p.getUUID(), dedupe))) return;
Session s = session(p.getUUID());
if (PlaceService.inStandMode(p.getUUID())) {
PlaceService.cancelStandMode(p.getUUID());
msg(p, "站位指定取消了（右鍵取消；要設站位回店面頁重新點）");
return;
}
String action = s.mode.actionFor(WandMode.Target.BLOCK, false, shift);
// 設站位也能加巡邏點，所以右鍵點在巡邏點上就是移除那一點
if ("clear_spot".equals(action) && selected(p) instanceof CustomNpc n
&& (n.getRoutePoints().contains(pos) || n.getRoutePoints().contains(pos.above()))) action = "route_remove";
switch (action) {
case "corner2" -> {
msg(p, ClaimService.rightClick(p, pos, side));
}
case "clear_spot" -> {
CustomNpc npc = selected(p);
if (npc == null) { msg(p, noSelectedMsg(p, "先左鍵點一個人選他")); return;}
BlockPos oldStall = npc.getStallPos(), oldWork = npc.getWorkSpotPos(),
oldPost = npc.getPostPos();
String oldName = npc.getStallName();
float oldYaw = npc.getStallYaw();
BlockPos oldPrimary = PlaceService.primaryStand(npc);
PlaceService.clearManualStandForNpc(p.serverLevel(), npc); // 手動槽同步清，rebalance 不復活
npc.setWorkSpot(null); npc.setPost(null); npc.clearStall();
pushUndo(p, npc.getNpcName() + " 移除站位", () -> {
if (oldPrimary != null)
PlaceService.syncManualStandForNpc(p.serverLevel(), npc, oldPrimary);
if (oldStall!= null) npc.setStall(oldStall, oldName, oldYaw);
npc.setWorkSpot(oldWork); npc.setPost(oldPost);
});
msg(p, npc.getNpcName() + " 站位移除了（復原在魔杖面板）");
}
case "route_remove" -> {
CustomNpc npc = selected(p);
if (npc == null) { msg(p, noSelectedMsg(p,
"先左鍵點一個人選他，再右鍵點他的巡邏點移除")); return;}
List<BlockPos> before = npc.getRoutePoints();
int beforeIndex = npc.getRouteIndex();
int removeIdx = before.indexOf(pos);
if (removeIdx < 0) removeIdx = before.indexOf(pos.above());
String err = npc.removeRoutePointAt(pos);
if (!err.isEmpty()) { msg(p, err.replace("左鍵", "右鍵")); return;}
// 校正 index/dwell：移除點在目前點之前要往前挪，移除目前點停留計時作廢；
// clearRoute 一併清 dwell/nav，循環模式旋轉清單讓 index 0 對到原目前點
List<BlockPos> after = npc.getRoutePoints();
int desired = beforeIndex > removeIdx ? beforeIndex - 1
: Math.min(beforeIndex, Math.max(0, after.size() - 1));
restoreRoute(npc, after, desired);
pushUndo(p, npc.getNpcName() + " 路線移除節點",
() -> restoreRoute(npc, before, beforeIndex));
msg(p, npc.getNpcName() + " 路線剩 " + npc.getRoutePoints().size() + " 個節點");
sendRouteNodes(p);
}
case "clear_place" -> {
s.activePlaceId = ""; s.activePlaceName = "";
msg(p, "綁定店面清除了，左鍵店面重新選");
}
default -> {
PlaceModel.Place here = PlaceService.placeAt(p.serverLevel(), pos);
if (here != null) ClaimService.openPage(p, here.id(), "「" + here.name() + "」：派人、點站位、改名都在這裡");
else msg(p, "這裡還沒認領；要認領按 Ctrl+滾輪換到「圈房子」，再對房子按右鍵");
}
}
}
private static void restoreRoute(CustomNpc npc, List<BlockPos> points) {
restoreRoute(npc, points, 0);
}
/** 重建路線並校正目前點：clearRoute 清 dwell/nav/pause；
 * 循環模式旋轉清單使 index0=desired（迴圈順序不變），折返模式不旋轉只清停留。 */
private static void restoreRoute(CustomNpc npc, List<BlockPos> points, int desiredIndex) {
npc.clearRoute();
List<BlockPos> order = points;
if (!npc.isRoutePingPong() && points.size() > 1
&& desiredIndex > 0 && desiredIndex < points.size()
&& points.get(points.size() - 1).distSqr(points.get(0)) <= 64.0D * 64.0D) {
order = new java.util.ArrayList<>();
for (int i = 0; i < points.size(); i++)
order.add(points.get((desiredIndex + i) % points.size()));
}
for (BlockPos q: order) npc.addRoutePoint(q);
}

/** 綁定完整快照（Undo 用）：場所/分工/自訂職位/睡覺/住家/三站位/綁定紀錄全記，
 * 復原不靠重新 bindExisting 猜（不會降職、不重挑床、不洗站位）。 */
private record BindSnapshot(String placeId, String archetypeId, String role,
String customRole, String sleepMode, String homePlaceId, BlockPos sleepPos,
BlockPos stall, String stallName, float stallYaw, BlockPos work, BlockPos post,
com.example.mynpc.core.PlaceModel.Binding binding) {}
private static BindSnapshot snapshot(ServerPlayer p, CustomNpc npc) {
return new BindSnapshot(npc.getPlaceId(), npc.getArchetypeId(), npc.getPlaceRole(),
npc.getCustomRoleName(), npc.getSleepMode(), npc.getHomePlaceId(), npc.getSleepPos(),
npc.getStallPos(), npc.getStallName(), npc.getStallYaw(),
npc.getWorkSpotPos(), npc.getPostPos(),
PlaceData.get(p.serverLevel()).binding(npc.getUUID()));
}
private static void restoreSnapshot(ServerPlayer p, CustomNpc npc, BindSnapshot snap,
String otherPlaceId) {
var level = p.serverLevel();
if (snap.placeId() == null || snap.placeId().isBlank()) {
PlaceData.get(level).unassign(npc.getUUID());
npc.clearPlaceAssignment();
} else {
npc.setPlaceAssignment(snap.placeId(), snap.archetypeId(), "FLEE", npc.isFreeAiChat());
npc.setPlaceRole(snap.role());
if (snap.binding() != null) PlaceData.get(level).assign(npc.getUUID(), snap.binding());
else PlaceData.get(level).assign(npc.getUUID(),
new com.example.mynpc.core.PlaceModel.Binding(snap.placeId(), snap.archetypeId(),
com.example.mynpc.core.PlaceModel.Role.CLERK, ""));
}
npc.setCustomRoleName(snap.customRole());
npc.setSleepAssignment(snap.sleepMode(), snap.homePlaceId(), snap.sleepPos());
if (snap.stall() == null) npc.clearStall();
else npc.setStall(snap.stall(), snap.stallName(), snap.stallYaw());
npc.setWorkSpot(snap.work());
npc.setPost(snap.post());
// 兩邊店都重排其他人（本人站位最後覆寫回快照，不被 rebalance 洗掉）
if (otherPlaceId != null && !otherPlaceId.isBlank()
&& !otherPlaceId.equals(snap.placeId())) {
var other = PlaceData.get(level).place(otherPlaceId);
if (other != null) PlaceService.rebalanceStands(level, other);
}
if (snap.placeId() != null && !snap.placeId().isBlank()) {
var mine = PlaceData.get(level).place(snap.placeId());
if (mine != null) PlaceService.rebalanceStands(level, mine);
if (snap.stall() == null) npc.clearStall();
else npc.setStall(snap.stall(), snap.stallName(), snap.stallYaw());
npc.setWorkSpot(snap.work());
npc.setPost(snap.post());
}
}

/** 左鍵 NPC：只有診斷模式選取、綁定模式派入店，其他模式不誤選。 */
public static void leftClickNpc(ServerPlayer p, CustomNpc npc) {
if (!op(p)) return;
Session s = session(p.getUUID());
String action = s.mode.actionFor(WandMode.Target.NPC, true, false);
if ("select".equals(action)) { select(p, npc); return; }
if (!"bind".equals(action)) {
msg(p, s.mode.label + "模式點 NPC 不選取（選人請切看狀態模式）");
return;
}
if (s.activePlaceId.isBlank()) {
msg(p, "還沒選店面：先左鍵點店裡任一格選店，再左鍵他入店");
return;
}
PlaceModel.Place pl = PlaceData.get(p.serverLevel()).place(s.activePlaceId);
if (pl == null) { msg(p, "選好的店面不見了，左鍵店面重新選"); return;}
if (pl.id().equals(npc.getPlaceId())) {
msg(p, npc.getNpcName() + " 已經在「" + pl.name() + "」上班了，職位不變（不降職）；要改派用店面頁");
return;
}
BindSnapshot snap = snapshot(p, npc);
// 跨店保留原分工/自訂職位/睡覺/住家；沒綁過店才預設店員
PlaceModel.Role keepRole;
try { keepRole = PlaceModel.Role.valueOf(npc.getPlaceRole()); }
catch (Exception e) { keepRole = PlaceModel.Role.CLERK; }
PlaceModel.SleepMode keepSleep;
try { keepSleep = PlaceModel.SleepMode.valueOf(npc.getSleepMode()); }
catch (Exception e) { keepSleep = PlaceModel.SleepMode.NONE; }
String keepHome = npc.getHomePlaceId() == null || npc.getHomePlaceId().isBlank()
? "" : npc.getHomePlaceId();
String text = PlaceService.bindExisting(p.serverLevel(), npc, pl, keepRole,
keepSleep, keepHome, null);
if (text.contains(" 已加入「")) {
String newPlaceId = pl.id();
pushUndo(p, npc.getNpcName() + " 綁定店面",
() -> restoreSnapshot(p, npc, snap, newPlaceId));
msg(p, text + "（右鍵點他離店）");
} else {
msg(p, text); // 被拒（僱傭中/夜哨資格等）不推 Undo、狀態沒變
}
}

/** 右鍵 NPC：診斷開編輯、綁定解綁，其他模式不誤選。裝備不在世界點擊操作。 */
public static void rightClickNpc(ServerPlayer p, CustomNpc npc, boolean shift) {
if (!op(p)) return;
if (PlaceService.inStandMode(p.getUUID())) {
PlaceService.cancelStandMode(p.getUUID());
msg(p, "站位指定取消了（右鍵取消；要設站位回店面頁重新點）");
return;
}
Session s = session(p.getUUID());
switch (s.mode.actionFor(WandMode.Target.NPC, false, shift)) {
case "edit" -> {
select(p, npc);
PacketDistributor.sendToPlayer(p,
new com.example.mynpc.platform.network.OpenEditGuiPayload(
npc.getUUID().toString(), npc.getNpcName(), npc.getPersonaPrompt(),
npc.getSkinId(),
com.example.mynpc.platform.spawn.AdvancedOptions.toJson(npc),
com.example.mynpc.platform.chat.ChatService.canUseAiEnrich(),
com.example.mynpc.platform.config.PresetStore.professionListJson(), com.example.mynpc.platform.config.PresetStore.worldListJson(),
com.example.mynpc.platform.relation.RelationService.choicesJson(p.serverLevel(), npc.position(), npc)));
}
case "unbind" -> {
if (npc.getPlaceId() == null || npc.getPlaceId().isBlank()) {
msg(p, npc.getNpcName() + " 還沒派店，不用解綁");
return;
}
BindSnapshot snap = snapshot(p, npc);
String prevPlace = npc.getPlaceId();
String text = PlaceService.unbind(p.serverLevel(), npc);
pushUndo(p, npc.getNpcName() + " 解綁",
() -> restoreSnapshot(p, npc, snap, prevPlace));
msg(p, text);
}
default -> msg(p, s.mode.label + "模式點 NPC 不選取（選人請切看狀態模式）");
}
}
}
