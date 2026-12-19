package com.example.mynpc.core;

import java.util.List;

/**
 * Slice3 隨機事件純政策（零 Minecraft import，L1 可測）。
 * 紅線：零方塊放置/破壞、臨時 NPC 不存檔不進名冊、零 LLM 結構化選項、
 * 冷卻防打擾、獎勵每日上限防刷。平台層只負責找點/生成/演出。
 */
public final class EncounterPolicy {
    private EncounterPolicy() {}

    public enum Context { CITY, WILDERNESS, BLOCKED }
    public enum Skeleton { AMBUSH_RESCUE, ASK_OR_TRADE, DISPUTE }
    public enum Phase { ACTING, ENGAGED, RESOLVING, DEPARTING, DONE }

    /** 單玩家全域冷卻 12 分鐘（組長規格 10–20 分鐘取中）。 */
    public static final long PLAYER_COOLDOWN_TICKS = 12L * 60 * 20;
    /** 同類事件冷卻 30 分鐘，防重複感。 */
    public static final long SAME_TYPE_COOLDOWN_TICKS = 30L * 60 * 20;
    /** 全服同時上限。 */
    public static final int MAX_ACTIVE_SERVER = 3;
    /** 48 格內已有事件不重複觸發（組隊去重）。 */
    public static final double DEDUPE_RADIUS = 48.0;
    /** 臨時 NPC 總存活上限 6 分鐘，逾時離場回收。 */
    public static final long MAX_LIFETIME_TICKS = 6L * 60 * 20;
    /** 玩家遠離超過此距離持續一段時間就回收。 */
    public static final double FAR_DESPAWN_DIST = 72.0;
    public static final long FAR_DESPAWN_TICKS = 15L * 20;
    /** 離場走到距玩家超過此距離才移除（無痕，不在眼前消失）。 */
    public static final double DEPART_REMOVE_DIST = 44.0;
    public static final long DEPART_TIMEOUT_TICKS = 45L * 20;
    /** 復活後保護期。 */
    public static final long RESPAWN_PROTECT_TICKS = 10L * 60 * 20;
    /** 每人每日有獎勵事件上限＋綠寶石總量上限。 */
    public static final int DAILY_REWARDED_EVENTS = 3;
    public static final int DAILY_EMERALD_CAP = 12;

    /** 城內=場所附近街道（生成點在禁刷場所外）；野外=遠離場所；地底/禁刷區=BLOCKED。 */
    public static Context context(double distToNearestPlace, boolean insideNoRandomPlace,
                                  boolean underground, boolean nearSpawnOrBed) {
        if (insideNoRandomPlace || underground || nearSpawnOrBed) return Context.BLOCKED;
        if (distToNearestPlace <= 56.0) return Context.CITY;
        return Context.WILDERNESS;
    }

    /** 生成距離帶：城內近一點看得到演出，野外遠一點不突兀。 */
    public static boolean spawnDistOk(Context ctx, double dist) {
        return switch (ctx) {
            case CITY -> dist >= 14.0 && dist <= 28.0;
            case WILDERNESS -> dist >= 26.0 && dist <= 46.0;
            case BLOCKED -> false;
        };
    }

    /** 腳印高低差上限 2 格（陡崖/屋頂邊不刷）。 */
    public static boolean footprintOk(int minGroundY, int maxGroundY) {
        return maxGroundY - minGroundY <= 2;
    }

    /** 玩家狀態守門輸入（平台層量測，政策層判定）。 */
    public record PlayerState(boolean alive, boolean spectator, boolean sleeping,
                              boolean guiOpen, boolean fastFlying, boolean idle,
                              boolean inCombat, boolean optedOut,
                              long ticksSinceRespawn, long ticksSinceLastEvent,
                              long ticksSinceSameType, int activeServer,
                              boolean eventNearby, boolean worldRuleOn) {}

    /** 回空字串=可觸發；否則回擋下原因（白話，log/指令顯示用）。 */
    public static String blockReason(PlayerState s) {
        if (!s.worldRuleOn()) return "世界法則已關閉隨機事件";
        if (s.optedOut()) return "你已關閉隨機事件（/mynpc encounter on 可重開）";
        if (!s.alive() || s.spectator()) return "玩家不在可觸發狀態";
        if (s.sleeping()) return "睡覺中不觸發";
        if (s.guiOpen()) return "開著介面不打擾";
        if (s.fastFlying()) return "高速飛行中不觸發";
        if (s.idle()) return "掛機中不觸發";
        if (s.inCombat()) return "戰鬥中不打擾";
        if (s.ticksSinceRespawn() < RESPAWN_PROTECT_TICKS) return "復活保護期內";
        if (s.ticksSinceLastEvent() < PLAYER_COOLDOWN_TICKS) return "冷卻中";
        if (s.ticksSinceSameType() < SAME_TYPE_COOLDOWN_TICKS) return "同類事件冷卻中";
        if (s.activeServer() >= MAX_ACTIVE_SERVER) return "全服事件已達上限";
        if (s.eventNearby()) return "附近已有事件進行中";
        return "";
    }

    /**
     * 依語境挑骨架：城內以爭執/問路交易為主，野外以伏擊求救/問路為主；
     * 最近兩場出現過的骨架降權（roll 落在被降權區間時順延下一種）。
     */
    public static Skeleton pickSkeleton(Context ctx, List<Skeleton> recent, double roll) {
        List<Skeleton> pool = ctx == Context.CITY
                ? List.of(Skeleton.DISPUTE, Skeleton.ASK_OR_TRADE, Skeleton.AMBUSH_RESCUE)
                : List.of(Skeleton.AMBUSH_RESCUE, Skeleton.ASK_OR_TRADE, Skeleton.DISPUTE);
        double r = Math.max(0.0, Math.min(0.999, roll));
        int idx = (int) (r * pool.size());
        for (int i = 0; i < pool.size(); i++) {
            Skeleton cand = pool.get((idx + i) % pool.size());
            boolean recentHit = recent != null && recent.stream().limit(2).anyMatch(cand::equals);
            if (!recentHit || i == pool.size() - 1) return cand;
        }
        return pool.get(0);
    }

    /** 生命週期推進（平台層每秒餵量測值）。 */
    public static Phase nextPhase(Phase cur, long ageTicks, double distToPlayer,
                                  long farTicks, boolean resolved, long departTicks) {
        if (cur == Phase.DONE) return Phase.DONE;
        if (cur == Phase.DEPARTING) {
            return (distToPlayer > DEPART_REMOVE_DIST || departTicks >= DEPART_TIMEOUT_TICKS)
                    ? Phase.DONE : Phase.DEPARTING;
        }
        if (resolved) return Phase.DEPARTING;
        if (ageTicks >= MAX_LIFETIME_TICKS) return Phase.DEPARTING;
        if (distToPlayer > FAR_DESPAWN_DIST && farTicks >= FAR_DESPAWN_TICKS) return Phase.DEPARTING;
        return distToPlayer <= 18.0 ? Phase.ENGAGED : Phase.ACTING;
    }

    /** 今日還能領多少綠寶石獎勵（防刷上限夾限）。 */
    public static int rewardEmeralds(int wanted, int alreadyToday, int rewardedEventsToday) {
        if (wanted <= 0 || rewardedEventsToday >= DAILY_REWARDED_EVENTS) return 0;
        return Math.max(0, Math.min(wanted, DAILY_EMERALD_CAP - Math.max(0, alreadyToday)));
    }

    /** 升格具名資格：事件已解決、對象是可邀請角色、操作者有 OP（防永久 NPC 濫生）。 */
    public static String promoteBlockReason(boolean resolved, boolean invitable, boolean isOp,
                                            boolean alreadyPromoted) {
        if (alreadyPromoted) return "他已經是具名居民了";
        if (!invitable) return "這個人不能邀請入城";
        if (!resolved) return "先把這場事件處理完再邀請";
        if (!isOp) return "邀請入城需要 OP 權限（單人請開作弊）";
        return "";
    }
}
