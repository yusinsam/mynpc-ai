package com.example.mynpc.platform.client;

import net.minecraft.client.Minecraft;

/**
 * 只在 Client 執行的封包處理。獨立成一個類別，
 * 避免 dedicated server 載入到 Minecraft client 的東西。
 */
public final class ClientPayloadHandlers {
    private ClientPayloadHandlers() {
    }

    public static void openCreateGui(com.example.mynpc.platform.network.OpenCreateGuiPayload payload) {
        Minecraft.getInstance().setScreen(new CreateNpcScreen(
                payload.canUseAi(), payload.professionsJson(), payload.worldsJson(), payload.relationsJson()));
    }

    public static void personaResult(com.example.mynpc.platform.network.PersonaPayloads.Result payload) {
        var mc = Minecraft.getInstance();
        if (mc.screen instanceof CreateNpcScreen screen) {
            screen.applyRefined(payload.resultJson(), payload.ok());
        }
    }

    public static void batonState(com.example.mynpc.platform.network.BatonPayloads.State payload) { ClientBaton.apply(payload); }

    public static void openReviveList(String json) {
        Minecraft.getInstance().setScreen(new ReviveScreen(json));
    }

    public static void openGod(String json) {
        var mc = Minecraft.getInstance();
        if (mc.screen instanceof GodScreen god) {
            god.applySnapshot(json);
        } else {
            mc.setScreen(new GodScreen(json));
        }
    }

    public static void openChatGui(com.example.mynpc.platform.network.ChatPayloads.Open payload) {
        Minecraft.getInstance().setScreen(new ChatScreen(payload.npcUuid(), payload.npcName(),
                payload.canTrade(), payload.canHire(), payload.canRevive(), payload.hirePrice(),
                payload.tradeClosedReason(), payload.hasQuests(), payload.questActive(),
                payload.hiredByMe(), payload.hireRemainingMin()));
    }

    public static void chatReply(com.example.mynpc.platform.network.ChatPayloads.Reply payload) {
        var mc = Minecraft.getInstance();
        if (mc.screen instanceof ChatScreen chat && chat.npcUuid().equals(payload.npcUuid())) {
            chat.addLine(payload.line());
            if (payload.questState() >= 0) chat.setQuestState(payload.questState());
            if (payload.hireState() >= 0) chat.setHireState(payload.hireState());
        }
    }

    /** Server 強關對話 GUI（前搖紅線）：只關對應 NPC 的畫面，不誤關其他畫面。 */
    public static void closeChatGui(com.example.mynpc.platform.network.ChatPayloads.Close payload) {
        var mc = Minecraft.getInstance();
        if (mc.screen instanceof ChatScreen chat && chat.npcUuid().equals(payload.npcUuid())) {
            chat.forceClose();
        }
    }

    public static void openPlace(com.example.mynpc.platform.network.PlacePayloads.Open payload) {
        Minecraft.getInstance().setScreen(new PlaceScreen(payload));
    }
    public static void placeResult(com.example.mynpc.platform.network.PlacePayloads.Result payload) {
        var mc = Minecraft.getInstance();
        if ("wand".equals(payload.kind())) {
            ClientWand.applyState(payload.json());
        } else if ("route_nodes".equals(payload.kind())) {
            ClientWand.applyRouteNodes(payload.json());
        } else if ("wand_panel".equals(payload.kind())) {
            mc.setScreen(new WandModeScreen(payload.json()));
        } else if ("diagnosis".equals(payload.kind())) {
            ClientDiagnosis.apply(payload.json());
        } else if ("open_place".equals(payload.kind())) {
            mc.setScreen(PlaceScreen.openPlace(payload.json()));
        } else if ("my_places".equals(payload.kind())) {
            if (mc.screen instanceof PlaceScreen screen) screen.applyResult(payload);
            else mc.setScreen(new PlaceScreen(payload.json()));
        } else if ("selection".equals(payload.kind())) {
            ClientPlaceSelection.apply(payload.json());
        } else if (mc.screen instanceof PlaceScreen screen) {
            screen.applyResult(payload);
        } else if ("error".equals(payload.kind()) && mc.player != null) {
            mc.player.displayClientMessage(net.minecraft.network.chat.Component.literal(payload.json()), false); // 畫面關了也要看得到失敗原因
        }
    }
    public static void openEditGui(com.example.mynpc.platform.network.OpenEditGuiPayload payload) {
        Minecraft.getInstance().setScreen(new CreateNpcScreen(
                payload.npcUuid(), payload.name(), payload.persona(), payload.skinId(),
                payload.extra(), payload.canUseAi(), payload.professionsJson(), payload.worldsJson(), payload.relationsJson()));
    }
}
