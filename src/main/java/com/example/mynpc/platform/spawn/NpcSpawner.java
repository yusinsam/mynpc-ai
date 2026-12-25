package com.example.mynpc.platform.spawn;

import com.example.mynpc.core.NpcData;
import com.example.mynpc.platform.config.DepthPreset;
import com.example.mynpc.platform.config.PresetStore;
import com.example.mynpc.platform.entity.CustomNpc;
import com.example.mynpc.platform.registry.ModEntities;
import com.example.mynpc.platform.relation.RelationService;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

/**
 * Server 端生成 NPC 的唯一入口：GUI 封包和 /mynpc spawn 指令都走這裡，
 * 驗證規則只寫一份。Client 傳來的資料一律在這裡重新驗證，不信任 Client。
 */
public final class NpcSpawner {
    public static final int MAX_NAME_LENGTH = 32;
    public static final int MAX_PERSONA_LENGTH = 500;
    public static final int SKIN_COUNT = 31;

    private NpcSpawner() {
    }

    /** 驗證失敗丟 IllegalArgumentException，訊息可以直接顯示給玩家看。 */
    public static CustomNpc spawn(ServerLevel level, Vec3 pos, float yaw,
                                  String name, String persona, int skinId) {
        String cleanName = name == null ? "" : name.trim();
        String cleanPersona = persona == null ? "" : persona.trim();
        if (cleanName.isEmpty()) {
            throw new IllegalArgumentException("名稱不能是空的");
        }
        if (cleanName.length() > MAX_NAME_LENGTH) {
            throw new IllegalArgumentException("名稱太長（最多 " + MAX_NAME_LENGTH + " 字）");
        }
        if (cleanPersona.length() > MAX_PERSONA_LENGTH) {
            throw new IllegalArgumentException("人設太長（最多 " + MAX_PERSONA_LENGTH + " 字）");
        }
        int cleanSkinId = Math.max(0, Math.min(SKIN_COUNT - 1, skinId));

        CustomNpc npc = ModEntities.NPC.get().create(level);
        if (npc == null) {
            throw new IllegalArgumentException("生成失敗（實體建立不起來）");
        }
        npc.moveTo(pos.x, pos.y, pos.z, yaw, 0.0F);
        npc.applyData(NpcData.create(cleanName, "村民", cleanPersona, "", cleanSkinId));
        npc.applyDepthPreset(DepthPreset.DEFAULT);
        level.addFreshEntity(npc);
        RelationService.onSpawn(level, npc, true);
        return npc;
    }

    /**
     * Slice3 隨機事件臨時 NPC：進世界前先標 ephemeral（不存檔/不進名冊），
     * preAdd 讓事件導演在 EntityJoinLevel 前登記 actor，join 掃除才不會誤殺。
     */
    public static CustomNpc spawnEphemeral(ServerLevel level, Vec3 pos, float yaw,
            String name, String profession, String persona, int skinId,
            String eventId, String role, java.util.function.Consumer<CustomNpc> preAdd) {
        CustomNpc npc = ModEntities.NPC.get().create(level);
        if (npc == null) throw new IllegalArgumentException("生成失敗（實體建立不起來）");
        npc.moveTo(pos.x, pos.y, pos.z, yaw, 0.0F);
        npc.applyData(NpcData.create(name, profession, persona, "", Math.max(0, Math.min(SKIN_COUNT - 1, skinId))));
        npc.applyDepthPreset(DepthPreset.DEFAULT);
        npc.markEphemeral(eventId, role);
        npc.setBehavior(CustomNpc.Behavior.STAY, null);
        if (preAdd != null) preAdd.accept(npc);
        level.addFreshEntity(npc);
        return npc;
    }

    /** 1.7 GUI 進階創建：職業/特質/耐心/秘密/勢力一次套好。 */
    public static CustomNpc spawnAdvanced(ServerLevel level, Vec3 pos, float yaw,
                                          String name, String persona, int skinId, String extraJson) {
        return spawnAdvanced(level, pos, yaw, name, persona, skinId, extraJson, null);
    }

    public static CustomNpc spawnAdvanced(ServerLevel level, Vec3 pos, float yaw,
                                          String name, String persona, int skinId, String extraJson,
                                          net.minecraft.server.level.ServerPlayer player) {
        CustomNpc npc = spawn(level, pos, yaw, name, persona, skinId);
        AdvancedOptions opts = AdvancedOptions.parse(extraJson, player);
        if (opts == AdvancedOptions.BROKEN) { // 照樣生出來，但要講清楚進階設定沒套到
            opts = AdvancedOptions.DEFAULT;
            if (player != null) player.sendSystemMessage(net.minecraft.network.chat.Component.literal(AdvancedOptions.UNREADABLE));
        }
        opts.applyTo(npc);
        if (player != null) for (String n : opts.notices())
                player.sendSystemMessage(net.minecraft.network.chat.Component.literal(n));
        RelationService.syncRegistry(level, npc);
        return npc;
    }

    /**
     * 第五步：用 config 模板生成。模板資料複製一份進實體（之後改模板不影響這隻），
     * 實體 id 換新 UUID（同一模板生多隻不會撞 id）；worldId 照模板帶入。
     */
    public static CustomNpc spawnTemplate(ServerLevel level, Vec3 pos, float yaw, NpcData template) {
        String cleanName = template.name == null ? "" : template.name.trim();
        if (cleanName.isEmpty() || cleanName.length() > MAX_NAME_LENGTH) {
            throw new IllegalArgumentException("模板名稱不合法（空的或超過 " + MAX_NAME_LENGTH + " 字）");
        }
        if (template.personaPrompt.length() > MAX_PERSONA_LENGTH) {
            throw new IllegalArgumentException("模板人設太長（最多 " + MAX_PERSONA_LENGTH + " 字）");
        }
        int cleanSkinId = Math.max(0, Math.min(SKIN_COUNT - 1, template.skinId));
        CustomNpc npc = ModEntities.NPC.get().create(level);
        if (npc == null) {
            throw new IllegalArgumentException("生成失敗（實體建立不起來）");
        }
        npc.moveTo(pos.x, pos.y, pos.z, yaw, 0.0F);
        npc.applyData(new NpcData(null, cleanName, template.profession,
                template.personaPrompt, template.worldId, cleanSkinId,
                NpcData.CURRENT_FORMAT_VERSION, template.idleLines, template.skinModel));
        // D1：深度預設依模板 id 套用（耐心/情緒/作息/弱點/台詞複製進活體）。
        npc.applyDepthPreset(PresetStore.depthPreset(template.id));
        // 第七步：交易/任務/秘密依模板 id 套用（實體 id 之後換 UUID，這裡先套）。
        npc.applyEconomyPreset(PresetStore.economyPreset(template.id));
        // 7e：職業行為原型＋活動半徑（模板 idleLines 空時用職業台詞）
        com.example.mynpc.platform.config.ProfessionPreset prof = PresetStore.professionOfTemplate(template.id);
        if (prof != null) {
            npc.setProfessionId(prof.id(), prof.activityRadius());
            try {
                npc.setBehavior(CustomNpc.Behavior.valueOf(prof.defaultBehavior()), null);
            } catch (IllegalArgumentException ignored) { }
            if (template.idleLines.isEmpty() && !prof.idleLines().isEmpty()) {
                npc.applyData(new NpcData(npc.getData().id, cleanName, template.profession,
                        template.personaPrompt, template.worldId, cleanSkinId,
                        NpcData.CURRENT_FORMAT_VERSION, prof.idleLines(), template.skinModel));
            }
        }
        npc.setTemplateId(template.id);
        level.addFreshEntity(npc);
        // 1.5 關係網：複製模板邊＋綁 pending＋同步總名冊
        RelationService.onSpawn(level, npc, true);
        return npc;
    }
}
