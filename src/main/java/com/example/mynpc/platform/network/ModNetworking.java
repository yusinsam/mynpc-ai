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
                        () -> ClientPayloadHandlers.openCreateGui(payload)));
        registrar.playToServer(EditNpcPayload.TYPE, EditNpcPayload.STREAM_CODEC,
                ModNetworking::handleEditNpc);
        registrar.playToClient(OpenEditGuiPayload.TYPE, OpenEditGuiPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(
                        () -> ClientPayloadHandlers.openEditGui(payload)));
        registrar.playToServer(BatonPayloads.Act.TYPE, BatonPayloads.Act.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer player)
                        com.example.mynpc.platform.org.BatonService.handle(player, payload);
                }));
        registrar.playToClient(BatonPayloads.State.TYPE, BatonPayloads.State.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(
                        () -> ClientPayloadHandlers.batonState(payload)));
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
        // Slice 1 Place/精靈/診斷
        registrar.playToClient(PlacePayloads.Open.TYPE, PlacePayloads.Open.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(
                        () -> ClientPayloadHandlers.openPlace(payload)));
        registrar.playToServer(PlacePayloads.Action.TYPE, PlacePayloads.Action.STREAM_CODEC,
                ModNetworking::handlePlaceAction);
        registrar.playToClient(PlacePayloads.Result.TYPE, PlacePayloads.Result.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(
                        () -> ClientPayloadHandlers.placeResult(payload)));
    }


    /** Slice 1：scan/apply_place/spawn_resident/diagnose，全部 OP2 重驗。 */
    private static void handlePlaceAction(PlacePayloads.Action payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) return;
            if (!player.hasPermissions(2)) {
                net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                        new PlacePayloads.Result("error", "需要 OP 權限（單人請開作弊）"));
                return;
            }
            try {
                var level = player.serverLevel();
                com.google.gson.JsonObject o = payload.json() == null || payload.json().isBlank()
                        ? new com.google.gson.JsonObject()
                        : com.google.gson.JsonParser.parseString(payload.json()).getAsJsonObject();
                switch (payload.action() == null ? "" : payload.action()) {
                    case "scan" -> {
                        var b = boundsOf(o, player);
                        if (b == null) { sendPlaceError(player, "先用魔杖圈建築"); return; }
                        String scanErr = com.example.mynpc.platform.place.PlaceService.boundsError(b);
                        if (scanErr != null) { sendPlaceError(player, scanErr); return; }
                        com.example.mynpc.platform.place.ClaimService.sendScan(player, b);
                    }
                    case "apply_place" -> {
                        var b = boundsOf(o, player);
                        if (b == null) { sendPlaceError(player, "先用魔杖圈建築"); return; }
                        String boundsErr = com.example.mynpc.platform.place.PlaceService.boundsError(b);
                        if (boundsErr != null) { sendPlaceError(player, boundsErr); return; }
                        java.util.List<com.example.mynpc.core.PlaceModel.Slot> slots = new java.util.ArrayList<>();
                        if (o.has("slots") && o.get("slots").isJsonArray()) {
                            var slotArr = o.getAsJsonArray("slots");
                            if (slotArr.size() > com.example.mynpc.core.PlaceModel.MAX_SLOTS) {
                                sendPlaceError(player, "槽位太多（最多 "
                                        + com.example.mynpc.core.PlaceModel.MAX_SLOTS + " 個）");
                                return;
                            }
                            int i = 0;
                            for (var e : slotArr) {
                                if (!e.isJsonObject()) {
                                    sendPlaceError(player, "槽位資料不合法，重新掃描一次");
                                    return;
                                }
                                var so = e.getAsJsonObject();
                                com.example.mynpc.core.PlaceModel.SlotType type;
                                int sx, sy, sz;
                                try {
                                    type = com.example.mynpc.core.PlaceModel.SlotType.valueOf(
                                            so.get("type").getAsString());
                                    sx = so.get("x").getAsInt();
                                    sy = so.get("y").getAsInt();
                                    sz = so.get("z").getAsInt();
                                } catch (Exception ex) {
                                    sendPlaceError(player, "槽位資料不合法，重新掃描一次");
                                    return;
                                }
                                if (sx < b.min().getX() || sx > b.max().getX()
                                        || sy < b.min().getY() || sy > b.max().getY()
                                        || sz < b.min().getZ() || sz > b.max().getZ()) {
                                    sendPlaceError(player, "有槽位在圈選範圍外，重新掃描一次");
                                    return;
                                }
                                // client slots 帶 id 就尊重（掃描穩定 id/手動 id），沒帶才編號
                                String slotId = so.has("id") && so.get("id").isJsonPrimitive()
                                        && !so.get("id").getAsString().isBlank()
                                        ? so.get("id").getAsString() : "slot" + (i++);
                                slots.add(new com.example.mynpc.core.PlaceModel.Slot(
                                        slotId, type,
                                        new com.example.mynpc.core.PlaceModel.Pos(sx, sy, sz),
                                        so.has("label") && so.get("label").isJsonPrimitive()
                                                ? so.get("label").getAsString() : "",
                                        com.example.mynpc.core.PlaceModel.SlotStatus.OK));
                            }
                        }
                        String name = o.has("name") && o.get("name").isJsonPrimitive()
                                ? o.get("name").getAsString() : "我的建築";
                        // 店面 id 由 Server 決定：重掃帶既有 id 才更新那間；
                        // 沒帶 id 先找同維度同範圍的既有店（重圈同棟不重複建），
                        // 都沒有就發 UUID id——中文店名 sanitize 會變空，
                        // 絕不用店名當 id，同名新店不覆寫舊店
                        String suppliedId = o.has("id") && o.get("id").isJsonPrimitive()
                                ? com.example.mynpc.core.PlaceModel.sanitizeId(
                                        o.get("id").getAsString()) : "";
                        var data = com.example.mynpc.platform.place.PlaceData.get(level);
                        var existing = suppliedId.isBlank() ? null : data.place(suppliedId);
                        if (existing == null && suppliedId.isBlank()) {
                            String dim = level.dimension().location().toString();
                            for (var pl : data.places()) {
                                if (dim.equals(pl.dimension())
                                        && pl.min().x() == b.min().getX()
                                        && pl.min().y() == b.min().getY()
                                        && pl.min().z() == b.min().getZ()
                                        && pl.max().x() == b.max().getX()
                                        && pl.max().y() == b.max().getY()
                                        && pl.max().z() == b.max().getZ()) {
                                    existing = pl;
                                    break;
                                }
                            }
                        }
                        String id = existing != null ? existing.id()
                                : !suppliedId.isBlank() ? suppliedId
                                : "place_" + java.util.UUID.randomUUID().toString()
                                        .replace("-", "").substring(0, 16);
                        // 重掃合併：同 id 場所已存在時，舊 POST/手動槽位保留不被洗掉
                        if (existing != null)
                            slots = new java.util.ArrayList<>(
                                    com.example.mynpc.core.PlaceModel.mergeSlots(existing.slots(), slots));
                        var place = com.example.mynpc.core.PlaceModel.create(id, name,
                                level.dimension().location().toString(),
                                new com.example.mynpc.core.PlaceModel.Pos(b.min().getX(), b.min().getY(), b.min().getZ()),
                                new com.example.mynpc.core.PlaceModel.Pos(b.max().getX(), b.max().getY(), b.max().getZ()),
                                slots);
                        if (place == null) { sendPlaceError(player, "圈太大了（上限 32x16x32）"); return; }
                        data.put(place);
                        if (existing != null)
                            com.example.mynpc.platform.place.PlaceService.rebalanceStands(level, place);
                        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                                new PlacePayloads.Result("selection",
                                        "{\"mode\":\"applied\",\"minX\":" + place.min().x()
                                        + ",\"minY\":" + place.min().y() + ",\"minZ\":" + place.min().z()
                                        + ",\"maxX\":" + place.max().x() + ",\"maxY\":" + place.max().y()
                                        + ",\"maxZ\":" + place.max().z() + "}"));
                        com.example.mynpc.platform.place.WandService.claimed(player, place);
                        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                                new PlacePayloads.Result("place",
                                        com.example.mynpc.core.PlaceModel.toJson(place)));
                    }
                    case "list_archetypes" -> net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                            new PlacePayloads.Result("archetypes",
                                    com.example.mynpc.platform.place.PlaceService.archetypeListJson()));
                    case "spawn_resident" -> {
                        String placeId = o.has("placeId") ? o.get("placeId").getAsString() : "";
                        var place = com.example.mynpc.platform.place.PlaceData.get(level).place(placeId);
                        if (place == null) { sendPlaceError(player, "找不到這個場所，先認領建築"); return; }
                        var arch = com.example.mynpc.core.RoleArchetype.fromJson(
                                o.has("archetype") ? o.get("archetype").toString() : "");
                        if (arch == null) { sendPlaceError(player, "藍圖不合法（不可含座標）"); return; }
                        String err = com.example.mynpc.platform.place.PlaceService.saveArchetype(arch);
                        if (err != null) { sendPlaceError(player, err); return; }
                        // 一次性 token 去重（驗證都過才領，失敗可修正重送）：
                        // 連點/重送封包第二次直接擋，不重複生成
                        String token = o.has("token") ? o.get("token").getAsString() : "";
                        if (!com.example.mynpc.core.SpawnTokenPolicy.claim(
                                player.getUUID().toString(), token, System.currentTimeMillis())) {
                            sendPlaceError(player, "已經生成過了，不要連點（重開精靈才能再做一位）");
                            return;
                        }
                        boolean liveAtWork = o.has("liveAtWork")
                                && o.get("liveAtWork").getAsBoolean();
                        var npc = com.example.mynpc.platform.place.PlaceService
                                .spawnResident(player, place, arch, liveAtWork);
                        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                                new PlacePayloads.Result("spawned", npc.getNpcName()));
                    }
                    case "list_bindable" -> net.neoforged.neoforge.network.PacketDistributor
                            .sendToPlayer(player, new PlacePayloads.Result("bindable",
                                    com.example.mynpc.platform.place.PlaceService.bindableJson(level)));
                    case "stand_mode" -> {
                        var pl = com.example.mynpc.platform.place.PlaceData.get(level)
                                .place(o.has("placeId") ? o.get("placeId").getAsString() : "");
                        if (pl == null) { sendPlaceError(player, "找不到這個店面"); return; }
                        if (!level.dimension().location().toString().equals(pl.dimension())) {
                            sendPlaceError(player, "「" + pl.name() + "」不在這個維度");
                            return;
                        }
                        com.example.mynpc.core.PlaceModel.Role srole;
                        try { srole = com.example.mynpc.core.PlaceModel.Role.valueOf(
                                o.has("role") ? o.get("role").getAsString() : "OWNER"); }
                        catch (Exception e) { srole = com.example.mynpc.core.PlaceModel.Role.OWNER; }
                        String customStand = o.has("customRole")
                                ? o.get("customRole").getAsString() : "";
                        String npcUuid = o.has("npcUuid") ? o.get("npcUuid").getAsString() : "";
                        if (!npcUuid.isBlank()) {
                            // 目標成員先驗：必須是這間店的人，分工以他實際的為準
                            CustomNpc target = null;
                            try {
                                var ent = level.getEntity(java.util.UUID.fromString(npcUuid.strip()));
                                if (ent instanceof CustomNpc cn) target = cn;
                            } catch (Exception ignored) { }
                            if (target == null) {
                                sendPlaceError(player, "找不到這位成員（可能不在附近），站位沒開始");
                                return;
                            }
                            if (!pl.id().equals(target.getPlaceId())) {
                                sendPlaceError(player, target.getNpcName()
                                        + " 不在「" + pl.name() + "」上班，先派他入店再點站位");
                                return;
                            }
                            try { srole = com.example.mynpc.core.PlaceModel.Role.valueOf(
                                    target.getPlaceRole()); }
                            catch (Exception ignored) { }
                            customStand = target.getCustomRoleName();
                        } else if (!customStand.isBlank()
                                && com.example.mynpc.platform.place.PlaceData.get(level)
                                        .positionsOf(pl.id()).stream()
                                        .noneMatch(pp -> pp.name().equals(
                                                com.example.mynpc.core.PlaceModel
                                                        .sanitizePositionName(
                                                                o.has("customRole")
                                                                ? o.get("customRole").getAsString()
                                                                : "")))) {
                            sendPlaceError(player, "「" + pl.name() + "」沒有自訂職位「"
                                    + customStand + "」");
                            return;
                        }
                        com.example.mynpc.platform.place.PlaceService
                                .setStandMode(player.getUUID(), pl.id(), srole, customStand,
                                        npcUuid, level.dimension().location().toString());
                        com.example.mynpc.platform.place.WandService.syncStandTarget(player,
                                pl.id(), pl.name(), npcUuid);
                        if (player.getInventory().items.stream().noneMatch(st -> st.is(
                                com.example.mynpc.platform.registry.ModItems.PLACE_WAND.get())))
                            com.example.mynpc.platform.entity.Wallet.give(player,
                                    com.example.mynpc.platform.registry.ModItems.PLACE_WAND.get(), 1);
                        player.sendSystemMessage(Component.literal("【站位指定】選單先暫隱，拿魔杖左鍵點「"
                                + pl.name() + "」裡的平坦地板，"
                                + (customStand.isBlank()
                                    ? com.example.mynpc.core.PlaceModel.roleLabel(srole) : customStand)
                                + " 之後就站在那格（右鍵取消，90 秒逾時）"));
                    }
                    case "add_position" -> {
                        com.example.mynpc.core.PlaceModel.Duty duty;
                        try { duty = com.example.mynpc.core.PlaceModel.Duty.valueOf(
                                o.has("duty") ? o.get("duty").getAsString() : "FREE"); }
                        catch (Exception e) { duty = com.example.mynpc.core.PlaceModel.Duty.FREE; }
                        String posName = o.has("name") ? o.get("name").getAsString() : "";
                        String err = com.example.mynpc.platform.place.PlaceService.addPosition(
                                level, o.has("placeId") ? o.get("placeId").getAsString() : "",
                                posName, duty);
                        if (err != null) { sendPlaceError(player, err); return; }
                        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                                new PlacePayloads.Result("bound", "自訂職位「"
                                        + com.example.mynpc.core.PlaceModel.sanitizePositionName(posName)
                                        + "」加好了：派人時選得到，也能點他的站位"));
                        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                                new PlacePayloads.Result("my_places",
                                        com.example.mynpc.platform.place.PlaceService.bindableJson(level)));
                    }
                    case "rename_position", "delete_position" -> {
                        String pid = o.has("placeId") ? o.get("placeId").getAsString() : "";
                        String oldN = o.has("name") ? o.get("name").getAsString() : "";
                        String err = "rename_position".equals(payload.action())
                                ? com.example.mynpc.platform.place.PlaceService.renamePosition(
                                        level, pid, oldN,
                                        o.has("newName") ? o.get("newName").getAsString() : "")
                                : com.example.mynpc.platform.place.PlaceService.deletePosition(
                                        level, pid, oldN);
                        if (err != null) { sendPlaceError(player, err); return; }
                        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                                new PlacePayloads.Result("bound",
                                        "rename_position".equals(payload.action())
                                                ? "職位改名好了，派人下拉與點站位清單都同步"
                                                : "職位刪除了，派人下拉與點站位清單都同步；人還在"));
                        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                                new PlacePayloads.Result("my_places",
                                        com.example.mynpc.platform.place.PlaceService.bindableJson(level)));
                    }
                    case "list_places" -> net.neoforged.neoforge.network.PacketDistributor
                            .sendToPlayer(player, new PlacePayloads.Result("my_places",
                                    com.example.mynpc.platform.place.PlaceService.bindableJson(level)));
                    case "rename_place" -> {
                        var renamed = com.example.mynpc.platform.place.PlaceService.renamePlace(
                                level, o.has("placeId") ? o.get("placeId").getAsString() : "",
                                o.has("name") ? o.get("name").getAsString() : "");
                        if (renamed == null) { sendPlaceError(player, "改名失敗：找不到店面或名字空白"); return; }
                        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                                new PlacePayloads.Result("bound", "店面改名為「" + renamed.name() + "」"));
                        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                                new PlacePayloads.Result("my_places",
                                        com.example.mynpc.platform.place.PlaceService.bindableJson(level)));
                    }
                    case "delete_place" -> {
                        var gone = com.example.mynpc.platform.place.PlaceService.deletePlace(
                                level, o.has("placeId") ? o.get("placeId").getAsString() : "");
                        if (gone == null) { sendPlaceError(player, "刪除失敗：找不到這個店面"); return; }
                        com.example.mynpc.platform.place.WandService.onPlaceDeleted(gone.id());
                        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                                new PlacePayloads.Result("deleted",
                                        "已刪除店面「" + gone.name() + "」（NPC 本人還在，只是離開店）"));
                        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                                new PlacePayloads.Result("my_places",
                                        com.example.mynpc.platform.place.PlaceService.bindableJson(level)));
                    }
                    case "bind_npc" -> {
                        var place = com.example.mynpc.platform.place.PlaceData.get(level)
                                .place(o.has("placeId") ? o.get("placeId").getAsString() : "");
                        if (place == null) { sendPlaceError(player, "找不到這個店面，先認領儲存"); return; }
                        var ent = level.getEntity(java.util.UUID.fromString(
                                o.has("npcUuid") ? o.get("npcUuid").getAsString() : ""));
                        if (!(ent instanceof CustomNpc npc)) {
                            sendPlaceError(player, "找不到這位 NPC（可能不在附近或未載入）"); return;
                        }
                        com.example.mynpc.core.PlaceModel.Role role;
                        try { role = com.example.mynpc.core.PlaceModel.Role.valueOf(
                                o.has("role") ? o.get("role").getAsString() : "CLERK"); }
                        catch (Exception e) { role = com.example.mynpc.core.PlaceModel.Role.CLERK; }
                        com.example.mynpc.core.PlaceModel.SleepMode sleepMode;
                        try { sleepMode = com.example.mynpc.core.PlaceModel.SleepMode.valueOf(
                                o.has("sleepMode") ? o.get("sleepMode").getAsString() : "NONE"); }
                        catch (Exception e) { sleepMode = com.example.mynpc.core.PlaceModel.SleepMode.NONE; }
                        // customRole 交 bindExisting 先驗後寫，驗證失敗不改任何狀態
                        String msg = com.example.mynpc.platform.place.PlaceService
                                .bindExisting(level, npc, place, role, sleepMode,
                                        o.has("homePlaceId") ? o.get("homePlaceId").getAsString() : "",
                                        o.has("customRole") ? o.get("customRole").getAsString() : "");
                        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                                new PlacePayloads.Result("bound", msg));
                        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                                new PlacePayloads.Result("bindable",
                                        com.example.mynpc.platform.place.PlaceService.bindableJson(level)));
                    }
                    case "unbind_npc" -> {
                        var ent = level.getEntity(java.util.UUID.fromString(
                                o.has("npcUuid") ? o.get("npcUuid").getAsString() : ""));
                        if (!(ent instanceof CustomNpc npc)) {
                            sendPlaceError(player, "找不到這位 NPC（可能不在附近或未載入）"); return;
                        }
                        String msg = com.example.mynpc.platform.place.PlaceService.unbind(level, npc);
                        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                                new PlacePayloads.Result("bound", msg));
                        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                                new PlacePayloads.Result("bindable",
                                        com.example.mynpc.platform.place.PlaceService.bindableJson(level)));
                    }
                    case "equip_template" -> {
                        // alpha1.5 裝備只限編輯視窗分頁：OP 已在入口重驗，
                        // 這裡再驗 NPC 存在，槽位/黑名單由 equipTemplate 重驗
                        var ent = level.getEntity(java.util.UUID.fromString(
                                o.has("npcUuid") ? o.get("npcUuid").getAsString() : ""));
                        if (!(ent instanceof CustomNpc npc)) {
                            sendPlaceError(player, "找不到這位 NPC（可能不在附近或未載入）"); return;
                        }
                        String item = o.has("item") ? o.get("item").getAsString() : "";
                        String text = "clear".equals(item) ? npc.clearEquipment()
                                : npc.equipTemplate(item);
                        player.sendSystemMessage(Component.literal("【裝備分頁】" + text));
                    }
                    case "wand_cycle" -> com.example.mynpc.platform.place.WandService
                            .cycle(player, o.has("dir") && o.get("dir").getAsInt() < 0 ? -1 : 1);
                    case "wand_mode" -> com.example.mynpc.platform.place.WandService
                            .setMode(player, o.has("mode") ? o.get("mode").getAsString() : "");
                    case "wand_click" -> com.example.mynpc.platform.place.WandService.click(player, o);
                    case "wand_claim" -> com.example.mynpc.platform.place.WandService.openClaim(player);
                    case "wand_clear" -> com.example.mynpc.platform.place.WandService.clearClaim(player);
                    case "wand_push" -> com.example.mynpc.platform.place.WandService
                            .push(player, o.get("face").getAsInt(), o.get("by").getAsInt());
                    case "wand_undo" -> com.example.mynpc.platform.place.WandService.undo(player);
                    case "wand_state" -> com.example.mynpc.platform.place.WandService
                            .sendState(player);
                    case "diagnose" -> {
                        String line = diagnose(player, o);
                        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                                new PlacePayloads.Result("diagnosis", line));
                    }
                    default -> { }
                }
            } catch (Exception e) {
                sendPlaceError(player, "操作失敗：" + e.getMessage());
            }
        });
    }
    private static void sendPlaceError(ServerPlayer player, String msg) {
        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                new PlacePayloads.Result("error", msg));
    }
    private static com.example.mynpc.platform.place.PlaceService.Bounds boundsOf(
            com.google.gson.JsonObject o, ServerPlayer player) {
        String dim = player.serverLevel().dimension().location().toString();
        if (o.has("minX")) {
            int minX = o.get("minX").getAsInt(), minY = o.get("minY").getAsInt(),
                    minZ = o.get("minZ").getAsInt(), maxX = o.get("maxX").getAsInt(),
                    maxY = o.get("maxY").getAsInt(), maxZ = o.get("maxZ").getAsInt();
            // 正規化角順序＋尺寸/座標上限，超限回 null 由呼叫端明講
            var b = new com.example.mynpc.platform.place.PlaceService.Bounds(
                    new net.minecraft.core.BlockPos(Math.min(minX, maxX),
                            Math.min(minY, maxY), Math.min(minZ, maxZ)),
                    new net.minecraft.core.BlockPos(Math.max(minX, maxX),
                            Math.max(minY, maxY), Math.max(minZ, maxZ)));
            if (com.example.mynpc.platform.place.PlaceService.boundsError(b) != null)
                return b; // 帶回讓呼叫端送 boundsError 訊息，不存 pending
            // 圈選中心離玩家太遠不接受（防 client 偽造遠方掃描/認領）
            double cx = (b.min().getX() + b.max().getX()) / 2.0;
            double cz = (b.min().getZ() + b.max().getZ()) / 2.0;
            if (Math.abs(cx - player.getX()) > 128 || Math.abs(cz - player.getZ()) > 128)
                return null;
            com.example.mynpc.platform.place.PlaceService.setPending(player.getUUID(), b, dim);
            return b;
        }
        return com.example.mynpc.platform.place.PlaceService.pendingIn(player.getUUID(), dim);
    }
    private static String diagnose(ServerPlayer player, com.google.gson.JsonObject o) {
        var level = player.serverLevel();
        String uuid = o.has("npcUuid") ? o.get("npcUuid").getAsString() : "";
        try {
            if (level.getEntity(java.util.UUID.fromString(uuid)) instanceof CustomNpc npc) {
                if (player.distanceTo(npc) > 16.0D) return "";
                var place = npc.getPlaceId().isBlank() ? null
                        : com.example.mynpc.platform.place.PlaceData.get(level).place(npc.getPlaceId());
                boolean counterMissing = false, bedMissing = false, workMissing = false, blocked = false;
                String placeName = "";
                if (place != null) {
                    var fresh = com.example.mynpc.platform.place.PlaceService.refreshStatus(level, place);
                    placeName = fresh.name();
                    for (var s : fresh.slots()) {
                        if (s.status() == com.example.mynpc.core.PlaceModel.SlotStatus.MISSING) {
                            switch (s.type()) {
                                case COUNTER -> counterMissing = true;
                                case BED -> bedMissing = true;
                                case WORK_SPOT -> workMissing = true;
                                default -> { }
                            }
                        }
                        if (s.status() == com.example.mynpc.core.PlaceModel.SlotStatus.BLOCKED) blocked = true;
                    }
                }
                String phase = switch (npc.currentPhase()) {
                    case WORK -> npc.isNightWatch() ? "守夜中" : "工作中";
                    case REST -> npc.isNightWatch() ? "白天休息中" : "休息中";
                    case SLEEP -> "睡覺時間";
                };
                boolean badStand = java.util.stream.Stream.of(
                                npc.getStallPos(), npc.getWorkSpotPos(), npc.getPostPos())
                        .filter(java.util.Objects::nonNull)
                        .anyMatch(pos -> !com.example.mynpc.platform.place.PlaceService
                                .isFlatStand(level, pos));
                return com.example.mynpc.core.Diagnosis.line(new com.example.mynpc.core.Diagnosis.State(
                        npc.getNpcName(), placeName, npc.isSleeping(), npc.isTradingNow(),
                        counterMissing, bedMissing, workMissing, blocked, npc.isHired(), phase,
                        badStand, npc.roleDisplayName(),
                        npc.getStallPos() != null || npc.getWorkSpotPos() != null
                                || npc.getPostPos() != null, npc.bedStateForHud()));
            }
        } catch (Exception ignored) { }
        return "";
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
                                    com.example.mynpc.platform.config.PresetStore.professionListJson(), com.example.mynpc.platform.config.PresetStore.worldListJson(),
                                    com.example.mynpc.platform.relation.RelationService
                                            .choicesJson(player.serverLevel(), player.position(), null)));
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
                case "place_wand" -> {
                    if (!player.hasPermissions(2)) {
                        player.sendSystemMessage(Component.literal(
                                "認領建築需要 OP 權限。單人模式請開作弊。"));
                        return;
                    }
                    if (player.getInventory().hasAnyMatching(s -> s.is(com.example.mynpc.platform.registry.ModItems.PLACE_WAND.get()))) {
                        player.sendSystemMessage(Component.literal("【認領魔杖】你身上已經有一支了，拿到手上就能用。"));
                        return;
                    }
                    var wand = new net.minecraft.world.item.ItemStack(
                            com.example.mynpc.platform.registry.ModItems.PLACE_WAND.get());
                    if (!player.getInventory().add(wand)) player.drop(wand, false);
                    player.sendSystemMessage(Component.literal(
                            "【認領魔杖】拿在手上，對房子按右鍵就會自動圈起來，再按一次右鍵認領。按鍵提示都在畫面上方。"));
                }
                case "open_pending_place" -> com.example.mynpc.platform.place.WandService.openClaim(player);
                case "my_places" -> {
                    if (!player.hasPermissions(2)) {
                        player.sendSystemMessage(Component.literal(
                                "管理店面需要 OP 權限。單人模式請開作弊。"));
                        return;
                    }
                    net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                            new PlacePayloads.Result("my_places",
                                    com.example.mynpc.platform.place.PlaceService
                                            .bindableJson(player.serverLevel())));
                }
                case "org" -> {
                    if (!player.hasPermissions(2)) { player.sendSystemMessage(Component.literal("組織兵團需要 OP 權限。")); return; }
                    com.example.mynpc.platform.org.BatonService.send(player,
                        com.example.mynpc.platform.org.OrgService.handle(player, payload.value()), java.util.List.of());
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
                                npc.isHiredBy(player.getUUID()) ? Math.max(1, npc.hireRemainingMinutes()) : 0));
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
            var opts = com.example.mynpc.platform.spawn.AdvancedOptions.parse(payload.extra(), player);
            if (opts == com.example.mynpc.platform.spawn.AdvancedOptions.BROKEN) {
                player.sendSystemMessage(Component.literal(com.example.mynpc.platform.spawn.AdvancedOptions.UNREADABLE
                        + "，「" + npc.getNpcName() + "」維持原樣。"));
                return;
            }
            npc.setNpcName(name);
            npc.setPersona(persona);
            npc.setSkinId(Math.max(0, Math.min(NpcSpawner.SKIN_COUNT - 1, payload.skinId())));
            opts.applyTo(npc);
            opts.notices().forEach(n -> player.sendSystemMessage(Component.literal(n)));
            if (npc.getBehavior() == CustomNpc.Behavior.FOLLOW && npc.getFollowTarget() == null) {
                npc.setBehavior(CustomNpc.Behavior.FOLLOW, player.getUUID());
            }
            com.example.mynpc.platform.relation.RelationService.syncRegistry(player.serverLevel(), npc);
            var sc = npc.getSchedule();
            player.sendSystemMessage(Component.literal("已更新 NPC「" + npc.getNpcName() + "」（"
                    + npc.getData().profession + "）作息已存：工作 "
                    + (Math.floorMod(sc.workStart() / 1000 + 6, 24)) + "–"
                    + (Math.floorMod(sc.workEnd() / 1000 + 6, 24)) + " 點、睡 "
                    + (Math.floorMod(sc.sleepStart() / 1000 + 6, 24)) + " 點起（Server 快照）"));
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
