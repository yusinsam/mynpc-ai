package com.example.mynpc.core;

/**
 * 騎馬 spike 純政策（零 Minecraft import，L1 可測）。
 * 平台層（platform/mount/MountService）只負責生成馬、導航、傳送與清理，
 * 距離門檻與自動下馬條件全在這裡，兩邊共用同一組數字。
 *
 * 跟隨目標由平台層決定（僱主優先，否則下令玩家）；本政策只看距離與狀態。
 * 傳送防摔沿用僱傭跟隨同一套判定（HireGuardPolicy.canTeleportCatchUp：
 * 目標在地面、沒鞘翅飛行、沒在水裡、落點安全才傳），落點不安全就改導航追，
 * 絕不把馬（連同騎手）丟到空中。
 */
public final class MountPolicy {
    private MountPolicy() {}

    /** 距跟隨目標 >4 格馬才導航跟上；<=4 原地待命不擠人。 */
    public static final double FOLLOW_START_DIST = 4.0;
    /** 距跟隨目標 >32 格改安全傳送追上（落點檢查通過才傳，否則導航追）。 */
    public static final double TELEPORT_DIST = 32.0;
    /** 孤兒馬寬限：join 後主人這麼久還找不到才掃除（等同區塊 NPC 一起載入）。 */
    public static final long ORPHAN_GRACE_TICKS = 100; // 5 秒

    public enum Action { STAY, FOLLOW, TELEPORT, DISMOUNT }

    /** 自動下馬：戰鬥（有活著的攻擊目標）／睡覺（含作息睡覺時段）／下水，任一成立就下。 */
    public static boolean shouldDismount(boolean inCombat, boolean sleeping, boolean inWater) {
        return inCombat || sleeping || inWater;
    }

    /** 上馬前檢查：戰鬥/睡覺/下水/臨時 NPC（不存檔者）不給上馬。 */
    public static boolean canRide(boolean inCombat, boolean sleeping, boolean inWater,
                                  boolean ephemeral) {
        return !ephemeral && !shouldDismount(inCombat, sleeping, inWater);
    }

    /**
     * 每輪跟隨決策。優先序：下馬條件 > 傳送（>32 且防摔檢查全過）> 導航（>4）> 待命。
     * canTeleport 由平台層以 HireGuardPolicy.canTeleportCatchUp 算好傳入；
     * >32 但不能安全傳送時退回 FOLLOW 導航追，不硬傳。
     * dist 非有限值（NaN/無限，目標座標異常）視同待命，不亂跑不亂傳。
     */
    public static Action decide(double dist, boolean inCombat, boolean sleeping,
                                boolean inWater, boolean canTeleport) {
        if (shouldDismount(inCombat, sleeping, inWater)) return Action.DISMOUNT;
        if (!Double.isFinite(dist) || dist <= FOLLOW_START_DIST) return Action.STAY;
        if (dist > TELEPORT_DIST && canTeleport) return Action.TELEPORT;
        return Action.FOLLOW;
    }

    /** 導航速度倍率：越遠跑越快（馬基礎速度由平台層設定，這裡只給倍率）。 */
    public static double followSpeed(double dist) {
        if (!Double.isFinite(dist) || dist <= 6.0) return 1.0;
        if (dist <= 12.0) return 1.15;
        return 1.35;
    }

    /**
     * 孤兒馬掃除判定：沒有騎手、主人（NPC）不在同維度已載入狀態
     * （死亡/移除/跨維度離開/區塊卸載都算），且自首次發現無主起已
     * 超過寬限期，才掃除。主人還在同維度或寬限期內都不掃，
     * 避免區塊載入順序誤殺；主人跨維度離開後馬不留在原地當野馬。
     */
    public static boolean shouldSweepOrphan(boolean hasRider, boolean ownerFound,
                                            long ticksSinceFirstSeenOrphan) {
        return !hasRider && !ownerFound
                && ticksSinceFirstSeenOrphan >= ORPHAN_GRACE_TICKS;
    }
}
