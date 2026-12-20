package com.example.mynpc.platform.entity;

import com.example.mynpc.core.NpcStateMachine;
import com.example.mynpc.core.brain.BrainWiring;
import com.example.mynpc.core.brain.NpcBrain;

/** Phase3 Brain接線適配器：CustomNpc只傳物理真值，決策/閘門/診斷在此（防上帝類增長）。 */
final class BrainAdapter {
    private NpcBrain brain;
    private NpcBrain.Decision lastDecision;

    private NpcBrain ensure(String name, boolean nightWatch, boolean hired, boolean ephemeral,
            int workStart, int workEnd, int sleepStart) {
        var want = BrainWiring.archetype(nightWatch, hired, ephemeral);
        if (brain == null || brain.profile().archetype() != want)
            brain = new NpcBrain(BrainWiring.profile(name, nightWatch, hired, ephemeral,
                    workStart, workEnd, sleepStart, !ephemeral, 1));
        return brain;
    }

    void tick(long now, long dayTime, String name, boolean nightWatch, boolean hired,
            boolean ephemeral, int workStart, int workEnd, int sleepStart, boolean alive,
            boolean crisis, boolean interacting, boolean hasRoute, boolean atSpot,
            boolean inBed, boolean playerNear) {
        lastDecision = ensure(name, nightWatch, hired, ephemeral, workStart, workEnd, sleepStart)
                .decide(BrainWiring.snapshot(now, dayTime, alive, crisis, interacting,
                        hasRoute, atSpot, inBed, playerNear));
    }

    boolean canDo(String name, boolean nightWatch, boolean hired, boolean ephemeral,
            int workStart, int workEnd, int sleepStart, NpcStateMachine.PrimaryState state,
            boolean atSpot, boolean inBed, NpcBrain.Act act, long now) {
        return BrainWiring.canDo(ensure(name, nightWatch, hired, ephemeral,
                workStart, workEnd, sleepStart), state, atSpot, inBed, act, now);
    }

    /** 4B: 尚未tick（daytest同步路徑）先對帳一次，診斷不再brain=pending。 */
    String summaryOrTick(long now, long dayTime, String name, boolean nightWatch, boolean hired,
            boolean ephemeral, int workStart, int workEnd, int sleepStart, boolean alive,
            boolean crisis, boolean interacting, boolean hasRoute, boolean atSpot,
            boolean inBed, boolean playerNear) {
        if (lastDecision == null) tick(now, dayTime, name, nightWatch, hired, ephemeral,
                workStart, workEnd, sleepStart, alive, crisis, interacting, hasRoute, atSpot, inBed, playerNear);
        return summary();
    }

    String summary() {
        if (lastDecision == null) return "brain=pending";
        var d = lastDecision;
        return "brain=" + d.state() + "/" + d.phase()
                + " intent=" + (d.intents().isEmpty() ? "none" : d.intents().get(0).kind())
                + " blocked=" + (d.blockedReasonCode().isEmpty() ? "none" : d.blockedReasonCode())
                + " sleepCycle=" + d.sleepCycleId();
    }

    /** 姿勢優先序：施法>舉盾>對話/瞌睡點頭>招手（招手已過Brain閘門）。 */
    static int pose(boolean casting, boolean shieldTarget, boolean nodding, boolean waving) {
        if (casting) return com.example.mynpc.core.OrgModel.Pose.CAST_TWO_HANDS.ordinal();
        if (shieldTarget) return 2;
        if (nodding) return 4;
        return waving ? 3 : 0;
    }

    static boolean illegal(NpcStateMachine.PrimaryState state, boolean nightWatch,
            boolean hired, boolean inBed, boolean trading, boolean hasTarget) {
        return NpcStateMachine.illegalObserved(state, nightWatch, hired, inBed, trading, hasTarget);
    }
}
