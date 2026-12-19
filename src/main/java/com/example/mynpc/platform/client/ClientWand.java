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
@SubscribeEvent
public static void onScroll(InputEvent.MouseScrollingEvent event) {
Minecraft mc = Minecraft.getInstance();
if (!holding(mc) || mc.screen!= null || !net.minecraft.client.gui.screens.Screen.hasControlDown()) return;
event.setCanceled(true);
int dir = event.getScrollDeltaY() > 0? -1: 1;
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
private static boolean isFlatClient(Minecraft mc, BlockPos feet) {
var below = mc.level.getBlockState(feet.below());
return below.isFaceSturdy(mc.level, feet.below(), net.minecraft.core.Direction.UP)
&& mc.level.getBlockState(feet).getCollisionShape(mc.level, feet).isEmpty()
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
var descLines = HudText.wrap(desc, Math.max(80, w - 16));
int tw = Math.min(Math.max(mc.font.width(bar), descLines.stream().mapToInt(mc.font::width).max().orElse(0)), w - 12);
int y = mc.getWindow().getGuiScaledHeight() - 84;
g.fill(w / 2 - tw / 2 - 8, y - 4, w / 2 + tw / 2 + 8, y + 14 + descLines.size() * 11, 0xC0000000);
g.drawString(mc.font, bar, w / 2 - mc.font.width(bar) / 2, y, 0xFFFFFF);
for (int i = 0; i < descLines.size(); i++) g.drawString(mc.font, descLines.get(i), w / 2 - mc.font.width(descLines.get(i)) / 2, y + 12 + i * 11, 0xFFE8A0);
}
}
}
