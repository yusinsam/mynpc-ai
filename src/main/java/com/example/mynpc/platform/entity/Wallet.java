package com.example.mynpc.platform.entity;

import com.example.mynpc.core.Payment;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/** ANCHOR 玩家付錢與收東西的唯一入口：僱傭、復活、隨機事件都走這裡（原版交易格子不算）。 */
public final class Wallet {
    private Wallet() {}

    /** 手上那疊先扣，再扣背包，最後副手。 */
    private static List<ItemStack> stacks(ServerPlayer player, Item item) {
        List<ItemStack> out = new ArrayList<>();
        ItemStack hand = player.getMainHandItem();
        if (hand.is(item)) out.add(hand);
        for (ItemStack st : player.getInventory().items) if (st != hand && st.is(item)) out.add(st);
        if (player.getOffhandItem().is(item)) out.add(player.getOffhandItem());
        return out;
    }

    public static int count(ServerPlayer player, Item item) {
        return stacks(player, item).stream().mapToInt(ItemStack::getCount).sum();
    }

    /** 扣得滿才扣；不夠回 false 而且一個都不動。 */
    public static boolean take(ServerPlayer player, Item item, int count) {
        List<ItemStack> from = stacks(player, item);
        int[] plan = Payment.plan(from.stream().mapToInt(ItemStack::getCount).toArray(), count);
        if (plan.length != from.size() || count > 0 && plan.length == 0) return false;
        for (int i = 0; i < plan.length; i++) from.get(i).shrink(plan[i]);
        return true;
    }

    /** 給東西：背包放不下就掉在腳邊。一次一疊，超過一疊的退款才不會變成存不起來的掉落物。 */
    public static void give(ServerPlayer player, Item item, int count) {
        for (int left = count; left > 0; ) {
            ItemStack stack = new ItemStack(item, Math.min(left, item.getDefaultMaxStackSize()));
            left -= stack.getCount();
            if (!player.getInventory().add(stack)) player.drop(stack, false);
        }
    }
}
