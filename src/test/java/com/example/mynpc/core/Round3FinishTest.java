package com.example.mynpc.core;

import com.example.mynpc.platform.config.EconomyPreset;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** 第三輪補完的半成品：隔離模式還原、任務專屬台詞。 */
class Round3FinishTest {
    @Test
    void leavingIsolationRestoresOnlyWhatWasOn() {
        Set<String> off = Set.of("magic", "schedule"); // 玩家原本就關掉的
        Set<String> before = IsolatePolicy.remember(r -> !off.contains(r));
        assertFalse(IsolatePolicy.isolated().get("gossip"));
        assertTrue(IsolatePolicy.isolated().get("schedule"));
        var after = IsolatePolicy.restored(before);
        assertTrue(after.get("gossip"));
        assertFalse(after.get("magic"));
        assertFalse(after.get("schedule"));
        assertEquals(IsolatePolicy.isolated().keySet(), after.keySet());
    }

    @Test
    void questLinesAreOptionalAndBounded() {
        var item = new EconomyPreset.ItemDef("minecraft:coal", 1);
        var plain = new EconomyPreset.QuestDef("a", item, item, 1, 1, "t").clamped();
        assertEquals("", plain.offerLine());
        assertEquals("", plain.completeLine());
        var full = new EconomyPreset.QuestDef("a", item, item, 1, 1, "t", "", "", " 幫我 ", "謝".repeat(500)).clamped();
        assertEquals("幫我", full.offerLine());
        assertEquals(120, full.completeLine().length());
    }
}
