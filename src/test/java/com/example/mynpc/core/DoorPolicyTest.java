package com.example.mynpc.core;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DoorPolicyTest {
    @Test void claimsOnlyNearDoor() {
        assertTrue(DoorPolicy.shouldClaim(0.5));
        assertTrue(DoorPolicy.shouldClaim(3.25));
        assertFalse(DoorPolicy.shouldClaim(3.26));
    }

    @Test void holderReleasesOnlyAfterClearingThreshold() {
        assertFalse(DoorPolicy.shouldRelease(1.2, false, false, 40));
        assertTrue(DoorPolicy.shouldRelease(2.2, false, false, 20));
        assertTrue(DoorPolicy.shouldRelease(0.5, false, true, 1));
        assertTrue(DoorPolicy.shouldRelease(0.5, false, false, 160));
    }

    @Test void yieldCellMustStayOnWaiterSideAndClearDoor() {
        assertTrue(DoorPolicy.yieldScore(-1.5, -2.4, 2.5, 1.4, 1.8) < 10);
        assertEquals(Double.MAX_VALUE,
                DoorPolicy.yieldScore(-1.5, 2.4, 2.5, 1.4, 1.8));
        assertEquals(Double.MAX_VALUE,
                DoorPolicy.yieldScore(-1.5, -1.0, 1.0, 0.5, 0.5));
        assertTrue(DoorPolicy.needsYield(1.0));
        assertFalse(DoorPolicy.needsYield(3.0));
    }

    @Test void doorQueueIsFifoAndPromotesWaiter() {
        ResourceLeases leases = new ResourceLeases();
        assertTrue(leases.claim(ResourceLeases.Kind.DOOR, "d", "a", 0, 100, 0).granted());
        assertEquals(ResourceLeases.Outcome.QUEUED,
                leases.claim(ResourceLeases.Kind.DOOR, "d", "b", 1, 100, 0).outcome());
        assertEquals("b", leases.release(ResourceLeases.Kind.DOOR, "d", "a", 2, 100).nextHolder());
        assertEquals("b", leases.ownerOf(ResourceLeases.Kind.DOOR, "d").orElseThrow());
    }
}
