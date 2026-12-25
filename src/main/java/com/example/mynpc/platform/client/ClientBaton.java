package com.example.mynpc.platform.client;

import com.example.mynpc.MyNpcMod;
import com.example.mynpc.core.Formation;
import com.example.mynpc.core.HudText;
import com.example.mynpc.platform.entity.CustomNpc;
import com.example.mynpc.platform.network.BatonPayloads;
import com.example.mynpc.platform.org.BatonMarks;
import com.example.mynpc.platform.registry.ModItems;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.Enemy;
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
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.List;

/** 指揮棒 Client：看得多遠就指得多遠（64 格）、列隊位置預覽、隊員描邊、上方一行狀態。 */
@EventBusSubscriber(modid = MyNpcMod.MOD_ID, value = Dist.CLIENT)
public final class ClientBaton {
    private ClientBaton() {}

    public static final double REACH = 64.0D;
    /** Server 用 selected=-2 表示沒有權限。 */
    static final int NO_PERMISSION = -2;
    private static final BatonPayloads.State NONE = new BatonPayloads.State(-1, "RING", "", List.of(), List.of(), List.of());

    /** 指到的東西；entity 不是 null 就是怪物或 NPC。 */
    private record Aim(Entity entity, BlockPos cell) {}

    private static final class Hold {
        BatonPayloads.State state = NONE;
        Aim aim = new Aim(null, null);
        boolean holding;
        long tick, lastClickMs, marksUntilMs, scrollMs;
        double scroll;
    }
    private static final Hold H = new Hold();

    public static BatonPayloads.State state() { return H.state; }

    static BatonPayloads.Row selectedRow() {
        int i = H.state.selected();
        return i >= 0 && i < H.state.rows().size() ? H.state.rows().get(i) : null;
    }

    static void send(String act, String value) { PacketDistributor.sendToServer(BatonPayloads.Act.of(act, value)); }

    /** marks 是空的代表這次沒有新守點，舊標示留到時間到。 */
    static void apply(BatonPayloads.State s) {
        Minecraft mc = Minecraft.getInstance();
        List<BlockPos> marks = s.marks().isEmpty() ? H.state.marks() : s.marks();
        if (!s.marks().isEmpty()) H.marksUntilMs = System.currentTimeMillis() + 4000;
        H.state = new BatonPayloads.State(s.selected(), s.formation(), s.message(), s.rows(), s.members(), marks);
        BatonMarks.set(H.holding ? s.members() : List.of());
        if (mc.screen instanceof OrgScreen screen) screen.onState(s.message());
        else if (!s.message().isBlank() && mc.player != null) mc.player.displayClientMessage(Component.literal(s.message()), true);
    }

    private static boolean holding(Minecraft mc) {
        return mc.player != null && mc.player.getMainHandItem().is(ModItems.COMMAND_BATON.get());
    }

    /** 左右鍵都在這裡攔：不挖方塊、不打人、不開箱子，改成下令。按住不放只算一次。 */
    @SubscribeEvent
    public static void onClick(InputEvent.InteractionKeyMappingTriggered event) {
        Minecraft mc = Minecraft.getInstance();
        if (!holding(mc) || !event.isAttack() && !event.isUseItem()) return;
        event.setCanceled(true);
        long now = System.currentTimeMillis();
        boolean repeat = now - H.lastClickMs < 260;
        H.lastClickMs = now;
        event.setSwingHand(!repeat);
        if (repeat) return;
        boolean shift = mc.player.isShiftKeyDown();
        if (event.isAttack()) { send("order", shift ? "STAY" : "FOLLOW"); return; }
        if (shift) { mc.setScreen(new OrgScreen(false)); return; }
        Aim aim = aim(mc, 1.0F);
        if (aim.entity() != null)
            PacketDistributor.sendToServer(new BatonPayloads.Act(aim.entity() instanceof CustomNpc ? "pick" : "attack",
                    aim.entity().getId(), BlockPos.ZERO, ""));
        else if (aim.cell() != null) PacketDistributor.sendToServer(new BatonPayloads.Act("go", 0, aim.cell(), ""));
        else mc.player.displayClientMessage(Component.literal("太遠了，指近一點的地面或怪物。"), true);
    }

    @SubscribeEvent
    public static void onScroll(InputEvent.MouseScrollingEvent event) {
        Minecraft mc = Minecraft.getInstance();
        if (!holding(mc) || mc.screen != null || !ClientWand.ctrlDown() || event.getScrollDeltaY() == 0) return;
        event.setCanceled(true);
        // 觸控板一格會拆成很多小段：累積滿 1 才換一隊；停頓或反向就重算
        double dy = event.getScrollDeltaY();
        long now = System.currentTimeMillis();
        if (now - H.scrollMs > 500 || H.scroll > 0 != dy > 0) H.scroll = 0;
        H.scrollMs = now;
        H.scroll += dy;
        if (Math.abs(H.scroll) < 1.0D) return;
        send("cycle", H.scroll > 0 ? "-1" : "1");
        H.scroll = 0;
    }

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        boolean now = holding(mc);
        if (mc.player == null) { H.state = NONE; H.holding = false; BatonMarks.set(List.of()); return; }
        if (now && !H.holding || (now || mc.screen instanceof OrgScreen) && H.tick % 40 == 0) send("state", ""); // 人數、血量兩秒更新一次
        if (!now && H.holding) BatonMarks.set(List.of());
        H.holding = now;
        H.tick++;
    }

    private static Aim aim(Minecraft mc, float pt) {
        Vec3 eye = mc.player.getEyePosition(pt), end = eye.add(mc.player.getViewVector(pt).scale(REACH));
        BlockHitResult block = mc.level.clip(new ClipContext(eye, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, mc.player));
        double wall = block.getType() == HitResult.Type.MISS ? REACH * REACH : eye.distanceToSqr(block.getLocation());
        double best = Double.MAX_VALUE;
        Entity found = null;
        for (Entity e : mc.level.getEntities(mc.player, new AABB(eye, end).inflate(1.0D),
                e -> e.isAlive() && (e instanceof Enemy || e instanceof CustomNpc && !H.state.members().contains(e.getId())))) {
            // 正在指揮的隊員圍在身邊會擋住準星，直接看穿；怪物在遠處很小，放寬一點好指
            var hit = e.getBoundingBox().inflate(e instanceof Enemy ? 0.35D : 0.0D).clip(eye, end);
            double d = hit.map(eye::distanceToSqr).orElse(Double.MAX_VALUE);
            if (e instanceof CustomNpc && d < 4.0D) continue;  // 貼在臉前的人只是擋路，不是要指他
            if (e instanceof Enemy) d -= REACH * REACH;        // 同一條線上有怪物，一定是要打怪物
            if (hit.isPresent() && eye.distanceToSqr(hit.get()) < wall && d < best) { best = d; found = e; }
        }
        if (found != null) return new Aim(found, null);
        if (block.getType() == HitResult.Type.MISS) return new Aim(null, null);
        Direction side = block.getDirection();
        return new Aim(null, block.getBlockPos().relative(side == Direction.DOWN ? Direction.DOWN : side));
    }

    /** 準星指地面：畫出每個人會站的格子（金＝隊長）；指怪物：紅框；剛下的守點：藍格留四秒。 */
    @SubscribeEvent
    public static void onRenderLevel(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        Minecraft mc = Minecraft.getInstance();
        if (!holding(mc) || mc.level == null) return;
        float pt = event.getPartialTick().getGameTimeDeltaPartialTick(true);
        H.aim = aim(mc, pt);
        Vec3 cam = event.getCamera().getPosition();
        PoseStack pose = event.getPoseStack();
        var buffers = mc.renderBuffers().bufferSource();
        VertexConsumer lines = buffers.getBuffer(RenderType.lines());
        pose.pushPose();
        pose.translate(-cam.x, -cam.y, -cam.z);
        var row = selectedRow();
        if (H.aim.entity() instanceof Enemy) {
            Entity e = H.aim.entity();
            box(pose, lines, e.getBoundingBox().move(e.getPosition(pt).subtract(e.position())).inflate(0.1D), 1.0F, 0.25F, 0.2F);
        } else if (H.aim.cell() != null && row != null && !mc.player.isShiftKeyDown()) {
            int facing = Formation.facing(mc.player.getYRot());
            for (int i = 0; i < Math.max(1, Math.min(60, row.count())); i++) {
                var s = Formation.slot(Formation.Kind.of(H.state.formation()), i, facing);
                cell(pose, lines, H.aim.cell().offset(s.dx(), 0, s.dz()), i == 0 ? 1.0F : 0.35F, i == 0 ? 0.8F : 1.0F, i == 0 ? 0.2F : 0.45F);
            }
        }
        if (System.currentTimeMillis() < H.marksUntilMs)
            for (BlockPos p : H.state.marks()) cell(pose, lines, p, 0.35F, 0.7F, 1.0F);
        pose.popPose();
        buffers.endBatch(RenderType.lines());
    }

    private static void cell(PoseStack pose, VertexConsumer lines, BlockPos p, float r, float g, float b) {
        box(pose, lines, new AABB(p.getX() + 0.15D, p.getY() + 0.03D, p.getZ() + 0.15D, p.getX() + 0.85D, p.getY() + 0.12D, p.getZ() + 0.85D), r, g, b);
    }

    private static void box(PoseStack pose, VertexConsumer lines, AABB box, float r, float g, float b) {
        LevelRenderer.renderLineBox(pose, lines, box, r, g, b, 1.0F);
    }

    @SubscribeEvent
    public static void onRenderGui(RenderGuiEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (!holding(mc) || mc.screen != null || mc.options.hideGui) return;
        var g = event.getGuiGraphics();
        int w = g.guiWidth();
        var row = selectedRow();
        String head = H.state.selected() == NO_PERMISSION ? "沒有指揮權限（需要 OP；單人模式請開作弊）"
                : row == null ? "還沒有小隊：Shift+右鍵開兵團畫面造兵"
                : "⚔ " + row.label() + "　" + row.count() + " 人　" + (row.count() > 0 ? "血 " + row.hp() + "%　" : "")
                + row.order() + "　" + Formation.Kind.of(H.state.formation()).label;
        String action = H.aim.entity() instanceof CustomNpc n ? "右鍵：改指揮" + n.getNpcName() + "那一隊"
                : H.aim.entity() != null ? "右鍵：打" + H.aim.entity().getName().getString()
                : H.aim.cell() != null ? "右鍵：去那裡守著" : "右鍵：（指近一點）";
        List<String> help = HudText.wrap(action + "　左鍵：跟我來　Shift+左鍵：待命　Shift+右鍵：畫面　Ctrl+滾輪：換隊", Math.max(80, w - 24));
        int tw = Math.max(mc.font.width(head), help.stream().mapToInt(mc.font::width).max().orElse(0));
        int h = 16 + help.size() * 11;
        UiComponents.panel(g, w / 2 - tw / 2 - 8, 6, tw + 16, h, 0);
        g.drawString(mc.font, head, w / 2 - mc.font.width(head) / 2, 10, 0xFFE08A);
        for (int i = 0; i < help.size(); i++)
            g.drawString(mc.font, help.get(i), w / 2 - mc.font.width(help.get(i)) / 2, 22 + i * 11, 0xC4CAD3);
    }
}
