package com.example.mynpc.core;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;

/**
 * alpha1.9 GUI 全面自檢防回歸：
 * 根因是 MenuScreen 直接呼叫 init() 展開進階工具，但 init() 沒 clearWidgets()，
 * 舊按鈕留著與新按鈕重疊。此測試掃所有 Screen：每個 init() 開頭必須 clearWidgets，
 * 且 N 選單收合(6列)/展開(11列) 在 Scale2/3/4 與矮視窗都無重疊、不切邊、捲得到底。
 */
class GuiAuditTest {
    @Test void everyScreenInitClearsWidgets() throws Exception {
        Path dir = Path.of("src/main/java/com/example/mynpc/platform/client");
        assertTrue(Files.isDirectory(dir), "client dir missing: " + dir.toAbsolutePath());
        List<String> violations = new ArrayList<>();
        int screens = 0, inits = 0;
        try (var stream = Files.list(dir)) {
            for (Path f : stream.filter(p -> p.toString().endsWith("Screen.java")).toList()) {
                String src = Files.readString(f);
                if (!src.contains("extends Screen")) continue;
                screens++;
                Matcher m = Pattern.compile("void init\\(\\) \\{").matcher(src);
                while (m.find()) {
                    inits++;
                    String head = src.substring(m.end(), Math.min(src.length(), m.end() + 500));
                    if (!head.contains("clearWidgets()"))
                        violations.add(f.getFileName() + " init() 未 clearWidgets");
                }
            }
        }
        assertTrue(screens >= 7, "screens=" + screens);
        assertTrue(inits >= 7, "inits=" + inits);
        assertTrue(violations.isEmpty(), String.join("; ", violations));
    }

    @Test void memberRowTextNotClippedAnyScale() throws Exception {
        // Scale2/3/4 面板寬430，小視窗304；左列+三鈕不超出內容寬
        for (int pw : new int[]{430, 380, 304}) {
            int w = pw - 20;
            var l = MemberRowLayout.compute(w);
            assertTrue(l.textW() >= 100, "pw=" + pw + " textW=" + l.textW());
            assertTrue(l.leaveX() + MemberRowLayout.LEAVE_W <= w, "pw=" + pw);
            assertTrue(l.standX() >= l.textW());
        }
        String src = Files.readString(Path.of(
                "src/main/java/com/example/mynpc/platform/client/PlaceScreen.java"));
        assertFalse(src.contains("line + \"\\n\" + line2"), "成員列不可再用Button塞換行");
        assertTrue(src.contains("plainSubstrByWidth(r.l1()"));
    }

    @Test void menuCollapsedAndExpandedNoOverlapAnyScale() {
        // Scale2 540 / Scale3 360 / Scale4 270 / 矮視窗 220,180；收合6列、展開11列
        for (int h : new int[]{540, 360, 270, 220, 180}) {
            for (int rows : new int[]{7, 12}) {
                var l = MenuLayout.compute(h, rows);
                assertTrue(l.panelTop() >= 4, "h=" + h + " rows=" + rows);
                assertTrue(l.panelTop() + l.panelH() <= h - 4, "h=" + h + " rows=" + rows);
                for (int i = 0; i < rows; i++) {
                    int y = l.rowY(i, 0);
                    if (i > 0) assertTrue(y >= l.rowY(i - 1, 0) + l.rowH(),
                            "overlap h=" + h + " rows=" + rows + " i=" + i);
                }
                // 捲到底最後一列完整可見；不捲時全部在可視區內
                assertEquals(l.viewportBottom(),
                        l.rowY(rows - 1, l.maxScroll()) + l.rowH(),
                        "last row h=" + h + " rows=" + rows);
                if (!l.scrollable())
                    assertTrue(l.rowY(rows - 1, 0) + l.rowH() <= l.viewportBottom());
            }
        }
    }
}
