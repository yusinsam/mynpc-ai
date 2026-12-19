package com.example.mynpc.platform.config;

import com.example.mynpc.core.Depth;
import com.example.mynpc.core.ParticleSkills;

import java.util.List;
import java.util.Map;

/**
 * 職業模板（7e）：行為＋作息＋深度預設＋台詞＋交易＋任務＋僱傭的套餐。
 * 覆寫順序寫死：職業預設 → NPC 模板同欄位覆寫 → 活體 NBT。
 * 底層行為只用既有行為原型（STAY/PATROL/WANDER/HOME/SCHEDULE），不新增 Goal 樹。
 * 秘密與弱點是個人的，不放職業層。
 */
public record ProfessionPreset(String id, String name, String defaultBehavior, int activityRadius,
                               Integer patienceMax, Integer temperament, Depth.Schedule schedule,
                               List<String> idleLines, List<EconomyPreset.TradeDef> trades,
                               List<EconomyPreset.QuestDef> quests, EconomyPreset.HireDef hire,
                               Map<String, String> hireLines, Map<String, String> equipment,
                               String sourceFile,
                               Boolean canTrade, Boolean canHire, Boolean canRevive, Boolean canFight,
                               List<ParticleSkills.ParticleSkill> particleSkills) {

    public ProfessionPreset clamped() {
        String behavior = switch (defaultBehavior == null ? "" : defaultBehavior) {
            case "PATROL", "WANDER", "HOME", "SCHEDULE" -> defaultBehavior;
            default -> "STAY";
        };
        return new ProfessionPreset(id, name == null ? "" : name.strip(), behavior,
                Math.max(8, Math.min(256, activityRadius)),
                patienceMax == null ? null : Math.max(20, Math.min(100, patienceMax)),
                temperament == null ? null : Math.max(0, Math.min(4, temperament)),
                schedule == null ? null : schedule.clamped(),
                idleLines == null ? List.of() : idleLines.stream().limit(8).toList(),
                trades == null ? List.of() : trades.stream().limit(16).map(EconomyPreset.TradeDef::clamped).toList(),
                quests == null ? List.of() : quests.stream().limit(8).map(EconomyPreset.QuestDef::clamped).toList(),
                hire == null ? null : hire.clamped(),
                hireLines == null ? Map.of() : Map.copyOf(hireLines),
                equipment == null ? Map.of() : Map.copyOf(equipment),
                sourceFile == null ? "" : sourceFile,
                canTrade, canHire, canRevive, canFight,
                ParticleSkills.normalize(particleSkills));
    }
}
