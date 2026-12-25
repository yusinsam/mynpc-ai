package com.example.mynpc.platform.item;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;

/**
 * 指揮棒：對兵團下令。點擊由 client/ClientBaton 攔下來算出遠處指到什麼，
 * 再交 org/BatonService 驗證執行；拿著它不會挖方塊、不會打人。
 */
public class CommandBatonItem extends Item {
    public CommandBatonItem(Properties props) { super(props); }

    @Override public boolean canAttackBlock(BlockState state, Level level, BlockPos pos, Player player) { return false; }

    @Override public void appendHoverText(ItemStack stack, TooltipContext ctx, List<Component> lines,
                                          net.minecraft.world.item.TooltipFlag flag) {
        for (String s : new String[]{"左鍵：跟我來", "右鍵地面：去那裡列隊守著", "右鍵怪物：集火",
                "右鍵隊員：改指揮他那一隊", "Shift+左鍵：原地待命", "Shift+右鍵：開兵團畫面", "Ctrl+滾輪：換隊"})
            lines.add(Component.literal(s).withStyle(net.minecraft.ChatFormatting.GRAY));
    }
}
