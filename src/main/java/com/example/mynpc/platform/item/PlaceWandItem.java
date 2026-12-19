package com.example.mynpc.platform.item;

import com.example.mynpc.platform.network.PlacePayloads;
import com.example.mynpc.platform.place.PlaceService;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.UseOnContext;
import net.neoforged.neoforge.network.PacketDistributor;

/** Slice 1 認領魔杖（PLACE 模式）：點兩對角圈建築，蹲下點=中心半徑 8。
 * 只讀座標不改任何方塊；OP2 才有效。手持時準星診斷自動開啟。
 * 顯示分工：魔杖操作訊息走聊天（sendSystemMessage），診斷走 HUD 頂部
 * （ClientDiagnosis），兩者不互蓋。 */
public class PlaceWandItem extends Item {
    public PlaceWandItem(Properties props) { super(props); }
    @Override public InteractionResult useOn(UseOnContext ctx) {
        if (ctx.getPlayer() instanceof ServerPlayer player && !ctx.getLevel().isClientSide) {
            String msg = PlaceService.wandClick(player, ctx.getClickedPos(), player.isShiftKeyDown());
            player.sendSystemMessage(Component.literal("【認領魔杖】" + msg));
            PlaceService.Bounds b = PlaceService.pending(player.getUUID());
            // 選區視覺化：第一角點金色標記＋準星預覽框；圈好後整框顯示
            var cp = ctx.getClickedPos();
            if (msg.startsWith("第一個角")) {
                PacketDistributor.sendToPlayer(player, new PlacePayloads.Result("selection",
                        "{\"mode\":\"corner\",\"x\":" + cp.getX() + ",\"y\":" + cp.getY()
                        + ",\"z\":" + cp.getZ() + "}"));
            }
            if (b != null && (msg.startsWith("圈好了") || msg.startsWith("已用中心"))) {
                PacketDistributor.sendToPlayer(player, new PlacePayloads.Result("selection",
                        "{\"mode\":\"applied\",\"minX\":" + b.min().getX()
                        + ",\"minY\":" + b.min().getY() + ",\"minZ\":" + b.min().getZ()
                        + ",\"maxX\":" + b.max().getX() + ",\"maxY\":" + b.max().getY()
                        + ",\"maxZ\":" + b.max().getZ() + "}"));
                PacketDistributor.sendToPlayer(player, new PlacePayloads.Open(
                        b.min().getX(), b.min().getY(), b.min().getZ(),
                        b.max().getX(), b.max().getY(), b.max().getZ()));
            }
            return InteractionResult.SUCCESS;
        }
        return InteractionResult.SUCCESS;
    }
}
