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

/** alpha1.5 編輯魔杖（5 模式）：診斷/建築/點位/路線/綁定，預設診斷防誤觸。
 * Ctrl+滾輪切模式、Shift+右鍵空氣開快選面板、診斷模式左鍵選 NPC。
 * 只讀座標不改任何方塊；OP2 才有效。左鍵防破壞/防打人見 WandEvents。 */
public class PlaceWandItem extends Item {
    public PlaceWandItem(Properties props) { super(props); }
    /** 附魔光效：一眼跟木棍區分（不用真附魔，砂輪剝不掉）。 */
    @Override public boolean isFoil(ItemStack stack) { return true; }
    @Override public void appendHoverText(ItemStack stack, TooltipContext ctx,
            java.util.List<Component> lines, net.minecraft.world.item.TooltipFlag flag) {
        lines.add(Component.literal("Ctrl＋滾輪切模式（看狀態/圈房子/設站位/巡邏路線/派人上班）"));
        lines.add(Component.literal("左鍵設定、右鍵移除（站位與alpha1.3相反）"));
        lines.add(Component.literal("Shift+右鍵空氣快選面板（復原在面板裡）"));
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
