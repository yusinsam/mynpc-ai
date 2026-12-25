package com.example.mynpc.platform.command;

import com.example.mynpc.core.Depth;
import com.example.mynpc.core.NpcData;
import com.example.mynpc.core.WorldData;
import com.example.mynpc.platform.chat.ChatService;
import com.example.mynpc.platform.config.PresetStore;
import com.example.mynpc.platform.entity.CustomNpc;
import com.example.mynpc.platform.network.OpenCreateGuiPayload;
import com.example.mynpc.platform.spawn.NpcSpawner;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import net.neoforged.neoforge.network.PacketDistributor;
import com.example.mynpc.platform.registry.ModEntities;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import com.example.mynpc.MyNpcMod;

/**
 * /mynpc 指令：
 * - /mynpc kai：在你身邊（或主控台在重生點）生成雇傭兵・凱
 * - /mynpc talk <訊息>：跟最近的 NPC 說話（主控台也能用，測同一條對話管線）
 * - /mynpc stop：結束右鍵對話模式
 * - /mynpc create：打開創建 NPC 的 GUI（名稱＋人設＋外觀切換）
 * - /mynpc spawn <名稱> <skinId> <人設...>：不開 GUI 直接生成，
 *   走跟 GUI 封包同一條 server 生成函式（NpcSpawner），主控台也能測
 * - /mynpc memory：看最近 NPC 記得多少（輪數＋摘要）
 * - /mynpc forget：清掉最近 NPC 的全部記憶（摘要＋最近對話）
 * 第五步管理指令（GUI 管理介面之後再做，client 測不到先用指令版）：
 * - /mynpc summon <模板id>：用 config/mynpc/npcs/ 的模板生成（例 mercenary_kai）
 * - /mynpc list：列出這個世界裡的 NPC（名稱/職業/世界觀/座標）
 * - /mynpc tp "<名字>" [x y z]：傳送 NPC，沒座標傳到自己身邊（OP 2）
 * - /mynpc remove <名稱>：移除指定名稱的 NPC
 * - /mynpc setworld <名稱> <世界id>：換 NPC 的世界觀（例 wasteland_afterfall；none=清除）
 * - /mynpc talkto <名稱> <訊息>：跟指定名稱的 NPC 說話
 * - /mynpc reload：改完 config 檔案不用重啟，重新讀取世界觀與模板
 * 第六步職業行為：
 * - /mynpc behavior <名稱> <動作> [目標名稱]：切換行為（FOLLOW/STAY/PATROL/WANDER/HOME/STOP，
 *   白名單外擋下；FOLLOW 可指定跟隨對象，沒指定就跟下指令的玩家）
 * - /mynpc info <名稱>：看行為/家點/跟隨目標/水域成本/閒置台詞數
 * - /mynpc idle <名稱>：立刻講一句閒置台詞（測試用，正常是玩家靠近自動講）
 * 1.0 編輯：rename/setpersona/setskin/setprofession <名稱> ...（需 OP 2）；
 * 遊戲裡 Shift+右鍵 NPC 開編輯介面，一般右鍵聊天。
 * 1.1 匯出：/mynpc export <名稱> 把活體角色資料寫成全域角色庫模板（OP 2）。
 * 1.0 權限：創建/生成/刪除/setworld/reload/behavior/forget/idle/編輯 需 OP 權限 2
 * （單人模式開作弊即可）；talk/talkto/stop 一般玩家可用；
 * 1.1：list/info 需 OP 2（不洩漏座標），memory 需 OP 2 或看自己正在對話的那隻。
 * D1：/mynpc mood <名稱> 看耐心/情緒/作息（OP 2 或自己正在對話的那隻）。
 * 第七步：右鍵商人開交易（原生村民畫面）；/mynpc trade <名稱> 同（主控台印交易表）；
 * /mynpc quest <名稱> accept|turnin|cancel|status 交付任務；對話說「有委託嗎/帶來了」也可。
 */
@EventBusSubscriber(modid = MyNpcMod.MOD_ID)
public final class ModCommands {
    private ModCommands() {
    }

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("mynpc")
                .then(Commands.literal("slice2test").requires(src -> src.hasPermission(2)).executes(ctx -> {
                    ServerLevel level = ctx.getSource().getLevel() != null
                            ? ctx.getSource().getLevel() : ctx.getSource().getServer().overworld();
                    var player = ctx.getSource().getPlayer();
                    String msg;
                    {
                        String r = player != null
                          ? com.example.mynpc.platform.org.OrgService.handle(player,
                            "{\"op\":\"batch\",\"org\":\"測試兵團\",\"squad\":\"測試隊\",\"count\":10}")
                          : com.example.mynpc.platform.org.OrgService.handleAt(level,
                            net.minecraft.world.phys.Vec3.atCenterOf(level.getSharedSpawnPos()), 0f, null,
                            "{\"op\":\"batch\",\"org\":\"測試兵團\",\"squad\":\"測試隊\",\"count\":10}");
                        long members=0,units=0,mages=0,captains=0;
                        for (var e : level.getAllEntities()) if (e instanceof com.example.mynpc.platform.entity.CustomNpc n
                                && !n.getSquadId().isBlank()) { members++; if(n.isUnit())units++;
                            if(n.isMage())mages++; if(n.getRankValue()>=60)captains++; }
                        msg = "[MyNPC] slice2test batchOk=" + r.contains("10")
                          + " members=" + members + " units=" + units + " mages=" + mages
                          + " captains=" + captains + " auraOk=" + (com.example.mynpc.core.OrgModel.auraRadius(70)>0)
                          + " magicOk=" + com.example.mynpc.core.OrgModel.isMage("mage","")
                          + " friendlyExempt=" + com.example.mynpc.core.OrgModel.magicFriendlyExempt("a","a","","");
                    }
                    ctx.getSource().sendSuccess(() -> net.minecraft.network.chat.Component.literal(msg), false);
                    return 1;
                }))
                .then(Commands.literal("slice3test").requires(src -> src.hasPermission(2)).executes(ctx -> {
                    ServerLevel level = ctx.getSource().getLevel() != null
                            ? ctx.getSource().getLevel() : ctx.getSource().getServer().overworld();
                    var from = ctx.getSource().getEntity() != null
                            ? ctx.getSource().getPosition()
                            : net.minecraft.world.phys.Vec3.atCenterOf(level.getSharedSpawnPos());
                    float yaw = ctx.getSource().getEntity() != null
                            ? ctx.getSource().getEntity().getYRot() : 0f;
                    String msg = com.example.mynpc.platform.encounter.EncounterDirector
                            .selfTest(level, from, yaw);
                    ctx.getSource().sendSuccess(() -> net.minecraft.network.chat.Component.literal(msg), false);
                    return 1;
                }))
                .then(Commands.literal("slice4test").requires(src -> src.hasPermission(2)).executes(ctx -> {
                    ServerLevel level = ctx.getSource().getLevel() != null
                            ? ctx.getSource().getLevel() : ctx.getSource().getServer().overworld();
                    var from = ctx.getSource().getEntity() != null
                            ? ctx.getSource().getPosition()
                            : net.minecraft.world.phys.Vec3.atCenterOf(level.getSharedSpawnPos());
                    float yaw = ctx.getSource().getEntity() != null
                            ? ctx.getSource().getEntity().getYRot() : 0f;
                    String msg = com.example.mynpc.platform.mount.MountService
                            .selfTest(level, from, yaw);
                    ctx.getSource().sendSuccess(() -> net.minecraft.network.chat.Component.literal(msg), false);
                    return 1;
                }))
                // 騎馬 spike：/mynpc ride "<名字>" 上馬跟隨（僱主優先，否則下令玩家；console 無跟隨目標）
                .then(Commands.literal("ride").requires(src -> src.hasPermission(2))
                        .then(Commands.argument("name", StringArgumentType.greedyString())
                                .executes(ctx -> rideNpc(ctx.getSource(),
                                        StringArgumentType.getString(ctx, "name").replace("\"", "").strip(), true))))
                .then(Commands.literal("unride").requires(src -> src.hasPermission(2))
                        .then(Commands.argument("name", StringArgumentType.greedyString())
                                .executes(ctx -> rideNpc(ctx.getSource(),
                                        StringArgumentType.getString(ctx, "name").replace("\"", "").strip(), false))))
                .then(Commands.literal("encounter")
                    .then(Commands.literal("status").executes(ctx -> {
                        ServerLevel level = ctx.getSource().getLevel() != null
                                ? ctx.getSource().getLevel() : ctx.getSource().getServer().overworld();
                        String msg = com.example.mynpc.platform.encounter.EncounterDirector
                                .status(level, ctx.getSource().getPlayer());
                        ctx.getSource().sendSuccess(() -> Component.literal(msg), false);
                        return 1;
                    }))
                    .then(Commands.literal("on").executes(ctx -> {
                        var player = ctx.getSource().getPlayer();
                        if (player == null) { ctx.getSource().sendFailure(Component.literal("只有玩家能設定自己的隨機事件開關")); return 0; }
                        com.example.mynpc.platform.relation.NpcRegistryData.get(player.serverLevel())
                                .setEncounterOptOut(player.getUUID(), false);
                        ctx.getSource().sendSuccess(() -> Component.literal("隨機事件已開啟（城內小插曲＋野外，冷卻約 12 分鐘）"), false);
                        return 1;
                    }))
                    .then(Commands.literal("off").executes(ctx -> {
                        var player = ctx.getSource().getPlayer();
                        if (player == null) { ctx.getSource().sendFailure(Component.literal("只有玩家能設定自己的隨機事件開關")); return 0; }
                        com.example.mynpc.platform.relation.NpcRegistryData.get(player.serverLevel())
                                .setEncounterOptOut(player.getUUID(), true);
                        ctx.getSource().sendSuccess(() -> Component.literal("隨機事件已關閉，不會再打擾你（/mynpc encounter on 重開）"), false);
                        return 1;
                    }))
                    .then(Commands.literal("choose")
                        .then(Commands.argument("id", StringArgumentType.word())
                        .then(Commands.argument("option", StringArgumentType.word()).executes(ctx -> {
                            var player = ctx.getSource().getPlayer();
                            if (player == null) { ctx.getSource().sendFailure(Component.literal("只有玩家能選事件選項")); return 0; }
                            String msg = com.example.mynpc.platform.encounter.EncounterDirector.choose(player,
                                    StringArgumentType.getString(ctx, "id"),
                                    StringArgumentType.getString(ctx, "option"));
                            ctx.getSource().sendSuccess(() -> Component.literal(msg), false);
                            return 1;
                        }))))
                    .then(Commands.literal("trigger").requires(src -> src.hasPermission(2))
                        .executes(ctx -> encounterTrigger(ctx, "auto", "auto"))
                        .then(Commands.argument("context", StringArgumentType.word())
                            .executes(ctx -> encounterTrigger(ctx,
                                    StringArgumentType.getString(ctx, "context"), "auto"))
                            .then(Commands.argument("skeleton", StringArgumentType.word())
                                .executes(ctx -> encounterTrigger(ctx,
                                        StringArgumentType.getString(ctx, "context"),
                                        StringArgumentType.getString(ctx, "skeleton"))))))
                    .then(Commands.literal("clear").requires(src -> src.hasPermission(2)).executes(ctx -> {
                        ServerLevel level = ctx.getSource().getLevel() != null
                                ? ctx.getSource().getLevel() : ctx.getSource().getServer().overworld();
                        int n = com.example.mynpc.platform.encounter.EncounterDirector.clearAll(level);
                        ctx.getSource().sendSuccess(() -> Component.literal("已清除 " + n + " 場進行中的隨機事件"), false);
                        return 1;
                    }))
                    .then(Commands.literal("rule").requires(src -> src.hasPermission(2))
                        .then(Commands.literal("on").executes(ctx -> encounterRule(ctx, true)))
                        .then(Commands.literal("off").executes(ctx -> encounterRule(ctx, false)))))
                .then(Commands.literal("pack").requires(src -> src.hasPermission(2))
                    .executes(ctx -> {
                        ctx.getSource().sendSuccess(() -> Component.literal(
                                com.example.mynpc.platform.config.PackService.list()), false);
                        return 1;
                    })
                    .then(Commands.argument("packId", StringArgumentType.word()).executes(ctx -> {
                        String id = StringArgumentType.getString(ctx, "packId");
                        String msg = switch (id) {
                            case "list" -> com.example.mynpc.platform.config.PackService.list();
                            case "status" -> com.example.mynpc.platform.config.PackService.status();
                            default -> com.example.mynpc.platform.config.PackService.install(id);
                        };
                        ctx.getSource().sendSuccess(() -> Component.literal(msg), true);
                        return 1;
                    })))
                // alpha5.5 閹割隔離：on=只留核心整天流程（作息/站位/睡覺/交易），
                // 關社交/八卦/閒置台詞/粒子/魔法/隨機事件/反擊；off=全部恢復。不刪碼。
                .then(Commands.literal("isolate").requires(src -> src.hasPermission(2))
                    .then(Commands.literal("on").executes(ctx -> {
                        var reg = com.example.mynpc.platform.relation.NpcRegistryData.get(
                                ctx.getSource().getServer().overworld());
                        reg.isolate();
                        ctx.getSource().sendSuccess(() -> Component.literal(
                                "[MyNPC] isolate ON：核心流程隔離（社交/八卦/台詞/粒子/魔法/事件/反擊關，作息開）"), true);
                        return 1;
                    }))
                    .then(Commands.literal("off").executes(ctx -> {
                        var reg = com.example.mynpc.platform.relation.NpcRegistryData.get(
                                ctx.getSource().getServer().overworld());
                        boolean was = reg.endIsolate();
                        ctx.getSource().sendSuccess(() -> Component.literal(was
                                ? "[MyNPC] isolate OFF：已恢復成隔離前的設定"
                                : "[MyNPC] 現在沒有在隔離，法則沒有變動"), true);
                        return 1;
                    }))
                    .executes(ctx -> {
                        var reg = com.example.mynpc.platform.relation.NpcRegistryData.get(
                                ctx.getSource().getServer().overworld());
                        StringBuilder sb = new StringBuilder("[MyNPC] isolate status");
                        for (String r : new String[]{"schedule","social","gossip","idleLines",
                                "particles","magic","randomEvents","retaliate"})
                            sb.append(' ').append(r).append('=').append(reg.rule(r));
                        ctx.getSource().sendSuccess(() -> Component.literal(sb.toString()), false);
                        return 1;
                    }))
                .then(Commands.literal("nightdiag").requires(src -> src.hasPermission(2)).executes(ctx -> {
                    int n = 0;
                    for (ServerLevel dim : ctx.getSource().getServer().getAllLevels())
                        for (var e : dim.getAllEntities())
                            if (e instanceof CustomNpc npc && npc.isAlive()) {
                                n++;
                                String line = "[MyNPC] nightdiag " + npc.nightDiagLine();
                                ctx.getSource().sendSuccess(() -> Component.literal(line), false);
                            }
                    if (n == 0) ctx.getSource().sendFailure(Component.literal("附近沒有已載入 NPC"));
                    return n;
                }))
                .then(Commands.literal("daytest").requires(src -> src.hasPermission(2)).executes(ctx -> {
                    var r = com.example.mynpc.core.NpcStateMachine.simulateDay();
                    // 真行為稽核：掃全維度已載入 NPC 的即時狀態與計數，不只純函式模擬
                    int live = 0, liveIllegal = 0, liveBlocked = 0, liveSilent = 0, liveMaxFlips = 0;
                    var hist = new java.util.TreeMap<String, Integer>();
                    for (ServerLevel dim : ctx.getSource().getServer().getAllLevels())
                        for (var e : dim.getAllEntities())
                            if (e instanceof CustomNpc npc && npc.isAlive()) {
                                live++;
                                hist.merge(npc.primaryState().name(), 1, Integer::sum);
                                liveIllegal += npc.illegalObservedCount();
                                liveBlocked += npc.stateBlockedCount();
                                liveSilent += npc.stateSilentCount();
                                liveMaxFlips = Math.max(liveMaxFlips, npc.stateMaxFlipsPerMinute());
                            }
                    // alpha5.4 物理斷言：真生成 NPC 跑整天流程（站位/招手/休息/找床躺/起床）
                    var physLevel = ctx.getSource().getLevel() != null
                            ? ctx.getSource().getLevel() : ctx.getSource().getServer().overworld();
                    var physOrigin = ctx.getSource().getEntity() != null
                            ? net.minecraft.core.BlockPos.containing(ctx.getSource().getPosition())
                            : physLevel.getSharedSpawnPos();
                    var phys = runPhysicalDayTest(physLevel, physOrigin);
                    String msg = "[MyNPC] daytest ok=" + (r.ok() && phys.ok())
                            + " physicalPassed=" + phys.passed() + " physicalFailed=" + phys.failed()
                            + " physical=[" + phys.detail() + "] labelOk=" + r.ok() + " illegal=" + r.illegal()
                            + " blocked=" + r.blocked() + " silent=" + r.silent()
                            + " failures=" + r.failures() + " maxFlipsPerMinute=" + r.maxFlipsPerMinute()
                            + " liveNpcs=" + live + " liveStates=" + hist
                            + " liveIllegal=" + liveIllegal + " liveBlocked=" + liveBlocked
                            + " liveSilent=" + liveSilent + " liveMaxFlipsPerMinute=" + liveMaxFlips
                            + " timeline=" + r.timeline();
                    ctx.getSource().sendSuccess(() -> net.minecraft.network.chat.Component.literal(msg), false);
                    return r.ok() && phys.ok() && liveSilent == 0 ? 1 : 0;
                }))
                .then(Commands.literal("slice1test").requires(src -> src.hasPermission(2)).executes(ctx -> {
                    ServerLevel level = ctx.getSource().getLevel() != null
                            ? ctx.getSource().getLevel() : ctx.getSource().getServer().overworld();
                    var base = ctx.getSource().getEntity() != null
                            ? net.minecraft.core.BlockPos.containing(ctx.getSource().getPosition()).offset(2, 0, 2)
                            : level.getSharedSpawnPos().offset(2, 0, 2);
                    // 測試建築（僅此指令明確搭建）：地板+櫃台柵欄+鐵砧+床
                    for (int dx = -2; dx <= 4; dx++) for (int dz = -2; dz <= 4; dz++)
                        level.setBlock(base.offset(dx, -1, dz),
                                net.minecraft.world.level.block.Blocks.OAK_PLANKS.defaultBlockState(), 3);
                    level.setBlock(base, net.minecraft.world.level.block.Blocks.OAK_FENCE.defaultBlockState(), 3);
                    level.setBlock(base.offset(2, 0, 0),
                            net.minecraft.world.level.block.Blocks.ANVIL.defaultBlockState(), 3);
                    var bedHead = base.offset(0, 0, 3);
                    level.setBlock(bedHead, net.minecraft.world.level.block.Blocks.RED_BED.defaultBlockState()
                            .setValue(net.minecraft.world.level.block.BedBlock.PART,
                                    net.minecraft.world.level.block.state.properties.BedPart.HEAD)
                            .setValue(net.minecraft.world.level.block.BedBlock.FACING,
                                    net.minecraft.core.Direction.NORTH), 3);
                    level.setBlock(bedHead.south(), net.minecraft.world.level.block.Blocks.RED_BED.defaultBlockState()
                            .setValue(net.minecraft.world.level.block.BedBlock.PART,
                                    net.minecraft.world.level.block.state.properties.BedPart.FOOT)
                            .setValue(net.minecraft.world.level.block.BedBlock.FACING,
                                    net.minecraft.core.Direction.NORTH), 3);
                    var bounds = new com.example.mynpc.platform.place.PlaceService.Bounds(
                            base.offset(-2, -1, -2), base.offset(4, 3, 5));
                    long hashBefore = 0;
                    for (var pos : net.minecraft.core.BlockPos.betweenClosed(bounds.min(), bounds.max()))
                        hashBefore = hashBefore * 31 + level.getBlockState(pos).hashCode();
                    var scanResult = com.example.mynpc.platform.place.PlaceService.scan(level, bounds);
                    var candidates = scanResult.candidates();
                    // 掃描排序 BED>WORK_SPOT>COUNTER；未載入區塊略過格數
                    String scanOrder = candidates.stream()
                            .map(c -> c.type().name()).collect(java.util.stream.Collectors.joining(">"));
                    var farScan = com.example.mynpc.platform.place.PlaceService.scan(level,
                            new com.example.mynpc.platform.place.PlaceService.Bounds(
                                    base.offset(100000, 0, 100000), base.offset(100006, 4, 100007)));
                    long hashAfter = 0;
                    for (var pos : net.minecraft.core.BlockPos.betweenClosed(bounds.min(), bounds.max()))
                        hashAfter = hashAfter * 31 + level.getBlockState(pos).hashCode();
                    java.util.List<com.example.mynpc.core.PlaceModel.Slot> slots = new java.util.ArrayList<>();
                    int i = 0;
                    for (var c : candidates) if (c.defaultChecked())
                        slots.add(new com.example.mynpc.core.PlaceModel.Slot("slot" + (i++), c.type(),
                                c.pos(), c.label(), com.example.mynpc.core.PlaceModel.SlotStatus.OK));
                    var place = com.example.mynpc.core.PlaceModel.create("slice1_test_shop", "測試小店",
                            level.dimension().location().toString(),
                            new com.example.mynpc.core.PlaceModel.Pos(bounds.min().getX(), bounds.min().getY(), bounds.min().getZ()),
                            new com.example.mynpc.core.PlaceModel.Pos(bounds.max().getX(), bounds.max().getY(), bounds.max().getZ()),
                            slots);
                    com.example.mynpc.platform.place.PlaceData.get(level).put(place);
                    var arch = com.example.mynpc.core.RoleArchetype.fromJson(
                            "{\"id\":\"slice1_shopkeeper\",\"name\":\"測試店主\",\"cards\":[\"COUNTER\",\"WORK_SPOT\",\"NIGHT_REST\",\"DANGER\"],\"dangerMode\":\"FLEE\",\"freeAiChat\":true,\"trades\":[{\"item\":\"minecraft:bread\",\"price\":1,\"count\":1},{\"item\":\"nope:missing_food\",\"price\":1,\"count\":1}]}");
                    String saveErr = com.example.mynpc.platform.place.PlaceService.saveArchetype(arch);
                    var npc = com.example.mynpc.platform.place.PlaceService.spawnResident(level, 0, place, arch);
                    // 敲掉櫃台 -> MISSING，資料不失
                    level.setBlock(base, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 3);
                    var fresh = com.example.mynpc.platform.place.PlaceService.refreshStatus(level, place);
                    boolean missing = fresh.slots().stream().anyMatch(sl ->
                            sl.type() == com.example.mynpc.core.PlaceModel.SlotType.COUNTER
                            && sl.status() == com.example.mynpc.core.PlaceModel.SlotStatus.MISSING);
                    // alpha1.1 硬化自檢：radius15 認領、重掃保留手動 POST/櫃台、
                    // CSV 多筆＋自訂貨幣生成交易、舊存檔 NPC 正常
                    var radiusPlace = com.example.mynpc.core.PlaceModel.createRadius(
                            "slice1_radius15", "半徑15測試", level.dimension().location().toString(),
                            new com.example.mynpc.core.PlaceModel.Pos(base.getX(), base.getY(), base.getZ()),
                            15, java.util.List.of());
                    boolean radiusOk = radiusPlace != null
                            && radiusPlace.max().x() - radiusPlace.min().x() + 1 == 31
                            && radiusPlace.max().y() - radiusPlace.min().y() + 1 == 9
                            && radiusPlace.max().z() - radiusPlace.min().z() + 1 == 31;
                    if (radiusPlace != null)
                        com.example.mynpc.platform.place.PlaceData.get(level).put(radiusPlace);
                    var manualPost = new com.example.mynpc.core.PlaceModel.Slot("manual_post_test",
                            com.example.mynpc.core.PlaceModel.SlotType.POST,
                            new com.example.mynpc.core.PlaceModel.Pos(base.getX() + 1, base.getY(), base.getZ() + 1),
                            "手動崗位", com.example.mynpc.core.PlaceModel.SlotStatus.OK);
                    var manualCounter = new com.example.mynpc.core.PlaceModel.Slot("manual_counter_test",
                            com.example.mynpc.core.PlaceModel.SlotType.COUNTER,
                            new com.example.mynpc.core.PlaceModel.Pos(base.getX(), base.getY(), base.getZ()),
                            "手動櫃台", com.example.mynpc.core.PlaceModel.SlotStatus.OK);
                    var mergeV1 = com.example.mynpc.core.PlaceModel.create("slice1_merge_shop", "合併測試店",
                            level.dimension().location().toString(),
                            new com.example.mynpc.core.PlaceModel.Pos(bounds.min().getX(), bounds.min().getY(), bounds.min().getZ()),
                            new com.example.mynpc.core.PlaceModel.Pos(bounds.max().getX(), bounds.max().getY(), bounds.max().getZ()),
                            java.util.List.of(manualPost, manualCounter));
                    com.example.mynpc.platform.place.PlaceData.get(level).put(mergeV1);
                    // 模擬重掃 apply_place：新掃描槽位（不含手動）合併後同 id 覆寫
                    var rescanned = com.example.mynpc.core.PlaceModel.mergeSlots(mergeV1.slots(), slots);
                    var mergeV2 = com.example.mynpc.core.PlaceModel.create("slice1_merge_shop", "合併測試店",
                            level.dimension().location().toString(),
                            new com.example.mynpc.core.PlaceModel.Pos(bounds.min().getX(), bounds.min().getY(), bounds.min().getZ()),
                            new com.example.mynpc.core.PlaceModel.Pos(bounds.max().getX(), bounds.max().getY(), bounds.max().getZ()),
                            rescanned);
                    com.example.mynpc.platform.place.PlaceData.get(level).put(mergeV2);
                    boolean mergeOk = mergeV2.slots().stream().anyMatch(sl -> sl.id().equals("manual_post_test"))
                            && mergeV2.slots().stream().anyMatch(sl -> sl.id().equals("manual_counter_test"));
                    var csv = com.example.mynpc.core.TradeCsvPolicy.parse(
                            "minecraft:bread:2:1,minecraft:cake:3:1,nope:missing_food:1:1",
                            item -> {
                                var rl = net.minecraft.resources.ResourceLocation.tryParse(item);
                                return rl != null && net.minecraft.core.registries.BuiltInRegistries.ITEM.containsKey(rl)
                                        ? 64 : -1;
                            });
                    java.util.List<com.example.mynpc.core.RoleArchetype.Trade> csvTrades = new java.util.ArrayList<>();
                    csv.entries().forEach(e -> csvTrades.add(new com.example.mynpc.core.RoleArchetype.Trade(
                            e.item(), e.price(), e.count(), "minecraft:gold_ingot")));
                    csvTrades.add(new com.example.mynpc.core.RoleArchetype.Trade(
                            "minecraft:apple", 1, 1, "nope:coin")); // 貨幣不存在 -> WARN 跳過
                    var csvArch = com.example.mynpc.core.RoleArchetype.sanitize(
                            new com.example.mynpc.core.RoleArchetype.Archetype(
                                    "slice1_csv_shopkeeper", "貨幣店主", "", 0,
                                    java.util.EnumSet.of(com.example.mynpc.core.RoleArchetype.Card.COUNTER),
                                    com.example.mynpc.core.RoleArchetype.DangerMode.FLEE, true,
                                    csvTrades, ""));
                    var csvNpc = com.example.mynpc.platform.place.PlaceService
                            .spawnResident(level, 0, mergeV2, csvArch);
                    boolean currencyOk = csvNpc.tradeCount() == 2 && csvNpc.tradeDefs().stream()
                            .allMatch(d -> d.buy().item().equals("minecraft:gold_ingot"));
                    // alpha1.2：不站櫃台上＋多 NPC 同店分工站位不重疊＋綁已有/解綁
                    level.setBlock(base, net.minecraft.world.level.block.Blocks.OAK_FENCE.defaultBlockState(), 3);
                    var placeNow = com.example.mynpc.platform.place.PlaceService.refreshStatus(level, place);
                    var clerkArch = com.example.mynpc.core.RoleArchetype.fromJson(
                            "{\"id\":\"slice1_clerk\",\"name\":\"測試店員\",\"cards\":[\"COUNTER\",\"NIGHT_REST\"],\"trades\":[{\"item\":\"minecraft:apple\",\"price\":1,\"count\":1}]}");
                    var clerk = com.example.mynpc.platform.place.PlaceService
                            .spawnResident(level, 0, placeNow, clerkArch);
                    var worker = com.example.mynpc.platform.spawn.NpcSpawner.spawn(level,
                            net.minecraft.world.phys.Vec3.atBottomCenterOf(base.offset(3, 0, 3)),
                            0, "測試工匠", "我是工匠", 0);
                    String bindMsg = com.example.mynpc.platform.place.PlaceService.bindExisting(
                            level, worker, placeNow, com.example.mynpc.core.PlaceModel.Role.WORKER);
                    boolean standOk = npc.getStallPos() != null && clerk.getStallPos() != null
                            && !npc.getStallPos().equals(base) && !clerk.getStallPos().equals(base)
                            && npc.getStallPos().getY() == base.getY()
                            && clerk.getStallPos().getY() == base.getY()
                            && !npc.getStallPos().equals(clerk.getStallPos());
                    boolean workStandOk = worker.getWorkSpotPos() != null
                            && !worker.getWorkSpotPos().equals(base.offset(2, 0, 0))
                            && "WORKER".equals(worker.getPlaceRole())
                            && "slice1_test_shop".equals(worker.getPlaceId());
                    int residents = com.example.mynpc.platform.place.PlaceData.get(level)
                            .residentsOf("slice1_test_shop").size();
                    com.example.mynpc.platform.place.PlaceService.unbind(level, worker);
                    boolean unbindOk = worker.getPlaceId().isBlank() && worker.getWorkSpotPos() == null
                            && com.example.mynpc.platform.place.PlaceData.get(level)
                                    .binding(worker.getUUID()) == null;
                    // alpha1.3：已存店面列表/改名/刪除（不用重圈直接管理）
                    String listJson = com.example.mynpc.platform.place.PlaceService.bindableJson(level);
                    boolean listOk = listJson.contains("\"slice1_test_shop\"")
                            && listJson.contains("\"residents\"");
                    int residentsBeforeRename = com.example.mynpc.platform.place.PlaceData.get(level)
                            .residentsOf("slice1_test_shop").size();
                    var renamed = com.example.mynpc.platform.place.PlaceService
                            .renamePlace(level, "slice1_test_shop", "改名測試店");
                    boolean renameOk = renamed != null && "改名測試店".equals(renamed.name())
                            && com.example.mynpc.platform.place.PlaceData.get(level)
                                    .residentsOf("slice1_test_shop").size() == residentsBeforeRename;
                    com.example.mynpc.platform.place.PlaceService
                            .renamePlace(level, "slice1_test_shop", "測試小店");
                    var tempPlace = com.example.mynpc.core.PlaceModel.create(
                            "slice1_temp_shop", "暫時店", level.dimension().location().toString(),
                            new com.example.mynpc.core.PlaceModel.Pos(bounds.min().getX(), bounds.min().getY(), bounds.min().getZ()),
                            new com.example.mynpc.core.PlaceModel.Pos(bounds.max().getX(), bounds.max().getY(), bounds.max().getZ()),
                            slots);
                    com.example.mynpc.platform.place.PlaceData.get(level).put(tempPlace);
                    com.example.mynpc.platform.place.PlaceService.bindExisting(level, worker,
                            tempPlace, com.example.mynpc.core.PlaceModel.Role.CLERK);
                    var deleted = com.example.mynpc.platform.place.PlaceService
                            .deletePlace(level, "slice1_temp_shop");
                    boolean deleteOk = deleted != null
                            && com.example.mynpc.platform.place.PlaceData.get(level)
                                    .place("slice1_temp_shop") == null
                            && worker.getPlaceId().isBlank()
                            && com.example.mynpc.platform.place.PlaceData.get(level)
                                    .binding(worker.getUUID()) == null
                            && com.example.mynpc.platform.place.PlaceService
                                    .deletePlace(level, "slice1_temp_shop") == null;
                    boolean wandHintOk = com.example.mynpc.platform.place.PlaceService
                            .placeAt(level, base) != null;
                    // alpha1.3 站位：半磚櫃台場景，店主/店員/夜哨都不站半磚家具頂、多人分散
                    var sb = base.offset(12, 0, 12);
                    for (int dx = -3; dx <= 3; dx++) for (int dz = -3; dz <= 3; dz++) {
                        level.setBlock(sb.offset(dx, -1, dz),
                                net.minecraft.world.level.block.Blocks.OAK_PLANKS.defaultBlockState(), 3);
                        level.setBlock(sb.offset(dx, 0, dz),
                                net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 3);
                        level.setBlock(sb.offset(dx, 1, dz),
                                net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 3);
                    }
                    // 半磚櫃台一排 + 柵欄，舊邏輯會站上去
                    for (int dx = -2; dx <= 2; dx++)
                        level.setBlock(sb.offset(dx, 0, 0),
                                net.minecraft.world.level.block.Blocks.OAK_SLAB.defaultBlockState(), 3);
                    level.setBlock(sb.offset(3, 0, 0),
                            net.minecraft.world.level.block.Blocks.OAK_FENCE.defaultBlockState(), 3);
                    var slabSlots = java.util.List.of(
                            new com.example.mynpc.core.PlaceModel.Slot("slab_counter",
                                    com.example.mynpc.core.PlaceModel.SlotType.COUNTER,
                                    new com.example.mynpc.core.PlaceModel.Pos(sb.getX(), sb.getY(), sb.getZ()),
                                    "半磚櫃台", com.example.mynpc.core.PlaceModel.SlotStatus.OK),
                            new com.example.mynpc.core.PlaceModel.Slot("slab_post",
                                    com.example.mynpc.core.PlaceModel.SlotType.POST,
                                    new com.example.mynpc.core.PlaceModel.Pos(sb.getX() + 3, sb.getY(), sb.getZ()),
                                    "柵欄崗位", com.example.mynpc.core.PlaceModel.SlotStatus.OK));
                    var slabPlace = com.example.mynpc.core.PlaceModel.create(
                            "slice1_slab_shop", "半磚店", level.dimension().location().toString(),
                            new com.example.mynpc.core.PlaceModel.Pos(sb.getX() - 3, sb.getY() - 1, sb.getZ() - 3),
                            new com.example.mynpc.core.PlaceModel.Pos(sb.getX() + 3, sb.getY() + 2, sb.getZ() + 3),
                            slabSlots);
                    com.example.mynpc.platform.place.PlaceData.get(level).put(slabPlace);
                    var slabOwner = com.example.mynpc.platform.place.PlaceService.spawnResident(
                            level, 0, slabPlace, clerkArch);
                    var slabClerk = com.example.mynpc.platform.place.PlaceService.spawnResident(
                            level, 0, slabPlace, clerkArch);
                    worker.setProfession("雇傭兵"); // alpha1.10 夜哨只派戰鬥職業，自檢先給戰鬥標籤
                    com.example.mynpc.platform.place.PlaceService.bindExisting(level, worker,
                            slabPlace, com.example.mynpc.core.PlaceModel.Role.NIGHT_WATCH);
                    var standSet = new java.util.HashSet<>(java.util.Arrays.asList(
                            slabOwner.getStallPos(), slabClerk.getStallPos(), worker.getPostPos()));
                    boolean slabStandOk = standSet.size() == 3 && standSet.stream().allMatch(pos ->
                            pos.getY() == sb.getY()
                            && com.example.mynpc.platform.place.PlaceService.isFlatStand(level, pos)
                            && slabPlace.contains(new com.example.mynpc.core.PlaceModel.Pos(
                                    pos.getX(), pos.getY(), pos.getZ())));
                    com.example.mynpc.platform.place.PlaceService.deletePlace(level, "slice1_slab_shop");
                    // alpha1.3 睡覺解耦：綁商店上班、晚上回住家床、早上櫃台站位保留
                    var hb = base.offset(-12, 0, 12);
                    for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) {
                        level.setBlock(hb.offset(dx, -1, dz),
                                net.minecraft.world.level.block.Blocks.OAK_PLANKS.defaultBlockState(), 3);
                        level.setBlock(hb.offset(dx, 0, dz),
                                net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 3);
                        level.setBlock(hb.offset(dx, 1, dz),
                                net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 3);
                    }
                    level.setBlock(hb, net.minecraft.world.level.block.Blocks.BLUE_BED.defaultBlockState()
                            .setValue(net.minecraft.world.level.block.BedBlock.PART,
                                    net.minecraft.world.level.block.state.properties.BedPart.HEAD)
                            .setValue(net.minecraft.world.level.block.BedBlock.FACING,
                                    net.minecraft.core.Direction.NORTH), 3);
                    level.setBlock(hb.south(), net.minecraft.world.level.block.Blocks.BLUE_BED.defaultBlockState()
                            .setValue(net.minecraft.world.level.block.BedBlock.PART,
                                    net.minecraft.world.level.block.state.properties.BedPart.FOOT)
                            .setValue(net.minecraft.world.level.block.BedBlock.FACING,
                                    net.minecraft.core.Direction.NORTH), 3);
                    var homePlace = com.example.mynpc.core.PlaceModel.create(
                            "slice1_home", "測試住家", level.dimension().location().toString(),
                            new com.example.mynpc.core.PlaceModel.Pos(hb.getX() - 2, hb.getY() - 1, hb.getZ() - 2),
                            new com.example.mynpc.core.PlaceModel.Pos(hb.getX() + 2, hb.getY() + 2, hb.getZ() + 3),
                            java.util.List.of(new com.example.mynpc.core.PlaceModel.Slot("home_bed",
                                    com.example.mynpc.core.PlaceModel.SlotType.BED,
                                    new com.example.mynpc.core.PlaceModel.Pos(hb.getX(), hb.getY(), hb.getZ()),
                                    "住家床", com.example.mynpc.core.PlaceModel.SlotStatus.OK)));
                    com.example.mynpc.platform.place.PlaceData.get(level).put(homePlace);
                    var shopNow = com.example.mynpc.platform.place.PlaceService.refreshStatus(level, place);
                    com.example.mynpc.platform.place.PlaceService.bindExisting(level, worker, shopNow,
                            com.example.mynpc.core.PlaceModel.Role.CLERK,
                            com.example.mynpc.core.PlaceModel.SleepMode.HOME, "slice1_home");
                    boolean homeSleepOk = "HOME".equals(worker.getSleepMode())
                            && hb.equals(worker.getSleepPos())
                            && hb.equals(worker.sleepAnchor())
                            && "slice1_test_shop".equals(worker.getPlaceId())
                            && worker.getStallPos() != null;
                    // 再派去別間店（預設）不覆蓋住家
                    com.example.mynpc.platform.place.PlaceService.bindExisting(level, worker, slabPlace,
                            com.example.mynpc.core.PlaceModel.Role.CLERK);
                    boolean homeKeptOk = "HOME".equals(worker.getSleepMode())
                            && hb.equals(worker.getSleepPos());
                    // 新居民預設不睡商店；明確住店裡才綁商店床
                    var noLive = com.example.mynpc.platform.place.PlaceService
                            .spawnResident(level, 0, shopNow, clerkArch, false);
                    var liveIn = com.example.mynpc.platform.place.PlaceService
                            .spawnResident(level, 0, shopNow, clerkArch, true);
                    boolean liveOk = "NONE".equals(noLive.getSleepMode())
                            && noLive.getSleepPos() == null && noLive.sleepAnchor() == null
                            && "WORK".equals(liveIn.getSleepMode()) && liveIn.getSleepPos() != null;
                    // alpha1.3 魔杖手動站位：優先於自動、存檔往返保留
                    var manualFeet = base.offset(4, 0, 4);
                    level.setBlock(manualFeet.below(),
                            net.minecraft.world.level.block.Blocks.OAK_PLANKS.defaultBlockState(), 3);
                    level.setBlock(manualFeet,
                            net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 3);
                    level.setBlock(manualFeet.above(),
                            net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 3);
                    String manualErr = com.example.mynpc.platform.place.PlaceService.setManualStand(
                            level, com.example.mynpc.platform.place.PlaceData.get(level)
                                    .place("slice1_test_shop"),
                            com.example.mynpc.core.PlaceModel.Role.CLERK, manualFeet);
                    boolean manualStandOk = manualErr == null;
                    // worker 目前 CLERK 綁 slab 店，改綁回測試店應站手動格
                    com.example.mynpc.platform.place.PlaceService.bindExisting(level, worker,
                            com.example.mynpc.platform.place.PlaceData.get(level)
                                    .place("slice1_test_shop"),
                            com.example.mynpc.core.PlaceModel.Role.CLERK,
                            com.example.mynpc.core.PlaceModel.SleepMode.HOME, "slice1_home");
                    manualStandOk = manualStandOk && (manualFeet.equals(worker.getStallPos())
                            || level.getEntities(com.example.mynpc.platform.registry.ModEntities.NPC.get(),
                                    e -> manualFeet.equals(e.getStallPos())).size() >= 1);
                    var placeJson = com.example.mynpc.core.PlaceModel.toJson(
                            com.example.mynpc.platform.place.PlaceData.get(level)
                                    .place("slice1_test_shop"));
                    var reloaded = com.example.mynpc.core.PlaceModel.fromJson(placeJson);
                    manualStandOk = manualStandOk && reloaded != null && reloaded.slots().stream()
                            .anyMatch(sl -> "手動站位:CLERK".equals(sl.label())
                                    && sl.pos().x() == manualFeet.getX()
                                    && sl.pos().z() == manualFeet.getZ());
                    // alpha1.5 魔杖/裝備/職位顯示自檢
                    worker.clearRoute();
                    boolean wandRouteOk = worker.addRoutePoint(base.offset(1, 0, 1)).isEmpty()
                            && worker.addRoutePoint(base.offset(3, 0, 1)).isEmpty()
                            && worker.getRoutePoints().size() == 2
                            && worker.removeRoutePointAt(base.offset(1, -1, 1)).isEmpty()
                            && worker.getRoutePoints().size() == 1;
                    String equipMsg = worker.equipTemplate("minecraft:iron_sword");
                    boolean equipOk = equipMsg.contains("穿上")
                            && worker.getMainHandItem().is(net.minecraft.world.item.Items.IRON_SWORD)
                            && worker.equipTemplate("minecraft:command_block").contains("黑名單")
                            && worker.equipTemplate("minecraft:bread").contains("不是可穿戴");
                    worker.setCustomRoleName("廚師");
                    boolean roleDisplayOk = "廚師".equals(worker.roleDisplayName());
                    worker.setHealth(5.0F);
                    worker.setBaseMaxHealth(60);
                    boolean maxHealthOk = worker.getMaxHealth() >= 60 && worker.getHealth() < worker.getMaxHealth(); // 調高不補滿（缺血量保留）
                    worker.setBaseMaxHealth(20);
                    // alpha1.6 作息儲存鏈：GUI JSON→parse→apply→編輯預填→NBT往返，值一致；
                    // 非法段長自動調整不靜默丟棄；「依職業」真的套用
                    var schedOpts = com.example.mynpc.platform.spawn.AdvancedOptions.parse(
                            "{\"professionId\":\"" + worker.getProfessionId()
                            + "\",\"schedule\":{\"preset\":\"custom\",\"workStart\":8,\"workEnd\":17,\"sleepStart\":23}}");
                    schedOpts.applyTo(worker);
                    String prefill = com.example.mynpc.platform.spawn.AdvancedOptions.toJson(worker);
                    var schedTag = new net.minecraft.nbt.CompoundTag();
                    worker.saveWithoutId(schedTag);
                    var schedReload = com.example.mynpc.platform.registry.ModEntities.NPC.get().create(level);
                    if (schedReload != null) schedReload.load(schedTag);
                    var badOpts = com.example.mynpc.platform.spawn.AdvancedOptions.parse(
                            "{\"professionId\":\"" + worker.getProfessionId()
                            + "\",\"schedule\":{\"preset\":\"custom\",\"workStart\":6,\"workEnd\":22,\"sleepStart\":22}}");
                    boolean scheduleOk = schedOpts.schedule() != null
                            && com.example.mynpc.platform.spawn.AdvancedOptions.tickToHour(worker.getSchedule().workStart()) == 8
                            && com.example.mynpc.platform.spawn.AdvancedOptions.tickToHour(worker.getSchedule().workEnd()) == 17
                            && com.example.mynpc.platform.spawn.AdvancedOptions.tickToHour(worker.getSchedule().sleepStart()) == 23
                            && prefill.contains("\"workStart\":8") && prefill.contains("\"sleepStart\":23")
                            && schedReload != null
                            && schedReload.getSchedule().equals(worker.getSchedule())
                            && badOpts.schedule() != null && !badOpts.notices().isEmpty();
                    if (schedReload != null) schedReload.discard();
                    // alpha1.6 階梯櫃台站位：相鄰格+面對櫃台(顧客側暢通優先)；手動站位精確那格
                    var stb = base.offset(24, 0, -16);
                    for (int dx = -3; dx <= 3; dx++) for (int dz = -3; dz <= 3; dz++) {
                        level.setBlock(stb.offset(dx, -1, dz),
                                net.minecraft.world.level.block.Blocks.OAK_PLANKS.defaultBlockState(), 3);
                        level.setBlock(stb.offset(dx, 0, dz),
                                net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 3);
                        level.setBlock(stb.offset(dx, 1, dz),
                                net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 3);
                    }
                    level.setBlock(stb, net.minecraft.world.level.block.Blocks.OAK_STAIRS.defaultBlockState()
                            .setValue(net.minecraft.world.level.block.StairBlock.FACING,
                                    net.minecraft.core.Direction.SOUTH), 3);
                    var stairPlace = com.example.mynpc.core.PlaceModel.create(
                            "slice1_stair_shop", "階梯櫃台店", level.dimension().location().toString(),
                            new com.example.mynpc.core.PlaceModel.Pos(stb.getX() - 3, stb.getY() - 1, stb.getZ() - 3),
                            new com.example.mynpc.core.PlaceModel.Pos(stb.getX() + 3, stb.getY() + 2, stb.getZ() + 3),
                            java.util.List.of(new com.example.mynpc.core.PlaceModel.Slot("stair_counter",
                                    com.example.mynpc.core.PlaceModel.SlotType.COUNTER,
                                    new com.example.mynpc.core.PlaceModel.Pos(stb.getX(), stb.getY(), stb.getZ()),
                                    "階梯櫃台", com.example.mynpc.core.PlaceModel.SlotStatus.OK)));
                    com.example.mynpc.platform.place.PlaceData.get(level).put(stairPlace);
                    com.example.mynpc.platform.place.PlaceService.bindExisting(level, worker,
                            stairPlace, com.example.mynpc.core.PlaceModel.Role.OWNER);
                    var autoStand = worker.getStallPos();
                    float autoYaw = worker.getStallYaw();
                    float expectYaw = (float) Math.toDegrees(Math.atan2(
                            -((double) stb.getX() - autoStand.getX()),
                            (double) stb.getZ() - autoStand.getZ()));
                    boolean stairStandOk = autoStand != null
                            && Math.abs(autoStand.getX() - stb.getX())
                               + Math.abs(autoStand.getZ() - stb.getZ()) == 1
                            && autoStand.getY() == stb.getY()
                            && Math.abs(net.minecraft.util.Mth.wrapDegrees(
                                    autoYaw - expectYaw)) < 0.01F;
                    var manualCell = stb.offset(-2, 0, 2);
                    String manualStairErr = com.example.mynpc.platform.place.PlaceService.setManualStand(
                            level, com.example.mynpc.platform.place.PlaceData.get(level)
                                    .place("slice1_stair_shop"),
                            com.example.mynpc.core.PlaceModel.Role.OWNER, manualCell);
                    boolean manualExactOk = manualStairErr == null
                            && manualCell.equals(worker.getStallPos());
                    // alpha1.7 同店多人站位：3人同櫃台站格互異；強制同格自癒；離開釋放後新人可用
                    var stairNow = com.example.mynpc.platform.place.PlaceData.get(level)
                            .place("slice1_stair_shop");
                    var mate1 = com.example.mynpc.platform.place.PlaceService.spawnResident(
                            level, 0, stairNow, clerkArch, false);
                    var mate2 = com.example.mynpc.platform.place.PlaceService.spawnResident(
                            level, 0, stairNow, clerkArch, false);
                    var trio = new java.util.HashSet<>(java.util.List.of(
                            worker.getStallPos(), mate1.getStallPos(), mate2.getStallPos()));
                    boolean trioOk = trio.size() == 3;
                    // 模擬舊存檔兩人同格 -> 自癒重排互異
                    mate2.setStall(mate1.getStallPos(), stairNow.name(), Float.NaN);
                    com.example.mynpc.platform.place.PlaceService.rebalanceIfDuplicate(level, mate2);
                    boolean dupHealOk = !mate2.getStallPos().equals(mate1.getStallPos())
                            && !mate2.getStallPos().equals(worker.getStallPos());
                    // 一人離開釋放站格，新人綁入站格仍互異
                    var freed = mate1.getStallPos();
                    com.example.mynpc.platform.place.PlaceService.unbind(level, mate1);
                    com.example.mynpc.platform.place.PlaceService.bindExisting(level, mate1,
                            stairNow, com.example.mynpc.core.PlaceModel.Role.CLERK);
                    boolean releaseOk = mate1.getStallPos() != null
                            && !mate1.getStallPos().equals(worker.getStallPos())
                            && !mate1.getStallPos().equals(mate2.getStallPos());
                    boolean multiStandOk = trioOk && dupHealOk && releaseOk;
                    // alpha1.10 夜哨只派戰鬥標籤：非戰鬥被擋不改狀態，雇傭兵放行
                    worker.setProfession("工匠"); worker.setCustomRoleName("");
                    String roleBeforeNight = worker.getPlaceRole();
                    String rejectMsg = com.example.mynpc.platform.place.PlaceService.bindExisting(
                            level, worker, stairNow,
                            com.example.mynpc.core.PlaceModel.Role.NIGHT_WATCH,
                            com.example.mynpc.core.PlaceModel.SleepMode.HOME, "slice1_home");
                    boolean nightRejectOk = !worker.canFight()
                            && rejectMsg.contains("夜哨要能打的人")
                            && roleBeforeNight.equals(worker.getPlaceRole())
                            && !worker.isNightWatch();
                    worker.setProfession("雇傭兵");
                    // alpha1.8 夜哨晚上站崗不睡白天休息；住家選「無」清住家就近休息不崩
                    com.example.mynpc.platform.place.PlaceService.bindExisting(level, worker,
                            stairNow, com.example.mynpc.core.PlaceModel.Role.NIGHT_WATCH,
                            com.example.mynpc.core.PlaceModel.SleepMode.HOME, "slice1_home");
                    boolean nightWatchOk = nightRejectOk && worker.canFight() && worker.isNightWatch()
                            && worker.effectivePhaseAt(18000) == com.example.mynpc.core.Depth.Phase.WORK
                            && worker.effectivePhaseAt(6000) == com.example.mynpc.core.Depth.Phase.REST
                            && worker.getPostPos() != null;
                    // alpha1.11 夜哨攻擊+店家期間不接僱傭：夜間WORK索敵判定、僱傭拒絕含店家、按鈕隱藏
                    var zombie = net.minecraft.world.entity.EntityType.ZOMBIE.create(level);
                    boolean nightAttackOk = false;
                    if (zombie != null && worker.getPostPos() != null) {
                        zombie.moveTo(worker.getPostPos().getX() + 3.5D, worker.getPostPos().getY(),
                                worker.getPostPos().getZ() + 0.5D, 0, 0);
                        level.addFreshEntity(zombie);
                        nightAttackOk = worker.nightWatchWouldAttackAt(zombie, 18000)
                                && !worker.nightWatchWouldAttackAt(zombie, 6000);
                        zombie.discard();
                    }
                    boolean landingOk = com.example.mynpc.platform.entity.CustomNpc
                            .safeLandingNear(level, worker.blockPosition()) != null;
                    String hireBlockMsg = worker.hireRefusal(new java.util.UUID(0, 1), 0);
                    boolean hireBlockedOk = worker.isPlaceBound() && !worker.hireButtonVisible()
                            && hireBlockMsg != null && hireBlockMsg.contains("店家")
                            && hireBlockMsg.contains("夜哨");
                    com.example.mynpc.platform.place.PlaceService.bindExisting(level, worker,
                            stairNow, com.example.mynpc.core.PlaceModel.Role.CLERK,
                            com.example.mynpc.core.PlaceModel.SleepMode.HOME, "slice1_home");
                    boolean hadHome = "slice1_home".equals(worker.getHomePlaceId());
                    com.example.mynpc.platform.place.PlaceService.bindExisting(level, worker,
                            stairNow, com.example.mynpc.core.PlaceModel.Role.CLERK,
                            com.example.mynpc.core.PlaceModel.SleepMode.NONE,
                            com.example.mynpc.core.PlaceModel.NO_HOME);
                    // alpha1.8 自訂職位：新增進店、派人下拉資料含職位、自訂站位槽位區分
                    String posErr = com.example.mynpc.platform.place.PlaceService.addPosition(
                            level, "slice1_stair_shop", "廚師",
                            com.example.mynpc.core.PlaceModel.Duty.WORK);
                    var chefCell = stb.offset(2, 0, 2);
                    level.setBlock(chefCell.below(),
                            net.minecraft.world.level.block.Blocks.OAK_PLANKS.defaultBlockState(), 3);
                    level.setBlock(chefCell, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 3);
                    level.setBlock(chefCell.above(), net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 3);
                    String chefStandErr = com.example.mynpc.platform.place.PlaceService.setManualStand(
                            level, com.example.mynpc.platform.place.PlaceData.get(level)
                                    .place("slice1_stair_shop"),
                            com.example.mynpc.core.PlaceModel.Role.WORKER, chefCell, "廚師");
                    worker.setCustomRoleName("廚師");
                    String chefBindMsg = com.example.mynpc.platform.place.PlaceService.bindExisting(level, worker,
                            com.example.mynpc.platform.place.PlaceData.get(level)
                                    .place("slice1_stair_shop"),
                            com.example.mynpc.core.PlaceModel.Role.WORKER,
                            com.example.mynpc.core.PlaceModel.SleepMode.NONE,
                            com.example.mynpc.core.PlaceModel.NO_HOME);
                    boolean positionOk = posErr == null && chefStandErr == null
                            && com.example.mynpc.platform.place.PlaceData.get(level)
                                    .positionsOf("slice1_stair_shop").stream()
                                    .anyMatch(pp -> pp.name().equals("廚師"))
                            && com.example.mynpc.platform.place.PlaceService.bindableJson(level)
                                    .contains("廚師")
                            && chefCell.equals(worker.getWorkSpotPos())
                            && "廚師".equals(worker.roleDisplayName());
                    // 職位改名/刪除同步：清單、NPC顯示名、手動站位槽一起變
                    String renErr = com.example.mynpc.platform.place.PlaceService.renamePosition(
                            level, "slice1_stair_shop", "廚師", "主廚");
                    boolean renameSyncOk = renErr == null
                            && "主廚".equals(worker.roleDisplayName())
                            && com.example.mynpc.platform.place.PlaceService.bindableJson(level)
                                    .contains("主廚");
                    String delErr = com.example.mynpc.platform.place.PlaceService.deletePosition(
                            level, "slice1_stair_shop", "主廚");
                    boolean deleteSyncOk = delErr == null
                            && com.example.mynpc.platform.place.PlaceData.get(level)
                                    .positionsOf("slice1_stair_shop").isEmpty()
                            && worker.getCustomRoleName().isBlank();
                    positionOk = positionOk && renameSyncOk && deleteSyncOk;
                    boolean noHomeOk = hadHome && "NONE".equals(worker.getSleepMode())
                            && worker.getHomePlaceId().isBlank()
                            && worker.getSleepPos() == null && worker.sleepAnchor() == null;
                    // alpha1.13：綁店+住家無，晚上就近找床睡（不被店設定卡住）
                    var nearBed = worker.blockPosition().offset(2, 0, 0);
                    level.setBlock(nearBed, net.minecraft.world.level.block.Blocks.BLUE_BED
                            .defaultBlockState()
                            .setValue(net.minecraft.world.level.block.BedBlock.PART,
                                    net.minecraft.world.level.block.state.properties.BedPart.HEAD)
                            .setValue(net.minecraft.world.level.block.BedBlock.FACING,
                                    net.minecraft.core.Direction.NORTH), 3);
                    level.setBlock(nearBed.south(), net.minecraft.world.level.block.Blocks.BLUE_BED
                            .defaultBlockState()
                            .setValue(net.minecraft.world.level.block.BedBlock.PART,
                                    net.minecraft.world.level.block.state.properties.BedPart.FOOT)
                            .setValue(net.minecraft.world.level.block.BedBlock.FACING,
                                    net.minecraft.core.Direction.NORTH), 3);
                    boolean nearbyBedOk = worker.isPlaceBound()
                            && nearBed.equals(worker.findSleepBed(level));
                    // alpha1.15：夜哨白天休息不來回（漫步對角<回錨門檻）＋
                    // 魔杖選取跨模式保留（看狀態→圈房子→設站位→巡邏路線對象還在）
                    boolean restStableOk = com.example.mynpc.core.Depth.restStrollRadius(true) == 2
                            && 2.0 * com.example.mynpc.core.Depth.restStrollRadius(false) * Depth.restStrollRadius(false)
                                    < com.example.mynpc.core.Depth.restReturnDistSq();
                    var wm = com.example.mynpc.core.WandMode.INSPECT;
                    boolean wandSelectKeepOk = true;
                    for (int wi = 0; wi < 3; wi++) { wm = wm.cycle(1); wandSelectKeepOk &= wm.keepsSelection(); }
                    wandSelectKeepOk &= com.example.mynpc.core.WandMode.SPOT.keepsSelection()
                            && com.example.mynpc.core.WandMode.SPOT.actionFor(
                                    com.example.mynpc.core.WandMode.Target.NPC, true, false).equals("select")
                            && wm == com.example.mynpc.core.WandMode.ROUTE
                            && com.example.mynpc.core.WandMode.ROUTE.actionFor(
                                    com.example.mynpc.core.WandMode.Target.NPC, true, false).equals("select");
                    com.example.mynpc.platform.place.PlaceService.deletePlace(level, "slice1_stair_shop");
                    var allNpcs = level.getEntities(
                            com.example.mynpc.platform.registry.ModEntities.NPC.get(), e -> true);
                    boolean oldNpcsOk = allNpcs.stream()
                            .allMatch(e -> e.getNpcName() != null && !e.getNpcName().isBlank());
                    String msg = "[MyNPC] slice1test hashSame=" + (hashBefore == hashAfter)
                            + " candidates=" + candidates.size() + " slots=" + slots.size()
                            + " saveErr=" + saveErr + " npc=" + npc.getNpcName()
                            + " placeId=" + npc.getPlaceId() + " trades=" + npc.tradeCount()
                            + " canTrade=" + npc.canTrade() + " counterMissing=" + missing
                            + " placeKept=" + (com.example.mynpc.platform.place.PlaceData.get(level)
                                    .place("slice1_test_shop") != null)
                            + " scanOrder=" + scanOrder + " skipped=" + scanResult.skipped()
                            + " farSkipped=" + farScan.skipped() + "/" + farScan.candidates().size()
                            + " radius15=" + radiusOk + " mergeManual=" + mergeOk
                            + " csvEntries=" + csv.entries().size() + " csvRejected=" + csv.rejected().size()
                            + " currencyTrades=" + csvNpc.tradeCount() + " currencyOk=" + currencyOk
                            + " standOk=" + standOk + " clerkStand=" + clerk.getStallPos()
                            + " workStandOk=" + workStandOk + " residents=" + residents
                            + " unbindOk=" + unbindOk + " bindMsg=" + bindMsg
                            + " listOk=" + listOk + " renameOk=" + renameOk + " deleteOk=" + deleteOk
                            + " wandHintOk=" + wandHintOk + " slabStandOk=" + slabStandOk
                            + " slabStands=" + standSet + " homeSleepOk=" + homeSleepOk
                            + " homeKeptOk=" + homeKeptOk + " liveOk=" + liveOk
                            + " manualStandOk=" + manualStandOk + " manualErr=" + manualErr
                            + " workerStall=" + worker.getStallPos()
                            + " wandRouteOk=" + wandRouteOk + " equipOk=" + equipOk
                            + " roleDisplayOk=" + roleDisplayOk + " maxHealthOk=" + maxHealthOk + " scheduleOk=" + scheduleOk + " stairStandOk=" + stairStandOk + " autoStand=" + autoStand
                            + " stallYaw=" + autoYaw + " manualExactOk=" + manualExactOk
                            + " multiStandOk=" + multiStandOk + " trioStands=" + trio
                            + " nightWatchOk=" + nightWatchOk + " nightAttackOk=" + nightAttackOk + " hireBlockedOk=" + hireBlockedOk + " landingOk=" + landingOk + " noHomeOk=" + noHomeOk + " nearbyBedOk=" + nearbyBedOk + " positionOk=" + positionOk  + " restStableOk=" + restStableOk + " wandSelectKeepOk=" + wandSelectKeepOk
                            + " npcs=" + allNpcs.size() + " oldNpcsOk=" + oldNpcsOk;
                    ctx.getSource().sendSuccess(() -> Component.literal(msg), false);
                    return 1;
                }))
                .then(Commands.literal("kai").requires(src -> src.hasPermission(2)).executes(ctx -> {
                    ServerLevel level = ctx.getSource().getLevel();
                    CustomNpc npc = ModEntities.NPC.get().create(level);
                    if (npc == null) {
                        ctx.getSource().sendFailure(Component.literal("生成失敗"));
                        return 0;
                    }
                    var pos = ctx.getSource().getPosition();
                    npc.moveTo(pos.x, pos.y, pos.z, 0, 0);
                    npc.applyData(ChatService.KAI);
                    npc.applyDepthPreset(PresetStore.depthPreset("mercenary_kai"));
                    npc.applyEconomyPreset(PresetStore.economyPreset("mercenary_kai"));
                    npc.setProfessionId("mercenary", 32);
                    npc.setTemplateId("mercenary_kai");
                    level.addFreshEntity(npc);
                    com.example.mynpc.platform.relation.RelationService.onSpawn(level, npc, true);
                    ctx.getSource().sendSuccess(
                            () -> Component.literal("已生成 " + ChatService.KAI.name + "，右鍵他開始對話"), true);
                    return 1;
                }))
                .then(Commands.literal("talk")
                        .then(Commands.argument("message", StringArgumentType.greedyString())
                                .executes(ctx -> {
                                    String message = StringArgumentType.getString(ctx, "message");
                                    ServerLevel level = ctx.getSource().getLevel();
                                    CustomNpc npc = findNpc(level, ctx.getSource().getPosition());
                                    if (npc == null) {
                                        ctx.getSource().sendFailure(Component.literal(
                                                "附近沒有 NPC，先用 /mynpc kai 生成一隻"));
                                        return 0;
                                    }
                                    ServerPlayer player = ctx.getSource().getPlayer();
                                    ChatService.talk(ctx.getSource().getServer(), player, npc, message);
                                    return 1;
                                })))
                .then(Commands.literal("create").requires(src -> src.hasPermission(2)).executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayer();
                    if (player == null) {
                        ctx.getSource().sendFailure(Component.literal(
                                "GUI 只能在遊戲裡開，主控台請用 /mynpc spawn"));
                        return 0;
                    }
                    PacketDistributor.sendToPlayer(player, new OpenCreateGuiPayload(com.example.mynpc.platform.chat.ChatService.canUseAiEnrich(), com.example.mynpc.platform.config.PresetStore.professionListJson(), com.example.mynpc.platform.config.PresetStore.worldListJson(), com.example.mynpc.platform.relation.RelationService.choicesJson(player.serverLevel(), player.position(), null)));
                    return 1;
                }))
                .then(Commands.literal("spawn").requires(src -> src.hasPermission(2))
                        .then(Commands.argument("name", StringArgumentType.string())
                                .then(Commands.argument("skinId", IntegerArgumentType.integer())
                                        .then(Commands.argument("persona", StringArgumentType.greedyString())
                                                .executes(ctx -> spawnFromCommand(ctx.getSource(),
                                                        StringArgumentType.getString(ctx, "name"),
                                                        IntegerArgumentType.getInteger(ctx, "skinId"),
                                                        StringArgumentType.getString(ctx, "persona")))))))
                .then(Commands.literal("memory").executes(ctx -> {
                    CustomNpc npc = findNpc(ctx.getSource().getLevel(), ctx.getSource().getPosition());
                    if (npc == null) {
                        ctx.getSource().sendFailure(Component.literal("附近沒有 NPC"));
                        return 0;
                    }
                    // 1.1：記憶摘要只給 OP，或正在跟這隻對話的玩家本人看（審查第 7 項）。
                    ServerPlayer viewer = ctx.getSource().getPlayer();
                    boolean allowed = ctx.getSource().hasPermission(2)
                            || (viewer != null && npc.getUUID().equals(ChatService.pendingNpc(viewer)));
                    if (!allowed) {
                        ctx.getSource().sendFailure(Component.literal(
                                "查看記憶需要 OP 權限，或先右鍵這隻 NPC 開始對話"));
                        return 0;
                    }
                    ctx.getSource().sendSuccess(
                            () -> Component.literal(ChatService.memoryInfo(npc)), false);
                    return 1;
                }))
                .then(Commands.literal("forget").requires(src -> src.hasPermission(2)).executes(ctx -> {
                    CustomNpc npc = findNpc(ctx.getSource().getLevel(), ctx.getSource().getPosition());
                    if (npc == null) {
                        ctx.getSource().sendFailure(Component.literal("附近沒有 NPC"));
                        return 0;
                    }
                    ChatService.forget(npc);
                    ctx.getSource().sendSuccess(() -> Component.literal(
                            "已清除 " + npc.getNpcName() + " 的記憶，他現在不記得你了"), true);
                    return 1;
                }))
                .then(Commands.literal("summon").requires(src -> src.hasPermission(2))
                        .then(Commands.argument("templateId", StringArgumentType.word())
                                .executes(ctx -> summonTemplate(ctx.getSource(),
                                        StringArgumentType.getString(ctx, "templateId")))))
                .then(Commands.literal("list").requires(src -> src.hasPermission(2)).executes(ctx -> listNpcs(ctx.getSource())))
                .then(Commands.literal("tp").requires(src -> src.hasPermission(2))
                        .then(Commands.argument("name", StringArgumentType.string())
                                .executes(ctx -> tpNpc(ctx.getSource(),
                                        StringArgumentType.getString(ctx, "name"), null))
                                .then(Commands.argument("x", DoubleArgumentType.doubleArg())
                                        .then(Commands.argument("y", DoubleArgumentType.doubleArg())
                                                .then(Commands.argument("z", DoubleArgumentType.doubleArg())
                                                        .executes(ctx -> tpNpc(ctx.getSource(),
                                                                StringArgumentType.getString(ctx, "name"),
                                                                new net.minecraft.world.phys.Vec3(
                                                                        DoubleArgumentType.getDouble(ctx, "x"),
                                                                        DoubleArgumentType.getDouble(ctx, "y"),
                                                                        DoubleArgumentType.getDouble(ctx, "z")))))))))

                .then(Commands.literal("remove").requires(src -> src.hasPermission(2))
                        .then(Commands.argument("name", StringArgumentType.string())
                                .executes(ctx -> removeNpc(ctx.getSource(),
                                        StringArgumentType.getString(ctx, "name")))))
                .then(Commands.literal("setworld").requires(src -> src.hasPermission(2))
                        .then(Commands.argument("name", StringArgumentType.string())
                                .then(Commands.argument("worldId", StringArgumentType.word())
                                        .executes(ctx -> setWorld(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "name"),
                                                StringArgumentType.getString(ctx, "worldId"))))))
                .then(Commands.literal("talkto")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .then(Commands.argument("message", StringArgumentType.greedyString())
                                        .executes(ctx -> {
                                            CustomNpc npc = findNpcByName(ctx.getSource().getLevel(),
                                                    StringArgumentType.getString(ctx, "name"));
                                            if (npc == null) {
                                                ctx.getSource().sendFailure(Component.literal("找不到這個名稱的 NPC"));
                                                return 0;
                                            }
                                            ChatService.talk(ctx.getSource().getServer(),
                                                    ctx.getSource().getPlayer(), npc,
                                                    StringArgumentType.getString(ctx, "message"));
                                            return 1;
                                        }))))
                .then(Commands.literal("behavior").requires(src -> src.hasPermission(2))
                        .then(Commands.argument("name", StringArgumentType.string())
                                .then(Commands.argument("action", StringArgumentType.word())
                                        .executes(ctx -> setBehavior(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "name"),
                                                StringArgumentType.getString(ctx, "action"), null))
                                        .then(Commands.argument("target", StringArgumentType.string())
                                                .executes(ctx -> setBehavior(ctx.getSource(),
                                                        StringArgumentType.getString(ctx, "name"),
                                                        StringArgumentType.getString(ctx, "action"),
                                                        StringArgumentType.getString(ctx, "target")))))))
                .then(Commands.literal("modules").requires(src -> src.hasPermission(2))
                        .then(Commands.argument("name", StringArgumentType.string())
                                .executes(ctx -> modulesNpc(ctx.getSource(),
                                        StringArgumentType.getString(ctx, "name"), null))
                                .then(Commands.argument("csv", StringArgumentType.greedyString())
                                        .executes(ctx -> modulesNpc(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "name"),
                                                StringArgumentType.getString(ctx, "csv"))))))
                .then(Commands.literal("schedule").requires(src -> src.hasPermission(2))
                        .then(Commands.argument("name", StringArgumentType.string())
                                .executes(ctx -> scheduleNpc(ctx.getSource(),
                                        StringArgumentType.getString(ctx, "name"), null))
                                .then(Commands.argument("spec", StringArgumentType.greedyString())
                                        .executes(ctx -> scheduleNpc(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "name"),
                                                StringArgumentType.getString(ctx, "spec"))))))
                .then(Commands.literal("tradeset").requires(src -> src.hasPermission(2))
                        .then(Commands.argument("name", StringArgumentType.string())
                                .executes(ctx -> tradesetNpc(ctx.getSource(),
                                        StringArgumentType.getString(ctx, "name"), null))
                                .then(Commands.argument("spec", StringArgumentType.greedyString())
                                        .executes(ctx -> tradesetNpc(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "name"),
                                                StringArgumentType.getString(ctx, "spec"))))))
                .then(Commands.literal("interactions").requires(src -> src.hasPermission(2))
                        .then(Commands.argument("name", StringArgumentType.string())
                                .executes(ctx -> interactionsNpc(ctx.getSource(),
                                        StringArgumentType.getString(ctx, "name"), null))
                                .then(Commands.argument("csv", StringArgumentType.greedyString())
                                        .executes(ctx -> interactionsNpc(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "name"),
                                                StringArgumentType.getString(ctx, "csv"))))))
                .then(Commands.literal("setmaxhealth").requires(src -> src.hasPermission(2))
                        .then(Commands.argument("name", StringArgumentType.string())
                                .then(Commands.argument("value", IntegerArgumentType.integer())
                                        .executes(ctx -> setMaxHealthNpc(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "name"),
                                                IntegerArgumentType.getInteger(ctx, "value"))))))
                .then(Commands.literal("route").requires(src -> src.hasPermission(2))
                        .then(Commands.argument("name", StringArgumentType.string())
                                .executes(ctx -> routeNpc(ctx.getSource(),
                                        StringArgumentType.getString(ctx, "name"), null))
                                .then(Commands.argument("spec", StringArgumentType.greedyString())
                                        .executes(ctx -> routeNpc(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "name"),
                                                StringArgumentType.getString(ctx, "spec"))))))
                .then(Commands.literal("stall").requires(src -> src.hasPermission(2))
                        .then(Commands.argument("name", StringArgumentType.string())
                                .executes(ctx -> stallNpc(ctx.getSource(),
                                        StringArgumentType.getString(ctx, "name"), null))
                                .then(Commands.argument("spec", StringArgumentType.greedyString())
                                        .executes(ctx -> stallNpc(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "name"),
                                                StringArgumentType.getString(ctx, "spec"))))))
                .then(Commands.literal("info").requires(src -> src.hasPermission(2))
                        .then(Commands.argument("name", StringArgumentType.string())
                                .executes(ctx -> infoNpc(ctx.getSource(),
                                        StringArgumentType.getString(ctx, "name")))))
                .then(Commands.literal("mood")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .executes(ctx -> moodNpc(ctx.getSource(),
                                        StringArgumentType.getString(ctx, "name")))))
                .then(Commands.literal("affinity").requires(src -> src.hasPermission(2))
                        .then(Commands.argument("name", StringArgumentType.string())
                                .then(Commands.argument("delta", IntegerArgumentType.integer(-100, 100))
                                        .executes(ctx -> affinityNpc(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "name"),
                                                IntegerArgumentType.getInteger(ctx, "delta"))))))
                .then(Commands.literal("idle").requires(src -> src.hasPermission(2))
                        .then(Commands.argument("name", StringArgumentType.string())
                                .executes(ctx -> idleNpc(ctx.getSource(),
                                        StringArgumentType.getString(ctx, "name")))))
                .then(Commands.literal("reload").requires(src -> src.hasPermission(2)).executes(ctx -> {
                    int[] counts = PresetStore.reload();
                    ChatService.reloadConfig();
                    com.example.mynpc.platform.encounter.EncounterDirector.reloadLines();
                    ctx.getSource().sendSuccess(() -> Component.literal(
                            "已重新讀取 config：世界觀 " + counts[0] + " 個 " + PresetStore.worldIds()
                                    + "，NPC 模板 " + counts[1] + " 個 " + PresetStore.templateIds()), true);
                    return 1;
                }))
                .then(Commands.literal("rename").requires(src -> src.hasPermission(2))
                        .then(Commands.argument("name", StringArgumentType.string())
                                .then(Commands.argument("newName", StringArgumentType.string())
                                        .executes(ctx -> editNpc(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "name"), npc -> {
                                                    String nn = StringArgumentType.getString(ctx, "newName").strip();
                                                    if (nn.isEmpty() || nn.length() > NpcSpawner.MAX_NAME_LENGTH) {
                                                        throw new IllegalArgumentException("新名稱不可空白且最多 "
                                                                + NpcSpawner.MAX_NAME_LENGTH + " 字");
                                                    }
                                                    npc.setNpcName(nn);
                                                    return "已改名為「" + npc.getNpcName() + "」";
                                                })))))
                .then(Commands.literal("setpersona").requires(src -> src.hasPermission(2))
                        .then(Commands.argument("name", StringArgumentType.string())
                                .then(Commands.argument("persona", StringArgumentType.greedyString())
                                        .executes(ctx -> editNpc(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "name"), npc -> {
                                                    String persona = StringArgumentType.getString(ctx, "persona").strip();
                                                    if (persona.length() > NpcSpawner.MAX_PERSONA_LENGTH) {
                                                        throw new IllegalArgumentException("人設太長（最多 "
                                                                + NpcSpawner.MAX_PERSONA_LENGTH + " 字）");
                                                    }
                                                    npc.setPersona(persona);
                                                    return "已更新「" + npc.getNpcName() + "」的人設（"
                                                            + persona.length() + " 字）";
                                                })))))
                .then(Commands.literal("setskin").requires(src -> src.hasPermission(2))
                        .then(Commands.argument("name", StringArgumentType.string())
                                .then(Commands.argument("skinId", IntegerArgumentType.integer())
                                        .executes(ctx -> editNpc(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "name"), npc -> {
                                                    int id = Math.max(0, Math.min(NpcSpawner.SKIN_COUNT - 1,
                                                            IntegerArgumentType.getInteger(ctx, "skinId")));
                                                    npc.setSkinId(id);
                                                    return "「" + npc.getNpcName() + "」外觀改為 skinId=" + id;
                                                })))))
                .then(Commands.literal("setskinmodel").requires(src -> src.hasPermission(2))
                        .then(Commands.argument("name", StringArgumentType.string())
                                .then(Commands.argument("model", StringArgumentType.word())
                                        .executes(ctx -> editNpc(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "name"), npc -> {
                                                    String m = StringArgumentType.getString(ctx, "model");
                                                    npc.setSkinModel(m);
                                                    return "「" + npc.getNpcName() + "」手臂改為 "
                                                            + npc.getSkinModel() + "（slim=細/classic=粗）";
                                                })))))
                .then(Commands.literal("setprofession").requires(src -> src.hasPermission(2))
                        .then(Commands.argument("name", StringArgumentType.string())
                                .then(Commands.argument("profession", StringArgumentType.string())
                                        .executes(ctx -> editNpc(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "name"), npc -> {
                                                    String profArg = StringArgumentType.getString(ctx, "profession");
                                                    var prof = PresetStore.profession(profArg);
                                                    if (prof != null) {
                                                        npc.setProfession(prof.name());
                                                        npc.setProfessionId(prof.id(), prof.activityRadius());
                                                        try { npc.setBehavior(CustomNpc.Behavior.valueOf(prof.defaultBehavior()), null); }
                                                        catch (IllegalArgumentException ignored) { }
                                                        npc.applyProfessionPackage(prof);
                                                        return "「" + npc.getNpcName() + "」職業改為 " + prof.name()
                                                                + "（套餐已套：交易/任務/僱傭/復活），行為=" + npc.getBehavior();
                                                    }
                                                    npc.setProfession(profArg);
                                                    return "「" + npc.getNpcName() + "」職業改為 "
                                                            + npc.getData().profession + "，行為=" + npc.getBehavior();
                                                })))))
                .then(Commands.literal("export").requires(src -> src.hasPermission(2))
                        .then(Commands.argument("name", StringArgumentType.string())
                                .executes(ctx -> exportNpc(ctx.getSource(),
                                        StringArgumentType.getString(ctx, "name")))))
                .then(Commands.literal("trade")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .executes(ctx -> tradeNpc(ctx.getSource(),
                                        StringArgumentType.getString(ctx, "name")))))
                .then(Commands.literal("quest")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .then(Commands.argument("action", StringArgumentType.word())
                                        .executes(ctx -> questNpc(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "name"),
                                                StringArgumentType.getString(ctx, "action"))))))
                .then(Commands.literal("professions").requires(src -> src.hasPermission(2))
                        .executes(ctx -> {
                            ctx.getSource().sendSuccess(() -> Component.literal(PresetStore.professionsInfo()), false);
                            return 1;
                        }))
                .then(Commands.literal("hire")
                        .then(Commands.literal("info")
                                .then(Commands.argument("name", StringArgumentType.string())
                                        .executes(ctx -> hireNpc(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "name"), "info", 0))))
                        .then(Commands.literal("dismiss")
                                .executes(ctx -> hireNpc(ctx.getSource(), "", "dismiss", 0))
                                .then(Commands.argument("name", StringArgumentType.string())
                                        .executes(ctx -> hireNpc(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "name"), "dismiss", 0))))
                        .then(Commands.literal("grant").requires(src -> src.hasPermission(2))
                                .then(Commands.argument("name", StringArgumentType.string())
                                        .then(Commands.argument("minutes", DoubleArgumentType.doubleArg(0.01, 480))
                                                .executes(ctx -> hireNpc(ctx.getSource(),
                                                        StringArgumentType.getString(ctx, "name"), "grant",
                                                        DoubleArgumentType.getDouble(ctx, "minutes")))))))
                .then(Commands.literal("equip").requires(src -> src.hasPermission(2))
                        .then(Commands.argument("name", StringArgumentType.string())
                                .then(Commands.argument("slot", StringArgumentType.word())
                                        .then(Commands.argument("itemId", StringArgumentType.greedyString())
                                                .executes(ctx -> {
                                                    CustomNpc npc = findNpcExact(ctx.getSource().getLevel(),
                                                            StringArgumentType.getString(ctx, "name"));
                                                    if (npc == null) {
                                                        ctx.getSource().sendFailure(Component.literal("找不到名稱完全相符的 NPC"));
                                                        return 0;
                                                    }
                                                    String slot = StringArgumentType.getString(ctx, "slot");
                                                    String itemId = StringArgumentType.getString(ctx, "itemId");
                                                    String result = npc.equipSlot(slot, itemId);
                                                    if (result.isBlank()) {
                                                        ctx.getSource().sendFailure(Component.literal(
                                                                "欄位或物品不對（欄位 mainhand/offhand/head/chest/legs/feet，物品如 minecraft:iron_sword，none=脫掉）"));
                                                        return 0;
                                                    }
                                                    ctx.getSource().sendSuccess(() -> Component.literal(
                                                            npc.getNpcName() + " " + slot + "=" + result), true);
                                                    return 1;
                                                })))))
                .then(Commands.literal("growth")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .executes(ctx -> {
                                    CustomNpc npc = findNpcExact(ctx.getSource().getLevel(),
                                            StringArgumentType.getString(ctx, "name"));
                                    if (npc == null) {
                                        ctx.getSource().sendFailure(Component.literal("找不到名稱完全相符的 NPC（中文名記得加引號）"));
                                        return 0;
                                    }
                                    ctx.getSource().sendSuccess(() -> Component.literal(npc.growthInfo()), false);
                                    return 1;
                                })
                                .then(Commands.literal("add").requires(src -> src.hasPermission(2))
                                        .then(Commands.argument("xp", IntegerArgumentType.integer(1, 9999))
                                                .executes(ctx -> {
                                                    CustomNpc npc = findNpcExact(ctx.getSource().getLevel(),
                                                            StringArgumentType.getString(ctx, "name"));
                                                    if (npc == null) {
                                                        ctx.getSource().sendFailure(Component.literal("找不到名稱完全相符的 NPC"));
                                                        return 0;
                                                    }
                                                    int xp = IntegerArgumentType.getInteger(ctx, "xp");
                                                    int up = npc.gainGrowthXp(xp, "command");
                                                    ctx.getSource().sendSuccess(() -> Component.literal(
                                                            npc.growthInfo() + (up > 0 ? "（升了 " + up + " 級！）" : "")), true);
                                                    return 1;
                                                })))))
                .then(Commands.literal("equipswap").requires(src -> src.hasPermission(2))
                        .then(Commands.argument("name", StringArgumentType.string())
                                .then(Commands.argument("itemId", StringArgumentType.greedyString())
                                        .executes(ctx -> {
                                            CustomNpc npc = findNpcExact(ctx.getSource().getLevel(),
                                                    StringArgumentType.getString(ctx, "name"));
                                            if (npc == null) {
                                                ctx.getSource().sendFailure(Component.literal("找不到名稱完全相符的 NPC"));
                                                return 0;
                                            }
                                            String itemId = StringArgumentType.getString(ctx, "itemId");
                                            var item = net.minecraft.core.registries.BuiltInRegistries.ITEM
                                                    .getOptional(net.minecraft.resources.ResourceLocation.tryParse(itemId))
                                                    .orElse(null);
                                            if (item == null) {
                                                ctx.getSource().sendFailure(Component.literal("物品不存在：" + itemId));
                                                return 0;
                                            }
                                            var offered = new net.minecraft.world.item.ItemStack(item);
                                            var old = npc.swapEquipment(offered);
                                            if (old == null) {
                                                ctx.getSource().sendFailure(Component.literal(
                                                        "這件不能穿（只收武器/工具/盔甲/盾）：" + itemId));
                                                return 0;
                                            }
                                            String oldId = old.isEmpty() ? "none"
                                                    : net.minecraft.core.registries.BuiltInRegistries.ITEM
                                                            .getKey(old.getItem()).toString();
                                            ctx.getSource().sendSuccess(() -> Component.literal(
                                                    npc.getNpcName() + " 換上 " + itemId + "，舊裝備=" + oldId
                                                            + "，現在裝備=" + npc.equipmentSummary()), true);
                                            return 1;
                                        }))))
                .then(Commands.literal("inspect").requires(src -> src.hasPermission(2))
                        .executes(ctx -> inspectNpcs(ctx.getSource())))
                // 1.5 關係網管理（OP 2）：relation 查看/設定/新增/移除、gossip 事實表、registry 總名冊
                .then(Commands.literal("relation").requires(src -> src.hasPermission(2))
                        .then(Commands.literal("set")
                                .then(Commands.argument("name", StringArgumentType.string())
                                        .then(Commands.argument("target", StringArgumentType.string())
                                                .then(Commands.argument("value", IntegerArgumentType.integer(-100, 100))
                                                        .executes(ctx -> relationSet(ctx.getSource(),
                                                                StringArgumentType.getString(ctx, "name"),
                                                                StringArgumentType.getString(ctx, "target"),
                                                                IntegerArgumentType.getInteger(ctx, "value")))))))
                        .then(Commands.literal("add")
                                .then(Commands.argument("name", StringArgumentType.string())
                                        .then(Commands.argument("target", StringArgumentType.string())
                                                .then(Commands.argument("type", StringArgumentType.string())
                                                        .executes(ctx -> relationAdd(ctx.getSource(),
                                                                StringArgumentType.getString(ctx, "name"),
                                                                StringArgumentType.getString(ctx, "target"),
                                                                StringArgumentType.getString(ctx, "type"), ""))
                                                        .then(Commands.argument("tags", StringArgumentType.greedyString())
                                                                .executes(ctx -> relationAdd(ctx.getSource(),
                                                                        StringArgumentType.getString(ctx, "name"),
                                                                        StringArgumentType.getString(ctx, "target"),
                                                                        StringArgumentType.getString(ctx, "type"),
                                                                        StringArgumentType.getString(ctx, "tags"))))))))
                        .then(Commands.literal("remove")
                                .then(Commands.argument("name", StringArgumentType.string())
                                        .then(Commands.argument("target", StringArgumentType.string())
                                                .executes(ctx -> relationRemove(ctx.getSource(),
                                                        StringArgumentType.getString(ctx, "name"),
                                                        StringArgumentType.getString(ctx, "target"))))))
                        .then(Commands.argument("name", StringArgumentType.string())
                                .executes(ctx -> relationInfo(ctx.getSource(),
                                        StringArgumentType.getString(ctx, "name"), null))
                                .then(Commands.argument("target", StringArgumentType.string())
                                        .executes(ctx -> relationInfo(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "name"),
                                                StringArgumentType.getString(ctx, "target"))))))
                .then(Commands.literal("gossip").requires(src -> src.hasPermission(2))
                        .executes(ctx -> {
                            ctx.getSource().sendSuccess(() -> Component.literal(
                                    com.example.mynpc.platform.relation.RelationService
                                            .gossipInfo(ctx.getSource().getLevel())), false);
                            return 1;
                        })
                        .then(Commands.literal("settle").executes(ctx -> {
                            String msg = com.example.mynpc.platform.relation.RelationService
                                    .settleGossipNow(ctx.getSource().getLevel());
                            ctx.getSource().sendSuccess(() -> Component.literal(msg), true);
                            return 1;
                        }))
                        .then(Commands.literal("clear").executes(ctx -> {
                            com.example.mynpc.platform.relation.NpcRegistryData
                                    .get(ctx.getSource().getLevel()).clearFacts();
                            ctx.getSource().sendSuccess(() -> Component.literal("事實表已清空"), true);
                            return 1;
                        })))
                .then(Commands.literal("history").requires(src -> src.hasPermission(2))
                        .executes(ctx -> {
                            ctx.getSource().sendSuccess(() -> Component.literal(
                                    com.example.mynpc.platform.relation.RelationService
                                            .historyInfo(ctx.getSource().getLevel())), false);
                            return 1;
                        }))
                .then(Commands.literal("registry").requires(src -> src.hasPermission(2))
                        .executes(ctx -> {
                            ctx.getSource().sendSuccess(() -> Component.literal(
                                    com.example.mynpc.platform.relation.RelationService
                                            .registryInfo(ctx.getSource().getLevel())), false);
                            return 1;
                        }))
                // 1.6 上帝視角（OP 2）：玩家開 GUI；主控台印快照摘要驗證
                .then(Commands.literal("god").requires(src -> src.hasPermission(2))
                        .executes(ctx -> {
                            ServerPlayer player = ctx.getSource().getPlayer();
                            if (player != null) {
                                com.example.mynpc.platform.god.GodService.open(player);
                            } else {
                                String json = com.example.mynpc.platform.god.GodService
                                        .buildSnapshot(ctx.getSource().getLevel(), null, 3, 0, "", "", "", 1);
                                ctx.getSource().sendSuccess(() -> Component.literal(
                                        "god snapshot bytes=" + json.length() + " " + json), false);
                            }
                            return 1;
                        }))
                .then(Commands.literal("rules").requires(src -> src.hasPermission(2))
                        .executes(ctx -> {
                            var reg = com.example.mynpc.platform.relation.NpcRegistryData
                                    .get(ctx.getSource().getLevel());
                            StringBuilder sb = new StringBuilder("世界法則：");
                            for (int i = 0; i < com.example.mynpc.platform.god.GodService.RULE_NAMES.length; i++) {
                                sb.append(" ").append(com.example.mynpc.platform.god.GodService.RULE_LABELS[i])
                                  .append("=").append(reg.rule(com.example.mynpc.platform.god.GodService.RULE_NAMES[i]) ? "開" : "關");
                            }
                            ctx.getSource().sendSuccess(() -> Component.literal(sb.toString()), false);
                            return 1;
                        })
                        .then(Commands.argument("name", StringArgumentType.string())
                                .then(Commands.argument("value", StringArgumentType.string())
                                        .executes(ctx -> {
                                            String name = StringArgumentType.getString(ctx, "name");
                                            String value = StringArgumentType.getString(ctx, "value");
                                            boolean on = "on".equalsIgnoreCase(value);
                                            if (!on && !"off".equalsIgnoreCase(value)) {
                                                ctx.getSource().sendFailure(Component.literal("法則只收 on 或 off，沒有改動"));
                                                return 0;
                                            }
                                            var reg = com.example.mynpc.platform.relation.NpcRegistryData
                                                    .get(ctx.getSource().getLevel());
                                            if (!reg.setRule(name, on)) {
                                                ctx.getSource().sendFailure(Component.literal(
                                                        "法則名不對，可用：" + String.join("/", com.example.mynpc.platform.god.GodService.RULE_NAMES)));
                                                return 0;
                                            }
                                            ctx.getSource().sendSuccess(() -> Component.literal(
                                                    "世界法則「" + com.example.mynpc.platform.god.GodService.ruleLabel(name) + "」＝" + (on ? "開" : "關")), true);
                                            return 1;
                                        }))))
                .then(Commands.literal("help").executes(ctx -> {
                    ctx.getSource().sendSuccess(() -> Component.literal(
                            "MyNPC 快速上手：按 N 開選單（創建/上帝視角/復活）。右鍵 NPC 聊天，交易/僱傭/復活在對話畫面按按鈕。Shift+右鍵編輯。中文名指令要加引號，如 /mynpc info \"村民・米米\"；常用指令：/mynpc create 創建、/mynpc summon priest_anser 生成牧師、/mynpc revive 復活選單、/mynpc god 上帝視角、/mynpc book <NPC名> 把他的記憶寫成書（手持成書右鍵另一隻 NPC 可讀給他聽）。"), false);
                    return 1;
                }))
                .then(Commands.literal("revive")
                        .executes(ctx -> {
                            ServerPlayer player = ctx.getSource().getPlayer();
                            if (player == null) {
                                ctx.getSource().sendFailure(Component.literal("復活選單要在遊戲裡開"));
                                return 0;
                            }
                            com.example.mynpc.platform.network.ModNetworking.sendReviveList(player);
                            return 1;
                        })
                        .then(Commands.literal("list").executes(ctx -> {
                            ServerPlayer player = ctx.getSource().getPlayer();
                            var priest = player == null ? null
                                    : com.example.mynpc.platform.revive.ReviveService.nearbyPriest(player);
                            ctx.getSource().sendSuccess(() -> Component.literal(
                                    com.example.mynpc.platform.revive.ReviveService.listText(
                                            ctx.getSource().getLevel(), priest,
                                            player == null ? null : player.getUUID())), false);
                            return 1;
                        }))
                        .then(Commands.literal("force").requires(src -> src.hasPermission(2))
                                .then(Commands.argument("name", StringArgumentType.greedyString())
                                        .executes(ctx -> {
                                            ServerPlayer player = ctx.getSource().getPlayer();
                                            String name = StringArgumentType.getString(ctx, "name");
                                            var registry = com.example.mynpc.platform.relation.NpcRegistryData
                                                    .get(ctx.getSource().getLevel());
                                            String uuid = null;
                                            for (var e : registry.entries().values()) {
                                                if (e.gone && e.name.equals(name)) uuid = e.uuid;
                                            }
                                            if (uuid == null) {
                                                ctx.getSource().sendFailure(Component.literal(
                                                        "死亡名單裡沒有「" + name + "」，打 /mynpc revive list 看"));
                                                return 0;
                                            }
                                            String msg = player == null
                                                    ? com.example.mynpc.platform.revive.ReviveService
                                                            .reviveForceAt(ctx.getSource().getLevel(), uuid)
                                                    : com.example.mynpc.platform.revive.ReviveService
                                                            .reviveForce(player, uuid);
                                            ctx.getSource().sendSuccess(() -> Component.literal(msg), true);
                                            return 1;
                                        }))))
                .then(Commands.literal("faction").requires(src -> src.hasPermission(2))
                        .then(Commands.argument("name", StringArgumentType.string())
                                .then(Commands.argument("factionId", StringArgumentType.greedyString())
                                        .executes(ctx -> {
                                            CustomNpc npc = findNpcByName(ctx.getSource().getLevel(),
                                                    StringArgumentType.getString(ctx, "name"));
                                            if (npc == null) {
                                                ctx.getSource().sendFailure(Component.literal("找不到這隻 NPC"));
                                                return 0;
                                            }
                                            npc.setFactionId(StringArgumentType.getString(ctx, "factionId"));
                                            com.example.mynpc.platform.relation.RelationService
                                                    .syncRegistry(ctx.getSource().getLevel(), npc);
                                            ctx.getSource().sendSuccess(() -> Component.literal(
                                                    npc.getNpcName() + " 勢力=" + com.example.mynpc.core.Factions
                                                            .name(npc.getFactionId())), true);
                                            return 1;
                                        }))))
                // 1.8.1 成書傳記憶：book <名或id> 產書（OP 2 或 8 格內）；
                // book read <名或id> 把手上成書讀給他聽；book read <目標> from <來源> OP 代讀。
                // 中文名含「・」不能用 string()（Brigadier 未引號字串不收），用 greedyString 整段收；
                // 代讀格式：book read <目標> from <來源>，在 bookRead 裡拆。
                .then(Commands.literal("book")
                        .then(Commands.literal("read")
                                .then(Commands.argument("rest", StringArgumentType.greedyString())
                                        .executes(ctx -> {
                                            String rest = StringArgumentType.getString(ctx, "rest").strip();
                                            String[] parts = rest.split("\\s+from\\s+", 2);
                                            return bookRead(ctx.getSource(), parts[0].strip().replaceAll("^\"|\"$", ""),
                                                    parts.length > 1 ? parts[1].strip() : null);
                                        })))
                        .then(Commands.argument("target", StringArgumentType.greedyString())
                                .executes(ctx -> bookCreate(ctx.getSource(),
                                        StringArgumentType.getString(ctx, "target").strip().replaceAll("^\"|\"$", "")))))
                .then(Commands.literal("stop").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayer();
                    if (player != null) {
                        ChatService.stopConversation(player);
                        player.sendSystemMessage(Component.literal("（對話結束）"));
                    }
                    return 1;
                })));
    }

    /**
     * 1.1 角色匯出：活體 NPC → 全域角色庫模板（config/mynpc/npcs/<id>.json）。
     * 角色資料全域、實例在世界：匯出後任何世界都能 /mynpc summon <id> 生成新實例，
     * 記憶與座標不跟著走（那是原實例的）。
     */
    private static int exportNpc(net.minecraft.commands.CommandSourceStack source, String name) {
        CustomNpc npc = findNpcByName(source.getLevel(), name);
        if (npc == null) {
            source.sendFailure(Component.literal("找不到名稱「" + name + "」的 NPC，先打 /mynpc list 看"));
            return 0;
        }
        try {
            String id = PresetStore.exportTemplate(npc.getData(), npc.getUUID().toString());
            PresetStore.reload();
            source.sendSuccess(() -> Component.literal(
                    "已匯出「" + npc.getNpcName() + "」到全域角色庫，模板 id=" + id
                            + "（config/mynpc/npcs/" + id + ".json，不含記憶與座標）"
                            + "；之後用 /mynpc summon " + id + " 生成新實例"), true);
            return 1;
        } catch (java.io.IOException e) {
            source.sendFailure(Component.literal("匯出失敗：" + e.getMessage()));
            return 0;
        }
    }

    private interface NpcEdit {
        String apply(CustomNpc npc);
    }

    private static int editNpc(net.minecraft.commands.CommandSourceStack source, String name, NpcEdit edit) {
        CustomNpc npc = findNpcByName(source.getLevel(), name);
        if (npc == null) {
            source.sendFailure(Component.literal("找不到名稱「" + name + "」的 NPC，先打 /mynpc list 看"));
            return 0;
        }
        try {
            String msg = edit.apply(npc);
            source.sendSuccess(() -> Component.literal(msg), true);
            return 1;
        } catch (IllegalArgumentException e) {
            source.sendFailure(Component.literal("編輯失敗：" + e.getMessage()));
            return 0;
        }
    }

    private static int spawnFromCommand(net.minecraft.commands.CommandSourceStack source,
                                        String name, int skinId, String persona) {
        try {
            CustomNpc npc = NpcSpawner.spawn(source.getLevel(), source.getPosition(),
                    source.getRotation().y, name, persona, skinId);
            source.sendSuccess(() -> Component.literal(
                    "已生成 NPC「" + npc.getNpcName() + "」skinId=" + npc.getSkinId()
                            + "，右鍵他開始對話"), true);
            return 1;
        } catch (IllegalArgumentException e) {
            source.sendFailure(Component.literal("生成失敗：" + e.getMessage()));
            return 0;
        }
    }

    private static int summonTemplate(net.minecraft.commands.CommandSourceStack source, String templateId) {
        NpcData template = PresetStore.template(templateId);
        if (template == null) {
            source.sendFailure(Component.literal(
                    "找不到模板「" + templateId + "」，現有模板：" + PresetStore.templateIds()
                            + "（檔案放 config/mynpc/npcs/，改完打 /mynpc reload）"));
            return 0;
        }
        try {
            CustomNpc npc = NpcSpawner.spawnTemplate(source.getLevel(), source.getPosition(),
                    source.getRotation().y, template);
            source.sendSuccess(() -> Component.literal(
                    "已用模板 " + templateId + " 生成「" + npc.getNpcName() + "」（" + template.profession
                            + "，世界觀=" + (template.worldId.isBlank() ? "無" : template.worldId) + "）"), true);
            return 1;
        } catch (IllegalArgumentException e) {
            source.sendFailure(Component.literal("生成失敗：" + e.getMessage()));
            return 0;
        }
    }

    private static int listNpcs(net.minecraft.commands.CommandSourceStack source) {
        int count = 0;
        StringBuilder sb = new StringBuilder();
        for (var entity : source.getLevel().getAllEntities()) {
            if (entity instanceof CustomNpc npc) {
                count++;
                WorldData w = PresetStore.world(npc.getData().worldId);
                sb.append("\n- ").append(npc.getNpcName())
                        .append("（").append(npc.getData().profession).append("）")
                        .append(" 世界觀=").append(npc.getData().worldId.isBlank() ? "無" : npc.getData().worldId)
                        .append(w == null ? "" : "「" + w.name + "」")
                        .append(" 行為=").append(npc.getBehavior())
                        .append(" 座標=").append((int) npc.getX()).append(",")
                        .append((int) npc.getY()).append(",").append((int) npc.getZ());
            }
        }
        String text = count == 0 ? "這個世界裡沒有 NPC" : "NPC 共 " + count + " 隻：" + sb;
        source.sendSuccess(() -> Component.literal(text), false);
        return count;
    }

    /** alpha1.12：/mynpc tp "<名字>" [x y z]，沒座標傳到下指令的人身邊。 */
    /** 騎馬 spike：ride 上馬跟隨下令玩家（僱傭中跟僱主）、unride 下馬馬消失。 */
    private static int rideNpc(net.minecraft.commands.CommandSourceStack source, String name,
            boolean ride) {
        CustomNpc npc = findNpcByName(source.getLevel(), name);
        if (npc == null) {
            source.sendFailure(Component.literal("找不到名稱「" + name + "」的 NPC，先打 /mynpc list 看（要在同一個維度）"));
            return 0;
        }
        var player = source.getPlayer();
        var result = ride
                ? com.example.mynpc.platform.mount.MountService.ride(
                        source.getLevel(), npc, player == null ? null : player.getUUID())
                : com.example.mynpc.platform.mount.MountService.unride(source.getLevel(), npc);
        if (!result.ok()) {
            source.sendFailure(Component.literal(result.msg()));
            return 0;
        }
        source.sendSuccess(() -> Component.literal(result.msg()), true);
        return 1;
    }

    private static int tpNpc(net.minecraft.commands.CommandSourceStack source, String name,
            net.minecraft.world.phys.Vec3 dest) {
        CustomNpc npc = findNpcByName(source.getLevel(), name);
        if (npc == null) {
            source.sendFailure(Component.literal("找不到名稱「" + name + "」的 NPC，先打 /mynpc list 看（要在同一個維度）"));
            return 0;
        }
        net.minecraft.world.phys.Vec3 to = dest == null ? source.getPosition() : dest;
        // 騎乘中先下馬（馬消失）再傳，不把人從馬上單獨傳走
        if (npc.isPassenger()) {
            com.example.mynpc.platform.mount.MountService.unride(source.getLevel(), npc);
        }
        npc.getNavigation().stop();
        npc.setTarget(null);
        npc.teleportTo(to.x, to.y, to.z);
        npc.fallDistance = 0;
        source.sendSuccess(() -> Component.literal("已把「" + npc.getNpcName() + "」傳送到 "
                + (int) to.x + ", " + (int) to.y + ", " + (int) to.z), true);
        return 1;
    }

    private static int removeNpc(net.minecraft.commands.CommandSourceStack source, String name) {
        CustomNpc npc = findNpcByName(source.getLevel(), name);
        if (npc == null) {
            source.sendFailure(Component.literal("找不到名稱「" + name + "」的 NPC，先打 /mynpc list 看"));
            return 0;
        }
        String npcName = npc.getNpcName();
        ChatService.onNpcRemoved(npc);
        com.example.mynpc.platform.relation.RelationService.onNpcGone(source.getLevel(), npc);
        npc.discard();
        source.sendSuccess(() -> Component.literal("已移除「" + npcName + "」"), true);
        return 1;
    }

    private static int setWorld(net.minecraft.commands.CommandSourceStack source, String name, String worldId) {
        CustomNpc npc = findNpcByName(source.getLevel(), name);
        if (npc == null) {
            source.sendFailure(Component.literal("找不到名稱「" + name + "」的 NPC，先打 /mynpc list 看"));
            return 0;
        }
        if (worldId.equals("none")) {
            npc.setWorldId("");
            source.sendSuccess(() -> Component.literal(
                    "「" + npc.getNpcName() + "」的世界觀已清除"), true);
            return 1;
        }
        WorldData w = PresetStore.world(worldId);
        if (w == null) {
            source.sendFailure(Component.literal(
                    "找不到世界觀「" + worldId + "」，現有：" + PresetStore.worldIds()
                            + "（檔案放 config/mynpc/worlds/，改完打 /mynpc reload）"));
            return 0;
        }
        npc.setWorldId(worldId);
        source.sendSuccess(() -> Component.literal(
                "「" + npc.getNpcName() + "」的世界觀改成 " + worldId + "「" + w.name + "」"), true);
        return 1;
    }

    /** 第六步：切換行為。動作白名單驗證，未知動作擋下不執行。 */
    private static int setBehavior(net.minecraft.commands.CommandSourceStack source,
                                   String name, String action, String targetName) {
        CustomNpc npc = findNpcByName(source.getLevel(), name);
        if (npc == null) {
            source.sendFailure(Component.literal("找不到名稱「" + name + "」的 NPC，先打 /mynpc list 看"));
            return 0;
        }
        CustomNpc.Behavior behavior = switch (action.toUpperCase()) {
            case "FOLLOW" -> CustomNpc.Behavior.FOLLOW;
            case "STOP", "STAY" -> CustomNpc.Behavior.STAY;
            case "PATROL" -> CustomNpc.Behavior.PATROL;
            case "WANDER" -> CustomNpc.Behavior.WANDER;
            case "HOME" -> CustomNpc.Behavior.HOME;
            case "SCHEDULE" -> CustomNpc.Behavior.SCHEDULE;
            default -> null;
        };
        if (behavior == null) {
            source.sendFailure(Component.literal(
                    "動作「" + action + "」不在白名單（FOLLOW/STAY/PATROL/WANDER/HOME/STOP），不執行"));
            return 0;
        }
        java.util.UUID targetId = null;
        if (behavior == CustomNpc.Behavior.FOLLOW) {
            if (targetName != null) {
                for (var entity : source.getLevel().getAllEntities()) {
                    if (entity != npc && entity.getName().getString().contains(targetName)) {
                        targetId = entity.getUUID();
                        break;
                    }
                }
                if (targetId == null) {
                    source.sendFailure(Component.literal("找不到跟隨目標「" + targetName + "」"));
                    return 0;
                }
            } else if (source.getPlayer() != null) {
                targetId = source.getPlayer().getUUID();
            }
        }
        npc.setBehavior(behavior, targetId);
        source.sendSuccess(() -> Component.literal(
                "「" + npc.getNpcName() + "」行為切換為 " + behavior
                        + "，家點=" + (npc.getHomePos() == null ? "無" : npc.getHomePos().toShortString())
                        + "，跟隨目標=" + npc.getFollowTarget()), true);
        return 1;
    }

    /** 1.11 行為模塊：/mynpc modules "<名>" [retaliate,flee,...|auto|none]，不給 csv 只查詢。 */
    private static int modulesNpc(net.minecraft.commands.CommandSourceStack source, String name, String csv) {
        CustomNpc npc = findNpcByName(source.getLevel(), name);
        if (npc == null) {
            source.sendFailure(Component.literal("找不到名稱「" + name + "」的 NPC"));
            return 0;
        }
        if (csv != null) {
            if (csv.strip().equalsIgnoreCase("auto")) npc.setBehaviorModules(null);
            else if (csv.strip().equalsIgnoreCase("none")) npc.setBehaviorModules(java.util.Set.of());
            else npc.setBehaviorModules(com.example.mynpc.core.BehaviorModules.parseCsv(csv));
        }
        source.sendSuccess(() -> Component.literal(
                npc.getNpcName() + " 行為模塊=" + com.example.mynpc.core.BehaviorModules.names(npc.getBehaviorModules())
                        + "（" + npc.behaviorModulesCsv() + "）壞脾氣=" + npc.isBadTemper()
                        + " 預設行為=" + npc.getBehavior()), false);
        return 1;
    }

    /** 1.12 作息自訂：/mynpc schedule "<名>" [early|nightowl|guard|default|工作開始 工作結束 睡覺開始(小時)] */
    private static int scheduleNpc(net.minecraft.commands.CommandSourceStack source, String name, String spec) {
        CustomNpc npc = findNpcByName(source.getLevel(), name);
        if (npc == null) { source.sendFailure(Component.literal("找不到名稱「" + name + "」的 NPC")); return 0; }
        if (spec != null && !spec.isBlank()) {
            String[] f = spec.strip().split("\\s+");
            Depth.Schedule s = com.example.mynpc.platform.spawn.AdvancedOptions.schedulePreset(f[0]);
            if (s == null && f.length >= 3) {
                try {
                    s = com.example.mynpc.platform.spawn.AdvancedOptions.scheduleFromHoursValid(
                            Integer.parseInt(f[0]), Integer.parseInt(f[1]), Integer.parseInt(f[2]));
                } catch (NumberFormatException ignored) { }
            }
            if (s == null) {
                source.sendFailure(Component.literal("作息不合法：工作/休息/睡覺每段至少 1 小時，如 6 18 22；或用 early/nightowl/guard/default"));
                return 0;
            }
            npc.setSchedule(s);
        }
        Depth.Schedule sc = npc.getSchedule();
        source.sendSuccess(() -> Component.literal(npc.getNpcName()
                + " 作息 工作" + com.example.mynpc.platform.spawn.AdvancedOptions.tickToHour(sc.workStart())
                + "-" + com.example.mynpc.platform.spawn.AdvancedOptions.tickToHour(sc.workEnd())
                + " 睡覺" + com.example.mynpc.platform.spawn.AdvancedOptions.tickToHour(sc.sleepStart())
                + " 現在=" + Depth.phaseName(npc.currentPhase())
                + " 打烊原因=" + (npc.tradeClosedReason().isBlank() ? "（可交易）" : npc.tradeClosedReason())), false);
        return 1;
    }

    /** 1.12 交易自訂：/mynpc tradeset "<名>" [none|food|grocery|smith|item:價格:數量,...]
     *  1.16.1：白名單外物品明確回報被拒哪幾筆，不靜默丟棄；全部被拒時保留原交易表。 */
    private static int tradesetNpc(net.minecraft.commands.CommandSourceStack source, String name, String spec) {
        CustomNpc npc = findNpcByName(source.getLevel(), name);
        if (npc == null) { source.sendFailure(Component.literal("找不到名稱「" + name + "」的 NPC")); return 0; }
        if (spec != null && !spec.isBlank()) {
            var preset = com.example.mynpc.platform.spawn.AdvancedOptions.tradePreset(spec.strip());
            if (preset != null) {
                npc.setCustomTrades(preset);
            } else {
                var parsed = com.example.mynpc.platform.spawn.AdvancedOptions
                        .parseCustomTradesCsvDetailed(spec.strip());
                if (parsed.trades().isEmpty() && !parsed.rejected().isEmpty()) {
                    source.sendFailure(Component.literal("交易表沒有改（原表保留）。以下被拒："
                            + String.join("、", parsed.rejected())
                            + "。格式 item:價格:數量，他牌模組用 namespace:item:價格:數量"));
                    return 0;
                }
                npc.setCustomTrades(parsed.trades());
                if (!parsed.rejected().isEmpty()) {
                    source.sendSuccess(() -> Component.literal("⚠ 以下 " + parsed.rejected().size()
                            + " 筆被拒、沒有進交易表：" + String.join("、", parsed.rejected())
                            + "。格式 item:價格:數量，他牌模組用 namespace:item:價格:數量"), false);
                }
            }
        }
        source.sendSuccess(() -> Component.literal(npc.tradeInfo()), false);
        return 1;
    }

    /** 1.15 互動多選：/mynpc interactions "<名>" [trade,hire,quest,revive|none]，不給只查詢。 */
    private static int interactionsNpc(net.minecraft.commands.CommandSourceStack source, String name, String csv) {
        CustomNpc npc = findNpcByName(source.getLevel(), name);
        if (npc == null) { source.sendFailure(Component.literal("找不到名稱「" + name + "」的 NPC")); return 0; }
        if (csv != null && !csv.isBlank()) {
            java.util.Set<String> sel = new java.util.HashSet<>();
            for (String tok : csv.toLowerCase().split("[,，、\\s]+")) {
                switch (tok.strip()) {
                    case "trade", "交易" -> sel.add("trade");
                    case "hire", "僱傭", "雇傭" -> sel.add("hire");
                    case "quest", "任務" -> sel.add("quest");
                    case "revive", "復活" -> sel.add("revive");
                    case "none", "無" -> { }
                    default -> {
                        source.sendFailure(Component.literal("互動名不對：" + tok + "（可用 trade,hire,quest,revive 或 none）"));
                        return 0;
                    }
                }
            }
            npc.applyInteractions(sel.contains("trade"), sel.contains("hire"),
                    sel.contains("quest"), sel.contains("revive"));
        }
        source.sendSuccess(() -> Component.literal(npc.getNpcName()
                + " 互動 交易=" + npc.canTrade() + "（表" + npc.tradeCount() + "筆）"
                + " 僱傭=" + npc.canHire() + " 任務=" + npc.hasQuests()
                + " 復活=" + npc.canRevive()
                + " 血量=" + npc.getHealth() + "/" + npc.getMaxHealth()
                + "（基礎上限" + npc.getBaseMaxHealth() + "）"), false);
        return 1;
    }

    /** 1.15 血量上限：/mynpc setmaxhealth "<名>" <1~200>（Server 夾限，改上限不回滿）。 */
    private static int setMaxHealthNpc(net.minecraft.commands.CommandSourceStack source, String name, int value) {
        CustomNpc npc = findNpcByName(source.getLevel(), name);
        if (npc == null) { source.sendFailure(Component.literal("找不到名稱「" + name + "」的 NPC")); return 0; }
        npc.setBaseMaxHealth(value);
        source.sendSuccess(() -> Component.literal(npc.getNpcName()
                + " 血量=" + npc.getHealth() + "/" + npc.getMaxHealth()
                + "（基礎上限" + npc.getBaseMaxHealth() + "，成長加成另外疊）"), false);
        return 1;
    }

    private static int infoNpc(net.minecraft.commands.CommandSourceStack source, String name) {
        CustomNpc npc = findNpcByName(source.getLevel(), name);
        if (npc == null) {
            source.sendFailure(Component.literal("找不到名稱「" + name + "」的 NPC"));
            return 0;
        }
        source.sendSuccess(() -> Component.literal(
                npc.getNpcName() + "（" + npc.getData().profession + "）行為=" + npc.getBehavior()
                        + " 家點=" + (npc.getHomePos() == null ? "無" : npc.getHomePos().toShortString())
                        + " 座標=" + (int) npc.getX() + "," + (int) npc.getY() + "," + (int) npc.getZ()
                        + " 跟隨目標=" + npc.getFollowTarget()
                        + " 水域尋路成本=" + npc.getWaterMalus()
                        + " 閒置台詞=" + npc.getData().idleLines.size() + " 句"
                        + " 外觀=skin" + npc.getSkinId() + "/" + npc.getSkinModel()
                        + " 行為模塊=" + npc.behaviorModulesCsv()
                        + " 成長等級=" + npc.getGrowthLevel() + " 經驗=" + npc.getGrowthXp()
                        + " 裝備=" + npc.equipmentSummary()
                        + " 粒子技能=" + npc.getParticleSkills().size() + " 條"
                        + " 互動[交易=" + npc.canTrade() + " 僱傭=" + npc.canHire()
                        + " 任務=" + npc.hasQuests() + " 復活=" + npc.canRevive() + "]"
                        + " 血量=" + npc.getHealth() + "/" + npc.getMaxHealth()
                        + " " + npc.routeInfo() + " " + npc.stallInfo()), false);
        return 1;
    }

    /**
     * 1.16 路線指定（OP 2）：站在定點打 add 就加一個巡邏點。
     * /mynpc route "<名>" [list|add|add x y z|remove|clear|mode loop|mode pingpong]
     * 有路線（>=2 點）＋巡邏行為/巡邏模塊＋工作時間就照路線走，到點停 4 秒。
     */
    private static int routeNpc(net.minecraft.commands.CommandSourceStack source, String name, String spec) {
        CustomNpc npc = findNpcByName(source.getLevel(), name);
        if (npc == null) { source.sendFailure(Component.literal("找不到名稱「" + name + "」的 NPC")); return 0; }
        String sp = spec == null ? "list" : spec.strip();
        String[] tok = sp.split("\\s+");
        switch (tok[0].toLowerCase()) {
            case "list", "info", "" -> { }
            case "add" -> {
                net.minecraft.core.BlockPos pos;
                if (tok.length >= 4) {
                    try {
                        pos = new net.minecraft.core.BlockPos(Integer.parseInt(tok[1]),
                                Integer.parseInt(tok[2]), Integer.parseInt(tok[3]));
                    } catch (NumberFormatException e) {
                        source.sendFailure(Component.literal("座標要整數：add x y z"));
                        return 0;
                    }
                } else {
                    pos = net.minecraft.core.BlockPos.containing(source.getPosition());
                }
                String err = npc.addRoutePoint(pos);
                if (!err.isBlank()) { source.sendFailure(Component.literal(err)); return 0; }
            }
            case "remove" -> {
                String err = npc.removeLastRoutePoint();
                if (!err.isBlank()) { source.sendFailure(Component.literal(err)); return 0; }
            }
            case "clear" -> npc.clearRoute();
            case "mode" -> {
                if (tok.length < 2 || !(tok[1].equalsIgnoreCase("loop") || tok[1].equalsIgnoreCase("pingpong"))) {
                    source.sendFailure(Component.literal("mode 只能 loop（循環）或 pingpong（折返）"));
                    return 0;
                }
                npc.setRoutePingPong(tok[1].equalsIgnoreCase("pingpong"));
            }
            default -> {
                source.sendFailure(Component.literal("用法：route \"<名>\" list|add|add x y z|remove|clear|mode loop|mode pingpong"));
                return 0;
            }
        }
        source.sendSuccess(() -> Component.literal(npc.getNpcName() + " " + npc.routeInfo()), false);
        return 1;
    }

    /**
     * 1.16 商店/攤位指定（OP 2）：站在攤位裡打 set，工作時間 NPC 回來站好。
     * /mynpc stall "<名>" [info|set [攤名]|setat x y z [攤名]|clear]
     */
    private static int stallNpc(net.minecraft.commands.CommandSourceStack source, String name, String spec) {
        CustomNpc npc = findNpcByName(source.getLevel(), name);
        if (npc == null) { source.sendFailure(Component.literal("找不到名稱「" + name + "」的 NPC")); return 0; }
        String sp = spec == null ? "info" : spec.strip();
        String[] tok = sp.split("\\s+", 5);
        switch (tok[0].toLowerCase()) {
            case "info", "list", "" -> { }
            case "set" -> {
                String stallName = sp.length() > 3 ? sp.substring(3).strip() : "";
                float yaw = source.getPlayer() != null ? source.getPlayer().getYRot() : Float.NaN;
                npc.setStall(net.minecraft.core.BlockPos.containing(source.getPosition()), stallName, yaw);
            }
            case "setat" -> {
                if (tok.length < 4) {
                    source.sendFailure(Component.literal("用法：stall \"<名>\" setat x y z [攤名]"));
                    return 0;
                }
                try {
                    net.minecraft.core.BlockPos pos = new net.minecraft.core.BlockPos(
                            Integer.parseInt(tok[1]), Integer.parseInt(tok[2]), Integer.parseInt(tok[3]));
                    npc.setStall(pos, tok.length >= 5 ? tok[4] : "", Float.NaN);
                } catch (NumberFormatException e) {
                    source.sendFailure(Component.literal("座標要整數：setat x y z"));
                    return 0;
                }
            }
            case "clear" -> npc.clearStall();
            default -> {
                source.sendFailure(Component.literal("用法：stall \"<名>\" info|set [攤名]|setat x y z [攤名]|clear"));
                return 0;
            }
        }
        source.sendSuccess(() -> Component.literal(npc.getNpcName() + " " + npc.stallInfo()), false);
        return 1;
    }

    /** D1：看耐心/情緒/作息狀態。OP 2，或看自己正在對話的那隻（比照 memory）。 */
    private static int moodNpc(net.minecraft.commands.CommandSourceStack source, String name) {
        CustomNpc npc = findNpcByName(source.getLevel(), name);
        if (npc == null) {
            source.sendFailure(Component.literal("找不到名稱「" + name + "」的 NPC"));
            return 0;
        }
        ServerPlayer player = source.getPlayer();
        boolean own = player != null && npc.getUUID().equals(ChatService.pendingNpc(player));
        if (!source.hasPermission(2) && !own) {
            source.sendFailure(Component.literal("看 NPC 狀態需要 OP 權限，或先右鍵跟他對話"));
            return 0;
        }
        Depth.Schedule sc = npc.getSchedule();
        source.sendSuccess(() -> Component.literal(
                npc.getNpcName() + " 耐心=" + (player == null ? npc.getPatience() : npc.getPatience(player.getUUID())) + "/" + npc.getPatienceMax()
                        + " 情緒=" + Depth.emotionName(npc.getEmotion())
                        + "（強度" + npc.getEmotionIntensity() + "）"
                        + " 作息=" + Depth.phaseName(npc.currentPhase())
                        + " 好感=" + (player == null ? "（主控台無）"
                                : String.valueOf(npc.getAffinity(player.getUUID())))
                        + " 釘選記憶=" + npc.getPinnedMemories().size() + "條"
                        + " 成長=" + npc.getGrowthLevel() + "級(經驗" + npc.getGrowthXp() + ")"
                        + " 弱點雷/黑/水=" + npc.getWeaknessThunder() + "/" + npc.getWeaknessDark()
                        + "/" + npc.getWeaknessWater()
                        + "（工作" + sc.workStart() + "-" + sc.workEnd()
                        + " 休息" + sc.restStart() + "-" + sc.restEnd()
                        + " 睡覺" + sc.sleepStart() + "-" + sc.sleepEnd() + "）"), false);
        return 1;
    }

    /** D1 好感加減（OP 2，測試/管理用；正常由程式事件觸發）。 */
    private static int affinityNpc(net.minecraft.commands.CommandSourceStack source,
                                   String name, int delta) {
        CustomNpc npc = findNpcByName(source.getLevel(), name);
        if (npc == null) {
            source.sendFailure(Component.literal("找不到名稱「" + name + "」的 NPC"));
            return 0;
        }
        ServerPlayer player = source.getPlayer();
        java.util.UUID key = player != null ? player.getUUID() : new java.util.UUID(0, 0);
        int after = npc.addAffinity(key, delta, "command");
        source.sendSuccess(() -> Component.literal(
                npc.getNpcName() + " 好感 " + (delta >= 0 ? "+" : "") + delta + "，現在=" + after), true);
        return 1;
    }

    private static int idleNpc(net.minecraft.commands.CommandSourceStack source, String name) {
        CustomNpc npc = findNpcByName(source.getLevel(), name);
        if (npc == null) {
            source.sendFailure(Component.literal("找不到名稱「" + name + "」的 NPC"));
            return 0;
        }
        String line = npc.sayIdleLine(source.getLevel());
        if (line.isEmpty()) {
            source.sendFailure(Component.literal("「" + npc.getNpcName() + "」沒有閒置台詞（模板 idleLines 是空的）"));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("已觸發閒置台詞：" + line), true);
        return 1;
    }

    /** 第七步交易：玩家開原生交易畫面；主控台印交易表（含三種好感價格）驗證。 */
    private static int tradeNpc(net.minecraft.commands.CommandSourceStack source, String name) {
        CustomNpc npc = findNpcExact(source.getLevel(), name);
        if (npc == null) {
            source.sendFailure(Component.literal("找不到名稱「" + name + "」的 NPC"));
            return 0;
        }
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendSuccess(() -> Component.literal(npc.tradeInfo()), false);
            return 1;
        }
        if (npc.distanceToSqr(player) > 64.0D) {
            source.sendFailure(Component.literal("離太遠，走近一點再交易"));
            return 0;
        }
        String refuse = npc.openTrade(player);
        if (refuse != null) {
            player.sendSystemMessage(Component.literal(
                    "<" + npc.getNpcName() + "> " + refuse));
        }
        return 1;
    }

    /**
     * 第七步交付任務：/mynpc quest <名稱> accept|turnin|cancel|status。
     * 真玩家 turnin 驗背包扣發；主控台 turnin 走模擬狀態機（無背包，測管線）。
     */
    private static int questNpc(net.minecraft.commands.CommandSourceStack source,
                                String name, String action) {
        CustomNpc npc = findNpcExact(source.getLevel(), name);
        if (npc == null) {
            source.sendFailure(Component.literal("找不到名稱「" + name + "」的 NPC"));
            return 0;
        }
        ServerPlayer player = source.getPlayer();
        java.util.UUID key = player != null ? player.getUUID() : new java.util.UUID(0, 0);
        String distRefusal = "status".equalsIgnoreCase(action) ? null : npc.questDistanceRefusal(player);
        String msg = distRefusal != null ? distRefusal : switch (action.toLowerCase()) {
            case "accept" -> npc.acceptQuest(key);
            case "cancel" -> npc.cancelQuest(key);
            case "status" -> npc.questStatus(key);
            case "turnin" -> player != null ? npc.turnInQuest(player)
                    : npc.turnInQuestSimulated(key);
            default -> "用法：/mynpc quest <名稱> accept|turnin|cancel|status";
        };
        source.sendSuccess(() -> Component.literal(msg), false);
        return 1;
    }

    /**
     * 極簡上帝清單（組長第四次審查：關係網除錯前先有）：文字列表全部 NPC
     * 耐心/情緒/作息/好感/行為/canTrade/canHire。OP 2，只列已載入實體
     * （總名冊 SavedData 之後再做，區塊卸載的 NPC 這裡看不到）。
     */
    private static int inspectNpcs(net.minecraft.commands.CommandSourceStack source) {
        ServerPlayer viewer = source.getPlayer();
        java.util.UUID key = viewer != null ? viewer.getUUID() : new java.util.UUID(0, 0);
        StringBuilder sb = new StringBuilder();
        int count = 0;
        for (var entity : source.getLevel().getAllEntities()) {
            if (entity instanceof CustomNpc npc) {
                count++;
                sb.append("\n- ").append(npc.getNpcName())
                        .append("（").append(npc.getData().profession).append("）")
                        .append(" 耐心=").append(npc.getPatience(key)).append("/").append(npc.getPatienceMax())
                        .append(" 情緒=").append(Depth.emotionName(npc.getEmotion()))
                        .append(npc.getEmotionIntensity())
                        .append(" 作息=").append(Depth.phaseName(npc.currentPhase()))
                        .append(" 好感=").append(npc.getAffinity(key))
                        .append(" 行為=").append(npc.getBehavior())
                        .append(" canTrade=").append(npc.canTrade())
                        .append(" canHire=").append(npc.canHire())
                        .append(npc.isHired() ? " 合約中" : "")
                        .append(" 座標=").append((int) npc.getX()).append(",")
                        .append((int) npc.getY()).append(",").append((int) npc.getZ());
            }
        }
        String text = count == 0 ? "這個世界裡沒有已載入的 NPC"
                : "上帝清單（已載入 " + count + " 隻，好感以你為準）：" + sb;
        source.sendSuccess(() -> Component.literal(text), false);
        return count;
    }

    /** 7d 僱傭指令：info 看合約、dismiss 解僱自己合約（OP 可指定）、grant OP 免費發合約測試。 */
    private static int hireNpc(net.minecraft.commands.CommandSourceStack source,
                               String name, String action, double minutes) {
        ServerPlayer player = source.getPlayer();
        if ("dismiss".equals(action) && name.isBlank()) {
            if (player == null) { source.sendFailure(Component.literal("主控台請指定名稱")); return 0; }
            for (var entity : source.getLevel().getAllEntities()) {
                if (entity instanceof CustomNpc npc && npc.isHired()
                        && player.getUUID().equals(npc.getEmployerUuid())) {
                    String msg = npc.endContract("dismiss");
                    source.sendSuccess(() -> Component.literal(msg), false);
                    return 1;
                }
            }
            source.sendFailure(Component.literal("你沒有進行中的合約"));
            return 0;
        }
        CustomNpc npc = findNpcExact(source.getLevel(), name);
        if (npc == null) {
            source.sendFailure(Component.literal("找不到名稱完全相符的 NPC「" + name + "」，先打 /mynpc list 看全名"));
            return 0;
        }
        String msg = switch (action) {
            case "info" -> npc.hireInfo();
            case "dismiss" -> {
                if (!npc.isHired()) yield "沒有進行中的合約。";
                if (player != null && !source.hasPermission(2)
                        && !player.getUUID().equals(npc.getEmployerUuid())) yield "這不是你的合約。";
                yield npc.endContract("dismiss");
            }
            case "grant" -> {
                if (!npc.canHire() || npc.getHireDef() == null) yield npc.getNpcName() + " 不可僱傭。";
                if (npc.isPlaceBound()) yield npc.getNpcName() + " 屬於店家期間不接個人僱傭，先解綁。";
                if (npc.isHired()) yield npc.getNpcName() + " 已有合約。";
                java.util.UUID employer = player != null ? player.getUUID() : new java.util.UUID(0, 0);
                yield npc.startContract(employer, (long) (minutes * 1200), 0) + "（grant 測試合約）";
            }
            default -> "用法：/mynpc hire info|dismiss|grant";
        };
        source.sendSuccess(() -> Component.literal(msg), false);
        return 1;
    }

    /** 審查第 23 項：交易/任務/僱傭指令要求名稱完全比對，防打「凱」對錯 NPC 扣物品。 */
    // ---- 1.5 關係網指令 ----

    private static int relationInfo(net.minecraft.commands.CommandSourceStack source,
                                    String name, String target) {
        CustomNpc npc = findNpcByName(source.getLevel(), name);
        if (npc == null) {
            source.sendFailure(Component.literal("找不到名稱「" + name + "」的 NPC"));
            return 0;
        }
        if (target == null) {
            source.sendSuccess(() -> Component.literal(npc.relationInfo()), false);
            return 1;
        }
        CustomNpc other = findNpcByName(source.getLevel(), target);
        com.example.mynpc.core.Relations.Edge edge = other == null ? null
                : npc.relationTo(other.getUUID());
        if (edge == null) {
            source.sendFailure(Component.literal(npc.getNpcName() + " 對「" + target + "」沒有關係邊"));
            return 0;
        }
        java.util.List<com.example.mynpc.core.Relations.Factor> live =
                com.example.mynpc.core.Traits.opinionFactors(npc.getTraits(),
                        other == null ? java.util.List.of() : other.getTraits());
        int effective = com.example.mynpc.platform.relation.RelationService
                .effectiveAffinity(npc.getTraits(), edge,
                        other == null ? java.util.List.of() : other.getTraits());
        source.sendSuccess(() -> Component.literal(npc.getNpcName() + " -> " + edge.toName()
                + " 有效好感=" + effective + " 類型=" + edge.type()
                + " 標籤=" + edge.tags() + (edge.gone() ? " [已離開]" : "")
                + "\n特質：" + com.example.mynpc.core.Traits.names(npc.getTraits())
                + " vs " + com.example.mynpc.core.Traits.names(other == null ? java.util.List.of() : other.getTraits())
                + "\n意見因子拆解：" + edge.breakdown(live)
                + "\n" + edge.note()
                + "\n已知事實=" + edge.knownFacts()), false);
        return 1;
    }

    private static int relationSet(net.minecraft.commands.CommandSourceStack source,
                                   String name, String target, int value) {
        CustomNpc npc = findNpcByName(source.getLevel(), name);
        CustomNpc other = findNpcByName(source.getLevel(), target);
        if (npc == null || other == null) {
            source.sendFailure(Component.literal("找不到 NPC（名稱要對得上已載入的 NPC）"));
            return 0;
        }
        if (!npc.setRelationAffinity(other.getUUID(), value)) {
            source.sendFailure(Component.literal(npc.getNpcName() + " 對 " + other.getNpcName()
                    + " 沒有關係邊，先用 relation add"));
            return 0;
        }
        com.example.mynpc.platform.relation.RelationService.syncRegistry(source.getLevel(), npc);
        source.sendSuccess(() -> Component.literal(npc.getNpcName() + " -> " + other.getNpcName()
                + " 關係好感設為 " + value), true);
        return 1;
    }

    private static int relationAdd(net.minecraft.commands.CommandSourceStack source,
                                   String name, String target, String type, String tagsText) {
        CustomNpc npc = findNpcByName(source.getLevel(), name);
        CustomNpc other = findNpcByName(source.getLevel(), target);
        if (npc == null || other == null || npc == other) {
            source.sendFailure(Component.literal("找不到 NPC，或不能跟自己建關係"));
            return 0;
        }
        java.util.List<String> tags = tagsText == null || tagsText.isBlank() ? java.util.List.of()
                : java.util.List.of(tagsText.strip().split("\\s+"));
        npc.upsertRelation(new com.example.mynpc.core.Relations.Edge(
                other.getUUID().toString(), other.getTemplateId(), other.getNpcName(),
                0, type, tags, "", java.util.List.of(), false));
        com.example.mynpc.platform.relation.RelationService.syncRegistry(source.getLevel(), npc);
        source.sendSuccess(() -> Component.literal("已加關係邊 " + npc.getNpcName()
                + " -> " + other.getNpcName() + "（" + type + " " + tags + "）"), true);
        return 1;
    }

    private static int relationRemove(net.minecraft.commands.CommandSourceStack source,
                                      String name, String target) {
        CustomNpc npc = findNpcByName(source.getLevel(), name);
        CustomNpc other = findNpcByName(source.getLevel(), target);
        if (npc == null || other == null || !npc.removeRelation(other.getUUID())) {
            source.sendFailure(Component.literal("找不到這條關係邊"));
            return 0;
        }
        com.example.mynpc.platform.relation.RelationService.syncRegistry(source.getLevel(), npc);
        source.sendSuccess(() -> Component.literal("已移除關係邊 " + npc.getNpcName()
                + " -> " + other.getNpcName()), true);
        return 1;
    }

    /** 1.8.1 產書：OP 2 或站在 NPC 8 格內；玩家給進背包，主控台掉在 NPC 腳邊。 */
    private static int bookCreate(net.minecraft.commands.CommandSourceStack source, String target) {
        CustomNpc npc = findNpcByNameOrId(source.getLevel(), target);
        if (npc == null) {
            source.sendFailure(Component.literal("找不到 NPC「" + target + "」（名稱或 id 都可以，先打 /mynpc list 看）"));
            return 0;
        }
        ServerPlayer player = source.getPlayer();
        if (!source.hasPermission(2) && (player == null || player.distanceToSqr(npc) > 64.0D)) {
            source.sendFailure(Component.literal("產書需要 OP 權限，或站在 " + npc.getNpcName() + " 身邊 8 格內"));
            return 0;
        }
        String actorKey = player == null ? "console" : player.getUUID().toString();
        long left = com.example.mynpc.platform.book.MemoryBookService.createCooldownLeft(actorKey, npc);
        if (left > 0) {
            source.sendFailure(Component.literal("剛產過 " + npc.getNpcName() + " 的記憶書，約 " + left + " 秒後再產"));
            return 0;
        }
        net.minecraft.world.item.ItemStack book =
                com.example.mynpc.platform.book.MemoryBookService.createBook(source.getLevel(), npc);
        com.example.mynpc.platform.book.MemoryBookService.markCreated(actorKey, npc);
        var content = book.get(net.minecraft.core.component.DataComponents.WRITTEN_BOOK_CONTENT);
        String title = content == null ? "記憶書" : content.title().raw();
        int pages = content == null ? 0 : content.pages().size();
        if (player != null) {
            if (!player.getInventory().add(book)) player.drop(book, false);
            source.sendSuccess(() -> Component.literal(
                    "已把「" + title + "」（" + pages + " 頁）放進你的背包。手持它右鍵另一隻 NPC，就能讀給他聽。"), false);
        } else {
            source.getLevel().addFreshEntity(new net.minecraft.world.entity.item.ItemEntity(
                    source.getLevel(), npc.getX(), npc.getY() + 0.5, npc.getZ(), book));
            source.sendSuccess(() -> Component.literal(
                    "已產生成書「" + title + "」（" + pages + " 頁，作者 " + npc.getNpcName()
                            + "），掉在 " + npc.getNpcName() + " 腳邊。"), true);
        }
        return 1;
    }

    /**
     * 1.8.1 讀書：book read <目標> 讀手上成書（OP 2 或 8 格內）；
     * book read <目標> from <來源> 為 OP 代讀（直接用來源 NPC 的記憶書內容，不經手物品）。
     */
    private static int bookRead(net.minecraft.commands.CommandSourceStack source,
                                String target, String sourceNpc) {
        CustomNpc npc = findNpcByNameOrId(source.getLevel(), target);
        if (npc == null) {
            source.sendFailure(Component.literal("找不到 NPC「" + target + "」"));
            return 0;
        }
        ServerPlayer player = source.getPlayer();
        if (!source.hasPermission(2) && (player == null || player.distanceToSqr(npc) > 64.0D)) {
            source.sendFailure(Component.literal("讀書需要 OP 權限，或站在 " + npc.getNpcName() + " 身邊 8 格內"));
            return 0;
        }
        net.minecraft.world.item.ItemStack book;
        if (sourceNpc != null) {
            if (!source.hasPermission(2)) {
                source.sendFailure(Component.literal("代讀（指定來源）需要 OP 權限；一般玩家請手持成書用 /mynpc book read <NPC名>"));
                return 0;
            }
            CustomNpc from = findNpcByNameOrId(source.getLevel(), sourceNpc);
            if (from == null) {
                source.sendFailure(Component.literal("找不到來源 NPC「" + sourceNpc + "」"));
                return 0;
            }
            book = com.example.mynpc.platform.book.MemoryBookService.createBook(source.getLevel(), from);
        } else {
            if (player == null) {
                source.sendFailure(Component.literal("主控台沒有手，請用 /mynpc book read <目標> from <來源NPC> 代讀"));
                return 0;
            }
            book = player.getMainHandItem();
        }
        String msg = com.example.mynpc.platform.book.MemoryBookService.readBookToNpc(player, npc, book);
        source.sendSuccess(() -> Component.literal(msg), false);
        return 1;
    }

    /** 依名稱（完全/包含）或 id（實體 UUID/data.id/templateId）找已載入的 NPC。 */
    private static CustomNpc findNpcByNameOrId(ServerLevel level, String key) {
        CustomNpc partial = null;
        for (var entity : level.getAllEntities()) {
            if (entity instanceof CustomNpc npc) {
                if (npc.getNpcName().equals(key)
                        || npc.getUUID().toString().equalsIgnoreCase(key)
                        || npc.getData().id.equalsIgnoreCase(key)
                        || npc.getTemplateId().equals(key)) return npc;
                if (partial == null && npc.getNpcName().contains(key)) partial = npc;
            }
        }
        return partial;
    }

    private static CustomNpc findNpcExact(ServerLevel level, String name) {
        if (level == null || name == null) return null;
        for (var entity : level.getAllEntities()) {
            if (entity instanceof CustomNpc npc && npc.getNpcName().equals(name)) return npc;
        }
        return null;
    }

    /** 依名稱找 NPC：先完全相同，再包含（例打「凱」找得到「雇傭兵・凱」）。 */
    private static CustomNpc findNpcByName(ServerLevel level, String name) {
        if (level == null || name == null) return null;
        CustomNpc partial = null;
        for (var entity : level.getAllEntities()) {
            if (entity instanceof CustomNpc npc) {
                if (npc.getNpcName().equals(name)) return npc;
                if (partial == null && npc.getNpcName().contains(name)) partial = npc;
            }
        }
        return partial;
    }

    /** 1.1：真找最近的 NPC（依指令來源座標），不再優先回傳名字含「凱」的（審查第 17 項）。 */
    private static CustomNpc findNpc(ServerLevel level, net.minecraft.world.phys.Vec3 from) {
        if (level == null) return null;
        CustomNpc nearest = null;
        double best = Double.MAX_VALUE;
        for (var entity : level.getAllEntities()) {
            if (entity instanceof CustomNpc npc) {
                double d = npc.distanceToSqr(from);
                if (d < best) {
                    best = d;
                    nearest = npc;
                }
            }
        }
        return nearest;
    }

    private static int encounterTrigger(com.mojang.brigadier.context.CommandContext<net.minecraft.commands.CommandSourceStack> ctx,
                                        String contextArg, String skeletonArg) {
        ServerLevel level = ctx.getSource().getLevel() != null
                ? ctx.getSource().getLevel() : ctx.getSource().getServer().overworld();
        var player = ctx.getSource().getPlayer();
        var from = ctx.getSource().getEntity() != null
                ? ctx.getSource().getPosition()
                : net.minecraft.world.phys.Vec3.atCenterOf(level.getSharedSpawnPos());
        float yaw = ctx.getSource().getEntity() != null ? ctx.getSource().getEntity().getYRot() : 0f;
        var ctxKind = switch (contextArg.toLowerCase(java.util.Locale.ROOT)) {
            case "city" -> com.example.mynpc.core.EncounterPolicy.Context.CITY;
            case "wild", "wilderness" -> com.example.mynpc.core.EncounterPolicy.Context.WILDERNESS;
            default -> player != null
                    ? com.example.mynpc.platform.encounter.EncounterDirector.contextAt(level, player,
                            net.minecraft.core.BlockPos.containing(from))
                    : com.example.mynpc.core.EncounterPolicy.Context.WILDERNESS;
        };
        if (ctxKind == com.example.mynpc.core.EncounterPolicy.Context.BLOCKED)
            ctxKind = com.example.mynpc.core.EncounterPolicy.Context.WILDERNESS;
        var skeleton = switch (skeletonArg.toLowerCase(java.util.Locale.ROOT)) {
            case "ambush" -> com.example.mynpc.core.EncounterPolicy.Skeleton.AMBUSH_RESCUE;
            case "ask", "trade" -> com.example.mynpc.core.EncounterPolicy.Skeleton.ASK_OR_TRADE;
            case "dispute" -> com.example.mynpc.core.EncounterPolicy.Skeleton.DISPUTE;
            default -> com.example.mynpc.core.EncounterPolicy.pickSkeleton(ctxKind,
                    java.util.List.of(), level.random.nextDouble());
        };
        String msg = com.example.mynpc.platform.encounter.EncounterDirector
                .trigger(level, player, from, yaw, ctxKind, skeleton, true);
        ctx.getSource().sendSuccess(() -> Component.literal(msg), false);
        return 1;
    }

    private static int encounterRule(com.mojang.brigadier.context.CommandContext<net.minecraft.commands.CommandSourceStack> ctx,
                                     boolean on) {
        ServerLevel level = ctx.getSource().getLevel() != null
                ? ctx.getSource().getLevel() : ctx.getSource().getServer().overworld();
        com.example.mynpc.platform.relation.NpcRegistryData.get(level).setRule("randomEvents", on);
        ctx.getSource().sendSuccess(() -> Component.literal(
                "隨機事件世界總開關已" + (on ? "開啟" : "關閉")), false);
        return 1;
    }

    /** jar 衛生：PhysicalDayTest 不入正式 jar，dev 環境反射呼叫；缺席白話回報不 crash。 */
    private record PhysResult(boolean ok, int passed, int failed, String detail) {}
    private static PhysResult runPhysicalDayTest(net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos origin) {
        try {
            var cls = Class.forName("com.example.mynpc.platform.test.PhysicalDayTest");
            Object r = cls.getMethod("run", net.minecraft.server.level.ServerLevel.class, net.minecraft.core.BlockPos.class).invoke(null, level, origin);
            var c = r.getClass();
            return new PhysResult((Boolean) c.getMethod("ok").invoke(r), (Integer) c.getMethod("passed").invoke(r),
                    (Integer) c.getMethod("failed").invoke(r), String.valueOf(c.getMethod("detail").invoke(r)));
        } catch (ClassNotFoundException e) {
            return new PhysResult(true, 0, 0, "physical=skipped-not-in-release-jar");
        } catch (ReflectiveOperationException e) {
            return new PhysResult(false, 0, 1, "physical=error:" + e.getClass().getSimpleName());
        }
    }
}
