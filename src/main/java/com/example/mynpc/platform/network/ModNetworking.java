package com.example.mynpc.platform.network;

import com.example.mynpc.MyNpcMod;
import com.example.mynpc.platform.client.ClientPayloadHandlers;
import com.example.mynpc.platform.entity.CustomNpc;
import com.example.mynpc.platform.spawn.NpcSpawner;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/**
 * 封包註冊（NeoForge 1.21.1 寫法：RegisterPayloadHandlersEvent + PayloadRegistrar）。
 * - CreateNpcPayload：Client → Server，GUI 確認後在玩家位置生成 NPC。
 * - OpenCreateGuiPayload：Server → Client，/mynpc create 叫 Client 開 GUI。
 */
@EventBusSubscriber(modid = MyNpcMod.MOD_ID, bus = EventBusSubscriber.Bus.MOD)
public final class ModNetworking {
    private ModNetworking() {
    }

    @SubscribeEvent
    public static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar("1");
        registrar.playToServer(CreateNpcPayload.TYPE, CreateNpcPayload.STREAM_CODEC,
                ModNetworking::handleCreateNpc);
        registrar.playToClient(OpenCreateGuiPayload.TYPE, OpenCreateGuiPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(
                        () -> ClientPayloadHandlers.openCreateGui(payload.canUseAi(), payload.professionsJson())));
        registrar.playToServer(EditNpcPayload.TYPE, EditNpcPayload.STREAM_CODEC,
                ModNetworking::handleEditNpc);
        registrar.playToClient(OpenEditGuiPayload.TYPE, OpenEditGuiPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(
                        () -> ClientPayloadHandlers.openEditGui(payload)));
        // 1.6 上帝視角
        registrar.playToClient(GodPayloads.Snapshot.TYPE, GodPayloads.Snapshot.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(
                        () -> ClientPayloadHandlers.openGod(payload.json())));
        registrar.playToServer(GodPayloads.Request.TYPE, GodPayloads.Request.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer player) {
                        com.example.mynpc.platform.god.GodService.handleRequest(player, payload);
                    }
                }));
        // 1.6.1 對話 GUI
        registrar.playToClient(ChatPayloads.Open.TYPE, ChatPayloads.Open.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(
                        () -> ClientPayloadHandlers.openChatGui(payload)));
        registrar.playToClient(ChatPayloads.Reply.TYPE, ChatPayloads.Reply.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(
                        () -> ClientPayloadHandlers.chatReply(payload)));
        registrar.playToClient(ChatPayloads.Close.TYPE, ChatPayloads.Close.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(
                        () -> ClientPayloadHandlers.closeChatGui(payload)));
        registrar.playToServer(ChatPayloads.Send.TYPE, ChatPayloads.Send.STREAM_CODEC,
                ModNetworking::handleChatGuiSend);
        registrar.playToServer(GodPayloads.Action.TYPE, GodPayloads.Action.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer player) {
                        com.example.mynpc.platform.god.GodService.handleAction(player, payload);
                    }
                }));
        // 1.7 AI 完善＋免指令選單＋復活選單
        registrar.playToServer(PersonaPayloads.Request.TYPE, PersonaPayloads.Request.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer player) {
                        if (!player.hasPermissions(2)) {
                            net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                                    new PersonaPayloads.Result(
                                            "{\"error\":\"需要 OP 權限（單人請開作弊）才能用 AI 完善。\"}", false));
                            return;
                        }
                        com.example.mynpc.platform.chat.ChatService.refinePersona(player, payload.draftJson());
                    }
                }));
        registrar.playToClient(PersonaPayloads.Result.TYPE, PersonaPayloads.Result.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(
                        () -> ClientPayloadHandlers.personaResult(payload)));
        registrar.playToServer(MenuPayloads.Action.TYPE, MenuPayloads.Action.STREAM_CODEC,
                ModNetworking::handleMenuAction);
        registrar.playToClient(MenuPayloads.ReviveList.TYPE, MenuPayloads.ReviveList.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(
                        () -> ClientPayloadHandlers.openReviveList(payload.json())));
    }

    /** 1.7 免指令選單：create/god/revive_list/revive_pick/help，Server 驗權限與距離。 */
    private static void handleMenuAction(MenuPayloads.Action payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) return;
            switch (payload.action() == null ? "" : payload.action()) {
                case "create" -> {
                    if (!player.hasPermissions(2)) {
                        player.sendSystemMessage(Component.literal(
                                "創建 NPC 需要 OP 權限。單人模式：按 Esc → 對區域網路開放 → 允許作弊。"));
                        return;
                    }
                    net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                            new OpenCreateGuiPayload(
                                    com.example.mynpc.platform.chat.ChatService.canUseAiEnrich(),
                                    com.example.mynpc.platform.config.PresetStore.professionListJson()));
                }
                case "god" -> {
                    if (!player.hasPermissions(2)) {
                        player.sendSystemMessage(Component.literal(
                                "上帝視角需要 OP 權限。單人模式請開作弊。"));
                        return;
                    }
                    com.example.mynpc.platform.god.GodService.open(player);
                }
                case "revive_list" -> sendReviveList(player);
                case "revive_pick" -> {
                    CustomNpc priest = com.example.mynpc.platform.revive.ReviveService.nearbyPriest(player);
                    String msg = com.example.mynpc.platform.revive.ReviveService.revive(
                            player, priest, payload.value());
                    player.sendSystemMessage(Component.literal(msg));
                }
                case "squad" -> {
                    if (!player.hasPermissions(2)) {
                        player.sendSystemMessage(Component.literal(
                                "一鍵體驗小隊需要 OP 權限。單人模式請開作弊。"));
                        return;
                    }
                    String[] squad = {"merchant_ama", "mercenary_kai", "villager_mimi", "priest_anser"};
                    String[] squadNames = {"商人林好", "雇傭兵凱", "村民米米", "牧師安瑟"};
                    java.util.List<String> madeNames = new java.util.ArrayList<>();
                    java.util.List<String> failed = new java.util.ArrayList<>();
                    for (int i = 0; i < squad.length; i++) {
                        var template = com.example.mynpc.platform.config.PresetStore.template(squad[i]);
                        if (template == null) {
                            failed.add(squadNames[i] + "（模板 " + squad[i] + " 找不到）");
                            continue;
                        }
                        try {
                            var npc = com.example.mynpc.platform.spawn.NpcSpawner.spawnTemplate(
                                    player.serverLevel(),
                                    player.position().add(i * 1.5 - 2.0, 0, 2.0),
                                    player.getYRot(), template);
                            if (npc == null || !npc.isAlive()) {
                                failed.add(squadNames[i] + "（生成後不在場）");
                            } else {
                                madeNames.add(squadNames[i]);
                            }
                        } catch (Exception e) {
                            failed.add(squadNames[i] + "（" + e.getMessage() + "）");
                        }
                    }
                    StringBuilder msg = new StringBuilder("體驗小隊來了（" + madeNames.size()
                            + " 人）：" + String.join("、", madeNames) + "。");
                    if (!failed.isEmpty()) {
                        msg.append("沒生出來：").append(String.join("、", failed))
                                .append("。請回報這行訊息。");
                    } else {
                        msg.append("右鍵他們聊天試試。");
                    }
                    player.sendSystemMessage(Component.literal(msg.toString()));
                }
                case "help" -> player.sendSystemMessage(Component.literal(
                        "MyNPC 快速上手：按 N 開選單。右鍵 NPC 聊天（交易/僱傭/復活都在對話畫面按鈕）。Shift+右鍵編輯。創建後他會照人設生活。"));
                default -> { }
            }
        });
    }

    public static void sendReviveList(ServerPlayer player) {
        CustomNpc priest = com.example.mynpc.platform.revive.ReviveService.nearbyPriest(player);
        if (priest == null) {
            player.sendSystemMessage(Component.literal(
                    "附近沒有牧師。先找到牧師（例如安瑟，/mynpc summon priest_anser 生成），站在他身邊再開復活選單。"));
            return;
        }
        var level = player.serverLevel();
        com.google.gson.JsonObject root = new com.google.gson.JsonObject();
        root.addProperty("priestName", priest.getNpcName());
        com.google.gson.JsonArray arr = new com.google.gson.JsonArray();
        var revivable = com.example.mynpc.platform.revive.ReviveService.revivable(level);
        root.addProperty("total", revivable.size());
        for (var e : revivable.stream().limit(30).toList()) {
            com.google.gson.JsonObject o = new com.google.gson.JsonObject();
            o.addProperty("uuid", e.uuid);
            o.addProperty("name", e.name);
            o.addProperty("profession", e.profession);
            o.addProperty("deathDay", e.deathDay);
            o.addProperty("cause", com.example.mynpc.platform.revive.ReviveService.causeText(e));
            o.addProperty("cost", com.example.mynpc.platform.revive.ReviveService.cost(
                    level, e, priest, player.getUUID()));
            arr.add(o);
        }
        root.add("entries", arr);
        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                new MenuPayloads.ReviveList(root.toString()));
    }

    private static void handleChatGuiSend(ChatPayloads.Send payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) return;
            java.util.UUID uuid;
            try { uuid = java.util.UUID.fromString(payload.npcUuid()); }
            catch (IllegalArgumentException e) { return; }
            if (!(player.serverLevel().getEntity(uuid) instanceof CustomNpc npc)) return;
            // 只認 Server 端記錄的對話對象，不認 Client 宣稱
            if (!uuid.equals(com.example.mynpc.platform.chat.ChatService.pendingNpc(player))) return;
            if (payload.kind() < 0 || payload.kind() > 8) return;
            if ((payload.kind() >= 2 && payload.kind() <= 8)
                    && player.distanceToSqr(npc) > 64.0D) {
                net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                        new ChatPayloads.Reply(npc.getUUID().toString(), "太遠了，走近一點（8 格內）再操作。"));
                return;
            }
            if (payload.kind() == 2) {
                String refuse = npc.openTrade(player);
                if (refuse != null) {
                    // 拒絕原因送進對話 GUI（只送聊天欄會被 GUI 蓋住，玩家看不到）
                    net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                            new ChatPayloads.Reply(npc.getUUID().toString(),
                                    "<" + npc.getNpcName() + "> " + refuse));
                } else {
                    com.example.mynpc.platform.chat.ChatService.stopConversation(player);
                }
                return;
            }
            if (payload.kind() == 3 || payload.kind() == 7 || payload.kind() == 8) {
                // 1.16.2：僱傭(3)不續約防反覆扣錢、解僱(7)只有僱主、續約(8)才扣錢延長
                String msg;
                if (payload.kind() == 7) {
                    msg = npc.isHiredBy(player.getUUID()) ? npc.endContract("dismiss")
                            : npc.getNpcName() + "：你不是我的僱主，沒得解僱。";
                } else {
                    msg = npc.tryHire(player,
                            CustomNpc.countHires(player.serverLevel(), player.getUUID()),
                            payload.kind() == 8);
                }
                net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                        new ChatPayloads.Reply(npc.getUUID().toString(), msg, -1,
                                npc.isHiredBy(player.getUUID()) ? 1 : 0));
                return;
            }
            if (payload.kind() == 4) {
                com.example.mynpc.platform.chat.ChatService.stopConversation(player);
                sendReviveList(player);
                return;
            }
            if (payload.kind() == 5) {
                String msg = com.example.mynpc.platform.chat.ChatService.learnFromBook(player, npc);
                net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                        new ChatPayloads.Reply(npc.getUUID().toString(), msg));
                return;
            }
            if (payload.kind() == 6) {
                // 任務 GUI：沿用既有 quest 邏輯（距離已驗 8 格、好感/冷卻/解鎖/背包在 NPC 內驗）
                String act = payload.text() == null ? "" : payload.text().strip();
                String msg = switch (act) {
                    case "status" -> npc.questStatus(player.getUUID());
                    case "accept" -> npc.acceptQuest(player.getUUID());
                    case "turnin" -> npc.turnInQuest(player);
                    case "cancel" -> npc.cancelQuest(player.getUUID());
                    default -> null;
                };
                if (msg != null) {
                    int state = !npc.hasQuests() ? 0
                            : npc.hasActiveQuest(player.getUUID()) ? 2 : 1;
                    net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                            new ChatPayloads.Reply(npc.getUUID().toString(), msg, state));
                }
                return;
            }
            if (payload.kind() == 1) {
                com.example.mynpc.platform.chat.ChatService.stopConversation(player);
                return;
            }
            if (player.distanceToSqr(npc) > 144.0D) {
                net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                        new ChatPayloads.Reply(npc.getUUID().toString(), "（太遠了，走近一點再聊）"));
                return;
            }
            String text = payload.text() == null ? "" : payload.text().strip();
            if (!text.isEmpty()) {
                com.example.mynpc.platform.chat.ChatService.talk(
                        player.getServer(), player, npc, text);
            }
        });
    }

    private static void handleEditNpc(EditNpcPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            if (!player.hasPermissions(2)) {
                player.sendSystemMessage(Component.literal("編輯 NPC 需要 OP 權限（單人模式請開作弊）"));
                return;
            }
            java.util.UUID uuid;
            try {
                uuid = java.util.UUID.fromString(payload.npcUuid());
            } catch (IllegalArgumentException e) {
                return;
            }
            if (!(player.serverLevel().getEntity(uuid) instanceof CustomNpc npc)) {
                player.sendSystemMessage(Component.literal("找不到那隻 NPC（可能已被移除）"));
                return;
            }
            // 1.1：編輯距離驗證（8 格內）；1.6 上帝視角訂閱中豁免（Server 認訂閱不認宣稱）。
            if (player.distanceToSqr(npc) > 64.0D
                    && !com.example.mynpc.platform.god.GodService.isOpen(player.getUUID())) {
                player.sendSystemMessage(Component.literal("太遠了，走近一點（8 格內）再編輯"));
                return;
            }
            String name = payload.name() == null ? "" : payload.name().strip();
            String persona = payload.persona() == null ? "" : payload.persona().strip();
            if (name.isEmpty() || name.length() > NpcSpawner.MAX_NAME_LENGTH
                    || persona.length() > NpcSpawner.MAX_PERSONA_LENGTH) {
                player.sendSystemMessage(Component.literal("編輯失敗：名稱不可空白且最多 "
                        + NpcSpawner.MAX_NAME_LENGTH + " 字，人設最多 "
                        + NpcSpawner.MAX_PERSONA_LENGTH + " 字"));
                return;
            }
            npc.setNpcName(name);
            npc.setPersona(persona);
            npc.setSkinId(Math.max(0, Math.min(NpcSpawner.SKIN_COUNT - 1, payload.skinId())));
            var opts = com.example.mynpc.platform.spawn.AdvancedOptions.parse(payload.extra(), player);
            opts.applyTo(npc);
            opts.notices().forEach(n -> player.sendSystemMessage(Component.literal(n)));
            if (npc.getBehavior() == CustomNpc.Behavior.FOLLOW && npc.getFollowTarget() == null) {
                npc.setBehavior(CustomNpc.Behavior.FOLLOW, player.getUUID());
            }
            com.example.mynpc.platform.relation.RelationService.syncRegistry(player.serverLevel(), npc);
            player.sendSystemMessage(Component.literal("已更新 NPC「" + npc.getNpcName() + "」（"
                    + npc.getData().profession + "）"));
        });
    }

    private static void handleCreateNpc(CreateNpcPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            // 1.0 防護：創建 NPC 需 OP 權限 2（單人開作弊即可），擋一般玩家洗 NPC。
            if (!player.hasPermissions(2)) {
                player.sendSystemMessage(Component.literal("創建 NPC 需要 OP 權限（單人模式請開作弊）"));
                return;
            }
            try {
                CustomNpc npc = NpcSpawner.spawnAdvanced(player.serverLevel(), player.position(),
                        player.getYRot(), payload.name(), payload.persona(), payload.skinId(),
                        payload.extra(), player);
                if (npc.getBehavior() == CustomNpc.Behavior.FOLLOW && npc.getFollowTarget() == null) {
                    npc.setBehavior(CustomNpc.Behavior.FOLLOW, player.getUUID());
                }
                player.sendSystemMessage(Component.literal(
                        "已創建「" + npc.getNpcName() + "」（" + npc.getData().profession
                                + "）。右鍵他聊天，Shift+右鍵編輯。"));
            } catch (IllegalArgumentException e) {
                player.sendSystemMessage(Component.literal("創建失敗：" + e.getMessage()));
            }
        });
    }
}
