package com.example.mynpc.core;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;

/** 組長硬阻斷補證：sleepStart 埋點 / Scale2/3/4 / 招手歸零 / jar 衛生。 */
class HardBlockerEvidenceTest {
    @Test void sleepStartInstrumentationPresent() throws Exception {
        String npc = Files.readString(Path.of("src/main/java/com/example/mynpc/platform/entity/CustomNpc.java"));
        assertTrue(npc.contains("sleepStartTod = Math.floorMod(dayTimeOf(sl), 24000L)"));
        assertTrue(npc.contains("sleepStableTicks()"));
        String diag = Files.readString(Path.of("src/main/java/com/example/mynpc/platform/entity/NightDiag.java"));
        assertTrue(diag.contains("sleepStartTod=") && diag.contains("sleepStableTicks="));
    }
    @Test void scale234MenuNoOverlap() {
        // GUI Scale2=540 Scale3=360 Scale4=270（1080p基準高）
        for (int h : new int[]{540, 360, 270}) for (int rows : new int[]{5, 9}) {
            var l = MenuLayout.compute(h, rows);
            assertTrue(l.panelTop() >= 4 && l.panelTop() + l.panelH() <= h - 4, "h=" + h);
            for (int i = 1; i < rows; i++)
                assertTrue(l.rowY(i, 0) >= l.rowY(i - 1, 0) + l.rowH(), "overlap h=" + h + " i=" + i);
        }
    }
    @Test void waveWindowResetsToZero() {
        int on = 0;
        for (long t = 0; t < PlaceModel.GESTURE_CYCLE_TICKS; t++)
            if (PlaceModel.workGestureActive("OWNER", true, true, false, t, 0)) on++;
        assertEquals(PlaceModel.GESTURE_WINDOW_TICKS, on);
        // 窗口後必歸零（不持續招手）、夜哨永遠零、忙碌零
        for (long t = PlaceModel.GESTURE_WINDOW_TICKS; t < PlaceModel.GESTURE_CYCLE_TICKS; t++)
            assertFalse(PlaceModel.workGestureActive("OWNER", true, true, false, t, 0), "t=" + t);
        for (long t = 0; t < 960; t++) {
            assertFalse(PlaceModel.workGestureActive("NIGHT_WATCH", true, true, false, t, 0));
            assertFalse(PlaceModel.workGestureActive("OWNER", true, true, true, t, 0));
        }
    }
    @Test void jarExcludesTestHarness() throws Exception {
        String build = Files.readString(Path.of("build.gradle"));
        assertTrue(build.contains("exclude 'com/example/mynpc/platform/test/**'"));
        String cmd = Files.readString(Path.of("src/main/java/com/example/mynpc/platform/command/ModCommands.java"));
        assertFalse(cmd.contains("platform.test.PhysicalDayTest.run"), "不得直呼測試類（jar 缺席會 crash）");
        assertTrue(cmd.contains("physical=skipped-not-in-release-jar"));
    }
}
