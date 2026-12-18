package com.example.mynpc.core;

import java.util.List;

/**
 * 僱傭護衛政策（Slice 0）：護主鎖定/牽繩遲滯＋僱主誤傷滑窗。
 * 純邏輯不碰 Minecraft，供 L1 測試與 platform 共用同一組數字。
 *
 * 遲滯設計：鎖定距離 18、放棄距離 22（目標距僱主），中間 4 格緩衝，
 * 目標在邊界徘徊不會反覆鎖定/清除。傭兵自身距僱主 >20 也放棄回主。
 */
public final class HireGuardPolicy {
    private HireGuardPolicy() {}

    public static final double LOCK_RANGE = 18.0;        // 威脅距僱主 <=18 才鎖
    public static final double ACQUIRE_RANGE = 18.0;     // 主動索敵只打僱主 18 格內
    public static final double ABANDON_TARGET_RANGE = 22.0; // 目標距僱主 >22 放棄
    public static final double ABANDON_NPC_RANGE = 20.0;    // 傭兵距僱主 >20 放棄

    public static boolean shouldLock(double threatDistToEmployer) {
        return threatDistToEmployer <= LOCK_RANGE;
    }

    public static boolean shouldAbandon(double npcDistToEmployer, double targetDistToEmployer) {
        return npcDistToEmployer > ABANDON_NPC_RANGE
                || targetDistToEmployer > ABANDON_TARGET_RANGE;
    }

    // ---- 僱主誤傷滑窗（1.16.4 方案一）----
    public static final long HIT_WINDOW_TICKS = 200; // 10 秒
    public static final int DISMISS_HITS = 5;

    /** 窗內（含邊界）命中數：now-t <= window 才算。 */
    public static int countHitsInWindow(List<Long> hitTicks, long now) {
        if (hitTicks == null) return 0;
        int n = 0;
        for (Long t : hitTicks) if (t != null && now - t <= HIT_WINDOW_TICKS) n++;
        return n;
    }

    public static boolean isWarningHit(int count) {
        return count == 2 || count == 4;
    }

    public static boolean isDismissHit(int count) {
        return count >= DISMISS_HITS;
    }
}
