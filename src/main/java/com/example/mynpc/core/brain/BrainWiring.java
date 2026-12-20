package com.example.mynpc.core.brain;

import com.example.mynpc.core.NpcStateMachine.PrimaryState;

/** Phase3 3A 適配層：真實體欄位→Brain Profile/Snapshot，純 Java 可測。 */
public final class BrainWiring {
    private BrainWiring() {}

    public static NpcBrain.Archetype archetype(boolean nightWatch, boolean hired, boolean ephemeral) {
        if (nightWatch) return NpcBrain.Archetype.NIGHT_WATCH;
        if (hired) return NpcBrain.Archetype.HIRED;
        if (ephemeral) return NpcBrain.Archetype.FREE;
        return NpcBrain.Archetype.SCHEDULED;
    }

    /** MC dayTime 0=06:00，1000 tick=1 小時。 */
    public static int hourOfDayTime(long dayTime) {
        return (int) Math.floorMod(6 + Math.floorDiv(Math.floorMod(dayTime, 24000L), 1000L), 24L);
    }

    public static NpcBrain.Profile profile(String id, boolean nightWatch, boolean hired,
            boolean ephemeral, int workStartTick, int workEndTick, int sleepStartTick,
            boolean seeksBed, int slotPriority) {
        return new NpcBrain.Profile(id == null || id.isBlank() ? "npc" : id,
                archetype(nightWatch, hired, ephemeral),
                hourOfDayTime(workStartTick), hourOfDayTime(workEndTick),
                sleepStartTick < 0 ? -1 : hourOfDayTime(sleepStartTick),
                seeksBed && !nightWatch, slotPriority);
    }

    public static NpcBrain.Snapshot snapshot(long tick, long dayTime, boolean alive,
            boolean crisis, boolean interacting, boolean hasRoute, boolean atSpot,
            boolean inBed, boolean playerNear) {
        return new NpcBrain.Snapshot(tick, hourOfDayTime(dayTime), alive, crisis,
                interacting, hasRoute, atSpot, inBed, playerNear, false);
    }

    public static NpcBrain.ActionPhase phaseOf(PrimaryState state, boolean atSpot, boolean inBed) {
        if (inBed || state == PrimaryState.SLEEPING || state == PrimaryState.DEAD)
            return NpcBrain.ActionPhase.RESTING;
        if (state == PrimaryState.INTERACTING || state == PrimaryState.CRISIS)
            return NpcBrain.ActionPhase.ACTING;
        return atSpot ? NpcBrain.ActionPhase.AT_SPOT : NpcBrain.ActionPhase.MOVING;
    }

    public static boolean canDo(NpcBrain brain, PrimaryState state, boolean atSpot,
            boolean inBed, NpcBrain.Act act, long tick) {
        return brain.canDoNow(state, phaseOf(state, atSpot, inBed), act, tick);
    }
}
