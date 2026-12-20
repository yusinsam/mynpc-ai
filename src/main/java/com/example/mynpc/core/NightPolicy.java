package com.example.mynpc.core;

/** alpha6.1 半夜行為政策（真人存檔診斷後單批修，純 Java 可單測）。
 * 真兇：怕怪後退每 10 tick 蓋掉睡覺導航、怪在 8 格外（盒膨脹）也觸發，
 * NPC 整晚逃怪到不了床；夜班戰鬥職業（凱）不在索敵白名單，夜哨又被
 * canFight 二次擋下，晚上看著怪不打。 */
public final class NightPolicy {
    private NightPolicy() {}

    public enum FleeDest { HOME, AWAY, NONE }

    /** 睡覺時段怕怪：往家/床錨點跑（像村民回家），不隨機遠離把自己帶離床；
     * 沒錨點才遠離。非睡覺時段照舊遠離。 */
    public static FleeDest fleeDest(boolean sleepPhase, boolean hasHomeAnchor) {
        if (!sleepPhase) return FleeDest.AWAY;
        return hasHomeAnchor ? FleeDest.HOME : FleeDest.AWAY;
    }

    /** 怕怪觸發用真實距離（不是 bounding box 膨脹對角，舊版 11 格也觸發）。 */
    public static final double MONSTER_FLEE_RANGE = 8.0D;
    public static boolean monsterFleeTriggers(double dist) {
        return dist <= MONSTER_FLEE_RANGE;
    }

    /** 夜班守衛：能打、沒被僱傭、工作時段且已入夜（13000+）就主動打哨點周邊怪。
     * 不限夜哨職位——守夜作息的雇傭兵/守衛同樣守夜。 */
    public static boolean nightGuardActive(boolean canFight, boolean hired,
                                           boolean workPhase, long dayTime) {
        long t = Math.floorMod(dayTime, 24000L);
        return canFight && !hired && workPhase && t >= Depth.NIGHT_WATCH_START;
    }

    /** 已被派成夜哨者站崗就打，不再被 canFight 二次擋（資格在派工時已驗，
     * 舊存檔/改職業後也不該整晚站著看）。 */
    public static boolean nightWatchDuty(boolean nightWatch, boolean workPhase, boolean hired) {
        return nightWatch && workPhase && !hired;
    }
}
