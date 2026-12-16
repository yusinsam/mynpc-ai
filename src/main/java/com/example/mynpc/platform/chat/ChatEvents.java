package com.example.mynpc.platform.chat;

import com.example.mynpc.MyNpcMod;
import com.example.mynpc.platform.entity.CustomNpc;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.ServerChatEvent;

import java.util.UUID;

/**
 * 右鍵 NPC 後，玩家打的聊天訊息改成對 NPC 說話（不廣播給全服）。
 * 沒在對話模式的聊天完全不受影響。
 */
@EventBusSubscriber(modid = MyNpcMod.MOD_ID)
public final class ChatEvents {
    private ChatEvents() {
    }

    @SubscribeEvent
    public static void onServerChat(ServerChatEvent event) {
        ServerPlayer player = event.getPlayer();
        UUID npcId = ChatService.pendingNpc(player);
        if (npcId == null) {
            return;
        }
        ServerLevel level = player.serverLevel();
        Entity entity = level.getEntity(npcId);
        if (!(entity instanceof CustomNpc npc)) {
            // 1.10：對話對象消失時也要取消事件，私聊不能變全服廣播
            event.setCanceled(true);
            ChatService.stopConversation(player);
            player.sendSystemMessage(net.minecraft.network.chat.Component.literal(
                    "（對話對象不在附近，這句話沒有送出）"));
            return;
        }
        event.setCanceled(true);
        String text = event.getRawText();
        // 私人對話：回音進對話 GUI，不進世界聊天欄（舊路徑殘留）
        if (ChatService.isGuiOpen(player, npc)) {
            net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                    new com.example.mynpc.platform.network.ChatPayloads.Reply(
                            npc.getUUID().toString(), "<你> " + text));
        } else {
            player.sendSystemMessage(net.minecraft.network.chat.Component.literal(
                    "<" + player.getGameProfile().getName() + "> " + text));
        }
        ChatService.talk(player.getServer(), player, npc, text);
    }
}
