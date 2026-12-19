package com.example.mynpc.platform.place;

import com.example.mynpc.MyNpcMod;
import com.example.mynpc.platform.entity.CustomNpc;
import com.example.mynpc.platform.registry.ModItems;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

/** alpha1.5 魔杖防誤觸（Server）：手持魔杖左鍵不破壞方塊、不打 NPC，
 * 右鍵 NPC 不開對話/交易，全部交 WandService 依模式分流。 */
@EventBusSubscriber(modid = MyNpcMod.MOD_ID)
public final class WandEvents {
    private WandEvents() {}
    private static boolean holdingWand(net.minecraft.world.entity.player.Player p) {
        return p.getMainHandItem().is(ModItems.PLACE_WAND.get());
    }
    @SubscribeEvent
    public static void onLeftClickBlock(PlayerInteractEvent.LeftClickBlock event) {
        if (!holdingWand(event.getEntity())) return;
        event.setCanceled(true);
        if (event.getEntity() instanceof ServerPlayer p
                && event.getAction() == PlayerInteractEvent.LeftClickBlock.Action.START)
            WandService.leftClickBlock(p, event.getPos(), p.isShiftKeyDown());
    }
    @SubscribeEvent
    public static void onAttackEntity(AttackEntityEvent event) {
        if (!holdingWand(event.getEntity())) return;
        event.setCanceled(true);
        if (event.getEntity() instanceof ServerPlayer p
                && event.getTarget() instanceof CustomNpc npc)
            WandService.leftClickNpc(p, npc);
    }
    @SubscribeEvent
    public static void onEntityInteract(PlayerInteractEvent.EntityInteract event) {
        if (!holdingWand(event.getEntity())) return;
        if (!(event.getTarget() instanceof CustomNpc npc)) return;
        event.setCanceled(true);
        if (event.getEntity() instanceof ServerPlayer p)
            WandService.rightClickNpc(p, npc, p.isShiftKeyDown());
    }
}
