package com.example.mynpc.platform.place;

import com.example.mynpc.MyNpcMod;
import com.example.mynpc.platform.entity.CustomNpc;
import com.example.mynpc.platform.registry.ModItems;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

/** alpha1.5 魔杖防誤觸（Server）：手持魔杖左鍵不破壞方塊、不打 NPC，
 * 右鍵不開箱/門/按鈕等互動方塊、不開對話/交易，全部交 WandService 依模式分流。
 * 只認主手魔杖；副手拿魔杖不攔截。 */
@EventBusSubscriber(modid = MyNpcMod.MOD_ID)
public final class WandEvents {
    private WandEvents() {}
    static boolean holdingWand(net.minecraft.world.entity.player.Player p) {
        return p.getMainHandItem().is(ModItems.PLACE_WAND.get());
    }
    @SubscribeEvent
    public static void onLeftClickBlock(PlayerInteractEvent.LeftClickBlock event) {
        if (event.getHand() != InteractionHand.MAIN_HAND) return;
        if (!holdingWand(event.getEntity())) return;
        event.setCanceled(true);
        if (event.getEntity() instanceof ServerPlayer p
                && event.getAction() == PlayerInteractEvent.LeftClickBlock.Action.START)
            WandService.leftClickBlock(p, event.getPos(), p.isShiftKeyDown());
    }
    /** 右鍵方塊先攔截：箱子/門/按鈕/床等互動方塊不被魔杖誤觸，
     * 直接交 WandService（useOn 同 tick 重複觸發由 WandService 去重）。 */
    @SubscribeEvent
    public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        if (event.getHand() != InteractionHand.MAIN_HAND) return;
        if (!holdingWand(event.getEntity())) return;
        event.setCanceled(true);
        if (event.getEntity() instanceof ServerPlayer p)
            WandService.rightClickBlock(p, event.getPos(), p.isShiftKeyDown());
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
        if (event.getHand() != InteractionHand.MAIN_HAND) return;
        if (!holdingWand(event.getEntity())) return;
        if (!(event.getTarget() instanceof CustomNpc npc)) return;
        event.setCanceled(true);
        if (event.getEntity() instanceof ServerPlayer p)
            WandService.rightClickNpc(p, npc, p.isShiftKeyDown());
    }
    /** 登出清魔杖 session＋站位指定，不殘留到下次登入。 */
    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        WandService.clearSession(event.getEntity().getUUID());
        com.example.mynpc.platform.org.BatonService.forget(event.getEntity().getUUID());
    }
    /** 換維度取消站位指定與角1（綁維度，不跨維度亂設）。 */
    @SubscribeEvent
    public static void onChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        PlaceService.cancelStandMode(event.getEntity().getUUID());
        if (event.getEntity() instanceof ServerPlayer p) WandService.onDimensionChanged(p);
    }
}
