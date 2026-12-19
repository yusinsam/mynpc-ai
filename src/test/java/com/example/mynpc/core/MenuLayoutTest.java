package com.example.mynpc.core;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MenuLayoutTest {
    @Test void scale234AllRowsFitNoCut() {
        // Scale2 960x540 / Scale3 640x360 / Scale4 480x270，9 顆按鈕全放得下不捲
        for (int h : new int[]{540, 360, 270}) {
            var l = MenuLayout.compute(h, 9);
            assertTrue(l.panelTop() >= 4, "h=" + h);
            assertTrue(l.panelTop() + l.panelH() <= h - 4, "h=" + h);
            assertEquals(0, l.maxScroll(), "h=" + h);
            assertTrue(l.rowY(8, 0) + l.rowH() <= l.viewportBottom(), "h=" + h);
            assertTrue(l.rowY(0, 0) >= l.viewportTop(), "h=" + h);
        }
    }
    @Test void tinyWindowScrollsAndLastRowReachable() {
        for (int h : new int[]{220, 200, 180}) {
            var l = MenuLayout.compute(h, 9);
            assertTrue(l.panelTop() + l.panelH() <= h - 4, "h=" + h);
            // alpha1.9 先縮列高放得下就不捲；縮到下限仍放不下才捲
            if (h < 200) assertTrue(l.scrollable(), "h=" + h);
            // 捲到底：最後一列完整進可視區；捲回頂：第一列完整可見
            assertEquals(l.viewportBottom(), l.rowY(8, l.maxScroll()) + l.rowH(), "h=" + h);
            assertEquals(l.viewportTop(), l.rowY(0, 0), "h=" + h);
            assertEquals(l.maxScroll(), l.clampOffset(99999));
            assertEquals(0, l.clampOffset(-50));
        }
    }
    @Test void moreRowsStillReachable() {
        var l = MenuLayout.compute(270, 14);
        assertTrue(l.scrollable());
        assertEquals(l.viewportBottom(), l.rowY(13, l.maxScroll()) + l.rowH());
    }
}
