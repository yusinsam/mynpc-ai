package com.example.mynpc.platform.item;

import com.example.mynpc.platform.network.PlacePayloads;
import com.example.mynpc.platform.place.WandService;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.network.PacketDistributor;

/** 認領魔杖：圈房子、認領店面、點站位。一般玩家的點擊由 ClientWand 攔下、送「指到哪一格」；
 * 這裡的 useOn／use 是 Client 沒攔到時的後備。只讀座標不改任何方塊；OP2 才有效。 */
public class PlaceWandItem extends Item {
    public PlaceWandItem(Properties props) { super(props); }
    /** 附魔光效：一眼跟木棍區分（不用真附魔，砂輪剝不掉）。 */
    @Override public boolean isFoil(ItemStack stack) { return true; }
    @Override public void appendHoverText(ItemStack stack, TooltipContext ctx,
            java.util.List<Component> lines, net.minecraft.world.item.TooltipFlag flag) {
        lines.add(Component.literal("對房子按右鍵：自動圈好；再按一次：認領"));
        lines.add(Component.literal("對已認領的店按右鍵：派人、點站位、改名"));
        lines.add(Component.literal("Ctrl+滾輪：換模式　Shift+右鍵：選單和復原"));
    }
    @Override public InteractionResult useOn(UseOnContext ctx) {
        // 只認主手：副手拿魔杖不觸發，也不擋主手物品正常使用
        if (ctx.getHand() != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        if (ctx.getPlayer() instanceof ServerPlayer player && !ctx.getLevel().isClientSide)
            WandService.rightClickBlock(player, ctx.getClickedPos(), player.isShiftKeyDown());
        return InteractionResult.SUCCESS;
    }
    @Override public InteractionResultHolder<ItemStack> use(Level level, Player player,
            InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (hand != InteractionHand.MAIN_HAND)
            return InteractionResultHolder.pass(stack);
        if (player instanceof ServerPlayer sp && !level.isClientSide) {
            if (player.isShiftKeyDown())
                PacketDistributor.sendToPlayer(sp,
                        new PlacePayloads.Result("wand_panel", WandService.modeOf(sp.getUUID()).name()));
            else
                WandService.sendState(sp);
        }
        return InteractionResultHolder.success(stack);
    }
}
