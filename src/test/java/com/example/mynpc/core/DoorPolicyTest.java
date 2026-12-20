package com.example.mynpc.core;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DoorPolicyTest {
    @Test void claimsOnlyNearDoor() {
        assertTrue(DoorPolicy.shouldClaim(0.5));
        assertTrue(DoorPolicy.shouldClaim(3.25));
        assertFalse(DoorPolicy.shouldClaim(3.26));
    }

    @Test void holderReleasesOnlyAfterCrossingAndClearing() {
        // 還在接近側（未過門）：慢走逾 20/160 tick 都不放行對向者擠門
        assertFalse(DoorPolicy.shouldRelease(3.0, false, false, 20, false));
        assertFalse(DoorPolicy.shouldRelease(2.5, false, false, 160, false));
        // 在門檻內：時間再久也不放行（放了對向者會擠進同一格）
        assertFalse(DoorPolicy.shouldRelease(0.5, false, false, 1000, true));
        assertFalse(DoorPolicy.shouldRelease(1.2, false, false, 40, true));
        // 過門且清出門檻才釋放
        assertTrue(DoorPolicy.shouldRelease(2.2, false, false, 20, true));
        // 睡著/導航結束（到達或放棄）立刻放，不扣住門
        assertTrue(DoorPolicy.shouldRelease(0.5, false, true, 1, false));
        assertTrue(DoorPolicy.shouldRelease(0.5, true, false, 1, false));
        // 接近側卡逾 400 tick 視為放棄接近，防死鎖
        assertTrue(DoorPolicy.shouldRelease(2.5, false, false, 400, false));
    }

    @Test void crossedThresholdNeedsDestSide() {
        assertTrue(DoorPolicy.crossedThreshold(-0.4, -3.0));
        assertTrue(DoorPolicy.crossedThreshold(2.0, 3.0));
        assertFalse(DoorPolicy.crossedThreshold(0.4, -3.0));
        assertFalse(DoorPolicy.crossedThreshold(-0.2, -3.0));
        assertTrue(DoorPolicy.crossedThreshold(0.1, 0.0));
        assertFalse(DoorPolicy.crossedThreshold(1.0, 0.0));
    }

    @Test void yieldCellMustStayOnWaiterSideAndClearDoor() {
        assertTrue(DoorPolicy.yieldScore(-1.5, -2.4, 2.5, 1.4, 1.8) < 10);
        assertEquals(Double.MAX_VALUE,
                DoorPolicy.yieldScore(-1.5, 2.4, 2.5, 1.4, 1.8));
        assertEquals(Double.MAX_VALUE,
                DoorPolicy.yieldScore(-1.5, -1.0, 1.0, 0.5, 0.5));
        // 門軸線正前方（lateral=0）是擋出口，不是讓路
        assertEquals(Double.MAX_VALUE,
                DoorPolicy.yieldScore(-3.0, -2.45, 2.45, 0.55, 0.0));
        assertEquals(Double.MAX_VALUE,
                DoorPolicy.yieldScore(-3.0, -2.45, 2.6, 0.8, 0.9));
        // 讓路格不得退到領租約範圍外（退太遠會被踢出佇列重擠）
        assertEquals(Double.MAX_VALUE,
                DoorPolicy.yieldScore(-1.5, -3.4, 3.6, 2.0, 1.5));
        // 領租約範圍內一律讓路，不在出口走廊正中站著
        assertTrue(DoorPolicy.needsYield(1.0));
        assertTrue(DoorPolicy.needsYield(3.25));
        assertFalse(DoorPolicy.needsYield(3.26));
    }

    @Test void doorQueueIsFifoAndPromotesWaiter() {
        ResourceLeases leases = new ResourceLeases();
        assertTrue(leases.claim(ResourceLeases.Kind.DOOR, "d", "a", 0, 100, 0).granted());
        assertEquals(ResourceLeases.Outcome.QUEUED,
                leases.claim(ResourceLeases.Kind.DOOR, "d", "b", 1, 100, 0).outcome());
        assertEquals("b", leases.release(ResourceLeases.Kind.DOOR, "d", "a", 2, 100).nextHolder());
        assertEquals("b", leases.ownerOf(ResourceLeases.Kind.DOOR, "d").orElseThrow());
    }

    @Test void bidirectionalQueueSecondArrivalWaitsEitherDirection() {
        // 雙向對穿：先到者（不分進出方向）持門，後到者排隊，釋放遞補
        for (String[] order : new String[][]{{"in", "out"}, {"out", "in"}}) {
            ResourceLeases leases = new ResourceLeases();
            assertTrue(leases.claim(ResourceLeases.Kind.DOOR, "d", order[0], 0, 100, 0).granted());
            assertEquals(ResourceLeases.Outcome.QUEUED,
                    leases.claim(ResourceLeases.Kind.DOOR, "d", order[1], 1, 100, 0).outcome());
            assertEquals(order[1],
                    leases.release(ResourceLeases.Kind.DOOR, "d", order[0], 2, 100).nextHolder());
        }
    }
}
