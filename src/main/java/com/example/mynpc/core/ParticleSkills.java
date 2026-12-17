package com.example.mynpc.core;

import java.util.List;
import java.util.Set;

/**
 * 職業粒子技能標準（1.14 beta，職業設計 SOP 第 6 節）。
 * 純資料＋白名單＋夾限，不碰 Minecraft：職業 JSON 只能從白名單挑粒子與觸發時機，
 * 不能寫任意粒子 id／指令／程式，防 AI 產出的 JSON 亂填造成刷粒子或崩服。
 * 實際發射在 platform 層 CustomNpc.particleSkillTick，server 端、限頻限量。
 */
public final class ParticleSkills {
    private ParticleSkills() {}

    /** 允許的粒子（原版 SimpleParticleType 子集，名稱=去掉 minecraft: 的 id）。 */
    public static final Set<String> ALLOWED_PARTICLES = Set.of(
            "enchant", "portal", "flame", "soul_fire_flame", "smoke", "large_smoke",
            "cloud", "heart", "happy_villager", "angry_villager", "crit",
            "enchanted_hit", "witch", "note", "end_rod", "glow", "snowflake",
            "cherry_leaves", "spore_blossom_air", "sculk_soul", "totem_of_undying");

    /** 允許的觸發時機。ambient=平時、work=工作時段、night=夜晚、combat=有戰鬥目標、
     *  hurt=剛受傷、low_health=血量低於三成。睡覺時一律不發（hurt 除外）。 */
    public static final Set<String> ALLOWED_TRIGGERS = Set.of(
            "ambient", "work", "night", "combat", "hurt", "low_health");

    public static final int MAX_SKILLS = 4;
    public static final int MIN_INTERVAL_TICKS = 10;   // 最快每 0.5 秒一次
    public static final int MAX_INTERVAL_TICKS = 1200; // 最慢每 60 秒一次
    public static final int MAX_COUNT = 32;            // 單次粒子上限，防刷屏

    /**
     * 一條粒子技能。
     * @param particle 白名單粒子名
     * @param trigger  白名單觸發時機
     * @param intervalTicks 發射間隔（tick，20=1 秒），夾 10..1200
     * @param count    單次粒子數，夾 1..32
     * @param radius   水平散布半徑（格），夾 0..2
     * @param yOffset  發射高度（格，相對腳底），夾 0..2.5
     * @param speed    粒子速度，夾 0..1
     */
    public record ParticleSkill(String particle, String trigger, int intervalTicks,
                                int count, double radius, double yOffset, double speed) {
        /** 不合法（粒子/觸發不在白名單）回 null；數值超界夾限不整條丟。 */
        public ParticleSkill clamped() {
            if (particle == null || trigger == null) return null;
            String p = particle.strip().toLowerCase(java.util.Locale.ROOT)
                    .replace("minecraft:", "");
            String t = trigger.strip().toLowerCase(java.util.Locale.ROOT);
            if (!ALLOWED_PARTICLES.contains(p) || !ALLOWED_TRIGGERS.contains(t)) return null;
            return new ParticleSkill(p, t,
                    Math.max(MIN_INTERVAL_TICKS, Math.min(MAX_INTERVAL_TICKS, intervalTicks)),
                    Math.max(1, Math.min(MAX_COUNT, count)),
                    clamp(radius, 0.0, 2.0), clamp(yOffset, 0.0, 2.5), clamp(speed, 0.0, 1.0));
        }
        private static double clamp(double v, double lo, double hi) {
            return Double.isNaN(v) ? lo : Math.max(lo, Math.min(hi, v));
        }
    }

    /** 清單正規化：逐條 clamped、丟不合法、最多 MAX_SKILLS 條。null 回空清單。 */
    public static List<ParticleSkill> normalize(List<ParticleSkill> in) {
        if (in == null) return List.of();
        return in.stream().map(s -> s == null ? null : s.clamped())
                .filter(java.util.Objects::nonNull).limit(MAX_SKILLS).toList();
    }
}
