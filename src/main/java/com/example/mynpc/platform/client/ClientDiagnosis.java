package com.example.mynpc.platform.client;

import com.example.mynpc.MyNpcMod;
import com.example.mynpc.core.HudText;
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

/** Slice 1 一行診斷 HUD：OP 手持魔杖、準星指 NPC（<=16格），Server 回一行白話。
 * 節流：C2S 最小間隔 5 ticks，目標改變也受節流（延到間隔滿才送，不連發）；
 * 同目標每 10 ticks 刷新。目標消失立刻清 line，不留舊診斷。
 * 顯示分工：魔杖操作訊息走聊天（PlaceWandItem sendSystemMessage），
 * 診斷走 HUD 頂部，兩者不互蓋。 */
@EventBusSubscriber(modid = MyNpcMod.MOD_ID, value = Dist.CLIENT)
public final class ClientDiagnosis {
    private static final int MIN_INTERVAL_TICKS = 5;
    private static final int REFRESH_TICKS = 10;
    private static String line = "";
    private static long lineUntil = 0;
    private static UUID lastTarget = null;
    private static long tick = 0;
    private static long lastSentTick = -MIN_INTERVAL_TICKS;
    private ClientDiagnosis() {}

    public static void apply(String text) {
        line = text == null ? "" : text;
        lineUntil = System.currentTimeMillis() + 3000;
    }
    private static void clear() {
        line = "";
        lineUntil = 0;
        lastTarget = null;
    }
    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post event) {
        tick++;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) { clear(); return; }
        if (mc.screen != null) { clear(); return; }
        if (!mc.player.getMainHandItem().is(ModItems.PLACE_WAND.get())) { clear(); return; }
        UUID target = null;
        if (mc.hitResult instanceof EntityHitResult ehr
                && ehr.getEntity() instanceof CustomNpc npc
                && mc.player.distanceTo(npc) <= 16.0D) target = npc.getUUID();
        if (target == null) { clear(); return; }
        boolean changed = !target.equals(lastTarget);
        long sinceSent = tick - lastSentTick;
        // 最小間隔 5 ticks：目標剛改變但間隔未滿就先等，lastTarget 不更新，
        // 下一 tick 仍視為 changed，間隔滿立刻補送新目標。
        if (sinceSent < MIN_INTERVAL_TICKS) return;
        if (changed || sinceSent >= REFRESH_TICKS) {
            lastTarget = target;
            lastSentTick = tick;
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
        var lines = HudText.wrap(line, Math.max(80, w - 16));
        int tw = Math.min(lines.stream().mapToInt(mc.font::width).max().orElse(0), w - 12);
        int y = ClientWand.hudBottom + 2;
        g.fill(w / 2 - tw / 2 - 6, y, w / 2 + tw / 2 + 6, y + lines.size() * 11 + 5, 0xA0000000);
        for (int i = 0; i < lines.size(); i++)
            g.drawString(mc.font, lines.get(i), w / 2 - mc.font.width(lines.get(i)) / 2, y + 3 + i * 11, 0xFFFFFF);
    }
}
