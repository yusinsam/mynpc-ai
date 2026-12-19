package com.example.mynpc.platform.client;

import com.example.mynpc.MyNpcMod;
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
import org.joml.Vector3f;

/** 魔杖選區視覺化（alpha1.2）：粒子邊框讓玩家直觀看到圈了哪裡。
 * 第一角點後：金色角點標記＋綠色預覽框跟著準星即時變；
 * 蹲下拿魔杖指建築：黃色半徑 8 預覽框；圈好/認領套用後藍框顯示 6 秒。 */
@EventBusSubscriber(modid = MyNpcMod.MOD_ID, value = Dist.CLIENT)
public final class ClientPlaceSelection {
    private static BlockPos corner = null;
    private static BlockPos appliedMin = null, appliedMax = null;
    private static long appliedUntil = 0;
    private static BlockPos standMark = null;
    private static long standUntil = 0;
    private static long tick = 0;
    private ClientPlaceSelection() {}

    public static void apply(String json) {
        try {
            var o = JsonParser.parseString(json).getAsJsonObject();
            String mode = o.has("mode") ? o.get("mode").getAsString() : "";
            if ("corner".equals(mode)) {
                corner = new BlockPos(o.get("x").getAsInt(), o.get("y").getAsInt(), o.get("z").getAsInt());
            } else if ("applied".equals(mode)) {
                corner = null;
                appliedMin = new BlockPos(o.get("minX").getAsInt(), o.get("minY").getAsInt(), o.get("minZ").getAsInt());
                appliedMax = new BlockPos(o.get("maxX").getAsInt(), o.get("maxY").getAsInt(), o.get("maxZ").getAsInt());
                appliedUntil = System.currentTimeMillis() + 6000;
            } else if ("stand".equals(mode)) {
                standMark = new BlockPos(o.get("x").getAsInt(), o.get("y").getAsInt(), o.get("z").getAsInt());
                standUntil = System.currentTimeMillis() + 10000;
            } else if ("clear".equals(mode)) {
                corner = null; appliedMin = appliedMax = null;
            }
        } catch (Exception ignored) {}
    }

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post event) {
        tick++;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || tick % 4 != 0) return;
        boolean wand = mc.player.getMainHandItem().is(ModItems.PLACE_WAND.get());
        if (!wand && System.currentTimeMillis() > appliedUntil) { corner = null; return; }
        // 已套用藍框
        if (appliedMin != null && System.currentTimeMillis() <= appliedUntil)
            box(mc, appliedMin, appliedMax, 0.2f, 0.6f, 1.0f);
        if (standMark != null && System.currentTimeMillis() <= standUntil)
            marker(mc, standMark, 1.0f, 0.3f, 0.9f); // 粉紅站位標記
        if (!wand) return;
        BlockPos hit = mc.hitResult instanceof BlockHitResult bhr ? bhr.getBlockPos() : null;
        if (corner != null) {
            marker(mc, corner, 1.0f, 0.8f, 0.1f); // 金色第一角
            if (hit != null) box(mc, min(corner, hit), max(corner, hit), 0.2f, 1.0f, 0.3f); // 綠預覽
        } else if (mc.player.isShiftKeyDown() && hit != null) {
            box(mc, hit.offset(-8, -3, -8), hit.offset(8, 5, 8), 1.0f, 0.9f, 0.2f); // 黃半徑預覽
        }
    }
    private static BlockPos min(BlockPos a, BlockPos b) {
        return new BlockPos(Math.min(a.getX(), b.getX()), Math.min(a.getY(), b.getY()), Math.min(a.getZ(), b.getZ()));
    }
    private static BlockPos max(BlockPos a, BlockPos b) {
        return new BlockPos(Math.max(a.getX(), b.getX()), Math.max(a.getY(), b.getY()), Math.max(a.getZ(), b.getZ()));
    }
    private static void marker(Minecraft mc, BlockPos p, float r, float g, float b) {
        var dust = new DustParticleOptions(new Vector3f(r, g, b), 1.4f);
        for (int i = 0; i <= 4; i++)
            mc.level.addParticle(dust, p.getX() + 0.5, p.getY() + i * 0.5, p.getZ() + 0.5, 0, 0, 0);
    }
    /** 12 條邊粒子框（步長 1 格，大框自動放寬步長防粒子爆量）。 */
    private static void box(Minecraft mc, BlockPos mn, BlockPos mx, float r, float g, float b) {
        var dust = new DustParticleOptions(new Vector3f(r, g, b), 1.2f);
        double x0 = mn.getX(), y0 = mn.getY(), z0 = mn.getZ();
        double x1 = mx.getX() + 1, y1 = mx.getY() + 1, z1 = mx.getZ() + 1;
        double step = Math.max(1.0, Math.max(x1 - x0, Math.max(y1 - y0, z1 - z0)) / 24.0);
        for (double x = x0; x <= x1; x += step) {
            edge(mc, dust, x, y0, z0); edge(mc, dust, x, y1, z0);
            edge(mc, dust, x, y0, z1); edge(mc, dust, x, y1, z1);
        }
        for (double y = y0; y <= y1; y += step) {
            edge(mc, dust, x0, y, z0); edge(mc, dust, x1, y, z0);
            edge(mc, dust, x0, y, z1); edge(mc, dust, x1, y, z1);
        }
        for (double z = z0; z <= z1; z += step) {
            edge(mc, dust, x0, y0, z); edge(mc, dust, x1, y0, z);
            edge(mc, dust, x0, y1, z); edge(mc, dust, x1, y1, z);
        }
    }
    private static void edge(Minecraft mc, DustParticleOptions dust, double x, double y, double z) {
        mc.level.addParticle(dust, x, y, z, 0, 0, 0);
    }
}
