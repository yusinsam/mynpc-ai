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
        // Scale2 540 / Scale3 360 / Scale4 270 / 矮視窗 220,180；收合5列、展開9列
        for (int h : new int[]{540, 360, 270, 220, 180}) {
            for (int rows : new int[]{5, 9}) { // 三門收合5列/進階展開9列（人卡入口去重後）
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

    @Test void menuPersonCardEntrancesNotDuplicated() throws Exception {
        // 人卡去重：god/create/org_ui 在 N 選單各只出現一份（全在「我的人」門內），
        // 進階不得再放第二份上帝視角/創建/兵團；rows 公式與實際列數一致。
        String src = Files.readString(Path.of(
                "src/main/java/com/example/mynpc/platform/client/MenuScreen.java"));
        for (String action : new String[]{"\"god\"", "\"create\"", "\"org_ui\""}) {
            long n = src.lines().filter(l -> l.contains(action) && !l.contains(".equals(")).count();
            assertEquals(1, n, action + " 入口應只有一份，實際 " + n + " 行");
        }
        assertTrue(src.contains("peopleOpen"), "「我的人」門內展開遺失");
        assertTrue(src.contains("advancedOpen ? 9 : 5"), "rows 公式與列數不一致會爆版/留白");
        assertFalse(src.contains("上帝視角（關係與世界法則）"), "進階重複上帝視角入口又回來了");
    }

    @Test void orgScreenDropdownPresetsNoCycleClick() throws Exception {
        // OrgScreen：組織/小隊/人數一律下拉（UiComponents），人數預設檔位，
        // 不得退回點切換/+1 循環按；Esc 先關下拉、返回回「我的人」門。
        String src = Files.readString(Path.of(
                "src/main/java/com/example/mynpc/platform/client/OrgScreen.java"));
        assertTrue(src.contains("UiComponents.Dropdown"), "Org 未用共用下拉");
        assertTrue(src.contains("COUNT_PRESETS = {3, 5, 10, 15, 20, 30}"), "人數預設檔位遺失");
        assertFalse(src.contains("（點切換）"), "點切換循環按又回來了");
        assertFalse(src.contains("hasShiftDown"), "人數 +1/-1 點按又回來了");
        assertTrue(src.contains("new MenuScreen(true)"), "返回應回「我的人」門");
        assertTrue(src.contains("ArmyLayout.compute(width, height"), "兵團畫面沒用共用版面算式");
        // Scale2/3/4 與矮視窗：不爆版、各區不重疊、名單至少兩列
        for (int h : new int[]{540, 360, 270, 245, 240, 220, 180}) for (int sw : new int[]{640, 427, 325}) for (int rows : new int[]{0, 1, 4, 12}) {
            var l = ArmyLayout.compute(sw, h, rows);
            String at = sw + "x" + h + " rows=" + rows + " " + l;
            assertTrue(l.top() >= 4 && l.top() + l.h() <= h - 4, "爆版 " + at);
            assertTrue(l.visible() >= 2 && l.rowH() >= 14, at);
            assertTrue(l.bodyY() >= l.tabsY() + l.rowH() && l.orderY(0) >= l.listY(l.visible()), at);
            assertTrue(l.statusY() >= l.orderY(2) + l.rowH() && l.bottomY() >= l.statusY() + 10, at);
            assertTrue(l.bottomY() + l.rowH() <= l.top() + l.h(), "底排出界 " + at);
            assertTrue(l.bodyY() + 3 * (l.rowH() + l.gap()) + l.rowH() <= l.statusY(), "造兵頁壓到狀態字 " + at);
        }
    }

    @Test void createNpcConfirmAndPanelWidthGuards() throws Exception {
        String src = Files.readString(Path.of(
                "src/main/java/com/example/mynpc/platform/client/CreateNpcScreen.java"));
        // 名字空白按確認要退回基本頁（含裝備頁），不能留在子頁看不到名字框
        assertTrue(src.contains("interactionPage = false; equipmentPage = false;"),
                "confirm 名字空白漏清 equipmentPage");
        // render 面板寬與 computeLayout 同公式，窄視窗底板不比內容窄
        long n = src.lines().filter(l -> l.contains("Math.min(360, Math.max(160, this.width - 16))")).count();
        assertEquals(2, n, "computeLayout/render 面板寬公式不一致");
    }

    @Test void alpha51BottomButtonsNotUnderStatusText() throws Exception {
        // alpha5 截圖抓到：刪除鈕 height-82 高20 蓋住 height-68 狀態字；組織樹文字被捲軸切。
        String place = Files.readString(Path.of(
                "src/main/java/com/example/mynpc/platform/client/PlaceScreen.java"));
        assertFalse(place.contains("bounds(x, height - 82"), "底部鈕又壓回狀態字區");
        assertFalse(place.contains("bounds(x + w / 2, height - 82"), "自訂職位刪除鈕又壓狀態字");
        assertTrue(place.contains("bounds(x, height - 96, w, rowH())"), "刪除場所鈕應在 height-96");
        assertTrue(place.contains("height - y - 132"), "成員表預留高度未同步加大");
        assertTrue(place.contains("height - 110, 0xA0A0A0"), "成員捲動提示應移 height-110");
        // 幾何：鈕底 height-96+20=height-76 < 狀態字頂 height-68；提示底 height-101 < 鈕頂
        for (int h : new int[]{540, 360, 270, 220}) {
            assertTrue(h - 96 + 20 <= h - 68 - 4, "h=" + h);
            assertTrue(h - 110 + 9 <= h - 96 - 4, "h=" + h);
        }
        String god = Files.readString(Path.of(
                "src/main/java/com/example/mynpc/platform/client/GodScreen.java"));
        assertTrue(god.contains("int tw = pw - 10"), "組織樹未預留捲軸寬");
        assertTrue(god.contains("orgRow(g, px, y, tw,"), "組織列寬未扣捲軸");
        assertTrue(god.contains("renderOrgTiers(g, px + 24, y, tw - 24,"), "階級層寬未扣捲軸");
        assertFalse(god.contains("renderOrgTiers(g, px + 24, y, pw - 24,"), "階級層又算到捲軸下");
    }
}
