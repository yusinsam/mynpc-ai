package com.example.mynpc.core;

/** alpha6.4 門口排隊純策略：近門才領租約、過門才釋放、排隊者同側讓路。 */
public final class DoorPolicy {
    public static final double CLAIM_RANGE = 3.25D;
    public static final double RELEASE_RANGE = 2.05D;
    public static final double YIELD_TRIGGER_RANGE = 2.75D;
    private DoorPolicy() {}

    public static boolean shouldClaim(double distanceToDoor) {
        return distanceToDoor <= CLAIM_RANGE;
    }

    public static boolean shouldRelease(double distanceToDoor, boolean navDone,
                                        boolean sleeping, long heldTicks) {
        return sleeping || heldTicks >= 160 || (distanceToDoor > RELEASE_RANGE
                && (navDone || heldTicks >= 20));
    }

    public static boolean needsYield(double distanceToDoor) {
        return distanceToDoor <= YIELD_TRIGGER_RANGE;
    }

    /** 讓路格評分（越小越好）：同側、離門 2~3 格、橫移明顯、少走冤枉路。 */
    public static double yieldScore(double npcSide, double candidateSide,
                                    double candidateDoorDistance, double npcCandidateDistance,
                                    double lateralDistance) {
        if (npcSide * candidateSide <= 0.15D) return Double.MAX_VALUE;
        if (candidateDoorDistance < 1.65D || candidateDoorDistance > 3.6D) {
            return Double.MAX_VALUE;
        }
        return Math.abs(candidateDoorDistance - 2.45D) * 2.0D
                + npcCandidateDistance - Math.min(lateralDistance, 2.0D) * 0.45D;
    }
}
