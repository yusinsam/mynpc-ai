package com.example.mynpc.core;

/** alpha6.4 門口排隊純策略：近門才領租約、過門才釋放、排隊者同側讓路。
 *  alpha6.6 DOOR_DIAG 鎖根因修三處：讓路格必須離開門軸線（舊評分會選
 *  門正前方 2.45 格，雙向時正好擋住持有者出口）；持有者未過門檻不得
 *  只因持有逾 20 tick 就釋放（慢走/開門中會放行對向者一起擠門）；
 *  排隊者在領租約範圍內一律讓路，不在出口走廊正中站著等。 */
public final class DoorPolicy {
    public static final double CLAIM_RANGE = 3.25D;
    public static final double RELEASE_RANGE = 2.05D;
    public static final double YIELD_TRIGGER_RANGE = CLAIM_RANGE;
    /** 讓路格至少偏離門軸線 1 格，否則只是排在門口正前方擋路。 */
    public static final double YIELD_MIN_LATERAL = 1.0D;
    private DoorPolicy() {}

    public static boolean shouldClaim(double distanceToDoor) {
        return distanceToDoor <= CLAIM_RANGE;
    }

    /** 已穿過門檻到目的地側（side 為沿門朝向軸的帶號距離）。 */
    public static boolean crossedThreshold(double currentSide, double destSide) {
        if (Math.abs(destSide) < 0.35D) return Math.abs(currentSide) < 0.35D;
        return currentSide * destSide > 0.0D && Math.abs(currentSide) >= 0.35D;
    }

    /**
     * 釋放租約：睡著或導航已結束（到達/放棄）立刻放；其餘必須真的
     * 過門且清出門檻 2.05 格。持有逾 400 tick 仍在門檻外接近側才
     * 視為放棄接近（防死鎖），在門檻內絕不因時間放行對向者擠入。
     */
    public static boolean shouldRelease(double distanceToDoor, boolean navDone,
                                        boolean sleeping, long heldTicks,
                                        boolean crossed) {
        if (sleeping || navDone) return true;
        return distanceToDoor > RELEASE_RANGE && (crossed || heldTicks >= 400);
    }

    public static boolean needsYield(double distanceToDoor) {
        return distanceToDoor <= YIELD_TRIGGER_RANGE;
    }

    /** 讓路格評分（越小越好）：同側、離門 2~3 格、橫移離開門軸線、少走冤枉路。 */
    public static double yieldScore(double npcSide, double candidateSide,
                                    double candidateDoorDistance, double npcCandidateDistance,
                                    double lateralDistance) {
        return yieldScore(npcSide, candidateSide, candidateDoorDistance, npcCandidateDistance,
                lateralDistance, BehaviorProfile.DoorYield.NORMAL);
    }

    /** 性格只改評分權重（客氣的人讓得遠、蠻橫的人只挪一步），能不能站的硬條件人人相同。 */
    public static double yieldScore(double npcSide, double candidateSide,
                                    double candidateDoorDistance, double npcCandidateDistance,
                                    double lateralDistance, BehaviorProfile.DoorYield yield) {
        double ideal = switch (yield) { case LOW -> 2.0D; case NORMAL -> 2.45D; case HIGH -> 2.9D; };
        double walk = switch (yield) { case LOW -> 1.4D; case NORMAL -> 1.0D; case HIGH -> 0.7D; };
        if (npcSide * candidateSide <= 0.15D) return Double.MAX_VALUE;
        if (candidateDoorDistance < 1.65D || candidateDoorDistance > CLAIM_RANGE) {
            return Double.MAX_VALUE;
        }
        if (lateralDistance < YIELD_MIN_LATERAL) return Double.MAX_VALUE;
        return Math.abs(candidateDoorDistance - ideal) * 2.0D
                + npcCandidateDistance * walk - Math.min(lateralDistance, 2.0D) * 0.45D;
    }
}
