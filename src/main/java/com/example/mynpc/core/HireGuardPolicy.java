package com.example.mynpc.core;

import java.util.List;

/**
 * 僱傭護衛政策（Slice 0）：護主鎖定/牽繩遲滯＋僱主誤傷滑窗。
 * 純邏輯不碰 Minecraft，供 L1 測試與 platform 共用同一組數字。
 *
 * 遲滯設計（硬化對齊舊牽繩）：鎖定 <=18；放棄需「目標距僱主 >22
 * 且傭兵距僱主 >22」兩者同時成立。舊規則傭兵 >18 就清目標會與
 * 遲滯打架（19-21 格鬼畜拉扯），已廢除。單邊超距不放棄：
 * 傭兵還在僱主附近就繼續護主，目標跑遠但傭兵沒被帶走也不清。
 */
public final class HireGuardPolicy {
    private HireGuardPolicy() {}

    // INVARIANT 放棄(22) 必須大於鎖定(18)：兩個數字一靠近，傭兵就會在邊界上反覆鎖定又放棄。
    public static final double LOCK_RANGE = 18.0;        // 威脅距僱主 <=18 才鎖
    public static final double ACQUIRE_RANGE = 18.0;     // 主動索敵只打僱主 18 格內
    public static final double ABANDON_TARGET_RANGE = 22.0; // 目標距僱主 >22 放棄
    public static final double ABANDON_NPC_RANGE = 22.0;    // 傭兵距僱主 >22（且目標也 >22）才放棄

    public static boolean shouldLock(double threatDistToEmployer) {
        return threatDistToEmployer <= LOCK_RANGE;
    }

    public static boolean shouldAbandon(double npcDistToEmployer, double targetDistToEmployer) {
        return npcDistToEmployer > ABANDON_NPC_RANGE
                && targetDistToEmployer > ABANDON_TARGET_RANGE;
    }

    // ---- alpha1.11 跟隨傳送防摔死 ----
    /** 僱主飛行/鞘翅/高空/水中時傭兵不傳送跟隨，等僱主落地再傳。 */
    public static boolean canTeleportCatchUp(boolean employerOnGround, boolean employerFallFlying,
                                             boolean employerInWater, boolean landingSafe) {
        return employerOnGround && !employerFallFlying && !employerInWater && landingSafe;
    }

    /** 合約結束後做回受僱前的事；沒紀錄或原本就在跟人，回空字串＝用職業預設。 */
    public static String behaviorAfterHire(String before) {
        return before == null || "FOLLOW".equals(before) ? "" : before;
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
