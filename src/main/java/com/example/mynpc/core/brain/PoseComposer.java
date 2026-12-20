package com.example.mynpc.core.brain;

/**
 * 表現層姿態合成（N3 展現／舉止，純數學、只讀輸出、禁回寫 Server）。
 * 招手穿模根治點：權重 smoothstep 緩入緩出、旋轉幅度硬上限、
 * 手持武器降級微點頭。執行層只把結果套到骨骼，不再各處硬覆寫。
 */
public final class PoseComposer {
    private PoseComposer() {}

    /** waveWeight 0..1 → 右臂旋轉（弧度）。上限保證手不穿頭穿胸。 */
    public record ArmPose(double xRot, double zRot, double headPitch) {}

    private static final double MAX_X = -2.4;   // 舉手上限（不翻過頭頂）
    private static final double MAX_Z = 0.45;   // 外展上限（不穿胸）
    private static final double WAVE_SWING = 0.35;

    public static double smoothstep(double t) {
        double c = Math.max(0.0, Math.min(1.0, t));
        return c * c * (3.0 - 2.0 * c);
    }

    /**
     * @param waveWeight 招呼權重 0..1（閘門通過後由執行層逐 tick 增減）
     * @param swingPhase 擺動相位（弧度，呼叫端以單調 tick 推進）
     * @param holdingWeapon 手持武器時降級：不舉手，只微點頭
     */
    public static ArmPose wavePose(double waveWeight, double swingPhase, boolean holdingWeapon) {
        double w = smoothstep(waveWeight);
        if (holdingWeapon) return new ArmPose(0.0, 0.0, 0.12 * w);
        double swing = Math.sin(swingPhase) * WAVE_SWING * w;
        double x = Math.max(MAX_X, -2.0 * w);
        double z = Math.min(MAX_Z, 0.35 * w) + swing * 0.3;
        z = Math.max(-MAX_Z, Math.min(MAX_Z, z));
        return new ArmPose(x, z, 0.05 * w);
    }
}
