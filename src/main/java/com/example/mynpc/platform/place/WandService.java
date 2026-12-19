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
UUID selectedNpc;
String selectedName = "";
String activePlaceId = "";
String activePlaceName = "";
final Deque<Undo> undo = new ArrayDeque<>();
}
private static final Map<UUID, Session> SESSIONS = new HashMap<>();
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
public static void sendState(ServerPlayer p) {
Session s = session(p.getUUID());
// 選取人改名/換職位/消失時刷新顯示，不殘留舊名舊職位
if (s.selectedNpc != null) {
var e = p.serverLevel().getEntity(s.selectedNpc);
if (e instanceof CustomNpc npc)
s.selectedName = npc.roleDisplayName().isBlank() ? npc.getNpcName()
        : npc.getNpcName() + "・" + npc.roleDisplayName();
else { s.selectedNpc = null; s.selectedName = ""; }
}
JsonObject o = new JsonObject();
o.addProperty("mode", s.mode.name());
o.addProperty("label", s.mode.label);
o.addProperty("selected", s.selectedName);
o.addProperty("place", s.activePlaceName);
o.addProperty("hud", s.mode.hudLine(s.selectedName, s.activePlaceName));
PacketDistributor.sendToPlayer(p, new PlacePayloads.Result("wand", o.toString()));
}
private static void msg(ServerPlayer p, String text) {
p.sendSystemMessage(Component.literal("" + text));
sendState(p);
}
public static void cycle(ServerPlayer p, int dir) {
if (!op(p)) return;
Session s = session(p.getUUID());
s.mode = s.mode.cycle(dir);
if (!s.mode.keepsSelection()) { s.selectedNpc = null; s.selectedName = ""; }
sendState(p);
sendRouteNodes(p);
}
public static void setMode(ServerPlayer p, String name) {
if (!op(p)) return;
Session s = session(p.getUUID());
s.mode = WandMode.fromName(name);
if (!s.mode.keepsSelection()) { s.selectedNpc = null; s.selectedName = ""; }
sendState(p);
sendRouteNodes(p);
}
/** alpha1.14 成員表點站位：選取對象同步成該成員（無成員清選取），HUD 不殘留舊人。 */
public static void syncStandTarget(ServerPlayer p, String placeId, String placeName, String npcUuid) {
Session s = session(p.getUUID());
s.mode = WandMode.SPOT;
s.activePlaceId = placeId == null ? "" : placeId;
s.activePlaceName = placeName == null ? "" : placeName;
s.selectedNpc = null; s.selectedName = "";
try {
if (npcUuid != null && !npcUuid.isBlank()) {
var e = p.serverLevel().getEntity(UUID.fromString(npcUuid.strip()));
if (e instanceof CustomNpc npc) {
s.selectedNpc = npc.getUUID();
s.selectedName = npc.roleDisplayName().isBlank() ? npc.getNpcName()
        : npc.getNpcName() + "・" + npc.roleDisplayName();
}
}
} catch (Exception ignored) {}
sendState(p);
}
private static CustomNpc selected(ServerPlayer p) {
Session s = session(p.getUUID());
if (s.selectedNpc == null) return null;
var e = p.serverLevel().getEntity(s.selectedNpc);
return e instanceof CustomNpc npc? npc: null;
}
private static void select(ServerPlayer p, CustomNpc npc) {
Session s = session(p.getUUID());
s.selectedNpc = npc.getUUID();
s.selectedName = npc.roleDisplayName().isBlank() ? npc.getNpcName()
                : npc.getNpcName() + "・" + npc.roleDisplayName();
msg(p, "已選取「" + npc.getNpcName() + "」（L設定 R移除/編輯）");
sendRouteNodes(p);
}
public static void sendRouteNodes(ServerPlayer p) {
JsonArray arr = new JsonArray();
CustomNpc npc = selected(p);
if (npc!= null && session(p.getUUID()).mode == WandMode.ROUTE) {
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
private static void appliedFx(ServerPlayer p) {
PlaceService.Bounds b = PlaceService.pending(p.getUUID());
if (b!= null) selectionFx(p, "{\"mode\":\"applied\",\"minX\":" + b.min().getX()
+ ",\"minY\":" + b.min().getY() + ",\"minZ\":" + b.min().getZ()
+ ",\"maxX\":" + b.max().getX() + ",\"maxY\":" + b.max().getY()
+ ",\"maxZ\":" + b.max().getZ() + "}");
}

/** 左鍵方塊＝主要/設定（事件已取消破壞）。站位指定進行中也走左鍵設定。 */
public static void leftClickBlock(ServerPlayer p, BlockPos pos, boolean shift) {
if (!op(p)) return;
Session s = session(p.getUUID());
if (PlaceService.inStandMode(p.getUUID())) {
String placeId = PlaceService.standModePlaceId(p.getUUID());
String text = PlaceService.wandClick(p, pos, false);
p.sendSystemMessage(Component.literal("" + text));
if (text.startsWith("站位設好了")) {
selectionFx(p, "{\"mode\":\"stand\",\"x\":" + pos.getX()
+ ",\"y\":" + (pos.getY() + 1) + ",\"z\":" + pos.getZ() + "}");
// alpha1.8：點完自動彈回原場所頁，帶 Server 最新快照回填站位
JsonObject reopen = new JsonObject();
reopen.addProperty("placeId", placeId);
reopen.addProperty("status", text);
reopen.add("snapshot", com.google.gson.JsonParser.parseString(
        PlaceService.bindableJson(p.serverLevel())));
PacketDistributor.sendToPlayer(p, new PlacePayloads.Result("open_place", reopen.toString()));
}
sendState(p);
return;
}
switch (s.mode.actionFor(WandMode.Target.BLOCK, true, shift)) {
case "corner1" -> {
msg(p, PlaceService.wandCorner1(p, pos));
selectionFx(p, "{\"mode\":\"corner\",\"x\":" + pos.getX()
+ ",\"y\":" + pos.getY() + ",\"z\":" + pos.getZ() + "}");
}
case "radius" -> { msg(p, PlaceService.wandRadius(p, pos)); appliedFx(p);}
case "set_spot" -> {
CustomNpc npc = selected(p);
if (npc == null) { msg(p, "先切看狀態模式左鍵選一位 NPC，再回設站位模式左鍵地面設站位"); return;}
BlockPos feet = pos.above();
if (!PlaceService.isFlatStand(p.serverLevel(), feet)
&& PlaceService.isFlatStand(p.serverLevel(), pos)) feet = pos;
if (!PlaceService.isFlatStand(p.serverLevel(), feet)) {
msg(p, "這格站不穩（要平坦地板、頭頂兩格空），換一格點"); return;
}
BlockPos oldStall = npc.getStallPos(), oldWork = npc.getWorkSpotPos(),
oldPost = npc.getPostPos();
String oldName = npc.getStallName();
switch (npc.getPlaceRole()) {
case "WORKER" -> npc.setWorkSpot(feet);
case "NIGHT_WATCH" -> npc.setPost(feet);
default -> npc.setStall(feet, npc.getStallName(), Float.NaN);
}
pushUndo(p, npc.getNpcName() + " 站位", () -> {
if (oldStall == null) npc.clearStall(); else npc.setStall(oldStall, oldName, Float.NaN);
npc.setWorkSpot(oldWork); npc.setPost(oldPost);
});
selectionFx(p, "{\"mode\":\"stand\",\"x\":" + feet.getX()
+ ",\"y\":" + feet.getY() + ",\"z\":" + feet.getZ() + "}");
msg(p, npc.getNpcName() + " 站位設在 " + feet.toShortString() + "（R移除）");
}
case "route_add" -> {
CustomNpc npc = selected(p);
if (npc == null) { msg(p, "先切看狀態模式左鍵選一位 NPC，再回巡邏路線模式左鍵地面加巡邏點"); return;}
List<BlockPos> before = npc.getRoutePoints();
String err = npc.addRoutePoint(pos.above());
if (!err.isEmpty()) { msg(p, err); return;}
pushUndo(p, npc.getNpcName() + " 路線加節點", () -> restoreRoute(npc, before));
msg(p, npc.getNpcName() + " 路線第 " + npc.getRoutePoints().size()
+ " 個節點（R點節點移除）");
sendRouteNodes(p);
}
case "pick_place" -> {
PlaceModel.Place pl = PlaceService.placeAt(p.serverLevel(), pos);
if (pl == null) { msg(p, "這裡不是已存店面，先用建築模式圈好存店"); return;}
s.activePlaceId = pl.id();
s.activePlaceName = pl.name();
msg(p, "綁定店面：「" + pl.name() + "」，左鍵 NPC 派他入店");
}
default -> msg(p, "看狀態模式左鍵選人、右鍵開編輯，不改方塊");
}
}

/** 右鍵方塊＝次要/移除。 */
public static void rightClickBlock(ServerPlayer p, BlockPos pos, boolean shift) {
if (!op(p)) return;
Session s = session(p.getUUID());
if (PlaceService.inStandMode(p.getUUID())) {
msg(p, "站位指定改左鍵點地面設定（與 alpha1.3 右鍵相反）");
return;
}
switch (s.mode.actionFor(WandMode.Target.BLOCK, false, shift)) {
case "corner2" -> { msg(p, PlaceService.wandCorner2(p, pos)); appliedFx(p);}
case "clear_spot" -> {
CustomNpc npc = selected(p);
if (npc == null) { msg(p, "先切看狀態模式左鍵選一位 NPC"); return;}
BlockPos oldStall = npc.getStallPos(), oldWork = npc.getWorkSpotPos(),
oldPost = npc.getPostPos();
String oldName = npc.getStallName();
npc.setWorkSpot(null); npc.setPost(null); npc.clearStall();
pushUndo(p, npc.getNpcName() + " 移除站位", () -> {
if (oldStall!= null) npc.setStall(oldStall, oldName, Float.NaN);
npc.setWorkSpot(oldWork); npc.setPost(oldPost);
});
msg(p, npc.getNpcName() + " 站位移除了（Shift+L空氣復原）");
}
case "route_remove" -> {
CustomNpc npc = selected(p);
if (npc == null) { msg(p, "先切看狀態模式左鍵選一位 NPC，再回巡邏路線模式右鍵點巡邏點移除"); return;}
List<BlockPos> before = npc.getRoutePoints();
String err = npc.removeRoutePointAt(pos);
if (!err.isEmpty()) { msg(p, err.replace("左鍵", "右鍵")); return;}
pushUndo(p, npc.getNpcName() + " 路線移除節點", () -> restoreRoute(npc, before));
msg(p, npc.getNpcName() + " 路線剩 " + npc.getRoutePoints().size() + " 個節點");
sendRouteNodes(p);
}
case "clear_place" -> {
s.activePlaceId = ""; s.activePlaceName = "";
msg(p, "綁定店面清除了，左鍵店面重新選");
}
default -> msg(p, "看狀態模式右鍵點人開編輯，不改方塊");
}
}
private static void restoreRoute(CustomNpc npc, List<BlockPos> points) {
npc.clearRoute();
for (BlockPos q: points) npc.addRoutePoint(q);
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
String prevPlace = npc.getPlaceId();
String text = PlaceService.bindExisting(p.serverLevel(), npc, pl, PlaceModel.Role.CLERK);
pushUndo(p, npc.getNpcName() + " 綁定店面", () -> {
if (prevPlace.isBlank()) PlaceService.unbind(p.serverLevel(), npc);
else {
PlaceModel.Place prev = PlaceData.get(p.serverLevel()).place(prevPlace);
if (prev!= null) PlaceService.bindExisting(p.serverLevel(), npc, prev,
PlaceModel.Role.CLERK);
}
});
msg(p, text + "（R點他解綁）");
}

/** 右鍵 NPC：診斷開編輯、綁定解綁，其他模式不誤選。裝備不在世界點擊操作。 */
public static void rightClickNpc(ServerPlayer p, CustomNpc npc, boolean shift) {
if (!op(p)) return;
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
com.example.mynpc.platform.config.PresetStore.professionListJson()));
}
case "unbind" -> {
String prevPlace = npc.getPlaceId();
String text = PlaceService.unbind(p.serverLevel(), npc);
if (!prevPlace.isBlank()) pushUndo(p, npc.getNpcName() + " 解綁", () -> {
PlaceModel.Place prev = PlaceData.get(p.serverLevel()).place(prevPlace);
if (prev!= null) PlaceService.bindExisting(p.serverLevel(), npc, prev,
PlaceModel.Role.CLERK);
});
msg(p, text);
}
default -> msg(p, s.mode.label + "模式點 NPC 不選取（選人請切看狀態模式）");
}
}
}
