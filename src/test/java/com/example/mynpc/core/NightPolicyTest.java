package com.example.mynpc.core;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** alpha6.1 半夜五條斷言（真人存檔：米米整晚逃怪、凱夜班不打怪）。 */
class NightPolicyTest {
    @Test void sleepPhaseFleeGoesHomeNotAway() {
        assertEquals(NightPolicy.FleeDest.HOME, NightPolicy.fleeDest(true, true));
        assertEquals(NightPolicy.FleeDest.AWAY, NightPolicy.fleeDest(true, false));
        assertEquals(NightPolicy.FleeDest.AWAY, NightPolicy.fleeDest(false, true));
    }
    @Test void monsterFleeUsesRealDistance() {
        assertTrue(NightPolicy.monsterFleeTriggers(7.9));
        assertFalse(NightPolicy.monsterFleeTriggers(11.6)); // 舊版盒膨脹誤觸發距離
    }
    @Test void nightShiftFighterGuardsAtNight() {
        assertTrue(NightPolicy.nightGuardActive(true, false, true, 18000));
        assertFalse(NightPolicy.nightGuardActive(true, false, true, 6000));
        assertFalse(NightPolicy.nightGuardActive(false, false, true, 18000));
        assertFalse(NightPolicy.nightGuardActive(true, true, true, 18000));
        assertFalse(NightPolicy.nightGuardActive(true, false, false, 18000));
    }
    @Test void assignedNightWatchFightsRegardlessOfTag() {
        assertTrue(NightPolicy.nightWatchDuty(true, true, false));
        assertFalse(NightPolicy.nightWatchDuty(true, false, false));
        assertFalse(NightPolicy.nightWatchDuty(true, true, true));
    }
    @Test void midnightIsNightGuardWindow() {
        assertTrue(NightPolicy.nightGuardActive(true, false, true, 24000 + 18000));
        assertFalse(NightPolicy.nightGuardActive(true, false, true, 12999));
    }
}
