package com.example.mynpc.core.brain;

import static org.junit.jupiter.api.Assertions.*;
import com.example.mynpc.core.NpcStateMachine.PrimaryState;
import org.junit.jupiter.api.Test;

/** N1 底層邏輯：決策核心／單點閘門／epoch／睡眠週期。 */
class BrainGateTest {
    private static NpcBrain owner() {
        return new NpcBrain(new NpcBrain.Profile("老王", NpcBrain.Archetype.SCHEDULED, 6, 18, 22, true, 3));
    }
    private static NpcBrain watch() {
        return new NpcBrain(new NpcBrain.Profile("阿強", NpcBrain.Archetype.NIGHT_WATCH, 18, 6, -1, false, 1));
    }
    private static NpcBrain.Snapshot snap(long tick, int hour, boolean atSpot, boolean inBed, boolean playerNear) {
        return new NpcBrain.Snapshot(tick, hour, true, false, false, false, atSpot, inBed, playerNear, false);
    }

    @Test void waveGateNightWatchNever() {
        var w = watch();
        assertFalse(w.canDoNow(PrimaryState.GUARD_POST, NpcBrain.ActionPhase.AT_SPOT, NpcBrain.Act.WAVE, 0));
        assertEquals("NIGHT_WATCH_NO_WAVE",
                w.blockCode(PrimaryState.GUARD_POST, NpcBrain.ActionPhase.AT_SPOT, NpcBrain.Act.WAVE, 0));
        assertFalse(w.canDoNow(PrimaryState.GUARD_POST, NpcBrain.ActionPhase.AT_SPOT, NpcBrain.Act.SLEEP, 0));
    }

    @Test void waveGateRequiresAtSpotAndCooldown() {
        var o = owner();
        assertFalse(o.canDoNow(PrimaryState.WORK, NpcBrain.ActionPhase.MOVING, NpcBrain.Act.WAVE, 0));
        assertEquals("NOT_AT_SPOT", o.blockCode(PrimaryState.WORK, NpcBrain.ActionPhase.MOVING, NpcBrain.Act.WAVE, 0));
        var d1 = o.decide(snap(1000, 10, true, false, true));
        assertEquals(NpcBrain.IntentKind.WAVE, d1.intents().get(0).kind());
        // decide 已吃掉 WAVE 冷卻：pose 層若再查 canDoNow(WAVE) 會恆 false（玩家≤6格招手被自己擋），pose 只准用 workGestureActive 週期
        assertFalse(o.canDoNow(PrimaryState.WORK, NpcBrain.ActionPhase.AT_SPOT, NpcBrain.Act.WAVE, 1000));
        var d2 = o.decide(snap(1100, 10, true, false, true)); // 冷卻內不連招
        assertNotEquals(NpcBrain.IntentKind.WAVE, d2.intents().get(0).kind());
        var d3 = o.decide(snap(1500, 10, true, false, true)); // 480 tick 後可再招
        assertEquals(NpcBrain.IntentKind.WAVE, d3.intents().get(0).kind());
    }

    @Test void standPriorityBeforeTrade() {
        var o = owner();
        var moving = o.decide(snap(0, 10, false, false, true));
        assertEquals(PrimaryState.WORK, moving.state());
        assertEquals(NpcBrain.ActionPhase.MOVING, moving.phase());
        assertEquals(NpcBrain.IntentKind.GO_STAND, moving.intents().get(0).kind());
        assertFalse(o.canDoNow(PrimaryState.WORK, NpcBrain.ActionPhase.MOVING, NpcBrain.Act.TRADE, 0));
    }

    @Test void sleepCycleIncrementsEachNight() {
        var o = owner();
        o.decide(snap(0, 10, true, false, false));
        long c1 = o.decide(snap(100, 23, false, false, false)).sleepCycleId();
        o.decide(snap(200, 8, true, false, false));
        long c2 = o.decide(snap(300, 23, false, false, false)).sleepCycleId();
        assertEquals(c1 + 1, c2, "新一晚 sleepCycleId 必須遞增（找床退避重置邊界）");
    }

    @Test void manualIntentEpochAndSleepBlock() {
        var o = owner();
        o.enqueueManual(NpcBrain.IntentKind.TRADE_READY, "");
        var d = o.decide(snap(0, 23, false, true, false)); // 睡著：人工指令被擋有原因碼
        assertTrue(d.blocked());
        assertTrue(d.blockedReasonCode().contains("SLEEPING"));
        o.enqueueManual(NpcBrain.IntentKind.GO_STAND, "x");
        long e = o.epoch();
        var d2 = o.decide(snap(100, 10, false, false, false));
        assertEquals(e, d2.intents().get(0).epoch());
    }

    @Test void blockedPathHasReasonCode() {
        var o = owner();
        var d = o.decide(new NpcBrain.Snapshot(0, 10, true, false, false, false, false, false, false, true));
        assertEquals(NpcBrain.ActionPhase.BLOCKED, d.phase());
        assertEquals("PATH_BLOCKED", d.blockedReasonCode());
    }
}
