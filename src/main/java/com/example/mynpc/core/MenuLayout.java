package com.example.mynpc.core;

/**
 * N 主選單版面（alpha1.4）：按鈕變多後小視窗（Scale 4 高 270）面板曾超出畫面、
 * 底部按鈕被切掉且不能捲。規則：面板永遠不超出畫面上下各留 4px；
 * 先縮列高/間距讓 Scale 2/3/4 全部放得下，仍放不下（更矮視窗）就捲動，
 * maxScroll 保證最後一列捲得到、完整可見。
 */
public final class MenuLayout {
    private MenuLayout() {}

    public static final int HEADER_H = 34;
    public static final int FOOTER_H = 16;
    public static final int MARGIN = 4;

    public record Layout(int rowH, int gap, int panelTop, int panelH,
                         int viewportTop, int viewportBottom,
                         int contentH, int maxScroll) {
        public boolean scrollable() { return maxScroll > 0; }
        /** 第 i 列在捲動 offset 下的 y（相對畫面）。 */
        public int rowY(int i, int offset) {
            return viewportTop + i * (rowH + gap) - clampOffset(offset);
        }
        public int clampOffset(int offset) {
            return Math.max(0, Math.min(maxScroll, offset));
        }
    }

    public static Layout compute(int screenHeight, int rows) {
        int rowH = screenHeight >= 340 ? 22 : screenHeight >= 240 ? 20 : 17;
        int gap = screenHeight >= 340 ? 5 : screenHeight >= 240 ? 4 : 3;
        // alpha1.9：展開 11 列在 Scale4(270) 先縮列高/間距全放得下，不必捲；
        // 縮到下限(16/2)仍放不下（更矮視窗）才捲動。
        while (rows > 0 && HEADER_H + rows * rowH + (rows - 1) * gap + FOOTER_H
                > screenHeight - 2 * MARGIN && (rowH > 16 || gap > 2)) {
            if (gap > 2) gap--; else rowH--;
        }
        int contentH = rows <= 0 ? 0 : rows * rowH + (rows - 1) * gap;
        int panelH = Math.min(Math.max(HEADER_H + FOOTER_H, screenHeight - 2 * MARGIN),
                HEADER_H + contentH + FOOTER_H);
        int panelTop = Math.max(MARGIN, (screenHeight - panelH) / 2);
        int viewportTop = panelTop + HEADER_H;
        int viewportBottom = panelTop + panelH - FOOTER_H;
        int viewportH = Math.max(0, viewportBottom - viewportTop);
        int maxScroll = Math.max(0, contentH - viewportH);
        return new Layout(rowH, gap, panelTop, panelH,
                viewportTop, viewportBottom, contentH, maxScroll);
    }
}
