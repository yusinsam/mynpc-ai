package com.example.mynpc.platform.client;

import com.example.mynpc.MyNpcMod;
import com.example.mynpc.platform.entity.CustomNpc;
import com.example.mynpc.platform.network.PlacePayloads;
import com.example.mynpc.platform.registry.ModItems;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.EntityHitResult;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import java.util.UUID;

/** Slice 1 一行診斷 HUD：OP 手持魔杖、準星指 NPC（<=16格），
 * 目標改變立刻拉取、否則每 10 ticks 拉取，Server 回一行白話。 */
@EventBusSubscriber(modid = MyNpcMod.MOD_ID, value = Dist.CLIENT)
public final class ClientDiagnosis {
    private static String line = "";
    private static long lineUntil = 0;
    private static UUID lastTarget = null;
    private static int tick = 0;
    private ClientDiagnosis() {}

    public static void apply(String text) {
        line = text == null ? "" : text;
        lineUntil = System.currentTimeMillis() + 3000;
    }
    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.screen != null) return;
        if (!mc.player.getMainHandItem().is(ModItems.PLACE_WAND.get())) { lastTarget = null; return; }
        UUID target = null;
        if (mc.hitResult instanceof EntityHitResult ehr
                && ehr.getEntity() instanceof CustomNpc npc
                && mc.player.distanceTo(npc) <= 16.0D) target = npc.getUUID();
        if (target == null) { lastTarget = null; return; }
        boolean changed = !target.equals(lastTarget);
        lastTarget = target;
        if (changed || ++tick % 10 == 0) {
            PacketDistributor.sendToServer(new PlacePayloads.Action("diagnose",
                    "{\"npcUuid\":\"" + target + "\"}"));
        }
    }
    @SubscribeEvent
    public static void onRender(RenderGuiEvent.Post event) {
        if (line.isBlank() || System.currentTimeMillis() > lineUntil) return;
        Minecraft mc = Minecraft.getInstance();
        var g = event.getGuiGraphics();
        int w = mc.getWindow().getGuiScaledWidth();
        int tw = mc.font.width(line);
        g.fill(w / 2 - tw / 2 - 6, 8, w / 2 + tw / 2 + 6, 24, 0xA0000000);
        g.drawString(mc.font, line, w / 2 - tw / 2, 12, 0xFFFFFF);
    }
}
