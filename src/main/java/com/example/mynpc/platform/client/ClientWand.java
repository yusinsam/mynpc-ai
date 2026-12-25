package com.example.mynpc.platform.client;

import com.example.mynpc.MyNpcMod;
import com.example.mynpc.core.ClaimBox;
import com.example.mynpc.core.ClaimText;
import com.example.mynpc.core.HudText;
import com.example.mynpc.core.WandMode;
import com.example.mynpc.platform.entity.CustomNpc;
import com.example.mynpc.platform.network.PlacePayloads;
import com.example.mynpc.platform.place.WandService;
import com.example.mynpc.platform.registry.ModItems;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

/**
 * 認領魔杖 Client：看得多遠就指得多遠（64 格）、Ctrl+滾輪換模式、Alt+滾輪推拉範圍、上方提示框。
 * 世界裡的框線在 ClientPlaceSelection。所有狀態以 Server 送來的為準，這裡不自己猜。
 */
@EventBusSubscriber(modid = MyNpcMod.MOD_ID, value = Dist.CLIENT)
public final class ClientWand {
    private ClientWand() {}

    /** 已認領的店面。 */
    record Saved(String name, int people, ClaimBox box) {}
    /** 準星指到的：人、方塊，或都沒有。face 是準星穿過藍框的哪一面，-1＝沒對到。 */
    record Aim(CustomNpc npc, BlockHitResult block, int face) {
        BlockPos pos() { return block == null ? null : block.getBlockPos(); }
    }

    private static final class Hold {
        WandMode mode = WandMode.INSPECT;
        String hud = "", msg = "";
        ClaimBox corner, draft;
        List<Saved> places = List.of();
        final List<BlockPos> route = new ArrayList<>();
        Aim aim = new Aim(null, null, -1);
        boolean holding, known;
        long tick, msgUntil, leftMs, rightMs;
        int hudBottom = 24;
        final Notch modeWheel = new Notch(), pushWheel = new Notch();
    }
    private static final Hold H = new Hold();

    /** 滾輪累積：觸控板一格會拆成很多小段，累積滿 1 才算一格；停頓或反向就重算。 */
    static final class Notch {
        private double sum;
        private long lastMs;
        int add(double delta) {
            long now = System.currentTimeMillis();
            if (now - lastMs > 500 || sum > 0 != delta > 0) sum = 0;
            lastMs = now;
            sum += delta;
            int n = (int) sum;
            sum -= n;
            return n;
        }
    }

    static WandMode mode() { return H.mode; }
    static Aim aimed() { return H.aim; }
    static ClaimBox corner() { return H.corner; }
    static ClaimBox draft() { return H.draft; }
    static List<Saved> places() { return H.places; }
    static List<BlockPos> route() { return H.route; }
    static int hudBottom() { return H.hudBottom; }

    static boolean holding() {
        var p = Minecraft.getInstance().player;
        return p != null && p.getMainHandItem().is(ModItems.PLACE_WAND.get());
    }
    /** 遊戲在 Mac 上把「Ctrl」當成 Command；提示寫的是 Ctrl，所以真的 Control 鍵也要算。 */
    static boolean ctrlDown() {
        long win = Minecraft.getInstance().getWindow().getWindow();
        return Screen.hasControlDown() || InputConstants.isKeyDown(win, GLFW.GLFW_KEY_LEFT_CONTROL)
                || InputConstants.isKeyDown(win, GLFW.GLFW_KEY_RIGHT_CONTROL);
    }
    private static String altKey() { return Minecraft.ON_OSX ? "Option" : "Alt"; }

    static void send(String action, JsonObject json) {
        PacketDistributor.sendToServer(new PlacePayloads.Action(action, json.toString()));
    }

    static void applyState(String json) {
        JsonObject o = JsonParser.parseString(json).getAsJsonObject();
        H.known = true;
        H.mode = WandMode.fromName(o.get("mode").getAsString());
        H.hud = o.get("hud").getAsString();
        H.corner = o.has("corner") ? box(o.getAsJsonArray("corner")) : null;
        H.draft = o.has("draft") ? box(o.getAsJsonArray("draft")) : null;
        List<Saved> places = new ArrayList<>();
        for (var e : o.getAsJsonArray("places")) {
            JsonObject p = e.getAsJsonObject();
            places.add(new Saved(p.get("name").getAsString(), p.get("people").getAsInt(), box(p.getAsJsonArray("box"))));
        }
        H.places = List.copyOf(places);
        if (!o.get("msg").getAsString().isBlank()) say(o.get("msg").getAsString());
    }
    private static ClaimBox box(JsonArray a) {
        return new ClaimBox(a.get(0).getAsInt(), a.get(1).getAsInt(), a.get(2).getAsInt(),
                a.get(3).getAsInt(), a.get(4).getAsInt(), a.get(5).getAsInt());
    }
    static void applyRouteNodes(String json) {
        H.route.clear();
        for (var e : JsonParser.parseString(json).getAsJsonArray()) {
            JsonObject o = e.getAsJsonObject();
            H.route.add(new BlockPos(o.get("x").getAsInt(), o.get("y").getAsInt(), o.get("z").getAsInt()));
        }
    }
    private static void say(String text) {
        H.msg = text;
        H.msgUntil = System.currentTimeMillis() + 7000;
    }

    /** 左右鍵都在這裡攔：不挖方塊、不開箱子，改送「我指的是哪一格、哪一面」。按住不放只算一次。 */
    @SubscribeEvent
    public static void onClick(InputEvent.InteractionKeyMappingTriggered event) {
        Minecraft mc = Minecraft.getInstance();
        if (!holding() || !event.isAttack() && !event.isUseItem()) return;
        event.setCanceled(true);
        boolean left = event.isAttack(), shift = mc.player.isShiftKeyDown();
        long now = System.currentTimeMillis();
        boolean repeat = now - (left ? H.leftMs : H.rightMs) < 260;
        if (left) H.leftMs = now; else H.rightMs = now;
        event.setSwingHand(!repeat);
        if (repeat) return;
        if (shift && !left) { mc.setScreen(new WandModeScreen(H.mode.name())); return; }
        Aim aim = aim(mc, 1.0F);
        JsonObject o = new JsonObject();
        o.addProperty("left", left);
        o.addProperty("shift", shift);
        if (aim.npc() != null) o.addProperty("npc", aim.npc().getId());
        else if (aim.block() != null) {
            o.addProperty("x", aim.pos().getX());
            o.addProperty("y", aim.pos().getY());
            o.addProperty("z", aim.pos().getZ());
            o.addProperty("side", aim.block().getDirection().get3DDataValue());
        } else if (!left && H.mode == WandMode.PLACE && aim.face() >= 0) { send("wand_claim", o); return; }
        else { say("太遠了，指近一點（64 格內）"); return; }
        send("wand_click", o);
    }

    @SubscribeEvent
    public static void onScroll(InputEvent.MouseScrollingEvent event) {
        Minecraft mc = Minecraft.getInstance();
        double dy = event.getScrollDeltaY();
        if (!holding() || mc.screen != null || dy == 0) return;
        if (Screen.hasAltDown() && H.draft != null) {
            event.setCanceled(true);
            int n = H.pushWheel.add(dy);
            if (n == 0) return;
            JsonObject o = new JsonObject();
            o.addProperty("face", aim(mc, 1.0F).face());
            o.addProperty("by", n);
            send("wand_push", o);
        } else if (ctrlDown()) {
            event.setCanceled(true);
            int n = H.modeWheel.add(dy);
            if (n == 0) return;
            JsonObject o = new JsonObject();
            o.addProperty("dir", n > 0 ? -1 : 1);
            send("wand_cycle", o);
        }
    }

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) { // 離開世界：不把上一個世界的框帶到下一個
            H.known = H.holding = false;
            H.corner = H.draft = null;
            H.places = List.of();
            H.route.clear();
            H.hud = H.msg = "";
            return;
        }
        boolean now = holding();
        // 剛拿起來問一次；之後兩秒更新一次（店名、人數）。沒權限的人 Server 不會回狀態，就不一直問
        if (now && (!H.holding || H.known && mc.screen == null && H.tick % 40 == 0)) send("wand_state", new JsonObject());
        H.holding = now;
        H.tick++;
        if (now) H.aim = aim(mc, 1.0F);
    }

    private static Aim aim(Minecraft mc, float pt) {
        Vec3 eye = mc.player.getEyePosition(pt), look = mc.player.getViewVector(pt), end = eye.add(look.scale(WandService.REACH));
        BlockHitResult hit = mc.level.clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, mc.player));
        BlockHitResult block = hit.getType() == HitResult.Type.MISS ? null : hit;
        int face = H.draft == null ? -1 : H.draft.aimedFace(eye.x, eye.y, eye.z, look.x, look.y, look.z);
        if (H.mode == WandMode.PLACE) return new Aim(null, block, face); // 圈房子時人只是擋路
        double best = block == null ? Double.MAX_VALUE : eye.distanceToSqr(hit.getLocation());
        CustomNpc npc = null;
        for (Entity e : mc.level.getEntities(mc.player, new AABB(eye, end).inflate(1.0D), e -> e instanceof CustomNpc && e.isAlive())) {
            double d = e.getBoundingBox().inflate(0.1D).clip(eye, end).map(eye::distanceToSqr).orElse(Double.MAX_VALUE);
            if (d < best) { best = d; npc = (CustomNpc) e; }
        }
        return new Aim(npc, npc == null ? block : null, face);
    }

    /** 第一角點好之後，現在的準星會圈出多大。 */
    static ClaimBox preview() {
        BlockPos p = H.aim.pos();
        ClaimBox c = H.corner;
        return c == null || p == null ? c : ClaimBox.corners(c.minX(), c.minY(), c.minZ(), p.getX(), p.getY(), p.getZ());
    }

    private static String help() {
        String tail = "　Ctrl+滾輪：換模式　Shift+右鍵：選單";
        BlockPos p = H.aim.pos();
        Saved here = p == null ? null : H.places.stream().filter(s -> s.box().contains(p.getX(), p.getY(), p.getZ(), 0)).findFirst().orElse(null);
        if (H.mode != WandMode.PLACE)
            return (H.mode == WandMode.INSPECT && here != null && H.aim.npc() == null ? ClaimText.saved(here.name(), here.people()) + "　" : "")
                    + H.hud + "　Shift+右鍵：選單";
        if (H.corner != null) return ClaimText.corner(p == null ? null : preview());
        if (H.draft != null) {
            boolean onIt = p == null ? H.aim.face() >= 0 : H.draft.contains(p.getX(), p.getY(), p.getZ(), 1);
            return onIt || here == null ? ClaimText.draft(H.draft, onIt, altKey()) : ClaimText.saved(here.name(), here.people());
        }
        return (here != null ? ClaimText.saved(here.name(), here.people()) : ClaimText.idle(p != null)) + tail;
    }

    @SubscribeEvent
    public static void onRender(RenderGuiEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (!holding() || !H.known || mc.screen != null || mc.options.hideGui) return;
        var g = event.getGuiGraphics();
        var font = mc.font;
        int w = g.guiWidth();
        List<WandMode> tabs = new ArrayList<>(List.of(WandMode.INSPECT, WandMode.PLACE, WandMode.SPOT));
        if (!tabs.contains(H.mode)) tabs.add(H.mode);
        int tabW = tabs.stream().mapToInt(m -> font.width(m.label) + 14).sum();
        List<String> lines = HudText.phrases(help(), Math.max(80, Math.min(460, w - 24)));
        List<String> msg = System.currentTimeMillis() < H.msgUntil ? HudText.wrap(H.msg, Math.max(80, Math.min(460, w - 24))) : List.of();
        int tw = tabW;
        for (String s : lines) tw = Math.max(tw, font.width(s));
        for (String s : msg) tw = Math.max(tw, font.width(s));
        int h = 21 + (lines.size() + msg.size()) * 11;
        UiComponents.panel(g, w / 2 - tw / 2 - 8, 4, tw + 16, h, 0);
        int x = w / 2 - tabW / 2;
        for (WandMode m : tabs) {
            int cell = font.width(m.label) + 14;
            if (m == H.mode) g.fill(x + 1, 7, x + cell - 1, 20, 0xFF5C4B1C);
            g.drawString(font, m.label, x + 7, 10, m == H.mode ? 0xFFE08A : 0x8A929D);
            x += cell;
        }
        int y = 23;
        for (String s : lines) { g.drawString(font, s, w / 2 - font.width(s) / 2, y, 0xE4E8ED); y += 11; }
        for (String s : msg) { g.drawString(font, s, w / 2 - font.width(s) / 2, y, 0xFFD75E); y += 11; }
        H.hudBottom = 4 + h;
    }
}
