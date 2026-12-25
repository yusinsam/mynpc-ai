package com.example.mynpc.platform.client;

import com.example.mynpc.MyNpcMod;
import com.example.mynpc.core.ClaimBox;
import com.example.mynpc.core.WandMode;
import com.example.mynpc.platform.place.PlaceService;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

/**
 * 認領魔杖在世界裡畫的線：金框＝已認領（附店名）、藍框＝圈好還沒存（黃色那面可以推拉）、
 * 綠框＝點對角的預覽（太大變紅）、紫格＝巡邏點、綠／紅格＝這裡能不能站、粉紅格＝剛設好的站位。
 */
@EventBusSubscriber(modid = MyNpcMod.MOD_ID, value = Dist.CLIENT)
public final class ClientPlaceSelection {
    private ClientPlaceSelection() {}

    private static final class Marks {
        ClaimBox applied;
        BlockPos stand;
        long appliedUntil, standUntil;
    }
    private static final Marks M = new Marks();

    static void apply(String json) {
        JsonObject o = JsonParser.parseString(json).getAsJsonObject();
        String mode = o.get("mode").getAsString();
        if ("applied".equals(mode)) {
            M.applied = new ClaimBox(o.get("minX").getAsInt(), o.get("minY").getAsInt(), o.get("minZ").getAsInt(),
                    o.get("maxX").getAsInt(), o.get("maxY").getAsInt(), o.get("maxZ").getAsInt());
            M.appliedUntil = System.currentTimeMillis() + 6000;
        } else if ("stand".equals(mode)) {
            M.stand = new BlockPos(o.get("x").getAsInt(), o.get("y").getAsInt(), o.get("z").getAsInt());
            M.standUntil = System.currentTimeMillis() + 10000;
        }
    }

    @SubscribeEvent
    public static void onRenderLevel(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        Minecraft mc = Minecraft.getInstance();
        long now = System.currentTimeMillis();
        boolean wand = ClientWand.holding();
        if (mc.level == null || !wand && now > M.appliedUntil && now > M.standUntil) return;
        Vec3 cam = event.getCamera().getPosition();
        PoseStack pose = event.getPoseStack();
        var buffers = mc.renderBuffers().bufferSource();
        pose.pushPose();
        pose.translate(-cam.x, -cam.y, -cam.z);
        VertexConsumer lines = buffers.getBuffer(RenderType.lines());
        if (M.applied != null && now < M.appliedUntil) box(pose, lines, M.applied, 0.06D, 0.35F, 1.0F, 0.45F);
        if (M.stand != null && now < M.standUntil) spot(pose, lines, M.stand, 1.0F, 0.4F, 0.9F);
        if (wand) drawWand(mc, pose, lines);
        buffers.endBatch(RenderType.lines());
        ClaimBox draft = ClientWand.draft();
        if (wand && draft != null && ClientWand.mode() == WandMode.PLACE && ClientWand.aimed().face() >= 0) {
            AABB face = face(draft, ClientWand.aimed().face(), cam);
            LevelRenderer.addChainedFilledBoxVertices(pose, buffers.getBuffer(RenderType.debugFilledBox()),
                    face.minX, face.minY, face.minZ, face.maxX, face.maxY, face.maxZ, 1.0F, 0.85F, 0.25F, 0.28F);
            buffers.endBatch(RenderType.debugFilledBox());
        }
        if (wand) for (ClientWand.Saved s : ClientWand.places()) name(mc, pose, buffers, event.getCamera(), s);
        pose.popPose();
        buffers.endBatch();
    }

    private static void drawWand(Minecraft mc, PoseStack pose, VertexConsumer lines) {
        for (ClientWand.Saved s : ClientWand.places()) box(pose, lines, s.box(), 0.03D, 1.0F, 0.78F, 0.25F);
        BlockPos at = ClientWand.aimed().pos();
        WandMode mode = ClientWand.mode();
        if (mode == WandMode.PLACE) {
            ClaimBox corner = ClientWand.corner(), preview = ClientWand.preview();
            if (at != null) LevelRenderer.renderLineBox(pose, lines, new AABB(at).inflate(0.004D), 1.0F, 1.0F, 1.0F, 0.8F);
            if (corner != null) {
                boolean ok = !preview.tooBig();
                box(pose, lines, preview, 0.04D, ok ? 0.3F : 1.0F, ok ? 1.0F : 0.25F, ok ? 0.4F : 0.2F);
                box(pose, lines, corner, 0.02D, 1.0F, 0.85F, 0.2F);
            } else if (ClientWand.draft() != null) box(pose, lines, ClientWand.draft(), 0.05D, 0.3F, 0.8F, 1.0F);
        } else if (mode == WandMode.SPOT || mode == WandMode.ROUTE) {
            for (BlockPos p : ClientWand.route()) spot(pose, lines, p, 0.75F, 0.4F, 1.0F);
            if (at == null) return;
            BlockPos feet = !PlaceService.isFlatStand(mc.level, at.above()) && PlaceService.isFlatStand(mc.level, at) ? at : at.above();
            boolean ok = PlaceService.isFlatStand(mc.level, feet); // 和 Server 同一套判定，亮綠燈就一定點得下去
            spot(pose, lines, feet, ok ? 0.3F : 1.0F, ok ? 1.0F : 0.25F, ok ? 0.4F : 0.2F);
        }
    }

    private static void box(PoseStack pose, VertexConsumer lines, ClaimBox b, double grow, float r, float g, float bl) {
        LevelRenderer.renderLineBox(pose, lines, new AABB(b.minX(), b.minY(), b.minZ(), b.maxX() + 1, b.maxY() + 1, b.maxZ() + 1).inflate(grow), r, g, bl, 1.0F);
    }
    /** 一個人站的位置：腳下一片加上一個人高的框，遠遠也看得到。 */
    private static void spot(PoseStack pose, VertexConsumer lines, BlockPos p, float r, float g, float b) {
        LevelRenderer.renderLineBox(pose, lines, new AABB(p.getX() + 0.1D, p.getY() + 0.02D, p.getZ() + 0.1D, p.getX() + 0.9D, p.getY() + 0.1D, p.getZ() + 0.9D), r, g, b, 1.0F);
        LevelRenderer.renderLineBox(pose, lines, new AABB(p.getX() + 0.3D, p.getY() + 0.1D, p.getZ() + 0.3D, p.getX() + 0.7D, p.getY() + 1.8D, p.getZ() + 0.7D), r, g, b, 0.7F);
    }

    /** 可以推拉的那一面。人在框裡面時往內縮一格多，不然會被牆擋住看不到。 */
    private static AABB face(ClaimBox b, int face, Vec3 eye) {
        AABB all = new AABB(b.minX(), b.minY(), b.minZ(), b.maxX() + 1, b.maxY() + 1, b.maxZ() + 1);
        double out = all.contains(eye) ? -1.05D : 0.05D;
        return switch (face) {
            case 0 -> new AABB(all.minX, all.minY - out, all.minZ, all.maxX, all.minY - out + 0.01D, all.maxZ);
            case 1 -> new AABB(all.minX, all.maxY + out, all.minZ, all.maxX, all.maxY + out + 0.01D, all.maxZ);
            case 2 -> new AABB(all.minX, all.minY, all.minZ - out, all.maxX, all.maxY, all.minZ - out + 0.01D);
            case 3 -> new AABB(all.minX, all.minY, all.maxZ + out, all.maxX, all.maxY, all.maxZ + out + 0.01D);
            case 4 -> new AABB(all.minX - out, all.minY, all.minZ, all.minX - out + 0.01D, all.maxY, all.maxZ);
            default -> new AABB(all.maxX + out, all.minY, all.minZ, all.maxX + out + 0.01D, all.maxY, all.maxZ);
        };
    }

    private static void name(Minecraft mc, PoseStack pose, MultiBufferSource.BufferSource buffers, Camera cam, ClientWand.Saved s) {
        double x = (s.box().minX() + s.box().maxX() + 1) / 2.0D, y = s.box().maxY() + 1.9D, z = (s.box().minZ() + s.box().maxZ() + 1) / 2.0D;
        double dist = Math.sqrt(cam.getPosition().distanceToSqr(x, y, z));
        float scale = 0.025F * (float) Math.max(1.0D, Math.min(5.0D, dist / 7.0D)); // 遠的放大一點，不然看不清
        String text = "🏪 " + s.name() + (s.people() > 0 ? "・" + s.people() + " 人" : "・還沒派人");
        pose.pushPose();
        pose.translate(x, y, z);
        pose.mulPose(cam.rotation());
        pose.scale(scale, -scale, scale);
        float left = -mc.font.width(text) / 2.0F;
        // 底色會蓋在同一次畫的字上面，所以先畫底、再畫字
        mc.font.drawInBatch(text, left, 0, 0x20FFE08A, false, pose.last().pose(), buffers, Font.DisplayMode.SEE_THROUGH, 0xA0171A1F, 0xF000F0);
        buffers.endBatch();
        mc.font.drawInBatch(text, left, 0, 0xFFFFE08A, false, pose.last().pose(), buffers, Font.DisplayMode.SEE_THROUGH, 0, 0xF000F0);
        buffers.endBatch();
        pose.popPose();
    }
}
