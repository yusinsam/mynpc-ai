package com.example.mynpc.platform.config;

import com.example.mynpc.core.Depth;
import com.example.mynpc.core.Traits;

import java.util.List;
import java.util.Map;

/**
 * 一隻 NPC 的深度預設（模板層）：耐心上限、情緒傾向、作息、弱點級數、情緒台詞。
 * 來源：內嵌 presets-depth.json + emotion-lines.json（31 隻範例），
 * 或自訂模板 JSON 裡的 depth 欄位。生成時複製進活體 NBT，改預設不影響已生成的 NPC。
 */
public record DepthPreset(int patienceMax, int temperament, Depth.Emotion dominant,
                          Depth.Schedule schedule, int weaknessThunder, int weaknessDark, int weaknessWater, int weaknessFire,
                          Map<String, String> emotionLines,
                          List<EconomyPreset.SecretDef> secrets,
                          List<String> traits, int weaknessMonster) {

    /** 相容建構子（舊 canonical 簽名，無怕怪）。 */
    public DepthPreset(int patienceMax, int temperament, Depth.Emotion dominant,
                       Depth.Schedule schedule, int weaknessThunder, int weaknessDark, int weaknessWater, int weaknessFire,
                       Map<String, String> emotionLines,
                       List<EconomyPreset.SecretDef> secrets,
                       List<String> traits) {
        this(patienceMax, temperament, dominant, schedule, weaknessThunder, weaknessDark, weaknessWater, weaknessFire,
                emotionLines, secrets, traits, 0);
    }

    /** 相容建構子（有怕水、無怕火）。 */
    public DepthPreset(int patienceMax, int temperament, Depth.Emotion dominant,
                       Depth.Schedule schedule, int weaknessThunder, int weaknessDark, int weaknessWater,
                       Map<String, String> emotionLines,
                       List<EconomyPreset.SecretDef> secrets,
                       List<String> traits) {
        this(patienceMax, temperament, dominant, schedule, weaknessThunder, weaknessDark, weaknessWater, 0,
                emotionLines, secrets, traits);
    }

    /** 相容建構子（無特質）。 */
    public DepthPreset(int patienceMax, int temperament, Depth.Emotion dominant,
                       Depth.Schedule schedule, int weaknessThunder, int weaknessDark,
                       Map<String, String> emotionLines,
                       List<EconomyPreset.SecretDef> secrets) {
        this(patienceMax, temperament, dominant, schedule, weaknessThunder, weaknessDark, 0, 0,
                emotionLines, secrets, List.of());
    }

    public static final DepthPreset DEFAULT = new DepthPreset(60, 2, Depth.Emotion.CALM,
            Depth.Schedule.DEFAULT, 0, 0, Map.of(), List.of());

    public DepthPreset clamped() {
        return new DepthPreset(
                Math.max(20, Math.min(100, patienceMax)),
                Math.max(0, Math.min(4, temperament)),
                dominant == null ? Depth.Emotion.CALM : dominant,
                schedule == null ? Depth.Schedule.DEFAULT : schedule.clamped(),
                Math.max(0, Math.min(4, weaknessThunder)),
                Math.max(0, Math.min(4, weaknessDark)),
                Math.max(0, Math.min(4, weaknessWater)),
                Math.max(0, Math.min(4, weaknessFire)),
                emotionLines == null ? Map.of() : Map.copyOf(emotionLines),
                secrets == null ? List.of() : secrets.stream().limit(4).map(EconomyPreset.SecretDef::clamped).toList(),
                Traits.sanitize(traits),
                Math.max(0, Math.min(4, weaknessMonster)));
    }

    /** 情緒台詞：key 是 HAPPY/IRRITATED/SCARED/SAD/TIRED/WAKE/REFUSE/EVADE，沒有回空字串。 */
    public String line(String key) {
        String v = emotionLines.get(key);
        return v == null ? "" : v;
    }
}
