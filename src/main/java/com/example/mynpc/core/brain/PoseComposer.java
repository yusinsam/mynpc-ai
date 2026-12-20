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

    private static final double MAX_X = -0.95;  // 胸前招手上限（alpha5.2真人體感：不舉過頭、不穿櫃台）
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
    /** 招手包絡：前25%緩入、後25%緩出，中段全幅；elapsed/total皆tick。 */
    public static double envelope(double elapsedTicks, double totalTicks) {
        if (totalTicks <= 0) return 0.0;
        double t = Math.max(0.0, Math.min(1.0, elapsedTicks / totalTicks));
        if (t < 0.25) return smoothstep(t / 0.25);
        if (t > 0.75) return smoothstep((1.0 - t) / 0.25);
        return 1.0;
    }

    public static ArmPose wavePose(double waveWeight, double swingPhase, boolean holdingWeapon) {
        double w = smoothstep(waveWeight);
        if (holdingWeapon) return new ArmPose(0.0, 0.0, 0.12 * w);
        double swing = Math.sin(swingPhase) * WAVE_SWING * w;
        double x = Math.max(MAX_X, -0.85 * w) + swing * 0.25;
        x = Math.max(MAX_X, Math.min(0.0, x));
        double z = -0.28 * w + swing * 0.2; // 右臂外展為負z，避開身體
        z = Math.max(-MAX_Z, Math.min(MAX_Z, z));
        return new ArmPose(x, z, 0.05 * w);
    }
}
