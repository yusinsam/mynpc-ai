package com.example.mynpc.core.brain;

import static org.junit.jupiter.api.Assertions.*;
import com.example.mynpc.core.NpcStateMachine.PrimaryState;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/** Phase3 3A-3D 紅燈先行：接線前必紅，接線後守門。 */
class Phase3WiringRedTest {
    @Test void checkpoint3AAdapterMapping() {
        assertEquals(NpcBrain.Archetype.NIGHT_WATCH, BrainWiring.archetype(true, false, false));
        assertEquals(NpcBrain.Archetype.HIRED, BrainWiring.archetype(false, true, false));
        assertEquals(NpcBrain.Archetype.FREE, BrainWiring.archetype(false, false, true));
        assertEquals(NpcBrain.Archetype.SCHEDULED, BrainWiring.archetype(false, false, false));
        assertEquals(6, BrainWiring.hourOfDayTime(0));
        assertEquals(18, BrainWiring.hourOfDayTime(12000));
        assertEquals(6, BrainWiring.hourOfDayTime(24000));
        var p = BrainWiring.profile("老王", false, false, false, 0, 11000, 13000, true, 3);
        assertEquals(6, p.workStartHour());
        assertEquals(19, p.sleepStartHour());
        var s = BrainWiring.snapshot(100, 1000, true, false, false, false, true, false, true);
        assertEquals(7, s.hour());
        assertTrue(s.atSpot());
    }

    @Test void checkpoint3BMoveSingleEntry() throws Exception {
        String src = Files.readString(Path.of(
            "src/main/java/com/example/mynpc/platform/entity/CustomNpc.java"));
        long direct = src.lines().filter(l -> l.contains("getNavigation().moveTo")).count();
        assertTrue(src.contains("brainMoveTo"), "3B 移動單一入口未接");
        assertTrue(direct <= 2, "3B 直接 moveTo 只能留在 brainMoveTo 內，實際=" + direct);
    }

    @Test void checkpoint3CWaveAndActionGateWired() throws Exception {
        String src = Files.readString(Path.of(
            "src/main/java/com/example/mynpc/platform/entity/CustomNpc.java"));
        assertTrue(src.contains("brainCanDo"), "3C 動作閘門未接真行為");
        assertTrue(src.contains("brainTick"), "3C Brain tick 未接");
        var brain = new NpcBrain(BrainWiring.profile("阿強", true, false, false, 12000, 0, -1, false, 1));
        assertFalse(BrainWiring.canDo(brain, PrimaryState.GUARD_POST, true, false,
            NpcBrain.Act.WAVE, 0));
    }

    @Test void checkpoint3DDiagnosticExposed() throws Exception {
        String src = Files.readString(Path.of(
            "src/main/java/com/example/mynpc/platform/entity/CustomNpc.java"));
        assertTrue(src.contains("brainDecisionSummary"), "3D 診斷未暴露");
        assertTrue(Files.exists(Path.of("docs/arch/PHASE3-CHECKPOINTS.md")), "3D checkpoint 文件缺");
    }
}
