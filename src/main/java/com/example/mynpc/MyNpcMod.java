package com.example.mynpc;

import com.example.mynpc.platform.config.PresetStore;
import com.example.mynpc.platform.entity.CustomNpc;
import com.example.mynpc.platform.registry.ModEntities;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import net.neoforged.neoforge.event.server.ServerStartingEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import com.example.mynpc.platform.chat.ChatService;
import net.neoforged.neoforge.common.NeoForge;
import com.example.mynpc.platform.relation.RelationService;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

@Mod(MyNpcMod.MOD_ID)
public class MyNpcMod {
    public static final String MOD_ID = "mynpc";
    /** 1.16.4 版本標示：讀 mods.toml（gradle.properties mod_version），不寫死字串。 */
    public static volatile String VERSION = "dev";
    private static final org.slf4j.Logger LOGGER = com.mojang.logging.LogUtils.getLogger();

    public MyNpcMod(IEventBus modEventBus, ModContainer modContainer) {
        try {
            VERSION = modContainer.getModInfo().getVersion().toString();
        } catch (Exception ignored) {
        }
        LOGGER.info("[MyNPC] MyNPC v{} beta loading", VERSION);
        ModEntities.ENTITIES.register(modEventBus);
        com.example.mynpc.platform.registry.ModItems.ITEMS.register(modEventBus);
        ChatService.ensureConfigFile(); // 1.6.1 首次啟動自動產生 mynpc.properties
        modEventBus.addListener(this::onEntityAttributeCreation);
        // 第五步：開服載入 config/mynpc/worlds + npcs（第一次自動釋出範例）。
        NeoForge.EVENT_BUS.addListener((ServerStartingEvent event) -> PresetStore.ensureLoaded());
        // 1.1：伺服器停止清靜態狀態，單人重開世界不殘留舊記憶/鎖（審查第 13 項）。
        NeoForge.EVENT_BUS.addListener((ServerStoppedEvent event) -> {
            ChatService.clearStaticState();
            PresetStore.clearCache();
            RelationService.clearStaticState();
            com.example.mynpc.platform.entity.BedLeases.clearStaticState();
            com.example.mynpc.platform.god.GodService.clearStaticState();
            com.example.mynpc.platform.encounter.EncounterDirector.clearStaticState();
            com.example.mynpc.platform.mount.MountService.clearStaticState();
        });
        // 1.5 八卦每日結算掛 LevelTick（換日傳播一層，不依賴實體是否載入）
        NeoForge.EVENT_BUS.addListener((LevelTickEvent.Post event) -> {
            if (event.getLevel() instanceof ServerLevel sl) {
                RelationService.onLevelTick(sl);
                // Slice3 隨機事件導演（內部節流：推進每秒、評估每 3 秒）
                com.example.mynpc.platform.encounter.EncounterDirector.tick(sl);
                // 騎馬 spike：馬跟隨/自動下馬/孤兒掃除（內部節流 0.5 秒/10 秒）
                com.example.mynpc.platform.mount.MountService.tick(sl);
            }
        });
        // 1.7 新手引導：玩家進世界提示按 N（每次登入一句，不洗版）
        NeoForge.EVENT_BUS.addListener(
                (net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerLoggedInEvent event) -> {
                    if (event.getEntity() instanceof net.minecraft.server.level.ServerPlayer sp) {
                        sp.sendSystemMessage(net.minecraft.network.chat.Component.literal(
                                "【MyNPC】按 N 開選單創建 NPC，右鍵 NPC 聊天。路上偶爾有隨機事件，右鍵路人可選處理方式（/mynpc encounter off 可關）。"));
                        // 1.16.6 P2：離線期間的合約到期等通知，上線補發 1 次即清
                        for (String notice : com.example.mynpc.platform.relation.NpcRegistryData
                                .get(sp.serverLevel()).drainPendingNotices(sp.getUUID())) {
                            sp.sendSystemMessage(net.minecraft.network.chat.Component.literal(notice));
                        }
                    }
                });
        // Slice3 復活保護期：復活後 10 分鐘不觸發隨機事件
        NeoForge.EVENT_BUS.addListener(
                (net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerRespawnEvent event) -> {
                    if (event.getEntity() instanceof net.minecraft.server.level.ServerPlayer sp)
                        com.example.mynpc.platform.encounter.EncounterDirector
                                .noteRespawn(sp.getUUID(), sp.serverLevel().getGameTime());
                });
        // 1.5 NPC 載入（區塊回來/重啟）：綁 pending 邊＋套卸載期間待結算
        NeoForge.EVENT_BUS.addListener((EntityJoinLevelEvent event) -> {
            // 騎馬 spike：召喚馬載入重建登記/掃重複與孤兒（tag 判定在服務內）
            if (event.getLevel() instanceof ServerLevel sl) {
                com.example.mynpc.platform.mount.MountService.onJoin(sl, event.getEntity());
            }
            if (event.getLevel() instanceof ServerLevel sl
                    && event.getEntity() instanceof CustomNpc npc) {
                // Slice3 鬼魂掃除：不在進行中事件的 ephemeral（重啟/區塊載入殘留）直接丟棄
                if (com.example.mynpc.platform.encounter.EncounterDirector.sweepJoin(sl, npc)) return;
                if (!npc.isEphemeral()) RelationService.onSpawn(sl, npc, false);
            }
        });
    }

    private void onEntityAttributeCreation(EntityAttributeCreationEvent event) {
        event.put(ModEntities.NPC.get(), CustomNpc.createAttributes().build());
    }
}
