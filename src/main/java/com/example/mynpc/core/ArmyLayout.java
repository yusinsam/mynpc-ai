package com.example.mynpc.core;

/**
 * 兵團畫面版面（GUI 2/3/4 與矮視窗共用同一套算式，測試直接算這裡）。
 * 由上而下：標題、分頁、內容（帶兵＝小隊名單＋三排命令；造兵＝四排設定）、狀態字、底排按鈕。
 * 名單吃掉剩下的高度，至少留兩列，其他列永遠看得到。
 */
public record ArmyLayout(int x, int top, int w, int h, int rowH, int gap, int visible) {
    public static final int TITLE_H = 20, STATUS_H = 13, PAD = 6, MAX_ROWS = 7;

    /** @param rows 名單有幾列 */
    public static ArmyLayout compute(int screenW, int screenH, int rows) {
        int w = Math.min(340, Math.max(160, screenW - 16));
        int rowH = screenH >= 340 ? 20 : screenH >= 240 ? 17 : 14;
        int gap = screenH >= 240 ? 4 : 2;
        int fixed = TITLE_H + PAD + 5 * (rowH + gap) + STATUS_H + PAD; // 分頁＋三排命令＋底排
        int fit = Math.max(2, (screenH - 8 - fixed) / (rowH + 1));
        int visible = Math.min(Math.min(fit, MAX_ROWS), Math.max(2, rows));
        int h = fixed + visible * (rowH + 1) + gap;
        return new ArmyLayout((screenW - w) / 2, Math.max(4, (screenH - h) / 2), w, h, rowH, gap, visible);
    }

    public int innerX() { return x + 8; }
    public int innerW() { return w - 16; }
    public int tabsY() { return top + TITLE_H + PAD; }
    public int bodyY() { return tabsY() + rowH + gap; }
    public int listY(int i) { return bodyY() + i * (rowH + 1); }
    /** 名單下面第 i 排命令（0..2）。 */
    public int orderY(int i) { return listY(visible) + gap + i * (rowH + gap); }
    public int statusY() { return orderY(3); }
    public int bottomY() { return statusY() + STATUS_H; }
}
