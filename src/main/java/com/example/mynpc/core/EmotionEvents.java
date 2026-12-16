package com.example.mynpc.core;

import java.util.List;
import java.util.Map;

/**
 * 情緒事件表（WorldBox 幸福情境表借鑑，1.5）：程式事件 -> 情緒/強度統一管理，
 * 再依特質權重縮放（膽小害怕×2、勇敢/老兵害怕×0.5、記仇煩躁×1.5、寬容負面×0.5）。
 */
public final class EmotionEvents {
    private EmotionEvents() {}

    public record Effect(Depth.Emotion emotion, int intensity) {}

    public static final Map<String, Effect> TABLE = Map.ofEntries(
            Map.entry("quest-complete", new Effect(Depth.Emotion.HAPPY, 2)),
            Map.entry("trade", new Effect(Depth.Emotion.HAPPY, 1)),
            Map.entry("hire-start", new Effect(Depth.Emotion.HAPPY, 1)),
            Map.entry("hire-complete", new Effect(Depth.Emotion.HAPPY, 1)),
            Map.entry("hurt", new Effect(Depth.Emotion.SCARED, 2)),
            Map.entry("wake", new Effect(Depth.Emotion.IRRITATED, 2)),
            Map.entry("thunder", new Effect(Depth.Emotion.SCARED, 2)),
            Map.entry("dark", new Effect(Depth.Emotion.SCARED, 1)),
            Map.entry("gossip-good", new Effect(Depth.Emotion.HAPPY, 1)),
            Map.entry("gossip-bad", new Effect(Depth.Emotion.IRRITATED, 2)),
            Map.entry("friend-death", new Effect(Depth.Emotion.SAD, 3)),
            Map.entry("greet", new Effect(Depth.Emotion.HAPPY, 1)));

    /** 依特質權重縮放強度（1~3）。 */
    public static Effect resolve(String event, List<String> traits) {
        Effect base = TABLE.get(event);
        if (base == null) return null;
        double w = 1.0;
        if (base.emotion() == Depth.Emotion.SCARED) {
            if (Traits.has(traits, "timid")) w *= 2.0;
            if (Traits.has(traits, "brave")) w *= 0.5;
            if (Traits.has(traits, "veteran")) w *= 0.5;
        }
        if (base.emotion() == Depth.Emotion.IRRITATED && Traits.has(traits, "grudging")) w *= 1.5;
        if (base.emotion() != Depth.Emotion.HAPPY && Traits.has(traits, "forgiving")) w *= 0.5;
        int intensity = Math.max(1, Math.min(3, (int) Math.round(base.intensity() * w)));
        return new Effect(base.emotion(), intensity);
    }
}
