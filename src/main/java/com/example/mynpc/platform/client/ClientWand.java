package com.example.mynpc.platform.client;

import com.example.mynpc.MyNpcMod;
import com.example.mynpc.core.WandMode;
import com.example.mynpc.core.HudText;
import com.example.mynpc.platform.network.PlacePayloads;
import com.example.mynpc.platform.registry.ModItems;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.joml.Vector3f;
import java.util.ArrayList;
import java.util.List;

/** alpha1.12 魔杖 Client：Ctrl+滾輪切模式（攔熱鍵欄捲動）＋模式橫條閃示 1.5 秒、
* 兩行 HUD 第 1 行工具狀態（診斷是第 2 行，見 ClientDiagnosis）、
* Ghost 預覽（準星格綠=平坦可站/紅=不合法）、路線節點標記。
* 預覽只在編輯者 Client 本地畫，不廣播粒子。 */
@EventBusSubscriber(modid = MyNpcMod.MOD_ID, value = Dist.CLIENT)
public final class ClientWand {
private static WandMode mode = WandMode.INSPECT;
private static String hud = "";
private static long barUntil = 0;
private static boolean wasHolding = false;
private static final List<BlockPos> routeNodes = new ArrayList<>();
private static long tick = 0;
public static int hudBottom = 24;
private ClientWand() {}

public static WandMode mode() { return mode;}
public static void applyState(String json) {
try {
var o = JsonParser.parseString(json).getAsJsonObject();
WandMode next = WandMode.fromName(o.has("mode")? o.get("mode").getAsString(): "");
if (next!= mode) barUntil = System.currentTimeMillis() + 1500;
mode = next;
hud = o.has("hud")? o.get("hud").getAsString(): "";
} catch (Exception ignored) {}
}
public static void applyRouteNodes(String json) {
routeNodes.clear();
try {
for (var e: JsonParser.parseString(json).getAsJsonArray()) {
var o = e.getAsJsonObject();
routeNodes.add(new BlockPos(o.get("x").getAsInt(),
o.get("y").getAsInt(), o.get("z").getAsInt()));
}
} catch (Exception ignored) {}
}
private static boolean holding(Minecraft mc) {
return mc.player!= null && mc.player.getMainHandItem().is(ModItems.PLACE_WAND.get());
}
private static double scrollAccum = 0;
private static long scrollLastMs = 0;
@SubscribeEvent
public static void onScroll(InputEvent.MouseScrollingEvent event) {
Minecraft mc = Minecraft.getInstance();
if (!holding(mc) || mc.screen!= null || !net.minecraft.client.gui.screens.Screen.hasControlDown()) return;
double deltaY = event.getScrollDeltaY();
if (deltaY == 0) return; // 橫向捲動/零事件不切模式（以前 deltaY==0 被當成往下切一格）
event.setCanceled(true);
// 累積防抖：觸控板/高解析滾輪一格拆成很多小 delta，累積滿 1 才切一格，
// 餘數保留；反向或停頓超過 500ms 清累積，不把舊方向的餘數算進新方向。
long now = System.currentTimeMillis();
if (now - scrollLastMs > 500 || (scrollAccum > 0) != (deltaY > 0)) scrollAccum = 0;
scrollLastMs = now;
scrollAccum += deltaY;
if (Math.abs(scrollAccum) < 1.0) return;
int dir = scrollAccum > 0? -1: 1;
scrollAccum -= Math.signum(scrollAccum);
PacketDistributor.sendToServer(new PlacePayloads.Action("wand_cycle",
"{\"dir\":" + dir + "}"));
}
@SubscribeEvent
public static void onTick(ClientTickEvent.Post event) {
tick++;
Minecraft mc = Minecraft.getInstance();
boolean hold = holding(mc);
if (hold &&!wasHolding)
PacketDistributor.sendToServer(new PlacePayloads.Action("wand_state", "{}"));
wasHolding = hold;
if (!hold || mc.level == null || tick % 4!= 0) return;
// 路線節點標記（紫色柱）
if (mode == WandMode.ROUTE)
for (BlockPos p: routeNodes) marker(mc, p, 0.7f, 0.3f, 1.0f);
// Ghost 預覽：點位/路線模式準星格，綠合法紅不合法
if ((mode == WandMode.SPOT || mode == WandMode.ROUTE)
&& mc.hitResult instanceof BlockHitResult bhr) {
BlockPos feet = bhr.getBlockPos().above();
boolean ok = isFlatClient(mc, feet) || isFlatClient(mc, bhr.getBlockPos());
BlockPos at = isFlatClient(mc, feet)? feet: bhr.getBlockPos();
if (ok) marker(mc, at, 0.2f, 1.0f, 0.3f);
else marker(mc, feet, 1.0f, 0.2f, 0.2f);
}
}
// 與 server PlaceService.isFlatStand 同一套規則（client 近似共用）：
// 腳下完整方塊（碰撞箱滿格、頂面齊平）且非半磚/樓梯/柵欄/牆/床/門/活板門/
// 柵欄門/營火、無液體；腳格空或地毯且無液體；頭格空。
// 以前只看 isFaceSturdy，半磚/樓梯/床頂預覽綠燈、點下去 server 卻拒絕，預覽騙人。
private static boolean isFlatClient(Minecraft mc, BlockPos feet) {
BlockPos floorPos = feet.below();
var floor = mc.level.getBlockState(floorPos);
var fb = floor.getBlock();
if (fb instanceof net.minecraft.world.level.block.SlabBlock
|| fb instanceof net.minecraft.world.level.block.StairBlock
|| fb instanceof net.minecraft.world.level.block.FenceBlock
|| fb instanceof net.minecraft.world.level.block.WallBlock
|| fb instanceof net.minecraft.world.level.block.BedBlock
|| fb instanceof net.minecraft.world.level.block.DoorBlock
|| fb instanceof net.minecraft.world.level.block.TrapDoorBlock
|| fb instanceof net.minecraft.world.level.block.FenceGateBlock
|| fb instanceof net.minecraft.world.level.block.CampfireBlock
|| !floor.getFluidState().isEmpty()) return false;
var shape = floor.getCollisionShape(mc.level, floorPos);
if (shape.isEmpty()) return false;
var bounds = shape.bounds();
if (bounds.minX > 0.001 || bounds.maxX < 0.999 || bounds.minZ > 0.001
|| bounds.maxZ < 0.999 || bounds.maxY < 0.999) return false;
var feetState = mc.level.getBlockState(feet);
boolean feetClear = feetState.getBlock()
instanceof net.minecraft.world.level.block.CarpetBlock
|| feetState.getCollisionShape(mc.level, feet).isEmpty();
return feetClear && feetState.getFluidState().isEmpty()
&& mc.level.getBlockState(feet.above())
.getCollisionShape(mc.level, feet.above()).isEmpty();
}
private static void marker(Minecraft mc, BlockPos p, float r, float g, float b) {
var dust = new DustParticleOptions(new Vector3f(r, g, b), 1.4f);
for (int i = 0; i <= 4; i++)
mc.level.addParticle(dust, p.getX() + 0.5, p.getY() + i * 0.5, p.getZ() + 0.5, 0, 0, 0);
}
@SubscribeEvent
public static void onRender(RenderGuiEvent.Post event) {
Minecraft mc = Minecraft.getInstance();
if (!holding(mc) || mc.screen!= null) return;
var g = event.getGuiGraphics();
int w = mc.getWindow().getGuiScaledWidth();
// 第 1 行：工具狀態
if (!hud.isBlank()) {
var lines = HudText.wrap(hud, Math.max(80, w - 16));
int tw = lines.stream().mapToInt(mc.font::width).max().orElse(0);
tw = Math.min(tw, w - 12);
int bh = lines.size() * 11 + 5;
hudBottom = 8 + bh;
g.fill(w / 2 - tw / 2 - 6, 8, w / 2 + tw / 2 + 6, 8 + bh, 0xA0000000);
for (int i = 0; i < lines.size(); i++)
g.drawString(mc.font, lines.get(i), w / 2 - mc.font.width(lines.get(i)) / 2, 11 + i * 11, 0xFFE8A0);
} else hudBottom = 24;
// 切換橫條：5 模式白話一排＋當前模式左右鍵說明，閃 1.5 秒
if (System.currentTimeMillis() <= barUntil) {
StringBuilder sb = new StringBuilder();
for (WandMode m: WandMode.values())
sb.append(m == mode? "【" + m.label + "】": m.label).append(" ");
String bar = sb.toString().strip();
String desc = mode.label + "：" + mode.hint;
var barLines = HudText.wrap(bar, Math.max(80, w - 16));
var descLines = HudText.wrap(desc, Math.max(80, w - 16));
int tw = Math.min(Math.max(barLines.stream().mapToInt(mc.font::width).max().orElse(0), descLines.stream().mapToInt(mc.font::width).max().orElse(0)), w - 12);
int totalLines = barLines.size() + descLines.size();
int boxH = totalLines * 11 + 7;
// 底邊固定在 actionbar（約 height-68）上方，換行變多往上長，不壓 actionbar/熱鍵欄
int y = mc.getWindow().getGuiScaledHeight() - 72 - boxH;
g.fill(w / 2 - tw / 2 - 8, y, w / 2 + tw / 2 + 8, y + boxH, 0xC0000000);
int ly = y + 4;
for (String bl : barLines) { g.drawString(mc.font, bl, w / 2 - mc.font.width(bl) / 2, ly, 0xFFFFFF); ly += 11; }
for (String dl : descLines) { g.drawString(mc.font, dl, w / 2 - mc.font.width(dl) / 2, ly, 0xFFE8A0); ly += 11; }
}
}
}
